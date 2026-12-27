package org.moci.mechlib.core;

import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.util.Misc;

import java.util.Collections;
import java.util.Set;

/** D-hull aliases are for configuration lookups only. Never replace the ship's actual spec or variant. */
public final class HullIds {
    private HullIds() {}

    /** Keep explicitly registered damaged models. A D-parent can itself be a skin. */
    public static String key(ShipHullSpecAPI hull, Set<String> registered) {
        if (hull == null) return null;
        String id = hull.getHullId();
        String parent = hull.getDParentHullId();
        if (parent != null && !parent.isBlank()) return registered.contains(id) ? id : parent;
        return key(id, registered);
    }

    /** ID-only callers lack parent metadata. Only vanilla's complete terminal suffix is reserved. */
    public static String key(String id, Set<String> registered) {
        if (id == null || !id.endsWith(Misc.D_HULL_SUFFIX) || id.length() == Misc.D_HULL_SUFFIX.length()
                || registered.contains(id)) return id;
        return id.substring(0, id.length() - Misc.D_HULL_SUFFIX.length());
    }

    /** For comparing model identity across damage and repair, independent of provider overrides. */
    public static String undamagedId(ShipHullSpecAPI hull) {
        return key(hull, Collections.emptySet());
    }

    /** Only rules that already group skins (captain support and the RX-78 example) use the base ID. */
    public static String baseId(ShipHullSpecAPI hull) {
        var parent = hull.getDParentHull();
        String base = (parent == null ? hull : parent).getBaseHullId();
        return base != null && base.equals(hull.getHullId()) ? undamagedId(hull) : base;
    }
}
