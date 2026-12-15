package data.scripts.combatsquad;

import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import data.hullmods.combatsquad.Moci_CombatSquadPilotConfig;
import data.hullmods.combatsquad.Moci_PilotManager;
import data.hullmods.combatsquad.Moci_PilotTraining;
import data.scripts.campaign.Moci_BattleExperienceListener;

import java.util.Map;

/** 队长换乘后仍按参战时的指挥官结算机师经验。 */
public class Moci_CombatSquadBattleListener extends Moci_BattleExperienceListener {
    @Override
    protected boolean enabled() {
        return Moci_CombatSquadPilotConfig.isPilotSystemEnabled() && Moci_CombatSquadPilotConfig.useDynamicPilots();
    }

    @Override
    protected String recipientId(FleetMemberAPI member) {
        if (!member.getVariant().hasHullMod("Moci_CombatSquad")) return null;
        PersonAPI captain = member.getCaptain();
        return captain == null || captain.isDefault() ? null : captain.getId();
    }

    @Override
    protected void awardExperience(Map<String, Float> gains) {
        gains.forEach(this::awardPilotExperience);
    }

    /**
     * 为机师编队奖励经验
     */
    private void awardPilotExperience(String commanderId, float expGain) {

        // 获取编队规模
        Integer squadSize = Moci_PilotManager.getSquadSize(commanderId);
        if (squadSize == null || squadSize <= 0) {
            return;
        }

        float baseBattleExp = Moci_PilotTraining.ExperienceEvent.BATTLE_VICTORY.getBaseExperience();
        if (baseBattleExp <= 0f || expGain <= 0f) {
            return;
        }

        // 为每个机师奖励经验
        for (int pilotIndex = 0; pilotIndex < squadSize; pilotIndex++) {
            Moci_PilotTraining.addExperience(commanderId, pilotIndex,
                    Moci_PilotTraining.ExperienceEvent.BATTLE_VICTORY, expGain / baseBattleExp, true);
        }
    }
}
