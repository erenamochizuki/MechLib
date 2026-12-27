package data.missions.MechLib_Flight;

import com.fs.starfarer.api.GameState;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.combat.listeners.DamageTakenModifier;
import com.fs.starfarer.api.impl.campaign.DModManager;
import com.fs.starfarer.api.impl.campaign.ids.Stats;
import com.fs.starfarer.api.input.InputEventAPI;
import com.fs.starfarer.combat.CombatEngine;
import com.fs.starfarer.combat.CombatState;
import com.fs.state.AppDriver;
import data.hullmods.carrier.*;
import data.hullmods.combatsquad.Moci_CustomWingmanManager;
import data.hullmods.mechturret.Moci_MechTurretMode;
import data.scripts.combat.Moci_LaunchLifecycle;
import data.scripts.ships.ai.Moci_MechTurretAI;
import org.moci.mechlib.api.*;
import org.moci.mechlib.core.ContentRegistry;
import org.json.*;
import org.lwjgl.util.vector.Vector2f;
import java.util.*;
import static data.missions.MechLib_Flight.MissionDefinition.*;

/** All observations run on the combat thread. No synthetic wingmen, docking or session completion. */
public final class FlightCheck extends BaseEveryFrameCombatPlugin {
    private static final List<String> EXPECTED = List.of("lasher_Standard", "lasher_PD");
    private static final String HULL = "mechlib_example_leader";
    private static final String PROBE = "mechlib_flight_collision";
    private CombatEngineAPI engine;
    private ShipAPI pilot, host, destroyer;
    private ShipAPI frame, core, control;
    private final JSONObject funnelReadings = new JSONObject();
    private String framePhase = "start";
    private float frameSince;
    private int modeChanges, ejects, redocks;
    private Vector2f ejectionPoint;
    private boolean coreManeuvered;
    private String coreTarget;
    private final CompositeListener links = new CompositeListener() {
        @Override public void onEject(ShipAPI parent, ShipAPI child) {
            if (parent == frame && child == core) ejects++;
        }
        @Override public void onRedock(ShipAPI parent, ShipAPI child) {
            if (parent == frame && child == core) redocks++;
        }
    };
    private List<ShipAPI> wingmen;
    private final JSONArray events = new JSONArray();
    private final Set<String> failures = new LinkedHashSet<>();
    private final Set<String> checks = new LinkedHashSet<>();
    private String phase = "deploy", lastState = "", berth;
    private float time, nextSample, dockedAt = -1, refitAt, completedAt = -1;
    private int sequence;
    private boolean done, requested, repaired, tookOff;

    @Override public void init(CombatEngineAPI battle) {
        if (!armed || !ID.equals(battle.getMissionId())) return;
        armed = false;
        engine = battle;
        if (AppDriver.getInstance().getCurrentState() instanceof CombatState state)
            state.setShowDeploymentDialogOnStart(false);
        if (battle instanceof CombatEngine nativeEngine) nativeEngine.setShowDeploymentDialog(false);
    }

    private ShipAPI spawn(int side, String variant, float x, float y, float angle, boolean ai) {
        var fleet = engine.getFleetManager(side);
        var member = fleet.getReservesCopy().stream().filter(m -> variant.equals(m.getVariant().getHullVariantId()))
            .findFirst().orElseThrow(() -> new IllegalStateException("Missing reserve " + variant));
        if (damaged && (LEADER.equals(variant) || FRAME.equals(variant))) {
            var copy = member.getVariant().clone();
            if (!DModManager.setDHull(copy)) throw new IllegalStateException("Expected intact " + variant);
            copy.addPermaMod("increased_maintenance");
            member.setVariant(copy, false, false);
            member.updateStats();
        }
        ShipAPI ship = fleet.spawnFleetMember(member, new Vector2f(x, y), angle, 0f);
        ship.setCRAtDeployment(1f);
        ship.setCurrentCR(1f);
        if (!ai) ship.setShipAI(null);
        return ship;
    }

    private void deploy() throws JSONException {
        engine.setDoNotEndCombat(true);
        host = spawn(0, HOST, 0, -1800, 90, false);
        pilot = spawn(0, LEADER, 0, -1150, 270, true);
        frame = spawn(0, FRAME, 4000, -3800, 90, false);
        destroyer = spawn(0, DESTROYER, -4200, -3800, 90, false);
        control = spawn(1, CONTROL, 0, 8500, 270, false);
        engine.setPlayerShipExternal(host);
        if (AppDriver.getInstance().getCurrentState() instanceof CombatState state) state.setAutopilot(false);
        engine.setPaused(false);
        String leaderHull = pilot.getHullSpec().getHullId();
        if (damaged) {
            check(HULL.equals(pilot.getHullSpec().getDParentHullId()) && DModManager.getNumDMods(pilot.getVariant()) == 1
                    && !CombatSquadAPI.hasSquad("lasher"), "damaged-leader");
            check("mechlib_flight_frame".equals(frame.getHullSpec().getDParentHullId())
                    && DModManager.getNumDMods(frame.getVariant()) == 1, "damaged-frame");
        }
        check((damaged ? HULL + "_default_D" : HULL).equals(leaderHull) && LEADER.equals(pilot.getVariant().getHullVariantId())
            && pilot != engine.getPlayerShip() && pilot.getShipAI() != null, "example-deployed");
        check(CollisionAPI.isMobileSuit(pilot.getVariant()) && !CollisionAPI.isMobileSuit(host.getVariant()), "identity");
        check(IDENTITY.equals(CollisionAPI.getPrimaryMobileSuitHullmod(pilot.getVariant()))
            && !pilot.getVariant().hasHullMod(CollisionAPI.MOBILE_SUIT_ID), "derived-identity");
        check(CombatSquadAPI.hasSquad(leaderHull) && EXPECTED.equals(CombatSquadAPI.getDefaultWingmanVariants(leaderHull))
            && EXPECTED.equals(CombatSquadAPI.getWingmanVariants(pilot)), "squad-provider");
        var profile = ContentRegistry.profile(pilot);
        check(profile.landing() && Math.abs(profile.refitHull() - 0.65f) < .001f, "example-profile");
        check(MechTurretAPI.hasTurretMode(pilot) && MechTurretAPI.getMode(pilot) != null, "turret-enabled");
        phase = "formation";
        event("deployed");
    }

    @Override public void advance(float amount, List<InputEventAPI> input) {
        if (done || engine == null || Global.getCurrentState() != GameState.COMBAT || !ID.equals(engine.getMissionId())) return;
        try {
            if (pilot == null) deploy();
            else if (!engine.isPaused() && amount > 0) {
                time += amount;
                if (!alive(pilot) || !alive(host)) throw new IllegalStateException("Lost leader or carrier");
                if (time >= 1f && !framePhase.equals("done")) frameChecks();
                if (ejectionPoint != null && alive(core) && core.getShipAI() != null && engine.getPlayerShip() != core) {
                    var drive = core.getEngineController();
                    coreManeuvered |= drive.isAccelerating() || drive.isAcceleratingBackwards() || drive.isDecelerating()
                        || drive.isTurningLeft() || drive.isTurningRight() || drive.isStrafingLeft() || drive.isStrafingRight();
                    if (core.getShipTarget() != null) coreTarget = core.getShipTarget().getId();
                }
                switch (phase) {
                    case "formation" -> formation();
                    case "dock" -> docking();
                    case "refit" -> refit();
                    case "release" -> release();
                }
                if (time > 130 && !done) throw new IllegalStateException("Combat deadline in " + phase);
            }
            if (time >= nextSample || done) publish();
        } catch (Exception | LinkageError e) {
            failures.add(e.toString());
            Global.getLogger(FlightCheck.class).error("[MECHLIB-FLIGHT] " + phase, e);
            done = true;
            try { publish(); } catch (Exception write) { Global.getLogger(FlightCheck.class).error("[MECHLIB-FLIGHT] report", write); }
        } finally {
            if (done) CompositeUnitAPI.removeListener(links);
        }
    }

    private boolean alive(ShipAPI ship) { return ship.isAlive() && !ship.isHulk() && engine.isEntityInPlay(ship); }

    private boolean mounted() {
        return core != null && alive(core) && core.getParentStation() == frame && core.getStationSlot() != null
            && "CORE".equals(core.getStationSlot().getId()) && frame.getChildModulesCopy().contains(core)
            && CompositeUnitAPI.getFrame(core) == frame && CompositeUnitAPI.getCore(frame) == core
            && !CompositeUnitAPI.isEjected(frame);
    }

    private boolean independent() {
        return alive(core) && core.getParentStation() == null && core.getStationSlot() == null
            && !frame.getChildModulesCopy().contains(core) && core.getShipAI() != null && !core.controlsLocked();
    }

    private void nextFramePhase(String next) throws JSONException {
        framePhase = next;
        frameSince = time;
        event("frame-" + next);
    }

    // Keep this cycle inside one combat callback so the unmanned carrier never gets a movement tick.
    private void playerTransfer() throws JSONException {
        try {
            engine.setPlayerShipExternal(frame);
            check(engine.getPlayerShip() == frame && CompositeUnitAPI.eject(frame)
                && engine.getPlayerShip() == core && !core.controlsLocked(), "player-core");
            event("player-core");
            check(CompositeUnitAPI.requestRedock(core) && engine.getPlayerShip() == frame && mounted(),
                "player-frame");
            event("player-frame");
        } finally {
            engine.setPlayerShipExternal(host);
            frame.setShipAI(null);
            if (AppDriver.getInstance().getCurrentState() instanceof CombatState state) state.setAutopilot(false);
        }
        check(engine.getPlayerShip() == host && !engine.getCombatUI().isAutopilotOn(), "player-restored");
        event("player-restored");
    }

    private static final String AIR = "mechlib_flight_air", FUNNEL = "mechlib_flight_funnel";

    private static float[] maneuver(ShipAPI ship) {
        var stats = ship.getMutableStats();
        return new float[]{stats.getMaxSpeed().getModifiedValue(), stats.getAcceleration().getModifiedValue(),
            stats.getMaxTurnRate().getModifiedValue(), stats.getTurnAcceleration().getModifiedValue()};
    }

    private static boolean scaled(ShipAPI ship, float[] before, float factor) {
        float[] now = maneuver(ship);
        for (int i = 0; i < now.length; i++) {
            if (!(before[i] > 0f && Math.abs(now[i] - before[i] * factor) < .01f)) return false;
        }
        return true;
    }

    private void atmosphereChecks() {
        float[] leader = maneuver(pilot), ordinary = maneuver(frame);
        try {
            check(AtmosphereAPI.isAdapted(pilot) && !AtmosphereAPI.applyManeuverPenalty(pilot, AIR, .5f)
                && scaled(pilot, leader, 1f), "atmosphere-adapted");
            check(!AtmosphereAPI.isAdapted(frame) && AtmosphereAPI.applyManeuverPenalty(frame, AIR, .5f)
                && scaled(frame, ordinary, .5f), "atmosphere-penalty");
            AtmosphereAPI.grant(frame, AIR);
            check(AtmosphereAPI.isAdapted(frame) && AtmosphereAPI.isAdapted(core)
                && !AtmosphereAPI.applyManeuverPenalty(frame, AIR, .5f)
                && scaled(frame, ordinary, 1f), "atmosphere-granted");
            AtmosphereAPI.revoke(frame, AIR);
            check(!AtmosphereAPI.isAdapted(frame) && !AtmosphereAPI.isAdapted(core)
                && AtmosphereAPI.applyManeuverPenalty(frame, AIR, .5f)
                && scaled(frame, ordinary, .5f), "atmosphere-revoked");
        } finally {
            AtmosphereAPI.revoke(frame, AIR);
            AtmosphereAPI.clearManeuverPenalty(frame, AIR);
            AtmosphereAPI.clearManeuverPenalty(pilot, AIR);
        }
        check(scaled(frame, ordinary, 1f) && scaled(pilot, leader, 1f), "atmosphere-cleared");
    }

    // RC8 invokes the target listener after the shooter's modifiers and before armor reduction.
    // Pass a real shot as damageModifierParam; bypass travel so both guns hit the same point.
    private float incomingDamage(WeaponAPI weapon) {
        var shot = (DamagingProjectileAPI) engine.spawnProjectile(frame, weapon, weapon.getId(),
            new Vector2f(weapon.getLocation()), weapon.getCurrAngle(), null);
        if (shot == null) throw new IllegalStateException("No projectile for " + weapon.getId());
        float[] incoming = {0f};
        DamageTakenModifier probe = (param, target, damage, point, shield) -> {
            if (param == shot && target == control && !shield) incoming[0] = damage.getDamage();
            return null;
        };
        control.addListener(probe);
        try {
            engine.applyDamage(shot, control, new Vector2f(control.getLocation()), shot.getDamageAmount(),
                shot.getDamageType(), 0f, true, false, frame, false);
            return incoming[0];
        } finally {
            control.removeListener(probe);
            engine.removeEntity(shot);
        }
    }

    private WeaponAPI frameGun(String slot) {
        return frame.getAllWeapons().stream().filter(w -> slot.equals(w.getSlot().getId()))
            .findFirst().orElseThrow(() -> new IllegalStateException("Missing flight weapon in " + slot));
    }

    private void funnelChecks() throws JSONException {
        WeaponAPI selected = frameGun("WS 002"), ordinary = frameGun("WS 001");
        FunnelAPI.registerWeaponHints(WeaponAPI.AIHints.PD, WeaponAPI.AIHints.PD_ALSO);
        check(FunnelAPI.isFunnelWeapon(selected) && !FunnelAPI.isFunnelLauncher(selected)
            && !FunnelAPI.isFunnelWeapon(ordinary), "funnel-hints");
        float range = selected.getRange(), otherRange = ordinary.getRange();
        float damage = incomingDamage(selected), otherDamage = incomingDamage(ordinary);
        funnelReadings.put("range", range).put("damage", damage)
            .put("otherRange", otherRange).put("otherDamage", otherDamage);
        var modifier = new FunnelModifier(1.5f, 1.25f);
        try {
            FunnelAPI.setModifier(frame, FUNNEL, modifier);
            float boosted = incomingDamage(selected), unchanged = incomingDamage(ordinary);
            funnelReadings.put("boostedRange", selected.getRange()).put("boostedDamage", boosted)
                .put("otherRangeDuring", ordinary.getRange()).put("otherDamageDuring", unchanged);
            check(range > 0 && otherRange > 0 && Math.abs(selected.getRange() - range * 1.25f) < .01f
                && Math.abs(ordinary.getRange() - otherRange) < .01f, "funnel-range");
            check(damage > 0 && otherDamage > 0 && Math.abs(boosted - damage * 1.5f) < .01f
                && Math.abs(unchanged - otherDamage) < .01f, "funnel-damage");
        } finally {
            FunnelAPI.removeModifier(frame, FUNNEL);
        }
        float restored = incomingDamage(selected);
        funnelReadings.put("restoredRange", selected.getRange()).put("restoredDamage", restored);
        check(Math.abs(selected.getRange() - range) < .01f && Math.abs(restored - damage) < .01f, "funnel-removed");
        try {
            FunnelAPI.setModifier(host, FUNNEL, modifier);
            FunnelAPI.bindDrone(frame, host);
            check(Math.abs(selected.getRange() - range * 1.25f) < .01f
                && Math.abs(ordinary.getRange() - otherRange) < .01f, "funnel-drone");
            FunnelAPI.unbindDrone(frame);
            check(Math.abs(selected.getRange() - range) < .01f, "funnel-unbound");
        } finally {
            FunnelAPI.unbindDrone(frame);
            FunnelAPI.removeModifier(host, FUNNEL);
        }
    }

    private void frameChecks() throws JSONException {
        float elapsed = time - frameSince;
        if (elapsed > 10f) throw new IllegalStateException("Frame check timed out in " + framePhase);
        switch (framePhase) {
            case "start" -> {
                if (frame.isLiftingOff() || LandingAPI.isLaunching(frame)) return;
                core = CompositeUnitAPI.getCore(frame);
                check(CompositeUnitAPI.getProfile(frame.getHullSpec().getHullId()) != null
                    && "soldier".equals(TransformAPI.getMode(frame)), "frame-config");
                if (!mounted()) throw new IllegalStateException("No live CORE module on " + frame.getId());
                check("lasher".equals(core.getHullSpec().getHullId()), "core-mounted");
                var dp = frame.getMutableStats().getDynamic().getMod(Stats.DEPLOYMENT_POINTS_MOD);
                check(CompositeCampaignAPI.getExtraDeploymentPoints(frame.getVariant()) == 2f
                    && dp.getFlatBonus() == 2f, "core-dp");
                atmosphereChecks();
                funnelChecks();
                CompositeUnitAPI.addListener(links);
                playerTransfer();
                TransformAPI.addListener(frame, (s, from, to) -> modeChanges++);
                check(TransformAPI.requestMode(frame, "fighter") && TransformAPI.isTransforming(frame)
                    && !TransformAPI.requestMode(frame, "soldier"), "transform-request");
                nextFramePhase("transforming");
            }
            case "transforming" -> {
                var speed = frame.getMutableStats().getMaxSpeed().getPercentStatMod("mechlib_transform_fighter");
                if (TransformAPI.isTransforming(frame)) {
                    float level = TransformAPI.getTransitionLevel(frame);
                    if (level > 0f) check(level < 1f && "soldier".equals(TransformAPI.getMode(frame))
                        && "fighter".equals(TransformAPI.getTargetMode(frame)) && speed != null
                        && Math.abs(speed.value - 20f * level) < .01f, "transform-progress");
                    return;
                }
                check("fighter".equals(TransformAPI.getMode(frame)) && TransformAPI.getTransitionLevel(frame) == 1f
                    && speed != null && speed.value == 20f && modeChanges == 1, "transform-completed");
                check(TransformAPI.requestMode(frame, "soldier") && "soldier".equals(TransformAPI.getMode(frame))
                    && frame.getMutableStats().getMaxSpeed().getPercentStatMod("mechlib_transform_fighter") == null
                    && modeChanges == 2, "transform-restored");
                check(CompositeUnitAPI.eject(frame) && CompositeUnitAPI.isEjected(frame)
                    && !CompositeUnitAPI.eject(frame), "core-eject");
                var status = frame.getFleetMember().getStatus();
                check(!engine.isInCampaign() && !status.isDetached(1) && status.getHullFraction(1) == 1f,
                        "mission-status-untouched");
                nextFramePhase("separate");
            }
            case "separate" -> {
                if (elapsed < .1f) return;
                check(independent() && CompositeUnitAPI.getFrame(core) == frame
                    && CompositeUnitAPI.isControlRestricted(frame), "core-independent");
                check(CompositeUnitAPI.requestRedock(core) && !CompositeUnitAPI.requestRedock(core), "core-redock");
                nextFramePhase("mounted");
            }
            case "mounted" -> {
                if (elapsed < .2f) return;
                check(mounted() && !CompositeUnitAPI.isControlRestricted(frame), "core-reattached");
                frame.setHitpoints(.2f * frame.getMaxHitpoints());
                nextFramePhase("threshold");
            }
            case "threshold" -> {
                if (!CompositeUnitAPI.isEjected(frame)) return;
                check(independent() && ejects == 3, "core-threshold-eject");
                check(CompositeUnitAPI.requestRedock(core) && mounted(), "core-threshold-redock");
                nextFramePhase("lethal");
            }
            case "lethal" -> {
                if (elapsed < .2f) return;
                check(mounted() && ejects == 3 && redocks == 3, "threshold-not-repeated");
                engine.applyDamage(frame, frame.getLocation(), 1000000f, DamageType.OTHER, 0f, true, false, null);
                ejectionPoint = new Vector2f(core.getLocation());
                nextFramePhase("destroyed");
            }
            case "destroyed" -> {
                if (elapsed < 3f) return;
                check(!alive(frame), "frame-destroyed");
                check(independent() && !CompositeUnitAPI.requestRedock(core), "core-survived");
                check(ejects == 4 && redocks == 3, "core-event-count");
                nextFramePhase("done");
            }
        }
    }

    private boolean squadValid(List<ShipAPI> ships) {
        if (ships.size() != 2 || ships.get(0) == ships.get(1)) return false;
        for (int i = 0; i < 2; i++) {
            var wing = ships.get(i);
            if (!alive(wing) || wing.getOwner() != pilot.getOwner() || CombatSquadAPI.getCommander(wing) != pilot
                || !Integer.valueOf(i).equals(wing.getCustomData().get("Moci_WingmanIndex"))
                || !EXPECTED.get(i).equals(wing.getVariant().getHullVariantId())) return false;
        }
        return true;
    }

    private void formation() throws JSONException {
        var ships = CombatSquadAPI.getWingmen(pilot);
        if (time < 1f || (time < 10f && (ships.size() < 2 || pilot.getCollisionClass() != CollisionClass.FIGHTER))) return;
        wingmen = ships;
        check(Boolean.TRUE.equals(pilot.getCustomData().get(IDENTITY)), "derived-effect");
        check(squadValid(ships), "two-live-wingmen");
        var hull = destroyer.getHullSpec();
        check(hull.getHullSize() == ShipAPI.HullSize.DESTROYER && hull.getSourceMod() != null
                && "moci_test_bridge".equals(hull.getSourceMod().getId()), "destroyer-source");
        check(destroyer.getCollisionClass() == CollisionClass.FIGHTER
                && CollisionAPI.getDefaultCollision(destroyer) == CollisionClass.FIGHTER, "destroyer-fighter-collision");
        check(Moci_CustomWingmanManager.isValidWingmanShip(destroyer.getFleetMember(), pilot.getFleetMember()),
                "destroyer-wingman-eligible");
        check(!ContentRegistry.allowsFighterCollision(pilot.getHullSpec(), ShipAPI.HullSize.DESTROYER)
                && !ContentRegistry.squadAllowedHullSizes("moci_test_bridge").contains(ShipAPI.HullSize.DESTROYER),
                "provider-sizes-isolated");
        check(!new Moci_MechTurretMode().isApplicableToShip(destroyer), "destroyer-not-turret");
        check(pilot.getCollisionClass() == CollisionClass.FIGHTER && CollisionAPI.getDefaultCollision(pilot) != null, "fighter-collision");
        try {
            CollisionAPI.setCollisionModifier(pilot, PROBE, 500, CollisionClass.NONE);
            check(pilot.getCollisionClass() == CollisionClass.NONE, "collision-override");
        } finally { CollisionAPI.removeCollisionModifier(pilot, PROBE); }
        check(pilot.getCollisionClass() == CollisionClass.FIGHTER, "collision-restored");
        phase = "dock";
        event("formation-checked");
    }

    private void docking() throws JSONException {
        if (MechTurretAPI.isActive(pilot) && checks.add("turret-reserved")) {
            check(MechTurretAPI.getHost(pilot) == host, "turret-owner");
            event("turret-reserved");
        }
        if (MechTurretAPI.isDocked(pilot) && MechTurretAPI.getHost(pilot) == host) {
            if (dockedAt < 0) { dockedAt = time; event("docked"); }
            if (time - dockedAt < .5f) return;
            check("soldier".equals(TransformAPI.getMode(pilot)) && !TransformAPI.requestMode(pilot, "fighter"),
                "turret-mode-lock");
            var slot = host.getHullSpec().getWeaponSlotAPI("WS 011");
            var pos = slot.computePosition(host);
            float dx = pos.x - pilot.getLocation().x, dy = pos.y - pilot.getLocation().y;
            check(pilot.hasTag(Moci_MechTurretAI.DOCK_TAG) && dx*dx + dy*dy < 100f, "turret-docked");
        } else {
            dockedAt = -1;
            if (time < 45) return;
            failures.add("turret-dock-timeout"); // Continue for independent refit evidence.
        }
        boolean released = MechTurretAPI.release(pilot);
        check(released && !MechTurretAPI.isActive(pilot) && !MechTurretAPI.isDocked(pilot)
            && MechTurretAPI.getHost(pilot) == null && !pilot.hasTag(Moci_MechTurretAI.DOCK_TAG)
            && !MechTurretAPI.release(pilot) && Moci_MechTurretAI.canUseAsTurretHost(pilot, host), "turret-released");
        event("turret-released");
        check(TransformAPI.requestMode(pilot, "fighter"), "turret-mode-unlocked");
        // Set up damage only after deployment and turret release. The production AI flies the entire return.
        pilot.setHitpoints(pilot.getMaxHitpoints() * .68f);
        check(!Moci_LandingSequence.shouldTriggerRefit(pilot), "above-return-threshold");
        pilot.setHitpoints(pilot.getMaxHitpoints() * .55f);
        check(Moci_LandingSequence.shouldTriggerRefit(pilot), "below-return-threshold");
        refitAt = time;
        phase = "refit";
        requested = LandingAPI.requestRefit(pilot);
        check(requested && LandingAPI.isRefitting(pilot), "refit-request");
        event("refit-request");
        refit();
    }

    private void refit() throws JSONException {
        if (time - refitAt > 75) throw new IllegalStateException("Refit timeout: " + lastState);
        var tracker = Moci_MobileSuitRepairTracker.get(pilot);
        if (tracker == null) return;
        if (berth == null && tracker.getBay() != null) berth = tracker.getBay().getSlotId();
        String state = tracker.getState().name();
        if (!state.equals(lastState)) { lastState = state; event(state); }
        if (tracker.wasEmergencyRelease() || state.equals("ABORTED") || state.equals("EMERGENCY_RELEASE"))
            throw new IllegalStateException("Abnormal release: " + state);
        if (tracker.isActive()) {
            var bays = Moci_RepairBayScript.getInstance(host);
            var bay = tracker.getBay();
            check(tracker.getCarrier() == host && berth != null && bay != null && berth.equals(bay.getSlotId())
                && bays != null && bays.isDeckReserved(berth) && bays.getReservedDeckCount() == 1, "single-berth");
            check(!MechTurretAPI.isActive(pilot) && !LandingAPI.canRefit(pilot), "refit-exclusive");
            if (checks.add("duplicate-probed")) check(!LandingAPI.requestRefit(pilot), "duplicate-denied");
        }
        switch (state) {
            case "APPROACHING" -> checks.add("approach");
            case "REPAIRING" -> {
                repaired = true;
                check("soldier".equals(TransformAPI.getMode(pilot)) && !TransformAPI.requestMode(pilot, "fighter"),
                    "refit-mode-lock");
                var bays = Moci_RepairBayScript.getInstance(host);
                check(bays != null && bays.getBay(tracker.getBay()).isOccupied(), "berth-occupied");
                check(Boolean.TRUE.equals(pilot.getCustomData().get(Moci_RepairBayScript.LANDING_ANIM_FINISHED_KEY)), "landed");
            }
            case "TAKING_OFF" -> { tookOff = true; check(repaired && pilot.getHullLevel() > .95f, "repaired-before-launch"); }
            case "COMPLETED" -> {
                check(requested && checks.contains("approach") && repaired && tookOff, "ordered-cycle");
                check(tracker.getCooldownRemaining() > 0 && !LandingAPI.canRefit(pilot), "cooldown-started");
                check("native_launch_complete".equals(pilot.getCustomData().get(Moci_RepairBayScript.LAUNCH_ANIM_FINISH_REASON_KEY)), "native-launch");
                completedAt = time;
                phase = "release";
            }
        }
    }

    private void release() throws JSONException {
        var bays = Moci_RepairBayScript.getInstance(host);
        var same = bays == null ? null : bays.getVacancy(berth);
        boolean free = berth != null && same != null && berth.equals(same.getSlotId()) && !bays.isDeckReserved(berth)
            && bays.getReservedDeckCount() == 0 && !Moci_LaunchLifecycle.isSlotClaimed(host, berth)
            && !bays.getBay(same).isOccupied() && Moci_RefitSession.get(pilot) == null
            && !LandingAPI.isLaunching(pilot) && !LandingAPI.isRefitting(pilot) && !pilot.isLanding() && !pilot.isLiftingOff();
        if (time - completedAt < .25f) return;
        check(free, "berth-reusable");
        if (time - completedAt < 4f || !framePhase.equals("done")) return;
        check(LandingAPI.canRefit(pilot) && pilot.getShipAI() != null && pilot.getHullLevel() > .95f
            && pilot.getCollisionClass() == CollisionClass.FIGHTER, "recovered");
        var after = CombatSquadAPI.getWingmen(pilot);
        check(squadValid(after) && wingmen.equals(after), "same-wingmen-after-launch");
        check(independent() && engine.getPlayerShip() != core, "core-ai-alive");
        event("release-checked");
        done = true;
    }

    private void check(boolean ok, String id) {
        if (!ok) failures.add(id); else checks.add(id);
    }
    private JSONObject sample() throws JSONException {
        var data = new JSONObject().put("seconds", time).put("phase", phase);
        data.put("framePhase", framePhase).put("ejects", ejects).put("redocks", redocks).put("modeChanges", modeChanges);
        if (engine.getPlayerShip() != null) data.put("player", engine.getPlayerShip().getId());
        if (frame != null) data.put("frame", frame.getId()).put("frameHull", frame.getHullSpec().getHullId())
            .put("frameAlive", alive(frame)).put("mode", TransformAPI.getMode(frame));
        if (core != null) data.put("core", core.getId()).put("coreAlive", alive(core))
            .put("coreAI", core.getShipAI() != null).put("coreParent", core.getParentStation() == frame);
        if (ejectionPoint != null) data.put("coreManeuvered", coreManeuvered).put("coreTarget", coreTarget)
            .put("coreDisplacement", Vector2f.sub(core.getLocation(), ejectionPoint, null).length());
        if (pilot == null) return data;
        var tracker = Moci_MobileSuitRepairTracker.get(pilot);
        var bays = Moci_RepairBayScript.getInstance(host);
        var ships = new JSONArray();
        for (var wing : CombatSquadAPI.getWingmen(pilot)) ships.put(new JSONObject().put("id", wing.getId())
            .put("variant", wing.getVariant().getHullVariantId()).put("slot", wing.getCustomData().get("Moci_WingmanIndex")));
        return data.put("leader", pilot.getId()).put("leaderHull", pilot.getHullSpec().getHullId())
            .put("variant", pilot.getVariant().getHullVariantId()).put("wingmen", ships)
            .put("collision", pilot.getCollisionClass().name()).put("hull", pilot.getHullLevel()).put("host", host.getId())
            .put("turret", MechTurretAPI.isActive(pilot)).put("docked", MechTurretAPI.isDocked(pilot))
            .put("state", tracker == null ? "IDLE" : tracker.getState().name()).put("berth", berth)
            .put("cooldown", tracker == null ? 0f : tracker.getCooldownRemaining())
            .put("session", LandingAPI.isRefitting(pilot)).put("slotClaimed", Moci_LaunchLifecycle.isSlotClaimed(host, berth))
            .put("landingReason", pilot.getCustomData().get(Moci_RepairBayScript.LANDING_ANIM_FINISH_REASON_KEY))
            .put("reserved", bays == null ? 0 : bays.getReservedDeckCount()).put("landing", pilot.isLanding())
            .put("liftingOff", pilot.isLiftingOff()).put("launchReason", pilot.getCustomData().get(Moci_RepairBayScript.LAUNCH_ANIM_FINISH_REASON_KEY))
            .put("abort", pilot.getCustomData().get(Moci_RefitSession.LANDING_ABORT_REASON_KEY));
    }
    private void event(String name) throws JSONException {
        events.put(sample().put("event", name));
        nextSample = 0;
    }
    private void publish() throws Exception {
        var result = sample().put("run", run).put("mission", ID).put("sequence", ++sequence).put("events", events)
            .put("funnel", funnelReadings)
            .put("checks", new JSONArray(checks)).put("failures", new JSONArray(failures))
            .put("result", !done ? "running" : failures.isEmpty() ? "passed" : "failed");
        Global.getSettings().writeTextFileToCommon("mechlib_flight_" + (sequence & 1) + ".json", result.toString());
        nextSample = time + 1;
        if (done) engine.setPaused(true);
    }
}
