package org.moci.mechlib.example.rx78.motion;

import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.DamagingProjectileAPI;
import com.fs.starfarer.api.combat.EveryFrameWeaponEffectPluginWithAdvanceAfter;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import org.lazywizard.lazylib.MathUtils;

import java.util.Iterator;

/**
 * 原 xi.arsenal.AdaptiveShieldArmEffects。本机对应的原回调固定为
 * data.scripts.weapons.mech.Moci_MechProjDecoWeaponEffect_shield_arm，可直接写在 advance。
 * 不需要查其他机体的配置表。ARM_L 两帧依次为无盾、有盾，不要按开火动画循环播放。
 */
public final class AdaptiveShieldArmEffects implements EveryFrameWeaponEffectPluginWithAdvanceAfter {
    private static final float REST_GUARD = -50f;
    private static final float RAISE_SPEED = 35f;
    private static final float SHIP_DISTANCE = 1000f;
    private static final float SHOT_DISTANCE = 600f;

    private AdaptiveShieldGuard guard;

    @Override
    public void advance(float amount, CombatEngineAPI engine, WeaponAPI arm) {
        if (!MotionParts.ready(engine, arm) || !"ARM_L".equals(arm.getSlot().getId())) return;
        ShipAPI ship = arm.getShip();
        MotionParts parts = MotionParts.of(ship);
        ShipAPI shield = parts.liveShield();
        MotionParts.hold(arm.getAnimation(), shield == null ? 0 : 1);
        if (!ship.isAlive() || ship.isHulk()) return;

        WeaponAPI source = parts.left.source;
        // 军刀、手动瞄准和射击优先于常规举盾。断盾后仍有完整的左手武器随动。
        boolean busy = parts.left.swinging() || MotionParts.selected(ship, source)
                || (source != null && source.isFiring()) || (ship.getShield() != null && ship.getShield().isOn());
        if (shield != null && !busy && nearThreat(engine, ship)) {
            raiseArm(arm, amount);
            if (source != null) source.setCurrAngle(arm.getCurrAngle());
        } else if (source != null) {
            arm.setCurrAngle(source.getCurrAngle());
        }
        if (shield != null) shield.setFacing(arm.getCurrAngle());
    }

    private static void raiseArm(WeaponAPI arm, float amount) {
        float facing = arm.getShip().getFacing();
        float local = MathUtils.getShortestRotation(facing, arm.getCurrAngle());
        float step = RAISE_SPEED * amount;
        arm.setCurrAngle(facing + local + Math.max(-step, Math.min(step, REST_GUARD - local)));
    }

    private static boolean nearThreat(CombatEngineAPI engine, ShipAPI ship) {
        // 原近敌判断用舰体边缘距离，弹丸用中心距。只问有无，不用收集、排序整场弹幕。
        for (ShipAPI enemy : engine.getShips()) {
            if (enemy.getOwner() == ship.getOwner() || !enemy.isAlive()) continue;
            float radius = SHIP_DISTANCE + ship.getCollisionRadius() + enemy.getCollisionRadius();
            if (MathUtils.getDistanceSquared(ship.getLocation(), enemy.getLocation()) < radius * radius) return true;
        }
        Iterator<?> nearby = engine.getAllObjectGrid() == null ? engine.getProjectiles().iterator()
                : engine.getAllObjectGrid().getCheckIterator(ship.getLocation(), SHOT_DISTANCE * 2f, SHOT_DISTANCE * 2f);
        while (nearby.hasNext()) {
            if (nearby.next() instanceof DamagingProjectileAPI shot && shot.getOwner() != ship.getOwner()
                    && MathUtils.getDistanceSquared(ship.getLocation(), shot.getLocation()) <= SHOT_DISTANCE * SHOT_DISTANCE) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void advanceAfter(float amount, CombatEngineAPI engine, WeaponAPI arm) {
        if (!MotionParts.ready(engine, arm) || !"ARM_L".equals(arm.getSlot().getId())) return;
        ShipAPI ship = arm.getShip();
        if (engine.isCombatOver() || !ship.isAlive() || ship.isHulk()) return;
        // 只在原生的武器后置回调推进一次，避免普通随动每帧把预测角度改回起点。
        if (guard == null) guard = new AdaptiveShieldGuard(ship);
        guard.advance(amount, engine, arm, MotionParts.of(ship));
    }
}
