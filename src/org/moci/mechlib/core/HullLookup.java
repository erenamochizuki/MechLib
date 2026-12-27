package org.moci.mechlib.core;

import com.fs.starfarer.api.combat.ShipHullSpecAPI;

import java.util.Map;

/** D-mods replace a hull with its own "_default_D" spec. Registrations name the undamaged hull. */
public final class HullLookup {
    private HullLookup() {}

    /** An entry for this exact hull wins over the undamaged hull's. */
    public static <T> T get(Map<String, T> entries, ShipHullSpecAPI hull) {
        if (hull == null || entries.isEmpty()) return null;
        T exact = entries.get(hull.getHullId());
        if (exact != null) return exact;
        String undamaged = hull.getDParentHullId();
        return undamaged == null ? null : entries.get(undamaged);
    }

    public static String undamagedId(ShipHullSpecAPI hull) {
        String undamaged = hull.getDParentHullId();
        return undamaged == null ? hull.getHullId() : undamaged;
    }
}
