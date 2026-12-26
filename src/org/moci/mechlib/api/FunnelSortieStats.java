package org.moci.mechlib.api;

/**
 * Operational parameters of a remote weapon. Faster recharge advances the remaining work faster.
 * The launcher decides when an attack cycle begins and which of these parameters it supports.
 */
public record FunnelSortieStats(float rechargeRateMult, float moveSpeedMult, int extraAttacks,
                                float activeTimeMult) {
    public static final FunnelSortieStats DEFAULT = new FunnelSortieStats(1f, 1f, 0, 1f);

    public FunnelSortieStats(float rechargeRateMult, float moveSpeedMult, int extraAttacks) {
        this(rechargeRateMult, moveSpeedMult, extraAttacks, 1f);
    }

    public FunnelSortieStats {
        if (!Float.isFinite(rechargeRateMult) || rechargeRateMult < 0f
                || !Float.isFinite(moveSpeedMult) || moveSpeedMult <= 0f
                || !Float.isFinite(activeTimeMult) || activeTimeMult <= 0f)
            throw new IllegalArgumentException("Expected finite positive sortie rates; recharge may be zero");
    }

    /** Call once at launch. A weapon with no attack cycle remains inactive. */
    public int attackCount(int base) {
        if (base <= 0) return 0;
        return (int) Math.min(Integer.MAX_VALUE, Math.max(1L, (long) base + extraAttacks));
    }
}
