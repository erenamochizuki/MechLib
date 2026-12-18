package org.moci.mechlib.example.rx78.weapons;

import com.fs.starfarer.api.GameState;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CoreUITabId;
import com.fs.starfarer.api.combat.BaseHullMod;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import org.moci.mechlib.example.rx78.weapons.Moci_WeaponSwitchHullMod2.Mode;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 从 data.hullmods.weaponswitch.Moci_WeaponSwitchHullMod 提取的双手轮换管理器。
 * 将 Gundam_RX_78_2_WeaponSwap 内置到 .ship 并隐藏。每套 .variant 每手选一个模式，
 * 同时预装对应武器并分组，保证首次生成和直接进战斗时装配也正确。
 * 玩家卸下一手的模式船插即可切换。新增模式只需编辑另一个类的对应列表及数据文件。
 */
public class Moci_WeaponSwitchHullMod extends BaseHullMod {
    // 装配界面会反复创建预览船。按方案保存上一次完成创建时的快照，不能让两艘同型舰串档。
    // 弱键避免标题画面、模拟战等没有战役回调的场景长期持有临时方案。
    private static final Map<ShipVariantAPI, Set<String>> PREVIOUS_MODS = new WeakHashMap<>();

    @Override
    public void applyEffectsBeforeShipCreation(ShipAPI.HullSize hullSize, MutableShipStatsAPI stats, String id) {
        ShipVariantAPI variant = stats.getVariant();
        if (!Moci_WeaponSwitchHullMod2.supports(variant)) return;
        Set<String> previous = PREVIOUS_MODS.get(variant);
        ensureMode(variant, previous, Moci_WeaponSwitchHullMod2.RIGHT);
        ensureMode(variant, previous, Moci_WeaponSwitchHullMod2.LEFT);
    }

    private static void ensureMode(ShipVariantAPI variant, Set<String> previous, List<Mode> modes) {
        int next = 0;
        for (int i = 0; i < modes.size(); i++) {
            String modId = modes.get(i).modId();
            // 优先保留预设（包括双刀）。仅在这一手完全空缺时补默认项或轮换到下一项。
            if (variant.hasHullMod(modId)) return;
            if (previous != null && previous.contains(modId)) next = (i + 1) % modes.size();
        }
        variant.addMod(modes.get(next).modId());
    }

    @Override
    public void applyEffectsAfterShipCreation(ShipAPI ship, String id) {
        ShipVariantAPI variant = ship.getVariant();
        if (Moci_WeaponSwitchHullMod2.supports(variant)) {
            PREVIOUS_MODS.put(variant, Set.copyOf(variant.getHullMods()));
        }
    }

    @Override
    public void advanceInCampaign(FleetMemberAPI member, float amount) {
        if (!PREVIOUS_MODS.isEmpty() && !isInRefit()) PREVIOUS_MODS.clear();
    }

    static boolean isInRefit() {
        // 标题画面和独立任务可能没有 Sector，不能直接取战役 UI。
        if (Global.getSector() != null && Global.getSector().getCampaignUI() != null
                && Global.getSector().getCampaignUI().getCurrentCoreTab() == CoreUITabId.REFIT) return true;
        if (Global.getCurrentState() == GameState.COMBAT) return false;
        CombatEngineAPI engine = Global.getCombatEngine();
        return engine != null && !engine.isSimulation() && engine.getCombatUI() == null;
    }
}
