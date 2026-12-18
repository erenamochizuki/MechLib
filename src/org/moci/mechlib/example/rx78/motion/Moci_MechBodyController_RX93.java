package org.moci.mechlib.example.rx78.motion;

import com.fs.starfarer.api.AnimationAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.EveryFrameWeaponEffectPlugin;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipCommand;
import com.fs.starfarer.api.combat.ShipEngineControllerAPI;
import com.fs.starfarer.api.combat.ShipwideAIFlags;
import com.fs.starfarer.api.combat.WeaponAPI;
import org.lazywizard.lazylib.MathUtils;
import org.magiclib.util.MagicAnim;

/**
 * 原 data.scripts.weapons.mech.Moci_MechBodyController_RX93。沿用插件名，实际挂在本机 LEGS。
 * BODY 只放躯干图。这里统一读两手军刀的充能和朝向，军刀本身的挥砍轨迹与命中由武器插件负责。
 */
public final class Moci_MechBodyController_RX93 implements EveryFrameWeaponEffectPlugin {
    // legs_00 到 legs_08，前冲 0，静止 4，制动或倒车 8。换图时同时改中立帧和 .wpn 帧数。
    private static final int NEUTRAL = 4;
    private static final float ARM_EXTENSION = 16f;
    private static final float SMALL_HULL_SCALE = 0.35f;
    private static final float PURSUIT_RANGE = 500f;

    private int frame = NEUTRAL;
    private int direction; // -1 前冲，+1 制动，0 静止
    private float timer;
    private boolean leftExtended;
    private boolean rightExtended;

    @Override
    public void advance(float amount, CombatEngineAPI engine, WeaponAPI weapon) {
        if (!MotionParts.ready(engine, weapon) || !"LEGS".equals(weapon.getSlot().getId())) return;
        ShipAPI ship = weapon.getShip();
        if (!ship.isAlive() || ship.isHulk()) {
            frame = NEUTRAL;
            direction = 0;
            timer = 0f;
            MotionParts.hold(weapon.getAnimation(), frame);
            return;
        }
        updateLegs(amount, weapon.getAnimation(), ship.getEngineController());

        MotionParts parts = MotionParts.of(ship);
        boolean left = parts.left.swinging();
        boolean right = parts.right.swinging();
        ShipAPI.HullSize size = ship.getHullSize();
        float scale = size == ShipAPI.HullSize.FRIGATE || size == ShipAPI.HullSize.FIGHTER ? SMALL_HULL_SCALE : 1f;

        if (left) {
            float extension = swing(parts.left, parts.body, -5f, scale);
            parts.extendShield(extension);
        } else if (leftExtended) {
            parts.left.extend(0f);
            parts.extendShield(0f);
        }
        if (right) {
            swing(parts.right, parts.body, 5f, scale);
        } else if (rightExtended) {
            parts.right.extend(0f);
        }
        // 只在收刀时还原一次。平时每帧回写原位会把 ARM_R 的枪械后坐抹掉。
        leftExtended = left;
        rightExtended = right;

        if (left || right) {
            // 双刀分别伸臂，躯干和 AI 只取一次方向，右手优先。
            WeaponAPI blade = right ? parts.right.source : parts.left.source;
            turnBody(ship, parts.body, blade);
            pursue(engine, ship, blade);
        }
    }

    private void updateLegs(float amount, AnimationAPI animation, ShipEngineControllerAPI engines) {
        if (animation == null || engines == null) return;
        int last = Math.max(0, animation.getNumFrames() - 1);
        int neutral = Math.min(NEUTRAL, last);
        frame = Math.min(frame, last);
        boolean forward = engines.isAccelerating();
        boolean braking = engines.isDecelerating() || engines.isAcceleratingBackwards();
        if (direction == 0) {
            frame = neutral;
            direction = braking ? 1 : (forward ? -1 : 0);
        } else {
            // 按 .wpn 的 frameRate（原图每秒 7 帧）手动走帧。换向时先按原序列收回中立帧。
            boolean pushing = direction < 0 ? forward : braking;
            int target = pushing ? (direction < 0 ? 0 : last) : neutral;
            timer += amount * Math.max(0f, animation.getFrameRate());
            int steps = (int) timer;
            timer -= steps;
            frame += Math.max(-steps, Math.min(steps, target - frame));
            if (!pushing && frame == neutral) {
                direction = 0;
                timer = 0f;
            }
        }
        MotionParts.hold(animation, frame);
    }

    private static float swing(ArmMotion side, WeaponAPI body, float shoulderBias, float scale) {
        if (side.arm == null) return 0f;
        float charge = side.source.getChargeLevel();
        float reach = ARM_EXTENSION * scale * MagicAnim.smoothNormalizeRange(charge, 0.3f, 1f);
        side.arm.setCurrAngle(side.source.getCurrAngle());
        side.extend(reach);
        if (side.shoulder != null && body != null) {
            float base = body.getCurrAngle();
            float twist = MathUtils.getShortestRotation(base, side.arm.getCurrAngle());
            // 肩甲随臂转七成，左右各多摆 5 度。角度比伸臂稍早到位。
            side.shoulder.setCurrAngle(base + twist * 0.70f + shoulderBias * turnLevel(charge));
        }
        return reach;
    }

    private static float turnLevel(float charge) {
        return MagicAnim.smoothNormalizeRange(charge, 0.3f, 0.9f);
    }

    private static void turnBody(ShipAPI ship, WeaponAPI body, WeaponAPI blade) {
        if (body == null || body.getChargeLevel() != 0f || MotionParts.selected(ship, body)) return;
        float twist = MathUtils.getShortestRotation(ship.getFacing(), blade.getCurrAngle());
        body.setCurrAngle(ship.getFacing() + twist * 0.3f * turnLevel(blade.getChargeLevel()));
    }

    private static void pursue(CombatEngineAPI engine, ShipAPI ship, WeaponAPI blade) {
        ShipAPI target = ship.getShipTarget();
        if (ship.getAI() == null || target == null || ship.getAIFlags() == null) return;
        if (ship.getAIFlags().hasFlag(ShipwideAIFlags.AIFlags.BACKING_OFF)
                || ship.getAIFlags().hasFlag(ShipwideAIFlags.AIFlags.DO_NOT_PURSUE)) return;
        if (MathUtils.getDistanceSquared(ship.getLocation(), target.getLocation()) < PURSUIT_RANGE * PURSUIT_RANGE) {
            ship.blockCommandForOneFrame(ShipCommand.DECELERATE);
            engine.headInDirectionWithoutTurning(ship, blade.getCurrAngle(), ship.getMaxSpeed());
        }
    }
}
