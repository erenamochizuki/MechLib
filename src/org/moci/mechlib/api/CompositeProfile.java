package org.moci.mechlib.api;

/** A frame's native station slot and combat rules. A zero threshold ejects only on fatal damage. */
public record CompositeProfile(String moduleSlotId, boolean coreDependent, float ejectHullFraction,
                               boolean manualEject, boolean allowRedock) {
    public CompositeProfile {
        if (moduleSlotId == null || moduleSlotId.isBlank()) throw new IllegalArgumentException("Missing module slot id");
        moduleSlotId = moduleSlotId.trim();
        if (!(ejectHullFraction >= 0f && ejectHullFraction <= 1f)) {
            throw new IllegalArgumentException("Expected ejectHullFraction in [0, 1]");
        }
    }
}
