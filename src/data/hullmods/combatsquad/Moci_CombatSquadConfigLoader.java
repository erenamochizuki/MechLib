package data.hullmods.combatsquad;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.moci.mechlib.core.ContentRegistry;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** 各提供方的同名文件必须在自己的 mod 内解析。无提供方也是有效配置。 */
public class Moci_CombatSquadConfigLoader {
    private static volatile Config config = new Config();
    private static volatile boolean configsLoaded;

    public static class SquadMemberConfig {
        public String variantId;
        public String displayName;
        public int count;
        public int officerLevel;
        public String[] skills;
        public String personality;

        public SquadMemberConfig(String variantId, String displayName, int count,
                                 int officerLevel, String[] skills, String personality) {
            this.variantId = variantId;
            this.displayName = displayName;
            this.count = count;
            this.officerLevel = officerLevel;
            this.skills = skills;
            this.personality = personality;
        }
    }

    private static final class Config {
        final Map<String, List<SquadMemberConfig>> squads = new LinkedHashMap<>();
        final Map<String, String> providers = new LinkedHashMap<>();
        final Map<String, Set<String>> manufacturersByMod = new LinkedHashMap<>();
        final Set<String> manufacturers = new LinkedHashSet<>();
        final List<String> callsigns = new ArrayList<>();
        final List<String> aiCallsigns = new ArrayList<>();
        final List<String> aiPilotNames = new ArrayList<>();
        final List<String> squadPrefixes = new ArrayList<>();
        final List<String> squadSuffixes = new ArrayList<>();
        final List<String> aiPortraits = new ArrayList<>();

        void loadProvider(String modId, String directory) {
            read(modId, directory + "Moci_CombatSquad_Configs.csv", row -> addSquad(modId, row));
            Set<String> own = new LinkedHashSet<>();
            read(modId, directory + "Moci_CombatSquad_Manufacturers.csv", row -> add(row, "manufacturer", own));
            manufacturersByMod.put(modId, Collections.unmodifiableSet(own));
            manufacturers.addAll(own);
            read(modId, directory + "Moci_CombatSquad_Callsigns.csv", row -> add(row, "callsign", callsigns));
            read(modId, directory + "Moci_CombatSquad_AI_Callsigns.csv", row -> add(row, "callsign", aiCallsigns));
            read(modId, directory + "Moci_CombatSquad_AI_PilotNames.csv", row -> add(row, "name", aiPilotNames));
            read(modId, directory + "Moci_CombatSquad_AI_Portraits.csv", row -> add(row, "portrait", aiPortraits));
            read(modId, directory + "Moci_CombatSquad_SquadNames.csv", row -> {
                switch (row.optString("type", "").trim()) {
                    case "prefix" -> add(row, "name", squadPrefixes);
                    case "suffix" -> add(row, "name", squadSuffixes);
                }
            });
        }

        private void addSquad(String modId, JSONObject row) {
            String id = row.optString("leader_hull_id", "").trim();
            if (id.isEmpty() || id.startsWith("#")) return;
            SquadMemberConfig first = parseWingmanConfig(row, 1);
            SquadMemberConfig second = parseWingmanConfig(row, 2);
            if (first == null || second == null) {
                Global.getLogger(Moci_CombatSquadConfigLoader.class).warn(
                        "[CombatSquad] Skipping incomplete squad " + id + " in " + modId);
                return;
            }
            // 保留登记顺序中第一份完整编队，避免重复 ID 悄悄覆盖或混用两个提供方的槽位。
            String owner = providers.putIfAbsent(id, modId);
            if (owner != null) {
                Global.getLogger(Moci_CombatSquadConfigLoader.class).warn(
                        "[CombatSquad] Duplicate leader " + id + ", keeping " + owner + ", skipping " + modId);
                return;
            }
            squads.put(id, List.of(first, second));
        }
    }

    /** 启动和读档时整批替换，重复初始化不会给名称池重复加权。 */
    public static synchronized void loadAllConfigs() {
        Config next = new Config();
        ContentRegistry.squadDirectories().forEach(next::loadProvider);
        Moci_CombatSquadOfficierManager.replaceSquadConfigs(next.squads);
        config = next;
        configsLoaded = true;
    }

    private static void read(String modId, String path, Consumer<JSONObject> accept) {
        try {
            JSONArray rows = Global.getSettings().loadCSV(path, modId);
            if (rows == null) return;
            for (int i = 0; i < rows.length(); i++) {
                accept.accept(rows.getJSONObject(i));
            }
        } catch (IOException | JSONException | RuntimeException ex) {
            // 缺表时引擎可能直接抛出资源加载异常。仅跳过当前提供方的这一张表。
            Global.getLogger(Moci_CombatSquadConfigLoader.class).warn(
                    "[CombatSquad] Cannot read " + modId + ":" + path, ex);
        }
    }

    private static void add(JSONObject row, String field, Collection<String> target) {
        String value = row.optString(field, "").trim();
        if (!value.isEmpty() && !value.startsWith("#")) target.add(value);
    }

    private static SquadMemberConfig parseWingmanConfig(JSONObject row, int index) {
        String prefix = "wingman" + index + "_";
        String variantId = row.optString(prefix + "variant_id", "").trim();
        String name = row.optString(prefix + "name", "").trim();
        if (variantId.isEmpty() || name.isEmpty()) return null;
        String[] skills = Arrays.stream(row.optString(prefix + "skills", "").split(";"))
                .map(String::trim).filter(skill -> !skill.isEmpty()).toArray(String[]::new);
        String personality = row.optString(prefix + "personality", "").trim();
        return new SquadMemberConfig(variantId, name, 1, row.optInt(prefix + "level", 3),
                skills, personality.isEmpty() ? "aggressive" : personality);
    }

    public static boolean isConfigsLoaded() {
        return configsLoaded;
    }

    public static boolean hasSquad(String leaderHullId) {
        return config.squads.containsKey(leaderHullId);
    }

    public static boolean hasSquadForHull(ShipHullSpecAPI hull) {
        if (hull == null) return false;
        String parent = hull.getDParentHullId();
        return hasSquad(parent == null ? hull.getHullId() : parent);
    }

    /** Use the provider of the winning squad row, even for a leader from a different mod. */
    public static Set<HullSize> allowedWingmanSizes(ShipHullSpecAPI leader) {
        String id = leader == null ? null : leader.getDParentHullId();
        if (id == null && leader != null) id = leader.getHullId();
        return ContentRegistry.squadAllowedHullSizes(config.providers.get(id));
    }

    public static List<SquadMemberConfig> getSquadConfig(String leaderHullId) {
        return config.squads.get(leaderHullId);
    }

    public static Map<String, List<SquadMemberConfig>> getAllSquadConfigs() {
        return new LinkedHashMap<>(config.squads);
    }

    /** 自定义僚机资格使用并集。市场必须显式按提供方读取。 */
    public static Set<String> getSquadManufacturers() {
        return Collections.unmodifiableSet(config.manufacturers);
    }

    /** 仅返回该提供方自己的只读名单，不回退到小队并集。 */
    public static Set<String> getManufacturers(String modId) {
        return config.manufacturersByMod.getOrDefault(modId, Collections.emptySet());
    }

    /** 仅用于小队资格，内容包市场应使用 getManufacturers(modId)。 */
    public static boolean isManufacturerAllowed(String manufacturer) {
        return manufacturer != null && config.manufacturers.contains(manufacturer);
    }

    public static List<String> getAllowedManufacturers() {
        return new ArrayList<>(config.manufacturers);
    }

    private static String random(List<String> values) {
        return values.isEmpty() ? null : values.get((int) (Math.random() * values.size()));
    }

    private static String indexed(List<String> values, int index) {
        return values.isEmpty() || index < 0 ? null : values.get(index % values.size());
    }

    public static String getRandomCallsign() {
        return random(config.callsigns);
    }

    public static List<String> getAllCallsigns() {
        return new ArrayList<>(config.callsigns);
    }

    public static String getAiCallsignByIndex(int index) {
        return indexed(config.aiCallsigns, index);
    }

    public static String getAiPilotNameByIndex(int index) {
        return indexed(config.aiPilotNames, index);
    }

    public static int getAiCallsignCount() {
        return config.aiCallsigns.size();
    }

    public static int getAiPilotNameCount() {
        return config.aiPilotNames.size();
    }

    public static String getRandomAIPortrait() {
        return random(config.aiPortraits);
    }

    public static List<String> getAllAIPortraits() {
        return new ArrayList<>(config.aiPortraits);
    }

    public static String getRandomSquadPrefix() {
        return random(config.squadPrefixes);
    }

    public static String getRandomSquadSuffix() {
        return random(config.squadSuffixes);
    }

    public static List<String> getAllSquadPrefixes() {
        return new ArrayList<>(config.squadPrefixes);
    }

    public static List<String> getAllSquadSuffixes() {
        return new ArrayList<>(config.squadSuffixes);
    }
}
