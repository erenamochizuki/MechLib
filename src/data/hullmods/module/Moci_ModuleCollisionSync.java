package data.hullmods.module;

import org.lwjgl.util.vector.Vector2f;
import org.moci.mechlib.core.ContentRegistry;

import data.hullmods.mobilesuit.Moci_MobileSuitsIDcard;
import com.fs.starfarer.api.combat.BaseHullMod;
import com.fs.starfarer.api.combat.CombatEntityAPI;
import com.fs.starfarer.api.combat.CollisionClass;
import data.scripts.combat.Moci_CollisionStateManager;
import com.fs.starfarer.api.combat.DamageAPI;
import com.fs.starfarer.api.combat.DamageType;
import com.fs.starfarer.api.combat.DamagingProjectileAPI;
import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.combat.listeners.DamageTakenModifier;
import com.fs.starfarer.api.impl.campaign.ids.Stats;
import data.scripts.util.Moci_TextLoader;

/**
 * Moci_ModuleCollisionSync - 模块碰撞同步器
 *
 * 专门用于同步模块舰船与母舰的碰撞类型，并提供模块保护功能
 * 解决模块在各种功能中需要单独处理碰撞同步的问题
 *
 * 核心功能：
 * - 自动检测当前舰船是否为模块
 * - 每帧实时同步母舰的碰撞类型到模块
 * - 提供模块脱离保护和殉爆伤害减免
 * - 安全的母舰状态验证
 *
 * 使用场景：
 * - 着陆AI系统中的碰撞切换
 * - 机动战士ID卡的碰撞修改
 * - 其他需要模块跟随母舰碰撞状态的功能
 *
 * 技术特点：
 * - 每帧直接同步，无延迟响应
 * - 完整的安全检查，防止空指针异常
 * - 自动识别模块身份，无需手动配置
 * - 集成殉爆和传感器保护功能
 */
public class Moci_ModuleCollisionSync extends BaseHullMod {
    private static final String TEXT_ID = "Moci_ModuleCollisionSync";
    public static float PROFILE_MULT = 0.1f; // 传感器信号乘数
    public static final float DAMAGE_MULT = 0f; // 无殉爆伤害

    // 数据键定义
    private static final String FRIGATE_RULES_KEY = "moci_module_frigate_rules_active";

    // 模块隐藏相关常量
    public static final String MODULE_HIDE_TIMER_KEY = "moci_module_hide_timer";
    public static final float MODULE_HIDE_DURATION = 1f; // 隐藏持续时间（秒）

    // 整备期间模块隐藏标记
    public static final String MODULE_REPAIRING_KEY = "moci_module_repairing";
    private static final String REPAIR_OWNER_KEY = "moci_module_repair_owner";
    public static final String MODULE_HIDE_ALPHA_KEY = "moci_module_hide_original_alpha";
    private static final String BEFORE_PARENT_NONE = "moci_module_before_parent_none";

    @Override
    public void applyEffectsBeforeShipCreation(HullSize hullSize, MutableShipStatsAPI stats, String id) {
        // 模块脱离几率增加100%
        stats.getDynamic().getStat(Stats.MODULE_DETACH_CHANCE_MULT).modifyFlat(id, 100f);
        // 殉爆伤害减免
        stats.getDynamic().getStat(Stats.EXPLOSION_DAMAGE_MULT).modifyMult(id, DAMAGE_MULT);
        // EMP伤害免疫
        stats.getEmpDamageTakenMult().modifyMult(id, 0f);
        // 传感器信号降低
        stats.getSensorProfile().modifyMult(id, PROFILE_MULT);
    }

    @Override
    public void applyEffectsAfterShipCreation(ShipAPI ship, String id) {
        refreshFrigateRules(ship, ship.getParentStation());

        // 添加殉爆伤害监听器
        if (!ship.hasListenerOfClass(ExplosionDamageListener.class)) {
            ship.addListener(new ExplosionDamageListener());
        }
    }

    private static boolean refreshFrigateRules(ShipAPI module, ShipAPI parent) {
        boolean inherits = isAttachedTo(module, parent) && Moci_MobileSuitsIDcard.inheritsFrigateRules(parent);
        if (inherits != Boolean.TRUE.equals(module.getCustomData().get(FRIGATE_RULES_KEY))) {
            if (inherits) module.setCustomData(FRIGATE_RULES_KEY, true);
            else module.removeCustomData(FRIGATE_RULES_KEY);
        }
        return inherits;
    }

    // 只从当前挂载的母舰取倍率，模块换挂或脱离时不沿用上一个母舰的数值。
    private static float inheritedPointDefenseMultiplier(ShipAPI module) {
        ShipAPI parent = module.getParentStation();
        return refreshFrigateRules(module, parent)
                ? Moci_MobileSuitsIDcard.getFrigatePointDefenseMultiplier(parent) : 1f;
    }

    public static boolean isAttachedTo(ShipAPI module, ShipAPI parent) {
        return parent != null && module != null && module.isStationModule()
                && module.getStationSlot() != null && module.getParentStation() == parent;
    }

    /** 父舰和模块回调共用同一份记录，防止先运行的一方覆盖模块原有碰撞。 */
    public static void syncAttachedCollision(ShipAPI module, CollisionClass inherited) {
        CollisionClass current = module.getCollisionClass();
        if (inherited == null) return;
        if (module.isPhased()) {
            if (current != CollisionClass.NONE) module.setCollisionClass(CollisionClass.NONE);
            return;
        }
        if (inherited != CollisionClass.NONE) {
            if (module.getCustomData().containsKey(BEFORE_PARENT_NONE)) module.removeCustomData(BEFORE_PARENT_NONE);
        } else if (current != null && current != CollisionClass.NONE) {
            module.setCustomData(BEFORE_PARENT_NONE, current);
        }
        if (current != inherited) module.setCollisionClass(inherited);
    }

    private static void releaseParentCollision(ShipAPI module) {
        Object previous = module.getCustomData().get(BEFORE_PARENT_NONE);
        if (!(previous instanceof CollisionClass collision)) return;
        module.removeCustomData(BEFORE_PARENT_NONE);
        if (module.getCollisionClass() != CollisionClass.NONE || module.isPhased()) return;
        var modifier = Moci_CollisionStateManager.getInstance().getCurrentModifier(module);
        module.setCollisionClass(modifier != null ? modifier.collisionClass : collision);
    }

    @Override
    public void advanceInCombat(ShipAPI ship, float amount) {
        // 基础安全检查
        if (ship == null || !ship.isAlive()) {
            return;
        }

        ShipAPI parentShip = ship.getParentStation();
        refreshFrigateRules(ship, parentShip);
        if (!isAttachedTo(ship, parentShip)) {
            // 只清理本控制器的隐藏状态。脱离脚本可能已经为独立机体指定了碰撞和透明度。
            if (ship.getCustomData().containsKey(MODULE_HIDE_TIMER_KEY)) ship.removeCustomData(MODULE_HIDE_TIMER_KEY);
            releaseParentCollision(ship);
            if (Boolean.TRUE.equals(ship.getCustomData().get(MODULE_REPAIRING_KEY))) {
                if (ship.isLanding()) ship.abortLanding();
                endRepairingHiding(ship);
            }
            restoreHiddenAlpha(ship);
            return;
        }
        if (!parentShip.isAlive() || parentShip.getHitpoints() <= 0f) {
            if (ship.isAlive() && ship.getHitpoints() > 0f) {
                ship.setHitpoints(0f);
            }
            return;
        }

        // 每帧直接同步碰撞类型：将模块的碰撞类型设置为与母舰相同
        syncAttachedCollision(ship, parentShip.getCollisionClass());

        // 处理模块隐藏逻辑
        handleModuleHiding(ship, amount);
    }

    /**
     * 处理模块隐藏逻辑
     * 支持两种模式：
     * 1. 定时隐藏（MODULE_HIDE_TIMER_KEY）- 用于短时间隐藏（如第一次起飞）
     * 2. 整备隐藏（MODULE_REPAIRING_KEY）- 用于整备期间持续隐藏
     *
     * 技术说明：
     * - 使用 setExtraAlphaMult() 而不是 setAlphaMult()
     * - 因为着陆/起飞动画会覆盖 alphaMult 的值
     * - extraAlphaMult 在动画计算之后应用，不会被覆盖
     *
     * @param ship 模块舰船
     * @param amount 时间增量
     */
    private void handleModuleHiding(ShipAPI ship, float amount) {
        boolean shouldHide = false;

        // 检查是否在整备中（优先级更高）
        Object repairingObj = ship.getCustomData().get(MODULE_REPAIRING_KEY);
        if (repairingObj instanceof Boolean && (Boolean) repairingObj) {
            shouldHide = true;
        }

        // 检查是否有定时隐藏
        Object timerObj = ship.getCustomData().get(MODULE_HIDE_TIMER_KEY);
        if (timerObj instanceof Float) {
            float timer = (Float) timerObj;

            if (timer > 0f) {
                shouldHide = true;

                // 更新计时器
                timer -= amount;
                ship.setCustomData(MODULE_HIDE_TIMER_KEY, timer);

                // 如果计时器结束，清除标记
                if (timer <= 0f) {
                    ship.removeCustomData(MODULE_HIDE_TIMER_KEY);
                }
            }
        }

        // 应用隐藏状态
        // 使用 setExtraAlphaMult 而不是 setAlphaMult，避免被着陆动画覆盖
        if (shouldHide) {
            if (!ship.getCustomData().containsKey(MODULE_HIDE_ALPHA_KEY)) {
                ship.setCustomData(MODULE_HIDE_ALPHA_KEY, ship.getExtraAlphaMult());
            }
            ship.setExtraAlphaMult(0f);
        } else {
            restoreHiddenAlpha(ship);
        }
    }

    private static void restoreHiddenAlpha(ShipAPI ship) {
        Object originalAlpha = ship.getCustomData().get(MODULE_HIDE_ALPHA_KEY);
        if (originalAlpha instanceof Number value) {
            if (ship.getExtraAlphaMult() == 0f) ship.setExtraAlphaMult(value.floatValue());
            ship.removeCustomData(MODULE_HIDE_ALPHA_KEY);
        }
    }

    /**
     * 启动模块隐藏（定时模式）
     * 由Moci_MSLaunchTravelDrive调用，用于短时间隐藏
     *
     * @param ship 模块舰船
     */
    public static void startModuleHiding(ShipAPI ship) {
        if (ship != null && isAttachedTo(ship, ship.getParentStation())
                        && ContentRegistry.profile(ship.getParentStation()).collisionImmunity()) {
            ship.setCustomData(MODULE_HIDE_TIMER_KEY, MODULE_HIDE_DURATION);
        }
    }

    /**
     * 开始整备期间的模块隐藏
     * 由Moci_LandingAI调用，在整备期间持续隐藏
     *
     * @param ship 模块舰船
     */
    public static void startRepairingHiding(ShipAPI ship) {
        if (ship != null) startRepairingHiding(ship, ship.getParentStation());
    }

    public static void startRepairingHiding(ShipAPI ship, Object owner) {
        if (ship != null && isAttachedTo(ship, ship.getParentStation())
                        && ContentRegistry.profile(ship.getParentStation()).collisionImmunity()) {
            ship.setCustomData(MODULE_REPAIRING_KEY, true);
            ship.setCustomData(REPAIR_OWNER_KEY, owner);
        }
    }

    /** 即使同一帧挂到了另一艘船上，旧会话也不能取消新会话的隐藏。 */
    public static boolean ownsRepairHiding(ShipAPI ship, Object owner) {
        return ship.getCustomData().get(REPAIR_OWNER_KEY) == owner
                && Boolean.TRUE.equals(ship.getCustomData().get(MODULE_REPAIRING_KEY));
    }

    /**
     * 结束整备期间的模块隐藏
     * 由Moci_LandingAI调用，起飞完成后恢复显示
     *
     * @param ship 模块舰船
     */
    public static void endRepairingHiding(ShipAPI ship) {
        if (ship == null) return;
        ship.removeCustomData(MODULE_REPAIRING_KEY);
        ship.removeCustomData(REPAIR_OWNER_KEY);
    }

    public static class ExplosionDamageListener implements DamageTakenModifier {
        private void markParentAndSiblingModulesAsAlreadyHit(ShipAPI ship, DamagingProjectileAPI explosion) {
            ShipAPI parentShip = ship.getParentStation();
            if (!isAttachedTo(ship, parentShip)) return;

            explosion.addDamagedAlready(parentShip);
            for (ShipAPI module : parentShip.getChildModulesCopy()) {
                if (module == ship || !isAttachedTo(module, parentShip)) {
                    continue;
                }
                explosion.addDamagedAlready(module);
            }
        }

        @Override
        public String modifyDamageTaken(Object param, CombatEntityAPI target, DamageAPI damage, Vector2f point,
                boolean shieldHit) {
            if (target instanceof ShipAPI) {
                ShipAPI ship = (ShipAPI) target;
                DamagingProjectileAPI projectile = param instanceof DamagingProjectileAPI
                        ? (DamagingProjectileAPI) param
                        : null;
                boolean areaExplosion = projectile != null && projectile.getExplosionSpecIfExplosion() != null;

                if (areaExplosion) {
                    markParentAndSiblingModulesAsAlreadyHit(ship, projectile);
                }

                if (Moci_MobileSuitsIDcard.isShipExplosion(param, damage) && ContentRegistry.profile(ship.getParentStation()).explosionImmunity()) {
                    damage.getModifier().modifyMult(getClass().getName(), 0f);
                    return getClass().getName();
                }
                float pdMult = inheritedPointDefenseMultiplier(ship);
                if (pdMult != 1f && Moci_MobileSuitsIDcard.isPointDefenseHit(param)) {
                    damage.getModifier().modifyMult(getClass().getName() + "_pd", pdMult);
                    return Moci_TextLoader.getText(TEXT_ID, "combat.pd_attack_inherited", "模块受到点防攻击(继承母舰护卫舰规则)");
                }

                // 处理碰撞伤害 - 动能伤害且param为null才是碰撞伤害
                // 但是需要确保目标是模块舰船才应用此效果
                if (param == null && damage.getType() == DamageType.KINETIC && isAttachedTo(ship, ship.getParentStation())
                        && ContentRegistry.profile(ship.getParentStation()).collisionImmunity()) {
                    // 碰撞伤害减免
                    damage.getModifier().modifyMult(this.getClass().getName() + "_collision", 0f);
                }
            }
            return null;
        }
    }

    @Override
    public String getDescriptionParam(int index, HullSize hullSize, ShipAPI ship) {
        if (index == 4 && ship != null) {
            ShipAPI parent = ship.getParentStation();
            float mult = isAttachedTo(ship, parent) && Moci_MobileSuitsIDcard.inheritsFrigateRules(parent)
                    ? Moci_MobileSuitsIDcard.getFrigatePointDefenseMultiplier(parent) : 1f;
            return Math.round((mult - 1f) * 100f) + "%";
        }
        return getDescriptionParam(index, hullSize);
    }

    @Override
    public String getDescriptionParam(int index, HullSize hullSize) {
        switch (index) {
            case 0:
                return Moci_TextLoader.getText(TEXT_ID, "description.param_module", "模块");
            case 1:
                return Moci_TextLoader.getText(TEXT_ID, "description.param_parent", "母舰");
            case 2:
                return Moci_TextLoader.getText(TEXT_ID, "description.param_collision_type", "碰撞类型");
            case 3:
                return "" + (int) Math.round((1f - PROFILE_MULT) * 100f) + "%"; // 信号降低
            case 4:
                return "0%"; // 没有母舰上下文时不假设有点防增伤
            default:
                return null;
        }
    }

    @Override
    public boolean isApplicableToShip(ShipAPI ship) {
        // 只对模块舰船生效
        return ship != null && ship.isStationModule();
    }

    @Override
    public String getUnapplicableReason(ShipAPI ship) {
        if (ship == null) {
            return Moci_TextLoader.getText(TEXT_ID, "description.unapplicable_invalid_ship", "舰船无效");
        }
        if (!ship.isStationModule()) {
            return Moci_TextLoader.getText(TEXT_ID, "description.unapplicable_module_only", "此船插只能安装在模块舰船上");
        }
        return null;
    }
}
