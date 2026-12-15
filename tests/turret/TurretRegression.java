package org.moci.mechlib.tests.turret;

import com.fs.starfarer.api.combat.*;
import data.hullmods.carrier.*;
import data.hullmods.mechturret.Moci_MechTurretMode;
import data.scripts.combat.Moci_LaunchLifecycle;
import data.scripts.ships.ai.Moci_MechTurretAI;
import org.moci.mechlib.api.CollisionAPI;
import org.moci.mechlib.api.MechTurretAPI;

import java.awt.Color;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;

import static org.moci.mechlib.tests.turret.TurretFixture.*;

/** Offline checks against a prebuilt MechLib. Never instantiate the engine's concrete Ship. */
public final class TurretRegression {
    private static int checks;

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }

    private static void verifySource(Path jar, Class<?>... classes) throws Exception {
        for (Class<?> type : classes) {
            var source = type.getProtectionDomain().getCodeSource();
            if (source == null || !jar.equals(Path.of(source.getLocation().toURI()).toRealPath())) {
                throw new AssertionError("Unexpected code source for " + type.getName() + " in " + source);
            }
        }
        System.out.println("Verified MechLib class origins in " + jar);
    }

    private static void group(String name, Runnable test) {
        int start = checks;
        test.run();
        System.out.println(name + " passed (" + (checks - start) + ")");
    }

    private static void identityAndModes() {
        var f = new TurretFixture();
        var mode = new Moci_MechTurretMode();
        check(!mode.isApplicableToShip(f.ship), "unmarked frigate must be excluded");
        for (String id : List.of("mechlib_mobile_suit", "Moci_MobileSuits")) {
            f.mech.mods.add(id);
            check(mode.isApplicableToShip(f.ship) && mode.getUnapplicableReason(f.ship) == null, "identity " + id);
            f.mech.mods.remove(id);
        }
        f.mech.mods.add("mechlib_mobile_suit");
        CollisionAPI.registerAdvancedHullmod("test_advanced");
        f.mech.mods.add("test_advanced");
        check(!mode.isApplicableToShip(f.ship), "advanced frigate must be excluded");
        f.mech.mods.remove("test_advanced");
        check(MechTurretAPI.getMode(f.ship) == null && !MechTurretAPI.release(f.ship)
                && f.mech.listeners.isEmpty(), "queries and idle release must not install a listener");
        f.mech.mods.add(MechTurretAPI.HULLMOD_ID);
        for (String name : List.of("high", "medium", "low", "manual")) {
            String marker = "Moci_mechturret_ai_" + name;
            f.mech.mods.add(marker);
            check(MechTurretAPI.getMode(f.ship).name().equalsIgnoreCase(name), "mode " + name);
            f.mech.mods.remove(marker);
        }
        Moci_MechTurretAI.loadSettings();
        check(Moci_MechTurretAI.releaseKey == 48 && Moci_MechTurretAI.modeSwitchKey == 44, "default B/Z");
    }

    private static void lowFallback() {
        var f = low(1f);
        f.search();
        check(!MechTurretAPI.isActive(f.ship), "healthy low mode must wait");
        f.mech.hull = .6f;
        check(Moci_LandingSequence.shouldTriggerRefit(f.ship)
                && Moci_LandingSequence.findAutomaticRefitTarget(f.ship) == null, "refit needed but no carrier");
        f.search();
        check(MechTurretAPI.isActive(f.ship) && !MechTurretAPI.isDocked(f.ship)
                && MechTurretAPI.getHost(f.ship) == f.host.api, "low mode must reserve the empty turret");
        f.advance(.1f);
        check(MechTurretAPI.isActive(f.ship), "refit demand alone must not break approach");
        f.mech.liftingOff = true;
        f.advance(.1f);
        check(!MechTurretAPI.isActive(f.ship), "native launch takes priority");
        f.mech.liftingOff = false;
        f.search();
        check(MechTurretAPI.isActive(f.ship), "slot is reusable after launch");
        f.mech.data.put("Moci_LandingAIActive", true);
        f.search();
        check(!MechTurretAPI.isActive(f.ship), "landing takes priority");
        f.mech.data.remove("Moci_LandingAIActive");
        f.search();
        f.listener().dock();
        check(MechTurretAPI.isDocked(f.ship) && f.mech.tags.contains("Moci_MechDock")
                && f.mech.ballistic.getPercentMod() == 20f && f.mech.energy.getPercentMod() == 20f,
                "destroyer grants both range bonuses after docking");
        check(MechTurretAPI.release(f.ship) && !MechTurretAPI.isActive(f.ship)
                && MechTurretAPI.getHost(f.ship) == null && !MechTurretAPI.release(f.ship)
                && f.mech.tags.isEmpty() && f.mech.ballistic.getPercentMod() == 0f && f.mech.energy.getPercentMod() == 0f,
                "release clears host, tag and bonuses exactly once");
        f.search();
        f.host.decks = 1;
        check(f.listener().hasTarget() && Moci_LandingSequence.searchForLand(f.ship) != null,
                "a real berth becomes available during approach");
        f.search();
        check(!f.listener().hasTarget(), "yield to berth during approach");
        f.host.decks = 0;
        f.search();
        check(f.listener().hasTarget(), "reacquire turret when berth disappears");
        f.listener().dock();
        f.host.decks = 1;
        f.search();
        check(!f.listener().hasTarget() && !f.mech.tags.contains("Moci_MechDock"), "yield to berth after docking");
    }

    private static void indicator() {
        var f = low(.6f);
        f.search();
        f.player = f.ship;
        f.autopilot = true;
        f.listener().notifyPlayerTurretAutopilotEngaged();
        var layer = CombatEngineLayers.ABOVE_SHIPS_LAYER;
        check(f.effect != null && f.effect.getActiveLayers().equals(EnumSet.of(layer)), "indicator layer");
        f.host.position.set(400f, 300f);
        f.paused = true;
        f.effect.advance(1f);
        check(!f.effect.isExpired(), "paused time must not advance the fade");
        f.paused = false;
        f.effect.advance(.125f);
        f.effect.render(layer, f.viewport);
        var circle = f.sprites.get("mechlib/turret_circle");
        var arrow = f.sprites.get("mechlib/turret_arrow");
        check(circle != null && arrow != null && circle.x == 100f && arrow.x == 100f && circle.y == 80f && arrow.y == 80f
                && circle.width == 57f && circle.height == 57f && arrow.width == 52.5f && arrow.height == 52.5f,
                "committed indicator keeps its anchor and shrinks each sprite independently");
        check(circle.angle == -9f && arrow.angle == -22.5f && circle.alpha == .275f && arrow.alpha == .275f
                && circle.additive && arrow.additive && new Color(255, 96, 96).equals(circle.color)
                && circle.color.equals(arrow.color), "halfway rotation, blend, tint and opacity");
        f.effect.advance(.125f);
        check(f.effect.isExpired(), "fade expires at 0.25 seconds");
    }

    private static void playerTakeover() {
        // Both paths exit before reading the real LWJGL keyboard. No input or GL context is needed.
        for (boolean keepTarget : List.of(false, true)) {
            var f = low(.6f);
            f.search();
            check(MechTurretAPI.getHost(f.ship) == f.host.api, "approach before player takeover");
            var original = f.mech.ai;
            f.simulateInstalledApproachAI();
            f.player = f.ship;
            f.autopilot = false;
            f.mech.target = keepTarget ? f.host.api : null;
            f.mech.ai = null;
            f.advance(.016f);
            f.mech.target = null;
            Moci_MechTurretAI.advanceCompatibilityShell(f.ship, .016f);
            check(!MechTurretAPI.isActive(f.ship) && f.mech.ai == null && f.mech.aiWrites == 0,
                    "manual takeover must not reinstall AI, keepTarget=" + keepTarget);
            f.player = null;
            f.mech.ai = original;
            f.search();
            check(MechTurretAPI.getHost(f.ship) == f.host.api, "player takeover actually frees the only slot");
        }
    }

    private static void approachOwnership() {
        var f = low(.6f);
        var original = f.mech.ai;
        f.search();
        f.simulateInstalledApproachAI();
        var installed = f.mech.ai;
        Moci_MechTurretAI.advanceCompatibilityShell(f.ship, .016f);
        check(f.mech.ai == installed && f.mech.aiWrites == 0 && MechTurretAPI.isActive(f.ship),
                "approach keeps the same installed controller");
        check(MechTurretAPI.release(f.ship) && f.mech.ai == original && f.mech.aiWrites == 1,
                "normal release restores the saved controller exactly once");
        f.search();
        f.simulateInstalledApproachAI();
        var replacement = fake(ShipAIPlugin.class, (n, a) -> null);
        f.mech.ai = replacement;
        Moci_MechTurretAI.advanceCompatibilityShell(f.ship, .016f);
        check(f.mech.ai == replacement && f.mech.aiWrites == 1 && !MechTurretAPI.isActive(f.ship),
                "external AI takeover cancels approach without overwriting its controller");
        f.search();
        f.simulateInstalledApproachAI();
        f.player = f.ship;
        f.mech.ai = null;
        // Reverse the callback order tested in playerTakeover.
        Moci_MechTurretAI.advanceCompatibilityShell(f.ship, .016f);
        check(f.mech.ai == null && f.mech.aiWrites == 1 && !MechTurretAPI.isActive(f.ship),
                "hullmod callback before listener also preserves manual control");
    }

    private static void launchControl() {
        var f = low(.6f);
        f.search();
        f.host.decks = 1;
        var bay = Moci_LandingSequence.searchForLand(f.ship);
        check(MechTurretAPI.isActive(f.ship) && bay != null && Moci_LandingAI.startLanding(f.ship, bay),
                "start landing with an active turret reservation");
        var session = Moci_RefitSession.get(f.ship);
        var tracker = Moci_MobileSuitRepairTracker.get(f.ship);
        check(session != null && tracker != null && !MechTurretAPI.isActive(f.ship)
                && f.mech.ai instanceof Moci_LandingAI, "landing owns AI and frees turret");
        session.enterRepair();
        f.search();
        check(tracker.isRepairing() && f.mech.controlsLocked && !MechTurretAPI.isActive(f.ship),
                "no turret while in repair");
        f.player = f.ship;
        f.mech.ai = null;
        int writes = f.mech.aiWrites;
        session.beginLaunch(null);
        check(f.mech.launches == 1 && !f.mech.controlsLocked && f.mech.target == null
                && tracker.getState() == Moci_MobileSuitRepairTracker.State.TAKING_OFF,
                "refit launches the player and clears the landing target");
        Moci_MechTurretAI.advanceCompatibilityShell(f.ship, .016f);
        f.search();
        check(f.mech.ai == null && f.mech.aiWrites == writes && !MechTurretAPI.isActive(f.ship),
                "takeoff cannot restore stale AI over manual control");
        // The tracker alone must protect the AI, even after the landing flag clears and before native lift-off.
        f.player = null;
        f.mech.ai = fake(ShipAIPlugin.class, (n, a) -> null);
        var replacement = f.mech.ai;
        f.search();
        Moci_MechTurretAI.advanceCompatibilityShell(f.ship, .016f);
        check(!f.mech.liftingOff && !Boolean.TRUE.equals(f.mech.data.get("Moci_LandingAIActive"))
                && !MechTurretAPI.isActive(f.ship) && f.mech.ai == replacement && f.mech.aiWrites == writes,
                "takeoff tracker protects the replacement controller");
        session.finishLaunch();
        check(!tracker.isActive() && Moci_RefitSession.get(f.ship) == null && f.mech.ai == replacement
                && Moci_LaunchLifecycle.hasCapacity(f.host.api), "finish releases deck without restoring stale AI");
        f.host.decks = 0;
        f.advance(4f);
        check(MechTurretAPI.isActive(f.ship), "turret available after takeoff and cooldown");
    }

    private static void initialLaunch() {
        var f = low(.6f);
        f.search();
        f.host.decks = 1;
        var reservation = Moci_LaunchLifecycle.reserve(f.ship, f.host.api);
        check(MechTurretAPI.isActive(f.ship) && reservation != null && reservation.claimSlot("DECK"),
                "reserve deck with a turret approach in progress");
        reservation.start();
        var original = f.mech.ai;
        Moci_MechTurretAI.advanceCompatibilityShell(f.ship, .016f);
        f.search();
        check(Moci_LaunchLifecycle.isLaunching(f.ship) && !f.mech.liftingOff
                && !MechTurretAPI.isActive(f.ship) && f.mech.ai == original && f.mech.aiWrites == 0,
                "launch reservation blocks turret even without native animation flag");
        reservation.release();
        f.host.decks = 0;
        f.search();
        check(!Moci_LaunchLifecycle.isLaunching(f.ship) && MechTurretAPI.getHost(f.ship) == f.host.api,
                "released reservation unblocks turret");
    }

    private static void lowBoundaries() {
        var f = low(.51f);
        f.mech.deploymentHull = .6f;
        f.search();
        check(!MechTurretAPI.isActive(f.ship), "damaged deployment uses the lower repair threshold");
        f.mech.hull = .5f;
        f.search();
        check(MechTurretAPI.isActive(f.ship), "50% damaged-deployment threshold is inclusive");
        f = low(.7f);
        f.host.decks = 1;
        f.search();
        check(!MechTurretAPI.isActive(f.ship) && Moci_LandingSequence.findAutomaticRefitTarget(f.ship) != null,
                "a vacant berth preempts turret search at 70%");
        var other = new Hull("other", ShipAPI.HullSize.FRIGATE);
        f.ships.add(other.api);
        var reservation = Moci_LaunchLifecycle.reserve(other.api, f.host.api);
        check(reservation != null && reservation.claimSlot("DECK"), "other unit occupies the only deck");
        reservation.start();
        f.search();
        check(MechTurretAPI.isActive(f.ship), "carrier with no available deck permits fallback at 70%");
        reservation.release();
        f.search();
        check(!MechTurretAPI.isActive(f.ship), "released deck preempts the fallback");
        f = low(.6f);
        f.mech.weapons.add(fake(WeaponAPI.class, (n, a) -> switch (n) {
            case "usesAmmo" -> true;
            case "getMaxAmmo" -> 10;
            case "getAmmo" -> 0;
            default -> null;
        }));
        f.search();
        check(Moci_LandingSequence.areAllAmmoWeaponsEmpty(f.ship) && !MechTurretAPI.isActive(f.ship),
                "empty ammunition must not cause a dock/release loop");
    }

    public static void main(String[] args) throws Exception {
        verifySource(Path.of(args[0]).toRealPath(), MechTurretAPI.class, CollisionAPI.class,
                Moci_MechTurretMode.class, Moci_MechTurretAI.class, Moci_MechTurretAI.dockListener.class,
                Moci_RefitPolicy.class, Moci_LandingSequence.class, Moci_LandingAI.class, Moci_RepairBayScript.class,
                Moci_RefitSession.class, Moci_MobileSuitRepairTracker.class, Moci_LaunchLifecycle.class);
        group("Identity, modes and B/Z", TurretRegression::identityAndModes);
        group("Low fallback and release", TurretRegression::lowFallback);
        group("Slot indicator", TurretRegression::indicator);
        if (checks != 28) throw new AssertionError("Expected 28 baseline checks, ran " + checks);
        group("Player takeover", TurretRegression::playerTakeover);
        group("Approach AI ownership", TurretRegression::approachOwnership);
        group("Refit and takeoff", TurretRegression::launchControl);
        group("Initial launch", TurretRegression::initialLaunch);
        group("Low-mode boundaries", TurretRegression::lowBoundaries);
        System.out.println("Turret regression passed: " + checks + " checks (28 baseline + " + (checks - 28) + " extra)");
    }
}
