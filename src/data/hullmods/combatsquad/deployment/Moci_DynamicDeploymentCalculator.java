package data.hullmods.combatsquad.deployment;

import java.util.ArrayList;
import java.util.List;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import data.hullmods.combatsquad.Moci_CombatSquadConfigLoader;
import data.hullmods.combatsquad.Moci_CombatSquadV2;
import com.fs.starfarer.api.combat.ShipAPI;

/**
 * CombatSquad动态部署点计算器
 * 
 * 根据实际指派的僚机舰船类型和数量，动态计算母舰的部署点消耗倍数。
 * 系统设计为完全向后兼容，在无自定义僚机时回退到原有的固定惩罚机制。
 * 
 * 核心算法：
 * - 僚机贡献系数 = max(0.375, min(0.5, 僚机DP/母舰DP * 0.5))
 * - 总惩罚倍数 = 1.0 + sum(所有僚机贡献系数)
 * - 最小惩罚倍数 = 1.5 (兼容现有系统)
 * 
 * @author Moci
 * @version 1.0
 */
public class Moci_DynamicDeploymentCalculator {
    
    // 配置参数（从配置管理器获取）
    private static float getMinWingmanContribution() {
        return Moci_DynamicDeploymentConfig.getMinWingmanContribution();
    }
    
    private static float getMaxWingmanContribution() {
        return Moci_DynamicDeploymentConfig.getMaxWingmanContribution();
    }
    
    private static float getMinTotalMultiplier() {
        return Moci_DynamicDeploymentConfig.getMinTotalMultiplier();
    }
    
    private static float getFallbackMultiplier() {
        return Moci_DynamicDeploymentConfig.getFallbackMultiplier();
    }
    
    /**
     * 计算舰船的动态部署点消耗倍数
     * 
     * @param ship 目标舰船
     * @return 部署点消耗倍数
     */
    public static float calculateDeploymentMultiplier(ShipAPI ship) {
        return getCalculationDetails(ship).multiplier;
    }

    /** 战役和战斗共用同一份公式及逐槽计费。未自定义时沿用标准小队费用。 */
    public static float campaignMultiplier(FleetMemberAPI member) {
        if (!Moci_CombatSquadConfigLoader.hasSquadForHull(member.getHullSpec())) return 1f;
        if (!Moci_DynamicDeploymentConfig.isDynamicDeploymentEnabled() || member.getCaptain() == null) {
            return getFallbackMultiplier();
        }
        var hull = member.getHullSpec();
        var points = Moci_DeploymentInfoProvider.mixedPoints(member.getCaptain().getId(), hull);
        return calculate(Math.round(hull.getSuppliesToRecover()), points).multiplier;
    }

    public static CalculationDetails getCalculationDetails(ShipAPI ship) {
        int base = Moci_DeploymentInfoProvider.getShipBaseDeploymentPoints(ship);
        if (ship != null && !Moci_CombatSquadConfigLoader.hasSquadForHull(ship.getHullSpec())) {
            return new CalculationDetails(1f, List.of(), base, List.of());
        }
        if (!Moci_DynamicDeploymentConfig.isDynamicDeploymentEnabled() || !Moci_CombatSquadV2.usesCustomSquad(ship)) {
            return calculate(base, null);
        }
        CalculationDetails cached = Moci_DeploymentCalculationCache.getCachedDetails(ship);
        if (cached != null) return cached;
        List<Integer> points = Moci_DeploymentInfoProvider.mixedPoints(ship.getCaptain().getId(), ship.getHullSpec());
        CalculationDetails result = calculate(base, points);
        Moci_DeploymentCalculationCache.cacheResult(ship, result.multiplier, result);
        return result;
    }

    private static CalculationDetails calculate(int base, List<Integer> points) {
        if (points == null || points.isEmpty() || base <= 0) {
            return new CalculationDetails(getFallbackMultiplier(), List.of(), base, List.of());
        }
        List<Float> contributions = new ArrayList<>(points.size());
        float total = 1f;
        float scale = 0.5f / base;
        for (int dp : points) {
            float contribution = Math.max(getMinWingmanContribution(), Math.min(getMaxWingmanContribution(), dp * scale));
            contributions.add(contribution);
            total += contribution;
        }
        return new CalculationDetails(Math.max(total, getMinTotalMultiplier()), contributions, base, points);
    }

    /**
     * 计算详情数据类
     */
    public static class CalculationDetails {
        public final float multiplier;
        public final List<Float> wingmanContributions;
        public final int mothershipDP;
        public final List<Integer> wingmanDPs;
        
        public CalculationDetails(float multiplier, List<Float> wingmanContributions, 
                                int mothershipDP, List<Integer> wingmanDPs) {
            this.multiplier = multiplier;
            this.wingmanContributions = wingmanContributions != null ? wingmanContributions : new ArrayList<Float>();
            this.mothershipDP = mothershipDP;
            this.wingmanDPs = wingmanDPs != null ? wingmanDPs : new ArrayList<Integer>();
        }
        
        /**
         * 是否使用了动态计算
         */
        public boolean isDynamicCalculation() {
            return !wingmanContributions.isEmpty() && mothershipDP > 0;
        }
        
        /**
         * 获取总贡献系数
         */
        public float getTotalContribution() {
            float total = 0f;
            for (Float contribution : wingmanContributions) {
                if (contribution != null) {
                    total += contribution;
                }
            }
            return total;
        }
    }
}