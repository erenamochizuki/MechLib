package org.moci.mechlib.api;

import com.fs.starfarer.api.campaign.comm.IntelInfoPlugin;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.ui.IntelUIAPI;
import data.campaign.fighter.Moci_FighterLoadoutEligibility;
import data.campaign.fighter.Moci_FighterLoadoutService;
import data.campaign.fighter.Moci_FighterLoadoutService.BayEntry;
import data.campaign.fighter.ui.Moci_AirSquadronDialog;
import java.util.List;
import java.util.Set;
import org.moci.mechlib.core.ContentRegistry;

/** Register prototype IDs or wing tags at application load. Query bays on the campaign thread. */
public final class AirSquadronAPI {
    public static final String HULLMOD_ID = Moci_FighterLoadoutService.HULLMOD_ID;

    private AirSquadronAPI() {}

    /** Grant weapon refits to a prototype LPC ID (not its variant ID). */
    public static void registerWing(String wingId) { ContentRegistry.allowWing(wingId); }
    public static void registerWingTag(String tag) { ContentRegistry.allowWingTag(tag); }
    public static Set<String> wingIds() { return ContentRegistry.wingIds(); }
    public static Set<String> wingTags() { return ContentRegistry.wingTags(); }

    public static boolean canInstall(ShipAPI carrier) {
        return Moci_FighterLoadoutEligibility.canInstall(carrier);
    }

    /** Returns the original ID for a stock wing and null for an orphaned custom LPC. */
    public static String getBaseWingId(String wingId) {
        return Moci_FighterLoadoutService.getBaseWingId(wingId);
    }

    /** Prototype-level permission and slots only. Use collectBays for carrier-specific locks. */
    public static boolean canRefitWeapons(String wingId) {
        var prototype = Moci_FighterLoadoutService.getWingSpec(getBaseWingId(wingId));
        return Moci_FighterLoadoutEligibility.acceptsWeapons(prototype)
                && !Moci_FighterLoadoutService.getEditableSlots(prototype).isEmpty();
    }

    /** Individual tactical hullmods can still have equipment requirements. */
    public static boolean canRefitTactical(String wingId) {
        return Moci_FighterLoadoutEligibility.acceptsTactical(
                Moci_FighterLoadoutService.getWingSpec(getBaseWingId(wingId)));
    }

    public static List<BayEntry> collectBays(FleetMemberAPI carrier) {
        return List.copyOf(Moci_FighterLoadoutService.collectBays(carrier));
    }

    public static void open(IntelUIAPI ui, IntelInfoPlugin owner, String memberId) {
        Moci_AirSquadronDialog.open(ui, owner, memberId);
    }
}
