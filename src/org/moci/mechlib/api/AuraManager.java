package org.moci.mechlib.api;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.BaseEveryFrameCombatPlugin;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.input.InputEventAPI;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Register from the combat thread. One plugin per battle, one grid query per refreshing source.
 * Spatial registrations in callbacks take effect next tick. Membership and queries are synchronous.
 * Reuse each definition across ships. Static definitions must never capture combat objects.
 */
public final class AuraManager {
    private static final String KEY = "org.moci.mechlib.auras";
    private AuraManager() {}

    /** Idempotent for a source and definition. Two distinct definitions must not share an ID. */
    public static void register(ShipAPI source, AuraSpec spec) {
        Objects.requireNonNull(source);
        Objects.requireNonNull(spec);
        CombatEngineAPI engine = Global.getCombatEngine();
        if (engine == null || engine.isCombatOver()) return;
        getOrCreate(engine).set(source, spec, true);
    }

    /** Retire only this source's contribution. Coverage is reconciled on the next unpaused tick. */
    public static void unregister(ShipAPI source, AuraSpec spec) {
        Runtime runtime = get(Global.getCombatEngine());
        if (runtime != null) runtime.set(Objects.requireNonNull(source), Objects.requireNonNull(spec), false);
    }

    /** The last resolved coverage. A read never installs a plugin. */
    public static boolean isCovered(ShipAPI target, AuraSpec spec) {
        Runtime runtime = get(Global.getCombatEngine());
        Group group = runtime == null ? null : runtime.groups.get(spec.id);
        return group != null && group.spec == spec && group.targets.containsKey(target);
    }

    /** Immutable definition for an explicitly registered, battle-wide group. */
    public static final class Presence {
        private final String id;
        private final Predicate<ShipAPI> admit, whileValid;

        private Presence(String id, Predicate<ShipAPI> admit, Predicate<ShipAPI> whileValid) {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("Missing presence id");
            this.id = id;
            this.admit = Objects.requireNonNull(admit);
            this.whileValid = Objects.requireNonNull(whileValid);
        }
    }

    /** Test eligibility on entry and while the ship remains registered. */
    public static Presence presence(String id, Predicate<ShipAPI> whileValid) {
        return presence(id, ship -> true, whileValid);
    }

    /** Separate a stable admission test from the cheap checks needed on every read and frame. */
    public static Presence presence(String id, Predicate<ShipAPI> admit, Predicate<ShipAPI> whileValid) {
        return new Presence(id, admit, whileValid);
    }

    /** A ship can report itself every frame. Duplicate registrations skip the admission test. */
    public static void register(ShipAPI ship, Presence spec) {
        Objects.requireNonNull(ship);
        Objects.requireNonNull(spec);
        CombatEngineAPI engine = Global.getCombatEngine();
        if (engine == null || engine.isCombatOver()) return;
        Runtime runtime = get(engine);
        Population group = runtime == null ? null : runtime.population(spec);
        if (group != null && group.index.contains(ship)) return;
        if (!live(engine, ship) || !spec.admit.test(ship) || !spec.whileValid.test(ship)) return;
        if (group == null) {
            group = new Population(spec);
            getOrCreate(engine).populations.put(spec.id, group);
        }
        group.add(ship);
    }

    public static void unregister(ShipAPI ship, Presence spec) {
        Runtime runtime = get(Global.getCombatEngine());
        if (runtime == null) return;
        Population group = runtime.population(spec);
        if (group != null) {
            group.remove(ship);
            runtime.retireIfEmpty(group);
        }
    }

    public static List<ShipAPI> members(Presence spec) {
        return members(Global.getCombatEngine(), spec);
    }

    /**
     * Immutable snapshot in registration order. Compare by reference to detect membership changes,
     * including same-count replacements. Ships themselves remain live engine objects.
     * No engine-wide scan, spatial query or plugin installation.
     */
    public static List<ShipAPI> members(CombatEngineAPI engine, Presence spec) {
        Runtime runtime = get(engine);
        if (runtime == null || engine.isCombatOver()) return List.of();
        Population group = runtime.population(spec);
        if (group == null) return List.of();
        group.prune(engine);
        runtime.retireIfEmpty(group);
        return group.snapshot();
    }

    /** Immediate inclusive center-distance query, independent of aura refresh intervals. */
    public static void forEachNearby(ShipAPI source, float range, AuraFilter filter, Consumer<ShipAPI> visitor) {
        ShipTraversal.forEachNearby(source, range, filter, visitor);
    }

    /** Grid candidates only. The caller decides exact edge distances and current eligibility. */
    public static void forEachBroadPhase(ShipAPI source, float radius, AuraFilter filter, Consumer<ShipAPI> visitor) {
        forEachBroadPhase(source, radius, 0f, filter, visitor);
    }

    public static void forEachBroadPhase(ShipAPI source, float radius, float margin,
                                         AuraFilter filter, Consumer<ShipAPI> visitor) {
        ShipTraversal.forEachBroadPhase(source, radius, margin, filter, visitor);
    }

    /** Synchronously visit all other ships, with identity deduplication and no distance limit. */
    public static void forEachShip(ShipAPI source, AuraFilter filter, Consumer<ShipAPI> visitor) {
        ShipTraversal.forEachShip(source, filter, visitor);
    }

    private static Runtime getOrCreate(CombatEngineAPI engine) {
        Runtime runtime = get(engine);
        if (runtime == null) {
            runtime = new Runtime(engine);
            engine.getCustomData().put(KEY, runtime);
            engine.addPlugin(runtime);
        }
        return runtime;
    }

    private static Runtime get(CombatEngineAPI engine) {
        return engine == null ? null : (Runtime) engine.getCustomData().get(KEY);
    }

    private static boolean live(CombatEngineAPI engine, ShipAPI ship) {
        return ship.isAlive() && !ship.isHulk() && engine.isEntityInPlay(ship);
    }

    private static final class Runtime extends BaseEveryFrameCombatPlugin {
        final CombatEngineAPI engine;
        final Map<String, Group> groups = new LinkedHashMap<>();
        final Map<String, Population> populations = new LinkedHashMap<>();
        final Map<ShipAPI, Emitter> byShip = new IdentityHashMap<>();
        // Stable registration order resolves ties without sorting each frame.
        final List<Emitter> sources = new ArrayList<>();
        final Set<ShipAPI> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        final List<Runnable> pending = new ArrayList<>();
        boolean advancing;

        Runtime(CombatEngineAPI engine) { this.engine = engine; }

        Population population(Presence spec) {
            Population group = populations.get(spec.id);
            if (group != null && group.spec != spec)
                throw new IllegalArgumentException("Conflicting presence definitions: " + spec.id);
            return group;
        }

        void set(ShipAPI source, AuraSpec spec, boolean add) {
            if (advancing) {
                pending.add(() -> set(source, spec, add));
                return;
            }
            Group group = groups.get(spec.id);
            if (group != null && group.spec != spec)
                throw new IllegalArgumentException("Conflicting aura definitions: " + spec.id);
            Emitter emitter = byShip.get(source);
            if (emitter != null) {
                for (int i = 0; i < emitter.fields.size(); i++) {
                    Field field = emitter.fields.get(i);
                    if (field.group.spec == spec) {
                        boolean wasRemoved = field.removed;
                        field.removed = !add;
                        if (add && wasRemoved) field.remaining = 0f;
                        return;
                    }
                }
            }
            if (!add) return;
            if (group == null) {
                group = new Group(spec);
                groups.put(spec.id, group);
            }
            if (emitter == null) {
                emitter = new Emitter(source);
                sources.add(emitter);
                byShip.put(source, emitter);
            }
            emitter.fields.add(new Field(group));
            group.sources++;
        }

        void retireIfEmpty(Population group) {
            // A validity predicate can read another group. The frame iterator owns removals then.
            if (advancing || !group.ships.isEmpty()) return;
            populations.remove(group.spec.id);
            retireIfIdle();
        }

        void retireIfIdle() {
            if (!advancing && sources.isEmpty() && populations.isEmpty()
                    && engine.getCustomData().remove(KEY, this)) engine.removePlugin(this);
        }

        @Override public void advance(float amount, List<InputEventAPI> events) {
            boolean end = engine.isCombatOver();
            if (!end && (!Float.isFinite(amount) || amount < 0f))
                throw new IllegalArgumentException("Invalid combat amount");
            if (!end && (amount <= 0f || engine.isPaused())) return;
            advancing = true;
            try {
                for (int i = 0; i < sources.size();) {
                    Emitter emitter = sources.get(i);
                    emitter.advance(this, amount, end);
                    if (emitter.fields.isEmpty()) {
                        sources.remove(i);
                        byShip.remove(emitter.ship);
                    } else i++;
                }
                ShipAPI player = engine.getPlayerShip();
                for (Iterator<Group> it = groups.values().iterator(); it.hasNext();) {
                    Group group = it.next();
                    group.resolve(player);
                    if (group.sources == 0) it.remove();
                }
                if (end) {
                    populations.clear();
                } else {
                    for (Iterator<Population> it = populations.values().iterator(); it.hasNext();) {
                        Population population = it.next();
                        population.prune(engine);
                        if (population.ships.isEmpty()) it.remove();
                    }
                }
            } finally {
                advancing = false;
            }
            if (!end) for (int i = 0; i < pending.size(); i++) pending.get(i).run();
            pending.clear();
            retireIfIdle();
        }
    }

    private static final class Population {
        final Presence spec;
        final Set<ShipAPI> index = Collections.newSetFromMap(new IdentityHashMap<>());
        final List<ShipAPI> ships = new ArrayList<>();
        private List<ShipAPI> snapshot;

        Population(Presence spec) { this.spec = spec; }

        void add(ShipAPI ship) {
            index.add(ship);
            ships.add(ship);
            snapshot = null;
        }

        void remove(ShipAPI ship) {
            if (!index.remove(ship)) return;
            ships.removeIf(candidate -> candidate == ship);
            snapshot = null;
        }

        void prune(CombatEngineAPI engine) {
            for (int i = ships.size() - 1; i >= 0; i--) {
                ShipAPI ship = ships.get(i);
                if (live(engine, ship) && spec.whileValid.test(ship)) continue;
                index.remove(ship);
                ships.remove(i);
                snapshot = null;
            }
        }

        List<ShipAPI> snapshot() {
            if (ships.isEmpty()) return List.of();
            if (snapshot == null) snapshot = Collections.unmodifiableList(new ArrayList<>(ships));
            return snapshot;
        }
    }

    private static final class Emitter implements Consumer<ShipAPI> {
        final ShipAPI ship;
        final List<Field> fields = new ArrayList<>();
        final List<Field> due = new ArrayList<>();
        Emitter(ShipAPI ship) { this.ship = ship; }

        void advance(Runtime runtime, float amount, boolean end) {
            boolean lost = end || !live(runtime.engine, ship);
            float required = 0f;
            due.clear();
            for (int i = 0; i < fields.size();) {
                Field field = fields.get(i);
                AuraSpec spec = field.group.spec;
                if (lost || field.removed || !spec.valid.test(ship)) {
                    fields.remove(i);
                    field.group.sources--;
                    if (spec.remove != null) spec.remove.accept(ship);
                    continue;
                }
                float range = AuraSpec.positive(spec.range.get(ship), "range");
                field.rangeSquared = range * range;
                float radius = range + spec.margin;
                field.remaining -= amount;
                if (field.remaining <= 0f || radius > field.extent) {
                    field.extent = radius;
                    field.remaining = nextInterval(spec);
                    field.candidates.clear();
                    required = Math.max(required, radius);
                    due.add(field);
                }
                i++;
            }
            if (fields.isEmpty()) return;
            if (!due.isEmpty()) ShipTraversal.scan(runtime.engine, ship, required, runtime.seen, this);
            for (int i = 0; i < fields.size(); i++) fields.get(i).collect(runtime.engine, ship);
        }

        private static float nextInterval(AuraSpec spec) {
            return spec.maxInterval > spec.minInterval
                    ? spec.minInterval + (spec.maxInterval - spec.minInterval) * (float) Math.random()
                    : spec.minInterval;
        }

        @Override public void accept(ShipAPI target) {
            for (int i = 0; i < due.size(); i++) {
                Field field = due.get(i);
                if (field.group.spec.candidates.accepts(ship, target)) field.candidates.add(target);
            }
        }
    }

    private static final class Field {
        final Group group;
        final List<ShipAPI> candidates = new ArrayList<>();
        float rangeSquared, remaining, extent;
        boolean removed;

        Field(Group group) { this.group = group; }

        void collect(CombatEngineAPI engine, ShipAPI ship) {
            AuraSpec spec = group.spec;
            float value = spec.strength.get(ship);
            if (!Float.isFinite(value) || value < 0f) throw new IllegalArgumentException("Invalid strength: " + spec.id);
            int count = 0;
            for (int i = 0; i < candidates.size(); i++) {
                ShipAPI target = candidates.get(i);
                float d2 = ShipTraversal.distanceSquared(ship, target);
                if (!spec.inRange(d2, rangeSquared) || !live(engine, target) || !spec.filter.accepts(ship, target)) continue;
                group.accept(target, ship, value, d2);
                count++;
            }
            if (spec.frame != null) spec.frame.advance(ship, count);
        }
    }

    private static final class Coverage {
        boolean active, seen;
        ShipAPI source, next;
        float value, strength, distance;
    }

    private static final class Group {
        final AuraSpec spec;
        final Map<ShipAPI, Coverage> targets = new IdentityHashMap<>();
        int sources;

        Group(AuraSpec spec) { this.spec = spec; }

        void accept(ShipAPI target, ShipAPI source, float value, float d2) {
            Coverage c = targets.computeIfAbsent(target, ignored -> new Coverage());
            switch (spec.stacking) {
                case UNIQUE -> { if (c.seen) return; }
                case STRONGEST -> { if (c.seen && value <= c.strength) return; }
                case NEAREST -> { if (c.seen && d2 >= c.distance) return; }
                case ADDITIVE, CAPPED -> {
                    source = null;
                    if (c.seen) value += c.strength;
                    if (spec.stacking == AuraSpec.Stacking.CAPPED) value = Math.min(value, spec.cap);
                    if (!Float.isFinite(value)) throw new IllegalArgumentException("Aura sum overflow: " + spec.id);
                }
            }
            c.seen = true;
            c.next = source;
            c.strength = value;
            c.distance = d2;
        }

        void resolve(ShipAPI player) {
            for (Iterator<ShipAPI> it = targets.keySet().iterator(); it.hasNext();) {
                ShipAPI target = it.next();
                Coverage c = targets.get(target);
                if (!c.seen) {
                    it.remove();
                    if (spec.exit != null) spec.exit.accept(target);
                    continue;
                }
                boolean changed = !c.active || c.value != c.strength
                        || (spec.stacking != AuraSpec.Stacking.UNIQUE && c.source != c.next);
                if (!c.active && spec.enter != null) spec.enter.accept(target);
                if (changed && spec.apply != null) spec.apply.apply(target, c.next, c.strength);
                c.active = true;
                c.seen = false;
                c.value = c.strength;
                c.source = c.next;
                if (target == player && spec.player != null) spec.player.accept(target);
            }
        }
    }
}
