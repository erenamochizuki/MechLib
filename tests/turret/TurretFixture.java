package org.moci.mechlib.tests.turret;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.ModManagerAPI;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.SoundPlayerAPI;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.graphics.SpriteAPI;
import com.fs.starfarer.api.loading.WeaponSlotAPI;
import data.hullmods.mechturret.Moci_MechTurretMode;
import data.scripts.ships.ai.Moci_MechTurretAI;
import org.lwjgl.util.vector.Vector2f;
import org.moci.mechlib.api.MechTurretAPI;

import java.awt.Color;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.function.BiFunction;

/** One battle per case. Only engine interfaces are faked. */
final class TurretFixture {
    // Exceeds both random search intervals (0.8 to 1.25 seconds).
    static final float SEARCH = 1.4f;
    final Hull mech = new Hull("mech", ShipAPI.HullSize.FRIGATE);
    final Hull host = new Hull("host", ShipAPI.HullSize.DESTROYER);
    final ShipAPI ship = mech.api;
    final List<ShipAPI> ships = new ArrayList<>(List.of(ship, host.api));
    final Map<String, Object> engineData = new HashMap<>();
    final Map<String, Sprite> sprites = new HashMap<>();
    final Vector2f anchor = new Vector2f();
    final ViewportAPI viewport = fake(ViewportAPI.class, (n, a) -> n.equals("getAlphaMult") ? 1f : null);
    CombatLayeredRenderingPlugin effect;
    ShipAPI player;
    boolean paused;
    boolean autopilot;
    float time;

    TurretFixture() {
        host.position.set(100f, 80f);
        ModManagerAPI mods = fake(ModManagerAPI.class, (n, a) -> null); // LunaLib disabled
        Global.setSettings(fake(SettingsAPI.class, (n, a) -> switch (n) {
            case "getModManager" -> mods;
            case "getSprite" -> sprites.computeIfAbsent(a[0] + "/" + a[1], key -> new Sprite()).api;
            default -> null;
        }));
        Global.setSoundPlayer(fake(SoundPlayerAPI.class, (n, a) -> null));
        CombatUIAPI ui = fake(CombatUIAPI.class, (n, a) -> n.equals("isAutopilotOn") && autopilot);
        Global.setCombatEngine(fake(CombatEngineAPI.class, (n, a) -> switch (n) {
            case "getShips" -> ships;
            case "getPlayerShip" -> player;
            case "isUIAutopilotOn" -> !autopilot; // RC8 inverts CombatUIAPI.isAutopilotOn().
            case "getCombatUI" -> ui;
            case "isPaused" -> paused;
            case "getCustomData" -> engineData;
            case "isEntityInPlay" -> ships.contains(a[0]);
            case "getTotalElapsedTime" -> time;
            case "addLayeredRenderingPlugin" -> {
                effect = (CombatLayeredRenderingPlugin) a[0];
                yield fake(CombatEntityAPI.class, (method, args) -> method.equals("getLocation") ? anchor : null);
            }
            default -> null;
        }));
    }

    static TurretFixture low(float hull) {
        var f = new TurretFixture();
        f.mech.mods.addAll(List.of("mechlib_mobile_suit", MechTurretAPI.HULLMOD_ID,
                Moci_MechTurretMode.AI_MODE_LOW_HULLMOD_ID));
        f.mech.hull = hull;
        return f;
    }

    Moci_MechTurretAI.dockListener listener() {
        return Moci_MechTurretAI.getMechDockListener(ship);
    }

    // The real constructor requires a concrete engine Ship. Seed only the two references that
    // Ship.setShipAI would have produced. The JAR handles takeover, release and restoration.
    void simulateInstalledApproachAI() {
        if (!listener().hasTarget() || mech.ai == null) throw new AssertionError("Expected an AI approach");
        var type = Moci_MechTurretAI.dockListener.class;
        var installed = fake(ShipAIPlugin.class, (n, a) -> null);
        try {
            var lookup = MethodHandles.privateLookupIn(type, MethodHandles.lookup());
            lookup.findVarHandle(type, "originalAI", ShipAIPlugin.class).set(listener(), mech.ai);
            lookup.findVarHandle(type, "installedAI", ShipAIPlugin.class).set(listener(), installed);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Check the JAR version and approach AI fixture fields", e);
        }
        mech.ai = installed;
    }

    void advance(float seconds) {
        time += seconds;
        listener().advance(seconds);
    }

    void search() {
        advance(SEARCH);
    }

    static final class Hull {
        final ShipAPI api;
        final Set<String> mods = new HashSet<>();
        final Set<String> tags = new HashSet<>();
        final Map<String, Object> data = new HashMap<>();
        final List<Object> listeners = new ArrayList<>();
        final List<WeaponAPI> weapons = new ArrayList<>();
        final Vector2f position = new Vector2f();
        final Vector2f firstDeck = new Vector2f(105f, 97f);
        final Vector2f secondDeck = new Vector2f(90f, 65f);
        float deckFacing = 145f;
        final StatBonus ballistic = new StatBonus();
        final StatBonus energy = new StatBonus();
        final MutableStat speed = new MutableStat(100f);
        float hull = 1f;
        float deploymentHull = 1f;
        int decks;
        int aiWrites;
        int launches;
        boolean liftingOff;
        boolean landing;
        boolean overloaded;
        boolean phased;
        boolean controlsLocked;
        CollisionClass collision = CollisionClass.SHIP;
        ShipAIPlugin ai = fake(ShipAIPlugin.class, (n, a) -> null);
        ShipAPI target;
        ShipAPI parent;
        WeaponSlotAPI stationSlot;
        String dParent;
        ShipHullSpecAPI parentHull;

        Hull(String id, ShipAPI.HullSize size) {
            var turret = fake(WeaponSlotAPI.class, (n, a) -> switch (n) {
                case "getId" -> "TURRET";
                case "getArc" -> 80f;
                case "computeMidArcAngle" -> 120f;
                case "isTurret" -> true;
                case "getSlotSize" -> WeaponAPI.WeaponSize.LARGE;
                case "getWeaponType" -> WeaponAPI.WeaponType.ENERGY;
                case "computePosition" -> position;
                default -> null;
            });
            var deck = fake(WeaponSlotAPI.class, (n, a) -> switch (n) {
                case "getId" -> "DECK";
                case "computePosition" -> firstDeck;
                case "computeMidArcAngle" -> deckFacing;
                default -> null;
            });
            var spare = fake(WeaponSlotAPI.class, (n, a) -> switch (n) {
                case "getId" -> "SPARE";
                case "computePosition" -> secondDeck;
                case "computeMidArcAngle" -> deckFacing + 90f;
                default -> null;
            });
            var variant = fake(ShipVariantAPI.class, (n, a) -> switch (n) {
                case "getHullMods" -> mods;
                case "hasHullMod" -> mods.contains(a[0]);
                case "getLaunchBaysSlotIds" -> decks > 1 ? List.of("DECK", "SPARE") : List.of("DECK");
                case "getSlot" -> "DECK".equals(a[0]) ? deck : "SPARE".equals(a[0]) ? spare : turret;
                default -> null;
            });
            var spec = fake(ShipHullSpecAPI.class, (n, a) -> switch (n) {
                case "getHullSize" -> size;
                case "getHullId" -> dParent == null ? id : id + "_default_D";
                case "getDParentHullId" -> dParent;
                case "getDParentHull" -> parentHull;
                case "getAllWeaponSlotsCopy" -> List.of(turret);
                case "getFighterBays" -> decks;
                default -> null;
            });
            var stats = fake(MutableShipStatsAPI.class, (n, a) -> switch (n) {
                case "getBallisticWeaponRangeBonus" -> ballistic;
                case "getEnergyWeaponRangeBonus" -> energy;
                case "getMaxSpeed" -> speed;
                default -> null;
            });
            var flux = fake(FluxTrackerAPI.class, (n, a) -> n.equals("isOverloaded") ? overloaded : null);
            var engines = fake(ShipEngineControllerAPI.class, (n, a) -> null);
            api = fake(ShipAPI.class, (n, a) -> switch (n) {
                case "getName", "getId" -> id;
                case "getHullSize" -> size;
                case "getHullSpec" -> spec;
                case "getParentStation" -> parent;
                case "getStationSlot" -> stationSlot;
                case "getVariant" -> variant;
                case "getMutableStats" -> stats;
                case "getEngineController" -> engines;
                case "getFluxTracker" -> flux;
                case "getLocation" -> position;
                case "getCustomData" -> data;
                case "setCustomData" -> data.put((String) a[0], a[1]);
                case "removeCustomData" -> data.remove(a[0]);
                case "addTag" -> tags.add((String) a[0]);
                case "removeTag" -> tags.remove(a[0]);
                case "getHullLevel" -> hull;
                case "getHitpoints" -> hull * 100f;
                case "getHullLevelAtDeployment" -> deploymentHull;
                case "getCurrentCR", "getCRAtDeployment", "getExtraAlphaMult2" -> 1f;
                case "getMaxSpeed" -> 100f;
                case "getNumFighterBays" -> decks;
                case "getAllWeapons" -> weapons;
                case "isAlive" -> hull > 0f;
                case "isLiftingOff" -> liftingOff;
                case "isLanding" -> landing;
                case "setAnimatedLaunch" -> launches++;
                case "isPhased" -> phased;
                case "setPhased" -> phased = (boolean) a[0];
                case "controlsLocked" -> controlsLocked;
                case "setControlsLocked" -> controlsLocked = (boolean) a[0];
                case "getCollisionClass" -> collision;
                case "setCollisionClass" -> collision = (CollisionClass) a[0];
                case "getShipTarget" -> target;
                case "setShipTarget" -> target = (ShipAPI) a[0];
                case "getShipAI" -> ai;
                case "setShipAI" -> { aiWrites++; yield ai = (ShipAIPlugin) a[0]; }
                case "addListener" -> listeners.add(a[0]);
                case "removeListenerOfClass" -> listeners.removeIf(((Class<?>) a[0])::isInstance);
                case "getListeners" -> listeners.stream().filter(((Class<?>) a[0])::isInstance).toList();
                case "hasListenerOfClass" -> listeners.stream().anyMatch(((Class<?>) a[0])::isInstance);
                default -> null;
            });
        }
    }

    static final class Sprite {
        final List<Float> angles = new ArrayList<>();
        float x, y, width, height, angle, alpha;
        Color color;
        boolean additive;
        int normalDraws, glowDraws;
        final SpriteAPI api = fake(SpriteAPI.class, (n, a) -> {
            switch (n) {
                case "getWidth", "getHeight" -> { return 240f; }
                case "setSize" -> { width = (float) a[0]; height = (float) a[1]; }
                case "setAngle" -> angle = (float) a[0];
                case "setAlphaMult" -> alpha = (float) a[0];
                case "setColor" -> color = (Color) a[0];
                case "setAdditiveBlend" -> additive = true;
                case "setNormalBlend" -> additive = false;
                case "renderAtCenter" -> {
                    x = (float) a[0]; y = (float) a[1];
                    if (additive) { glowDraws++; angles.add(angle); }
                    else normalDraws++;
                }
            }
            return null;
        });
    }

    static <T> T fake(Class<T> type, BiFunction<String, Object[], Object> handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            String name = method.getName();
            if (name.equals("equals")) return proxy == args[0];
            if (name.equals("hashCode")) return System.identityHashCode(proxy);
            if (name.equals("toString")) return type.getSimpleName();
            Object result = handler.apply(name, args);
            if (result != null) return result;
            Class<?> r = method.getReturnType();
            if (r == boolean.class) return false;
            if (r == float.class) return 0f;
            if (r == int.class) return 0;
            if (r == List.class) return List.of();
            return null;
        }));
    }
}
