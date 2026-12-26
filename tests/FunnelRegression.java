package org.moci.mechlib.tests;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.ModManagerAPI;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.combat.WeaponAPI.AIHints;
import com.fs.starfarer.api.combat.listeners.AdvanceableListener;
import com.fs.starfarer.api.combat.listeners.DamageDealtModifier;
import com.fs.starfarer.api.combat.listeners.WeaponRangeModifier;
import com.fs.starfarer.api.loading.WeaponSlotAPI;
import com.fs.starfarer.api.loading.WeaponSpecAPI;
import org.json.JSONArray;
import org.json.JSONObject;
import org.lwjgl.util.vector.Vector2f;
import org.moci.mechlib.api.AtmosphereAPI;
import org.moci.mechlib.api.FunnelModifier;
import org.moci.mechlib.api.FunnelSortieStats;
import com.fs.starfarer.api.util.DynamicStatsAPI;
import org.moci.mechlib.core.ContentRegistry;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.*;

import static com.fs.starfarer.api.combat.WeaponAPI.AIHints.*;
import static org.moci.mechlib.api.FunnelAPI.*;

/** Exercises public rules and installed listeners against MechLib and 0.98a only. */
public final class FunnelRegression {
    private static int checks;
    private static final Vector2f POINT = new Vector2f(7f, 9f);
    private static final FunnelModifier BOOST = new FunnelModifier(2f, 1.5f, 30f, true, null);

    public static void main(String[] args) throws Exception {
        classification();
        provider();
        stacking();
        callbacks();
        linkedShips();
        sorties();
        System.out.println("FunnelRegression: " + checks + " checks passed");
    }

    private static void classification() {
        Unit unit = new Unit();
        check(!isFunnelWeapon(null) && !isFunnelLauncher(null), "null weapon");
        Gun ordinary = unit.gun(null, SYSTEM, PD);
        check(!isFunnelWeapon(ordinary.api) && !isFunnelLauncher(ordinary.api), "no default hint rules");
        check(isFunnelWeapon(unit.gun(WEAPON_TAG).api), "default output tag");
        check(isFunnelLauncher(unit.gun(LAUNCHER_TAG).api), "default launcher tag");
        registerWeaponTag(" pack_gun ");
        registerLauncherTag("pack_rack");
        AIHints[] required = {SYSTEM, PD, PD};
        registerWeaponHints(required);
        required[0] = STRIKE;
        registerWeaponHints(PD, SYSTEM);
        registerLauncherHints(SYSTEM, STRIKE);
        check(isFunnelWeapon(ordinary.api) && !isFunnelLauncher(ordinary.api), "hint group copied and deduplicated");
        Gun partial = unit.gun(null, SYSTEM);
        check(!isFunnelWeapon(partial.api) && !isFunnelLauncher(partial.api), "partial hint group");
        check(isFunnelLauncher(unit.gun(null, SYSTEM, STRIKE).api), "launcher hint group");
        Gun launcher = unit.gun("pack_rack", SYSTEM, PD);
        check(isFunnelLauncher(launcher.api) && !isFunnelWeapon(launcher.api), "launcher tag beats output hints");
        Gun output = unit.gun("pack_gun", SYSTEM, STRIKE);
        check(isFunnelWeapon(output.api) && !isFunnelLauncher(output.api), "output tag beats launcher hints");
        output.decorative = launcher.decorative = true;
        check(!isFunnelWeapon(output.api) && isFunnelLauncher(launcher.api), "tagged decorative command only");
        Gun decoration = unit.gun(null, SYSTEM, STRIKE);
        decoration.decorative = true;
        check(!isFunnelLauncher(decoration.api), "hints cannot classify an untagged decoration");
        reject(() -> registerWeaponTag(" "));
        reject(() -> registerLauncherHints());
        reject(() -> new FunnelModifier(-1f, 1f));
        reject(() -> new FunnelModifier(1f, Float.POSITIVE_INFINITY));
        reject(() -> new FunnelModifier(1f, 1f, Float.NaN, false, null));
    }

    private static void provider() throws Exception {
        var config = new JSONObject("""
                {
                  "funnelWeaponTags": ["json_output"],
                  "funnelLauncherTags": ["json_launcher"],
                  "funnelWeaponHints": [["GUIDED_POOR", "ANTI_FTR"], "HEATSEEKER"],
                  "funnelLauncherHints": ["BOMB", ["DANGEROUS", "DIRECT_AIM"]],
                  "atmosphereHullmods": ["Moci_MinovskyFlightUnit"]
                }
                """);
        Unit unit = new Unit();
        Gun fromJson = unit.gun("json_output");
        ShipVariantAPI variant = proxy(ShipVariantAPI.class, (p, method, a) -> switch (method.getName()) {
            case "hasHullMod" -> "Moci_MinovskyFlightUnit".equals(a[0]);
            case "getHullSpec" -> null;
            default -> throw new AssertionError(method);
        });
        check(!isFunnelWeapon(fromJson.api) && !AtmosphereAPI.isAdapted(variant), "no implicit provider rules");
        SettingsAPI previous = Global.getSettings();
        try {
            var row = new JSONObject().put("modId", "pack").put("config", "pack.json");
            Global.setSettings(proxy(SettingsAPI.class, (p, method, a) -> switch (method.getName()) {
                case "getMergedSpreadsheetData" -> new JSONArray().put(row);
                case "getModManager" -> proxy(ModManagerAPI.class, (manager, m, args) ->
                        m.getName().equals("isModEnabled") && "pack".equals(args[0]));
                case "loadJSON" -> {
                    check("pack.json".equals(a[0]) && "pack".equals(a[1]), "provider path and mod");
                    yield config;
                }
                default -> throw new AssertionError(method);
            }));
            ContentRegistry.initialize();
        } finally {
            Global.setSettings(previous);
        }
        check(isFunnelWeapon(fromJson.api) && isFunnelLauncher(unit.gun("json_launcher").api), "provider tags");
        check(!isFunnelWeapon(unit.gun(null, GUIDED_POOR).api)
                && isFunnelWeapon(unit.gun(null, GUIDED_POOR, ANTI_FTR).api)
                && isFunnelWeapon(unit.gun(null, HEATSEEKER).api), "provider output alternatives");
        check(!isFunnelLauncher(unit.gun(null, DANGEROUS).api)
                && isFunnelLauncher(unit.gun(null, DANGEROUS, DIRECT_AIM).api)
                && isFunnelLauncher(unit.gun(null, BOMB).api), "provider launcher alternatives");
        check(AtmosphereAPI.isAdapted(variant), "provider registers atmospheric hullmod alongside funnel rules");
    }

    private static void stacking() {
        Unit unit = new Unit();
        Gun a = unit.gun(WEAPON_TAG), b = unit.gun(WEAPON_TAG);
        Gun ordinary = unit.gun(null), rack = unit.gun(LAUNCHER_TAG);
        check(!setWeaponModifier(ordinary.api, "x", BOOST) && !setWeaponModifier(rack.api, "x", BOOST)
                && unit.listeners.isEmpty(), "unmarked and launcher-only weapons rejected without installation");
        setModifier(unit.ship, " base ", BOOST);
        setModifier(unit.ship, "base", BOOST);
        setModifier(unit.ship, "second", new FunnelModifier(3f, 2f, -5f, false, null));
        check(unit.listeners.size() == 1, "one listener");
        unit.expect(a, 6f, 3f, 25f);
        unit.expect(ordinary, 1f, 1f, 0f);
        unit.expect(rack, 1f, 1f, 0f);
        unit.advance(0f);
        check(!a.blocked, "zero delta never blocks");
        unit.advance(.1f);
        check(a.blocked && b.blocked && !ordinary.blocked && !rack.blocked, "marked guns only");
        setModifier(unit.ship, "base", new FunnelModifier(.5f, .5f));
        unit.expect(a, 1.5f, 1f, -5f);
        unit.advance(.1f);
        check(!a.blocked && !b.blocked, "replacement clears suppression");
        check(setWeaponModifier(a.api, "base", BOOST), "replace global source with one weapon");
        unit.expect(a, 6f, 3f, 25f);
        unit.expect(b, 3f, 2f, -5f);
        unit.advance(.1f);
        check(a.blocked && !b.blocked, "weapon identity, not just matching tags");
        removeModifier(unit.ship, "base");
        removeModifier(unit.ship, "base");
        unit.expect(a, 3f, 2f, -5f);
        removeModifier(unit.ship, "second");
        unit.expect(a, 1f, 1f, 0f);
        check(unit.damage(null) == 1f && unit.damage("ship system") == 1f, "ignore unrelated attacks");
    }

    private static void callbacks() {
        Unit unit = new Unit();
        Gun gun = unit.gun(WEAPON_TAG), normal = unit.gun(null);
        int[] hits = {0};
        setModifier(unit.ship, "effect", new FunnelModifier(2f, 1f, 0f, false, (weapon, attack, target, point, shield) -> {
            check(weapon == gun.api && target == unit.target && point == POINT && shield, "damage event details");
            hits[0]++;
            return attack == gun.beam ? .25f : 2f;
        }));
        check(unit.damage(normal.shot) == 1f && hits[0] == 0, "unmarked hit bypasses effect");
        check(unit.damage(gun.shot) == 4f && unit.damage(gun.beam) == .5f && unit.damage(gun.beam) == .5f
                && hits[0] == 3, "projectile and each beam tick");
        setModifier(unit.ship, "once", new FunnelModifier(1f, 1f, 0f, false, (w, a, t, p, s) -> {
            removeModifier(unit.ship, "once");
            return 0f;
        }));
        check(unit.damage(gun.shot) == 0f && unit.damage(gun.shot) == 4f, "self-removal during damage");
        setModifier(unit.ship, "invalid", new FunnelModifier(1f, 1f, 0f, false, (w, a, t, p, s) -> Float.NaN));
        reject(() -> unit.damage(gun.beam));
    }

    private static void linkedShips() {
        Unit mother = new Unit(), drone = new Unit(), module = new Unit();
        Gun main = mother.gun(WEAPON_TAG), remote = drone.gun(WEAPON_TAG), normal = drone.gun(null);
        Gun attached = module.gun(WEAPON_TAG);
        module.attach(mother);
        bindDrone(drone.ship, mother.ship);
        bindDrone(drone.ship, mother.ship);
        setModifier(drone.ship, "local", new FunnelModifier(3f, 2f));
        setModifier(mother.ship, "fleet", BOOST);
        setWeaponModifier(main.api, "private", new FunnelModifier(5f, 4f));
        check(drone.listeners.size() == 1 && module.listeners.size() == 1, "single installed listener on each child");
        mother.expect(main, 10f, 6f, 30f);
        drone.expect(remote, 6f, 3f, 30f);
        drone.expect(normal, 1f, 1f, 0f);
        module.expect(attached, 2f, 1.5f, 30f);
        check(mother.damage(remote.shot) == 1f, "no duplicate attribution to mother");
        drone.advance(.1f);
        module.advance(.1f);
        check(remote.blocked && attached.blocked && !normal.blocked, "inherited suppression");
        module.slot = null;
        module.expect(attached, 1f, 1f, 0f);
        mother.owner = 1;
        drone.expect(remote, 3f, 2f, 0f);
        mother.owner = 0;
        mother.alive = false;
        drone.expect(remote, 3f, 2f, 0f);
        mother.alive = true;
        mother.removed = true;
        drone.expect(remote, 3f, 2f, 0f);
        mother.removed = false;
        setModifier(mother.ship, "fleet", new FunnelModifier(.5f, .5f));
        drone.expect(remote, 1.5f, 1f, 0f);
        unbindDrone(drone.ship);
        drone.expect(remote, 3f, 2f, 0f);
        Unit added = new Unit();
        added.attach(mother);
        Gun later = added.gun(WEAPON_TAG);
        refreshModules(mother.ship);
        added.expect(later, .5f, .5f, 0f);
        removeModifier(mother.ship, "fleet");
        added.expect(later, 1f, 1f, 0f);
    }

    private static void sorties() {
        var a = new Unit();
        var b = new Unit();
        var left = a.gun(LAUNCHER_TAG).api;
        var right = a.gun(LAUNCHER_TAG).api;
        var other = b.gun(LAUNCHER_TAG).api;
        var gun = a.gun(WEAPON_TAG).api;
        var ordinary = a.gun(null).api;
        var neutral = FunnelSortieStats.DEFAULT;
        check(getSortieStats(null) == neutral && getShipSortieStats(null) == neutral
                && getSortieStats(left) == neutral && a.mods.isEmpty() && a.data.isEmpty(), "inert read");
        var skill = new FunnelSortieStats(2f, 1.5f, 2, 1.25f);
        var slowdown = new FunnelSortieStats(.5f, .5f, -1, .8f);
        setSortieModifier(a.stats, "skill", skill);
        setSortieModifier(a.ship, "skill", skill);
        check(getSortieStats(left).equals(skill) && getShipSortieStats(a.ship).equals(skill)
                && getSortieStats(right) == getSortieStats(left), "pre-creation ship source, same-id replacement and cache");
        check(getSortieStats(gun) == neutral && getSortieStats(ordinary) == neutral && getSortieStats(other) == neutral,
                "output weapon, ordinary gun and other ships isolated");
        check(!setLauncherModifier(ordinary, "effect", skill) && !setLauncherModifier(gun, "effect", skill),
                "unmarked or output weapon rejected");
        check(setLauncherModifier(left, "rack", slowdown), "rack source accepted");
        var snapshot = getSortieStats(left);
        check(snapshot.rechargeRateMult() == 1f && snapshot.moveSpeedMult() == .75f
                && snapshot.attackCount(3) == 4 && snapshot.activeTimeMult() == 1f,
                "positive/negative sources combine independently");
        check(getSortieStats(left) == snapshot && getSortieStats(right).attackCount(3) == 5,
                "unchanged rack cached, sibling untouched");
        setSortieModifier(a.ship, "system", new FunnelSortieStats(0, 2f, 0));
        check(getSortieStats(left).rechargeRateMult() == 0 && getSortieStats(right).moveSpeedMult() == 3f,
                "temporary stop and speed stack");
        removeSortieModifier(a.ship, "skill");
        removeSortieModifier(a.stats, "system");
        check(getSortieStats(left).equals(slowdown) && getSortieStats(right) == neutral
                && snapshot.attackCount(3) == 4, "previous sortie snapshot stable, rack survives");
        setLauncherModifier(left, "rack", new FunnelSortieStats(1f, 1f, -200));
        check(getSortieStats(left).attackCount(3) == 1 && getSortieStats(left).attackCount(0) == 0, "attack floor");
        setLauncherModifier(left, "rack", new FunnelSortieStats(1f, Float.MAX_VALUE, Integer.MAX_VALUE));
        check(getSortieStats(left).moveSpeedMult() == 10f && getSortieStats(left).attackCount(3) == Integer.MAX_VALUE,
                "bounded rates and no attack overflow");
        removeLauncherModifier(left, "rack");
        check(getSortieStats(left) == neutral && a.listeners.isEmpty(), "no damage listener or output stats");
        reject(() -> setSortieModifier(a.ship, " ", skill));
        reject(() -> new FunnelSortieStats(Float.NaN, 1f, 1));
        reject(() -> new FunnelSortieStats(-.5f, 1f, 1));
        reject(() -> new FunnelSortieStats(1f, 0f, 1));
        reject(() -> new FunnelSortieStats(1f, Float.POSITIVE_INFINITY, 1));
        reject(() -> new FunnelSortieStats(1f, 1f, 1, -1f));
    }

    private static final class Unit {
        final Map<String, Object> data = new HashMap<>();
        final List<Object> listeners = new ArrayList<>();
        final List<Gun> guns = new ArrayList<>();
        final List<ShipAPI> children = new ArrayList<>();
        ShipAPI parent;
        WeaponSlotAPI slot;
        int owner;
        boolean alive = true, removed;
        final CombatEntityAPI target = proxy(CombatEntityAPI.class, (p, m, a) -> null);
        final Map<String,StatBonus> mods = new HashMap<>();
        final DynamicStatsAPI dynamic = proxy(DynamicStatsAPI.class, (p,m,a) -> switch (m.getName()) {
            case "getMods" -> mods;
            case "getMod" -> mods.computeIfAbsent((String)a[0], k -> new StatBonus());
            default -> throw new AssertionError(m);
        });
        final MutableShipStatsAPI stats = proxy(MutableShipStatsAPI.class, (p,m,a) -> {
            if ("getDynamic".equals(m.getName())) return dynamic;
            throw new AssertionError(m);
        });
        final ShipAPI ship = proxy(ShipAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getMutableStats" -> stats;
            case "getCustomData" -> data;
            case "setCustomData" -> data.put((String) a[0], a[1]);
            case "addListener" -> listeners.add(a[0]);
            case "getStationSlot" -> slot;
            case "isStationModule" -> slot != null && parent != null;
            case "getParentStation" -> parent;
            case "getChildModulesCopy" -> new ArrayList<>(children);
            case "getAllWeapons" -> guns.stream().map(g -> g.api).toList();
            case "getOwner" -> owner;
            case "isAlive" -> alive;
            case "isHulk" -> !alive;
            case "wasRemoved" -> removed;
            default -> throw new AssertionError(m);
        });

        void attach(Unit mother) {
            parent = mother.ship;
            slot = proxy(WeaponSlotAPI.class, (p, m, a) -> null);
            mother.children.add(ship);
        }

        Gun gun(String tag, AIHints... hints) {
            Gun gun = new Gun(ship, tag, Set.of(hints));
            guns.add(gun);
            return gun;
        }

        void advance(float amount) {
            for (Gun gun : guns) gun.blocked = false;
            ((AdvanceableListener) listeners.get(0)).advance(amount);
        }

        void expect(Gun gun, float damage, float range, float flat) {
            var listener = (WeaponRangeModifier) listeners.get(0);
            check(listener.getWeaponRangePercentMod(ship, gun.api) == 0f
                    && listener.getWeaponRangeMultMod(ship, gun.api) == range
                    && listener.getWeaponRangeFlatMod(ship, gun.api) == flat, "range multiplier and flat");
            check(damage(gun.shot) == damage && damage(gun.beam) == damage, "projectile and beam damage");
        }

        float damage(Object attack) {
            MutableStat modifier = new MutableStat(1f);
            DamageAPI damage = proxy(DamageAPI.class, (p, m, a) -> {
                if ("getModifier".equals(m.getName())) return modifier;
                throw new AssertionError(m);
            });
            String id = ((DamageDealtModifier) listeners.get(0)).modifyDamageDealt(attack, target, damage, POINT, true);
            if (id == null ? !modifier.getMultMods().isEmpty() : modifier.getMultStatMod(id) == null)
                throw new AssertionError("Unexpected damage source " + id);
            return modifier.getModifiedValue();
        }
    }

    private static final class Gun {
        final WeaponAPI api;
        final DamagingProjectileAPI shot;
        final BeamAPI beam;
        boolean decorative, blocked;

        Gun(ShipAPI ship, String tag, Set<AIHints> hints) {
            var spec = proxy(WeaponSpecAPI.class, (p, m, a) -> switch (m.getName()) {
                case "hasTag" -> a[0].equals(tag);
                default -> throw new AssertionError(m);
            });
            api = proxy(WeaponAPI.class, (p, m, a) -> switch (m.getName()) {
                case "getShip" -> ship;
                case "getSpec" -> spec;
                case "hasAIHint" -> hints.contains(a[0]);
                case "isDecorative" -> decorative;
                case "setForceNoFireOneFrame" -> blocked = (boolean) a[0];
                default -> throw new AssertionError(m);
            });
            InvocationHandler weapon = (p, m, a) -> {
                if ("getWeapon".equals(m.getName())) return api;
                throw new AssertionError(m);
            };
            shot = proxy(DamagingProjectileAPI.class, weapon);
            beam = proxy(BeamAPI.class, weapon);
        }
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    private static void reject(Runnable invalid) {
        try {
            invalid.run();
            throw new AssertionError("Invalid rule was accepted");
        } catch (IllegalArgumentException expected) {
            checks++;
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
}
