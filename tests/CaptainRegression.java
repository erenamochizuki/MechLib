package org.moci.mechlib.tests;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.ModManagerAPI;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.DynamicStatsAPI;
import data.hullmods.combatsquad.Moci_CaptainMachine;
import org.json.JSONArray;
import org.json.JSONObject;
import org.lwjgl.util.vector.Vector2f;

import java.awt.Color;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BiFunction;

/** Real hullmod, plugins and stat math. Only the engine, units, HUD and provider discovery are fixtures. */
public final class CaptainRegression {
    private static final String ID = "Moci_CaptainMachine";
    private static final float STEP = 1f / 60f;
    private static int checks;
    private static final List<String> failures = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        var loaded = Moci_CaptainMachine.class.getProtectionDomain().getCodeSource().getLocation();
        if (!Files.isSameFile(Path.of(loaded.toURI()), Path.of(args[0]))) throw new AssertionError(loaded);
        String text = Files.readString(Path.of("data/config/mechlib/text.json"));
        var config = new JSONObject(Files.readString(Path.of("data/config/mechlib/moci_mechlib.json")))
                .put("supportClasses", new JSONObject().put("alpha", new JSONArray().put("escort")));
        var providers = new JSONArray().put(new JSONObject().put("modId", "moci_mechlib").put("config", "test"));
        var mods = stub(ModManagerAPI.class, (n, a) -> n.equals("isModEnabled") ? true : null);
        Global.setSettings(stub(SettingsAPI.class, (n, a) -> switch (n) {
            case "getModManager" -> mods;
            case "getMergedSpreadsheetData" -> providers;
            case "loadJSON" -> config;
            case "loadText" -> text;
            case "getColor" -> Color.WHITE;
            default -> null;
        }));
        // Identical 10s workloads for both binaries, independent of correctness tests below.
        measure(1);
        measure(8);
        if (args[1].equals("test")) {
            boundaryAndHud();
            overlapAndRemoval();
            hullmodDisabled();
            bonuses();
        }
        if (!failures.isEmpty()) throw new AssertionError(failures.size() + "/" + checks
                + " checks failed\n" + String.join("\n", failures));
        System.out.println("CaptainRegression " + args[1] + ": " + checks + " checks passed");
    }

    private static <T> T stub(Class<T> type, BiFunction<String, Object[], Object> callback) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
            if (m.getName().equals("hashCode")) return System.identityHashCode(p);
            if (m.getName().equals("equals")) return p == a[0];
            Object result = callback.apply(m.getName(), a);
            if (result != null) return result;
            if (m.getReturnType() == float.class) return 0f;
            if (m.getReturnType() == int.class) return 0;
            if (m.getReturnType() == boolean.class) return false;
            return null;
        }));
    }

    private static void check(boolean ok, String label) {
        checks++;
        if (!ok) failures.add(label);
    }

    private static void near(float expected, float actual, String label) {
        check(Math.abs(expected - actual) < 0.0002f, label + " expected " + expected + " got " + actual);
    }

    // Count mutation requests, including requests that MutableStat internally short-circuits.
    // Its two-argument overloads delegate to these three-argument forms.
    private static final class Stat extends MutableStat {
        int writes;
        Stat() { super(100f); }
        @Override public void modifyPercent(String id, float v, String s) { writes++; super.modifyPercent(id, v, s); }
        @Override public void modifyMult(String id, float v, String s) { writes++; super.modifyMult(id, v, s); }
        @Override public void modifyFlat(String id, float v, String s) { writes++; super.modifyFlat(id, v, s); }
        @Override public void unmodify(String id) { writes++; super.unmodify(id); }
    }

    private static final class Bonus extends StatBonus {
        int writes;
        @Override public void modifyFlat(String id, float v, String s) { writes++; super.modifyFlat(id, v, s); }
        @Override public void unmodify(String id) { writes++; super.unmodify(id); }
    }

    private static final class Unit {
        final ShipAPI ship;
        final Vector2f pos = new Vector2f();
        final Map<String, Stat> attributes = new HashMap<>();
        final Map<String, Bonus> bonuses = new HashMap<>();
        final Map<String, Object> custom = new HashMap<>();
        final DynamicStatsAPI dynamic = stub(DynamicStatsAPI.class, (n, a) ->
                bonuses.computeIfAbsent((String) a[0], k -> new Bonus()));
        final MutableShipStatsAPI stats = stub(MutableShipStatsAPI.class, (n, a) ->
                n.equals("getDynamic") ? dynamic : attributes.computeIfAbsent(n, k -> new Stat()));
        boolean alive = true;
        boolean installed;
        boolean suppressed;
        int owner;

        Unit(String id, String hull, boolean captain) {
            installed = captain;
            var spec = stub(ShipHullSpecAPI.class, (n, a) -> switch (n) {
                case "getBaseHullId", "getHullId" -> hull;
                default -> null;
            });
            var variant = stub(ShipVariantAPI.class, (n, a) -> switch (n) {
                case "hasHullMod" -> installed && ID.equals(a[0]);
                case "getSuppressedMods" -> suppressed ? Set.of(ID) : Set.of();
                default -> null;
            });
            ship = stub(ShipAPI.class, (n, a) -> switch (n) {
                case "getId" -> id;
                case "getVariant" -> variant;
                case "getOwner" -> owner;
                case "getHullSpec" -> spec;
                case "getCustomData" -> custom;
                case "setCustomData" -> custom.put((String) a[0], a[1]);
                case "removeCustomData" -> custom.remove(a[0], a.length > 1 ? a[1] : custom.get(a[0]));
                case "getLocation" -> pos;
                case "isAlive" -> alive;
                case "isHulk" -> !alive;
                case "getMutableStats" -> stats;
                default -> null;
            });
        }

        int writes() {
            return attributes.values().stream().mapToInt(v -> v.writes).sum()
                    + bonuses.values().stream().mapToInt(v -> v.writes).sum();
        }

        void mobility(float value, String label) {
            near(value, stats.getMaxSpeed().getModifiedValue(), label + " speed");
            near(value, stats.getAcceleration().getModifiedValue(), label + " acceleration");
            near(value, stats.getDeceleration().getModifiedValue(), label + " braking");
            near(value, stats.getMaxTurnRate().getModifiedValue(), label + " turn");
            near(value, stats.getTurnAcceleration().getModifiedValue(), label + " turn acceleration");
        }
    }

    private static final class Battle {
        final Moci_CaptainMachine mod = new Moci_CaptainMachine();
        final List<Unit> captains = new ArrayList<>();
        final List<ShipAPI> ships = new ArrayList<>();
        final Map<String, Object> data = new HashMap<>();
        final List<EveryFrameCombatPlugin> plugins = new ArrayList<>();
        final Map<Object, String> hud = new HashMap<>();
        int gridQueries, shipLists;
        float time;
        boolean paused;
        Unit player;

        Battle() {
            mod.init(stub(com.fs.starfarer.api.loading.HullModSpecAPI.class,
                    (n, a) -> n.equals("getId") ? ID : null));
            var grid = stub(CollisionGridAPI.class, (n, a) -> {
                if (!n.equals("getCheckIterator")) throw new AssertionError(n);
                gridQueries++;
                return ships.iterator(); // broad phase includes out-of-range candidates
            });
            Global.setCombatEngine(stub(CombatEngineAPI.class, (n, a) -> switch (n) {
                case "getShipGrid" -> grid;
                case "getShips" -> { shipLists++; yield ships; }
                case "isEntityInPlay" -> ships.contains(a[0]);
                case "isPaused" -> paused;
                case "getTotalElapsedTime" -> time;
                case "getElapsedInLastFrame" -> paused ? 0f : STEP;
                case "getPlayerShip" -> player == null ? null : player.ship;
                case "getCustomData" -> data;
                case "maintainStatusForPlayerShip" -> hud.put(a[0], (String) a[3]);
                case "addPlugin" -> {
                    var plugin = (EveryFrameCombatPlugin) a[0];
                    plugins.add(plugin);
                    plugin.init(Global.getCombatEngine());
                    yield null;
                }
                case "removePlugin" -> plugins.remove(a[0]);
                default -> null;
            }));
        }

        Unit add(String hull, boolean captain) {
            Unit unit = new Unit("unit-" + ships.size(), hull, captain);
            ships.add(unit.ship);
            if (captain) {
                captains.add(unit);
                mod.applyEffectsBeforeShipCreation(HullSize.FRIGATE, unit.stats, ID);
            }
            return unit;
        }

        void frames(int count) {
            for (int i = 0; i < count; i++) {
                hud.clear();
                float dt = paused ? 0f : STEP;
                time += dt;
                for (Unit c : captains) {
                    if (c.alive && c.installed && !c.suppressed && ships.contains(c.ship)) mod.advanceInCombat(c.ship, dt);
                }
                for (var p : List.copyOf(plugins)) p.advance(dt, List.of());
            }
        }
    }

    private static void hullmodDisabled() {
        Battle b = new Battle();
        Unit captain = b.add("alpha", true), escort = b.add("escort", false);
        b.frames(60);
        escort.mobility(130, "active hullmod");
        captain.suppressed = true;
        b.frames(1);
        escort.mobility(100, "suppressed captain");
        check(b.plugins.isEmpty(), "suppressed captain released");
        captain.suppressed = false;
        b.frames(60);
        escort.mobility(130, "restored hullmod");
        captain.installed = false;
        b.frames(1);
        escort.mobility(100, "captain hullmod removed");
        check(b.plugins.isEmpty(), "removed hullmod released");
    }

    private static void boundaryAndHud() {
        Battle b = new Battle();
        Unit captain = b.add("alpha", true), escort = b.add("escort", false);
        Unit enemy = b.add("alpha", false), other = b.add("unrelated", false);
        enemy.owner = 1;
        b.player = escort;
        escort.pos.x = 1499.99f;
        b.frames(60);
        escort.mobility(130, "inside");
        enemy.mobility(100, "enemy");
        other.mobility(100, "unrelated hull");
        check(b.hud.containsKey(Moci_CaptainMachine.STATUS_KEY_WINGMAN), "wingman status inside");
        check(b.plugins.size() == 1, "one combat plugin after repeated advances");
        check(b.data.get(Moci_CaptainMachine.CM_DATA_KEY + "_" + captain.ship.getId())
                        instanceof Moci_CaptainMachine.CaptainMachineData,
                "legacy engine customData key retained");
        check(Moci_CaptainMachine.STATUS_KEY != null && Moci_CaptainMachine.STATUS_KEY_EFFECTS != null
                        && Moci_CaptainMachine.STATUS_KEY_WINGMAN != null,
                "legacy HUD keys retained");
        b.paused = true;
        int scans = b.gridQueries + b.shipLists, writes = escort.writes() + captain.writes();
        escort.pos.x = 1500;
        b.frames(60);
        escort.mobility(130, "paused");
        check(scans == b.gridQueries + b.shipLists && writes == escort.writes() + captain.writes(),
                "pause must not scan or write stats");
        b.paused = false;
        b.frames(1);
        escort.mobility(100, "exact boundary");
        check(!b.hud.containsKey(Moci_CaptainMachine.STATUS_KEY_WINGMAN), "wingman status outside");
        near(95f, captain.stats.getHullDamageTakenMult().getModifiedValue(), "support lost at exact boundary");
        escort.pos.x = 1500.01f;
        b.frames(60);
        escort.mobility(100, "outside");
        escort.pos.x = 100;
        b.frames(60);
        escort.mobility(130, "re-entry");
        escort.owner = 1;
        b.frames(60);
        escort.mobility(100, "changed allegiance");
        escort.owner = 0;
        b.frames(60);
        escort.mobility(130, "ally again");
        b.ships.remove(escort.ship);
        b.frames(60);
        escort.mobility(100, "recipient removed");
    }

    private static void overlapAndRemoval() {
        for (boolean kill : new boolean[]{false, true}) {
            Battle b = new Battle();
            Unit a = b.add("alpha", true), c = b.add("alpha", true), wing = b.add("alpha", false);
            a.pos.x = -1200;
            c.pos.x = 1200;
            wing.stats.getMaxSpeed().modifyPercent("unrelated", 7f);
            b.frames(60);
            near(137, wing.stats.getMaxSpeed().getModifiedValue(), "two captains, one bonus");
            near(91.2f, a.stats.getHullDamageTakenMult().getModifiedValue(), "support for captain A");
            near(91.2f, c.stats.getHullDamageTakenMult().getModifiedValue(), "support for captain B");
            check(b.plugins.size() == 1, "one shared plugin for overlapping captains");
            int writes = wing.writes();
            b.ships.remove(a.ship);
            b.frames(1);
            near(137, wing.stats.getMaxSpeed().getModifiedValue(), "one captain left");
            check(writes == wing.writes(), "no remove/reapply during handoff");
            near(95f, a.stats.getHullDamageTakenMult().getModifiedValue(), "former captain A's base only");
            near(91.2f, c.stats.getHullDamageTakenMult().getModifiedValue(), "captain B still supported");
            if (kill) c.alive = false;
            else b.ships.remove(c.ship);
            b.frames(1);
            near(107, wing.stats.getMaxSpeed().getModifiedValue(), "last captain " + (kill ? "dead" : "removed"));
            near(100, wing.stats.getAcceleration().getModifiedValue(), "no residual acceleration");
            check(wing.stats.getMaxSpeed().getPercentStatMod("unrelated") != null, "other source retained");
            check(b.plugins.isEmpty() && b.data.isEmpty(), "empty battle releases manager and captain data");
            b.add("alpha", true);
            b.frames(60);
            near(137, wing.stats.getMaxSpeed().getModifiedValue(), "new captain following cleanup");
        }
    }

    private static void bonuses() {
        Battle b = new Battle();
        Unit captain = b.player = b.add("alpha", true);
        String[] reduction = {"5", "8.8", "12.6", "16.4", "20.2", "24", "24"};
        for (int i = 0; i < reduction.length; i++) {
            if (i > 0) b.add("alpha", false);
            b.frames(60);
            near(100 - Float.parseFloat(reduction[i]), captain.stats.getHullDamageTakenMult().getModifiedValue(),
                    "incoming damage with " + i + " allies");
            if (i > 0) {
                String status = b.hud.getOrDefault(Moci_CaptainMachine.STATUS_KEY_EFFECTS, "");
                check(status.contains("减伤+" + reduction[i] + "%"), "captain HUD with " + i + " allies: " + status);
            } else check(!b.hud.containsKey(Moci_CaptainMachine.STATUS_KEY_EFFECTS), "no support");
        }
        check("24%".equals(b.mod.getDescriptionParam(6, HullSize.FRIGATE)), "legacy description getter");
        List<String> rows = new ArrayList<>();
        var tip = stub(TooltipMakerAPI.class, (n, a) -> {
            if (n.equals("addRow")) rows.add(Arrays.deepToString(a));
            return null;
        });
        b.mod.addPostDescriptionSection(tip, HullSize.FRIGATE, null, 400f, true);
        check(rows.stream().anyMatch(r -> r.contains("伤害减免") && r.contains("+3.8%") && r.contains("+24%")),
                "captain tooltip");
    }

    private static void measure(int count) {
        Battle b = new Battle();
        List<Unit> units = new ArrayList<>();
        for (int i = 0; i < count + 16; i++) {
            Unit u = b.add("alpha", i < count);
            u.pos.x = 40f * i;
            units.add(u);
        }
        b.player = units.get(0);
        int before = units.stream().mapToInt(Unit::writes).sum();
        b.frames(600);
        int writes = units.stream().mapToInt(Unit::writes).sum() - before;
        System.out.printf("captains=%d wings=16 frames=600 gridQueries=%d shipLists=%d statWrites=%d%n",
                count, b.gridQueries, b.shipLists, writes);
        for (int i = count; i < units.size(); i++) units.get(i).mobility(130, "steady state wing " + i);
    }
}
