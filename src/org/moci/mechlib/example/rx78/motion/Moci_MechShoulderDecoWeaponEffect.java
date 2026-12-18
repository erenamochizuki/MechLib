package org.moci.mechlib.example.rx78.motion;

import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.EveryFrameWeaponEffectPlugin;
import com.fs.starfarer.api.combat.WeaponAPI;
import org.lazywizard.lazylib.MathUtils;

/**
 * 原 data.scripts.weapons.mech.Moci_MechShoulderDecoWeaponEffect，两侧 .wpn 共用。
 * 本机的 SHOULDER_L/R 是纯肩甲，按同侧可见手臂转角的一半转动。
 * 改随动比例可以调肩关节的松紧。保留最短转角计算，防止越过 0 度时反向绕圈。
 */
public final class Moci_MechShoulderDecoWeaponEffect implements EveryFrameWeaponEffectPlugin {
    private static final float FOLLOW_RATIO = 0.5f;

    @Override
    public void advance(float amount, CombatEngineAPI engine, WeaponAPI weapon) {
        if (!MotionParts.ready(engine, weapon)) return;
        String slot = weapon.getSlot().getId();
        if (!"SHOULDER_L".equals(slot) && !"SHOULDER_R".equals(slot)) return;

        MotionParts parts = MotionParts.of(weapon.getShip());
        ArmMotion side = "SHOULDER_L".equals(slot) ? parts.left : parts.right;
        // 挥刀期间由 LEGS 联动躯干、手臂与肩甲，不能在这里盖掉摆肩角度。
        if (side.arm == null || side.swinging()) return;
        float facing = weapon.getShip().getFacing();
        weapon.setCurrAngle(facing + MathUtils.getShortestRotation(facing, side.arm.getCurrAngle()) * FOLLOW_RATIO);
    }
}
