package data.hullmods.combatsquad;

import java.awt.Color;
import org.moci.mechlib.core.ContentRegistry;
import org.moci.mechlib.core.HullIds;
import java.util.HashMap;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Set;
import com.fs.starfarer.api.combat.BaseEveryFrameCombatPlugin;
import com.fs.starfarer.api.input.InputEventAPI;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.BaseHullMod;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.impl.campaign.ids.Stats;
import com.fs.starfarer.api.ui.Alignment;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.IntervalUtil;
import com.fs.starfarer.api.util.Misc;
import data.scripts.util.Moci_TextLoader;

/**
 * 队长机 - Captain Machine
 * 基础效果：提高舰船10%的幅能容量、5%的散幅能力、5%的命令点回复速度、5%的伤害减免
 * 支援效果：周围1500范围内每艘同型或指定支援舰提供额外加成，最多5艘。
 * - 散幅能力: 5% + 4%×5 = 25%
 * - 伤害减免: 1 - 95% × (1 - 4% × 5) = 24%
 * - 命令点回复: 5% + 4%×5 = 25%
 */
public class Moci_CaptainMachine extends BaseHullMod {
    public static float DEPLOYMENT_COST_MULT = 1.25f; // 部署点消耗倍数

	public static float BASE_FLUX_CAPACITY_BONUS = 10f; // 基础幅能容量加成
	public static float BASE_FLUX_DISSIPATION_BONUS = 5f; // 基础散幅能力加成
	public static float FLUX_DISSIPATION_BONUS_PER_SHIP = 4f; // 每艘同级舰的散幅加成
	public static float MAX_FLUX_DISSIPATION_BONUS = 25f; // 最大散幅能力加成（减半）
	public static float MAX_DEFENSE_BONUS = 25f; // 最大防御加成（减半）
	public static float BONUS_PER_SHIP = 5f; // 每艘同级舰的加成（减半）
	public static int MAX_SUPPORTING_SHIPS = 5; // 最大支援舰船数量（改为4）
	
	// 命令点回复相关
	public static float BASE_COMMAND_POINT_RECOVERY_BONUS = 0.05f; // 基础命令点回复加成(5%)
	public static float COMMAND_POINT_BONUS_PER_SHIP = 0.04f; // 每艘同级舰的命令点回复加成(4%)
	public static float MAX_COMMAND_POINT_RECOVERY_BONUS = 0.25f; // 最大命令点回复加成(25%)
	
	// 防御相关
	public static float BASE_DEFENSE_BONUS = 5f; // 基础防御加成
	public static float DEFENSE_BONUS_PER_SHIP = 4f; // 每艘同级舰的防御加成
	
	public static float EFFECT_RANGE = 1500f; // 效果范围
	
	// 硬幅能耗散相关
	public static float BASE_HARD_FLUX_DISSIPATION = 0f; // 基础硬幅能耗散加成
	public static float HARD_FLUX_DISSIPATION_PER_SHIP = 4f; // 每艘同级舰的硬幅能耗散加成(4%)
	public static float MAX_HARD_FLUX_DISSIPATION = 20f; // 最大硬幅能耗散加成(20%)
	
	public static Object STATUS_KEY = new Object();
	public static Object STATUS_KEY_EFFECTS = new Object();
	public static Object STATUS_KEY_WINGMAN = new Object(); // 僚机状态键
	
	public String getDescriptionParam(int index, HullSize hullSize) {
		if (index == 0) return "" + (int)Math.round(BASE_FLUX_CAPACITY_BONUS) + "%";
		if (index == 1) return "" + (int)Math.round(BASE_FLUX_DISSIPATION_BONUS) + "%";
		if (index == 2) return "" + (int)Math.round(BASE_COMMAND_POINT_RECOVERY_BONUS * 100) + "%";
		if (index == 3) return "" + (int)Math.round(BASE_DEFENSE_BONUS) + "%";
		if (index == 4) return "" + (int)Math.round(EFFECT_RANGE);
		if (index == 5) return "" + (int)Math.round(MAX_FLUX_DISSIPATION_BONUS) + "%";
		if (index == 6) return defenseText(MAX_SUPPORTING_SHIPS) + "%";
		if (index == 7) return "" + (int)Math.round(MAX_COMMAND_POINT_RECOVERY_BONUS * 100) + "%";
		if (index == 8) return "" + (int)Math.round(COMMAND_POINT_BONUS_PER_SHIP * 100) + "%";
		if (index == 9) return "" + MAX_SUPPORTING_SHIPS;
		if (index == 10) return "" + (int)Math.round(HARD_FLUX_DISSIPATION_PER_SHIP) + "%";
		if (index == 11) return "" + (int)Math.round(MAX_HARD_FLUX_DISSIPATION) + "%";
		return null;
	}
    
	// 基础和协同减伤分别作用于承伤倍率，表格和战斗状态均显示实际减伤。
	private static float defensePerShip() {
		return (1f - BASE_DEFENSE_BONUS * 0.01f) * DEFENSE_BONUS_PER_SHIP;
	}

	private static String defenseText(int count) {
		return percentNumber(BASE_DEFENSE_BONUS + count * defensePerShip());
	}

	private static String percentNumber(float value) {
		int tenths = Math.round(value * 10f);
		return tenths % 10 == 0 ? Integer.toString(tenths / 10) : Float.toString(tenths / 10f);
	}

    @Override
    public int getDisplaySortOrder() {
        return 300;
    }

	@Override
	public void applyEffectsBeforeShipCreation(HullSize hullSize, MutableShipStatsAPI stats, String id) {
        // 增加部署点消耗作为副作用
        stats.getDynamic().getMod("deployment_points_mod").modifyMult(id, DEPLOYMENT_COST_MULT);
		// 基础效果：幅能容量和散幅能力提升
		stats.getFluxCapacity().modifyPercent(id, BASE_FLUX_CAPACITY_BONUS);
		stats.getFluxDissipation().modifyPercent(id, BASE_FLUX_DISSIPATION_BONUS);
		
		// 基础命令点回复速度提升
		stats.getDynamic().getMod(Stats.COMMAND_POINT_RATE_FLAT).modifyFlat(id, BASE_COMMAND_POINT_RECOVERY_BONUS);
		
		// 基础防御加成
		stats.getShieldDamageTakenMult().modifyMult(id + "_base", 1f - BASE_DEFENSE_BONUS / 100f);
		stats.getArmorDamageTakenMult().modifyMult(id + "_base", 1f - BASE_DEFENSE_BONUS / 100f);
		stats.getHullDamageTakenMult().modifyMult(id + "_base", 1f - BASE_DEFENSE_BONUS / 100f);
		stats.getEmpDamageTakenMult().modifyMult(id + "_base", 1f - BASE_DEFENSE_BONUS / 100f);
	}

	public static String CM_DATA_KEY = "moci_captain_machine_data_key";
	public static class CaptainMachineData {
		IntervalUtil interval = new IntervalUtil(0.9f, 1.1f);
		int supportingShips = 0;
		float bonusMagnitude = 0f;
		private final List<ShipAPI> candidates = new ArrayList<>();
		private Moci_CaptainMachine effect;
		private boolean initialized;
	}

	/**
	 * 获取舰船的基础船体ID（处理皮肤舰船）
	 */
	private String getBaseHullId(ShipAPI ship) {
		String baseHullId = HullIds.baseId(ship.getHullSpec());
		
		// 如果有baseHullId，优先使用baseHullId
		if (baseHullId != null && !baseHullId.isEmpty()) {
			return baseHullId;
		}
		
		String hullId = HullIds.undamagedId(ship.getHullSpec());
		// 处理_Hull后缀（队长机通常带这个后缀）
		if (hullId.endsWith("_Hull")) {
			return hullId.substring(0, hullId.length() - 5); // 移除"_Hull"
		}
		
		// 处理其他常见的队长机后缀
		if (hullId.endsWith("_leader")) {
			return hullId.substring(0, hullId.length() - 7); // 移除"_leader"
		}
		
		if (hullId.endsWith("_captain")) {
			return hullId.substring(0, hullId.length() - 8); // 移除"_captain"
		}
		
		return hullId;
	}

	/**
	 * 检查两艘舰船是否为同级舰（包含特殊规则）
	 */
	private boolean isSameClass(ShipAPI ship1, ShipAPI ship2) {
		if (ship1 == ship2) return false; // 不包括自己
		
		String baseHull1 = getBaseHullId(ship1);
		String baseHull2 = getBaseHullId(ship2);
		
		// 首先检查基础同级舰逻辑
		if (baseHull1.equals(baseHull2)) {
			return true;
		}
		
		// 检查特殊同级舰规则 - ship1是否可以把ship2当作同级舰
		return ContentRegistry.supports(baseHull1, baseHull2);
	}

	public void applyCMEffect(ShipAPI ship, int supportingShips) {
		String id = "captain_machine_bonus" + ship.getId();
		MutableShipStatsAPI stats = ship.getMutableStats();
		
		// 计算支援舰船数量（不超过最大值）
		int actualSupporting = Math.min(supportingShips, MAX_SUPPORTING_SHIPS);
		
		// 应用额外的支援效果（不包括基础效果，基础效果已在applyEffectsBeforeShipCreation中应用）
		if (supportingShips > 0) {
			// 额外散幅能力加成
			float extraFluxDissipation = actualSupporting * FLUX_DISSIPATION_BONUS_PER_SHIP;
			stats.getFluxDissipation().modifyPercent(id + "_extra", extraFluxDissipation);
			
			// 额外防御加成
			float extraDefenseBonus = actualSupporting * DEFENSE_BONUS_PER_SHIP;
			stats.getShieldDamageTakenMult().modifyMult(id + "_shield", 1f - extraDefenseBonus / 100f);
			stats.getArmorDamageTakenMult().modifyMult(id + "_armor", 1f - extraDefenseBonus / 100f);
			stats.getHullDamageTakenMult().modifyMult(id + "_hull", 1f - extraDefenseBonus / 100f);
			stats.getEmpDamageTakenMult().modifyMult(id + "_emp", 1f - extraDefenseBonus / 100f);
			
			// 额外命令点回复加成
			float extraCommandPointRecovery = actualSupporting * COMMAND_POINT_BONUS_PER_SHIP;
			stats.getDynamic().getMod(Stats.COMMAND_POINT_RATE_FLAT).modifyFlat(id + "_extra_cp", extraCommandPointRecovery);
			
			// 硬幅能耗散加成
			float hardFluxDissipation = actualSupporting * HARD_FLUX_DISSIPATION_PER_SHIP / 100f;
			stats.getHardFluxDissipationFraction().modifyFlat(id + "_hard_flux", hardFluxDissipation);
		} else {
			// 清除额外效果
			stats.getFluxDissipation().unmodify(id + "_extra");
			stats.getShieldDamageTakenMult().unmodify(id + "_shield");
			stats.getArmorDamageTakenMult().unmodify(id + "_armor");
			stats.getHullDamageTakenMult().unmodify(id + "_hull");
			stats.getEmpDamageTakenMult().unmodify(id + "_emp");
			stats.getDynamic().getMod(Stats.COMMAND_POINT_RATE_FLAT).unmodify(id + "_extra_cp");
			stats.getHardFluxDissipationFraction().unmodify(id + "_hard_flux");
		}
	}

	/**
	 * 为僚机应用队长机的光环效果
	 * 僚机在队长机周围时获得机动性+30%、速度+30%的增益
	 */
	public void applyWingmanBonus(ShipAPI wingman, ShipAPI captain) {
		boolean inRange = inRange(wingman, captain);
		setWingmanBonus(wingman, inRange);
		if (inRange && wingman == Global.getCombatEngine().getPlayerShip()) showWingmanStatus();
	}

	private static boolean inRange(ShipAPI wingman, ShipAPI captain) {
		return Misc.getDistanceSq(wingman.getLocation(), captain.getLocation()) < EFFECT_RANGE * EFFECT_RANGE;
	}

	private static void setWingmanBonus(ShipAPI wingman, boolean enabled) {
		String id = "captain_machine_wingman_bonus" + wingman.getId();
		MutableShipStatsAPI stats = wingman.getMutableStats();
		if (enabled) {
			stats.getMaxSpeed().modifyPercent(id, 30f);
			stats.getAcceleration().modifyPercent(id, 30f);
			stats.getDeceleration().modifyPercent(id, 30f);
			stats.getTurnAcceleration().modifyPercent(id, 30f);
			stats.getMaxTurnRate().modifyPercent(id, 30f);
		} else {
			stats.getMaxSpeed().unmodify(id);
			stats.getAcceleration().unmodify(id);
			stats.getDeceleration().unmodify(id);
			stats.getTurnAcceleration().unmodify(id);
			stats.getMaxTurnRate().unmodify(id);
		}
	}

	private static void showWingmanStatus() {
		String icon = Global.getSettings().getSpriteName("ui", "icon_tactical_escort_package");
		String title = Moci_TextLoader.getText("Moci_CaptainMachine", "status.wingman_title");
		String effects = Moci_TextLoader.getText("Moci_CaptainMachine", "status.wingman_effects");
		Global.getCombatEngine().maintainStatusForPlayerShip(STATUS_KEY_WINGMAN, icon, title, effects, false);
	}

	private static final String MANAGER_KEY = "mechlib.captain.aura";

	private boolean enabledOn(ShipAPI ship) {
		if (spec == null) return true;
		var variant = ship.getVariant();
		return variant != null && variant.hasHullMod(spec.getId())
				&& !variant.getSuppressedMods().contains(spec.getId());
	}

	@Override
	public void advanceInCombat(ShipAPI ship, float amount) {
		super.advanceInCombat(ship, amount);
		if (amount <= 0f || !ship.isAlive()) return;
		CombatEngineAPI engine = Global.getCombatEngine();
		if (engine == null || engine.isPaused()) return;
		AuraManager manager = (AuraManager) engine.getCustomData().get(MANAGER_KEY);
		if (manager == null) {
			manager = new AuraManager(engine);
			engine.getCustomData().put(MANAGER_KEY, manager);
			engine.addPlugin(manager);
		}
		manager.register(ship, this);
	}

	// 每场战斗共用一个管理器。队长死亡或直接离场后，清理不依赖它的船插再收到回调。
	private static final class AuraManager extends BaseEveryFrameCombatPlugin {
		private final CombatEngineAPI engine;
		private final Map<ShipAPI, CaptainMachineData> captains = new IdentityHashMap<>();
		private Set<ShipAPI> active = Collections.newSetFromMap(new IdentityHashMap<>());
		private Set<ShipAPI> covered = Collections.newSetFromMap(new IdentityHashMap<>());

		AuraManager(CombatEngineAPI engine) {
			this.engine = engine;
		}

		void register(ShipAPI ship, Moci_CaptainMachine effect) {
			if (captains.containsKey(ship)) return;
			CaptainMachineData data = new CaptainMachineData();
			data.effect = effect;
			captains.put(ship, data);
			engine.getCustomData().put(CM_DATA_KEY + "_" + ship.getId(), data);
		}

		private boolean present(ShipAPI ship) {
			return ship.isAlive() && !ship.isHulk() && engine.isEntityInPlay(ship);
		}

		private void refresh(ShipAPI captain, CaptainMachineData data) {
			// 用原有的查询余量预取即将进入范围的同型或指定支援舰。实际生效仍严格小于 1500。
			data.candidates.clear();
			float width = 2f * (EFFECT_RANGE + captain.getCollisionRadius() + 300f);
			Iterator<Object> it = engine.getShipGrid().getCheckIterator(captain.getLocation(), width, width);
			while (it.hasNext()) {
				if (it.next() instanceof ShipAPI other && other.getOwner() == captain.getOwner()
						&& other.isAlive() && data.effect.isSameClass(captain, other)) {
					data.candidates.add(other);
				}
			}
		}

		@Override
		public void advance(float amount, List<InputEventAPI> events) {
			if (amount <= 0f || engine.isPaused()) return;
			ShipAPI player = engine.getPlayerShip();
			Iterator<ShipAPI> it = captains.keySet().iterator();
			while (it.hasNext()) {
				ShipAPI captain = it.next();
				CaptainMachineData data = captains.get(captain);
				if (!present(captain) || !data.effect.enabledOn(captain)) {
					if (data.supportingShips > 0) data.effect.applyCMEffect(captain, 0);
					engine.getCustomData().remove(CM_DATA_KEY + "_" + captain.getId(), data);
					it.remove();
					continue;
				}

				data.interval.advance(amount * 4f);
				if (!data.initialized || data.interval.intervalElapsed()) refresh(captain, data);
				int count = 0;
				for (int i = 0; i < data.candidates.size(); i++) {
					ShipAPI other = data.candidates.get(i);
					if (other.getOwner() == captain.getOwner() && present(other) && inRange(other, captain)) {
						if (covered.add(other) && !active.contains(other)) {
							data.effect.applyWingmanBonus(other, captain);
						}
						count++;
					}
				}
				// 队长自身的协同按各自支援数计算，只有僚机的机动加成在全场取并集。
				if (!data.initialized || data.supportingShips != count) {
					data.effect.applyCMEffect(captain, count);
					data.supportingShips = count;
					data.bonusMagnitude = Math.min((float) count / MAX_SUPPORTING_SHIPS, 1f);
					data.initialized = true;
				}
				if (captain == player) showCaptainStatus(data);
			}

			for (ShipAPI ship : active) if (!covered.contains(ship)) setWingmanBonus(ship, false);
			if (covered.contains(player) && active.contains(player)) showWingmanStatus();
			Set<ShipAPI> old = active;
			active = covered;
			covered = old;
			covered.clear();
			if (captains.isEmpty()) {
				engine.getCustomData().remove(MANAGER_KEY, this);
				engine.removePlugin(this);
			}
		}
	}

	private static void showCaptainStatus(CaptainMachineData data) {
		String icon = Global.getSettings().getSpriteName("ui", "icon_tactical_escort_package");
		String hullmodId = "Moci_CaptainMachine";

		if (data.supportingShips > 0) {
			// 计算具体的加成数值
			int actualSupporting = Math.min(data.supportingShips, MAX_SUPPORTING_SHIPS);
			int fluxBonus = (int)(BASE_FLUX_DISSIPATION_BONUS + actualSupporting * FLUX_DISSIPATION_BONUS_PER_SHIP);
			int cpBonus = Math.round((BASE_COMMAND_POINT_RECOVERY_BONUS + actualSupporting * COMMAND_POINT_BONUS_PER_SHIP) * 100f);
			int hardFluxBonus = (int)(actualSupporting * HARD_FLUX_DISSIPATION_PER_SHIP);

			// 准备替换映射
			Map<String, String> statusReplacements = new HashMap<>();
			statusReplacements.put("count", String.valueOf(data.supportingShips));
			statusReplacements.put("max", String.valueOf(MAX_SUPPORTING_SHIPS));
			statusReplacements.put("flux", String.valueOf(fluxBonus));
			statusReplacements.put("defense", defenseText(actualSupporting));
			statusReplacements.put("cp", String.valueOf(cpBonus));
			statusReplacements.put("hard_flux", String.valueOf(hardFluxBonus));

			// 第一条状态：支援舰船数量
			String title = Moci_TextLoader.getText(hullmodId, "status.captain_title");
			String supportText = Moci_TextLoader.getTextWithReplacements(hullmodId, "status.captain_support", statusReplacements);
			Global.getCombatEngine().maintainStatusForPlayerShip(
					STATUS_KEY, icon, title, supportText, false);

			// 第二条状态：具体效果
			String synergyTitle = Moci_TextLoader.getText(hullmodId, "status.synergy_title");
			String effectsText = Moci_TextLoader.getTextWithReplacements(hullmodId, "status.synergy_effects", statusReplacements);
			Global.getCombatEngine().maintainStatusForPlayerShip(
					STATUS_KEY_EFFECTS, icon, synergyTitle, effectsText, false);
		} else {
			String title = Moci_TextLoader.getText(hullmodId, "status.captain_title");
			String noSupport = Moci_TextLoader.getText(hullmodId, "status.captain_no_support");
			Global.getCombatEngine().maintainStatusForPlayerShip(
					STATUS_KEY, icon, title, noSupport, true);
		}
	}

	@Override
	public boolean shouldAddDescriptionToTooltip(HullSize hullSize, ShipAPI ship, boolean isForModSpec) {
		return false;
	}

	@Override
	public void addPostDescriptionSection(TooltipMakerAPI tooltip, HullSize hullSize, ShipAPI ship, float width, boolean isForModSpec) {
		float pad = 3f;
		float opad = 10f;
		Color hl = Misc.getHighlightColor();
		Color good = Misc.getPositiveHighlightColor();
		Color bad = Misc.getNegativeHighlightColor();

		int dpCost = (int) Math.round((DEPLOYMENT_COST_MULT - 1f) * 100f);
		int fluxCap = (int) Math.round(BASE_FLUX_CAPACITY_BONUS);
		int range = (int) Math.round(EFFECT_RANGE);

		int baseFlux = (int) Math.round(BASE_FLUX_DISSIPATION_BONUS);
		int perFlux = (int) Math.round(FLUX_DISSIPATION_BONUS_PER_SHIP);
		int maxFlux = (int) Math.round(MAX_FLUX_DISSIPATION_BONUS);

		int baseCp = (int) Math.round(BASE_COMMAND_POINT_RECOVERY_BONUS * 100f);
		int perCp = (int) Math.round(COMMAND_POINT_BONUS_PER_SHIP * 100f);
		int maxCp = (int) Math.round(MAX_COMMAND_POINT_RECOVERY_BONUS * 100f);

		int baseHard = (int) Math.round(BASE_HARD_FLUX_DISSIPATION);
		int perHard = (int) Math.round(HARD_FLUX_DISSIPATION_PER_SHIP);
		int maxHard = (int) Math.round(MAX_HARD_FLUX_DISSIPATION);

		tooltip.addPara("这台机动兵器是一台队长机，借由加装的通信电台，可以指挥一支同型小队协同作战。", pad);
		tooltip.addPara("幅能容量提高 %s ，部署点消耗增加 %s 。",
				opad, new Color[]{good, bad}, fluxCap + "%", dpCost + "%");

		tooltip.addSectionHeading("编队协同", Alignment.MID, opad);
		tooltip.addPara("%s 在 %s 范围内，每有 %s 艘同型或指定支援型号的友舰，本舰获得额外加成，最多计入 %s 艘。",
				pad, new Color[]{hl, hl, hl, hl},
				"#", String.valueOf(range), "1", String.valueOf(MAX_SUPPORTING_SHIPS));

		boolean hasFaction = Global.getSector() != null && Global.getSector().getPlayerFaction() != null;
		Color baseColor = hasFaction ? Misc.getBasePlayerColor() : new Color(70, 200, 255);
		Color darkColor = hasFaction ? Misc.getDarkPlayerColor() : new Color(31, 94, 112);
		Color brightColor = hasFaction ? Misc.getBrightPlayerColor() : new Color(170, 222, 255);

		tooltip.beginTable(baseColor, darkColor, brightColor, 20f,
				"加成属性", width * 0.34f,
				"基础", width * 0.20f,
				"每艘友舰", width * 0.23f,
				"满编总计", width * 0.23f);
		tooltip.addRow(Alignment.MID, hl, "幅能耗散",
				Alignment.MID, good, "+" + baseFlux + "%",
				Alignment.MID, good, "+" + perFlux + "%",
				Alignment.MID, good, "+" + maxFlux + "%");
		tooltip.addRow(Alignment.MID, hl, "伤害减免",
				Alignment.MID, good, "+" + defenseText(0) + "%",
				Alignment.MID, good, "+" + percentNumber(defensePerShip()) + "%",
				Alignment.MID, good, "+" + defenseText(MAX_SUPPORTING_SHIPS) + "%");
		tooltip.addRow(Alignment.MID, hl, "命令点回复",
				Alignment.MID, good, "+" + baseCp + "%",
				Alignment.MID, good, "+" + perCp + "%",
				Alignment.MID, good, "+" + maxCp + "%");
		tooltip.addRow(Alignment.MID, hl, "硬幅能耗散",
				Alignment.MID, baseHard > 0 ? good : hl, (baseHard > 0 ? "+" : "") + baseHard + "%",
				Alignment.MID, good, "+" + perHard + "%",
				Alignment.MID, good, "+" + maxHard + "%");
		tooltip.addTable("", 0, 6f);

		tooltip.addPara("%s 这些友舰进入范围后，最高航速与机动性提高 %s 。",
				opad, new Color[]{hl, good}, "#", "30%");
	}
}
