package org.moci.mechlib.tests.turret;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.ModManagerAPI;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.loading.WeaponSlotAPI;
import data.hullmods.carrier.Moci_RefitSession;
import org.json.JSONArray;
import org.json.JSONObject;
import org.moci.mechlib.api.*;
import org.moci.mechlib.core.ContentRegistry;
import org.moci.mechlib.core.TransformRuntime;
import org.moci.mechlib.core.UnitCombatPlugin;

import java.nio.file.Path;
import java.util.*;

import static org.moci.mechlib.api.TransformAPI.*;
import static org.moci.mechlib.tests.turret.TurretFixture.*;

/** Exercise provider loading, combat plugin, real refit session and turret reservations in one JVM. */
public final class TransformRegression {
    private static int checks;
    private static final String CONFIG = """
            {"transformProfiles":{"mech":{
               "initialMode":"soldier", "dockingMode":"park", "turretMode":"soldier",
               "modes":[
                 {"id":"soldier","disabledSlots":["WING"], "statPercent":{"maxSpeed":-20}},
                 {"id":"fighter","transitionTime":2, "disabledSlots":["HAND"], "statPercent":{"maxSpeed":40}},
                 {"id":"park"}
               ]
            }}}
            """;

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    private static void load() throws Exception {
        var mods = fake(ModManagerAPI.class, (n,a) -> n.equals("isModEnabled"));
        var rows = new JSONArray().put(new JSONObject().put("modId", "fixture").put("config", "fixture.json"));
        var config = new JSONObject(CONFIG);
        Global.setSettings(fake(SettingsAPI.class, (n,a) -> switch (n) {
            case "getModManager" -> mods;
            case "getMergedSpreadsheetData" -> rows;
            case "loadJSON" -> config;
            default -> null;
        }));
        ContentRegistry.initialize();
        check(getProfile("mech").modes().size() == 3 && getProfile("host") == null, "provider loading");
        for (String invalid : List.of(CONFIG.replace("-20", "1e80"), CONFIG.replace("maxSpeed", "maxFeeling"),
                CONFIG.replace("\"transitionTime\":2", "\"transitionTime\":-1"),
                CONFIG.replace("\"dockingMode\":\"park\"", "\"dockingMode\":\"unknown\""),
                CONFIG.replace("\"id\":\"park\"", "\"id\":\"fighter\""))) {
            try {
                TransformRuntime.parse(new JSONObject(invalid));
                throw new AssertionError("accepted invalid transform profile " + invalid);
            } catch (IllegalArgumentException expected) {
                checks++;
            }
        }
    }

    private static WeaponAPI weapon(String slotId, Set<String> blocked) {
        var slot = fake(WeaponSlotAPI.class, (n,a) -> n.equals("getId") ? slotId : null);
        return fake(WeaponAPI.class, (n,a) -> switch (n) {
            case "getSlot" -> slot;
            case "setForceNoFireOneFrame" -> {
                if (!Boolean.TRUE.equals(a[0])) throw new AssertionError("cleared another mod's lock");
                yield blocked.add(slotId);
            }
            case "setForceDisabled", "disable", "repair" -> throw new AssertionError("permanent weapon change");
            default -> null;
        });
    }

    private static UnitCombatPlugin driver() {
        var plugin = new UnitCombatPlugin();
        plugin.init(Global.getCombatEngine());
        return plugin;
    }

    private static void modes() {
        var f = new TurretFixture();
        ShipAPI ship = f.ship;
        UnitCombatPlugin plugin = driver();
        Set<String> blocked = new HashSet<>();
        for (String id : List.of("HAND", "WING", "COMMON")) f.mech.weapons.add(weapon(id, blocked));
        check(getMode(f.host.api) == null && !requestMode(f.host.api, "fighter") && f.host.data.isEmpty(),
                "unregistered ships unaffected");
        List<String> changes = new ArrayList<>();
        TransformListener listener = new TransformListener() {
            @Override public void onModeChanged(ShipAPI s, String from, String to) {
                check(!requestMode(s, "park"), "listener recursion blocked");
                changes.add(from + ">" + to);
            }
            @Override public void onTransitionStarted(ShipAPI s, String from, String to) { changes.add("+" + to); }
            @Override public void onTransitionCancelled(ShipAPI s, String from, String to) { changes.add("-" + to); }
        };
        addListener(ship, listener);
        addListener(ship, listener);
        plugin.advance(.1f, List.of());
        check(blocked.equals(Set.of("WING")) && f.mech.speed.getPercentMod() == -20f, "initial weapons and stats");
        check(!requestMode(ship, "soldier") && !requestMode(ship, "bad") && !forceMode(ship, null), "invalid requests");
        check(requestMode(ship, "fighter") && !requestMode(ship, "park") && getTransitionLevel(ship) == 0f, "start");
        f.paused = true;
        plugin.advance(1f, List.of());
        check(getTransitionLevel(ship) == 0f, "paused");
        f.paused = false;
        blocked.clear();
        plugin.advance(.5f, List.of());
        check(isTransforming(ship) && "soldier".equals(getMode(ship)) && "fighter".equals(getTargetMode(ship))
                && getTransitionLevel(ship) == .25f, "progress and target");
        check(blocked.equals(Set.of("HAND", "WING")) && f.mech.speed.getPercentMod() == -5f, "slot union and blend");
        blocked.clear();
        plugin.advance(5f, List.of());
        check(!isTransforming(ship) && "fighter".equals(getMode(ship)) && getTransitionLevel(ship) == 1f, "commit");
        check(blocked.equals(Set.of("HAND")) && f.mech.speed.getPercentMod() == 40f
                && f.mech.speed.getPercentMods().size() == 1, "old modifier removed");
        check(requestMode(ship, "soldier") && !isTransforming(ship), "instant mode");
        requestMode(ship, "fighter");
        plugin.advance(.5f, List.of());
        f.mech.overloaded = true;
        plugin.advance(.5f, List.of());
        check(!requestMode(ship, "park") && !forceMode(ship, "park") && !isTransforming(ship)
                && f.mech.speed.getPercentMod() == -20f,
                "overload cancels in-flight effects");
        check(changes.equals(List.of("+fighter", "soldier>fighter", "fighter>soldier", "+fighter", "-fighter")),
                "listener ordering, no duplicate registration");
        removeListener(ship, listener);
        f.mech.overloaded = false;
        requestMode(ship, "fighter");
        plugin.advance(.5f, List.of());
        f.mech.landing = true;
        plugin.advance(.5f, List.of());
        check("park".equals(getMode(ship)) && !requestMode(ship, "soldier") && !forceMode(ship, "fighter")
                && f.mech.speed.isUnmodified() && changes.size() == 5, "landing snaps to third mode, lock and unsubscribe");
        f.mech.landing = false;
        check(forceMode(ship, "fighter") && !isTransforming(ship), "forced entry after landing");
        Moci_RefitSession.getOrCreate(ship);
        check(LandingAPI.isRefitting(ship) && !requestMode(ship, "soldier"), "refit blocks request before next tick");
        plugin.advance(.1f, List.of());
        check("park".equals(getMode(ship)), "refit forces docking mode");
    }

    private static void damagedHull() {
        var f = new TurretFixture();
        f.mech.dParent = "mech";
        var plugin = driver();
        plugin.advance(.1f, List.of());
        check(getProfile("mech_default_D") == getProfile("mech") && f.mech.speed.getPercentMod() == -20f,
                "combat driver starts the parent mode on a damaged hull");
        check(requestMode(f.ship, "fighter"), "damaged hull accepts mode requests");
        plugin.advance(2f, List.of());
        check("fighter".equals(getMode(f.ship)) && f.mech.speed.getPercentMod() == 40f,
                "damaged hull completes the transition");
    }

    private static void turret() {
        var f = low(.6f);
        var plugin = driver();
        forceMode(f.ship, "fighter");
        f.search();
        check(MechTurretAPI.isActive(f.ship), "turret reserved");
        plugin.advance(.1f, List.of());
        check("soldier".equals(getMode(f.ship)) && !requestMode(f.ship, "fighter"), "turret approach lock");
        f.listener().dock();
        check(!forceMode(f.ship, "park") && MechTurretAPI.release(f.ship)
                && requestMode(f.ship, "fighter"), "turret release");
    }

    private static void composite() {
        var f = new TurretFixture();
        CompositeUnitAPI.registerFrame("host", new CompositeProfile("PILOT", true, .25f, true, true));
        f.mech.parent = f.host.api;
        f.mech.stationSlot = fake(WeaponSlotAPI.class, (n,a) -> n.equals("getId") ? "PILOT" : null);
        var plugin = driver();
        plugin.advance(.1f, List.of());
        check("park".equals(getMode(f.ship)) && !requestMode(f.ship, "fighter"), "attached core lock");
        f.mech.parent = null;
        f.mech.stationSlot = null;
        check(requestMode(f.ship, "fighter"), "detached core can transform");
        plugin.advance(.5f, List.of());
        check(getTransitionLevel(f.ship) == .25f, "detached core progress");
    }

    private static void javaProfile() {
        var f = new TurretFixture();
        var plugin = driver();
        var slots = new HashSet<>(Set.of("HAND"));
        var effect = new ModeEffect() {
            public void apply(MutableShipStatsAPI stats, String id, float level) {
                stats.getMaxSpeed().modifyFlat(id, level * 50f);
            }
            public void unapply(MutableShipStatsAPI stats, String id) { stats.getMaxSpeed().unmodify(id); }
        };
        registerHull("mech", new TransformProfile("off", List.of(new TransformMode("off", 0, Set.of(), null),
                new TransformMode("on", 1, slots, effect)), null, null, (s,id,t) -> "on"));
        slots.clear();
        check(getProfile("mech").modes().get("on").disabledSlots().contains("HAND"), "immutable slots");
        f.player = f.ship;
        plugin.advance(.5f, List.of());
        check(!isTransforming(f.ship), "manual player left alone");
        f.autopilot = true;
        plugin.advance(.5f, List.of());
        check(isTransforming(f.ship) && f.mech.speed.getModifiedValue() == 125f, "autopilot and Java effect");
        plugin.advance(.5f, List.of());
        setPolicy(f.ship, (s,id,t) -> "off");
        plugin.advance(.5f, List.of());
        check("off".equals(getMode(f.ship)) && f.mech.speed.isUnmodified(), "policy replacement");
        setPolicy(f.ship, null);
        forceMode(f.ship, "on");
        plugin.advance(.5f, List.of());
        check(f.mech.speed.getModifiedValue() == 150f, "policy disabled");
        f.ships.remove(f.ship);
        plugin.advance(.5f, List.of());
        check(f.mech.speed.isUnmodified() && "off".equals(getMode(f.ship)), "despawn cleanup and fresh state");
    }

    public static void main(String[] args) throws Exception {
        for (Class<?> type : List.of(TransformAPI.class, TransformRuntime.class, UnitCombatPlugin.class)) {
            Path loaded = Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
            check(loaded.toRealPath().equals(Path.of(args[0]).toRealPath()), "wrong JAR for " + type);
        }
        load();
        damagedHull();
        modes();
        turret();
        composite();
        javaProfile();
        System.out.println("Transform regression passed: " + checks + " checks");
    }
}
