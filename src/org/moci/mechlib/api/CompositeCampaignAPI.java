package org.moci.mechlib.api;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.SectorAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.loading.VariantSource;
import org.moci.mechlib.core.HullIds;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Core loadouts in the current campaign. The content pack owns its inventory and market UI. */
public final class CompositeCampaignAPI {
    public static final String DP_HULLMOD = "mechlib_composite_frame";
    private static final String PARKED = "mechlib_parked_core_";
    private static final Map<String, Map<String, Float>> costs = new HashMap<>();

    private CompositeCampaignAPI() {}

    /** Register a compatible core and the flat DP it adds to this frame. Use zero for prepaid cores. */
    public static void registerCore(String frameHullId, String coreHullId, float extraDP) {
        if (frameHullId == null || frameHullId.isBlank() || coreHullId == null || coreHullId.isBlank()
                || !Float.isFinite(extraDP) || extraDP < 0f) {
            throw new IllegalArgumentException("Expected frame, core and non-negative extra DP");
        }
        costs.computeIfAbsent(frameHullId.trim(), k -> new HashMap<>()).put(coreHullId.trim(), extraDP);
    }

    /** Raw surcharge before other deployment point modifiers, independent of combat ejection. */
    public static float getExtraDeploymentPoints(ShipVariantAPI frame) {
        if (frame == null || frame.getHullSpec() == null) return 0f;
        var hull = frame.getHullSpec();
        Map<String, Float> allowed = costs.get(HullIds.key(hull, costs.keySet()));
        if (allowed == null) return 0f;
        ShipVariantAPI core = installed(frame, CompositeUnitAPI.getProfileForHull(hull));
        if (core == null || core.getHullSpec() == null) return 0f;
        return allowed.getOrDefault(HullIds.key(core.getHullSpec(), allowed.keySet()), 0f);
    }

    private static ShipVariantAPI installed(ShipVariantAPI frame, CompositeProfile profile) {
        if (profile == null || frame.getStationModules() == null
                || !frame.getStationModules().containsKey(profile.moduleSlotId())) return null;
        return frame.getModuleVariant(profile.moduleSlotId());
    }

    private static String marketPrefix(SectorAPI sector) {
        var market = sector == null ? null : sector.getCurrentlyOpenMarket();
        if (market == null || market.getId() == null || market.getId().isBlank()) return null;
        String id = market.getId();
        return PARKED + id.length() + "_" + id + "_";
    }

    private static String key(SectorAPI sector, String slot) {
        String prefix = marketPrefix(sector);
        return prefix == null || slot == null || slot.isBlank() ? null : prefix + slot.trim();
    }

    /** Deposit a pack-owned detached loadout once. The caller must consume its inventory item on success. */
    public static boolean parkCore(String slot, ShipVariantAPI core) {
        SectorAPI sector = Global.getSector();
        String key = key(sector, slot);
        if (key == null || core == null || core.getHullSpec() == null || core.isFighter()) return false;
        return sector.getPersistentData().putIfAbsent(key, core.clone()) == null;
    }

    /** Current market only. Values are independent copies for display and previews. */
    public static Map<String, ShipVariantAPI> getParkedCores() {
        SectorAPI sector = Global.getSector();
        String prefix = marketPrefix(sector);
        if (prefix == null) return Map.of();
        Map<String, ShipVariantAPI> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : sector.getPersistentData().entrySet()) {
            if (entry.getKey() instanceof String key && key.startsWith(prefix)
                    && entry.getValue() instanceof ShipVariantAPI core)
                result.put(key.substring(prefix.length()), core.clone());
        }
        return Collections.unmodifiableMap(result);
    }

    /** Withdraw at the current market, transferring ownership back to the caller. */
    public static ShipVariantAPI takeCore(String slot) {
        SectorAPI sector = Global.getSector();
        String key = key(sector, slot);
        if (key == null || !(sector.getPersistentData().get(key) instanceof ShipVariantAPI core)) return null;
        sector.getPersistentData().remove(key);
        return core;
    }

    /** Exchange a player frame's active module for a parked core at the open market. */
    public static boolean swapCore(FleetMemberAPI frame, String slot) {
        SectorAPI sector = Global.getSector();
        String key = key(sector, slot);
        if (key == null || frame == null || sector.getPlayerFleet() == null
                || !sector.getPlayerFleet().getFleetData().getMembersListCopy().contains(frame)
                || !(sector.getPersistentData().get(key) instanceof ShipVariantAPI parked)
                || parked.getHullSpec() == null) return false;

        ShipVariantAPI original = frame.getVariant();
        if (original == null || original.getHullSpec() == null) return false;
        var hull = original.getHullSpec();
        CompositeProfile profile = CompositeUnitAPI.getProfileForHull(hull);
        ShipVariantAPI current = installed(original, profile);
        if (current == null || current.getHullSpec() == null) return false;
        Map<String, Float> allowed = costs.get(HullIds.key(hull, costs.keySet()));
        if (allowed == null) {
            String next = HullIds.undamagedId(parked.getHullSpec());
            if (next == null || !next.equals(HullIds.undamagedId(current.getHullSpec()))) return false;
        } else {
            Float cost = allowed.get(HullIds.key(parked.getHullSpec(), allowed.keySet()));
            if (cost == null || (cost > 0f && !original.hasHullMod(DP_HULLMOD))) return false;
        }

        // STOCK means "use the shared original" to setModuleVariant, even for a different hull.
        ShipVariantAPI previous = current.clone();
        ShipVariantAPI replacement = parked.clone();
        replacement.setSource(VariantSource.REFIT);
        ShipVariantAPI updated = original.clone();
        updated.setSource(VariantSource.REFIT);
        updated.setModuleVariant(profile.moduleSlotId(), replacement);
        if (installed(updated, profile) != replacement) return false;

        boolean committed = false;
        try {
            frame.setVariant(updated, false, false);
            frame.updateStats();
            if (installed(frame.getVariant(), profile) != replacement) return false;
            sector.getPersistentData().put(key, previous);
            committed = true;
        } finally {
            if (!committed) {
                frame.setVariant(original, false, false);
                frame.updateStats();
            }
        }
        CompositeUnitAPI.fireCoreSwapped(frame, previous.clone(), replacement.clone());
        return true;
    }

    /** Include inactive markets as well as the currently open one during save and cleanup. */
    static List<ShipVariantAPI> savedVariants(SectorAPI sector) {
        List<ShipVariantAPI> result = new ArrayList<>();
        for (Map.Entry<?, ?> entry : sector.getPersistentData().entrySet()) {
            if (entry.getKey() instanceof String key && key.startsWith(PARKED)
                    && entry.getValue() instanceof ShipVariantAPI core) result.add(core.clone());
        }
        return result;
    }
}
