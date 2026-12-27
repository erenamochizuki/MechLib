package org.moci.mechlib.api;

/**
 * A frame's native station slot and combat rules. A zero threshold ejects only on fatal damage.
 * With keepCoreOnFrameLoss, a player core that outlives its frame joins the fleet as its own ship.
 */
public record CompositeProfile(String moduleSlotId, boolean coreDependent, float ejectHullFraction,
                               boolean manualEject, boolean allowRedock, boolean keepCoreOnFrameLoss) {
    public CompositeProfile(String moduleSlotId, boolean coreDependent, float ejectHullFraction,
                            boolean manualEject, boolean allowRedock) {
        this(moduleSlotId, coreDependent, ejectHullFraction, manualEject, allowRedock, false);
    }

    public CompositeProfile {
        if (moduleSlotId == null || moduleSlotId.isBlank()) throw new IllegalArgumentException("Missing module slot id");
        moduleSlotId = moduleSlotId.trim();
        if (!(ejectHullFraction >= 0f && ejectHullFraction <= 1f)) {
            throw new IllegalArgumentException("Expected ejectHullFraction in [0, 1]");
        }
    }
}
