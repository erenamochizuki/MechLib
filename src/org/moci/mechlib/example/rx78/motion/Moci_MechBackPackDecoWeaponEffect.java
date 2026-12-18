package org.moci.mechlib.example.rx78.motion;

import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.EveryFrameWeaponEffectPlugin;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.combat.WeaponAPI;

/**
 * 原 data.scripts.weapons.mech.Moci_MechBackPackDecoWeaponEffect，挂在 BACKPACK。
 * .wpn 用 backpack/RX_78_2_backpack_00.png 起始的四张图，frameRate 为 0。
 * 帧号由换装结果决定，即使军刀没有充能或被打坏，刀柄也不会凭空回到背包上。
 */
public final class Moci_MechBackPackDecoWeaponEffect implements EveryFrameWeaponEffectPlugin {
    @Override
    public void advance(float amount, CombatEngineAPI engine, WeaponAPI weapon) {
        if (!MotionParts.ready(engine, weapon) || !"BACKPACK".equals(weapon.getSlot().getId())) return;
        ShipVariantAPI variant = weapon.getShip().getVariant();
        if (variant == null) return;

        boolean left = MotionParts.isSabre(variant.getWeaponId("ARM_L_SOURCE"));
        boolean right = MotionParts.isSabre(variant.getWeaponId("ARM_R_SOURCE"));
        // 美术顺序不能当成二进制位掩码。0 双收，1 双持，2 左持，3 右持。
        int frame = left ? (right ? 1 : 2) : (right ? 3 : 0);
        MotionParts.hold(weapon.getAnimation(), frame);
    }
}
