package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.ShipAPI;

/** Ship-local notifications. Mode changes include instantaneous and forced changes. */
@FunctionalInterface
public interface TransformListener {
    void onModeChanged(ShipAPI ship, String previousMode, String currentMode);
    default void onTransitionStarted(ShipAPI ship, String currentMode, String targetMode) {}
    default void onTransitionCancelled(ShipAPI ship, String currentMode, String targetMode) {}
}
