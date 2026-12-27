package data.missions.MechLib_Flight;

import com.fs.starfarer.api.GameState;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.BaseCustomUIPanelPlugin;
import com.fs.starfarer.api.combat.BaseEveryFrameCombatPlugin;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.fleet.FleetGoal;
import com.fs.starfarer.api.fleet.FleetMemberType;
import com.fs.starfarer.api.input.InputEventAPI;
import com.fs.starfarer.api.mission.*;
import com.fs.starfarer.loading.SpecStore;
import com.fs.starfarer.title.TitleScreenState;
import com.fs.state.AppDriver;
import data.hullmods.mobilesuit.Moci_MobileSuitsIDcard;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import org.json.JSONObject;

/** Never accept a mission until the private launcher's fresh title handshake. */
public final class MissionDefinition implements MissionDefinitionPlugin {
    static final String ID = "MechLib_Flight";
    static final String LEADER = "mechlib_example_leader_Test";
    static final String HOST = "mechlib_flight_astral";
    static final String DESTROYER = "mechlib_flight_destroyer_Test";
    static final String FRAME = "mechlib_flight_frame_Test";
    static final String IDENTITY = "mechlib_flight_identity";
    static final String CONTROL = "atlas_Standard";
    static String run;
    static boolean armed;
    static boolean damaged;

    @Override public void defineMission(MissionDefinitionAPI api) {
        api.initFleet(FleetSide.PLAYER, "Flight", FleetGoal.ATTACK, false);
        api.initFleet(FleetSide.ENEMY, "Control", FleetGoal.ATTACK, true);
        api.setFleetTagline(FleetSide.PLAYER, "Example flight");
        api.setFleetTagline(FleetSide.ENEMY, "Distant control");
        api.addBriefingItem("Check squad, collision, docking and a full refit cycle.");
        api.addToFleet(FleetSide.PLAYER, HOST, FleetMemberType.SHIP, true);
        api.addToFleet(FleetSide.PLAYER, LEADER, FleetMemberType.SHIP, false);
        api.addToFleet(FleetSide.PLAYER, FRAME, FleetMemberType.SHIP, false);
        api.addToFleet(FleetSide.PLAYER, DESTROYER, FleetMemberType.SHIP, false);
        api.addToFleet(FleetSide.ENEMY, CONTROL, FleetMemberType.SHIP, false);
        api.initMap(-6000f, 6000f, -10000f, 10000f);
        api.setBackgroundSpriteName("graphics/backgrounds/background5.jpg");
        api.addPlugin(new FlightCheck());
    }

    public static final class DerivedIdentity extends Moci_MobileSuitsIDcard {
        @Override protected void advanceIdentityEffects(ShipAPI ship, float amount) {
            ship.setCustomData(IDENTITY, true);
        }
    }

    public static final class Title extends BaseEveryFrameCombatPlugin {
        private long next;
        @Override public void advance(float amount, List<InputEventAPI> events) {
            if (run != null || Global.getCurrentState() != GameState.TITLE || System.currentTimeMillis() < next) return;
            next = System.currentTimeMillis() + 300;
            var settings = Global.getSettings();
            try {
                if (!settings.fileExistsInCommon("mechlib_flight_start.json") ||
                        !(AppDriver.getInstance().getCurrentState() instanceof TitleScreenState title)
                        || title.isTransitioningToNextState()) return;
                JSONObject request = new JSONObject(settings.readTextFileFromCommon("mechlib_flight_start.json"));
                String owner = settings.readTextFileFromCommon("moci_lab_owner.txt").trim();
                long left = request.getLong("deadline") - System.currentTimeMillis();
                if (!owner.matches("[0-9a-f]{32}") || !owner.equals(request.getString("run")) || left <= 0 || left > 15000) return;
                run = owner;
                damaged = request.optBoolean("damaged");
                boolean rc10 = settings.getVersionString().endsWith("0.98.5a-RC10");
                if ((!rc10 && !settings.getVersionString().endsWith("0.98a-RC8"))
                        || settings.getModManager().isModEnabled("moci_shippack"))
                    throw new IllegalStateException("Expected standalone RC8 or RC10");
                var panel = settings.createCustom(1, 1, new BaseCustomUIPanelPlugin() {
                    private boolean sent;
                    @Override public void advance(float seconds) {
                        if (sent) return;
                        sent = true;
                        try {
                            if (System.currentTimeMillis() > request.getLong("deadline") || title.isTransitioningToNextState()
                                || AppDriver.getInstance().getCurrentState() != title) throw new IllegalStateException("Title changed");
                            accept(title, rc10);
                        } catch (Throwable e) {
                            if (e instanceof VirtualMachineError fatal) throw fatal;
                            if (e instanceof ThreadDeath death) throw death;
                            error(e);
                        }
                    }
                });
                title.getScreenPanel().addComponent(panel).inTL(0, 0);
            } catch (Exception | LinkageError e) { error(e); }
        }

        // The same title-screen adapter as Lab's Moci_LabMission, isolated from its scene globals.
        private static void accept(TitleScreenState title, boolean rc10) throws Throwable {
            // RC10's mission class is named "for", which cannot be referenced directly in Java.
            var lookup = MethodHandles.publicLookup();
            var spec = Class.forName("com.fs.starfarer.title." + (rc10 ? "C.N" : "Object.Oo0O"));
            var mission = Class.forName("com.fs.starfarer.title." + (rc10 ? "C.for" : "Object.L"));
            var all = lookup.findStatic(SpecStore.class, "new", MethodType.methodType(List.class));
            var id = lookup.findVirtual(spec, "\u00d500000", MethodType.methodType(String.class));
            var create = lookup.findConstructor(mission, MethodType.methodType(void.class, spec));
            var accept = lookup.findVirtual(TitleScreenState.class, "missionAccepted", MethodType.methodType(void.class, mission));
            for (Object item : (List<?>) all.invoke()) {
                if (spec.isInstance(item) && ID.equals(id.invoke(item))) {
                    Object selected = create.invoke(item);
                    armed = true;
                    accept.invoke(title, selected);
                    return;
                }
            }
            throw new IllegalStateException("Flight mission missing");
        }
        private static void error(Throwable e) {
            armed = false;
            Global.getLogger(Title.class).error("[MECHLIB-FLIGHT] title failed", e);
            try {
                Global.getSettings().writeTextFileToCommon("mechlib_flight_error.txt", e.toString());
            } catch (Exception write) { Global.getLogger(Title.class).error("[MECHLIB-FLIGHT] write failed", write); }
        }
    }
}
