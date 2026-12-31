package org.moci.mechlib.core;

import com.fs.starfarer.api.combat.ShipAPI;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.*;

/** Application-lifetime rules only. No live ship or weapon references. */
public final class WeaponActions {
    private WeaponActions() {}
    public record Slot(String action, List<String> groups, boolean heavy) {}
    public record Profile(Map<String,Slot> slots, List<String> priority) {
        public int rank(String id) {
            int i = priority.indexOf(id);
            return i < 0 ? priority.size() : i;
        }
    }
    private static final Map<String,Profile> profiles = new HashMap<>();

    public static Profile profile(ShipAPI ship) {
        var hull = ship.getHullSpec();
        if (hull == null) return null;
        return profiles.get(hull.isDHull() ? hull.getDParentHullId() : hull.getHullId());
    }

    static void register(JSONObject data) throws JSONException {
        if (!data.has("weaponActions")) return;
        JSONObject entries = data.getJSONObject("weaponActions");
        Map<String,Profile> parsed = new LinkedHashMap<>();
        for (var keys = entries.keys(); keys.hasNext();) {
            String hull = keys.next().toString();
            JSONObject entry = entries.getJSONObject(hull);
            JSONObject slots = entry.optJSONObject("slots");
            Map<String,Slot> bindings = new LinkedHashMap<>();
            if (slots != null) for (var it=slots.keys(); it.hasNext();) {
                String id = it.next().toString();
                JSONObject rule = slots.getJSONObject(id);
                String action = rule.optString("action", "").trim();
                bindings.put(id,new Slot(action.isEmpty() ? null : action,
                        strings(rule.optJSONArray("groups")), rule.optBoolean("heavy",false)));
            }
            parsed.put(hull,new Profile(Map.copyOf(bindings),strings(entry.optJSONArray("priority"))));
        }
        parsed.forEach(profiles::putIfAbsent);
    }

    private static List<String> strings(JSONArray array) throws JSONException {
        if (array == null) return List.of();
        List<String> ids = new ArrayList<>();
        for (int i=0; i<array.length(); i++) {
            String id = array.getString(i).trim();
            if (id.isEmpty()) throw new IllegalArgumentException("Empty weaponActions id");
            ids.add(id);
        }
        return List.copyOf(ids);
    }
}
