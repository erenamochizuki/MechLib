package org.moci.mechlib.example.rx78;

import com.fs.starfarer.api.combat.BaseHullMod;
import data.hullmods.mobilesuit.Moci_MobileSuitsIDcard;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.ShipAIConfig;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.combat.ShipEngineControllerAPI.ShipEngineAPI;
import com.fs.starfarer.api.combat.ShipwideAIFlags;
import com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.graphics.SpriteAPI;
import com.fs.starfarer.api.impl.campaign.ids.Stats;
import org.magiclib.util.MagicIncompatibleHullmods;

import java.awt.Color;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 【机体调校】取自 Moci 的 adapter.Moci_MobileSuitsIDcard。
 * 公共身份 mechlib_mobile_suit 已经负责碰撞和整备，本船插只管数值、AI 和尾焰。
 * 复制时可从 builtInMods 拿掉本船插，保留公共身份。两处都推进起降会导致计时翻倍。
 */
public final class Rx78Tuning extends BaseHullMod {
    private static final float PROFILE_MULT = 0.1f; // 传感器信号乘数
    private static final float HEALTH_BONUS = 200f; // 引擎健康加成
    private static final float REPAIR_BONUS = 50f; // 维修效率加成
    private static final float OVERLOAD_BONUS = 50f; // 过载时间增加

    // 护卫舰特殊规则相关常量
    private static final float FRIGATE_CR_DECAY_MULT = 1.5f; // 战备衰减速率乘数
    private static final float FRIGATE_PD_DAMAGE_MULT = 1.5f; // 点防伤害乘数
    private static final float FRIGATE_NO_OFFICER_CR_PENALTY = 0.15f; // 无军官CR惩罚

    // 对导弹和战机的增伤
    private static final float ANTI_MISSILE_FIGHTER_DAMAGE_MULT = 1.5f; // 对导弹/战机50%增伤

    // AI行为控制开关
    private static final boolean ENABLE_AGGRESSIVE_AI = true; // 是否启用激进AI行为（不后退）
    private static final boolean ENABLE_MOBILE_SUIT_AI_CONFIG = true; // 是否启用默认AI参数覆写
    // 是否让AI更积极地通过横移维持火力，而不是优先拉开距离。
    private static final boolean MOBILE_SUIT_ALWAYS_STRAFE_OFFENSIVELY = false;
    // 是否允许AI在非散幅状态下主动后撤；设为true时会更像默认AI。
    private static final boolean MOBILE_SUIT_BACKING_OFF_WHILE_NOT_VENTING_ALLOWED = false;
    // 是否优先把未受损装甲面朝向敌人，适合装甲分布差异较大的船体。
    private static final boolean MOBILE_SUIT_TURN_TO_FACE_WITH_UNDAMAGED_ARMOR = false;
    // 冲锋类系统启动时是否更倾向忽略沿途威胁，直接执行突进。
    private static final boolean MOBILE_SUIT_BURN_DRIVE_IGNORE_ENEMIES = true;

    private static final String ENGINE_COLOR_KEY = "mechlib_rx78_engine_color";

    private static final float ENGINE_LENGTH_MULT = 3f; // 尾焰长度乘数
    private static final float ENGINE_WIDTH_MULT = 2.5f; // 尾焰宽度乘数
    private static final float GLOW_SIZE_MULT = 1.2f; // 光亮尺寸乘数
    private static final Set<String> UNAPPLICABLE = new HashSet<>();
    static {
        UNAPPLICABLE.add("converted_hangar");
        UNAPPLICABLE.add("pointdefenseai");
        UNAPPLICABLE.add("surveying_equipment");
    }

    private static final Map<HullSize, Float> SPEED_BONUSES = new HashMap<HullSize, Float>();
    static {
        SPEED_BONUSES.put(HullSize.FRIGATE, 50f);
        SPEED_BONUSES.put(HullSize.DESTROYER, 30f);
        SPEED_BONUSES.put(HullSize.CRUISER, 20f);
        SPEED_BONUSES.put(HullSize.CAPITAL_SHIP, 10f);
    }

    // 安全协议超驰部署点惩罚
    private static final float SAFETY_OVERRIDES_DP_PENALTY = 10f; // 部署点惩罚

    @Override
    public void applyEffectsAfterShipCreation(ShipAPI ship, String id) {
        // 本船插排在 mechlib_mobile_suit 之后，公共承伤监听器读取本舰倍率，同时传给实体盾。
        if (Moci_MobileSuitsIDcard.inheritsFrigateRules(ship))
            ship.setCustomData("mechlib_frigate_pd_damage_mult", FRIGATE_PD_DAMAGE_MULT);
        hideWeaponCovers(ship);
    }

    @Override
    public void applyEffectsBeforeShipCreation(HullSize hullSize, MutableShipStatsAPI stats, String id) {
        // 检查是否应该禁用所有功能
        if (stats.getVariant() == null) {
            return;
        }

        // 对战机/导弹的增伤属于进攻属性，不能在承伤监听器中修改被击中的机体。
        stats.getDamageToFighters().modifyMult(id, ANTI_MISSILE_FIGHTER_DAMAGE_MULT);
        stats.getDamageToMissiles().modifyMult(id, ANTI_MISSILE_FIGHTER_DAMAGE_MULT);

        stats.getEngineHealthBonus().modifyPercent(id, HEALTH_BONUS);

        stats.getSensorProfile().modifyMult(id, PROFILE_MULT);

        stats.getCombatEngineRepairTimeMult().modifyMult(id, 1f - REPAIR_BONUS * 0.01f);
        stats.getCombatWeaponRepairTimeMult().modifyMult(id, 1f - REPAIR_BONUS * 0.01f);

        stats.getOverloadTimeMod().modifyMult(id, 1f + OVERLOAD_BONUS * 0.01f);

        // 检查是否安装了安全协议超驰，如果安装了则增加部署点惩罚
        if (stats.getVariant().hasHullMod("safetyoverrides")) {
            stats.getDynamic().getMod(Stats.DEPLOYMENT_POINTS_MOD)
                .modifyFlat(id + "_safetyoverrides", SAFETY_OVERRIDES_DP_PENALTY);
        }

        // 检查并应用护卫舰特殊规则
        boolean applyFrigateRules = stats.getVariant().getHullSize() == HullSize.FRIGATE && !Moci_MobileSuitsIDcard.hasAdvancedFrigateHullmod(stats.getVariant());

        if (applyFrigateRules) {
            // 战备衰减速率提高50%
            stats.getCRLossPerSecondPercent().modifyMult(id + "_frigate", FRIGATE_CR_DECAY_MULT);

            // 检查军官状态，直接应用CR惩罚
            if (stats.getEntity() instanceof ShipAPI) {
                ShipAPI ship = (ShipAPI) stats.getEntity();
                if (ship.getCaptain() == null || ship.getCaptain().isDefault()) {
                    stats.getMaxCombatReadiness().modifyFlat(id + "_no_officer", -FRIGATE_NO_OFFICER_CR_PENALTY);
                }
            } else if (stats.getFleetMember() != null) {
                // 战役模式下检查舰队成员的军官
                if (stats.getFleetMember().getCaptain() == null || stats.getFleetMember().getCaptain().isDefault()) {
                    stats.getMaxCombatReadiness().modifyFlat(id + "_no_officer", -FRIGATE_NO_OFFICER_CR_PENALTY);
                }
            }
        }

        for (String hullmMod : UNAPPLICABLE) {
            if (stats.getVariant().hasHullMod(hullmMod)) {
                MagicIncompatibleHullmods.removeHullmodWithWarning(stats.getVariant(), hullmMod, spec.getId());
            }
        }
    }

    @Override
    public void advanceInCombat(ShipAPI ship, float amount) {
        if (!ship.isAlive() || ship.isHulk() || ship.getEngineController() == null)
            return;

        // 参考 CombatSquad 的默认AI配置逻辑，补充机动兵器的基础AI行为参数。
        // 这里只迁移 ShipAIConfig 这一层的通用参数，不迁移僚机专属的护航/撤退保底逻辑，
        // 避免普通机动兵器也被当成编队僚机去分配任务。
        applyMobileSuitAIConfig(ship);

        // 额外保留原本的激进行为：状态良好的机动兵器会更倾向于压上，不主动后退。
        // 但只要已经进入整备需求态，就必须给返航/整备链让路。
        if (ENABLE_AGGRESSIVE_AI && !isRefitPending(ship) && ship.getHullLevel() > 0.3f
                && !ship.getFluxTracker().isOverloadedOrVenting()) {
            CombatEngineAPI engine = Global.getCombatEngine();
            if (engine != null && !ship.isHulk() && engine.isEntityInPlay(ship)) {
                ShipwideAIFlags flags = ship.getAIFlags();
                if (flags != null) {
                    flags.setFlag(AIFlags.DO_NOT_BACK_OFF, 0.5f);
                }
            }
        } else {
            ShipwideAIFlags flags = ship.getAIFlags();
            if (flags != null) {
                flags.unsetFlag(AIFlags.DO_NOT_BACK_OFF);
            }
        }

        // 同步武器贴图与装甲损伤
        ship.syncWeaponDecalsWithArmorDamage();


        // 检查是否处于零幅能加速状态且没有安装安全协议
        if (ship.getFluxTracker().isEngineBoostActive() && !ship.getVariant().hasHullMod("safetyoverrides")) {
            // 编队可将护卫舰临时标为 FIGHTER；加成始终按原始舰体尺寸计算。
            ship.getMutableStats().getMaxSpeed().modifyFlat("mechlib_rx78_boost",
                    SPEED_BONUSES.getOrDefault(ship.getVariant().getHullSize(), 0f));
        } else {
            // 移除航速加成
            ship.getMutableStats().getMaxSpeed().unmodify("mechlib_rx78_boost");
        }

        // 每个实际喷口单独绑定渲染器。首次进入战斗时创建，避免每帧重复添加。
        if (!Moci_MobileSuitsIDcard.isEngineRenderSuppressed(ship)
                && ship.getCustomData().get("mechlib_rx78_engines") == null) {
            for (ShipEngineAPI engine : ship.getEngineController().getShipEngines()) {
                SpriteAPI glowSprite = Global.getSettings().getSprite("mechlib", "rx78_glow");
                SpriteAPI flameSprite = Global.getSettings().getSprite("mechlib", "rx78_outline");
                SpriteAPI cricleSprite = Global.getSettings().getSprite("mechlib", "rx78_smoke");

                Rx78Exhaust simulator = new Rx78Exhaust(
                        ship,
                        engine,
                        null,
                        glowSprite,
                        flameSprite,
                        cricleSprite);

                // 获取或创建舰船专用的引擎颜色
                Color engineColor = (Color) ship.getCustomData().get(ENGINE_COLOR_KEY);
                if (engineColor == null) {
                    engineColor = new Color(43, 149, 255, 210); // 默认引擎颜色
                    ship.setCustomData(ENGINE_COLOR_KEY, engineColor);
                }

                // 获取原始引擎颜色，如果有的话
                Color engineColorToUse = engineColor; // 默认使用预设颜色
                if (engine.getEngineColor() != null) {
                    // 使用原始引擎颜色，但保留我们自定义的透明度
                    engineColorToUse = new Color(
                            engine.getEngineColor().getRed(),
                            engine.getEngineColor().getGreen(),
                            engine.getEngineColor().getBlue(),
                            engineColor.getAlpha());
                }

                // 设置引擎颜色
                simulator.setColorOverride(engineColorToUse);
                // 设置尾焰尺寸参数
                simulator.setLengthMult(ENGINE_LENGTH_MULT);
                simulator.setWidthMult(ENGINE_WIDTH_MULT);
                simulator.setGlowSizeMult(GLOW_SIZE_MULT);

                Global.getCombatEngine().addLayeredRenderingPlugin(simulator);
            }
            ship.setCustomData("mechlib_rx78_engines", true);
        }
    }


    private void hideWeaponCovers(ShipAPI ship) {
        if (ship.getLargeHardpointCover() != null) ship.getLargeHardpointCover().setSize(0f, 0f);
        if (ship.getMediumHardpointCover() != null) ship.getMediumHardpointCover().setSize(0f, 0f);
        if (ship.getSmallHardpointCover() != null) ship.getSmallHardpointCover().setSize(0f, 0f);
        for (WeaponAPI weapon : ship.getAllWeapons()) {
            if (weapon == null || weapon.getSlot() == null) continue;
            if (weapon.getSlot().isTurret() || weapon.getSlot().isHardpoint()) weapon.ensureClonedSpec();
        }
    }

    /**
     * 将 CombatSquad 中验证过的默认AI参数覆写到机动兵器上。
     *
     * 这里作用的是“默认AI怎么思考”，适合做通用性格微调；
     * 而护航任务、自动撤退之类的编队行为依赖额外上下文，不在这里处理。
     */
    private void applyMobileSuitAIConfig(ShipAPI ship) {
        if (!ENABLE_MOBILE_SUIT_AI_CONFIG || ship == null || !ship.isAlive() || ship.isHulk()) {
            return;
        }
        // 没有默认ShipAI或配置对象时，说明当前舰船可能被玩家接管或使用了自定义AI，直接跳过。
        if (ship.getShipAI() == null || ship.getShipAI().getConfig() == null) {
            return;
        }

        ShipAIConfig aiConfig = ship.getShipAI().getConfig();
        if (isRefitPending(ship)) {
            aiConfig.alwaysStrafeOffensively = false;
            aiConfig.backingOffWhileNotVentingAllowed = true;
            aiConfig.turnToFaceWithUndamagedArmor = MOBILE_SUIT_TURN_TO_FACE_WITH_UNDAMAGED_ARMOR;
            aiConfig.burnDriveIgnoreEnemies = false;
            return;
        }
        aiConfig.alwaysStrafeOffensively = MOBILE_SUIT_ALWAYS_STRAFE_OFFENSIVELY;
        aiConfig.backingOffWhileNotVentingAllowed = MOBILE_SUIT_BACKING_OFF_WHILE_NOT_VENTING_ALLOWED;
        aiConfig.turnToFaceWithUndamagedArmor = MOBILE_SUIT_TURN_TO_FACE_WITH_UNDAMAGED_ARMOR;
        aiConfig.burnDriveIgnoreEnemies = MOBILE_SUIT_BURN_DRIVE_IGNORE_ENEMIES;
    }

    private boolean isRefitPending(ShipAPI ship) {
        if (ship == null || ship.getCustomData() == null) {
            return false;
        }
        if (ship.getCustomData().get("Moci_NeedsRefitReason") instanceof String) {
            return true;
        }
        if (ship.getCustomData().get("Moci_ReturnToCarrierModuleInstance") != null) {
            return true;
        }
        Object landingAIActive = ship.getCustomData().get("Moci_LandingAIActive");
        return landingAIActive instanceof Boolean && (Boolean) landingAIActive;
    }

}
