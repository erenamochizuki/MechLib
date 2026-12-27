package org.moci.mechlib.api;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.combat.listeners.DamageTakenModifier;
import com.fs.starfarer.api.combat.listeners.HullDamageAboutToBeTakenListener;
import com.fs.starfarer.api.loading.WeaponSlotAPI;
import com.fs.starfarer.combat.entities.Ship;
import data.hullmods.mobilesuit.Moci_MobileSuitsIDcard;
import org.lwjgl.util.vector.Vector2f;
import org.moci.mechlib.core.CompositeEngagementListener;

import java.util.List;

/** One combat pair. Only the two live entities retain this object. */
final class CompositeLink implements HullDamageAboutToBeTakenListener {
    private static final String KEY = "mechlib_composite_link";
    private static final ShipCommand[] COMMANDS = ShipCommand.values();
    private final CombatEngineAPI engine;
    final ShipAPI frame, core;
    private final CompositeProfile profile;
    boolean ejected;
    private boolean changing, thresholdArmed = true;
    private WeaponSlotAPI slot;
    private int slotIndex;
    private ShipAIPlugin moduleAI;
    private boolean moduleLocked, moduleInvalidTarget;
    private Vector2f fixedLocation;
    private boolean transferBlocked;

    private CompositeLink(CombatEngineAPI engine, ShipAPI frame, ShipAPI core, CompositeProfile profile) {
        this.engine = engine;
        this.frame = frame;
        this.core = core;
        this.profile = profile;
        frame.setCustomData(KEY, this);
        core.setCustomData(KEY, this);
        frame.addListener(this);
    }

    static CompositeLink of(ShipAPI ship) {
        if (ship == null || ship.getCustomData() == null) return null;
        return ship.getCustomData().get(KEY) instanceof CompositeLink link ? link : null;
    }

    static ShipAPI findCore(ShipAPI frame, CompositeProfile spec) {
        if (!frame.isAlive() || frame.getParentStation() != null) return null;
        List<ShipAPI> modules = frame.getChildModulesCopy();
        if (modules == null) return null;
        for (ShipAPI module : modules) {
            if (module != null && module.getParentStation() == frame && module.getStationSlot() != null
                    && spec.moduleSlotId().equals(module.getStationSlot().getId()) && module.isAlive()
                    && !module.isFighter() && !module.isStation() && module.getOwner() == frame.getOwner()) {
                var hull = module.getHullSpec();
                if (hull != null && hull.getEngineSpec() != null && hull.getEngineSpec().getMaxSpeed() <= 0f) return null;
                return module;
            }
        }
        return null;
    }

    static CompositeLink bind(CombatEngineAPI engine, ShipAPI frame, CompositeProfile spec) {
        CompositeLink existing = of(frame);
        if (existing != null) return existing.frame == frame && existing.engine == engine ? existing : null;
        if (engine.isCombatOver() || !engine.isEntityInPlay(frame)) return null;
        ShipAPI core = findCore(frame, spec);
        if (core == null || of(core) != null || !engine.isEntityInPlay(core)) return null;
        return new CompositeLink(engine, frame, core, spec);
    }

    private boolean alive(ShipAPI ship) {
        return ship.isAlive() && !ship.isHulk() && ship.getHitpoints() > 0f && engine.isEntityInPlay(ship);
    }

    private boolean attached() {
        return core.getParentStation() == frame && core.getStationSlot() != null
                && profile.moduleSlotId().equals(core.getStationSlot().getId());
    }

    private static boolean busy(ShipAPI ship) {
        return ship.isLanding() || ship.isLiftingOff() || ship.isPhased() || ship.isRetreating() || ship.isDirectRetreat()
                || LandingAPI.isRefitting(ship) || LandingAPI.isLaunching(ship) || MechTurretAPI.isActive(ship);
    }

    @Override
    public boolean notifyAboutToTakeHullDamage(Object source, ShipAPI target, Vector2f point, float damage) {
        // Fatal damage disables every child in the frame's roster before the next combat tick.
        if (target == frame && !ejected && damage >= frame.getHitpoints()) eject(true);
        return false;
    }

    void advance() {
        if (engine.isCombatOver() || !engine.isEntityInPlay(frame)) {
            clear();
            return;
        }
        if (!alive(frame)) {
            if (!ejected) eject(true);
            clear();
            return;
        }
        if (!ejected && attached() && alive(core)) {
            if (frame.getHullLevel() > profile.ejectHullFraction()) thresholdArmed = true;
            else if (thresholdArmed) eject(false);
        }
        if (dormant()) suppressFrame();
    }

    boolean dormant() {
        return profile.coreDependent() && (ejected || !attached() || !alive(core));
    }

    private void suppressFrame() {
        if (!frame.isInvalidTransferCommandTarget()) {
            frame.setInvalidTransferCommandTarget(true);
            transferBlocked = true;
        }
        // Suppress each frame without replacing the AI or changing persistent weapon states.
        for (ShipCommand command : COMMANDS) frame.blockCommandForOneFrame(command);
        frame.setHoldFireOneFrame(true);
        if (frame.getShield() != null && frame.getShield().isOn()) frame.getShield().toggleOff();
    }

    private void releaseFrame() {
        if (transferBlocked) frame.setInvalidTransferCommandTarget(false);
        transferBlocked = false;
    }

    private void clear() {
        releaseFrame();
        frame.removeListener(this);
        if (of(frame) == this) frame.removeCustomData(KEY);
        if (of(core) == this) core.removeCustomData(KEY);
    }

    boolean eject(boolean emergency) {
        if (ejected || changing || !attached() || !alive(core) || of(core) != this
                || (!emergency && (!alive(frame) || busy(frame) || busy(core) || core.getOwner() != frame.getOwner()))) {
            return false;
        }
        changing = true;
        try {
            slot = core.getStationSlot();
            moduleAI = core.getShipAI();
            moduleLocked = core.controlsLocked();
            moduleInvalidTarget = core.isInvalidTransferCommandTarget();
            fixedLocation = core.getFixedLocation();
            if (!unmount()) return false;
            ejected = true;
            CompositeEngagementListener.onEject(engine, frame, core, profile.moduleSlotId());
            core.setControlsLocked(false);
            core.setFixedLocation(null);
            core.setInvalidTransferCommandTarget(false);
            if (core.isLanding()) core.abortLanding();
            if (core.isRetreating()) core.setRetreating(false, false);
            separate();
            core.setDefaultAI(core.getFleetMember());
            if (core.getShipAI() == null) core.resetDefaultAI();
            if (engine.getPlayerShip() == frame) engine.setPlayerShipExternal(core);
            if (dormant() && alive(frame)) suppressFrame();
            CompositeUnitAPI.fireCombatEvent(this);
            return true;
        } finally {
            changing = false;
        }
    }

    private void separate() {
        Vector2f pos = core.getLocation(), origin = frame.getLocation();
        float dx = pos.x - origin.x, dy = pos.y - origin.y;
        float distanceSq = dx * dx + dy * dy;
        if (distanceSq < 0.01f) {
            double rad = Math.toRadians(frame.getFacing() + 180f);
            dx = (float) Math.cos(rad);
            dy = (float) Math.sin(rad);
        } else {
            float inv = 1f / (float) Math.sqrt(distanceSq);
            dx *= inv;
            dy *= inv;
        }
        float clearance = frame.getCollisionRadius() + core.getCollisionRadius() + 10f;
        if (distanceSq < clearance * clearance) pos.set(origin.x + dx * clearance, origin.y + dy * clearance);
        core.getVelocity().set(frame.getVelocity().x + dx * 60f, frame.getVelocity().y + dy * 60f);
        core.setAngularVelocity(0f);
        if (!core.isPhased()) {
            CollisionClass collision = CollisionAPI.getDefaultCollision(core);
            core.setCollisionClass(collision == null ? CollisionClass.SHIP : collision);
            CollisionAPI.refresh(core);
        }
        if (!core.hasListenerOfClass(FrameExplosion.class)) core.addListener(new FrameExplosion(frame));
    }

    /** A departing core is protected only from the explosion of its own destroyed frame. */
    private record FrameExplosion(ShipAPI frame) implements DamageTakenModifier {
        @Override public String modifyDamageTaken(Object source, CombatEntityAPI target, DamageAPI damage,
                                                   Vector2f point, boolean shieldHit) {
            if (source instanceof DamagingProjectileAPI p && p.getSource() == frame
                    && Moci_MobileSuitsIDcard.isShipExplosion(source, damage)) {
                damage.getModifier().modifyMult(KEY, 0f);
                return KEY;
            }
            return null;
        }
    }

    boolean redock() {
        if (!ejected || changing || !profile.allowRedock() || engine != Global.getCombatEngine()
                || engine.isPaused() || engine.isCombatOver() || of(frame) != this || !alive(core) || !alive(frame)
                || frame.getOwner() != core.getOwner() || core.getParentStation() != null || core.getStationSlot() != null
                || frame.getParentStation() != null || busy(core) || busy(frame)) return false;
        float dx = core.getLocation().x - frame.getLocation().x, dy = core.getLocation().y - frame.getLocation().y;
        float radius = frame.getCollisionRadius() + core.getCollisionRadius() + 50f;
        if (!(dx * dx + dy * dy <= radius * radius)) return false;
        for (ShipAPI other : frame.getChildModulesCopy()) {
            if (other != core && other.getParentStation() == frame && other.getStationSlot() != null
                    && profile.moduleSlotId().equals(other.getStationSlot().getId())) return false;
        }
        changing = true;
        try {
            if (!remount()) return false;
            ejected = false;
            CompositeEngagementListener.onRedock(frame);
            thresholdArmed = frame.getHullLevel() > profile.ejectHullFraction();
            releaseFrame();
            if (engine.getPlayerShip() == core) engine.setPlayerShipExternal(frame);
            core.setShipAI(moduleAI);
            core.setControlsLocked(moduleLocked);
            core.setFixedLocation(fixedLocation);
            core.setInvalidTransferCommandTarget(moduleInvalidTarget);
            core.getVelocity().set(frame.getVelocity());
            engine.updateStationModuleLocations(frame);
            CompositeUnitAPI.fireCombatEvent(this);
            return true;
        } finally {
            changing = false;
        }
    }

    // 0.98a: setParentStation only changes the back-reference. The death routine disables
    // every member of Ship.getChildModules(), even after both public links were cleared.
    // Edit the real roster by identity and restore its order. Never edit getChildModulesCopy().
    private boolean unmount() {
        if (frame instanceof Ship nativeFrame) {
            List<Ship> modules = nativeFrame.getChildModules();
            slotIndex = modules.indexOf(core);
            if (slotIndex < 0) return false;
            modules.remove(slotIndex);
        }
        core.setParentStation(null); // Clear parent first to avoid detaching adjacent modules.
        core.setStationSlot(null);
        return true;
    }

    private boolean remount() {
        if (frame instanceof Ship nativeFrame) {
            List<Ship> modules = nativeFrame.getChildModules();
            if (!(core instanceof Ship nativeCore) || modules.contains(core)) return false;
            modules.add(Math.min(slotIndex, modules.size()), nativeCore);
        }
        core.setParentStation(frame);
        core.setStationSlot(slot);
        return true;
    }
}
