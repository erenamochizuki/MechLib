package org.moci.mechlib.api;

import java.util.Set;

/** Transition time is the duration in seconds to enter this mode. An effect is optional. */
public record TransformMode(String id, float transitionTime, Set<String> disabledSlots, ModeEffect effect) {
    public TransformMode {
        if (id == null || id.isBlank() || !id.equals(id.trim())) throw new IllegalArgumentException("Invalid mode id");
        if (!Float.isFinite(transitionTime) || transitionTime < 0f) {
            throw new IllegalArgumentException("Invalid transitionTime for " + id);
        }
        disabledSlots = Set.copyOf(disabledSlots);
        for (String slot : disabledSlots) {
            if (slot.isBlank() || !slot.equals(slot.trim())) throw new IllegalArgumentException("Invalid slot in " + id);
        }
    }
}
