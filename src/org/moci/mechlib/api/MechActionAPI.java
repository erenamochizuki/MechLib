package org.moci.mechlib.api;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.combat.listeners.AdvanceableListener;
import com.fs.starfarer.api.input.InputEventAPI;
import com.fs.starfarer.api.loading.WeaponGroupType;
import org.lwjgl.util.vector.Vector2f;
import org.moci.mechlib.core.WeaponActions;

import java.util.*;

/**
 * One arbiter per ship. A tag identifies a resource (GROUP) or one logical weapon (COOP).
 * The game still owns weapon groups, AI, ammunition, damage and the actual trigger.
 * Scripted actions are collected before any decision, then advanced after all grants are frozen.
 */
public final class MechActionAPI implements AdvanceableListener {
    public static final String GROUP = "Mech_WP_GROUP_", COOP = "Mech_WP_COOP_";
    public static final int MANUAL = 500, MELEE = 300, HEAVY = 200, NORMAL = 100;
    private static final String KEY = "org.moci.mechlib.actions";
    private static final int IDLE = -1;
    private static final String[] NONE = new String[0];

    public interface Driver {
        void collect(ShipAPI ship, float amount);
        default void afterDecision(ShipAPI ship, float amount) {}
    }

    private final ShipAPI ship;
    private final List<Driver> drivers = new ArrayList<>();
    private final List<Action> actions = new ArrayList<>(), queue = new ArrayList<>();
    private final Map<String,Action> byId = new LinkedHashMap<>(), owners = new HashMap<>();
    private final List<String> assigned = new ArrayList<>();
    private final IdentityHashMap<WeaponAPI,Member> byWeapon = new IdentityHashMap<>();
    private final List<WeaponAPI> loadout = new ArrayList<>();
    private Object hull, variant;
    private float refreshIn;
    private long step, bindingVersion;
    private boolean collecting, down, pressed;
    private WeaponGroupAPI pressedGroup;

    private MechActionAPI(ShipAPI ship) { this.ship = ship; }

    public static MechActionAPI get(ShipAPI ship) {
        return ship != null && ship.getCustomData().get(KEY) instanceof MechActionAPI api ? api : null;
    }

    /** Called by the MechLib identity hullmod. Unmarked ships need no recurring listener. */
    public static void installIfTagged(ShipAPI ship) {
        if (ship == null || get(ship) != null) return;
        if (WeaponActions.profile(ship) != null) { install(ship); return; }
        var weapons = ship.getAllWeapons();
        if (weapons == null) return;
        for (int i = 0; i < weapons.size(); i++) {
            WeaponAPI w = weapons.get(i);
            if (w.getSpec() == null || w.getSpec().getTags() == null) continue;
            for (String tag : w.getSpec().getTags()) {
                if (tag.startsWith(GROUP) || tag.startsWith(COOP)) { install(ship); return; }
            }
        }
    }

    /** Idempotent. A ship without the identity hullmod can install this from its own hullmod. */
    public static MechActionAPI install(ShipAPI ship) {
        MechActionAPI api = get(Objects.requireNonNull(ship));
        if (api != null) return api;
        api = new MechActionAPI(ship);
        ship.setCustomData(KEY, api);
        ship.addListener(api);
        return api;
    }

    public void addDriver(Driver driver) {
        if (!drivers.contains(Objects.requireNonNull(driver))) drivers.add(driver);
    }

    /** Rebind on the next ship step, e.g. after replacing a mount in combat. */
    public void refresh() { refreshIn = 0; hull = null; }

    /** Takes over intent generation for this id. Pass resource suffixes, without the GROUP prefix. */
    public Action register(String id, String... required) {
        Action a = action(id);
        a.scripted = true;
        for (String resource : required) add(a.base, name(resource));
        return a;
    }

    public Action find(String id) { return byId.get(id); }
    public boolean isGranted(String id) { Action a = find(id); return a != null && a.granted; }
    public boolean isGranted(WeaponAPI weapon) {
        Member m = byWeapon.get(weapon);
        return m == null || m.action.granted && m.participates;
    }
    public String owner(String resource) {
        Action a = owners.get(resource);
        return a == null ? null : a.id;
    }

    private static String name(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Empty MechLib action or group");
        return value;
    }
    private Action action(String id) {
        Action a = byId.get(name(id));
        if (a == null) {
            a = new Action(id);
            byId.put(id, a);
            actions.add(a);
        }
        return a;
    }
    private static void add(List<String> list, String key) { if (!list.contains(key)) list.add(key); }
    private static void merge(List<String> into, List<String> from) {
        for (int i=0; i<from.size(); i++) add(into, from.get(i));
    }

    public final class Action {
        private final String id;
        private final List<Member> members = new ArrayList<>();
        private final List<String> base = new ArrayList<>(), required = new ArrayList<>(),
                preferred = new ArrayList<>(), held = new ArrayList<>();
        private boolean scripted, granted, committed, sustaining, subset, heavy;
        private int score = IDLE, denied = IDLE, lastDenied = IDLE, order;
        private long waitingSince = Long.MAX_VALUE;
        private String reason = "idle";

        private Action(String id) { this.id = id; }
        public String id() { return id; }
        public boolean isGranted() { return granted; }
        public boolean contested(int priority) { return lastDenied >= priority; }
        public int memberCount() { return members.size(); }
        public WeaponAPI member(int index) { return members.get(index).weapon; }
        /** Check this before reusing a cached list of member instances. */
        public long bindingVersion() { return bindingVersion; }

        /** Include only the named participants this step. With no calls, all scripted mounts participate. */
        public void include(WeaponAPI weapon) {
            if (!collecting) throw new IllegalStateException("Include during collect");
            Member m = byWeapon.get(weapon);
            if (m == null || m.action != this) throw new IllegalArgumentException("Unbound participant in " + id);
            subset = true;
            m.participates = true;
        }
        public void request(int priority) { request(priority, NONE); }
        public void request(int priority, String... groups) {
            if (!collecting || priority < 0) throw new IllegalStateException("Request during collect with nonnegative priority");
            score = Math.max(score, priority);
            for (String group : groups) add(required, name(group));
        }
        /** Optional resources form one set, granted together only after hard requests. */
        public void prefer(String... groups) {
            if (!collecting) throw new IllegalStateException("Prefer during collect");
            for (String group : groups) add(preferred, name(group));
        }
        /** Renew the preceding grant (including optional resources) for this step of a real action. */
        public void commit() {
            if (!collecting) throw new IllegalStateException("Renew during collect");
            if (granted) committed = true;
        }
        /** Stop renewing a grant. The already published decision never changes mid-step. */
        public void release() {
            if (!collecting) throw new IllegalStateException("Release during collect");
            committed = false;
            score = IDLE;
            required.clear();
            preferred.clear();
        }
        private void reset() {
            lastDenied = denied;
            denied = score = IDLE;
            committed = sustaining = subset = false;
            required.clear();
            preferred.clear();
            for (int i=0; i<members.size(); i++) {
                Member m = members.get(i);
                m.previous = granted && m.participates;
                m.participates = false;
            }
        }
        private void finishRequest() {
            if (committed) {
                required.clear();
                merge(required, held);
                preferred.clear();
            } else merge(required, base);
            for (int i=0; i<members.size(); i++) {
                Member m = members.get(i);
                if (scripted && !subset) m.participates = true;
                // A newly ready member cannot borrow an earlier grant for a different set of limbs.
                if (committed && !m.previous) m.participates = false;
                else if (m.participates && !committed) merge(required, m.groups);
            }
            // An obstructed heavy gun may keep aiming without ever firing. Offer a waiting
            // normal weapon the next trial, but never preempt a charge or a manual trigger.
            if (!scripted && !committed && !sustaining && granted && score == HEAVY && lastDenied >= NORMAL)
                score = NORMAL;
            granted = false;
            held.clear();
            reason = "idle";
            if (score >= 0 || committed) queue.add(this);
            else waitingSince = Long.MAX_VALUE;
        }
        private boolean reserve(List<String> groups, boolean optional) {
            Action blocker = null;
            boolean equalTrial = true;
            for (int i=0; i<groups.size(); i++) {
                Action other = owners.get(groups.get(i));
                if (other != null && other != this) {
                    if (optional) return false;
                    other.denied = Math.max(other.denied,score);
                    if (blocker == null || other.id.compareTo(blocker.id) < 0) blocker = other;
                    if (other.committed || other.score != score) equalTrial = false;
                }
            }
            if (blocker != null) {
                reason = blocker.id;
                // Rotate equally qualified trials only while the same contest is live.
                if (!equalTrial) waitingSince = Long.MAX_VALUE;
                else if (waitingSince == Long.MAX_VALUE) waitingSince = step;
                return false;
            }
            for (int i=0; i<groups.size(); i++) {
                String key = groups.get(i);
                if (owners.put(key, this) == null) assigned.add(key);
                add(held,key);
            }
            return true;
        }
        private void decide() {
            if (!reserve(required, false)) return;
            granted = true;
            reason = committed ? "active" : "granted";
            waitingSince = Long.MAX_VALUE;
        }
    }

    private static final class Member {
        final WeaponAPI weapon;
        final Action action;
        final List<String> groups;
        boolean participates, previous;
        Member(WeaponAPI w, Action a, List<String> groups) {
            weapon = w; action = a; this.groups = groups;
        }
    }

    private void refreshBindings(float dt) {
        refreshIn -= dt;
        boolean changed = hull != ship.getHullSpec() || variant != ship.getVariant();
        if (!changed && refreshIn > 0f) return;
        refreshIn = .5f;
        List<WeaponAPI> all = ship.getAllWeapons();
        if (all == null) all = List.of();
        changed |= all.size() != loadout.size();
        for (int i=0; !changed && i<all.size(); i++) changed = all.get(i) != loadout.get(i);
        if (!changed) return;
        bindingVersion++;
        hull = ship.getHullSpec();
        variant = ship.getVariant();
        loadout.clear(); loadout.addAll(all);
        // Rebuilding unrelated slots must not cancel a burst or transfer its grant to a replacement.
        var prior = new IdentityHashMap<>(byWeapon);
        for (Action a : actions) {
            a.members.clear();
            a.heavy = false;
        }
        byWeapon.clear();
        owners.clear();
        assigned.clear();
        var profile = WeaponActions.profile(ship);
        for (WeaponAPI w : loadout) {
            if (w.getSlot() == null || "blah".equals(w.getSlot().getId())) continue;
            String slot = w.getSlot().getId();
            List<String> groups = new ArrayList<>();
            String coop = null;
            var tags = w.getSpec() == null ? null : w.getSpec().getTags();
            if (tags != null) for (String tag : tags) {
                if (tag.startsWith(GROUP)) add(groups, name(tag.substring(GROUP.length())));
                if (tag.startsWith(COOP)) {
                    String id = name(tag.substring(COOP.length()));
                    if (coop != null && !coop.equals(id)) throw new IllegalArgumentException("Multiple COOP tags on " + w.getId());
                    coop = id;
                }
            }
            var rule = profile == null ? null : profile.slots().get(slot);
            if (rule != null) {
                merge(groups, rule.groups());
                if (rule.action() != null) coop = rule.action();
            }
            if (groups.isEmpty() && coop == null && !(byId.containsKey(slot) && byId.get(slot).scripted)) continue;
            Action a = action(coop == null ? slot : coop);
            if (rule != null && rule.heavy()) a.heavy = true;
            Member m = prior.get(w);
            if (m == null || m.action != a || m.groups.size() != groups.size() || !m.groups.containsAll(groups))
                m = new Member(w, a, groups);
            a.members.add(m);
            byWeapon.put(w, m);
        }
        for (int i=actions.size()-1; i>=0; i--) {
            Action a = actions.get(i);
            if (!a.scripted && a.members.isEmpty()) {
                byId.remove(a.id);
                actions.remove(i);
            } else a.order = profile == null ? 0 : profile.rank(a.id);
        }
    }

    /** Called from the existing combat input plugin. Never consumes native controls. */
    public static void observeInput(CombatEngineAPI engine, List<InputEventAPI> events) {
        ShipAPI ship = engine.getPlayerShip();
        MechActionAPI api = get(ship);
        if (api == null) return;
        CombatUIAPI ui = engine.getCombatUI();
        if (ship.getShipAI() != null || engine.isPaused() || engine.isUIShowingDialog()
                || ui != null && (ui.isShowingCommandUI() || ui.isShowingDeploymentDialog())) {
            api.down = api.pressed = false;
            return;
        }
        if (events == null) return;
        for (InputEventAPI e : events) {
            if (e == null || e.isConsumed()) continue;
            if (e.isControlUpEvent("SHIP_FIRE")) api.down = false;
            if (!e.isRepeat() && e.isControlDownEvent("SHIP_FIRE")) {
                api.down = api.pressed = true;
                api.pressedGroup = ship.getSelectedGroupAPI();
            }
        }
    }

    private static boolean live(WeaponAPI weapon) {
        return !weapon.isDisabled() && !weapon.isPermanentlyDisabled() && !weapon.isForceDisabled();
    }
    private static boolean started(WeaponAPI w) {
        return w.isInBurst() || w.isFiring() && (w.getChargeLevel() > 0 || w.getCooldownRemaining() <= 0);
    }

    /** Never advance another plugin or query shouldFire twice. A native grant is only a trial. */
    private int nativeScore(WeaponAPI w, boolean pilot) {
        if (w.isForceNoFireOneFrame() || w.getCooldownRemaining() > 0 || w.usesAmmo() && w.getAmmo() <= 0
                || w.getFluxCostToFire() > ship.getMaxFlux() - ship.getCurrFlux()
                && !w.hasAIHint(WeaponAPI.AIHints.FIRE_WHEN_INEFFICIENT)) return IDLE;
        WeaponGroupAPI group = ship.getWeaponGroupFor(w);
        if (group == null || group.getType() == WeaponGroupType.ALTERNATING
                && group.getActiveWeapon() != null && group.getActiveWeapon() != w) return IDLE;
        boolean selected = group == ship.getSelectedGroupAPI();
        if (pilot && selected) return down || pressed ? MANUAL : IDLE;
        if (!group.isAutofiring() && (pilot || !selected)) return IDLE;
        AutofireAIPlugin ai = group.getAutofirePlugin(w);
        CombatEntityAPI enemy = ai == null ? null : ai.getTargetShip();
        if (enemy == null && ai != null) enemy = ai.getTargetMissile();
        Vector2f aim = ai == null ? null : ai.getTarget();
        if (enemy == null && aim == null && selected) enemy = ship.getShipTarget();
        if (enemy != null && (enemy.isExpired() || enemy instanceof ShipAPI target
                && (!target.isAlive() || target.isPhased() || target.getOwner() == ship.getOwner()))) return IDLE;
        if (aim == null && enemy != null) aim = enemy.getLocation();
        if (aim == null) return IDLE;
        float dx = w.getLocation().x - aim.x, dy = w.getLocation().y - aim.y;
        float reach = w.getRange() + (enemy == null ? 0 : enemy.getCollisionRadius());
        if (dx*dx + dy*dy > reach*reach || w.distanceFromArc(aim) > 0f) return IDLE;
        return NORMAL;
    }

    private void collectNative(Action a, boolean pilot) {
        boolean blocked = ship.isPhased() || ship.controlsLocked() || ship.isHoldFire() || ship.isHoldFireOneFrame()
                || ship.getFluxTracker() != null && ship.getFluxTracker().isOverloadedOrVenting();
        if (blocked) return;
        for (int i=0; i<a.members.size(); i++) {
            Member m = a.members.get(i);
            if (!live(m.weapon)) continue;
            boolean firing = m.previous && started(m.weapon);
            // A continuous beam has no burst end. After charging, keep it stable only
            // against equal-priority trials and let higher-priority actions take over.
            boolean sustaining = firing && m.weapon.isBeam() && !m.weapon.isBurstBeam()
                    && m.weapon.getChargeLevel() >= 1f;
            int value = firing && !sustaining ? NORMAL : nativeScore(m.weapon, pilot);
            if (value < 0) continue;
            if (sustaining) a.sustaining = true;
            else if (firing) a.commit();
            m.participates = true;
            a.request(value == NORMAL && a.heavy ? HEAVY : value);
        }
    }

    // Small per-ship queues. Resolve in a stable order without allocating a sort buffer every step.
    private static boolean before(Action a, Action b) {
        if (a.committed != b.committed) return a.committed;
        if (a.score != b.score) return a.score > b.score;
        if (a.sustaining != b.sustaining) return a.sustaining;
        if (a.waitingSince != b.waitingSince) return a.waitingSince < b.waitingSince;
        if (a.order != b.order) return a.order < b.order;
        return a.id.compareTo(b.id) < 0;
    }
    @Override public void advance(float amount) {
        CombatEngineAPI engine = Global.getCombatEngine();
        if (amount <= 0 || !Float.isFinite(amount) || engine == null || engine.isPaused()) return;
        if (!ship.isAlive() || ship.isHulk() || ship.wasRemoved() || engine.isCombatOver()) {
            owners.clear(); queue.clear(); byWeapon.clear(); loadout.clear();
            actions.clear(); byId.clear(); drivers.clear();
            ship.removeCustomData(KEY);
            ship.removeListener(this);
            return;
        }
        step++;
        refreshBindings(amount);
        boolean pilot = ship == engine.getPlayerShip() && ship.getShipAI() == null;
        if (!pilot || pressedGroup != ship.getSelectedGroupAPI()) down = pressed = false;
        collecting = true;
        for (int i=0; i<actions.size(); i++) {
            Action a = actions.get(i);
            a.reset();
            if (!a.scripted) collectNative(a, pilot);
        }
        for (int i=0; i<drivers.size(); i++) drivers.get(i).collect(ship, amount);
        collecting = false;
        pressed = false;
        queue.clear();
        // Keep the map nodes for static resource names across simulation steps.
        for (int i=0; i<assigned.size(); i++) owners.put(assigned.get(i), null);
        assigned.clear();
        for (int i=0; i<actions.size(); i++) actions.get(i).finishRequest();
        for (int i=1; i<queue.size(); i++) {
            Action a = queue.get(i);
            int j = i;
            while (j>0 && before(a,queue.get(j-1))) { queue.set(j,queue.get(j-1)); j--; }
            queue.set(j,a);
        }
        int ordinary = 0;
        while (ordinary < queue.size() && (queue.get(ordinary).committed || queue.get(ordinary).score > 0))
            queue.get(ordinary++).decide();
        for (int i=0; i<queue.size(); i++) {
            Action a = queue.get(i);
            if (a.granted && !a.preferred.isEmpty()) a.reserve(a.preferred,true);
        }
        for (int i=ordinary; i<queue.size(); i++) queue.get(i).decide();
        for (int i=0; i<drivers.size(); i++) drivers.get(i).afterDecision(ship, amount);
        for (int i=0; i<actions.size(); i++) {
            Action a = actions.get(i);
            for (int j=0; j<a.members.size(); j++) {
                Member m = a.members.get(j);
                if (!a.granted || !m.participates) m.weapon.setForceNoFireOneFrame(true);
            }
        }
    }

    /** Immutable diagnostic snapshot, produced only on demand. */
    public static Map<String,Object> status(ShipAPI ship) {
        MechActionAPI api = get(ship);
        if (api == null) return Map.of();
        Map<String,String> used = new TreeMap<>();
        api.owners.forEach((key,value) -> { if (value != null) used.put(key,value.id); });
        Map<String,Object> results = new LinkedHashMap<>();
        for (Action a : api.actions) {
            List<String> slots = new ArrayList<>(), participants = new ArrayList<>();
            for (Member m : a.members) {
                String slot = m.weapon.getSlot().getId();
                slots.add(slot);
                if (a.granted && m.participates) participants.add(slot);
            }
            results.put(a.id,Map.of("granted",a.granted,"committed",a.committed,"reason",a.reason,
                    "members",List.copyOf(slots),"participants",List.copyOf(participants),
                    "priority",a.score,"groups",List.copyOf(a.held)));
        }
        return Map.of("step",api.step,"actions",Collections.unmodifiableMap(results),"owners",Map.copyOf(used));
    }
}
