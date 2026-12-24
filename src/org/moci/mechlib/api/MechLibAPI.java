package org.moci.mechlib.api;

import com.fs.starfarer.api.campaign.SectorAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import data.hullmods.combatsquad.Moci_StoredWingmen;
import java.util.*;

/** Public application-level hooks. Never retain per-campaign objects in a provider. */
public final class MechLibAPI {
    public static final String MOD_ID = "moci_mechlib";
    public static final String VERSION = "1.1.0";
    private static final Map<String, VariantReferenceProvider> providers = new LinkedHashMap<>();
    static {
        registerVariantProvider(MOD_ID, Moci_StoredWingmen::savedVariants);
        registerVariantProvider(MOD_ID + ".cores", CompositeCampaignAPI::savedVariants);
    }
    private MechLibAPI() {}

    public static void registerPage(ManagementPageProvider provider) {
        data.campaign.intel.Moci_CombatSquadManagerIntel.registerPage(provider);
    }
    public static void registerVariantProvider(String providerId, VariantReferenceProvider provider) {
        if (providerId == null || providerId.isBlank()) throw new IllegalArgumentException("Missing provider id");
        providers.put(providerId, Objects.requireNonNull(provider));
    }
    public static Iterable<ShipVariantAPI> referencedVariants(SectorAPI sector) {
        List<ShipVariantAPI> variants = new ArrayList<>();
        for (VariantReferenceProvider provider : providers.values()) {
            for (ShipVariantAPI variant : provider.referencedVariants(sector)) {
                if (variant != null) variants.add(variant);
            }
        }
        return variants;
    }
}
