package data.hullmods.combatsquad;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.impl.campaign.ids.Ranks;
import data.hullmods.combatsquad.Moci_CombatSquadConfigLoader.SquadMemberConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class Moci_CombatSquadOfficierManager {
    public static String MAP_KEY = "$Moci_CombatSquadOfficierMap";

    public static class SquadMember {
        public String variantId;
        public String displayName;
        public int count;
        public int officerLevel;
        public String[] skills;
        public String personality;

        public SquadMember(String variantId, String displayName, int count, int officerLevel, String[] skills,
                           String personality) {
            this.variantId = variantId;
            this.displayName = displayName;
            this.count = count;
            this.officerLevel = officerLevel;
            this.skills = skills;
            this.personality = personality;
        }
    }

    // Intel 仍按 hullId 查表和遍历 values()。只展示 CSV 中的编队，不作为第二套默认配置。
    private static final Map<String, List<SquadMember>> squadIndex = new LinkedHashMap<>();
    public static final Map<String, List<SquadMember>> SQUAD_CONFIGS = Collections.unmodifiableMap(squadIndex);

    static void replaceSquadConfigs(Map<String, List<SquadMemberConfig>> configs) {
        squadIndex.clear();
        configs.forEach((id, rows) -> squadIndex.put(id, List.copyOf(convertToSquadMembers(rows))));
    }

    @SuppressWarnings("unchecked")
    public static Map<String, List<PersonAPI>> getSquadMap(CampaignFleetAPI fleet) {
        if (fleet.getMemoryWithoutUpdate().contains(MAP_KEY)) {
            return (Map<String, List<PersonAPI>>) fleet.getMemoryWithoutUpdate().get(MAP_KEY);
        }
        return new HashMap<>();
    }

    public static List<PersonAPI> getSquadByMemberId(FleetMemberAPI member, ShipHullSpecAPI spec) {
        if (!Moci_CombatSquadConfigLoader.hasSquadForHull(spec)) return List.of();
        if (member != null && member.getFleetData() != null && member.getFleetData().getFleet() != null) {
            Map<String, List<PersonAPI>> squads = getSquadMap(member.getFleetData().getFleet());
            if (squads != null) return squads.computeIfAbsent(member.getId(), id -> createNewSquad(spec));
        }
        return createNewSquad(spec);
    }

    public static List<PersonAPI> createNewSquad(ShipHullSpecAPI spec) {
        if (spec == null) return List.of();
        String parent = spec.getDParentHullId();
        List<PersonAPI> people = new ArrayList<>();
        for (SquadMember member : getSquadConfigFromFile(parent == null ? spec.getHullId() : parent)) {
            people.add(createSquadOfficer(member));
        }
        return people;
    }

    public static List<PersonAPI> createNewSquad(FleetMemberAPI member) {
        return member == null ? List.of() : createNewSquad(member.getHullSpec());
    }

    /** 未配置的队长机没有默认僚机，调用方可以直接遍历空列表。 */
    public static List<SquadMember> getSquadConfigFromFile(String leaderHullId) {
        List<SquadMemberConfig> configs = Moci_CombatSquadConfigLoader.getSquadConfig(leaderHullId);
        return configs == null ? List.of() : convertToSquadMembers(configs);
    }

    private static List<SquadMember> convertToSquadMembers(List<SquadMemberConfig> configs) {
        List<SquadMember> result = new ArrayList<>(configs.size());
        for (SquadMemberConfig config : configs) {
            result.add(new SquadMember(config.variantId, config.displayName, config.count,
                    config.officerLevel, config.skills.clone(), config.personality));
        }
        return result;
    }

    private static PersonAPI createSquadOfficer(SquadMember memberConfig) {
        PersonAPI officer = Global.getFactory().createPerson();
        officer.setFaction("player");
        officer.getStats().setLevel(memberConfig.officerLevel);
        for (String skill : memberConfig.skills) {
            officer.getStats().setSkillLevel(skill, 1);
        }
        officer.setPersonality(memberConfig.personality);
        officer.setRankId(Ranks.SPACE_LIEUTENANT);
        officer.setPostId(null);
        return officer;
    }
}
