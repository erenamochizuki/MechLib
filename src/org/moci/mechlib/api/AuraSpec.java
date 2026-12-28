package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.ShipAPI;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Immutable definition. Reuse one instance for an effect ID, including across sources.
 * Keep live combat objects out of static callbacks. All distances are center to center.
 */
public final class AuraSpec {
    public enum Stacking { UNIQUE, ADDITIVE, CAPPED, STRONGEST, NEAREST }

    @FunctionalInterface public interface Value {
        float get(ShipAPI source);
    }

    @FunctionalInterface public interface Effect {
        /** Source is null for sums. UNIQUE only reapplies on a value change, even during a handoff. */
        void apply(ShipAPI target, ShipAPI source, float value);
    }

    @FunctionalInterface public interface SourceFrame {
        /** Called even when count is zero. Counts are independent for every source. */
        void advance(ShipAPI source, int count);
    }

    final String id;
    final Value range, strength;
    final float minInterval, maxInterval, margin, cap;
    final boolean inclusive;
    final Stacking stacking;
    final Predicate<ShipAPI> valid;
    final AuraFilter candidates, filter;
    final Consumer<ShipAPI> enter, exit, remove, player;
    final Effect apply;
    final SourceFrame frame;

    private AuraSpec(Builder b) {
        id = b.id;
        range = b.range;
        strength = b.strength;
        minInterval = b.minInterval;
        maxInterval = b.maxInterval;
        margin = b.margin;
        cap = b.cap;
        inclusive = b.inclusive;
        stacking = b.stacking;
        valid = b.valid;
        candidates = b.candidates;
        filter = b.filter;
        enter = b.enter;
        apply = b.apply;
        exit = b.exit;
        frame = b.frame;
        remove = b.remove;
        player = b.player;
    }

    public static Builder builder(String id) { return new Builder(id); }
    public String id() { return id; }
    public Stacking stacking() { return stacking; }

    static float positive(float value, String name) {
        if (!Float.isFinite(value) || value <= 0f) throw new IllegalArgumentException("Invalid " + name);
        return value;
    }

    boolean inRange(float distanceSquared, float rangeSquared) {
        return inclusive ? distanceSquared <= rangeSquared : distanceSquared < rangeSquared;
    }

    /**
     * Stateless query for callers with their own combat clock or scan budget. No registration,
     * grid traversal, lifecycle test, or callbacks. Caller owns source and target liveness.
     */
    public boolean matches(ShipAPI source, ShipAPI target) {
        if (source == null || target == null || source == target) return false;
        float radius = positive(range.get(source), "range");
        return inRange(ShipTraversal.distanceSquared(source, target), radius * radius)
                && valid.test(source) && candidates.accepts(source, target) && filter.accepts(source, target);
    }

    public static final class Builder {
        private final String id;
        private Value range, strength = source -> 1f;
        private float minInterval, maxInterval, margin, cap;
        private boolean inclusive;
        private Stacking stacking = Stacking.UNIQUE;
        private Predicate<ShipAPI> valid = source -> true;
        private AuraFilter candidates = AuraFilter.ALL, filter = AuraFilter.ALLIES;
        private Consumer<ShipAPI> enter, exit, remove, player;
        private Effect apply;
        private SourceFrame frame;

        private Builder(String id) {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("Missing aura id");
            this.id = id;
        }

        public Builder range(float radius) {
            positive(radius, "range");
            return range(source -> radius);
        }
        /** A range increase triggers a new candidate search if necessary. */
        public Builder range(Value radius) { range = Objects.requireNonNull(radius); return this; }
        public Builder includeBoundary() { inclusive = true; return this; }
        /** Zero (default) discovers every frame. Known targets are always rechecked each frame. */
        public Builder refreshInterval(float seconds) { return refreshInterval(seconds, seconds); }
        public Builder refreshInterval(float min, float max) {
            if (!Float.isFinite(min) || !Float.isFinite(max) || min < 0f || max < min)
                throw new IllegalArgumentException("Invalid discovery interval");
            minInterval = min;
            maxInterval = max;
            return this;
        }
        /** Extra search margin beyond the source collision radius. Does not extend coverage. */
        public Builder prefetch(float distance) {
            if (!Float.isFinite(distance) || distance < 0f) throw new IllegalArgumentException("Invalid margin");
            margin = distance;
            return this;
        }
        /** Returning false permanently unregisters this source until explicitly registered again. */
        public Builder whileValid(Predicate<ShipAPI> test) { valid = Objects.requireNonNull(test); return this; }
        /** Optional stable eligibility test evaluated only on candidate refresh. */
        public Builder candidates(AuraFilter test) { candidates = Objects.requireNonNull(test); return this; }
        /** Replaces the default ALLIES predicate. Evaluated every active frame. */
        public Builder filter(AuraFilter test) { filter = Objects.requireNonNull(test); return this; }
        public Builder strength(Value amount) { strength = Objects.requireNonNull(amount); return this; }
        public Builder stacking(Stacking mode) { stacking = Objects.requireNonNull(mode); return this; }
        /** Maximum summed strength for CAPPED. */
        public Builder cap(float value) { cap = positive(value, "cap"); return this; }
        public Builder onEnter(Consumer<ShipAPI> action) { enter = Objects.requireNonNull(action); return this; }
        /** Called on entry and effective value changes. NEAREST / STRONGEST also track source changes. */
        public Builder onApply(Effect action) { apply = Objects.requireNonNull(action); return this; }
        public Builder onExit(Consumer<ShipAPI> action) { exit = Objects.requireNonNull(action); return this; }
        public Builder onSourceFrame(SourceFrame action) { frame = Objects.requireNonNull(action); return this; }
        public Builder onRemove(Consumer<ShipAPI> action) { remove = Objects.requireNonNull(action); return this; }
        /** Refresh a HUD status for a covered player ship, even if its stats did not change. */
        public Builder onPlayer(Consumer<ShipAPI> action) { player = Objects.requireNonNull(action); return this; }

        public AuraSpec build() {
            if (range == null) throw new IllegalStateException("Set an aura range");
            if ((stacking == Stacking.CAPPED) != (cap > 0f))
                throw new IllegalStateException("Specify a cap only for CAPPED");
            return new AuraSpec(this);
        }
    }
}
