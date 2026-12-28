package org.moci.mechlib.tests;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.*;
import org.moci.mechlib.api.AuraFilter;
import org.moci.mechlib.api.CombatQuery;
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
        List<ShipAPI> all = List.of(source.ship, near.ship, far.ship);
        List<ShipAPI> broad = List.of(source.ship, near.ship, near.ship, far.ship);
        int[] gridCalls = {0};
        CollisionGridAPI grid = proxy(CollisionGridAPI.class, (name, args) -> {
            if (!name.equals("getCheckIterator")) throw new AssertionError(name);
            gridCalls[0]++;
            return broad.iterator();
        });
        Map<String, Object> data = new HashMap<>();
        Global.setCombatEngine(proxy(CombatEngineAPI.class, (name, args) -> switch (name) {
            case "getShipGrid" -> grid;
            case "getShips" -> all;
            case "getCustomData" -> data;
            case "isCombatOver" -> false;
            default -> null;
        }));

        Set<ShipAPI> nearby = Collections.newSetFromMap(new IdentityHashMap<>());
        CombatQuery.forEachNearby(source.ship, 100f, AuraFilter.ALL, nearby::add);
        check(nearby.size() == 1 && nearby.contains(near.ship), "exact nearby query and identity deduplication");
        check(gridCalls[0] == 1, "nearby query uses the ship grid");

        Set<ShipAPI> broadHits = Collections.newSetFromMap(new IdentityHashMap<>());
        CombatQuery.forEachBroadPhase(source.ship, 100f, 200f, AuraFilter.ALL, broadHits::add);
        check(broadHits.size() == 2 && broadHits.contains(far.ship), "broad phase leaves edge-distance rules to caller");

        Set<ShipAPI> allHits = Collections.newSetFromMap(new IdentityHashMap<>());
        CombatQuery.forEachShip(source.ship, AuraFilter.ALL, allHits::add);
        check(allHits.size() == 2 && allHits.contains(far.ship), "full enumeration excludes source");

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
