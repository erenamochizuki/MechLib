package org.moci.mechlib.core;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.BattleAPI;
import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.campaign.EngagementResultForFleetAPI;
import com.fs.starfarer.api.campaign.FleetDataAPI;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.fleet.FleetMemberType;
import com.fs.starfarer.api.loading.VariantSource;
import com.fs.starfarer.api.util.Misc;
import com.fs.starfarer.campaign.fleet.FleetMemberStatus;
import com.fs.starfarer.combat.entities.Ship;

import java.util.ArrayList;
import java.util.List;

/** The core of a player frame lost in this encounter. The frame can still be recovered afterwards. */
final class SurvivingCore {
    private final String slot;
    private final int index;
    private final float hull;
    private final BattleAPI battle;
    private final FleetMemberAPI ship; // null while the core only exists as the wreck's module

    private SurvivingCore(String slot, int index, float hull, BattleAPI battle, FleetMemberAPI ship) {
        this.slot = slot;
        this.index = index;
        this.hull = hull;
        this.battle = battle;
        this.ship = ship;
    }

    static SurvivingCore inWreck(String slot, int index, float hull) {
        return new SurvivingCore(slot, index, hull, null, null);
    }

    /** Add the core before vanilla removes the frame, so it can deploy in the next engagement. */
    static SurvivingCore launch(FleetMemberAPI frame, Ship core, String slot, int index, float hullBefore,
                                EngagementResultForFleetAPI side, BattleAPI battle, float frameCR) {
        CampaignFleetAPI player = battle.getSourceFleet(frame);
        ShipVariantAPI loadout = refit(frame.getVariant().getModuleVariant(slot));
        FleetMemberAPI ship = Global.getFactory().createFleetMember(FleetMemberType.SHIP, loadout);
        ship.setShipName(frame.getShipName());
        ship.setOwner(frame.getOwner());

        // Same steps as FleetEncounterContext.recoverShips: own fleet, combined fleet, then the source map.
        FleetDataAPI fleet = player.getFleetData();
        boolean flagship = frame.isFlagship() || frame.getCaptain() != null && frame.getCaptain().isPlayer();
        fleet.addFleetMember(ship);
        if (flagship) {
            // The dialog clears the lost flagship's captain and the first eligible ship takes over.
            List<FleetMemberAPI> order = new ArrayList<>(fleet.getMembersListCopy());
            order.remove(ship);
            order.add(0, ship);
            fleet.sortToMatchOrder(order);
        }
        if (side.getFleet() != null && side.getFleet() != player) side.getFleet().getFleetData().addFleetMember(ship);
        battle.getMemberSourceMap().put(ship, player);

        PersonAPI officer = frame.getCaptain();
        // An AI core stays with the wreck, where vanilla recovers or salvages it.
        if (officer != null && !officer.isDefault() && !officer.isPlayer() && !officer.isAICore()
                && !Misc.isUnremovable(officer)) ship.setCaptain(officer);

        ship.updateStats();
        float cr = core.getCurrentCR() > 0f ? core.getCurrentCR() : frameCR;
        // getDeployCost() is one deployment's CR fraction. Deployment points do not enter this calculation.
        ship.getRepairTracker().setCR(Math.max(0f, cr - ship.getDeployCost()));
        if (ship.getStatus() instanceof FleetMemberStatus status) {
            status.setHullFraction(hullBefore);
            status.getStatus(0).updateFromShip(core);
        }
        stripWreck(frame, slot);
        return new SurvivingCore(slot, index, 0f, battle, ship);
    }

    /** Vanilla salvages a lost ship's module weapons, which would duplicate the ones still on the core. */
    private static void stripWreck(FleetMemberAPI frame, String slot) {
        ShipVariantAPI wreck = refit(frame.getVariant());
        ShipVariantAPI empty = refit(wreck.getModuleVariant(slot));
        for (String weapon : new ArrayList<>(empty.getNonBuiltInWeaponSlots())) empty.clearSlot(weapon);
        // getFittedWings() omits empty bays and shrinks with each removal. Use the actual bay indices.
        for (int i = empty.getWings().size() - 1; i >= 0; i--) {
            if (!empty.getHullSpec().isBuiltInWing(i)) empty.setWingId(i, null);
        }
        wreck.setModuleVariant(slot, empty);
        frame.setVariant(wreck, false, false);
    }

    private static ShipVariantAPI refit(ShipVariantAPI variant) {
        ShipVariantAPI copy = variant.clone();
        copy.setOriginalVariant(null);
        copy.setSource(VariantSource.REFIT);
        return copy;
    }

    void returnTo(FleetMemberAPI frame) {
        if (!(frame.getStatus() instanceof FleetMemberStatus status) || index >= status.getNumStatuses()
                || status.isPermaDetached(index)) return;
        // Another recovery listener may already have changed the installed modules.
        if (frame.getVariant().getModuleSlots().indexOf(slot) + 1 != index
                || frame.getVariant().getModuleVariant(slot) == null) return;
        if (ship == null) {
            // Recovery randomly resets modules to 10-20% hull or leaves them detached.
            status.setDetached(index, false);
            status.setHullFraction(index, hull);
            return;
        }

        CampaignFleetAPI player = Global.getSector().getPlayerFleet();
        // The core was lost in a later engagement and not recovered, so leave the slot as vanilla set it.
        if (player == null || !player.getFleetData().getMembersListCopy().contains(ship)) return;

        ShipVariantAPI variant = refit(frame.getVariant());
        variant.setModuleVariant(slot, refit(ship.getVariant()));
        frame.setVariant(variant, false, true);
        status.setDetached(index, false);
        status.setHullFraction(index, ship.getStatus().getHullFraction(0));
        if (ship.getStatus() instanceof FleetMemberStatus own) {
            // The wreck's slot has zero armor. The 0.98a API can't set single cells, so restore the average.
            var module = status.getStatus(index);
            float armor = own.getStatus(0).computeAverageArmorFraction() - module.computeAverageArmorFraction();
            if (armor > 0f) module.repairArmorFraction(armor);
        }

        player.getFleetData().removeFleetMember(ship);
        CampaignFleetAPI combined = battle.getCombinedFor(player);
        // The source map entry stays: Battle.uncombine needs one for every member it still holds.
        if (combined != null && combined != player) combined.getFleetData().removeFleetMember(ship);
    }
}
