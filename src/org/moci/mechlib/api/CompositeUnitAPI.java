package org.moci.mechlib.api;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import org.moci.mechlib.core.HullIds;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Register at application load. All ship-specific operations belong on the combat thread. */
public final class CompositeUnitAPI {
    private static final Map<String, CompositeProfile> profiles = new HashMap<>();
    private static final List<CompositeListener> listeners = new ArrayList<>();

    private CompositeUnitAPI() {}

    /** Explicit registrations override provider defaults in either load order. */
    public static void registerFrame(String hullId, CompositeProfile profile) {
        profiles.put(id(hullId), Objects.requireNonNull(profile));
    }

    /** Provider defaults compete only for the same exact ID. D-parent fallback applies at lookup time. */
    public static boolean registerFrameIfAbsent(String hullId, CompositeProfile profile) {
        return profiles.putIfAbsent(id(hullId), Objects.requireNonNull(profile)) == null;
    }

    private static String id(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing frame hull id");
        return value.trim();
    }

    public static boolean hasProfiles() { return !profiles.isEmpty(); }
    public static CompositeProfile getProfile(String hullId) {
        return profiles.get(HullIds.key(hullId, profiles.keySet()));
    }

    /** Prefer this over string lookup when the spec has an explicit D-parent. */
    public static CompositeProfile getProfileForHull(ShipHullSpecAPI hull) {
        return profiles.get(HullIds.key(hull, profiles.keySet()));
    }

    private static CompositeProfile profile(ShipAPI frame) {
        return profiles.isEmpty() || frame == null ? null : getProfileForHull(frame.getHullSpec());
    }

    /** The same combat entity is returned while mounted and while flying independently. */
    public static ShipAPI getCore(ShipAPI frame) {
        CompositeLink link = CompositeLink.of(frame);
        if (link != null) return link.frame == frame && link.core.isAlive() ? link.core : null;
        CompositeProfile spec = profile(frame);
        return spec == null ? null : CompositeLink.findCore(frame, spec);
    }

    /** The core's own frame only, including during separate flight. */
    public static ShipAPI getFrame(ShipAPI core) {
        CompositeLink link = CompositeLink.of(core);
        if (link != null) return link.core == core && link.frame.isAlive() ? link.frame : null;
        return isDockedCore(core) ? core.getParentStation() : null;
    }

    public static boolean isDockedCore(ShipAPI ship) {
        if (profiles.isEmpty() || ship == null || ship.getStationSlot() == null) return false;
        CompositeProfile spec = profile(ship.getParentStation());
        return spec != null && spec.moduleSlotId().equals(ship.getStationSlot().getId());
    }

    public static boolean isEjected(ShipAPI frame) {
        CompositeLink link = CompositeLink.of(frame);
        return link != null && link.frame == frame && link.ejected;
    }

    /** Neither an attached core nor a frame waiting for its pilot can start independent navigation. */
    public static boolean isControlRestricted(ShipAPI ship) {
        if (profiles.isEmpty()) return false;
        CompositeLink link = CompositeLink.of(ship);
        return isDockedCore(ship) || (link != null && link.frame == ship && link.dormant());
    }

    /** Manual command. Threshold and lethal ejections do not depend on manualEject. */
    public static boolean eject(ShipAPI frame) {
        CombatEngineAPI engine = Global.getCombatEngine();
        CompositeProfile spec = profile(frame);
        if (spec == null || !spec.manualEject() || engine == null || engine.isPaused() || engine.isCombatOver()) return false;
        CompositeLink link = CompositeLink.bind(engine, frame, spec);
        return link != null && link.eject(false);
    }

    /** Immediate, short-range docking. A rejected request does not take over navigation. */
    public static boolean requestRedock(ShipAPI core) {
        CompositeLink link = CompositeLink.of(core);
        return link != null && link.core == core && link.redock();
    }

    public static void addListener(CompositeListener listener) {
        if (!listeners.contains(Objects.requireNonNull(listener))) listeners.add(listener);
    }

    public static void removeListener(CompositeListener listener) { listeners.remove(listener); }

    static void fireCoreSwapped(FleetMemberAPI frame, ShipVariantAPI previous, ShipVariantAPI next) {
        for (var listener : List.copyOf(listeners)) listener.onCoreSwapped(frame, previous, next);
    }

    static void fireCombatEvent(CompositeLink link) {
        for (var listener : List.copyOf(listeners)) {
            if (link.ejected) listener.onEject(link.frame, link.core);
            else listener.onRedock(link.frame, link.core);
        }
    }

    /** MechLib combat plugin hook. Content packs should not call this. */
    public static void advance(CombatEngineAPI engine, ShipAPI frame) {
        CompositeProfile spec = profile(frame);
        if (spec == null || engine == null || engine.isPaused()) return;
        CompositeLink link = CompositeLink.bind(engine, frame, spec);
        if (link != null) link.advance();
    }
}
