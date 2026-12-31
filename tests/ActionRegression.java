package org.moci.mechlib.tests;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.input.InputEventAPI;
import com.fs.starfarer.api.loading.*;
import org.lwjgl.util.vector.Vector2f;
import org.moci.mechlib.api.MechActionAPI;
import java.util.*;

import static org.moci.mechlib.tests.AuraRegression.check;
import static org.moci.mechlib.tests.AuraRegression.proxy;

/** Exercise the same install, input and ship-listener path used in combat. */
public final class ActionRegression {
    private static final String LEFT = "Mech_WP_GROUP_L", RIGHT = "Mech_WP_GROUP_R", PAIR = "Mech_WP_COOP_pair";
    private final Map<String,Object> data = new HashMap<>();
    private final List<WeaponAPI> guns = new ArrayList<>();
    private final IdentityHashMap<WeaponAPI,WeaponGroupAPI> groups = new IdentityHashMap<>();
    private final ShipAPI ship;
    private final CombatEngineAPI engine;
    private int listeners, scans;
    private boolean player, paused, dead, overloaded;
    private WeaponGroupAPI selected;

    private ActionRegression() {
        var hull = proxy(ShipHullSpecAPI.class,(m,a)->m.equals("getHullId")?"action_example":null);
        var flux = proxy(FluxTrackerAPI.class,(m,a)->m.equals("isOverloadedOrVenting") && overloaded);
        ship = proxy(ShipAPI.class,(m,a)->switch(m) {
            case "getCustomData" -> data;
            case "setCustomData" -> data.put((String)a[0],a[1]);
            case "removeCustomData" -> data.remove(a[0]);
            case "addListener" -> { listeners++; yield null; }
            case "removeListener" -> { listeners--; yield null; }
            case "getHullSpec" -> hull;
            case "getAllWeapons" -> { scans++; yield guns; }
            case "isAlive" -> !dead;
            case "getSelectedGroupAPI" -> selected;
            case "getWeaponGroupFor" -> groups.get(a[0]);
            case "getMaxFlux" -> 500f;
            case "getFluxTracker" -> flux;
            default -> null;
        });
        engine = proxy(CombatEngineAPI.class,(m,a)->switch(m) {
            case "getPlayerShip" -> player ? ship : null;
            case "isPaused" -> paused;
            default -> null;
        });
        Global.setCombatEngine(engine);
    }

    private final class Gun {
        final WeaponAPI w;
        final WeaponGroupAPI group;
        boolean disabled, firing, muted, auto = true;
        float cooldown, charge;
        boolean beam, burstBeam;
        Gun(String slot, String... tags) {
            var spec = proxy(WeaponSpecAPI.class,(m,a)->m.equals("getTags") ? Set.of(tags) : null);
            var mount = proxy(WeaponSlotAPI.class,(m,a)->m.equals("getId") ? slot : null);
            Vector2f aim = new Vector2f(100,0);
            var ai = proxy(AutofireAIPlugin.class,(m,a)->switch(m) {
                case "getTarget" -> aim;
                case "shouldFire","advance" -> throw new AssertionError("native AI double sampled");
                default -> null;
            });
            group = proxy(WeaponGroupAPI.class,(m,a)->switch(m) {
                case "isAutofiring" -> auto;
                case "getType" -> WeaponGroupType.LINKED;
                case "getAutofirePlugin" -> ai;
                case "toggleOn","toggleOff" -> throw new AssertionError("overrode player group");
                default -> null;
            });
            w = proxy(WeaponAPI.class,(m,a)->switch(m) {
                case "getShip" -> ship;
                case "getSlot" -> mount;
                case "getSpec" -> spec;
                case "getRange" -> 300f;
                case "getLocation" -> new Vector2f();
                case "isDisabled" -> disabled;
                case "isFiring" -> firing;
                case "isInBurst" -> firing && !beam;
                case "isBeam" -> beam;
                case "isBurstBeam" -> burstBeam;
                case "getChargeLevel" -> charge;
                case "getCooldownRemaining" -> cooldown;
                case "setForceNoFireOneFrame" -> { check((boolean)a[0],"erased foreign no-fire"); muted=true; yield null; }
                case "setForceFireOneFrame" -> throw new AssertionError("trigger forced by arbiter");
                default -> null;
            });
            guns.add(w);
            groups.put(w,group);
        }
    }

    private void run() {
        Gun unmarked = new Gun("pd");
        MechActionAPI.installIfTagged(ship);
        check(listeners==0,"unmarked ship");
        Gun a = new Gun("a",PAIR,LEFT), b = new Gun("b",PAIR,LEFT), c = new Gun("c",PAIR,RIGHT);
        Gun other = new Gun("other",LEFT);
        MechActionAPI.installIfTagged(ship);
        MechActionAPI api = MechActionAPI.install(ship);
        check(listeners==1,"one listener");
        var shield = api.register("guard","R");
        var ability = api.register("locked","L","R");
        boolean[] control = {false,false,false};
        api.addDriver((s,dt)->{
            shield.request(0);
            if (control[0]) ability.request(150);
            if (control[1]) ability.commit();
            if (control[2]) ability.release();
        });
        api.advance(.01f);
        check(api.isGranted("other") && !api.isGranted("pair") && shield.isGranted(),"stable tie and atomic denial");
        check(!unmarked.muted && a.muted && b.muted && c.muted && !other.muted,"first-step suppression");
        a.muted = b.muted = c.muted = false;
        api.advance(.01f);
        check(api.isGranted(a.w) && api.isGranted(b.w) && api.isGranted(c.w) && !shield.isGranted(),"one logical candidate");
        check(!a.muted && !b.muted && !c.muted && other.muted,"no internal suppression");
        a.firing = true;
        control[0] = true;
        new Gun("unrelated");
        api.refresh();
        api.advance(.01f);
        check(api.isGranted(a.w) && !ability.isGranted(),"unrelated refit interrupted started burst");
        api.refresh();
        api.advance(.01f);
        check(api.isGranted(a.w) && !ability.isGranted(),"explicit rebind lost participating mount");
        a.firing = false;
        api.advance(.01f);
        check(ability.isGranted(),"three members cannot outscore one stronger action");
        control[0]=false; control[1]=true;
        player=true; selected=other.group;
        api.advance(.01f);
        check(api.isGranted("locked") && !ability.contested(MechActionAPI.MANUAL),"selection alone is not a manual trigger");
        var event=proxy(InputEventAPI.class,(m,args)->switch(m) {
            case "isConsumed" -> false;
            case "isControlDownEvent" -> true;
            default -> null;
        });
        var consumed=proxy(InputEventAPI.class,(m,args)->{
            if (m.equals("isConsumed")) return true;
            throw new AssertionError("read consumed event");
        });
        MechActionAPI.observeInput(engine,List.of(consumed,event));
        api.advance(.01f);
        check(ability.isGranted() && !api.isGranted(other.w),"manual input interrupted commitment");
        control[2]=true;
        api.advance(.01f);
        check(api.isGranted(other.w) && !ability.isGranted(),"manual held through recovery");
        player=false;
        c.disabled=true; other.cooldown=1;
        api.advance(.01f);
        check(api.isGranted(a.w) && !api.isGranted(c.w) && shield.isGranted(),"partial participation");
        a.firing=true;
        c.disabled=false;
        api.advance(.01f);
        check(!api.isGranted(c.w) && shield.isGranted(),"newly ready arm joined an active burst without permission");
        a.firing=false;
        c.disabled=false; c.auto=false; b.auto=false;
        api.advance(.01f);
        check(api.isGranted(a.w) && !api.isGranted(c.w) && !api.isGranted(b.w) && shield.isGranted(),"respect separate autofire groups");
        player=true; selected=a.group;
        api.advance(.01f);
        check(!api.isGranted(a.w) && api.owner("L")==null,"idle selected group locked an arm");
        int before=scans;
        var snap=MechActionAPI.status(ship);
        paused=true; api.advance(1f); paused=false;
        check(MechActionAPI.status(ship).equals(snap) && scans==before,"pause and loadout cache");
        guns.remove(a.w); guns.remove(b.w); guns.remove(c.w);
        api.advance(.6f);
        check(api.find("pair")==null && !snap.equals(MechActionAPI.status(ship)),"same variant refit");
        dead=true; api.advance(.01f);
        check(MechActionAPI.get(ship)==null && listeners==0,"cleanup");
        System.out.println("MechActionAPI: cooperation, conflicts, trial rotation, manual handoff, pause and cleanup passed.");
    }
    private static void independentShips() {
        var first = new ActionRegression();
        var second = new ActionRegression();
        Gun left = first.new Gun("a",PAIR,LEFT);
        Gun right = second.new Gun("b",PAIR,RIGHT);
        var a = MechActionAPI.install(first.ship);
        var b = MechActionAPI.install(second.ship);
        float[] local = new float[2];
        a.addDriver((s,dt) -> local[0] += dt);
        b.addDriver((s,dt) -> local[1] += dt);
        b.advance(.05f);
        for (int i=0; i<8; i++) a.advance(.01f);
        check(a.isGranted(left.w) && b.isGranted(right.w) && a.owner("R")==null && b.owner("L")==null,
                "same group name leaked across ships");
        check(Math.abs(local[0]-.08f)<.00001f && local[1]==.05f, "ship-local substeps");
        left.firing=true;
        a.advance(.01f);
        first.overloaded=true;
        a.advance(.01f);
        check(!a.isGranted(left.w) && left.muted && b.isGranted(right.w),"overload did not release only the affected ship");
        first.overloaded=left.firing=false;
        a.advance(.01f);
        check(a.isGranted(left.w),"failed to recover after overload");
    }

    private static void simultaneousOwners() {
        var rig = new ActionRegression();
        var api = MechActionAPI.install(rig.ship);
        var left = api.register("l","left");
        var right = api.register("r","right");
        var heavy = api.register("both","right","left");
        api.addDriver((s,dt)->{
            left.request(300);
            right.request(300);
            heavy.request(200);
        });
        api.advance(.01f);
        api.advance(.01f);
        check(!heavy.isGranted() && left.contested(200) && right.contested(200),"not all holders saw the conflict");
    }

    private static void beamHandoff() {
        for (boolean finite : new boolean[]{true, false}) {
            var rig = new ActionRegression();
            Gun gun = rig.new Gun("hand",LEFT);
            gun.beam = true;
            gun.burstBeam = finite;
            var api = MechActionAPI.install(rig.ship);
            var blade = api.register("blade","L");
            var other = rig.new Gun("auto",LEFT);
            other.auto = false;
            boolean[] manual = {false};
            api.addDriver((s,dt) -> { if (manual[0]) blade.request(MechActionAPI.MANUAL); });
            api.advance(.01f);
            check(api.isGranted(gun.w),"auto beam trial");
            gun.firing = true;
            gun.charge = .5f;
            manual[0] = true;
            api.advance(.01f);
            check(api.isGranted(gun.w) && !blade.isGranted(),"charge interrupted");
            gun.charge = 1f;
            other.auto = true;
            manual[0] = false;
            for (int i=0; i<3; i++) {
                api.advance(.01f);
                check(api.isGranted(gun.w) && !api.isGranted(other.w),"equal-priority trial interrupted beam");
            }
            manual[0] = true;
            api.advance(.01f);
            check(api.isGranted(gun.w) == finite && blade.isGranted() != finite && gun.muted != finite,
                    finite ? "burst beam interrupted" : "continuous beam locked out manual blade");
        }
    }

    public static void main(String[] args) {
        beamHandoff();
        independentShips();
        simultaneousOwners();
        new ActionRegression().run();
    }
}
