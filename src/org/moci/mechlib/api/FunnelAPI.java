package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.combat.WeaponAPI.AIHints;
import com.fs.starfarer.api.loading.WeaponSpecAPI;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

/** Register match rules at application load. Ship and weapon operations belong on the combat thread. */
public final class FunnelAPI {
    public static final String WEAPON_TAG = "mechlib_funnel";
    public static final String LAUNCHER_TAG = "mechlib_funnel_launcher";
    private static final Matches weapons = new Matches(WEAPON_TAG);
    private static final Matches launchers = new Matches(LAUNCHER_TAG);

    private FunnelAPI() {}

    /** Shipwide source, independent of weapon damage, range and native weapon-type bonuses. */
    public static void setSortieModifier(ShipAPI ship, String sourceId, FunnelSortieStats modifier) {
        if (ship != null) setSortieModifier(ship.getMutableStats(), sourceId, modifier);
    }

    /** Also usable in applyEffectsBeforeShipCreation. No combat entity required. */
    public static void setSortieModifier(MutableShipStatsAPI stats, String sourceId, FunnelSortieStats modifier) {
        FunnelSorties.set(stats, id(sourceId), Objects.requireNonNull(modifier));
    }

    public static void removeSortieModifier(ShipAPI ship, String sourceId) {
        if (ship != null) removeSortieModifier(ship.getMutableStats(), sourceId);
    }

    public static void removeSortieModifier(MutableShipStatsAPI stats, String sourceId) {
        FunnelSorties.remove(stats, id(sourceId));
    }

    /** Additional source on just one launcher instance. Its source IDs are local to that launcher. */
    public static boolean setLauncherModifier(WeaponAPI launcher, String sourceId, FunnelSortieStats modifier) {
        if (!isFunnelLauncher(launcher) || launcher.getShip() == null) return false;
        FunnelSorties.set(launcher, id(sourceId), Objects.requireNonNull(modifier));
        return true;
    }

    public static void removeLauncherModifier(WeaponAPI launcher, String sourceId) {
        if (launcher != null && launcher.getShip() != null) FunnelSorties.remove(launcher, id(sourceId));
    }

    /** Query the command weapon, not its drone's gun. No effect on ordinary or unmarked weapons. */
    public static FunnelSortieStats getSortieStats(WeaponAPI launcher) {
        if (!isFunnelLauncher(launcher) || launcher.getShip() == null) return FunnelSortieStats.DEFAULT;
        return FunnelSorties.read(launcher.getShip(), launcher);
    }

    /** Ship-only controllers without a physical launcher use the same sources, excluding rack-specific effects. */
    public static FunnelSortieStats getShipSortieStats(ShipAPI ship) {
        return ship == null ? FunnelSortieStats.DEFAULT : FunnelSorties.read(ship, null);
    }

    public static void registerWeaponTag(String tag) { weapons.add(tag); }
    public static void registerLauncherTag(String tag) { launchers.add(tag); }

    /** All hints in one call must match. Each call adds an alternative. No hints are enabled by default. */
    public static void registerWeaponHints(AIHints... required) { weapons.add(required); }
    public static void registerLauncherHints(AIHints... required) { launchers.add(required); }

    /** An explicit launcher tag takes precedence over a broad output hint rule. */
    public static boolean isFunnelWeapon(WeaponAPI weapon) {
        if (weapon == null || weapon.isDecorative()) return false;
        WeaponSpecAPI spec = weapon.getSpec();
        return spec != null && (weapons.tagged(spec) || !launchers.tagged(spec) && weapons.hinted(weapon));
    }

    public static boolean isFunnelLauncher(WeaponAPI weapon) {
        if (weapon == null) return false;
        WeaponSpecAPI spec = weapon.getSpec();
        // Scripted command emitters can be decorative. Only an explicit launcher tag opts them in.
        return spec != null && (launchers.tagged(spec)
                || !weapon.isDecorative() && !weapons.tagged(spec) && launchers.hinted(weapon));
    }

    /** Bind the actual firing entity after spawning it. Does not classify its unmarked weapons. */
    public static void bindDrone(ShipAPI drone, ShipAPI mothership) {
        if (drone == null || mothership == null || drone == mothership) return;
        FunnelModifiers.install(drone).mother = mothership;
    }

    /** Removes only the explicit mother link. Local effects stay on the firing ship. */
    public static void unbindDrone(ShipAPI drone) {
        var state = FunnelModifiers.get(drone);
        if (state != null) state.mother = null;
    }

    /** Set or replace one source for all marked output weapons on this ship and its linked entities. */
    public static void setModifier(ShipAPI ship, String sourceId, FunnelModifier modifier) {
        String key = id(sourceId);
        Objects.requireNonNull(modifier);
        if (ship == null) return;
        var state = FunnelModifiers.install(ship);
        if (state.put(key, null, modifier)) refreshModules(ship);
    }

    /** Same source namespace as setModifier, restricted to one actual weapon instance on its own ship. */
    public static boolean setWeaponModifier(WeaponAPI weapon, String sourceId, FunnelModifier modifier) {
        if (!isFunnelWeapon(weapon) || weapon.getShip() == null) return false;
        FunnelModifiers.install(weapon.getShip()).put(id(sourceId), weapon, Objects.requireNonNull(modifier));
        return true;
    }

    public static void removeModifier(ShipAPI ship, String sourceId) {
        var state = FunnelModifiers.get(ship);
        if (state != null) state.remove(id(sourceId));
    }

    /** Called automatically on registration. Call again after adding native modules dynamically. */
    public static void refreshModules(ShipAPI ship) {
        if (ship == null) return;
        List<ShipAPI> modules = ship.getChildModulesCopy();
        if (modules == null) return;
        for (ShipAPI child : modules) {
            if (child != null && child != ship && child.getParentStation() == ship && child.getStationSlot() != null)
                FunnelModifiers.install(child);
        }
    }

    private static String id(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing funnel source id or tag");
        return value.trim();
    }

    private static final class Matches {
        final List<String> tags = new ArrayList<>();
        final List<AIHints[]> groups = new ArrayList<>();

        Matches(String tag) { tags.add(tag); }
        void add(String tag) {
            String value = id(tag);
            if (!tags.contains(value)) tags.add(value);
        }
        void add(AIHints[] hints) {
            if (hints == null || hints.length == 0) throw new IllegalArgumentException("Missing funnel hints");
            EnumSet<AIHints> unique = EnumSet.noneOf(AIHints.class);
            for (var hint : hints) unique.add(Objects.requireNonNull(hint));
            AIHints[] group = unique.toArray(AIHints[]::new);
            for (var existing : groups) if (java.util.Arrays.equals(existing, group)) return;
            groups.add(group);
        }
        boolean tagged(WeaponSpecAPI spec) {
            for (int i = 0; i < tags.size(); i++) if (spec.hasTag(tags.get(i))) return true;
            return false;
        }
        boolean hinted(WeaponAPI weapon) {
            group: for (int i = 0; i < groups.size(); i++) {
                for (var hint : groups.get(i)) if (!weapon.hasAIHint(hint)) continue group;
                return true;
            }
            return false;
        }
    }
}
