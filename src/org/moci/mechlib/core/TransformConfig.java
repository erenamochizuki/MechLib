package org.moci.mechlib.core;

import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.MutableStat;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.moci.mechlib.api.ModeEffect;
import org.moci.mechlib.api.TransformMode;
import org.moci.mechlib.api.TransformProfile;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Parse the complete provider before publishing any of its hulls. */
final class TransformConfig {
    private TransformConfig() {}

    static Map<String, TransformProfile> parse(JSONObject provider) throws JSONException {
        if (!provider.has("transformProfiles")) return Map.of();
        JSONObject entries = provider.getJSONObject("transformProfiles");
        Map<String, TransformProfile> profiles = new LinkedHashMap<>();
        for (var keys = entries.keys(); keys.hasNext();) {
            String hullId = keys.next().toString();
            if (hullId.isBlank() || !hullId.equals(hullId.trim())) throw new IllegalArgumentException("Invalid transform hull id");
            JSONObject entry = entries.getJSONObject(hullId);
            JSONArray modes = entry.getJSONArray("modes");
            List<TransformMode> list = new ArrayList<>();
            for (int i = 0; i < modes.length(); i++) {
                JSONObject mode = modes.getJSONObject(i);
                Set<String> disabled = new HashSet<>();
                if (mode.has("disabledSlots")) {
                    JSONArray slots = mode.getJSONArray("disabledSlots");
                    for (int j = 0; j < slots.length(); j++) disabled.add(id(slots.get(j)));
                }
                list.add(new TransformMode(id(mode.get("id")),
                        mode.has("transitionTime") ? (float) mode.getDouble("transitionTime") : 0f,
                        disabled, mode.has("statPercent") ? effect(mode.getJSONObject("statPercent")) : null));
            }
            profiles.put(hullId, new TransformProfile(id(entry.get("initialMode")), list,
                    entry.has("dockingMode") ? id(entry.get("dockingMode")) : null,
                    entry.has("turretMode") ? id(entry.get("turretMode")) : null, null));
        }
        return profiles;
    }

    private static String id(Object raw) {
        if (raw instanceof String s && !s.isBlank()) return s.trim();
        throw new IllegalArgumentException("Expected a non-empty transform mode or slot id");
    }

    private record Modifier(Function<MutableShipStatsAPI, MutableStat> stat, float percent) {}

    private static ModeEffect effect(JSONObject stats) throws JSONException {
        List<Modifier> modifiers = new ArrayList<>();
        for (var keys = stats.keys(); keys.hasNext();) {
            String key = keys.next().toString();
            Function<MutableShipStatsAPI, MutableStat> stat = switch (key) {
                case "maxSpeed" -> MutableShipStatsAPI::getMaxSpeed;
                case "acceleration" -> MutableShipStatsAPI::getAcceleration;
                case "deceleration" -> MutableShipStatsAPI::getDeceleration;
                case "maxTurnRate" -> MutableShipStatsAPI::getMaxTurnRate;
                case "turnAcceleration" -> MutableShipStatsAPI::getTurnAcceleration;
                case "fluxDissipation" -> MutableShipStatsAPI::getFluxDissipation;
                case "energyWeaponDamage" -> MutableShipStatsAPI::getEnergyWeaponDamageMult;
                case "ballisticWeaponDamage" -> MutableShipStatsAPI::getBallisticWeaponDamageMult;
                case "missileWeaponDamage" -> MutableShipStatsAPI::getMissileWeaponDamageMult;
                default -> throw new IllegalArgumentException("Unknown transform statPercent key " + key);
            };
            float value = (float) stats.getDouble(key);
            if (!Float.isFinite(value)) throw new IllegalArgumentException("Invalid percentage for " + key);
            modifiers.add(new Modifier(stat, value));
        }
        return new PercentEffect(List.copyOf(modifiers));
    }

    private record PercentEffect(List<Modifier> modifiers) implements ModeEffect {
        @Override public void apply(MutableShipStatsAPI stats, String id, float level) {
            for (int i = 0; i < modifiers.size(); i++) {
                Modifier modifier = modifiers.get(i);
                modifier.stat.apply(stats).modifyPercent(id, level * modifier.percent);
            }
        }
        @Override public void unapply(MutableShipStatsAPI stats, String id) {
            for (int i = 0; i < modifiers.size(); i++) modifiers.get(i).stat.apply(stats).unmodify(id);
        }
    }
}
