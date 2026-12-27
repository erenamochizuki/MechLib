package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import org.moci.mechlib.core.TransformRuntime;

/** Register hulls on application load. All ship-specific calls run on the combat thread. */
public final class TransformAPI {
    private TransformAPI() {}

    public static void registerHull(String hullId, TransformProfile profile) {
        TransformRuntime.registerHull(hullId, profile);
    }

    public static TransformProfile getProfile(String hullId) {
        return TransformRuntime.profile(hullId);
    }

    /** Prefer this over string lookup when the spec has an explicit D-parent. */
    public static TransformProfile getProfileForHull(ShipHullSpecAPI hull) {
        return TransformRuntime.profileForHull(hull);
    }

    /** Last completed mode, or null for an unregistered hull. */
    public static String getMode(ShipAPI ship) {
        var state = TransformRuntime.get(ship);
        return state == null ? null : state.mode();
    }

    /** Incoming mode, or null at rest. */
    public static String getTargetMode(ShipAPI ship) {
        var state = TransformRuntime.get(ship);
        return state == null ? null : state.target();
    }

    /** Progress towards the incoming mode. At rest the current mode is fully applied (1). */
    public static float getTransitionLevel(ShipAPI ship) {
        var state = TransformRuntime.get(ship);
        return state == null ? 0f : state.level();
    }

    public static boolean isTransforming(ShipAPI ship) {
        return getTargetMode(ship) != null;
    }

    /** Rejects overlapping, invalid, overloaded, landing, refitting or docked requests. */
    public static boolean requestMode(ShipAPI ship, String modeId) {
        var state = TransformRuntime.get(ship);
        return state != null && state.request(modeId);
    }

    /** Immediate snap for external docking logic. Cannot override a configured docking or turret lock. */
    public static boolean forceMode(ShipAPI ship, String modeId) {
        var state = TransformRuntime.get(ship);
        return state != null && state.force(modeId);
    }

    /** Per-ship override, including for JSON profiles. Null disables automatic requests on this ship. */
    public static void setPolicy(ShipAPI ship, TransformPolicy policy) {
        var state = TransformRuntime.get(ship);
        if (state != null) state.setPolicy(policy);
    }

    public static void addListener(ShipAPI ship, TransformListener listener) {
        var state = TransformRuntime.get(ship);
        if (state != null) state.addListener(listener);
    }

    public static void removeListener(ShipAPI ship, TransformListener listener) {
        var state = TransformRuntime.get(ship);
        if (state != null) state.removeListener(listener);
    }
}
