package org.moci.mechlib.api;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.CollisionGridAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Allocation-light combat ship queries for synchronous decisions.
 *
 * <p>Queries run on the combat thread. The visitor owns the final eligibility,
 * edge-distance and availability rules. The grid is only a broad phase.</p>
 */
public final class CombatQuery {
    private CombatQuery() {}

    /** Visit ships whose centers are within the requested radius. */
    public static void forEachNearby(ShipAPI source, float range, AuraFilter filter,
                                     Consumer<ShipAPI> visitor) {
        forEachBroadPhase(source, range, 0f, filter, target -> {
            if (distanceSquared(source, target) <= range * range) visitor.accept(target);
        });
    }

    /**
     * Visit a broad-phase candidate set without applying an exact distance test.
     * Callers use this when the final distance includes the candidate's own
     * collision radius or another dynamic edge rule.
     */
    public static void forEachBroadPhase(ShipAPI source, float broadRadius, AuraFilter filter,
                                         Consumer<ShipAPI> visitor) {
        forEachBroadPhase(source, broadRadius, 0f, filter, visitor);
    }

    /** Visit a broad-phase candidate set with an explicit discovery margin. */
    public static void forEachBroadPhase(ShipAPI source, float broadRadius, float margin,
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

        float queryRadius = broadRadius + margin + Math.max(0f, source.getCollisionRadius());
        if (!Float.isFinite(queryRadius)) throw new IllegalArgumentException("Invalid combat query extent");
        CollisionGridAPI grid = engine.getShipGrid();
        Iterator<?> iterator = grid == null
                ? engine.getShips().iterator()
                : grid.getCheckIterator(source.getLocation(), queryRadius * 2f, queryRadius * 2f);
        Set<ShipAPI> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        while (iterator.hasNext()) {
            Object value = iterator.next();
            if (value instanceof ShipAPI target && target != source && seen.add(target)
                    && filter.accepts(source, target)) {
                visitor.accept(target);
            }
        }
    }

    /** Visit every currently enumerated ship without creating an intermediate list. */
    public static void forEachShip(ShipAPI source, AuraFilter filter, Consumer<ShipAPI> visitor) {
        Objects.requireNonNull(source);
        Objects.requireNonNull(filter);
        Objects.requireNonNull(visitor);
        CombatEngineAPI engine = Global.getCombatEngine();
        if (engine == null || engine.isCombatOver()) return;
        Set<ShipAPI> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ShipAPI target : engine.getShips()) {
            if (target != source && seen.add(target) && filter.accepts(source, target)) visitor.accept(target);
        }
    }

    private static float distanceSquared(ShipAPI first, ShipAPI second) {
        var a = first.getLocation();
        var b = second.getLocation();
        float dx = a.x - b.x;
        float dy = a.y - b.y;
        return dx * dx + dy * dy;
    }
}
