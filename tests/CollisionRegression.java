package org.moci.mechlib.tests;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.ModManagerAPI;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.combat.listeners.DamageTakenModifier;
import com.fs.starfarer.api.loading.DamagingExplosionSpec;
import com.fs.starfarer.api.loading.HullModSpecAPI;
import com.fs.starfarer.api.loading.WeaponSlotAPI;
import com.fs.starfarer.api.util.DynamicStatsAPI;
import data.hullmods.carrier.Moci_LandingSequence;
import data.hullmods.carrier.Moci_RefitPolicy;
import data.hullmods.mechturret.Moci_MechTurretMode;
import data.hullmods.mobilesuit.Moci_MobileSuitsIDcard;
import data.hullmods.module.Moci_ModuleCollisionSync;
import data.scripts.combat.Moci_CollisionStateManager;
import org.json.JSONArray;
import org.json.JSONObject;
import org.moci.mechlib.api.CollisionAPI;
import org.moci.mechlib.core.ContentRegistry;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Black-box tests for the shipped MechLib classes. No Moci adapter on the classpath. */
public final class CollisionRegression {
    private static final String ID = "mechlib_mobile_suit";
    private static final String MODULE = "Moci_module_collision_controller";
    private static final String INHERITED = "moci_module_frigate_rules_active";
    private static Moci_MobileSuitsIDcard card;
    private static final Moci_ModuleCollisionSync SYNC = new Moci_ModuleCollisionSync();
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path jar = Path.of(args[0]);
        for (Class<?> type : List.of(CollisionAPI.class, Moci_MobileSuitsIDcard.class, SYNC.getClass(),
                Moci_CollisionStateManager.class, Moci_RefitPolicy.class)) {
            Path loaded = Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
            check(Files.isSameFile(loaded, jar), type.getName() + " unexpectedly loaded from " + loaded);
        }
        check(CollisionRegression.class.getResource("/data/hullmods/mobilesuit/adapter/Moci_MobileSuitsIDcard.class") == null,
                "Moci adapter must be absent from the standalone test");
        Global.setSettings(proxy(SettingsAPI.class, (p, m, a) -> switch (m.getName()) {
            case "loadText" -> "{}";
            case "getMergedSpreadsheetData" -> new JSONArray()
                    .put(new JSONObject().put("modId", "test_pack").put("config", "test.json"));
            case "getModManager" -> proxy(ModManagerAPI.class, (mod, method, args2) ->
                    method.getName().equals("isModEnabled") ? "test_pack".equals(args2[0]) : empty(method.getReturnType()));
            case "loadJSON" -> new JSONObject().put("mobileSuitHullmods", new JSONArray().put("test_from_json"));
            default -> empty(m.getReturnType());
        }));
        Global.setCombatEngine(null);
        // BaseLogisticsHullMod reads Global settings during class initialization.
        card = new Moci_MobileSuitsIDcard();
        card.init(spec(ID));
        registeredIdentities();
        genericIdentity();
        landingDelegation();
        moduleLifecycle();
        advancedRules();
        System.out.println("CollisionRegression: " + checks + " checks passed");
    }

    private static HullModSpecAPI spec(String id) {
        return proxy(HullModSpecAPI.class, (p, m, a) -> m.getName().equals("getId") ? id : empty(m.getReturnType()));
    }

    private static void registeredIdentities() {
        Ship model = new Ship();
        String first = "Moci_SpecializedMobileArmour", second = "test_from_json";
        model.mods.add(first);
        check(!CollisionAPI.isMobileSuit(model.variant), "unregistered identity must not match");
        CollisionAPI.registerMobileSuitHullmod(" " + first + " ");
        check(CollisionAPI.isMobileSuit(model.variant) && Moci_MobileSuitsIDcard.inheritsFrigateRules(model.ship),
                "Java identity grants light module rules");
        check(new Moci_MechTurretMode().isApplicableToShip(model.ship)
                && new Moci_LandingSequence().isApplicableToShip(model.ship), "third-party turret and landing eligibility");
        model.mods.remove(first);
        model.mods.add(second);
        ContentRegistry.initialize();
        check(CollisionAPI.isMobileSuit(model.variant), "provider JSON identity");
        CollisionAPI.registerMobileSuitHullmod(first);
        model.mods.addAll(List.of(ID, first));
        check(first.equals(CollisionAPI.getPrimaryMobileSuitHullmod(model.variant)),
                "first derived identity wins even after duplicate registration");

        // Some integrations construct the effects themselves and call the creation callback without init.
        var directOwner = new Moci_MobileSuitsIDcard();
        var directSecondary = new Moci_MobileSuitsIDcard();
        Ship direct = new Ship();
        direct.mods.addAll(List.of(first, second));
        directSecondary.applyEffectsAfterShipCreation(direct.ship, second);
        check(direct.listeners.isEmpty(), "direct secondary skips setup without spec");
        directOwner.applyEffectsAfterShipCreation(direct.ship, first);
        directSecondary.advanceInCombat(direct.ship, .1f);
        directOwner.advanceInCombat(direct.ship, .1f);
        check(direct.moduleSyncs == 1 && direct.listeners.size() == 1, "direct creation id selects the same owner");

        class DerivedCard extends Moci_MobileSuitsIDcard {
            int advances;
            DerivedCard(String id) { init(spec(id)); }
            @Override protected void advanceIdentityEffects(ShipAPI ship, float amount) { advances++; }
        }
        DerivedCard owner = new DerivedCard(first), other = new DerivedCard(second);
        other.applyEffectsAfterShipCreation(model.ship, second);
        card.applyEffectsAfterShipCreation(model.ship, ID);
        check(model.listeners.isEmpty() && CollisionAPI.getDefaultCollision(model.ship) == null,
                "secondary identities skip all setup");
        owner.applyEffectsAfterShipCreation(model.ship, first);
        check(model.listeners.size() == 1 && CollisionAPI.getDefaultCollision(model.ship) == CollisionClass.FIGHTER,
                "owner initializes collision and protection once");
        int[] attempts = {0};
        Global.setCombatEngine(proxy(CombatEngineAPI.class, (p, m, a) -> {
            if (m.getName().equals("isPaused")) { attempts[0]++; return true; }
            return empty(m.getReturnType());
        }));
        try {
            owner.advanceInCombat(model.ship, 0.1f);
            other.advanceInCombat(model.ship, 0.1f);
            model.advance();
            check(attempts[0] == 1 && model.moduleSyncs == 1 && owner.advances == 1 && other.advances == 0,
                    "only the primary identity runs landing, collision sync and derived effects");
            model.mods.add("Moci_MobileSuits");
            check("Moci_MobileSuits".equals(CollisionAPI.getPrimaryMobileSuitHullmod(model.variant)),
                    "original Moci identity keeps priority");
        } finally {
            Global.setCombatEngine(null);
        }
    }

    private static void genericIdentity() {
        Ship model = new Ship();
        check(!CollisionAPI.isMobileSuit(null) && !CollisionAPI.isMobileSuit(model.variant), "no identity by default");
        model.converted = true;
        model.mods.add(ID);
        check(CollisionAPI.isMobileSuit(model.variant), "generic identity is recognized");
        check(Moci_MobileSuitsIDcard.inheritsFrigateRules(model.ship), "module may initialize before its parent");
        model.install();
        model.advance();
        check(model.collision == CollisionClass.FIGHTER, "converted frigate gets fighter collision");
        check(CollisionAPI.getDefaultCollision(model.ship) == CollisionClass.FIGHTER, "healthy default");
        check(model.statAccesses.isEmpty(), "no Moci stat bonuses: " + model.statAccesses);
        check(!model.data.containsKey("Moci_EngineRenderersCreated"), "generic ships have no Moci engine effects");
        check(model.hit(null, DamageType.KINETIC) == 0f, "collision protection");
        check(model.hit(null, DamageType.ENERGY) == 1f, "unrelated hits are unchanged");
        check(model.hit(pdShot(), DamageType.ENERGY) == 1f, "no Moci PD vulnerability");
        check(model.hit(shipExplosion(), DamageType.HIGH_EXPLOSIVE) == 0f, "native ship explosion protection");
        model.flamedOut = true;
        model.advance();
        check(model.collision == CollisionClass.SHIP, "flameout disables fighter collision");
        CollisionAPI.setCollisionModifier(model.ship, "test_refit", 400, CollisionClass.NONE);
        model.flamedOut = false;
        model.advance();
        check(model.collision == CollisionClass.NONE, "repair owns collision during recovery");
        CollisionAPI.removeCollisionModifier(model.ship, "test_refit");
        check(model.collision == CollisionClass.FIGHTER, "immediate recovery after repair");
    }

    private static void landingDelegation() {
        Ship model = new Ship();
        model.install();
        // The first pause check enters LandingSequence without starting a live refit.
        int[] attempts = {0};
        Global.setCombatEngine(proxy(CombatEngineAPI.class, (p, m, a) -> {
            if (m.getName().equals("isPaused")) { attempts[0]++; return true; }
            return empty(m.getReturnType());
        }));
        try {
            model.advance();
            check(attempts[0] == 1, "standalone card forwards landing once");
            model.mods.add("Moci_LandingSequence");
            model.advance();
            check(attempts[0] == 1, "separate landing hullmod owns landing");
            model.mods.remove("Moci_LandingSequence");
            model.mods.add("Moci_MobileSuits");
            model.advance();
            check(attempts[0] == 1, "generic card defers to the Moci identity");
        } finally {
            Global.setCombatEngine(null);
        }
    }

    private static void moduleLifecycle() {
        Ship parent = new Ship();
        parent.install();
        Ship child = new Ship();
        child.mods.add(MODULE);
        child.slot = proxy(WeaponSlotAPI.class, (p, m, a) -> empty(m.getReturnType()));
        child.parent = parent.ship;
        parent.children.add(child.ship);
        SYNC.applyEffectsAfterShipCreation(child.ship, MODULE);
        check(Boolean.TRUE.equals(child.data.get(INHERITED)), "generic parent confers light rules");
        parent.advance();
        check(CollisionAPI.getDefaultCollision(parent.ship) == CollisionClass.FIGHTER,
                "unconverted light frigate also has a fighter default");
        check(child.collision == CollisionClass.FIGHTER, "module follows healthy parent in the same frame");
        check(child.hit(pdShot(), DamageType.ENERGY) == 1f, "module has no Moci PD penalty");
        check(child.hit(null, DamageType.KINETIC) == 0f, "attached module collision protection");
        check(child.hit(shipExplosion(), DamageType.HIGH_EXPLOSIVE) == 0f, "module explosion protection");
        parent.overloaded = true;
        parent.advance();
        check(child.collision == CollisionClass.SHIP, "module follows overload");
        parent.overloaded = false;
        parent.advance();
        check(child.collision == CollisionClass.FIGHTER, "module follows recovery");
        CollisionAPI.setCollisionModifier(parent.ship, "test_refit", 400, CollisionClass.NONE);
        Moci_ModuleCollisionSync.startModuleHiding(child.ship);
        SYNC.advanceInCombat(child.ship, 0.1f);
        check(child.collision == CollisionClass.NONE && child.alpha == 0f, "attached hiding and collision");
        child.slot = null;
        SYNC.advanceInCombat(child.ship, 0.1f);
        check(child.collision == CollisionClass.FIGHTER && child.alpha == 0.65f, "detachment restores prior state");
        check(!child.data.containsKey(INHERITED), "detachment clears inherited rules");
        check(child.hit(null, DamageType.KINETIC) == 1f, "detachment releases collision protection");
        parent.alive = false;
        parent.advance();
        check(child.hp == 100f, "former parent cannot kill a detached module");
    }

    private static void advancedRules() {
        Ship special = new Ship();
        special.mods.add(ID);
        special.mods.add("test_advanced");
        check(!Moci_RefitPolicy.usesStandaloneAmmoRefitRule(special.ship), "normal refit before registration");
        CollisionAPI.registerAdvancedHullmod("test_advanced");
        CollisionAPI.registerAdvancedHullmod("test_advanced");
        check(Moci_RefitPolicy.usesStandaloneAmmoRefitRule(special.ship), "advanced refit by hullmod");
        check(!Moci_MobileSuitsIDcard.inheritsFrigateRules(special.ship), "advanced excludes module inheritance");
        special.install();
        special.advance();
        check(special.collision == CollisionClass.SHIP, "advanced bypasses fighter conversion");
        check(CollisionAPI.getDefaultCollision(special.ship) == CollisionClass.SHIP,
                "advanced frigate retains its ship default");
        check(special.hit(null, DamageType.KINETIC) == 0f, "advanced preserves protection");
        CollisionAPI.registerAdvancedRule("test_override", v -> v.hasHullMod("test_advanced"), false);
        check(!Moci_RefitPolicy.usesStandaloneAmmoRefitRule(special.ship)
                && Moci_MobileSuitsIDcard.inheritsFrigateRules(special.ship), "force normal overrides list");
        CollisionAPI.registerAdvancedRule("test_override", v -> v.hasHullMod("test_advanced"), true);
        check(CollisionAPI.hasAdvancedFrigateHullmod(special.variant), "replace rule by id");
        Ship other = new Ship();
        other.mods.add("test_other");
        check(!CollisionAPI.hasAdvancedFrigateHullmod(other.variant), "unmatched variant remains normal");
        CollisionAPI.registerAdvancedRule("test_other_rule", v -> v.hasHullMod("test_other"), true);
        check(Moci_MobileSuitsIDcard.hasAdvancedFrigateHullmod(other.variant), "legacy query uses overrides");
    }

    private static DamagingProjectileAPI pdShot() {
        WeaponAPI weapon = proxy(WeaponAPI.class, (p, m, a) -> m.getName().equals("hasAIHint")
                ? a[0] == WeaponAPI.AIHints.PD : empty(m.getReturnType()));
        return proxy(DamagingProjectileAPI.class, (p, m, a) -> m.getName().equals("getWeapon")
                ? weapon : empty(m.getReturnType()));
    }

    private static DamagingProjectileAPI shipExplosion() {
        Ship source = new Ship();
        source.alive = false;
        var spec = DamagingExplosionSpec.explosionSpecForShip(source.ship);
        return proxy(DamagingProjectileAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getExplosionSpecIfExplosion" -> spec;
            case "getSource" -> source.ship;
            default -> empty(m.getReturnType());
        });
    }

    /** Models the original FRIGATE variant independently of the squad's runtime FIGHTER size. */
    private static final class Ship {
        final Set<String> mods = new HashSet<>();
        final Set<String> statAccesses = new HashSet<>();
        final Map<String, Object> data = new HashMap<>();
        final List<ShipAPI> children = new ArrayList<>();
        final List<DamageTakenModifier> listeners = new ArrayList<>();
        ShipAPI parent;
        WeaponSlotAPI slot;
        CollisionClass collision = CollisionClass.SHIP;
        boolean alive = true, converted, overloaded, flamedOut;
        int moduleSyncs;
        float hp = 100f, alpha = 0.65f;

        final ShipVariantAPI variant = proxy(ShipVariantAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getHullSize" -> HullSize.FRIGATE;
            case "hasHullMod" -> mods.contains(a[0]);
            default -> empty(m.getReturnType());
        });
        final DynamicStatsAPI dynamic = proxy(DynamicStatsAPI.class, (p, m, a) ->
                m.getName().equals("getValue") ? 1f : empty(m.getReturnType()));
        final MutableShipStatsAPI stats = proxy(MutableShipStatsAPI.class, (p, m, a) -> {
            if (m.getReturnType() == MutableStat.class || m.getReturnType() == StatBonus.class) {
                statAccesses.add(m.getName());
                return m.getReturnType() == MutableStat.class ? new MutableStat(1f) : new StatBonus();
            }
            return switch (m.getName()) {
                case "getVariant" -> variant;
                case "getDynamic" -> dynamic;
                default -> empty(m.getReturnType());
            };
        });
        final ShipEngineControllerAPI engines = proxy(ShipEngineControllerAPI.class, (p, m, a) ->
                m.getName().equals("isFlamedOut") ? flamedOut : empty(m.getReturnType()));
        final FluxTrackerAPI flux = proxy(FluxTrackerAPI.class, (p, m, a) ->
                m.getName().equals("isOverloaded") ? overloaded : empty(m.getReturnType()));
        final ShipAPI ship = proxy(ShipAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getVariant" -> variant;
            case "getMutableStats" -> stats;
            case "getHullSize" -> converted ? HullSize.FIGHTER : HullSize.FRIGATE;
            case "isFighter" -> converted;
            case "isAlive" -> alive;
            case "isHulk" -> !alive;
            case "getHitpoints" -> hp;
            case "setHitpoints" -> hp = (float) a[0];
            case "getCollisionRadius" -> 60f;
            case "getCollisionClass" -> collision;
            case "setCollisionClass" -> collision = (CollisionClass) a[0];
            case "getCustomData" -> data;
            case "setCustomData" -> data.put((String) a[0], a[1]);
            case "removeCustomData" -> data.remove(a[0]);
            case "getFluxTracker" -> flux;
            case "getEngineController" -> engines;
            case "getChildModulesCopy" -> { moduleSyncs++; yield children; }
            case "isStationModule" -> parent != null;
            case "getParentStation" -> parent;
            case "getStationSlot" -> slot;
            case "getExtraAlphaMult" -> alpha;
            case "setExtraAlphaMult" -> alpha = (float) a[0];
            case "hasListenerOfClass" -> listeners.stream().anyMatch(((Class<?>) a[0])::isInstance);
            case "addListener" -> listeners.add((DamageTakenModifier) a[0]);
            default -> empty(m.getReturnType());
        });

        void install() {
            mods.add(ID);
            card.applyEffectsBeforeShipCreation(HullSize.FRIGATE, stats, ID);
            card.applyEffectsAfterShipCreation(ship, ID);
        }

        void advance() {
            card.advanceInCombat(ship, 0.1f);
        }

        float hit(Object param, DamageType type) {
            if (listeners.size() != 1) throw new AssertionError("Expected one damage listener, got " + listeners.size());
            MutableStat modifier = new MutableStat(1f);
            DamageAPI damage = proxy(DamageAPI.class, (p, m, a) -> switch (m.getName()) {
                case "getModifier" -> modifier;
                case "getType" -> type;
                default -> empty(m.getReturnType());
            });
            listeners.get(0).modifyDamageTaken(param, ship, damage, null, false);
            return modifier.getModifiedValue();
        }
    }

    private static <T> T proxy(Class<T> api, InvocationHandler handler) {
        return api.cast(Proxy.newProxyInstance(api.getClassLoader(), new Class<?>[]{api}, (p, m, a) -> {
            if (m.getName().equals("hashCode")) return System.identityHashCode(p);
            if (m.getName().equals("equals")) return p == a[0];
            return handler.invoke(p, m, a);
        }));
    }

    private static Object empty(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == float.class) return 0f;
        if (type == int.class) return 0;
        return null;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
}
