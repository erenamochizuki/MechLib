package org.moci.mechlib.core;

import com.fs.starfarer.api.Global;
import org.json.JSONException;
import org.json.JSONObject;
import org.moci.mechlib.api.CompositeCampaignAPI;
import org.moci.mechlib.api.CompositeProfile;
import org.moci.mechlib.api.CompositeUnitAPI;

import java.util.LinkedHashMap;
import java.util.Map;

/** Validate all the provider's frames and costs before installing any of them. */
record CompositeConfig(CompositeProfile profile, Map<String, Float> costs) {
    static Map<String, CompositeConfig> parse(JSONObject data) throws JSONException {
        if (!data.has("compositeProfiles")) return Map.of();
        JSONObject entries = data.getJSONObject("compositeProfiles");
        Map<String, CompositeConfig> frames = new LinkedHashMap<>();
        for (var keys = entries.keys(); keys.hasNext();) {
            String hull = id(keys.next());
            JSONObject entry = entries.getJSONObject(hull);
            var profile = new CompositeProfile(id(entry.get("moduleSlotId")),
                    entry.has("coreDependent") && entry.getBoolean("coreDependent"),
                    entry.has("ejectHullFraction") ? (float) entry.getDouble("ejectHullFraction") : 0f,
                    entry.has("manualEject") && entry.getBoolean("manualEject"),
                    entry.has("allowRedock") && entry.getBoolean("allowRedock"),
                    entry.has("keepCoreOnFrameLoss") && entry.getBoolean("keepCoreOnFrameLoss"));
            Map<String, Float> costs = new LinkedHashMap<>();
            if (entry.has("coreDeploymentPoints")) {
                JSONObject values = entry.getJSONObject("coreDeploymentPoints");
                for (var ids = values.keys(); ids.hasNext();) {
                    String core = id(ids.next());
                    float cost = (float) values.getDouble(core);
                    if (!Float.isFinite(cost) || cost < 0) throw new IllegalArgumentException("Invalid core DP: " + core);
                    costs.put(core, cost);
                }
            }
            frames.put(hull, new CompositeConfig(profile, costs));
        }
        return frames;
    }

    private static String id(Object raw) {
        if (raw instanceof String s && !s.isBlank() && s.equals(s.trim())) return s;
        throw new IllegalArgumentException("Invalid composite hull or module slot id: " + raw);
    }

    void register(String hull, String mod) {
        if (CompositeUnitAPI.getProfile(hull) != null) {
            Global.getLogger(CompositeConfig.class).warn("[MechLib] Duplicate composite profile for "
                    + hull + " in " + mod + "; keeping first");
            return;
        }
        CompositeUnitAPI.registerFrame(hull, profile);
        costs.forEach((core, dp) -> CompositeCampaignAPI.registerCore(hull, core, dp));
    }
}
