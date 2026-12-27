package org.moci.mechlib.core;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import org.json.JSONException;
import org.json.JSONObject;
import org.moci.mechlib.api.CompositeUnitAPI;
import org.moci.mechlib.api.LandingAPI;
import org.moci.mechlib.api.MechTurretAPI;
import org.moci.mechlib.api.TransformListener;
import org.moci.mechlib.api.TransformMode;
import org.moci.mechlib.api.TransformPolicy;
import org.moci.mechlib.api.TransformProfile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Only immutable hull definitions live across combats. Ship state belongs to its combat entity. */
public final class TransformRuntime {
    private static final String KEY = "mechlib_transform";
    private static final Map<String, TransformProfile> profiles = new HashMap<>();

    public static Map<String, TransformProfile> parse(JSONObject data) throws JSONException {
        return TransformConfig.parse(data);
    }

    public static void register(Map<String, TransformProfile> parsed, String provider) {
        parsed.forEach((id, profile) -> {
            if (profiles.putIfAbsent(id, profile) != null) Global.getLogger(TransformRuntime.class)
                    .warn("[MechLib] Duplicate transform profile for " + id + " in " + provider + "; keeping first");
        });
    }

    public static void registerHull(String id, TransformProfile profile) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Missing transform hull id");
        profiles.put(id.trim(), Objects.requireNonNull(profile));
    }

    public static boolean hasProfiles() { return !profiles.isEmpty(); }
    public static TransformProfile profile(String hullId) {
        return profiles.get(HullIds.key(hullId, profiles.keySet()));
    }

    public static TransformProfile profileForHull(ShipHullSpecAPI hull) {
        return profiles.get(HullIds.key(hull, profiles.keySet()));
    }

    public static TransformRuntime get(ShipAPI ship) {
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.getHullSpec() == null) return null;
        TransformProfile profile = profileForHull(ship.getHullSpec());
        if (profile == null) return null;
        if (ship.getCustomData().get(KEY) instanceof TransformRuntime state) {
            if (state.profile == profile) return state;
            remove(ship);
        }
        var state = new TransformRuntime(ship, profile);
        ship.setCustomData(KEY, state);
        return state;
    }

    public static boolean advance(ShipAPI ship, float amount) {
        var state = get(ship);
        if (state == null) {
            remove(ship);
            return false;
        }
        if (amount > 0f && Float.isFinite(amount)) state.tick(amount);
        return true;
    }

    public static void remove(ShipAPI ship) {
        if (ship == null || !(ship.getCustomData().get(KEY) instanceof TransformRuntime state)) return;
        state.current.clear(ship);
        if (state.incoming != null) state.incoming.clear(ship);
        ship.removeCustomData(KEY);
    }

    private static final class ActiveMode {
        final TransformMode mode;
        final String modifierId;
        boolean applied;

        ActiveMode(TransformMode mode) {
            this.mode = mode;
            this.modifierId = KEY + "_" + mode.id();
        }

        void apply(ShipAPI ship, float level) {
            if (mode.effect() == null) return;
            applied = true;
            mode.effect().apply(ship.getMutableStats(), modifierId, level);
        }

        void clear(ShipAPI ship) {
            if (applied) mode.effect().unapply(ship.getMutableStats(), modifierId);
            applied = false;
        }
    }

    private final ShipAPI ship;
    private final TransformProfile profile;
    private final List<TransformListener> listeners = new ArrayList<>();
    private TransformPolicy policy;
    private ActiveMode current, incoming;
    private float elapsed;
    private boolean notifying;

    private TransformRuntime(ShipAPI ship, TransformProfile profile) {
        this.ship = ship;
        this.profile = profile;
        current = new ActiveMode(profile.modes().get(profile.initialMode()));
        policy = profile.policy();
    }

    public String mode() { return current.mode.id(); }
    public String target() { return incoming == null ? null : incoming.mode.id(); }
    public float level() { return incoming == null ? 1f : Math.min(1f, elapsed / incoming.mode.transitionTime()); }
    public void setPolicy(TransformPolicy policy) { this.policy = policy; }
    public void addListener(TransformListener listener) {
        if (!listeners.contains(listener)) listeners.add(Objects.requireNonNull(listener));
    }
    public void removeListener(TransformListener listener) { listeners.remove(listener); }

    private enum Lock { FREE, DOCKING, TURRET, DISABLED }

    private Lock lock() {
        if (ship.isLanding() || ship.isLiftingOff() || LandingAPI.isRefitting(ship)
                || LandingAPI.isLaunching(ship)) return Lock.DOCKING;
        if (CompositeUnitAPI.isControlRestricted(ship)) {
            return CompositeUnitAPI.isDockedCore(ship) ? Lock.DOCKING : Lock.DISABLED;
        }
        if (MechTurretAPI.isActive(ship)) return Lock.TURRET;
        if (ship.getFluxTracker() != null && ship.getFluxTracker().isOverloaded()) return Lock.DISABLED;
        return Lock.FREE;
    }

    private String requiredMode(Lock lock) {
        return switch (lock) {
            case DOCKING -> profile.dockingMode();
            case TURRET -> profile.turretMode();
            default -> null;
        };
    }

    public boolean request(String id) {
        if (notifying || incoming != null || lock() != Lock.FREE) return false;
        return start(id);
    }

    private boolean start(String id) {
        TransformMode next = profile.modes().get(id);
        if (next == null || next == current.mode) return false;
        if (next.transitionTime() == 0f) {
            settle(next);
        } else {
            incoming = new ActiveMode(next);
            elapsed = 0f;
            emit(Event.STARTED, mode(), id);
        }
        return true;
    }

    public boolean force(String id) {
        TransformMode next = profile.modes().get(id);
        if (notifying || next == null) return false;
        Lock lock = lock();
        if (lock == Lock.DISABLED) return false;
        String required = requiredMode(lock);
        if (required != null && !required.equals(id)) return false;
        settle(next);
        return true;
    }

    private boolean aiControlled() {
        if (ship.getShipAI() == null) return false;
        var engine = Global.getCombatEngine();
        // RC8's CombatEngine.isUIAutopilotOn() inverts the UI flag.
        if (engine == null || engine.getPlayerShip() != ship) return true;
        var ui = engine.getCombatUI();
        return ui != null && ui.isAutopilotOn();
    }

    private void tick(float amount) {
        Lock lock = lock();
        if (lock != Lock.FREE) {
            String required = requiredMode(lock);
            settle(required == null ? current.mode : profile.modes().get(required));
        } else if (incoming == null && policy != null && aiControlled()) {
            String choice = policy.chooseMode(ship, mode(), amount);
            if (choice != null && incoming == null) request(choice);
        }
        if (incoming != null) {
            elapsed += amount;
            if (elapsed >= incoming.mode.transitionTime()) {
                settle(incoming.mode);
            } else {
                float weight = level();
                current.apply(ship, 1f - weight);
                incoming.apply(ship, weight);
            }
        } else if (!current.applied) {
            current.apply(ship, 1f);
        }
        blockWeapons();
    }

    /** Either commit the target, return to the last completed mode, or snap to a third mode. */
    private void settle(TransformMode next) {
        if (incoming == null && next == current.mode) return;
        if (incoming != null && incoming.mode != next) {
            String cancelled = target();
            incoming.clear(ship);
            incoming = null;
            current.apply(ship, 1f);
            emit(Event.CANCELLED, mode(), cancelled);
        }
        if (next == current.mode) return;
        String previous = mode();
        current.clear(ship);
        current = incoming == null ? new ActiveMode(next) : incoming;
        incoming = null;
        current.apply(ship, 1f);
        emit(Event.CHANGED, previous, mode());
    }

    /** Only the slots enabled in both modes may fire during a transition. Preserve other disable sources. */
    private void blockWeapons() {
        var disabled = current.mode.disabledSlots();
        var pending = incoming == null ? null : incoming.mode.disabledSlots();
        if (disabled.isEmpty() && (pending == null || pending.isEmpty())) return;
        List<WeaponAPI> weapons = ship.getAllWeapons();
        for (int i = 0; i < weapons.size(); i++) {
            WeaponAPI weapon = weapons.get(i);
            if (weapon.getSlot() == null) continue;
            String id = weapon.getSlot().getId();
            if (id != null && (disabled.contains(id) || pending != null && pending.contains(id))) {
                weapon.setForceNoFireOneFrame(true);
            }
        }
    }

    private enum Event { STARTED, CANCELLED, CHANGED }

    private void emit(Event event, String from, String to) {
        if (listeners.isEmpty()) return;
        notifying = true;
        try {
            for (TransformListener listener : List.copyOf(listeners)) {
                switch (event) {
                    case STARTED -> listener.onTransitionStarted(ship, from, to);
                    case CANCELLED -> listener.onTransitionCancelled(ship, from, to);
                    case CHANGED -> listener.onModeChanged(ship, from, to);
                }
            }
        } finally {
            notifying = false;
        }
    }
}
