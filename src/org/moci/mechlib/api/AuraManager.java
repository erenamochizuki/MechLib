package org.moci.mechlib.api;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.BaseEveryFrameCombatPlugin;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.input.InputEventAPI;
import java.util.*;

/**
 * Register from the combat thread. One plugin per battle, one grid query per refreshing source.
 * No static combat references. Changes requested inside callbacks take effect on the next tick.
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
        Runtime runtime = get(engine);
        if (runtime == null) {
            runtime = new Runtime(engine);
            engine.getCustomData().put(KEY, runtime);
            engine.addPlugin(runtime);
        }
        runtime.set(source, spec, true);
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

    /** Counts identity-distinct, explicitly registered global participants without a radius query. */
    static void registerPresence(CombatPresence spec, ShipAPI member) {
        CombatEngineAPI engine = Global.getCombatEngine();
        if (engine == null || engine.isCombatOver()) return;
        Runtime runtime = getOrCreate(engine);
        runtime.presence(spec).add(member);
        runtime.retireIfIdle();
    }

    static int presenceCount(CombatEngineAPI engine, CombatPresence spec) {
        Runtime runtime = get(engine);
        if (runtime == null) return 0;
        Population population = runtime.populations.get(spec.id());
        if (population == null) return 0;
        if (population.spec != spec)
            throw new IllegalArgumentException("Conflicting presence definitions: " + spec.id());
        population.prune(runtime.engine);
        return population.members.size();
    }

    static boolean hasPresence(CombatPresence spec, ShipAPI member) {
        Runtime runtime = get(Global.getCombatEngine());
        Population population = runtime == null ? null : runtime.populations.get(spec.id());
        if (population == null) return false;
        if (population.spec != spec)
            throw new IllegalArgumentException("Conflicting presence definitions: " + spec.id());
        return population.members.contains(member);
    }

    static void unregisterPresence(CombatPresence spec, ShipAPI member) {
        Runtime runtime = get(Global.getCombatEngine());
        if (runtime == null) return;
        Population population = runtime.populations.get(spec.id());
        if (population == null) return;
        if (population.spec != spec)
            throw new IllegalArgumentException("Conflicting presence definitions: " + spec.id());
        population.remove(member);
        runtime.retireIfIdle();
    }

    static int presenceCount(CombatPresence spec) {
        Runtime runtime = get(Global.getCombatEngine());
        if (runtime == null) return 0;
        Population population = runtime.populations.get(spec.id());
        if (population == null) return 0;
        if (population.spec != spec)
            throw new IllegalArgumentException("Conflicting presence definitions: " + spec.id());
        population.prune(runtime.engine);
        runtime.retireIfIdle();
        return population.members.size();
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

    static float distanceSquared(ShipAPI a, ShipAPI b) {
        var p = a.getLocation();
        var q = b.getLocation();
        float x = p.x - q.x, y = p.y - q.y;
        return x * x + y * y;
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

        Population presence(CombatPresence spec) {
            Population population = populations.get(spec.id());
            if (population != null && population.spec != spec)
                throw new IllegalArgumentException("Conflicting presence definitions: " + spec.id());
            if (population == null) {
                population = new Population(spec);
                populations.put(spec.id(), population);
            }
            return population;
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

        void retireIfIdle() {
            if (advancing || !sources.isEmpty() || !groups.isEmpty()) return;
            for (Population population : populations.values()) if (!population.members.isEmpty()) return;
            populations.clear();
            if (engine.getCustomData().get(KEY) == this) engine.getCustomData().remove(KEY);
            engine.removePlugin(this);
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
                for (Iterator<Population> it = populations.values().iterator(); it.hasNext();) {
                    Population population = it.next();
                    population.prune(engine);
                    if (population.members.isEmpty()) it.remove();
                }
            } finally {
                advancing = false;
            }
            if (!end) for (int i = 0; i < pending.size(); i++) pending.get(i).run();
            pending.clear();
            if (sources.isEmpty() && populations.isEmpty()) {
                engine.getCustomData().remove(KEY, this);
                engine.removePlugin(this);
            }
        }
    }

    private static final class Population {
        final CombatPresence spec;
        final Set<ShipAPI> members = Collections.newSetFromMap(new IdentityHashMap<>());
        Population(CombatPresence spec) { this.spec = spec; }
        void add(ShipAPI ship) {
            if (!members.contains(ship) && spec.eligible().test(ship)) members.add(ship);
        }
        void remove(ShipAPI ship) { members.remove(ship); }
        void prune(CombatEngineAPI engine) {
            for (Iterator<ShipAPI> iterator = members.iterator(); iterator.hasNext();) {
                ShipAPI ship = iterator.next();
                if (!live(engine, ship) || !spec.eligible().test(ship)) iterator.remove();
            }
        }
    }

    private static final class Emitter {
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
            if (!due.isEmpty()) refresh(runtime, required, due);
            for (int i = 0; i < fields.size(); i++) fields.get(i).collect(runtime.engine, ship);
        }

        private static float nextInterval(AuraSpec spec) {
            return spec.maxInterval > spec.minInterval
                    ? spec.minInterval + (spec.maxInterval - spec.minInterval) * (float) Math.random()
                    : spec.minInterval;
        }

        private void refresh(Runtime runtime, float required, List<Field> due) {
            float width = 2f * (required + ship.getCollisionRadius());
            var grid = runtime.engine.getShipGrid();
            Iterator<?> nearby = grid == null ? runtime.engine.getShips().iterator()
                    : grid.getCheckIterator(ship.getLocation(), width, width);
            while (nearby.hasNext()) {
                if (!(nearby.next() instanceof ShipAPI target) || target == ship || !runtime.seen.add(target)) continue;
                for (int i = 0; i < due.size(); i++) {
                    Field field = due.get(i);
                    if (field.group.spec.candidates.accepts(ship, target)) field.candidates.add(target);
                }
            }
            runtime.seen.clear();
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
                float d2 = distanceSquared(ship, target);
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
