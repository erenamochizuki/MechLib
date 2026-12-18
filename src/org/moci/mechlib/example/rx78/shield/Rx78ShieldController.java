package org.moci.mechlib.example.rx78.shield;

import com.fs.starfarer.api.combat.BaseHullMod;
import com.fs.starfarer.api.combat.ShipAPI;

/**
 * 取自 data.hullmods.module.Moci_ShieldModuleController，仅保留 RX-78-2 的左臂盾。
 * 把 Gundam_RX_78_2_ShieldController 内置在母舰，变体的 modules 将 SHIELD_L
 * 接到实体盾变体。盾牌自身另装抗光束涂层和 MechLib 公共模块碰撞插件。
 */
public final class Rx78ShieldController extends BaseHullMod {
    @Override
    public void applyEffectsAfterShipCreation(ShipAPI ship, String id) {
        // 船插实例可能由多艘船共用。每舰只挂一个监听器，保留模块原有 AI。
        if (!ship.hasListenerOfClass(Rx78ShieldFollower.class)) {
            ship.addListener(new Rx78ShieldFollower(ship));
        }
    }
}
