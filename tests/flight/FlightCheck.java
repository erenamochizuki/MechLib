package data.missions.MechLib_Flight;

import com.fs.starfarer.api.GameState;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.input.InputEventAPI;
import com.fs.starfarer.combat.CombatEngine;
import com.fs.starfarer.combat.CombatState;
import com.fs.state.AppDriver;
import data.hullmods.carrier.*;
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
    private ShipAPI pilot, host;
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
        spawn(1, CONTROL, 0, 8500, 270, false);
        engine.setPlayerShipExternal(host);
        if (AppDriver.getInstance().getCurrentState() instanceof CombatState state) state.setAutopilot(false);
        engine.setPaused(false);
        check(HULL.equals(pilot.getHullSpec().getHullId()) && LEADER.equals(pilot.getVariant().getHullVariantId())
            && pilot != engine.getPlayerShip() && pilot.getShipAI() != null, "example-deployed");
        check(CollisionAPI.isMobileSuit(pilot.getVariant()) && !CollisionAPI.isMobileSuit(host.getVariant()), "identity");
        check(CombatSquadAPI.hasSquad(HULL) && EXPECTED.equals(CombatSquadAPI.getDefaultWingmanVariants(HULL))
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
        }
    }

    private boolean alive(ShipAPI ship) { return ship.isAlive() && !ship.isHulk() && engine.isEntityInPlay(ship); }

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
        check(squadValid(ships), "two-live-wingmen");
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
        if (time - completedAt < 4f) return;
        check(LandingAPI.canRefit(pilot) && pilot.getShipAI() != null && pilot.getHullLevel() > .95f
            && pilot.getCollisionClass() == CollisionClass.FIGHTER, "recovered");
        var after = CombatSquadAPI.getWingmen(pilot);
        check(squadValid(after) && wingmen.equals(after), "same-wingmen-after-launch");
        event("release-checked");
        done = true;
    }

    private void check(boolean ok, String id) {
        if (!ok) failures.add(id); else checks.add(id);
    }
    private JSONObject sample() throws JSONException {
        var data = new JSONObject().put("seconds", time).put("phase", phase);
        if (pilot == null) return data;
        var tracker = Moci_MobileSuitRepairTracker.get(pilot);
        var bays = Moci_RepairBayScript.getInstance(host);
        var ships = new JSONArray();
        for (var wing : CombatSquadAPI.getWingmen(pilot)) ships.put(new JSONObject().put("id", wing.getId())
            .put("variant", wing.getVariant().getHullVariantId()).put("slot", wing.getCustomData().get("Moci_WingmanIndex")));
        return data.put("leader", pilot.getId()).put("variant", pilot.getVariant().getHullVariantId()).put("wingmen", ships)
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
            .put("checks", new JSONArray(checks)).put("failures", new JSONArray(failures))
            .put("result", !done ? "running" : failures.isEmpty() ? "passed" : "failed");
        Global.getSettings().writeTextFileToCommon("mechlib_flight_" + (sequence & 1) + ".json", result.toString());
        nextSample = time + 1;
        if (done) engine.setPaused(true);
    }
}
