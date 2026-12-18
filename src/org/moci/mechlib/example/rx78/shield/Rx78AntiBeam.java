package org.moci.mechlib.example.rx78.shield;

import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.impl.campaign.ids.Stats;
import com.fs.starfarer.api.impl.hullmods.BaseLogisticsHullMod;

/**
 * 取自 data.hullmods.module.Moci_AntiBeamCoating_Module。
 * Gundam_RX_78_2_AntiBeam 只装在实体盾模块上，装到母舰会连母舰的强制排幅一起禁用。
 */
public final class Rx78AntiBeam extends BaseLogisticsHullMod {
    // 可调整的承伤乘数，0.5 表示承受一半，0 表示免疫。
    private static final float BEAM_MULT = 0.5f;
    private static final float CORONA_MULT = 0f;

    @Override
    public void applyEffectsBeforeShipCreation(HullSize hullSize, MutableShipStatsAPI stats, String id) {
        // 即使模块自身没有能量盾，也要设置第二项。继承的贴膜盾会读取模块的光束盾伤倍率。
        stats.getBeamDamageTakenMult().modifyMult(id, BEAM_MULT);
        stats.getBeamShieldDamageTakenMult().modifyMult(id, BEAM_MULT);
        stats.getDynamic().getStat(Stats.CORONA_EFFECT_MULT).modifyMult(id, CORONA_MULT);
        stats.getVentRateMult().modifyMult(id, 0f);
    }

    @Override
    public String getDescriptionParam(int index, HullSize hullSize) {
        return switch (index) {
            case 0 -> Math.round((1f - CORONA_MULT) * 100f) + "%";
            case 1 -> Math.round((1f - BEAM_MULT) * 100f) + "%";
            case 2 -> "禁用强制排幅";
            default -> null;
        };
    }
}
