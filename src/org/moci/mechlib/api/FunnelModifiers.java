package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.BeamAPI;
import com.fs.starfarer.api.combat.CombatEntityAPI;
import com.fs.starfarer.api.combat.DamageAPI;
import com.fs.starfarer.api.combat.DamagingProjectileAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.combat.listeners.AdvanceableListener;
import com.fs.starfarer.api.combat.listeners.DamageDealtModifier;
import com.fs.starfarer.api.combat.listeners.WeaponRangeModifier;
import org.lwjgl.util.vector.Vector2f;

import java.util.Arrays;
import java.util.List;

/** One ship-local listener. No global entity registry or full-battle weapon scan. */
final class FunnelModifiers implements DamageDealtModifier, WeaponRangeModifier, AdvanceableListener {
    private static final String KEY = "org.moci.mechlib.funnel";
    private static final Rule[] EMPTY = new Rule[0];
    private record Rule(String id, WeaponAPI only, FunnelModifier modifier) {}
    private final ShipAPI ship;
    ShipAPI mother;
    private Rule[] rules = EMPTY;
    private boolean suppress;

    private FunnelModifiers(ShipAPI ship) { this.ship = ship; }

    static FunnelModifiers get(ShipAPI ship) {
        return ship != null && ship.getCustomData() != null && ship.getCustomData().get(KEY) instanceof FunnelModifiers state
                ? state : null;
    }

    static FunnelModifiers install(ShipAPI ship) {
        var state = get(ship);
        if (state == null) {
            state = new FunnelModifiers(ship);
            ship.setCustomData(KEY, state);
            ship.addListener(state);
        }
        return state;
    }

    // Publish a new snapshot only on an actual change. An effect may unregister itself mid-hit.
    boolean put(String id, WeaponAPI weapon, FunnelModifier modifier) {
        int index = find(id);
        if (index >= 0 && rules[index].only == weapon && rules[index].modifier.equals(modifier)) return false;
        boolean attach = weapon == null && (index < 0 || rules[index].only != null);
        Rule[] next = Arrays.copyOf(rules, rules.length + (index < 0 ? 1 : 0));
        next[index < 0 ? rules.length : index] = new Rule(id, weapon, modifier);
        update(next);
        return attach;
    }

    void remove(String id) {
        int index = find(id);
        if (index < 0) return;
        Rule[] next = Arrays.copyOf(rules, rules.length - 1);
        System.arraycopy(rules, index + 1, next, index, next.length - index);
        update(next);
    }

    private int find(String id) {
        for (int i = 0; i < rules.length; i++) if (rules[i].id.equals(id)) return i;
        return -1;
    }

    private void update(Rule[] next) {
        rules = next;
        suppress = false;
        for (Rule rule : next) if (rule.modifier.suppressFire()) { suppress = true; break; }
    }

    // A bound drone follows changes on its own mother. Only physically mounted modules inherit.
    private FunnelModifiers parent() {
        ShipAPI source = mother;
        if (source == null && ship.getStationSlot() != null) source = ship.getParentStation();
        if (source == null || source == ship || source.getOwner() != ship.getOwner()
                || !source.isAlive() || source.isHulk() || source.wasRemoved()) return null;
        return get(source);
    }

    private enum Stat { RANGE, FLAT, BLOCK, DAMAGE }

    private float value(WeaponAPI weapon, Stat stat, Object attack, CombatEntityAPI target,
                        Vector2f point, boolean shieldHit) {
        float result = stat == Stat.FLAT || stat == Stat.BLOCK ? 0f : 1f;
        if (weapon == null || weapon.getShip() != ship || !FunnelAPI.isFunnelWeapon(weapon)) return result;
        FunnelModifiers parent = parent();
        Rule[] local = rules;
        Rule[] inherited = parent == null ? EMPTY : parent.rules;
        for (int i = 0; i < local.length + inherited.length; i++) {
            Rule rule = i < local.length ? local[i] : inherited[i - local.length];
            if (rule.only != null && rule.only != weapon) continue;
            FunnelModifier modifier = rule.modifier;
            switch (stat) {
                case RANGE -> result *= modifier.rangeMult();
                case FLAT -> result += modifier.rangeFlat();
                case BLOCK -> { if (modifier.suppressFire()) return 1f; }
                case DAMAGE -> {
                    result *= modifier.damageMult();
                    if (modifier.effect() != null) {
                        float factor = modifier.effect().onDamage(weapon, attack, target, point, shieldHit);
                        if (!Float.isFinite(factor) || factor < 0f)
                            throw new IllegalArgumentException("Invalid funnel damage factor from " + rule.id);
                        result *= factor;
                    }
                }
            }
            if (!Float.isFinite(result)) throw new IllegalArgumentException("Funnel modifier overflow: " + rule.id);
        }
        return result;
    }

    @Override public float getWeaponRangePercentMod(ShipAPI source, WeaponAPI weapon) { return 0f; }

    @Override public float getWeaponRangeFlatMod(ShipAPI source, WeaponAPI weapon) {
        return source == ship ? value(weapon, Stat.FLAT, null, null, null, false) : 0f;
    }

    @Override public float getWeaponRangeMultMod(ShipAPI source, WeaponAPI weapon) {
        return source == ship ? value(weapon, Stat.RANGE, null, null, null, false) : 1f;
    }

    @Override public String modifyDamageDealt(Object attack, CombatEntityAPI target, DamageAPI damage,
                                               Vector2f point, boolean shieldHit) {
        WeaponAPI weapon = attack instanceof DamagingProjectileAPI p ? p.getWeapon()
                : attack instanceof BeamAPI beam ? beam.getWeapon() : null;
        if (weapon == null || damage == null) return null;
        float mult = value(weapon, Stat.DAMAGE, attack, target, point, shieldHit);
        if (mult == 1f) return null;
        damage.getModifier().modifyMult(KEY, mult);
        return KEY;
    }

    @Override public void advance(float amount) {
        if (amount <= 0f || !ship.isAlive() || ship.isHulk()) return;
        if (!suppress) {
            var parent = parent();
            if (parent == null || !parent.suppress) return;
        }
        List<WeaponAPI> weapons = ship.getAllWeapons();
        for (int i = 0; i < weapons.size(); i++) {
            WeaponAPI weapon = weapons.get(i);
            if (value(weapon, Stat.BLOCK, null, null, null, false) != 0f)
                weapon.setForceNoFireOneFrame(true);
        }
    }
}
