package data.hullmods.combatsquad.deployment;

import data.hullmods.combatsquad.Moci_CombatSquadOfficierManager;
import data.hullmods.combatsquad.Moci_CustomWingmanManager;
import data.hullmods.combatsquad.Moci_CombatSquadV2;

import java.util.ArrayList;
import java.util.List;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.fleet.FleetMemberType;

import data.hullmods.combatsquad.Moci_CombatSquadOfficierManager.SquadMember;

/**
 * CombatSquad部署点信息提供器
 * 
 * 统一管理从各种来源获取部署点信息的逻辑，包括：
 * 1. 自定义僚机舰船的部署点信息
 * 2. 默认配置的部署点信息
 * 3. 母舰的基础部署点信息
 * 
 * @author Moci
 * @version 1.0
 */
public class Moci_DeploymentInfoProvider {
    
    // 从配置管理器获取默认值
    private static int getDefaultWingmanDP() {
        return Moci_DynamicDeploymentConfig.getDefaultWingmanDP();
    }
    
    private static int getDefaultMothershipDP() {
        return Moci_DynamicDeploymentConfig.getDefaultMothershipDP();
    }
    
    /**
     * 获取自定义僚机的部署点列表
     * 
     * @param commanderId 指挥官ID
     * @return 部署点列表，如果无自定义配置则返回null
     */
    public static List<Integer> getCustomWingmanDeploymentPoints(String commanderId) {
        if (commanderId == null || Global.getSector() == null || Global.getSector().getPlayerFleet() == null) return null;
        for (FleetMemberAPI member : Global.getSector().getPlayerFleet().getFleetData().getMembersListCopy()) {
            if (member.getCaptain() != null && commanderId.equals(member.getCaptain().getId())) {
                return mixedPoints(commanderId, member.getHullSpec());
            }
        }
        return null;
    }

    static List<Integer> mixedPoints(String commanderId, com.fs.starfarer.api.combat.ShipHullSpecAPI hull) {
        String id = hull.getDParentHullId() == null ? hull.getHullId() : hull.getDParentHullId();
        List<SquadMember> defaults = Moci_CombatSquadOfficierManager.getSquadConfigFromFile(id);
        List<Integer> points = null;
        for (int i = 0; i < defaults.size(); i++) {
            var custom = Moci_CustomWingmanManager.getCustomWingmanShip(commanderId, i);
            if (custom == null) continue;
            if (points == null) points = new ArrayList<>(java.util.Collections.nCopies(defaults.size(), null));
            points.set(i, resolveCustomDeploymentPoints(custom));
        }
        if (points == null) return null;
        for (int i = 0; i < defaults.size(); i++) {
            if (points.get(i) == null) points.set(i, getDeploymentPointsFromVariant(defaults.get(i).variantId));
        }
        return points;
    }

    /**
     * 获取默认配置的僚机部署点列表
     * 
     * @param hullId 船体ID
     * @return 部署点列表
     */
    public static List<Integer> getDefaultWingmanDeploymentPoints(String hullId) {
        if (hullId == null || hullId.isEmpty()) {
            return new ArrayList<>();
        }
        
        try {
            List<Integer> deploymentPoints = new ArrayList<>();
            List<SquadMember> config = Moci_CombatSquadOfficierManager.getSquadConfigFromFile(hullId);
            
            if (config != null) {
                for (SquadMember member : config) {
                    if (member != null && member.variantId != null) {
                        // 从变体ID获取部署点信息
                        int dp = getDeploymentPointsFromVariant(member.variantId);
                        
                        // 根据数量添加多个相同的部署点
                        for (int i = 0; i < member.count; i++) {
                            deploymentPoints.add(dp);
                        }
                    }
                }
            }
            
            return deploymentPoints;
            
        } catch (Exception e) {
            Global.getLogger(Moci_DeploymentInfoProvider.class)
                  .error("获取默认僚机部署点失败 [hullId=" + hullId + "]: " + e.getMessage(), e);
            return new ArrayList<>();
        }
    }
    
    /**
     * 从变体ID获取部署点信息
     * 
     * @param variantId 变体ID
     * @return 部署点数量
     */
    private static int getDeploymentPointsFromVariant(String variantId) {
        if (variantId == null || variantId.isEmpty()) {
            return getDefaultWingmanDP();
        }
        
        try {
            ShipVariantAPI variant = Global.getSettings().getVariant(variantId);
            int dp = getDeploymentPointsFromVariant(variant);
            if (dp > 0) {
                return dp;
            }
            if (variant != null && variant.getHullSpec() != null) {
                float suppliesToRecover = variant.getHullSpec().getSuppliesToRecover();
                return Math.max(1, (int)Math.round(suppliesToRecover));
            }
        } catch (Exception e) {
            Global.getLogger(Moci_DeploymentInfoProvider.class)
                  .warn("从变体获取部署点失败 [" + variantId + "]: " + e.getMessage());
        }
        
        return getDefaultWingmanDP(); // 默认值
    }

    private static int getDeploymentPointsFromVariant(ShipVariantAPI variant) {
        if (variant == null) {
            return -1;
        }

        try {
            FleetMemberAPI member = Global.getFactory().createFleetMember(FleetMemberType.SHIP, variant);
            if (member != null) {
                return Math.max(1, (int)Math.round(member.getDeploymentPointsCost()));
            }
        } catch (Exception e) {
            Global.getLogger(Moci_DeploymentInfoProvider.class)
                  .warn("通过 FleetMember 计算部署点失败: " + e.getMessage());
        }

        return -1;
    }

    private static int resolveCustomDeploymentPoints(Moci_CustomWingmanManager.CustomWingmanShip customShip) {
        if (customShip == null) {
            return getDefaultWingmanDP();
        }

        int dp = getDeploymentPointsFromVariant(customShip.variantConfig);
        if (dp > 0) {
            return dp;
        }

        return Math.max(1, customShip.deploymentPoints);
    }
    
    /**
     * 获取舰船的基础部署点
     * 
     * @param ship 目标舰船
     * @return 基础部署点数量
     */
    public static int getShipBaseDeploymentPoints(ShipAPI ship) {
        return ship == null || ship.getHullSpec() == null ? getDefaultMothershipDP()
                : Math.max(1, Math.round(ship.getHullSpec().getSuppliesToRecover()));
    }

    /**
     * 验证部署点数据的合理性
     * 
     * @param deploymentPoints 部署点数量
     * @return 是否合理
     */
    public static boolean isValidDeploymentPoints(int deploymentPoints) {
        // 使用配置管理器的验证方法
        return Moci_DynamicDeploymentConfig.isValidDeploymentPoints(deploymentPoints);
    }
    
    /**
     * 获取调试信息
     * 
     * @param ship 目标舰船
     * @return 调试信息字符串
     */
    public static String getDebugInfo(ShipAPI ship) {
        if (ship == null) {
            return "Ship is null";
        }
        
        StringBuilder debug = new StringBuilder();
        debug.append("Ship: ").append(ship.getHullSpec().getHullId()).append("\n");
        debug.append("Base DP: ").append(getShipBaseDeploymentPoints(ship)).append("\n");
        
        // 自定义僚机信息
        if (Moci_CombatSquadV2.usesCustomSquad(ship)) {
            String commanderId = ship.getCaptain().getId();
            List<Integer> customDPs = getCustomWingmanDeploymentPoints(commanderId);
            if (customDPs != null) {
                debug.append("Custom Wingman DPs: ").append(customDPs).append("\n");
            }
        }
        
        // 默认配置信息
        String hullId = ship.getHullSpec().getDParentHullId();
        if (hullId == null) {
            hullId = ship.getHullSpec().getHullId();
        }
        List<Integer> defaultDPs = getDefaultWingmanDeploymentPoints(hullId);
        debug.append("Default Wingman DPs: ").append(defaultDPs).append("\n");
        
        return debug.toString();
    }
}
