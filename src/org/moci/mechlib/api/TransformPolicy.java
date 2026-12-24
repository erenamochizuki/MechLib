package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.ShipAPI;

/** Called on the combat thread only while the ship is AI-controlled and free to transform. */
@FunctionalInterface
public interface TransformPolicy {
    /** Return null to stay in the current mode. Keep per-ship state on the ship. */
    String chooseMode(ShipAPI ship, String currentMode, float amount);
}
