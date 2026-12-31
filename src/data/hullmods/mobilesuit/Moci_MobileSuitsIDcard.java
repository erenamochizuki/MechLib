package data.hullmods.mobilesuit;

import com.fs.starfarer.api.Global;
import org.moci.mechlib.core.ContentRegistry;
import com.fs.starfarer.api.combat.BeamAPI;
import com.fs.starfarer.api.combat.CollisionClass;
import com.fs.starfarer.api.combat.CombatEntityAPI;
import com.fs.starfarer.api.combat.DamageAPI;
import com.fs.starfarer.api.combat.DamageType;
import com.fs.starfarer.api.combat.DamagingProjectileAPI;
import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.combat.listeners.DamageTakenModifier;
import com.fs.starfarer.api.impl.hullmods.BaseLogisticsHullMod;
import com.fs.starfarer.api.loading.DamagingExplosionSpec;
import data.hullmods.carrier.Moci_LandingSequence;
import data.hullmods.module.Moci_ModuleCollisionSync;
import data.scripts.combat.Moci_CollisionStateManager;
import data.scripts.util.Moci_TextLoader;
import data.shipsystems.scripts.travel.Moci_MSLaunchTravelDrive;
import org.lwjgl.util.vector.Vector2f;
import org.moci.mechlib.api.CollisionAPI;

/**
 * mechlib_mobile_suit 的通用实现，也是旧系统使用的身份查询入口。
 * 碰撞和保护按原始舰体尺寸判定，作战小队临时将机体标为战机不改变这些规则。
 */
public class Moci_MobileSuitsIDcard extends BaseLogisticsHullMod {
	// 碰撞状态管理
	private static final String COLLISION_MODIFIER_ID = "Moci_MobileSuitsIDcard";
	private static final int COLLISION_PRIORITY = 100; // 机动兵器ID卡的碰撞优先级（低于精神感应系统的200）
	private static final String DISABLED_COLLISION_MODIFIER_ID = COLLISION_MODIFIER_ID + "_disabled";
	private static final int DISABLED_COLLISION_PRIORITY = 250; // 失能时覆盖战机碰撞，但让位于起降和整备
	private static final Moci_CollisionStateManager collisionManager = Moci_CollisionStateManager.getInstance();

	// 免疫开关
	public static boolean ENABLE_COLLISION_IMMUNITY = true; // 碰撞伤害免疫开关
	public static boolean ENABLE_EXPLOSION_IMMUNITY = true; // 殉爆伤害免疫开关
	public static boolean ENABLE_COLLISION_DEBUG_LOG = false; // 记录异常碰撞诊断日志

	public static final String ENGINE_RENDER_SUPPRESSED_KEY = "moci_ms_idcard_engine_render_suppressed";
	private static final String FRIGATE_RULES_KEY = "moci_frigate_rules_active";
	private static final String COLLISION_ONLY_KEY = "moci_collision_only_active";
	private static final String PD_MULT_KEY = "mechlib_frigate_pd_damage_mult";

	/** 兼容整备策略和机炮塔等既有调用。 */
	public static boolean hasAdvancedFrigateHullmod(ShipVariantAPI variant) {
		return CollisionAPI.hasAdvancedFrigateHullmod(variant);
	}

	public static boolean isEngineRenderSuppressed(ShipAPI ship) {
		return ship != null && Boolean.TRUE.equals(ship.getCustomData().get(ENGINE_RENDER_SUPPRESSED_KEY));
	}

	protected static HullSize getOriginalHullSize(MutableShipStatsAPI stats) {
		if (stats == null || stats.getVariant() == null) {
			return null;
		}
		return stats.getVariant().getHullSize();
	}

	protected static boolean shouldDisableAllEffects(MutableShipStatsAPI stats) {
		ShipVariantAPI variant = stats == null ? null : stats.getVariant();
		return variant == null || variant.getHullSize() == HullSize.FIGHTER
				|| variant.hasHullMod("strikeCraft") || variant.hasHullMod("armaa_strikeCraftFrig");
	}

	protected static boolean shouldApplyFrigateRules(MutableShipStatsAPI stats) {
		return getOriginalHullSize(stats) == HullSize.FRIGATE && !hasAdvancedFrigateHullmod(stats.getVariant());
	}

	/** 模块可能先于母舰初始化，不能只依赖母舰创建后的标记。 */
	public static boolean inheritsFrigateRules(ShipAPI parent) {
		return parent != null && CollisionAPI.isMobileSuit(parent.getVariant())
				&& !shouldDisableAllEffects(parent.getMutableStats()) && shouldApplyFrigateRules(parent.getMutableStats());
	}

	/** 通用身份不附带点防弱点。派生类在创建时提供母舰与挂载模块共用的倍率。 */
	protected float frigatePointDefenseMultiplier() {
		return 1f;
	}

	public static float getFrigatePointDefenseMultiplier(ShipAPI parent) {
		Object value = parent == null ? null : parent.getCustomData().get(PD_MULT_KEY);
		return value instanceof Number mult ? mult.floatValue() : 1f;
	}

	// 旧调用方可能直接构造脚本而跳过 init。只在这种情况下使用创建回调传入的 ID。
	private String directHullmodId;

	private boolean isSecondaryIdentity(ShipAPI ship) {
		String identity = spec == null ? directHullmodId : spec.getId();
		if (identity == null) return false;
		String primary = CollisionAPI.getPrimaryMobileSuitHullmod(ship.getVariant());
		return primary != null && !primary.equals(identity);
	}

	@Override
	public void applyEffectsAfterShipCreation(ShipAPI ship, String id) {
		if (spec == null) directHullmodId = id;
		if (ship == null || isSecondaryIdentity(ship) || shouldDisableAllEffects(ship.getMutableStats())) return;

		org.moci.mechlib.api.MechActionAPI.installIfTagged(ship);
		collisionManager.initializeDefaultCollision(ship);
		// 舰级列表只决定碰撞。派生身份原有的护卫舰点防与战备规则保持独立。
		ShipVariantAPI variant = ship.getMutableStats().getVariant();
		boolean advanced = hasAdvancedFrigateHullmod(variant);
		boolean light = variant.getHullSize() == HullSize.FRIGATE && !advanced;
		if (light) ship.setCustomData(PD_MULT_KEY, frigatePointDefenseMultiplier());
		if (!advanced && ContentRegistry.allowsFighterCollision(variant.getHullSpec(), variant.getHullSize())) {
			ship.setCustomData(light ? FRIGATE_RULES_KEY : COLLISION_ONLY_KEY, true);
			// 起飞或整备的临时修改结束后应立即回落到战机碰撞。
			collisionManager.setDefaultCollision(ship, CollisionClass.FIGHTER);
		}
		if (!ship.hasListenerOfClass(ExplosionDamageListener.class)) {
			ship.addListener(new ExplosionDamageListener());
		}
	}

	@Override
	public void advanceInCombat(ShipAPI ship, float amount) {
		if (ship == null || isSecondaryIdentity(ship)) return;
		if (!ship.isAlive() || ship.isHulk() || ship.getHitpoints() <= 0f) {
			maintainMobileSuitCollision(ship);
			killChildModules(ship);
			return;
		}

		// 检查是否应该禁用所有功能
		if (shouldDisableAllEffects(ship.getMutableStats())) {
			return;
		}

		// 将旧的 LandingSequence 机制并入机动兵器本体能力。
		// 为了兼容现有 variant，如果仍然挂着独立的 LandingSequence 船插，
		// 就继续让旧船插负责，避免同一帧重复跑两次逻辑。
		if (ContentRegistry.profile(ship).landing() && (ship.getVariant() == null || !ship.getVariant().hasHullMod("Moci_LandingSequence"))) {
			Moci_LandingSequence.advanceLandingLogic(ship, amount);
		}

		maintainMobileSuitCollision(ship);
		// 母舰侧同步，避免模块同步器先执行时留下 1 帧的错误碰撞类型。
		synchronizeModuleCollision(ship);

		advanceIdentityEffects(ship, amount);
	}

	/** 共用逻辑完成后，仅存活且未被排除的机体进入派生类效果。 */
	protected void advanceIdentityEffects(ShipAPI ship, float amount) {}

	/** 轻型机动兵器失能时恢复舰船碰撞，恢复作战能力后重新使用战机碰撞。 */
	private void maintainMobileSuitCollision(ShipAPI ship) {
		if (!Boolean.TRUE.equals(ship.getCustomData().get(FRIGATE_RULES_KEY))
				&& !Boolean.TRUE.equals(ship.getCustomData().get(COLLISION_ONLY_KEY))) {
			return;
		}

		boolean disabled = !ship.isAlive() || ship.isHulk() || ship.getHitpoints() <= 0f
				|| (ship.getFluxTracker() != null && ship.getFluxTracker().isOverloaded())
				|| (ship.getEngineController() != null && ship.getEngineController().isFlamedOut());
		CollisionClass previousCollision = ship.getCollisionClass();
		boolean preserveCollision = ship.isPhased() || previousCollision == CollisionClass.NONE;
		boolean launching = ship.getCustomData().containsKey(Moci_MSLaunchTravelDrive.LAUNCH_TIMER_KEY);
		boolean hasDisabledModifier = collisionManager.getCollisionModifier(ship, DISABLED_COLLISION_MODIFIER_ID) != null;

		if ((!disabled || launching) && hasDisabledModifier) {
			collisionManager.removeCollisionModifier(ship, DISABLED_COLLISION_MODIFIER_ID);
		}
		// 独立起飞流程使用 150 优先级，低于失能状态；显式让出起飞窗口。
		if (launching) {
			return;
		}

		Moci_CollisionStateManager.CollisionModifier currentModifier = collisionManager.getCurrentModifier(ship);
		// 受管理器保护的无碰撞状态下仍可登记失能修改器；整备/飞行装甲结束后，
		// 管理器便能立即回落到 SHIP，而不必等下一帧。外部无碰撞及相位状态不覆盖。
		boolean protectedByManager = currentModifier != null
				&& currentModifier.priority > DISABLED_COLLISION_PRIORITY
				&& currentModifier.collisionClass == previousCollision;
		if (preserveCollision && !protectedByManager) {
			return;
		}
		if (disabled) {
			if (!hasDisabledModifier || (ship.getCollisionClass() != CollisionClass.SHIP
					&& (currentModifier == null || currentModifier.priority <= DISABLED_COLLISION_PRIORITY))) {
				collisionManager.setCollisionModifier(ship, DISABLED_COLLISION_MODIFIER_ID,
						DISABLED_COLLISION_PRIORITY, CollisionClass.SHIP);
			}
		} else if (ship.getCollisionClass() != CollisionClass.FIGHTER
				&& (currentModifier == null || currentModifier.priority <= COLLISION_PRIORITY)) {
			collisionManager.setCollisionModifier(ship, COLLISION_MODIFIER_ID, COLLISION_PRIORITY, CollisionClass.FIGHTER);
		}
	}

	private void synchronizeModuleCollision(ShipAPI ship) {
		var modules = ship.getChildModulesCopy();
		if (modules == null || modules.isEmpty()) return;
		CollisionClass parentCollision = ship.getCollisionClass();
		if (parentCollision == null) {
			return;
		}

		for (ShipAPI module : modules) {
			if (!Moci_ModuleCollisionSync.isAttachedTo(module, ship) || !module.isAlive()) {
				continue;
			}
			if (module.getVariant() == null || !module.getVariant().hasHullMod(CollisionAPI.MODULE_SYNC_ID)) {
				continue;
			}
			Moci_ModuleCollisionSync.syncAttachedCollision(module, parentCollision);
		}
	}

	private void killChildModules(ShipAPI ship) {
		if (ship == null) {
			return;
		}
		for (ShipAPI module : ship.getChildModulesCopy()) {
			if (Moci_ModuleCollisionSync.isAttachedTo(module, ship) && module.isAlive()) {
				module.setHitpoints(0f);
			}
		}
	}

	/** 0.98a 的原生殉爆没有武器和弹体 ID，核心半径是来源船体的碰撞半径。 */
	public static boolean isShipExplosion(Object param, DamageAPI damage) {
		if (!(param instanceof DamagingProjectileAPI projectile) || damage.getType() != DamageType.HIGH_EXPLOSIVE
				|| projectile.getWeapon() != null || projectile.getProjectileSpecId() != null) return false;
		DamagingExplosionSpec spec = projectile.getExplosionSpecIfExplosion();
		ShipAPI source = projectile.getSource();
		return spec != null && source != null && (!source.isAlive() || source.isHulk())
				&& spec.getCollisionClass() == CollisionClass.HITS_SHIPS_AND_ASTEROIDS
				&& Math.abs(spec.getCoreRadius() - source.getCollisionRadius()) < 0.01f
				&& Math.abs(spec.getRadius() - DamagingExplosionSpec.getShipExplosionRadius(source)) < 0.01f;
	}

	public static boolean isPointDefenseHit(Object param) {
		WeaponAPI weapon;
		ShipAPI source;
		if (param instanceof DamagingProjectileAPI projectile) {
			weapon = projectile.getWeapon();
			source = projectile.getSource();
		} else if (param instanceof BeamAPI beam) {
			weapon = beam.getWeapon();
			source = beam.getSource();
		} else return false;
		return (weapon != null && weapon.hasAIHint(WeaponAPI.AIHints.PD))
				|| (source != null && source.getCaptain() != null
				&& source.getCaptain().getStats().getSkillLevel("point_defense") > 0f);
	}

	public static class ExplosionDamageListener implements DamageTakenModifier {
		@Override
		public String modifyDamageTaken(Object param, CombatEntityAPI target, DamageAPI damage, Vector2f point,
				boolean shieldHit) {
			if (!(target instanceof ShipAPI targetShip) || shouldDisableAllEffects(targetShip.getMutableStats())) {
				return null;
			}

			if (ENABLE_EXPLOSION_IMMUNITY && isShipExplosion(param, damage) && ContentRegistry.profile(targetShip).explosionImmunity()) {
				damage.getModifier().modifyMult(getClass().getName() + "_explosion", 0f);
				return Moci_TextLoader.getText(COLLISION_MODIFIER_ID, "combat.explosion_immunity", "机动兵器免疫殉爆");
			}
			float pdMult = getFrigatePointDefenseMultiplier(targetShip);
			if (pdMult != 1f && isPointDefenseHit(param)) {
				damage.getModifier().modifyMult(getClass().getName() + "_pd", pdMult);
				return Moci_TextLoader.getText(COLLISION_MODIFIER_ID, "combat.frigate_pd_damage", "护卫舰受到点防攻击");
			}
			if (ENABLE_COLLISION_IMMUNITY && param == null && damage.getType() == DamageType.KINETIC && ContentRegistry.profile(targetShip).collisionImmunity()) {
				if (ENABLE_COLLISION_DEBUG_LOG) logCollisionEvent(targetShip, damage, point, shieldHit);
				damage.getModifier().modifyMult(getClass().getName() + "_collision", 0f);
				return Moci_TextLoader.getText(COLLISION_MODIFIER_ID, "combat.collision_immunity", "机动兵器免疫碰撞");
			}
			return null;
		}

		private void logCollisionEvent(ShipAPI targetShip, DamageAPI damage, Vector2f point, boolean shieldHit) {
			if (!ENABLE_COLLISION_DEBUG_LOG || targetShip == null) {
				return;
			}

			Moci_CollisionStateManager manager = Moci_CollisionStateManager.getInstance();
			Moci_CollisionStateManager.CollisionModifier modifier = manager.getCurrentModifier(targetShip);
			Object launchTimer = targetShip.getCustomData().get(Moci_MSLaunchTravelDrive.LAUNCH_TIMER_KEY);
			Object landingActive = targetShip.getCustomData().get("Moci_LandingAIActive");

			String modifierInfo = modifier != null
					? modifier.modifierId + "/" + modifier.priority + "/" + modifier.collisionClass
					: "none";
			String commanderInfo = targetShip.getCustomData().get("Moci_WingmanCommander") != null ? "yes" : "no";
			Object launchMode = targetShip.getCustomData().get("Moci_CombatSquadLaunchMode");
			Object immediateLaunchUsed = targetShip.getCustomData().get("Moci_ImmediateLaunchUsed");

			Global.getLogger(Moci_MobileSuitsIDcard.class).info(
					"[MOCI_COLLISION_DEBUG] ship=" + targetShip.getName()
							+ ", id=" + targetShip.getId()
							+ ", hull=" + (targetShip.getHullSpec() != null ? targetShip.getHullSpec().getHullId() : "null")
							+ ", variant=" + (targetShip.getVariant() != null ? targetShip.getVariant().getHullVariantId() : "null")
							+ ", damage=" + damage.getDamage()
							+ ", point=" + point
							+ ", shieldHit=" + shieldHit
							+ ", collision=" + targetShip.getCollisionClass()
							+ ", defaultCollision=" + manager.getDefaultCollision(targetShip)
							+ ", currentModifier=" + modifierInfo
							+ ", hullSize=" + targetShip.getHullSize()
							+ ", isFighter=" + targetShip.isFighter()
							+ ", isLanding=" + targetShip.isLanding()
							+ ", isFinishedLanding=" + targetShip.isFinishedLanding()
							+ ", isPhased=" + targetShip.isPhased()
							+ ", travelDriveActive=" + (targetShip.getTravelDrive() != null && targetShip.getTravelDrive().isActive())
							+ ", launchTimer=" + launchTimer
							+ ", landingAIActive=" + landingActive
							+ ", wingmanCommander=" + commanderInfo
							+ ", launchMode=" + launchMode
							+ ", immediateLaunchUsed=" + immediateLaunchUsed
							+ ", velocity=" + targetShip.getVelocity());
		}
	}

}
