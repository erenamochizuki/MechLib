package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import org.moci.mechlib.core.HullIds;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Register permanent adaptation rules at application load. Querying adaptation never changes stats.
 * Combat grants and the optional maneuver penalty are controlled by the caller on the combat thread.
 */
public final class AtmosphereAPI {
    private static final String KEY = "org.moci.mechlib.atmosphere.sources";
    private static final List<String> hullmods = new ArrayList<>();
    private static final Set<String> hulls = new HashSet<>();
    private static final List<String> hullTags = new ArrayList<>();

    private AtmosphereAPI() {}

    private static String id(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing atmospheric adaptation id");
        return value.trim();
    }

    public static void registerHullmod(String hullmodId) {
        String key = id(hullmodId);
        if (!hullmods.contains(key)) hullmods.add(key);
    }

    /** Includes the hull's damaged form. Register each applicable skin separately. */
    public static void registerHull(String hullId) {
        hulls.add(id(hullId));
    }

    /** Matches hull tags from ship_data.csv, independent of variant and combat tags. */
    public static void registerHullTag(String tag) {
        String key = id(tag);
        if (!hullTags.contains(key)) hullTags.add(key);
    }

    /** Permanent rules only. Any registered hull, hull tag or installed hullmod qualifies. */
    public static boolean isAdapted(ShipVariantAPI variant) {
        if (variant == null) return false;
        for (int i = 0; i < hullmods.size(); i++) {
            if (variant.hasHullMod(hullmods.get(i))) return true;
        }
        return matchesHull(variant.getHullSpec());
    }

    private static boolean matchesHull(ShipHullSpecAPI hull) {
        if (hull == null) return false;
        if (hulls.contains(HullIds.key(hull, hulls))) return true;
        if (hullTags.isEmpty()) return false;
        ShipHullSpecAPI parent = hull.getDParentHull();
        for (int i = 0; i < hullTags.size(); i++) {
            String tag = hullTags.get(i);
            if (hull.hasTag(tag) || (parent != null && parent.hasTag(tag))) return true;
        }
        return false;
    }

    /** Includes temporary grants and the current parent chain. Detached modules immediately lose inheritance. */
    public static boolean isAdapted(ShipAPI ship) {
        IdentityHashMap<ShipAPI, Boolean> visited = null;
        for (ShipAPI current = ship; current != null; ) {
            if (grants(current) != null) return true;
            ShipVariantAPI variant = current.getVariant();
            if (variant == null ? matchesHull(current.getHullSpec()) : isAdapted(variant)) return true;
            if (!current.isStationModule() || current.getStationSlot() == null) return false;
            ShipAPI parent = current.getParentStation();
            if (parent == ship) return false;
            // Only nested modules need cycle tracking. A normal ship or single mounted module allocates nothing.
            if (current != ship) {
                if (visited == null) visited = new IdentityHashMap<>();
                if (visited.put(current, Boolean.TRUE) != null) return false;
            }
            current = parent;
        }
        return false;
    }

    private static final class Grants {
        final Set<String> sources = new HashSet<>();
    }

    private static Grants grants(ShipAPI ship) {
        var data = ship.getCustomData();
        return data != null && data.get(KEY) instanceof Grants value ? value : null;
    }

    /** Grant this ship adaptation until revoke or combat end. Repeated grants from one source do not stack. */
    public static void grant(ShipAPI ship, String sourceId) {
        String key = id(sourceId);
        if (ship == null) return;
        Grants grants = grants(ship);
        if (grants == null) {
            grants = new Grants();
            ship.setCustomData(KEY, grants);
        }
        grants.sources.add(key);
    }

    /** Release only the named source. Permanent rules and grants from other sources remain active. */
    public static void revoke(ShipAPI ship, String sourceId) {
        String key = id(sourceId);
        if (ship == null) return;
        Grants grants = grants(ship);
        if (grants != null && grants.sources.remove(key) && grants.sources.isEmpty()) ship.removeCustomData(KEY);
    }

    /**
     * Call on each atmospheric update with the source that owns these four multipliers.
     * Replaces that source's prior multiplier, or clears it for adapted ships and a neutral multiplier.
     * @return true when this source applies a penalty
     * @throws IllegalArgumentException for a blank source or a non-finite multiplier or one outside [0, 1]
     */
    public static boolean applyManeuverPenalty(ShipAPI ship, String sourceId, float multiplier) {
        String key = id(sourceId);
        if (!Float.isFinite(multiplier) || multiplier < 0f || multiplier > 1f) {
            throw new IllegalArgumentException("Atmospheric maneuver multiplier must be between 0 and 1");
        }
        if (ship == null) return false;
        MutableShipStatsAPI stats = ship.getMutableStats();
        if (multiplier == 1f || isAdapted(ship)) {
            clearMultipliers(stats, key);
            return false;
        }
        stats.getMaxSpeed().modifyMult(key, multiplier);
        stats.getAcceleration().modifyMult(key, multiplier);
        stats.getMaxTurnRate().modifyMult(key, multiplier);
        stats.getTurnAcceleration().modifyMult(key, multiplier);
        return true;
    }

    /** Remove only the atmospheric multipliers owned by this source, e.g. on leaving the atmosphere. */
    public static void clearManeuverPenalty(ShipAPI ship, String sourceId) {
        String key = id(sourceId);
        if (ship != null) clearMultipliers(ship.getMutableStats(), key);
    }

    private static void clearMultipliers(MutableShipStatsAPI stats, String key) {
        stats.getMaxSpeed().unmodifyMult(key);
        stats.getAcceleration().unmodifyMult(key);
        stats.getMaxTurnRate().unmodifyMult(key);
        stats.getTurnAcceleration().unmodifyMult(key);
    }
}
