package data.campaign.fighter;

import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.loading.FighterWingSpecAPI;
import com.fs.starfarer.api.util.Misc;
import data.scripts.util.Moci_TextLoader;
import org.moci.mechlib.core.ContentRegistry;

/** Carrier installation and individual bay permissions are deliberately independent. */
public final class Moci_FighterLoadoutEligibility {
    private Moci_FighterLoadoutEligibility() {}

    /** Any crewed carrier with a non-built-in bay, even when empty or carrying only stock LPCs. */
    public static boolean canInstall(ShipAPI ship) {
        if (ship == null || ship.getMutableStats() == null) return false;
        ShipVariantAPI variant = ship.getVariant();
        if (variant == null || variant.getHullSpec() == null || getCarrierLockReason(variant) != null) return false;
        int bays = (int) ship.getMutableStats().getNumFighterBays().getModifiedValue();
        for (int i = 0; i < bays; i++) {
            if (!variant.getHullSpec().isBuiltInWing(i)) return true;
        }
        return false;
    }

    public static String getCarrierLockReason(ShipVariantAPI variant) {
        return variant != null && Misc.isAutomated(variant)
                ? Moci_TextLoader.getText("code_Moci_FighterLoadoutEligibility", "t006", "自动化舰船不能使用航空中队管理") : null;
    }

    /** Never use a generated wing's copied tags or ID as an independent grant. */
    public static boolean acceptsWeapons(FighterWingSpecAPI prototype) {
        if (!acceptsTactical(prototype)) return false;
        if (ContentRegistry.wingIds().contains(prototype.getId())) return true;
        for (String tag : ContentRegistry.wingTags()) {
            if (prototype.hasTag(tag)) return true;
        }
        return false;
    }

    /** Tactical options depend on the prototype and their own compatibility rules, never the weapon list. */
    public static boolean acceptsTactical(FighterWingSpecAPI prototype) {
        return prototype != null && prototype.getId() != null && !prototype.getId().isBlank()
                && !Moci_FighterLoadoutService.isCustomWingId(prototype.getId())
                && prototype.getVariant() != null && prototype.getVariant().getHullSpec() != null;
    }
}
