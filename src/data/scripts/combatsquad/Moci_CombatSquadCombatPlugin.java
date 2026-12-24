package data.scripts.combatsquad;

import data.scripts.util.Moci_TextLoader;
import java.util.ArrayList;
import java.util.List;

import com.fs.starfarer.api.combat.*;
import org.lwjgl.util.vector.Vector2f;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.fleet.FleetMemberType;
import com.fs.starfarer.api.impl.campaign.ids.Stats;
import com.fs.starfarer.api.input.InputEventAPI;
import com.fs.starfarer.api.util.IntervalUtil;
import com.fs.starfarer.api.util.Misc;

import data.ai.Moci_CombatSquadAIV2;
import data.ai.Moci_RetreatModule;
import data.hullmods.combatsquad.Moci_CombatSquadOfficierManager;
import data.hullmods.combatsquad.Moci_CombatSquadV2;
import data.hullmods.combatsquad.Moci_PilotManager;
import data.hullmods.combatsquad.Moci_CombatSquadPilotConfig;
import data.hullmods.combatsquad.Moci_CombatSquadPilotIntegration;
import data.hullmods.carrier.Moci_RefitSession;
import data.scripts.combat.Moci_LaunchLifecycle;
import data.hullmods.combatsquad.Moci_CustomWingmanManager;
import data.shipsystems.scripts.travel.Moci_MSLaunchTravelDrive;
import data.scripts.util.Moci_AIRestoreUtil;
import org.magiclib.subsystems.drones.PIDController;
import org.moci.mechlib.api.CollisionAPI;

public class Moci_CombatSquadCombatPlugin extends BaseEveryFrameCombatPlugin {
    // 与原版新建预设舰船时的初始 CR 一致。暂存舰船仍使用机师加成后的最大 CR。
    private static final float DEFAULT_WINGMAN_CR = 0.7f;
    private static final String DEPLOYMENT_LOG_PREFIX = "[CombatSquad部署] ";
    private IntervalUtil interval = new IntervalUtil(0.1f, 0.5f);
    
    // 控制是否为僚机分配自定义AI
    // true: 使用Moci_CombatSquadAIV2自定义AI
    // false: 使用游戏默认AI
    private static final boolean USE_CUSTOM_AI = false;

    // 控制是否启用保底逻辑（仅在不使用自定义AI时生效）
    // true: 启用护航任务分配和自动撤退
    // false: 完全使用游戏默认行为
    private static final boolean ENABLE_FALLBACK_LOGIC = true;

    // 控制撤退时是否使用Moci_RetreatModule
    // true: 队长死亡时切换到Moci_RetreatModule进行撤退（推荐）
    // false: 使用setRetreating()标志让默认AI处理撤退
    private static final boolean USE_RETREAT_MODULE = true;
    private static final String SQUAD_SIDE = "Moci_SquadSide";
    private static final String RETREAT_OWNED = "Moci_SquadIssuedRetreat";

    // 实验性功能：控制僚机部署方式
    // true: 使用createFXDrone部署（不会在部署界面显示，实验性）
    // false: 使用spawnFleetMember部署（标准方式，推荐）
    private static final boolean USE_FX_DRONE_DEPLOYMENT = false;

    // CombatSquad僚机默认AI行为开关（与ShipAIConfig字段值直接对应，不做换算）
    private static final boolean WINGMAN_ALWAYS_STRAFE_OFFENSIVELY = false;
    private static final boolean WINGMAN_BACKING_OFF_WHILE_NOT_VENTING_ALLOWED = false;
    private static final boolean WINGMAN_TURN_TO_FACE_WITH_UNDAMAGED_ARMOR = false;
    private static final boolean WINGMAN_BURN_DRIVE_IGNORE_ENEMIES = true;

    @Override
    public void advance(float amount, List<InputEventAPI> events) {
        if (Global.getCombatEngine().isPaused())
            return;

        interval.advance(amount);
        if (interval.intervalElapsed()) {
            List<ShipAPI> toAdd = new ArrayList<>();
            for (ShipAPI ship : Global.getCombatEngine().getShips()) {
                if (ship.isAlive() && !ship.isHulk() && ship.getVariant() != null
                        && ship.getVariant().hasHullMod("Moci_CombatSquad")
                        && !ship.getCustomData().containsKey(Moci_SquadRecallController.COMMANDER_KEY)
                        && !ship.getCustomData().containsKey("Moci_CombatSquadDeployed")) {
                    toAdd.add(ship);
                }
            }
            for (ShipAPI ship : toAdd) {
                deploySquadForShip(ship);
            }
        }

        // 如果不使用自定义AI但启用了保底逻辑，则执行护航和撤退管理
        if (!USE_CUSTOM_AI && ENABLE_FALLBACK_LOGIC) {
            manageFallbackLogic(amount);
        }

        // 「编队集结」的逐帧推进放在这里而不是子系统里：队长机阵亡或离场后也要能清掉僚机身上的加成。
        try {
            Moci_SquadRecallController.advance(amount);
        } catch (RuntimeException e) {
            Global.getLogger(Moci_CombatSquadCombatPlugin.class).error("[CombatSquad召回] 推进召回状态失败", e);
        }
    }



    /**
     * 为指定舰船部署编队
     */
    private void deploySquadForShip(ShipAPI ship) {
        List<Moci_CombatSquadOfficierManager.SquadMember> squadList = Moci_CombatSquadV2.getSquadConfig(ship);

        if (squadList == null || squadList.isEmpty()) {
            logDeploymentInfo("跳过僚机部署: 未找到编队配置, " + getCommanderDebugInfo(ship));
            ship.setCustomData("Moci_CombatSquadDeployed", true);
            return;
        }

        List<PersonAPI> officerList = new ArrayList<>();
        if (Moci_CombatSquadPilotConfig.isPilotSystemEnabled()) {
            if (Moci_CombatSquadV2.usesCustomSquad(ship)) {
                String commanderId = ship.getCaptain().getId();
                int size = Moci_PilotManager.getSquadSize(commanderId);
                for (int i = 0; i < size; i++) {
                    // 保留空位，不能把后续机师前移到错误的僚机上。
                    officerList.add(Moci_PilotManager.getPilot(commanderId, i, true));
                }
            }
            if (officerList.isEmpty()) {
                officerList = Moci_CombatSquadOfficierManager.getSquadByMemberId(ship.getFleetMember(), ship.getHullSpec());
            }
        }

        logDeploymentInfo("开始部署僚机编队: 计划数量=" + squadList.size()
                + ", 可用机师数量=" + (officerList != null ? officerList.size() : 0)
                + ", 方式=" + getDeploymentMethodLabel()
                + ", " + getCommanderDebugInfo(ship));

        int deployed = 0;
        for (int index = 0; index < squadList.size(); index++) {
            if (deployWingman(ship, squadList.get(index), index, officerList)) deployed++;
        }

        logDeploymentInfo("僚机编队部署结束: 成功数量=" + deployed
                + ", 计划数量=" + squadList.size()
                + ", " + getCommanderDebugInfo(ship));
        ship.setCustomData("Moci_CombatSquadDeployed", true);
    }

    /**
     * 部署单个僚机
     */
    private boolean deployWingman(ShipAPI commanderShip, Moci_CombatSquadOfficierManager.SquadMember squadMember,
            int index, List<PersonAPI> officerList) {

        if (squadMember == null) {
            logDeploymentWarn("僚机部署失败: 编队成员配置为空, 机师索引=" + index + ", " + getCommanderDebugInfo(commanderShip));
            return false;
        }

        // 检查DP和获取舰船配置
        PersonAPI captain = commanderShip.getCaptain();
        if (Moci_CombatSquadV2.usesCustomSquad(commanderShip)) {
            String commanderId = captain.getId();

            FleetMemberAPI customShip = Moci_CustomWingmanManager.getStoredCustomShip(commanderId, index);
            if (customShip != null) {
                int commanderDP = getCommanderDeploymentPoints(commanderShip);
                int wingmanDP = (int) customShip.getHullSpec().getSuppliesToRecover();

                if (wingmanDP > commanderDP) {
                    logDeploymentWarn("僚机部署失败: 存储自定义舰船DP超过队长DP, 机师索引=" + index
                            + ", 队长DP=" + commanderDP
                            + ", 僚机DP=" + wingmanDP
                            + ", 预期僚机=" + getFleetMemberDebugInfo(customShip)
                            + ", " + getPilotDebugInfo(officerList, index)
                            + ", " + getCommanderDebugInfo(commanderShip));
                    return false;
                }

                logDeploymentInfo("尝试部署僚机: 来源=存储自定义舰船"
                        + ", 机师索引=" + index
                        + ", 预期僚机=" + getFleetMemberDebugInfo(customShip)
                        + ", " + getPilotDebugInfo(officerList, index)
                        + ", " + getCommanderDebugInfo(commanderShip));
                return deployCustomWingman(commanderShip, customShip, index, officerList, "存储自定义舰船");
            }

            Moci_CustomWingmanManager.CustomWingmanShip customConfig = Moci_CustomWingmanManager
                    .getCustomWingmanShip(commanderId, index);

            if (customConfig != null) {
                int commanderDP = getCommanderDeploymentPoints(commanderShip);
                int wingmanDP = customConfig.deploymentPoints;

                if (wingmanDP > commanderDP) {
                    logDeploymentWarn("僚机部署失败: 自定义配置DP超过队长DP, 机师索引=" + index
                            + ", 队长DP=" + commanderDP
                            + ", 僚机DP=" + wingmanDP
                            + ", 预期hullId=" + safeValue(customConfig.hullId)
                            + ", " + getPilotDebugInfo(officerList, index)
                            + ", " + getCommanderDebugInfo(commanderShip));
                    return false;
                }

                logDeploymentInfo("尝试部署僚机: 来源=自定义配置"
                        + ", 机师索引=" + index
                        + ", 预期hullId=" + safeValue(customConfig.hullId)
                        + ", " + getPilotDebugInfo(officerList, index)
                        + ", " + getCommanderDebugInfo(commanderShip));
                // 旧存档可能只剩装配快照，临时装配 ID 不一定在全局表中。
                if (!USE_FX_DRONE_DEPLOYMENT && customConfig.variantConfig != null) {
                    FleetMemberAPI fresh = Global.getFactory().createFleetMember(
                            FleetMemberType.SHIP, customConfig.variantConfig.clone());
                    return deployFleetMember(commanderShip, fresh, index, officerList, "自定义配置", false);
                }
                return deployWingmanWithVariant(commanderShip, customConfig.variantId, index, officerList, "自定义配置");
            }
        }

        // 使用默认配置部署
                logDeploymentInfo("尝试部署僚机: 来源=默认配置"
                        + ", 机师索引=" + index
                        + ", 预期hullId=" + getHullIdFromVariantId(squadMember.variantId)
                        + ", " + getPilotDebugInfo(officerList, index)
                        + ", " + getCommanderDebugInfo(commanderShip));
        return deployWingmanWithVariant(commanderShip, squadMember.variantId, index, officerList, "默认配置");
    }

    /**
     * 使用存储的自定义舰船部署僚机
     */
    private boolean deployCustomWingman(ShipAPI commanderShip, FleetMemberAPI customShip,
            int index, List<PersonAPI> officerList, String source) {

        if (USE_FX_DRONE_DEPLOYMENT) {
            return deployCustomWingmanAsFXDrone(commanderShip, customShip, index, officerList, source);
        } else {
            FleetMemberAPI fresh = Global.getFactory().createFleetMember(FleetMemberType.SHIP, customShip.getVariant().clone());
            if (customShip.getShipName() != null) fresh.setShipName(customShip.getShipName());
            return deployFleetMember(commanderShip, fresh, index, officerList, source, true);
        }
    }

    /**
     * 使用FX Drone方式部署自定义僚机（实验性）
     */
    private boolean deployCustomWingmanAsFXDrone(ShipAPI commanderShip, FleetMemberAPI customShip,
            int index, List<PersonAPI> officerList, String source) {
        try {
            // 计算部署位置
            Vector2f spawnLocation = getWingmanSpawnLocation(commanderShip, index);

            // 使用createFXDrone创建僚机
            ShipAPI s = Global.getCombatEngine().createFXDrone(customShip.getVariant());
            
            if (s == null) {
                logDeploymentWarn("僚机部署失败: createFXDrone返回null"
                        + ", 来源=" + source
                        + ", 机师索引=" + index
                        + ", 预期僚机=" + getFleetMemberDebugInfo(customShip)
                        + ", " + getPilotDebugInfo(officerList, index)
                        + ", " + getCommanderDebugInfo(commanderShip));
                return false;
            }

            // 设置基本属性
            s.setOwner(commanderShip.getOwner());
            s.setAlly(commanderShip.isAlly());
            s.getLocation().set(spawnLocation);
            s.setFacing(commanderShip.getFacing());
            // s.setCollisionClass(com.fs.starfarer.api.combat.CollisionClass.SHIP);
            s.setLayer(CombatEngineLayers.ABOVE_SHIPS_AND_MISSILES_LAYER);
            
            // 指派军官
            if (officerList != null && index < officerList.size() && officerList.get(index) != null) {
                PersonAPI pilot = officerList.get(index);
                s.setCaptain(pilot);
                Global.getLogger(Moci_CombatSquadCombatPlugin.class).info(
                    "[FX Drone] 指派军官: " + pilot.getNameString() + " (等级: " + pilot.getStats().getLevel() + ")"
                );
            }
            
            // 设置舰船名称
            if (customShip.getShipName() != null) {
                s.setName(customShip.getShipName());
            }
            
            // 添加到引擎
            Global.getCombatEngine().addEntity(s);
            
            // 设置初始速度（朝向队长方向）
            float facing = s.getFacing();
            float speedAmount = 200f;
            Vector2f velocity = new Vector2f(
                (float) Math.cos(Math.toRadians(facing)) * speedAmount,
                (float) Math.sin(Math.toRadians(facing)) * speedAmount
            );
            s.getVelocity().set(velocity);
            
            // 配置AI
            ShipAIConfig aiConfig = createWingmanAIConfig();
            s.setShipAI(Global.getSettings().createDefaultShipAI(s, aiConfig));
            
            // 设置僚机属性
            setupWingman(s, commanderShip, index, officerList);
            
            logDeploymentInfo("僚机部署成功: 来源=" + source
                    + ", 方式=createFXDrone"
                    + ", 机师索引=" + index
                    + ", " + getShipDebugInfo(s)
                    + ", " + getLaunchIntegrationDebugInfo(s)
                    + ", " + getPilotDebugInfo(officerList, index)
                    + ", " + getCommanderDebugInfo(commanderShip));
            
            return true;

        } catch (Exception e) {
            logDeploymentError("僚机部署异常: 来源=" + source
                    + ", 方式=createFXDrone"
                    + ", 机师索引=" + index
                    + ", 预期僚机=" + getFleetMemberDebugInfo(customShip)
                    + ", " + getPilotDebugInfo(officerList, index)
                    + ", " + getCommanderDebugInfo(commanderShip), e);
            return false;
        }
    }

    /** 只部署本次新建的成员。按 ID 直接出场会优先取走预备队里的同装配舰船。 */
    private boolean deployFleetMember(ShipAPI commanderShip, FleetMemberAPI fresh, int index,
            List<PersonAPI> officerList, String source, boolean useMaxCR) {
        CombatFleetManagerAPI manager = Global.getCombatEngine().getFleetManager(commanderShip.getOwner());
        if (manager == null) {
            logDeploymentWarn("僚机部署失败: 无法获取CombatFleetManager, 来源=" + source
                    + ", 机师索引=" + index + ", " + getCommanderDebugInfo(commanderShip));
            return false;
        }
        fresh.setOwner(commanderShip.getOwner());
        fresh.setAlly(commanderShip.isAlly());
        if (officerList != null && index < officerList.size() && officerList.get(index) != null) {
            fresh.setCaptain(officerList.get(index));
        }
        fresh.getStatus().repairFully();
        fresh.getCrewComposition().setCrew(fresh.getMinCrew());
        fresh.updateStats();
        fresh.getRepairTracker().setCR(useMaxCR ? fresh.getRepairTracker().getMaxCR() : DEFAULT_WINGMAN_CR);
        // 属性刷新会重建费用，原版在 spawnFleetMember 返回之前就会结算部署点。
        waiveWingmanCosts(fresh);
        boolean suppressed = manager.isSuppressDeploymentMessages();
        ShipAPI wingman;
        manager.setSuppressDeploymentMessages(true);
        try {
            wingman = manager.spawnFleetMember(fresh, getWingmanSpawnLocation(commanderShip, index),
                    commanderShip.getFacing(), 0f);
        } finally {
            manager.setSuppressDeploymentMessages(suppressed);
        }
        if (wingman == null) {
            logDeploymentWarn("僚机部署失败: spawnFleetMember返回null, 来源=" + source
                    + ", 机师索引=" + index + ", " + getFleetMemberDebugInfo(fresh)
                    + ", " + getCommanderDebugInfo(commanderShip));
            return false;
        }
        wingman.getVelocity().set((Vector2f) Misc.getUnitVectorAtDegreeAngle(wingman.getFacing()).scale(200f));
        setupWingman(wingman, commanderShip, index, officerList);
        logDeploymentInfo("僚机部署成功: 来源=" + source + ", 方式=spawnFleetMember, 机师索引=" + index
                + ", " + getShipDebugInfo(wingman) + ", " + getLaunchIntegrationDebugInfo(wingman)
                + ", " + getPilotDebugInfo(officerList, index) + ", " + getCommanderDebugInfo(commanderShip));
        return true;
    }

    /**
     * 使用变体ID部署僚机
     */
    private boolean deployWingmanWithVariant(ShipAPI commanderShip, String variantId,
            int index, List<PersonAPI> officerList, String source) {

        if (variantId == null || variantId.trim().isEmpty()) {
            logDeploymentWarn("僚机部署失败: variantId为空"
                    + ", 来源=" + source
                    + ", 机师索引=" + index
                    + ", " + getPilotDebugInfo(officerList, index)
                    + ", " + getCommanderDebugInfo(commanderShip));
            return false;
        }

        if (USE_FX_DRONE_DEPLOYMENT) {
            return deployWingmanWithVariantAsFXDrone(commanderShip, variantId, index, officerList, source);
        } else {
            if (!Global.getSettings().doesVariantExist(variantId)) {
                logDeploymentWarn("僚机部署失败: 未知装配=" + variantId + ", 来源=" + source
                        + ", 机师索引=" + index + ", " + getCommanderDebugInfo(commanderShip));
                return false;
            }
            FleetMemberAPI fresh = Global.getFactory().createFleetMember(FleetMemberType.SHIP, variantId);
            return deployFleetMember(commanderShip, fresh, index, officerList, source, false);
        }
    }

    /**
     * 使用FX Drone方式部署变体僚机（实验性）
     */
    private boolean deployWingmanWithVariantAsFXDrone(ShipAPI commanderShip, String variantId,
            int index, List<PersonAPI> officerList, String source) {
        try {
            // 获取变体
            ShipVariantAPI variant = Global.getSettings().getVariant(variantId).clone();
            if (variant == null) {
                logDeploymentWarn("僚机部署失败: 变体克隆结果为空"
                        + ", 来源=" + source
                        + ", 机师索引=" + index
                        + ", 预期hullId=" + getHullIdFromVariantId(variantId)
                        + ", " + getPilotDebugInfo(officerList, index)
                        + ", " + getCommanderDebugInfo(commanderShip));
                return false;
            }

            // 计算部署位置
            Vector2f spawnLocation = getWingmanSpawnLocation(commanderShip, index);

            // 使用createFXDrone创建僚机
            ShipAPI s = Global.getCombatEngine().createFXDrone(variant);
            
            if (s == null) {
                logDeploymentWarn("僚机部署失败: createFXDrone返回null"
                        + ", 来源=" + source
                        + ", 机师索引=" + index
                        + ", 预期hullId=" + getHullIdFromVariantId(variantId)
                        + ", " + getPilotDebugInfo(officerList, index)
                        + ", " + getCommanderDebugInfo(commanderShip));
                return false;
            }

            // 设置基本属性
            s.setOwner(commanderShip.getOwner());
            s.setAlly(commanderShip.isAlly());
            s.getLocation().set(spawnLocation);
            s.setFacing(commanderShip.getFacing());
            s.setCollisionClass(com.fs.starfarer.api.combat.CollisionClass.SHIP);
            s.setLayer(CombatEngineLayers.ABOVE_SHIPS_AND_MISSILES_LAYER);
            
            // 指派军官
            if (officerList != null && index < officerList.size() && officerList.get(index) != null) {
                PersonAPI pilot = officerList.get(index);
                s.setCaptain(pilot);
                Global.getLogger(Moci_CombatSquadCombatPlugin.class).info(
                    "[FX Drone] 指派军官: " + pilot.getNameString() + " (等级: " + pilot.getStats().getLevel() + ")"
                );
            }
            
            // 添加到引擎
            Global.getCombatEngine().addEntity(s);
            
            // 设置初始速度（朝向队长方向）
            float facing = s.getFacing();
            float speedAmount = 200f;
            Vector2f velocity = new Vector2f(
                (float) Math.cos(Math.toRadians(facing)) * speedAmount,
                (float) Math.sin(Math.toRadians(facing)) * speedAmount
            );
            s.getVelocity().set(velocity);
            
            // 配置AI
            ShipAIConfig aiConfig = createWingmanAIConfig();
            s.setShipAI(Global.getSettings().createDefaultShipAI(s, aiConfig));
            
            // 设置僚机属性
            setupWingman(s, commanderShip, index, officerList);
            
            logDeploymentInfo("僚机部署成功: 来源=" + source
                    + ", 方式=createFXDrone"
                    + ", 机师索引=" + index
                    + ", " + getShipDebugInfo(s)
                    + ", " + getLaunchIntegrationDebugInfo(s)
                    + ", 预期hullId=" + getHullIdFromVariantId(variantId)
                    + ", " + getPilotDebugInfo(officerList, index)
                    + ", " + getCommanderDebugInfo(commanderShip));
            
            return true;

        } catch (Exception e) {
            logDeploymentError("僚机部署异常: 来源=" + source
                    + ", 方式=createFXDrone"
                    + ", 机师索引=" + index
                    + ", 预期hullId=" + getHullIdFromVariantId(variantId)
                    + ", " + getPilotDebugInfo(officerList, index)
                    + ", " + getCommanderDebugInfo(commanderShip), e);
            return false;
        }
    }

    private static void waiveWingmanCosts(FleetMemberAPI member) {
        if (member == null) return;
        MutableShipStatsAPI stats = member.getStats();
        stats.getDynamic().getMod(Stats.DEPLOYMENT_POINTS_MOD).modifyMult("MociCombatSquad", 0f);
        stats.getSuppliesToRecover().modifyMult("MociCombatSquad", 0f);
        stats.getSuppliesPerMonth().modifyMult("MociCombatSquad", 0f);
    }

    /**
     * 设置僚机的基本属性
     */
    private void setupWingman(ShipAPI wingman, ShipAPI commander, int index, List<PersonAPI> officerList) {
        waiveWingmanCosts(wingman.getFleetMember());

        // 记录队长信息，用于撤退检查
        wingman.setCustomData(Moci_SquadRecallController.COMMANDER_KEY, commander);
        wingman.setCustomData(SQUAD_SIDE, commander.getOwner());
        // 记录部署序号，「编队集结」按它分配站位
        wingman.setCustomData(Moci_SquadRecallController.WINGMAN_INDEX_KEY, index);

        // 设置AI
        if (USE_CUSTOM_AI) {
            wingman.setShipAI(new Moci_CombatSquadAIV2(wingman, commander, (index == 0 ? 7 : 11)));
        } else if (wingman.getShipAI() != null && wingman.getShipAI().getConfig() != null) {
            applyWingmanAIConfig(wingman.getShipAI().getConfig());
        }

        // 原版会在重复 setCaptain 时卸下并重新应用技能，只补上生成时缺失的机师。
        if (officerList != null && index < officerList.size() && officerList.get(index) != null) {
            PersonAPI pilot = officerList.get(index);
            if (wingman.getCaptain() != pilot) wingman.setCaptain(pilot);
        }
        if (wingman.getCustomData().get(Moci_AIRestoreUtil.ORIGINAL_HULL_SIZE_KEY) == null) {
            wingman.setCustomData(Moci_AIRestoreUtil.ORIGINAL_HULL_SIZE_KEY, wingman.getHullSize());
        }
        wingman.setCustomData(Moci_AIRestoreUtil.COMBAT_HULL_SIZE_KEY, ShipAPI.HullSize.FIGHTER);
        // CombatSquad 僚机会被 fighter 化，但它们不是稳定的玩家换乘目标。
        // 某些舰队级规则在换乘瞬间会假定 FleetMember 一定存在，因此这里显式禁用 transfer command。
        wingman.setInvalidTransferCommandTarget(true);

        boolean launched = Moci_MSLaunchTravelDrive.launchImmediately(wingman);
        if (!launched) {
            wingman.setCustomData("Moci_CombatSquadLaunchMode", "launchImmediateFailed_noTravelDriveFallback");
            wingman.setCustomData("Moci_ImmediateLaunchUsed", false);
            if (wingman.getTravelDrive() != null) {
                wingman.turnOffTravelDrive();
            }
        } else {
            wingman.setCustomData("Moci_CombatSquadLaunchMode", "MSLaunchTravelDrive");
            wingman.setCustomData("Moci_ImmediateLaunchUsed", true);
        }

        wingman.setHullSize(ShipAPI.HullSize.FIGHTER);
        logDeploymentInfo("僚机整备接入检查: "
                + "hullId=" + getHullId(wingman)
                + ", variantId=" + getVariantId(wingman)
                + ", hasMobileSuits=" + CollisionAPI.isMobileSuit(wingman.getVariant())
                + ", hasLandingSequence=" + (wingman.getVariant() != null && wingman.getVariant().hasHullMod("Moci_LandingSequence"))
                + ", hasCombatSquad=" + (wingman.getVariant() != null && wingman.getVariant().hasHullMod("Moci_CombatSquad"))
                + ", ai=" + (wingman.getShipAI() != null ? wingman.getShipAI().getClass().getSimpleName() : "null")
                + ", hullSize=" + wingman.getHullSize()
                + ", isFighter=" + wingman.isFighter()
                + ", commander=" + getShipName(commander));
    }

    private ShipAIConfig createWingmanAIConfig() {
        ShipAIConfig aiConfig = new ShipAIConfig();
        applyWingmanAIConfig(aiConfig);
        return aiConfig;
    }

    private Vector2f getWingmanSpawnLocation(ShipAPI commanderShip, int index) {
        return Vector2f.add(commanderShip.getLocation(),
                (Vector2f) Misc.getUnitVectorAtDegreeAngle(
                        Misc.normalizeAngle(commanderShip.getFacing() - 90f + (index == 0 ? 7 : 11) * 30f))
                        .scale(Moci_CombatSquadAIV2.getEscortIdeal()),
                null);
    }

    private String getDeploymentMethodLabel() {
        return USE_FX_DRONE_DEPLOYMENT ? "createFXDrone" : "spawnFleetMember";
    }

    private int getCommanderDeploymentPoints(ShipAPI commanderShip) {
        if (commanderShip == null || commanderShip.getFleetMember() == null || commanderShip.getFleetMember().getHullSpec() == null) {
            return 0;
        }
        return (int) commanderShip.getFleetMember().getHullSpec().getSuppliesToRecover();
    }

    private void logDeploymentInfo(String message) {
        Global.getLogger(Moci_CombatSquadCombatPlugin.class).info(DEPLOYMENT_LOG_PREFIX + message);
    }

    private void logDeploymentWarn(String message) {
        Global.getLogger(Moci_CombatSquadCombatPlugin.class).warn(DEPLOYMENT_LOG_PREFIX + message);
    }

    private void logDeploymentError(String message, Throwable throwable) {
        Global.getLogger(Moci_CombatSquadCombatPlugin.class).error(DEPLOYMENT_LOG_PREFIX + message, throwable);
    }

    private String getCommanderDebugInfo(ShipAPI commanderShip) {
        return "队长舰船=" + getShipName(commanderShip)
                + ", 指挥官=" + getPersonName(commanderShip != null ? commanderShip.getCaptain() : null)
                + ", hullId=" + getHullId(commanderShip)
                + ", variantId=" + getVariantId(commanderShip);
    }

    private String getShipDebugInfo(ShipAPI ship) {
        return "hullId=" + getHullId(ship)
                + ", variantId=" + getVariantId(ship);
    }

    private String getLaunchIntegrationDebugInfo(ShipAPI ship) {
        if (ship == null) {
            return "起飞接入=unknown";
        }

        Object launchMode = ship.getCustomData().get("Moci_CombatSquadLaunchMode");
        Object immediateLaunchUsed = ship.getCustomData().get("Moci_ImmediateLaunchUsed");
        String systemId = ship.getHullSpec() != null ? ship.getHullSpec().getShipSystemId() : "null";
        return "起飞接入=" + safeValue(launchMode)
                + ", immediateLaunch=" + safeValue(immediateLaunchUsed)
                + ", systemId=" + safeValue(systemId);
    }

    private String getFleetMemberDebugInfo(FleetMemberAPI member) {
        return "舰船=" + getFleetMemberName(member)
                + ", hullId=" + getHullId(member)
                + ", variantId=" + getVariantId(member);
    }

    private String getPilotDebugInfo(List<PersonAPI> officerList, int index) {
        if (officerList == null || index < 0 || index >= officerList.size()) {
            return "机师=未分配(index=" + index + ")";
        }

        PersonAPI pilot = officerList.get(index);
        return "机师=" + getPersonName(pilot) + "(index=" + index + ")";
    }

    private String getShipName(ShipAPI ship) {
        if (ship == null) {
            return "unknown";
        }

        String name = ship.getName();
        return name != null && !name.trim().isEmpty() ? name : "unknown";
    }

    private String getFleetMemberName(FleetMemberAPI member) {
        if (member == null) {
            return "unknown";
        }

        String name = member.getShipName();
        return name != null && !name.trim().isEmpty() ? name : "unknown";
    }

    private String getPersonName(PersonAPI person) {
        if (person == null) {
            return "none";
        }

        String name = person.getNameString();
        if (name != null && !name.trim().isEmpty()) {
            return name;
        }

        return safeValue(person.getId());
    }

    private String getHullId(ShipAPI ship) {
        if (ship == null || ship.getHullSpec() == null) {
            return "unknown";
        }

        String hullId = ship.getHullSpec().getDParentHullId();
        if (hullId == null || hullId.isEmpty()) {
            hullId = ship.getHullSpec().getHullId();
        }
        return safeValue(hullId);
    }

    private String getHullId(FleetMemberAPI member) {
        if (member == null || member.getHullSpec() == null) {
            return "unknown";
        }

        String hullId = member.getHullSpec().getDParentHullId();
        if (hullId == null || hullId.isEmpty()) {
            hullId = member.getHullSpec().getHullId();
        }
        return safeValue(hullId);
    }

    private String getHullIdFromVariantId(String variantId) {
        if (variantId == null || variantId.trim().isEmpty()) {
            return "unknown";
        }

        try {
            ShipVariantAPI variant = Global.getSettings().getVariant(variantId);
            if (variant == null || variant.getHullSpec() == null) {
                return "unknown";
            }

            String hullId = variant.getHullSpec().getDParentHullId();
            if (hullId == null || hullId.isEmpty()) {
                hullId = variant.getHullSpec().getHullId();
            }
            return safeValue(hullId);
        } catch (Exception ex) {
            return "unknown";
        }
    }

    private String getVariantId(ShipAPI ship) {
        if (ship == null || ship.getVariant() == null) {
            return "unknown";
        }
        return safeValue(ship.getVariant().getHullVariantId());
    }

    private String getVariantId(FleetMemberAPI member) {
        if (member == null || member.getVariant() == null) {
            return "unknown";
        }
        return safeValue(member.getVariant().getHullVariantId());
    }

    private String safeValue(Object value) {
        if (value == null) {
            return "unknown";
        }

        String text = String.valueOf(value);
        return text != null && !text.trim().isEmpty() ? text : "unknown";
    }

    private void applyWingmanAIConfig(ShipAIConfig aiConfig) {
        if (aiConfig == null) {
            return;
        }

        aiConfig.alwaysStrafeOffensively = WINGMAN_ALWAYS_STRAFE_OFFENSIVELY;
        aiConfig.backingOffWhileNotVentingAllowed = WINGMAN_BACKING_OFF_WHILE_NOT_VENTING_ALLOWED;
        aiConfig.turnToFaceWithUndamagedArmor = WINGMAN_TURN_TO_FACE_WITH_UNDAMAGED_ARMOR;
        aiConfig.burnDriveIgnoreEnemies = WINGMAN_BURN_DRIVE_IGNORE_ENEMIES;
    }

    /** 强制撤退优先于接近和整备。已经弹射或正在出舱时，等机体可控再接管。 */
    private void manageFallbackLogic(float amount) {
        CombatEngineAPI engine = Global.getCombatEngine();
        for (ShipAPI ship : engine.getShips()) {
            Object owner = ship.getCustomData().get(Moci_SquadRecallController.COMMANDER_KEY);
            if (!(owner instanceof ShipAPI commander) || !ship.isAlive() || ship.isHulk()) continue;
            boolean commanderActive = commander.isAlive() && !commander.isHulk() && engine.isEntityInPlay(commander);
            // 原生残骸会改为中立阵营 100。失效后按最后一次有效编队阵营判断，不能对敌方僚机下令。
            Object previousSide = ship.getCustomData().get(SQUAD_SIDE);
            int side = commanderActive ? commander.getOwner()
                    : previousSide instanceof Integer last ? last : commander.getOriginalOwner();
            if (ship.getOwner() != side) {
                Moci_CombatSquadPilotIntegration.clearEffects(ship);
                if (Boolean.TRUE.equals(ship.getCustomData().get(RETREAT_OWNED))) {
                    ship.setRetreating(false, false);
                    ship.removeCustomData(RETREAT_OWNED);
                }
                ship.removeCustomData("Moci_RetreatModule");
                ship.removeCustomData("Moci_ForcedRetreat");
                continue;
            }
            if (commanderActive && !Integer.valueOf(side).equals(previousSide)) ship.setCustomData(SQUAD_SIDE, side);
            if (!ship.getCustomData().containsKey("Moci_AutoFireConfirmed")) {
                List<WeaponGroupAPI> groups = ship.getWeaponGroupsCopy();
                for (int i = 0; i < groups.size(); i++) {
                    if (!groups.get(i).isAutofiring()) ship.giveCommand(ShipCommand.TOGGLE_AUTOFIRE, null, i);
                }
                ship.setCustomData("Moci_AutoFireConfirmed", true);
            }
            boolean forced = Boolean.TRUE.equals(ship.getCustomData().get("Moci_ForcedRetreat"));
            if (!commanderActive) Moci_CombatSquadPilotIntegration.clearCommanderEffectsFor(ship);
            if (!forced && commanderActive && ship.getCurrentCR() >= Moci_CombatSquadV2.CR_RETREAT_THRESHOLD) continue;
            if (!forced) ship.setCustomData("Moci_ForcedRetreat", true);
            Moci_RefitSession session = Moci_RefitSession.get(ship);
            if (session != null) {
                session.advance();
                if (session.isActive()) continue;
            }
            if (Moci_LaunchLifecycle.isLaunching(ship) || ship.isLiftingOff() || ship.isLanding()) continue;
            if (!ship.isRetreating() && !ship.isDirectRetreat()) ship.setCustomData(RETREAT_OWNED, true);
            ship.setRetreating(true, ship.isDirectRetreat());
            if (USE_RETREAT_MODULE) {
                if (getRetreatModule(ship) == null) activateRetreatModule(ship, commander);
                Moci_RetreatModule module = getRetreatModule(ship);
                if (module != null) module.advance(amount);
            }
        }
    }

    /**
     * 为僚机激活撤退模块
     */
    private void activateRetreatModule(ShipAPI wingman, ShipAPI commander) {
        try {
            // 创建PID控制器（使用与Moci_CombatSquadAIV2相同的参数）
            // 参数：KpX(移动比例), KdX(移动微分), KpR(转向比例), KdR(转向微分)
            PIDController controller = new PIDController(2f, 2f, 6f, 0.5f);
            
            // 创建RetreatModule
            Moci_RetreatModule retreatModule = new Moci_RetreatModule(
                wingman, 
                commander,  // 可以传null，因为队长已经死亡
                controller,
                null  // mainAI可以传null，因为不需要切换回去
            );
            
            // 强制评估环境
            retreatModule.forceEvaluateCircumstance();
            
            // 存储到自定义数据
            wingman.setCustomData("Moci_RetreatModule", retreatModule);
            
            Global.getLogger(Moci_CombatSquadCombatPlugin.class).info(
                "为僚机 " + wingman.getName() + " 激活撤退模块"
            );
            
        } catch (Exception e) {
            Global.getLogger(Moci_CombatSquadCombatPlugin.class).error(
                "激活撤退模块失败: " + e.getMessage(), e
            );
        }
    }
    
    /**
     * 获取僚机的撤退模块
     */
    private Moci_RetreatModule getRetreatModule(ShipAPI wingman) {
        Object moduleObj = wingman.getCustomData().get("Moci_RetreatModule");
        if (moduleObj instanceof Moci_RetreatModule) {
            return (Moci_RetreatModule) moduleObj;
        }
        return null;
    }
}
