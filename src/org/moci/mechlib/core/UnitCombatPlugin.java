package org.moci.mechlib.core;

import com.fs.starfarer.api.combat.BaseEveryFrameCombatPlugin;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.input.InputEventAPI;
import org.moci.mechlib.api.CompositeUnitAPI;
import org.moci.mechlib.api.MechActionAPI;

import java.util.ArrayList;
import java.util.List;

/** One driver per combat, independent of identity hullmods and of the ship's current AI. */
public final class UnitCombatPlugin extends BaseEveryFrameCombatPlugin {
    private CombatEngineAPI engine;
    private final List<ShipAPI> frames = new ArrayList<>();
    private final List<ShipAPI> transformers = new ArrayList<>();

    @Override public void init(CombatEngineAPI engine) {
        this.engine = engine;
        frames.clear();
        transformers.clear();
    }

    @Override public void processInputPreCoreControls(float amount, List<InputEventAPI> events) {
        if (engine != null) MechActionAPI.observeInput(engine, events);
    }

    @Override public void advance(float amount, List<InputEventAPI> events) {
        if (engine == null || engine.isPaused() || !Float.isFinite(amount) || amount <= 0f) return;
        boolean composite = CompositeUnitAPI.hasProfiles();
        boolean transform = TransformRuntime.hasProfiles();
        if (!composite && !transform) return;

        // Retreat can remove a ship between frames without leaving a hulk in getShips().
        for (int i = 0; i < frames.size(); i++) {
            ShipAPI frame = frames.get(i);
            if (!active(frame)) CompositeUnitAPI.advance(engine, frame);
        }
        for (int i = 0; i < transformers.size(); i++) {
            ShipAPI ship = transformers.get(i);
            if (!active(ship)) TransformRuntime.remove(ship);
        }
        frames.clear();
        transformers.clear();
        // Only retain matching ships. A listener may spawn or remove entities during a callback.
        List<ShipAPI> ships = engine.getShips();
        for (int i = 0; i < ships.size(); i++) {
            ShipAPI ship = ships.get(i);
            if (ship == null || !ship.isAlive() || ship.isHulk()) continue;
            var hull = ship.getHullSpec();
            if (hull == null) continue;
            if (composite && CompositeUnitAPI.getProfileForHull(hull) != null) frames.add(ship);
            if (transform && TransformRuntime.profileForHull(hull) != null) transformers.add(ship);
        }
        for (int i = 0; i < frames.size(); i++) CompositeUnitAPI.advance(engine, frames.get(i));
        for (int i = 0; i < transformers.size(); i++) {
            ShipAPI ship = transformers.get(i);
            if (active(ship)) TransformRuntime.advance(ship, amount);
        }
    }

    private boolean active(ShipAPI ship) {
        return ship.isAlive() && !ship.isHulk() && engine.isEntityInPlay(ship);
    }
}
