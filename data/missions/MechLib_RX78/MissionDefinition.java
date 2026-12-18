package data.missions.MechLib_RX78;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.fleet.FleetGoal;
import com.fs.starfarer.api.fleet.FleetMemberType;
import com.fs.starfarer.api.mission.FleetSide;
import com.fs.starfarer.api.mission.MissionDefinitionAPI;
import com.fs.starfarer.api.mission.MissionDefinitionPlugin;

/** 【任务入口】游戏在运行时编译本文件。包名末段、目录名和 mission_list.csv 要一致。 */
public class MissionDefinition implements MissionDefinitionPlugin {
    @Override
    public void defineMission(MissionDefinitionAPI api) {
        api.initFleet(FleetSide.PLAYER, "", FleetGoal.ATTACK, false);
        api.initFleet(FleetSide.ENEMY, "", FleetGoal.ATTACK, true);
        api.setFleetTagline(FleetSide.PLAYER, "RX-78-2 试验队");
        api.setFleetTagline(FleetSide.ENEMY, "锤头级与两艘鞭笞者级");
        api.addBriefingItem("可单机出击或部署三机。标准机左手火箭炮，右手步枪，头部火神炮负责点防御。");
        api.addBriefingItem("双刀机用紧急机动贴近目标。实体盾跟随左臂，能量盾由护盾键控制。");
        if (Global.getSettings().getModManager().isModEnabled("moci_filmshield")) {
            api.addBriefingItem("已启用贴膜盾前置。观察 GN 盾受击时机身与盾牌上的反馈。");
        } else {
            api.addBriefingItem("当前使用普通能量盾。启用 Moci 的贴膜盾前置可体验 GN 盾。");
        }
        // addToFleet 接收 variantId。添加试验方案时复制其中一行，只有一台设为旗舰。
        api.addToFleet(FleetSide.PLAYER, "Gundam_RX_78_2_Standard", FleetMemberType.SHIP, "01 标准武装", true);
        api.addToFleet(FleetSide.PLAYER, "Gundam_RX_78_2_DualBazooka", FleetMemberType.SHIP, "02 双火箭炮", false);
        api.addToFleet(FleetSide.PLAYER, "Gundam_RX_78_2_DualSabre", FleetMemberType.SHIP, "03 双军刀", false);
        api.addToFleet(FleetSide.ENEMY, "hammerhead_Balanced", FleetMemberType.SHIP, false);
        api.addToFleet(FleetSide.ENEMY, "lasher_Standard", FleetMemberType.SHIP, false);
        api.addToFleet(FleetSide.ENEMY, "lasher_PD", FleetMemberType.SHIP, false);
        api.initMap(-3600f, 3600f, -3200f, 3200f);
        api.setBackgroundSpriteName("graphics/backgrounds/background5.jpg");
    }
}
