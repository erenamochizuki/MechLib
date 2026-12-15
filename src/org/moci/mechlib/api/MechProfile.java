package org.moci.mechlib.api;

/** Rules for a registered hull with a MechLib identity. Ratios are in [0, 1]. */
public record MechProfile(boolean collisionImmunity, boolean explosionImmunity, boolean landing,
                          float refitHull, float refitCrFloor) {
    public static final MechProfile DEFAULT = new MechProfile(true, true, true, 0.7f, 0.4f);
    public MechProfile {
        if (!(refitHull >= 0.5f && refitHull <= 1f && refitCrFloor >= 0f && refitCrFloor <= 1f)) {
            throw new IllegalArgumentException("Expected refitHull in [0.5, 1] and refitCrFloor in [0, 1]");
        }
    }
}
