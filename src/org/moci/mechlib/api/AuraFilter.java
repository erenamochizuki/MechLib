package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.ShipAPI;

/** Live filter, evaluated after the distance check. The source itself is always excluded. */
@FunctionalInterface
public interface AuraFilter {
    AuraFilter ALL = (source, target) -> true;
    AuraFilter ALLIES = (source, target) -> source.getOwner() == target.getOwner();
    /** The two opposing combat sides only. Neutral entities are not enemies. */
    AuraFilter ENEMIES = (source, target) -> (source.getOwner() == 0 || source.getOwner() == 1)
            && target.getOwner() == 1 - source.getOwner();

    boolean accepts(ShipAPI source, ShipAPI target);
}
