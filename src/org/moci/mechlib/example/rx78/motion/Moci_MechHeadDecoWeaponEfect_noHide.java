package org.moci.mechlib.example.rx78.motion;

import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.EveryFrameWeaponEffectPlugin;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import org.lazywizard.lazylib.MathUtils;

/**
 * 原 data.scripts.weapons.mech.Moci_MechHeadDecoWeaponEfect_noHide，保留 .wpn 中的 Efect 拼写。
 * HEAD 跟随可见的 HEAD_SOURCE 火神炮，无手臂后坐。可调整头部转速或扩展可注视的槽位。
 */
public final class Moci_MechHeadDecoWeaponEfect_noHide implements EveryFrameWeaponEffectPlugin {
    private final FiringAnimation animation = new FiringAnimation();

    @Override
    public void advance(float amount, CombatEngineAPI engine, WeaponAPI weapon) {
        if (!MotionParts.ready(engine, weapon) || !"HEAD".equals(weapon.getSlot().getId())) return;
        ShipAPI ship = weapon.getShip();
        MotionParts parts = MotionParts.of(ship);
        float target = ship.getFacing();
        if (parts.vulcan != null) {
            // 原插件先按炮口对齐，再按本帧转速向选中武器偏转，不能反写火神炮的瞄准。
            target = parts.vulcan.getCurrAngle();
            weapon.setCurrAngle(target);
            animation.follow(weapon, parts.vulcan);
        }
        if (ship.getSelectedGroupAPI() != null) {
            WeaponAPI active = ship.getSelectedGroupAPI().getActiveWeapon();
            if (active != null && (active == parts.left.source || active == parts.right.source || active == parts.vulcan)) {
                target = active.getCurrAngle();
            }
        }
        float turn = weapon.getTurnRate() * amount;
        float delta = MathUtils.getShortestRotation(weapon.getCurrAngle(), target);
        weapon.setCurrAngle(weapon.getCurrAngle() + Math.max(-turn, Math.min(turn, delta)));
    }
}
