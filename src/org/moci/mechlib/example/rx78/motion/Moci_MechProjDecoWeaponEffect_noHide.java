package org.moci.mechlib.example.rx78.motion;

import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.EveryFrameWeaponEffectPlugin;
import com.fs.starfarer.api.combat.WeaponAPI;

/**
 * 原 data.scripts.weapons.mech.Moci_MechProjDecoWeaponEffect_noHide，挂在 ARM_R。
 * ARM_R_SOURCE 与手臂同轴，步枪、火箭炮和军刀保留自己的贴图与开火点。
 * 换素材时先对齐 .ship 槽位和 .wpn 枢轴，再调下面两个贴图后坐量。
 */
public final class Moci_MechProjDecoWeaponEffect_noHide implements EveryFrameWeaponEffectPlugin {
    private static final float ARM_RECOIL = 2f;
    private static final float GUN_RECOIL = 6f;
    private final FiringAnimation animation = new FiringAnimation();

    @Override
    public void advance(float amount, CombatEngineAPI engine, WeaponAPI weapon) {
        if (!MotionParts.ready(engine, weapon) || !"ARM_R".equals(weapon.getSlot().getId())) return;
        ArmMotion right = MotionParts.of(weapon.getShip()).right;
        WeaponAPI source = right.source;
        if (source == null) return;

        weapon.setCurrAngle(source.getCurrAngle());
        animation.follow(weapon, source);
        // 挥刀时 LEGS 写伸臂量。即使要清零后坐，也不能在此覆盖那次位移。
        if (right.swinging()) return;

        float level = source.getSpec().hasTag("NO_RECOIL") ? 0f : recoilLevel(source);
        float arm = weapon.getSpec().hasTag("NO_RECOIL") ? 0f : ARM_RECOIL * level;
        boolean moveGun = source.getSlot().isBuiltIn() || source.getSpec().hasTag("HIDE_RECOIL");
        right.recoil(arm, moveGun ? GUN_RECOIL * level : 0f);
    }

    // 来自 Moci_Util.getWeaponRecoilLevel。满充出光立即后坐，冷却时线性回位。
    private static float recoilLevel(WeaponAPI source) {
        if (source.isBeam() && source.isFiring() && source.getChargeLevel() >= 1f) return 1f;
        float cooldown = source.getCooldown();
        return cooldown > 0f ? Math.max(0f, Math.min(1f, source.getCooldownRemaining() / cooldown)) : 0f;
    }
}
