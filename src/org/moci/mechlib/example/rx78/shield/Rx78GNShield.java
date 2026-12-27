package org.moci.mechlib.example.rx78.shield;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.BaseHullMod;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import org.moci.mechlib.core.HullIds;

/**
 * 取自 data.hullmods.gn.Moci_GNShield。CSV 只注册这个入口，母舰保留原版 FRONT 盾和 360 度盾弧。
 * 可选前置的接口、父类和字段类型都放在独立类中，否则读船插表时就可能因缺少前置而失败。
 */
public final class Rx78GNShield extends BaseHullMod {
    static final String ID = "Gundam_RX_78_2_GNShield";
    private static final String HULL_ID = "Gundam_RX_78_2";

    @Override
    public boolean isApplicableToShip(ShipAPI ship) {
        // 复制时替换机体 ID。只开放给示例机及其皮肤，不需要原作的机体标签。
        if (ship == null || ship.getShield() == null || ship.getHullSpec() == null) return false;
        return HULL_ID.equals(HullIds.undamagedId(ship.getHullSpec()))
                || HULL_ID.equals(HullIds.baseId(ship.getHullSpec()));
    }

    @Override
    public void applyEffectsAfterShipCreation(ShipAPI ship, String id) {
        // 不启用时连盾弧、半径和可见性都不改，普通能量盾仍由游戏接管。
        if (!Global.getSettings().getModManager().isModEnabled("moci_filmshield")) return;
        if (ship.getShield() == null) return;
        ShipVariantAPI variant = ship.getVariant();
        if (variant != null && variant.getSuppressedMods() != null && variant.getSuppressedMods().contains(ID)) return;
        Rx78FilmShield.attach(ship);
    }
}
