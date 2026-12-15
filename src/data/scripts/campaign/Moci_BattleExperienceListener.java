package data.scripts.campaign;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.BaseCampaignEventListener;
import com.fs.starfarer.api.campaign.BattleAPI;
import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.campaign.CombatDamageData;
import com.fs.starfarer.api.campaign.EngagementResultForFleetAPI;
import com.fs.starfarer.api.combat.EngagementResultAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 按参战轮次记录贡献，整场战斗只发一次基础经验。由主插件统一注册临时监听器。 */
public abstract class Moci_BattleExperienceListener extends BaseCampaignEventListener {
    private transient BattleAPI currentBattle;
    private transient Map<String, Float> contributions;
    private transient int rounds;

    protected Moci_BattleExperienceListener() {
        super(false);
    }

    protected boolean enabled() {
        return true;
    }

    protected abstract String recipientId(FleetMemberAPI member);
    protected abstract void awardExperience(Map<String, Float> gains);

    @Override
    public final void reportPlayerEngagement(EngagementResultAPI result) {
        if (result == null || Global.getSector() == null || !enabled()) return;
        BattleAPI battle = result.getBattle();
        CampaignFleetAPI fleet = Global.getSector().getPlayerFleet();
        if (battle == null || fleet == null) return;
        // 自动结算时双方的 isPlayer() 都为 false，按本轮联合舰队确定玩家方。
        EngagementResultForFleetAPI winner = result.getWinnerResult();
        EngagementResultForFleetAPI side = battle.isPlayerSide(winner) ? winner : result.getLoserResult();
        if (side == null) return;
        if (currentBattle != battle) {
            currentBattle = battle;
            contributions = new LinkedHashMap<>();
            rounds = 0;
        }
        rounds++;
        // 引擎会把后续伤害合并进第一轮对象，回调中只保存当轮数值。
        CombatDamageData damage = result.getLastCombatDamageData();
        for (FleetMemberAPI member : fleet.getFleetData().getMembersListCopy()) {
            String id = recipientId(member);
            if (id == null) continue;
            var dealt = damage == null ? null : damage.getDealt().get(member);
            if (!participated(side, member, dealt)) continue;
            float score = 0f;
            if (dealt != null) {
                for (var target : dealt.getDamage().values()) score += target.hullDamage;
                float strength = member.getMemberStrength();
                if (strength > 0f) score /= strength;
            }
            contributions.merge(id, score, Float::sum);
        }
    }

    protected boolean participated(EngagementResultForFleetAPI side, FleetMemberAPI member,
                                   CombatDamageData.DealtByFleetMember dealt) {
        return contains(side.getDeployed(), member) || contains(side.getDestroyed(), member)
                || contains(side.getDisabled(), member) || contains(side.getRetreated(), member);
    }

    private static boolean contains(List<FleetMemberAPI> members, FleetMemberAPI member) {
        if (members == null) return false;
        String id = member.getId();
        for (FleetMemberAPI other : members) {
            if (other == member || (other != null && id != null && id.equals(other.getId()))) return true;
        }
        return false;
    }

    @Override
    public final void reportBattleOccurred(CampaignFleetAPI primaryWinner, BattleAPI battle) {
        if (battle == null || battle != currentBattle || !battle.isPlayerInvolved()) return;
        Map<String, Float> gains = contributions;
        int count = rounds;
        currentBattle = null;
        contributions = null;
        rounds = 0;
        if (gains.isEmpty() || Global.getSector() == null || !enabled()) return;
        boolean won = battle.getPlayerSide().contains(primaryWinner);
        gains.replaceAll((id, score) -> calculateExpGain(score, won, count));
        awardExperience(gains);
    }

    private static float calculateExpGain(float damageScore, boolean isWin, int rounds) {
        float base = 25f;
        float damageBonus = Math.min(220f, Math.max(0f, damageScore / 6f));
        float winMult = isWin ? 1.35f : 1f;
        float engagementMult = 1f + Math.min(0.3f, rounds * 0.05f);
        return (base + damageBonus) * winMult * engagementMult;
    }
}
