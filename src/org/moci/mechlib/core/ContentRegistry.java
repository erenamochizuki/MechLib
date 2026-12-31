package org.moci.mechlib.core;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import org.moci.mechlib.api.CollisionAPI;
import org.moci.mechlib.api.AtmosphereAPI;
import org.moci.mechlib.api.FunnelAPI;
import com.fs.starfarer.api.combat.WeaponAPI.AIHints;
import org.moci.mechlib.api.MechProfile;
import com.fs.starfarer.api.SettingsAPI;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.util.*;

/** One row per providing mod. All paths are resolved in that mod, not in the merged VFS. */
public final class ContentRegistry {
    private static final String INDEX = "data/config/mechlib/providers.csv";
    private static final Map<String, String> squads = new LinkedHashMap<>();
    private static final Map<String, List<String>> texts = new LinkedHashMap<>();
    private static final Set<String> tags = new LinkedHashSet<>(), ids = new LinkedHashSet<>();
    private static final Map<String, Set<String>> support = new LinkedHashMap<>();
    private static final Map<String, MechProfile> profiles = new LinkedHashMap<>();
    private static final Set<HullSize> DEFAULT_SIZES = Set.of(HullSize.FRIGATE);
    private static final Map<String, Set<HullSize>> wingmanSizes = new LinkedHashMap<>();
    private static final Map<String, Set<HullSize>> collisionSizes = new LinkedHashMap<>();
    private static boolean initialized;
    private ContentRegistry() {}

    public static synchronized void initialize() {
        if (initialized) return;
        SettingsAPI settings = Global.getSettings();
        if (settings == null) return;
        try {
            JSONArray providers = settings.getMergedSpreadsheetData("modId", INDEX);
            if (providers == null) return;
            for (int i = 0; i < providers.length(); i++) {
                JSONObject row = providers.getJSONObject(i);
                String mod = row.optString("modId", "").trim();
                String path = row.optString("config", "").trim();
                if (mod.isEmpty() || mod.startsWith("#")) continue;
                try {
                    if (!settings.getModManager().isModEnabled(mod)) continue;
                    JSONObject data = settings.loadJSON(path, mod);
                    List<String> wingTags = strings(data, "wingTags");
                    List<String> wingIds = strings(data, "wingIds");
                    List<String> textFiles = strings(data, "textFiles");
                    List<String> mobileSuitHullmods = strings(data, "mobileSuitHullmods");
                    var atmosphereHullmods = strings(data, "atmosphereHullmods");
                    var atmosphereHulls = strings(data, "atmosphereHulls");
                    var atmosphereHullTags = strings(data, "atmosphereHullTags");
                    var weaponTags = strings(data, "funnelWeaponTags");
                    var launcherTags = strings(data, "funnelLauncherTags");
                    var weaponHints = hintGroups(data, "funnelWeaponHints");
                    var launcherHints = hintGroups(data, "funnelLauncherHints");
                    var transforms = TransformRuntime.parse(data);
                    var frames = CompositeConfig.parse(data);
                    Map<String, MechProfile> rules = new LinkedHashMap<>();
                    if (data.has("mechProfiles")) {
                        JSONObject entries = data.getJSONObject("mechProfiles");
                        for (var keys = entries.keys(); keys.hasNext();) {
                            String hull = keys.next().toString();
                            JSONObject entry = entries.getJSONObject(hull);
                            rules.put(requireId(hull), new MechProfile(entry.optBoolean("collisionImmunity", true),
                                    entry.optBoolean("explosionImmunity", true), entry.optBoolean("landing", true),
                                    (float) entry.optDouble("refitHull", 0.7), (float) entry.optDouble("refitCrFloor", 0.4)));
                        }
                    }
                    Map<String, List<String>> allies = new LinkedHashMap<>();
                    if (data.has("supportClasses")) {
                        JSONObject entries = data.getJSONObject("supportClasses");
                        for (var keys = entries.keys(); keys.hasNext();) {
                            String leader = keys.next().toString();
                            allies.put(requireId(leader), strings(entries, leader));
                        }
                    }
                    String directory = data.has("squadDirectory") ? data.getString("squadDirectory").trim() : "";
                    var wingmen = sizes(data, "squadAllowedHullSizes", mod);
                    var collision = sizes(data, "fighterCollisionAllowedHullSizes", mod);
                    WeaponActions.register(data);
                    wingmanSizes.put(mod, wingmen);
                    collisionSizes.put(mod, collision);
                    if (!directory.isEmpty()) squads.put(mod, directory.endsWith("/") ? directory : directory + "/");
                    if (!textFiles.isEmpty()) texts.put(mod, textFiles);
                    allies.forEach((leader, list) -> support.computeIfAbsent(leader, k -> new LinkedHashSet<>()).addAll(list));
                    rules.forEach((id, profile) -> {
                        if (profiles.putIfAbsent(id, profile) != null) Global.getLogger(ContentRegistry.class)
                                .warn("[MechLib] Duplicate profile for " + id + " in " + mod + " / " + path + "; keeping first");
                    });
                    tags.addAll(wingTags);
                    ids.addAll(wingIds);
                    mobileSuitHullmods.forEach(CollisionAPI::registerMobileSuitHullmod);
                    atmosphereHullmods.forEach(AtmosphereAPI::registerHullmod);
                    atmosphereHulls.forEach(AtmosphereAPI::registerHull);
                    atmosphereHullTags.forEach(AtmosphereAPI::registerHullTag);
                    weaponTags.forEach(FunnelAPI::registerWeaponTag);
                    launcherTags.forEach(FunnelAPI::registerLauncherTag);
                    weaponHints.forEach(FunnelAPI::registerWeaponHints);
                    launcherHints.forEach(FunnelAPI::registerLauncherHints);
                    TransformRuntime.register(transforms, mod);
                    frames.forEach((hull, config) -> config.register(hull, mod));
                } catch (IOException | JSONException | RuntimeException ex) {
                    Global.getLogger(ContentRegistry.class).warn("[MechLib] Skipping provider " + mod + " in " + path + " (row " + (i+2) + ")", ex);
                }
            }
            initialized = true;
        } catch (IOException | JSONException ex) {
            throw new IllegalStateException("[MechLib] Cannot read " + INDEX, ex);
        }
    }
    // A bad optional list must not disable the provider or widen permissions.
    private static Set<HullSize> sizes(JSONObject data, String key, String mod) {
        if (data.isNull(key)) return DEFAULT_SIZES;
        try {
            var allowed = EnumSet.noneOf(HullSize.class);
            for (String name : strings(data, key)) {
                HullSize size = HullSize.valueOf(name.toUpperCase(Locale.ROOT));
                if (size == HullSize.FIGHTER || size == HullSize.DEFAULT) {
                    throw new IllegalArgumentException("Expected a ship class, got " + size);
                }
                allowed.add(size);
            }
            return allowed.isEmpty() ? DEFAULT_SIZES : Collections.unmodifiableSet(allowed);
        } catch (JSONException | IllegalArgumentException ex) {
            Global.getLogger(ContentRegistry.class).warn("[MechLib] Invalid " + mod + " / " + key
                    + ", using FRIGATE", ex);
            return DEFAULT_SIZES;
        }
    }

    public static Set<HullSize> squadAllowedHullSizes(String provider) {
        return wingmanSizes.getOrDefault(provider, DEFAULT_SIZES);
    }

    /** D-hulls use the undamaged hull's provider. Other skins keep their own source. */
    public static boolean allowsFighterCollision(ShipHullSpecAPI hull, HullSize originalSize) {
        var parent = hull == null ? null : hull.getDParentHull();
        var owner = parent == null ? hull : parent;
        var mod = owner == null ? null : owner.getSourceMod();
        var sizes = mod == null ? DEFAULT_SIZES : collisionSizes.getOrDefault(mod.getId(), DEFAULT_SIZES);
        return originalSize != null && sizes.contains(originalSize);
    }

    // Either a single hint or a group requiring ALL listed hints. Fully validate before publishing.
    private static List<AIHints[]> hintGroups(JSONObject data, String key) throws JSONException {
        if (!data.has(key)) return List.of();
        JSONArray groups = data.getJSONArray(key);
        List<AIHints[]> result = new ArrayList<>();
        for (int i = 0; i < groups.length(); i++) {
            Object value = groups.get(i);
            JSONArray group = value instanceof JSONArray array ? array : new JSONArray().put(value);
            if (group.length() == 0) throw new IllegalArgumentException("Empty " + key + " group");
            AIHints[] hints = new AIHints[group.length()];
            for (int j = 0; j < hints.length; j++) hints[j] = AIHints.valueOf(group.getString(j).trim());
            result.add(hints);
        }
        return result;
    }

    private static List<String> strings(JSONObject data, String key) throws JSONException {
        if (!data.has(key)) return List.of();
        JSONArray values = data.getJSONArray(key);
        List<String> result = new ArrayList<>();
        for (int i = 0; i < values.length(); i++) {
            Object raw = values.get(i);
            if (!(raw instanceof String s) || s.isBlank()) throw new IllegalArgumentException(key + "[" + i + "] must be a non-empty string");
            result.add(s.trim());
        }
        return List.copyOf(result);
    }
    public static Map<String, String> squadDirectories() { initialize(); return Collections.unmodifiableMap(squads); }
    public static Map<String, List<String>> textFiles() { initialize(); return Collections.unmodifiableMap(texts); }
    public static Set<String> wingTags() { initialize(); return Collections.unmodifiableSet(tags); }
    public static Set<String> wingIds() { initialize(); return Collections.unmodifiableSet(ids); }
    public static boolean supports(String leader, String ally) {
        var allies = support.get(HullIds.key(leader, support.keySet()));
        return allies != null && allies.contains(HullIds.key(ally, allies));
    }
    public static MechProfile profile(ShipAPI ship) {
        if (profiles.isEmpty() || ship == null || ship.getHullSpec() == null) return MechProfile.DEFAULT;
        return profiles.getOrDefault(HullIds.key(ship.getHullSpec(), profiles.keySet()), MechProfile.DEFAULT);
    }
    public static void allowWing(String id) { ids.add(requireId(id)); }
    public static void allowWingTag(String tag) { tags.add(requireId(tag)); }
    private static String requireId(String id) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Missing content id or tag");
        return id.trim();
    }
}
