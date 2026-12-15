package org.moci.mechlib.api;

import com.fs.starfarer.api.campaign.SectorAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;

/** Additional stored loadouts outside fleets and inventories. Register once at application load. */
@FunctionalInterface
public interface VariantReferenceProvider {
    Iterable<ShipVariantAPI> referencedVariants(SectorAPI sector);
}
