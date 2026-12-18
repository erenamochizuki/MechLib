package org.moci.mechlib.example.rx78.shield;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShieldAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import java.awt.Color;
import org.moci.filmshield.api.FilmShield;
import org.moci.filmshield.api.ShieldProfile;
import org.moci.filmshield.core.FilmShieldController;

/**
 * 可选接入，取自 Moci_GNShield_Script 和 Moci_FilmShieldIntegration。
 * 只有 Rx78GNShield 确认启用贴膜盾后才加载本类。不要把本类填进 hull_mods.csv。
 */
final class Rx78FilmShield extends FilmShieldController {
    // 复制时给配置和属性修正分配独立 ID。伤害倍率、颜色和提示文字均可单独调整。
    private static final ShieldProfile PROFILE = ShieldProfile.builder(Rx78GNShield.ID + "_v1")
            .modifierId(Rx78GNShield.ID + "_Absorb")
            .nativeShieldArc(0.01f)
            .fluxPerDamage(1f)
            .fragmentationMultiplier(0.25f)
            .followParent(true)
            .suppressSpecLessModuleProjectiles(true)
            .showStatus(true)
            .labels("GN护盾", "激活", "关闭", "力场：开启", "力场：关闭")
            .colors(new Color(55, 145, 255), new Color(255, 20, 45))
            .build();

    private Rx78FilmShield(ShipAPI ship) {
        // 前置按原版盾键开关，并为没有独立贴膜的模块挂载同一配置，受击幅能计入母舰。
        super(ship, PROFILE);
    }

    static void attach(ShipAPI ship) {
        // FilmShield 按 CSV 船插实例上的 FilmShieldProvider 标记选择提供者。
        // 可选入口不能实现该接口，故这里用不绑定 hullmodId 的配置，绑定会导致永远选不中。
        // 先尊重关闭开关和其他已选提供者，再检查现有控制器与纯视觉占用，防止重复结算。
        if (FilmShield.isDisabled(ship) || FilmShield.getSelectedHullmodId(ship) != null) return;
        FilmShieldController current = FilmShield.find(ship);
        if (current instanceof Rx78FilmShield) return;
        if (current != null || FilmShield.visual(ship) != null) {
            Global.getLogger(Rx78FilmShield.class).warn("[" + Rx78GNShield.ID
                    + "] Film shield already in use on " + ship.getId() + ", skipping GN shield");
            return;
        }
        Rx78FilmShield controller = new Rx78FilmShield(ship);
        if (FilmShield.find(ship) == controller) ship.addListener(controller);
    }

    @Override
    public void advance(float amount) {
        super.advance(amount);
        CombatEngineAPI engine = Global.getCombatEngine();
        if (engine == null || engine.isPaused() || FilmShield.find(ship) != this) return;
        // 沿用原 GN 盾的关盾快照，避免下次开盾时恢复关盾期间损失的装甲。
        ShieldAPI shield = ship.getShield();
        if (!ship.isStationModule() && shield != null && !shield.isOn()) saveArmor();
    }

    @Override
    public boolean shouldRender(ShipAPI target, int fighters) {
        // 隐藏机体时一并隐藏贴膜。该判断只影响显示，不参与伤害结算。
        return !target.isDoNotRender() && super.shouldRender(target, fighters);
    }
}
