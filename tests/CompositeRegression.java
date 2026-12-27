package org.moci.mechlib.tests;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.combat.listeners.HullDamageAboutToBeTakenListener;
import com.fs.starfarer.api.loading.WeaponSlotAPI;
import org.lwjgl.util.vector.Vector2f;
import org.moci.mechlib.api.*;
import org.moci.mechlib.core.UnitCombatPlugin;

import java.lang.reflect.Proxy;
import java.util.*;
import java.util.function.BiFunction;

import static org.moci.mechlib.api.CompositeUnitAPI.*;

/** Interface-level checks. Native child roster removal and the damage sequence need the flight mission. */
public final class CompositeRegression {
    private static int checks;
    private static ShipAPI player;
    private static boolean paused;
    private static final List<ShipAPI> ships = new ArrayList<>();
    private static final CombatEngineAPI engine = fake(CombatEngineAPI.class, (n, a) -> switch (n) {
        case "getShips" -> ships;
        case "isEntityInPlay" -> ships.contains(a[0]);
        case "isPaused" -> paused;
        case "getPlayerShip" -> player;
        case "setPlayerShipExternal" -> player = (ShipAPI) a[0];
        case "getCustomData" -> Map.of();
        default -> null;
    });

    private static final class Hull {
        final Map<String, Object> data = new HashMap<>();
        final List<Object> listeners = new ArrayList<>();
        final List<ShipAPI> parts = new ArrayList<>();
        final Vector2f location = new Vector2f(), velocity = new Vector2f();
        final ShipAPI ship;
        ShipAPI parent;
        WeaponSlotAPI slot;
        ShipAIPlugin ai = fake(ShipAIPlugin.class, (n, a) -> null);
        float hp = 100f;
        int owner, blocked;
        boolean locked, invalidTarget, landing, phased;

        Hull(String id) {
            this(id, null);
        }

        Hull(String id, String parentId) {
            ShipHullSpecAPI spec = fake(ShipHullSpecAPI.class, (n, a) -> switch (n) {
                case "getHullId" -> id;
                case "getDParentHullId" -> parentId;
                case "getBaseHullId" -> "frame";
                default -> null;
            });
            ship = fake(ShipAPI.class, (n, a) -> switch (n) {
                case "getCustomData" -> data;
                case "setCustomData" -> data.put((String) a[0], a[1]);
                case "removeCustomData" -> data.remove(a[0]);
                case "getHullSpec" -> spec;
                case "getChildModulesCopy" -> List.copyOf(parts);
                case "getOwner" -> owner;
                case "getLocation" -> location;
                case "getVelocity" -> velocity;
                case "getCollisionRadius" -> 20f;
                case "isAlive" -> hp > 0;
                case "getHitpoints" -> hp;
                case "getHullLevel" -> hp * 0.01f;
                case "isPhased" -> phased;
                case "isLanding" -> landing;
                case "getParentStation" -> parent;
                case "setParentStation" -> parent = (ShipAPI) a[0];
                case "getStationSlot" -> slot;
                case "setStationSlot" -> slot = (WeaponSlotAPI) a[0];
                case "controlsLocked" -> locked;
                case "setControlsLocked" -> locked = (boolean) a[0];
                case "isInvalidTransferCommandTarget" -> invalidTarget;
                case "setInvalidTransferCommandTarget" -> invalidTarget = (boolean) a[0];
                case "getShipAI" -> ai;
                case "setShipAI" -> ai = (ShipAIPlugin) a[0];
                case "setDefaultAI" -> ai = fake(ShipAIPlugin.class, (method, args) -> null);
                case "blockCommandForOneFrame" -> ++blocked;
                case "addListener" -> listeners.add(a[0]);
                case "removeListener" -> listeners.remove(a[0]);
                case "hasListenerOfClass" -> listeners.stream().anyMatch(((Class<?>) a[0])::isInstance);
                default -> null;
            });
            ships.add(ship);
        }

        Hull add(String name) {
            Hull core = new Hull("pilot");
            core.locked = true;
            core.slot = fake(WeaponSlotAPI.class, (n, a) -> n.equals("getId") ? name : null);
            core.parent = ship;
            parts.add(core.ship);
            return core;
        }

        void tick() { CompositeUnitAPI.advance(engine, ship); }
    }

    public static void main(String[] args) {
        Global.setCombatEngine(engine);
        check(!hasProfiles() && !isDockedCore(null) && getFrame(null) == null, "opt in");
        try {
            new CompositeProfile("x", false, Float.NaN, false, false);
            throw new AssertionError("NaN threshold");
        } catch (IllegalArgumentException expected) { checks++; }
        registerFrame("frame", new CompositeProfile("CORE", true, 0.25f, true, true));
        registerFrame("auto", new CompositeProfile("CORE", false, 0f, false, false));
        damagedFrames();
        manualCycle();
        automatic();
        inactive();
        System.out.println("CompositeRegression: " + checks + " checks passed");
    }

    private static void damagedFrames() {
        check(getProfile("frame_default_D") == getProfile("frame"), "D-hull string lookup");
        check(getProfile("frame_default_D_skin") == null && getProfile("frame_D") == null,
                "only the complete vanilla suffix qualifies");
        var frame = new Hull("frame_default_D", "frame");
        var core = frame.add("CORE");
        var named = new Hull("other_default_D", "auto");
        var pilot = named.add("CORE");
        var skin = new Hull("frame_skin_default_D", "frame_skin");
        skin.add("CORE");
        var driver = new UnitCombatPlugin();
        driver.init(engine);
        driver.advance(.1f, List.of());
        check(frame.listeners.size() == 1 && named.listeners.size() == 1 && skin.listeners.isEmpty(),
                "combat driver follows D-parent metadata without collapsing skins");
        check(getCore(named.ship) == pilot.ship && !eject(named.ship), "parent controls manual ejection");
        check(isDockedCore(core.ship) && getCore(frame.ship) == core.ship && eject(frame.ship)
                && requestRedock(core.ship) && isDockedCore(core.ship), "D-hull eject and redock");
        registerFrame("frame_default_D", getProfile("auto"));
        var override = new Hull("frame_default_D", "frame");
        override.add("CORE");
        check(getProfile("frame_default_D") == getProfile("auto") && !eject(override.ship),
                "explicit D-hull registration overrides the parent");
        ships.clear();
    }

    private static void manualCycle() {
        Hull frame = new Hull("frame"), other = new Hull("frame");
        Hull ignored = frame.add("SHIELD"), core = frame.add("CORE"), twin = other.add("CORE");
        ShipAPI f = frame.ship, c = core.ship;
        WeaponSlotAPI slot = core.slot;
        ShipAIPlugin moduleAI = core.ai;
        player = f;
        check(isDockedCore(c) && getFrame(c) == f && getCore(f) == c, "pre-tick links");
        check(!isDockedCore(ignored.ship) && getFrame(ignored.ship) == null, "ignore unrelated module");
        check(!LandingAPI.canRefit(c), "attached core cannot refit");
        frame.tick();
        frame.tick();
        other.tick();
        check(frame.listeners.size() == 1 && getCore(other.ship) == twin.ship, "bind once per instance");
        List<String> events = new ArrayList<>();
        CompositeListener listener = new CompositeListener() {
            @Override public void onEject(ShipAPI frame, ShipAPI core) {
                check(isEjected(frame) && !requestRedock(core), "event cannot recurse");
                events.add("eject");
                removeListener(this);
            }
        };
        addListener(listener);
        addListener(listener);
        paused = true;
        check(!eject(f), "paused");
        paused = false;
        frame.landing = true;
        check(!eject(f), "landing");
        frame.landing = false;
        check(eject(f) && !eject(f) && getFrame(c) == f && getCore(f) == c, "one ejection");
        check(core.ai != moduleAI && !core.locked && core.parent == null && core.slot == null, "pilot free");
        check(player == c && frame.blocked > 0 && frame.invalidTarget && !LandingAPI.canRefit(f), "dependent frame");
        check(events.equals(List.of("eject")), "event count");
        core.location.x = 200f;
        other.location.set(core.location);
        check(!requestRedock(c) && getFrame(c) == f, "other frame cannot capture core");
        core.location.set(frame.location);
        core.owner = 1;
        check(!requestRedock(c), "wrong side");
        core.owner = 0;
        core.phased = true;
        check(!requestRedock(c), "phased");
        core.phased = false;
        Hull blocker = frame.add("CORE");
        check(!requestRedock(c), "occupied slot");
        frame.parts.remove(blocker.ship);
        check(requestRedock(c) && !isEjected(f) && player == f, "player returns");
        check(core.slot == slot && core.parent == f && core.ai == moduleAI && core.locked, "restore original slot and AI");
        check(!frame.invalidTarget && !requestRedock(c), "no repeat");
        frame.hp = 25f;
        frame.tick();
        check(isEjected(f) && requestRedock(c), "threshold inclusive");
        frame.tick();
        check(!isEjected(f), "redock below threshold does not loop");
        frame.hp = 50f;
        frame.tick();
        frame.hp = 20f;
        frame.tick();
        check(isEjected(f), "threshold rearmed");
        ships.remove(f);
        frame.tick();
        check(!requestRedock(c) && getFrame(c) == null && !frame.invalidTarget, "withdrawn frame cleanup");
    }

    private static void automatic() {
        Hull frame = new Hull("auto"), core = frame.add("CORE");
        frame.tick();
        ShipAPI f = frame.ship, c = core.ship;
        check(!eject(f), "manual forbidden");
        var damage = (HullDamageAboutToBeTakenListener) frame.listeners.get(0);
        check(!damage.notifyAboutToTakeHullDamage(null, f, null, 99f) && !isEjected(f), "non-lethal hit");
        check(!damage.notifyAboutToTakeHullDamage(null, f, null, 100f) && isEjected(f), "fatal hit never negated");
        check(!requestRedock(c) && !frame.invalidTarget && frame.blocked == 0, "autonomous, no redock");
        frame.hp = 0;
        frame.tick();
        check(core.hp == 100f && core.parent == null && getFrame(c) == null, "pilot survives");
    }

    private static void inactive() {
        Hull frame = new Hull("frame");
        frame.tick();
        check(!eject(frame.ship) && frame.listeners.isEmpty(), "no slot");
        Hull core = frame.add("CORE");
        frame.tick();
        core.hp = 0;
        frame.tick();
        check(!eject(frame.ship) && frame.invalidTarget && frame.blocked > 0, "dead pilot leaves dormant frame");
    }

    private static <T> T fake(Class<T> api, BiFunction<String, Object[], Object> handler) {
        return api.cast(Proxy.newProxyInstance(api.getClassLoader(), new Class<?>[] { api }, (p, m, a) -> {
            if (m.getName().equals("hashCode")) return System.identityHashCode(p);
            if (m.getName().equals("equals")) return p == a[0];
            Object result = handler.apply(m.getName(), a);
            if (result != null) return result;
            if (m.getReturnType() == boolean.class) return false;
            if (m.getReturnType() == float.class) return 0f;
            if (m.getReturnType() == int.class) return 0;
            return null;
        }));
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        checks++;
    }
}
