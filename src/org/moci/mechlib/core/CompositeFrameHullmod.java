package org.moci.mechlib.core;

import com.fs.starfarer.api.combat.BaseHullMod;
import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.impl.campaign.ids.Stats;
import org.moci.mechlib.api.CompositeCampaignAPI;

/** Optional built-in on the frame. Recompute from its installed module on every stat rebuild. */
public final class CompositeFrameHullmod extends BaseHullMod {
    @Override public void applyEffectsBeforeShipCreation(ShipAPI.HullSize size, MutableShipStatsAPI stats, String id) {
        float cost = CompositeCampaignAPI.getExtraDeploymentPoints(stats.getVariant());
        var dp = stats.getDynamic().getMod(Stats.DEPLOYMENT_POINTS_MOD);
        if (cost > 0f) dp.modifyFlat(id, cost);
        else dp.unmodify(id);
    }
}
