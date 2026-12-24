package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.MutableShipStatsAPI;

/** Shared by all ships using this mode. Apply must be idempotent and use only the supplied modifier id. */
public interface ModeEffect {
    /** Level is 1 at rest. During a transition the old and new modes get complementary weights. */
    void apply(MutableShipStatsAPI stats, String id, float level);
    void unapply(MutableShipStatsAPI stats, String id);
}
