package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;

/** Application-scoped. Do not keep references to ships, fleets or variants between callbacks. */
public interface CompositeListener {
    default void onEject(ShipAPI frame, ShipAPI core) {}
    default void onRedock(ShipAPI frame, ShipAPI core) {}
    default void onCoreSwapped(FleetMemberAPI frame, ShipVariantAPI previous, ShipVariantAPI next) {}
}
