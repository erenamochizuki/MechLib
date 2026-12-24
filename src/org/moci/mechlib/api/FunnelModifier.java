package org.moci.mechlib.api;

/** Multipliers stack multiplicatively, flat range adds in world units. Only explicitly identified weapons qualify. */
public record FunnelModifier(float damageMult, float rangeMult, float rangeFlat,
                             boolean suppressFire, FunnelEffect effect) {
    public FunnelModifier(float damageMult, float rangeMult) {
        this(damageMult, rangeMult, 0f, false, null);
    }

    public FunnelModifier {
        if (!Float.isFinite(damageMult) || damageMult < 0f || !Float.isFinite(rangeMult)
                || rangeMult < 0f || !Float.isFinite(rangeFlat))
            throw new IllegalArgumentException("Expected finite funnel modifiers and non-negative multipliers");
    }
}
