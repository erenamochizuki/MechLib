package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import java.util.Objects;
import java.util.function.Predicate;

/** Identity based, battle-local population contract for global effects with no distance test. */
public final class CombatPresence {
    private final String id;
    private final Predicate<ShipAPI> eligible;

    private CombatPresence(String id, Predicate<ShipAPI> eligible) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Missing presence id");
        this.id = id;
        this.eligible = Objects.requireNonNull(eligible);
    }

    public static CombatPresence of(String id, Predicate<ShipAPI> eligible) {
        return new CombatPresence(id, eligible);
    }

    public String id() { return id; }

    /** Registers an already participating battle entity once. Calls outside combat are harmless. */
    public void register(ShipAPI ship) { AuraManager.registerPresence(this, Objects.requireNonNull(ship)); }

    /** Removes only this spec's membership. */
    public void unregister(ShipAPI ship) { AuraManager.unregisterPresence(this, Objects.requireNonNull(ship)); }
    public boolean contains(ShipAPI ship) { return ship != null && AuraManager.hasPresence(this, ship); }

    /** Prunes invalid members synchronously before returning the count. */
    public int count() { return AuraManager.presenceCount(this); }
    public int count(CombatEngineAPI engine) { return AuraManager.presenceCount(Objects.requireNonNull(engine), this); }

    Predicate<ShipAPI> eligible() { return eligible; }
}
