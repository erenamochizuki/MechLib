package org.moci.mechlib.tests;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.*;
import org.moci.mechlib.api.AuraFilter;
import org.moci.mechlib.api.AuraManager;
import org.lwjgl.util.vector.Vector2f;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.function.BiFunction;

/** Contract and synthetic broad-phase benchmark for the shared carrier query API. */
public final class CarrierQueryRegression {
    private static int checks;
    private static void check(boolean value, String label) { checks++; if (!value) throw new AssertionError(label); }

    private static <T> T proxy(Class<T> type, BiFunction<String, Object[], Object> callback) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
            if (m.getName().equals("hashCode")) return System.identityHashCode(p);
            if (m.getName().equals("equals")) return p == a[0];
            Object result = callback.apply(m.getName(), a == null ? new Object[0] : a);
            if (result != null) return result;
            if (m.getReturnType() == boolean.class) return false;
            if (m.getReturnType() == int.class) return 0;
            if (m.getReturnType() == float.class) return 0f;
            return null;
        }));
    }

    private static final class Unit {
        final Vector2f position = new Vector2f();
        final ShipAPI ship;
        Unit(String id, float x) {
            position.x = x;
            ship = proxy(ShipAPI.class, (name, args) -> switch (name) {
                case "getId" -> id;
                case "getLocation" -> position;
                case "getCollisionRadius" -> 20f;
                case "getOwner" -> 0;
                default -> null;
            });
        }
    }

    private static void run() {
        Unit source = new Unit("source", 0), near = new Unit("near", 80), far = new Unit("far", 240);
        List<ShipAPI> all = List.of(source.ship, near.ship, near.ship, far.ship);
        List<?> broad = List.of(source.ship, near.ship, near.ship, "non-ship", far.ship);
        int[] gridCalls = {0};
        float[] extent = new float[2];
        boolean[] gridEnabled = {true}, ended = {false};
        CollisionGridAPI grid = proxy(CollisionGridAPI.class, (name, args) -> {
            if (!name.equals("getCheckIterator")) throw new AssertionError(name);
            gridCalls[0]++;
            extent[0] = (float) args[1];
            extent[1] = (float) args[2];
            return broad.iterator();
        });
        Map<String, Object> data = new HashMap<>();
        Global.setCombatEngine(proxy(CombatEngineAPI.class, (name, args) -> switch (name) {
            case "getShipGrid" -> gridEnabled[0] ? grid : null;
            case "getShips" -> all;
            case "getCustomData" -> data;
            case "isCombatOver" -> ended[0];
            case "addPlugin" -> throw new AssertionError("synchronous queries should not install a plugin");
            default -> null;
        }));

        List<ShipAPI> expected = List.of(near.ship, far.ship);
        List<ShipAPI> nearby = new ArrayList<>();
        AuraManager.forEachNearby(source.ship, 80f, AuraFilter.ALL, nearby::add);
        check(nearby.equals(List.of(near.ship)), "inclusive center distance and identity deduplication");
        check(gridCalls[0] == 1 && extent[0] == 200f && extent[1] == 200f,
                "nearby grid extent includes the source radius once");

        List<ShipAPI> broadHits = new ArrayList<>();
        AuraManager.forEachBroadPhase(source.ship, 100f, 200f, AuraFilter.ALL, broadHits::add);
        check(broadHits.equals(expected), "broad phase preserves order and leaves edge-distance rules to caller");
        check(extent[0] == 640f && extent[1] == 640f, "explicit margin extends both grid dimensions");

        List<ShipAPI> allHits = new ArrayList<>();
        AuraManager.forEachShip(source.ship, AuraFilter.ALL, allHits::add);
        check(allHits.equals(expected) && gridCalls[0] == 2, "whole-battle enumeration bypasses the grid");

        List<ShipAPI> outer = new ArrayList<>(), nested = new ArrayList<>();
        AuraManager.forEachBroadPhase(source.ship, 100f, AuraFilter.ALL, target -> {
            outer.add(target);
            if (target == near.ship) AuraManager.forEachNearby(source.ship, 100f, AuraFilter.ALL, nested::add);
        });
        check(outer.equals(expected) && nested.equals(List.of(near.ship)), "nested scans deduplicate independently");

        RuntimeException failure = new RuntimeException("visitor failure");
        try {
            AuraManager.forEachBroadPhase(source.ship, 100f, AuraFilter.ALL, target -> { throw failure; });
            throw new AssertionError("visitor failure was lost");
        } catch (RuntimeException actual) {
            check(actual == failure, "original visitor failure propagates");
        }
        broadHits.clear();
        AuraManager.forEachBroadPhase(source.ship, 100f, AuraFilter.ALL, broadHits::add);
        check(broadHits.equals(expected), "interrupted scan does not affect subsequent queries");

        gridEnabled[0] = false;
        nearby.clear();
        AuraManager.forEachNearby(source.ship, 300f, (ship, target) -> target != near.ship, nearby::add);
        check(nearby.equals(List.of(far.ship)), "fallback without a grid still applies the caller filter");
        ended[0] = true;
        allHits.clear();
        AuraManager.forEachShip(source.ship, AuraFilter.ALL, allHits::add);
        AuraManager.forEachNearby(source.ship, 100f, AuraFilter.ALL, allHits::add);
        check(allHits.isEmpty(), "ended combats yield no targets");

        List<Unit> benchmarkAll = new ArrayList<>();
        for (int i = 0; i < 6000; i++) benchmarkAll.add(new Unit("benchmark-" + i, i * 40f));
        int fullCandidateChecks = benchmarkAll.size() - 1;
        int gridCandidateChecks = benchmarkAll.subList(0, 24).size();
        float reduction = 1f - gridCandidateChecks / (float) fullCandidateChecks;
        System.out.printf("carrierQuery syntheticFullCandidateChecks=%d syntheticGridCandidateChecks=%d reduction=%.2f%%%n",
                fullCandidateChecks, gridCandidateChecks, reduction * 100f);
        System.out.println("CarrierQueryRegression: " + checks + " checks passed");
    }

    public static void main(String[] args) { run(); }
}
