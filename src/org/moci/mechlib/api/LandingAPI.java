package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.ShipAPI;
import data.hullmods.carrier.*;
import data.scripts.combat.Moci_LaunchLifecycle;
import data.shipsystems.scripts.travel.Moci_MSLaunchTravelDrive;

/** Call from the battle thread. Rejection never reserves a berth or replaces the current AI. */
public final class LandingAPI {
    private LandingAPI() {}
    public static boolean isLaunching(ShipAPI ship) { return Moci_LaunchLifecycle.isLaunching(ship); }
    public static boolean isRefitting(ShipAPI ship) {
        Moci_RefitSession session = Moci_RefitSession.get(ship);
        return session != null && session.isActive();
    }
    public static boolean canRefit(ShipAPI ship) { return Moci_RefitPolicy.canStartRefit(ship); }
    public static boolean requestRefit(ShipAPI ship) {
        if (!canRefit(ship) || ship.getShipAI() == null) return false;
        var bay = Moci_LandingSequence.searchForLand(ship);
        return bay != null && Moci_LandingAI.startLanding(ship, bay);
    }
    public static boolean abort(ShipAPI ship) {
        Moci_RefitSession session = Moci_RefitSession.get(ship);
        if (session == null || !session.isActive()) return false;
        session.abort();
        return true;
    }
    public static boolean requestLaunch(ShipAPI ship) {
        return ship != null && Moci_MSLaunchTravelDrive.launchImmediately(ship);
    }
}
