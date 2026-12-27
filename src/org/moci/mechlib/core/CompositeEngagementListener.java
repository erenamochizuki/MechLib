package org.moci.mechlib.core;

import com.fs.starfarer.api.campaign.BaseCampaignEventListener;
import com.fs.starfarer.api.campaign.EngagementResultForFleetAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.EngagementResultAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.campaign.fleet.FleetMemberStatus;
import com.fs.starfarer.combat.entities.Ship;
import org.moci.mechlib.api.CompositeUnitAPI;

/** A deployment retains its own core through either ship's retreat, independently of the live control link. */
public final class CompositeEngagementListener extends BaseCampaignEventListener {
    private static final String KEY = "mechlib_composite_engagement";

    CompositeEngagementListener() { super(false); }

    private record Pending(Ship core, String slot, int index, ShipVariantAPI installed,
                           FleetMemberStatus.ShipStatus original, float hullBefore, float armorBefore) {
        void settle(FleetMemberAPI member) {
            // isAlive() also tests engine membership, which a surviving retreat has lost.
            if (core.isHulk() || !(core.getHitpoints() > 0f)) return;
            if (member == null || !(member.getStatus() instanceof FleetMemberStatus status)
                    || index >= status.getNumStatuses() || status.getStatus(index) != original
                    || !original.isDetached() || original.isPermaDetached() || original.getHullFraction() != 0f) return;
            ShipVariantAPI variant = member.getVariant();
            if (variant == null || variant.getModuleSlots().indexOf(slot) + 1 != index
                    || variant.getModuleVariant(slot) != installed) return;

            // 0.98a records a missing module as a total loss, even on a mid-combat retreat.
            // ShipStatus measures damage against previous hull and average armor, keeping
            // the greater loss. Restore those inputs before it replaces every cell and ammo count.
            original.resetDamageTaken();
            original.setHullFraction(hullBefore);
            float missingArmor = armorBefore - original.computeAverageArmorFraction();
            if (missingArmor > 0f) original.repairArmorFraction(missingArmor);
            original.updateFromShip(core);
            status.setDetached(index, false);
        }
    }

    public static void onEject(CombatEngineAPI engine, ShipAPI frame, ShipAPI core, String slot) {
        if (!engine.isInCampaign() || !(core instanceof Ship ship)) return;
        FleetMemberAPI member = frame.getFleetMember();
        if (member == null || !(member.getStatus() instanceof FleetMemberStatus status)) return;
        ShipVariantAPI variant = member.getVariant();
        if (variant == null) return;
        int index = variant.getModuleSlots().indexOf(slot) + 1; // 0 is the frame, not a module.
        if (index == 0 || index >= status.getNumStatuses() || status.isDetached(index)
                || status.isPermaDetached(index)) return;
        ShipVariantAPI installed = variant.getModuleVariant(slot);
        if (installed == null) return;

        // Keep the pre-engagement baseline on the combat entity only. The frame can
        // break up and take a second native damage pass before reportPlayerEngagement.
        var original = status.getStatus(index);
        frame.setCustomData(KEY, new Pending(ship, slot, index, installed, original,
                original.getHullFraction(), original.computeAverageArmorFraction()));
    }

    public static void onRedock(ShipAPI frame) {
        frame.removeCustomData(KEY);
    }

    @Override public void reportPlayerEngagement(EngagementResultAPI result) {
        if (result == null || !CompositeUnitAPI.hasProfiles()) return;
        settle(result.getWinnerResult());
        settle(result.getLoserResult());
    }

    private static void settle(EngagementResultForFleetAPI side) {
        if (side == null) return;
        var deployments = side.getAllEverDeployedCopy();
        if (deployments == null) return; // autoresolve
        for (var deployment : deployments) {
            if (deployment == null || deployment.isFighterWing()) continue;
            ShipAPI frame = deployment.getShip();
            if (frame == null || !(frame.getCustomData().get(KEY) instanceof Pending pending)) continue;
            frame.removeCustomData(KEY);
            pending.settle(deployment.getMember());
        }
    }
}
