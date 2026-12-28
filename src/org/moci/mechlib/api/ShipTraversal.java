package org.moci.mechlib.api;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/** Shared ship discovery for aura refreshes and synchronous queries. */
final class ShipTraversal {
    private static final String KEY = "org.moci.mechlib.queryScratch";
    private final Set<ShipAPI> seen = Collections.newSetFromMap(new IdentityHashMap<>());

    private ShipTraversal() {}

    // Keep one empty scratch set per engine. A nested query cannot borrow a set in use.
    private static Set<ShipAPI> scratch(CombatEngineAPI engine) {
        ShipTraversal cache = (ShipTraversal) engine.getCustomData().computeIfAbsent(KEY, k -> new ShipTraversal());
        return cache.seen.isEmpty() ? cache.seen : Collections.newSetFromMap(new IdentityHashMap<>());
    }

    static void forEachNearby(ShipAPI source, float range, AuraFilter filter, Consumer<ShipAPI> visitor) {
        Objects.requireNonNull(visitor);
        float squared = range * range;
        forEachBroadPhase(source, range, 0f, filter, target -> {
            if (distanceSquared(source, target) <= squared) visitor.accept(target);
        });
    }

    static void forEachBroadPhase(ShipAPI source, float broadRadius, float margin,
                                  AuraFilter filter, Consumer<ShipAPI> visitor) {
        Objects.requireNonNull(source);
        Objects.requireNonNull(filter);
        Objects.requireNonNull(visitor);
        if (!Float.isFinite(broadRadius) || broadRadius < 0f
                || !Float.isFinite(margin) || margin < 0f) {
            throw new IllegalArgumentException("Invalid combat query radius");
        }
        CombatEngineAPI engine = Global.getCombatEngine();
        if (engine == null || engine.isCombatOver()) return;
        scan(engine, source, broadRadius + margin, scratch(engine), target -> {
            if (filter.accepts(source, target)) visitor.accept(target);
        });
    }

    static void forEachShip(ShipAPI source, AuraFilter filter, Consumer<ShipAPI> visitor) {
        Objects.requireNonNull(source);
        Objects.requireNonNull(filter);
        Objects.requireNonNull(visitor);
        CombatEngineAPI engine = Global.getCombatEngine();
        if (engine == null || engine.isCombatOver()) return;
        visit(engine.getShips().iterator(), source, scratch(engine), target -> {
            if (filter.accepts(source, target)) visitor.accept(target);
        });
    }

    /** Radius includes any discovery margin. Aura refreshes supply a reusable identity set. */
    static void scan(CombatEngineAPI engine, ShipAPI source, float radius,
                     Set<ShipAPI> seen, Consumer<ShipAPI> visitor) {
        float extent = radius + Math.max(0f, source.getCollisionRadius());
        if (!Float.isFinite(extent)) throw new IllegalArgumentException("Invalid combat query extent");
        var grid = engine.getShipGrid();
        Iterator<?> ships = grid == null ? engine.getShips().iterator()
                : grid.getCheckIterator(source.getLocation(), extent * 2f, extent * 2f);
        visit(ships, source, seen, visitor);
    }

    private static void visit(Iterator<?> ships, ShipAPI source, Set<ShipAPI> seen, Consumer<ShipAPI> visitor) {
        try {
            while (ships.hasNext()) {
                if (ships.next() instanceof ShipAPI target && target != source && seen.add(target)) {
                    visitor.accept(target);
                }
            }
        } finally {
            seen.clear();
        }
    }

    static float distanceSquared(ShipAPI first, ShipAPI second) {
        var a = first.getLocation();
        var b = second.getLocation();
        float dx = a.x - b.x;
        float dy = a.y - b.y;
        return dx * dx + dy * dy;
    }
}
