package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.StatBonus;
import com.fs.starfarer.api.combat.WeaponAPI;

import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Ship bonuses use native stats for refit/skill support. Launcher overrides never leave combat. */
final class FunnelSorties {
    private static final String KEY = "org.moci.mechlib.sorties";
    private static final String RECHARGE = KEY + ".recharge", MOVE = KEY + ".move";
    private static final String COUNT = KEY + ".attacks", TIME = KEY + ".time";
    private final Map<WeaponAPI, Launcher> launchers = new IdentityHashMap<>();
    private FunnelSortieStats shipStats = FunnelSortieStats.DEFAULT;

    static void set(MutableShipStatsAPI stats, String id, FunnelSortieStats modifier) {
        var dynamic = stats.getDynamic();
        dynamic.getMod(RECHARGE).modifyMult(id, modifier.rechargeRateMult());
        dynamic.getMod(MOVE).modifyMult(id, modifier.moveSpeedMult());
        dynamic.getMod(COUNT).modifyFlat(id, modifier.extraAttacks());
        dynamic.getMod(TIME).modifyMult(id, modifier.activeTimeMult());
    }

    static void remove(MutableShipStatsAPI stats, String id) {
        Map<String, StatBonus> mods = stats.getDynamic().getMods();
        clear(mods.get(RECHARGE), id);
        clear(mods.get(MOVE), id);
        clear(mods.get(COUNT), id);
        clear(mods.get(TIME), id);
    }

    private static void clear(StatBonus stat, String id) {
        if (stat != null) stat.unmodify(id);
    }

    static void set(WeaponAPI weapon, String id, FunnelSortieStats modifier) {
        var launcher = state(weapon.getShip(), true).launchers.computeIfAbsent(weapon, w -> new Launcher());
        if (!modifier.equals(launcher.sources.put(id, modifier))) launcher.lastShip = null;
    }

    static void remove(WeaponAPI weapon, String id) {
        var state = state(weapon.getShip(), false);
        if (state == null) return;
        var launcher = state.launchers.get(weapon);
        if (launcher == null || launcher.sources.remove(id) == null) return;
        if (launcher.sources.isEmpty()) state.launchers.remove(weapon);
        else launcher.lastShip = null;
    }

    private static FunnelSorties state(ShipAPI ship, boolean create) {
        if (ship.getCustomData().get(KEY) instanceof FunnelSorties state) return state;
        if (!create) return null;
        var state = new FunnelSorties();
        ship.setCustomData(KEY, state);
        return state;
    }

    private static float effective(StatBonus stat, float base) {
        return stat == null ? base : stat.computeEffective(base);
    }

    static FunnelSortieStats read(ShipAPI ship, WeaponAPI weapon) {
        var state = state(ship, false);
        var stats = ship.getMutableStats();
        var dynamic = stats == null ? null : stats.getDynamic();
        var mods = dynamic == null ? null : dynamic.getMods();
        FunnelSortieStats combined = FunnelSortieStats.DEFAULT;
        if (mods != null && !mods.isEmpty()) {
            float recharge = limit(effective(mods.get(RECHARGE), 1f), 0f, 100f);
            float move = limit(effective(mods.get(MOVE), 1f), .05f, 10f);
            float time = limit(effective(mods.get(TIME), 1f), .01f, 100f);
            int count = Math.round(effective(mods.get(COUNT), 0f));
            if (recharge != 1f || move != 1f || time != 1f || count != 0) {
                if (state == null) state = state(ship, true);
                var old = state.shipStats;
                if (old.rechargeRateMult() != recharge || old.moveSpeedMult() != move
                        || old.activeTimeMult() != time || old.extraAttacks() != count)
                    state.shipStats = new FunnelSortieStats(recharge, move, count, time);
                combined = state.shipStats;
            }
        }
        if (weapon == null || state == null || state.launchers.isEmpty()) return combined;
        var local = state.launchers.get(weapon);
        return local == null ? combined : local.combine(combined);
    }

    // Keep stacked bonuses finite for travel-time division and script-driven movement.
    private static float limit(double value, float min, float max) {
        return Double.isNaN(value) ? 1f : (float) Math.max(min, Math.min(max, value));
    }

    private static final class Launcher {
        final Map<String, FunnelSortieStats> sources = new LinkedHashMap<>();
        FunnelSortieStats lastShip, cached;

        FunnelSortieStats combine(FunnelSortieStats ship) {
            if (ship == lastShip) return cached;
            double recharge = ship.rechargeRateMult(), speed = ship.moveSpeedMult(), time = ship.activeTimeMult();
            long attacks = ship.extraAttacks();
            for (var rule : sources.values()) {
                recharge *= rule.rechargeRateMult();
                speed *= rule.moveSpeedMult();
                time *= rule.activeTimeMult();
                attacks += rule.extraAttacks();
            }
            cached = new FunnelSortieStats(limit(recharge, 0f, 100f), limit(speed, .05f, 10f),
                    (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, attacks)), limit(time, .01f, 100f));
            lastShip = ship;
            return cached;
        }
    }
}
