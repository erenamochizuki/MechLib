package org.moci.mechlib.tests.turret;

import com.fs.starfarer.api.combat.*;
import data.hullmods.carrier.*;
import data.hullmods.mechturret.Moci_MechTurretMode;
import data.scripts.combat.Moci_LaunchLifecycle;
import data.scripts.combat.Moci_NavigationIndicator;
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
        var frame = f.sprites.get("mechlib/dock_brackets");
        var pointer = f.sprites.get("mechlib/dock_bearing");
        check(frame != null && pointer != null && frame.x == 100f && pointer.x == 100f && frame.y == 80f && pointer.y == 80f
                && frame.width < 58f && frame.height == frame.width && pointer.width == 64f,
                "confirmation keeps its anchor, closing the brackets inside the fixed bearing");
        check(frame.angle == 30f && pointer.angle == 30f && frame.alpha > 0f && frame.alpha < 1f
                && frame.normalDraws == 1 && frame.glowDraws == 1 && pointer.additive && Color.WHITE.equals(frame.color)
                && pointer.color.equals(frame.color), "confirmation flashes white and fades without spinning");
        f.effect.advance(.125f);
        check(f.effect.isExpired(), "fade expires at 0.25 seconds");
    }

    private static void navigationPreview() {
        var f = low(1f);
        f.player = f.ship;
        f.mech.ai = null;
        f.mech.target = f.host.api;
        var slot = f.host.api.getVariant().getSlot("TURRET");
        Moci_NavigationIndicator.turret(f.ship, f.host.api, slot, false);
        var plugin = f.effect;
        var layer = CombatEngineLayers.ABOVE_SHIPS_LAYER;
        check(plugin != null && !plugin.isExpired(), "manual turret preview");
        plugin.render(layer, f.viewport);
        var frame = f.sprites.get("mechlib/dock_brackets");
        var stops = f.sprites.get("mechlib/dock_limit");
        check(stops.angles.equals(List.of(-10f, 70f)), "arc limits match actual 80 degree slot");
        float small = frame.width;
        plugin.advance(1.1f);
        plugin.render(layer, f.viewport);
        check(frame.width > small * 1.1f && frame.angle == 30f, "brackets breathe without rotation");
        f.host.position.set(120, 150);
        Moci_NavigationIndicator.turret(f.ship, f.host.api, slot, false);
        plugin.advance(1.1f);
        plugin.render(layer, f.viewport);
        check(f.effect == plugin && Math.abs(frame.width-small) < .01f && frame.x == 120 && frame.y == 150,
                "same preview follows the slot and completes a breath");
        f.mech.target = null;
        check(plugin.isExpired(), "clearing target removes preview");

        f = new TurretFixture();
        f.mech.mods.add("mechlib_mobile_suit");
        f.player = f.ship;
        f.mech.ai = null;
        f.host.decks = 1;
        f.mech.target = f.host.api;
        Moci_LandingSequence.advanceLandingLogic(f.ship, .1f);
        var refit = f.effect;
        var bays = Moci_RepairBayScript.getInstance(f.host.api);
        check(refit != null && bays.getReservedDeckCount() == 0 && bays.hasVacancy(), "refit-only preview never reserves");
        refit.render(layer, f.viewport);
        var guides = f.sprites.get("mechlib/refit_guides");
        var lights = f.sprites.get("mechlib/refit_lights");
        check(guides != null && guides.glowDraws == 1 && guides.normalDraws == 1 && lights.glowDraws == 3
                && !f.sprites.containsKey("mechlib/dock_brackets"),
                "refit has three pairs of lights and no turret reticle");
        float width = guides.width;
        float alpha = lights.alpha;
        refit.advance(.8f);
        refit.render(layer, f.viewport);
        check(guides.width > width && lights.alpha != alpha, "guide pulse and sequential lights");
        f.host.phased = true;
        Moci_LandingSequence.advanceLandingLogic(f.ship, .1f);
        check(refit.isExpired() && bays.getReservedDeckCount() == 0, "unavailable berth clears the guide");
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

    private static void refitBerths() {
        for (boolean taken : List.of(false, true)) {
            var f = new TurretFixture();
            f.mech.mods.add("mechlib_mobile_suit");
            f.player = f.ship;
            var ai = f.mech.ai;
            f.mech.ai = null;
            f.mech.target = f.host.api;
            f.host.decks = 2;
            Moci_LandingSequence.advanceLandingLogic(f.ship, .1f);
            var bays = Moci_RepairBayScript.getInstance(f.host.api);
            var a = bays.getVacancyFor(f.ship, "DECK");
            var b = bays.getVacancyFor(f.ship, "SPARE");
            var preview = f.anchor.equals(a.getLocation()) ? a : b;
            var spare = preview == a ? b : a;
            check(f.anchor.equals(preview.getLocation()) && !f.anchor.equals(f.host.position), "guide starts on a real berth");
            var guide = f.effect;
            f.host.deckFacing += 12f;
            preview.getLocation().translate(40, -17);
            for (int i=0; i<45; i++) {
                Moci_LandingSequence.advanceLandingLogic(f.ship, .016f);
                if (f.effect != guide || !f.anchor.equals(preview.getLocation())) throw new AssertionError("preview rerolled");
            }
            guide.render(CombatEngineLayers.ABOVE_SHIPS_LAYER, f.viewport);
            check(f.sprites.get("mechlib/refit_guides").angle == preview.getFacing() - 90f
                    && bays.getReservedDeckCount() == 0, "guide tracks berth motion and facing without reserving");
            if (taken) {
                var other = new Hull("other", ShipAPI.HullSize.FRIGATE);
                f.ships.add(other.api);
                check(bays.getBay(preview).tryReserve(other.api), "another ship can occupy the previewed berth");
                Moci_LandingSequence.advanceLandingLogic(f.ship, .016f);
                check(f.anchor.equals(spare.getLocation()) && bays.getReservedDeckCount() == 1,
                        "occupied preview moves to the free berth only");
            }
            f.mech.ai = ai;
            f.autopilot = true;
            Moci_LandingSequence.advanceLandingLogic(f.ship, .016f);
            var actual = Moci_MobileSuitRepairTracker.get(f.ship).getBay();
            check(actual == (taken ? spare : preview) && f.anchor.equals(actual.getLocation())
                    && f.effect == guide && bays.getReservedDeckCount() == (taken ? 2 : 1),
                    "confirmation and reservation use the same real berth");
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

    private static void damagedHost() {
        var f = low(.6f);
        check(Moci_MechTurretAI.canUseAsTurretHost(f.ship, f.host.api), "normal host accepts docking");
        f.host.dParent = "host";
        f.host.parentHull = fake(ShipHullSpecAPI.class,
                (n, a) -> n.equals("hasTag") && "Moci_CannotDock".equals(a[0]));
        check(!Moci_MechTurretAI.canUseAsTurretHost(f.ship, f.host.api), "damaged host keeps the docking ban");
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
        group("Damaged host", TurretRegression::damagedHost);
        group("Navigation previews", TurretRegression::navigationPreview);
        group("Refit berths", TurretRegression::refitBerths);
        System.out.println("Turret regression passed: " + checks + " checks (28 baseline + " + (checks - 28) + " extra)");
    }
}
