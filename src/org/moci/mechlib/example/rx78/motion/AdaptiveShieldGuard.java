package org.moci.mechlib.example.rx78.motion;

import com.fs.starfarer.api.combat.CollisionClass;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.DamagingProjectileAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.loading.WeaponSlotAPI;
import org.lazywizard.lazylib.MathUtils;
import org.lwjgl.util.vector.Vector2f;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Set;

/**
 * 原 xi.arsenal.AdaptiveShieldGuard 的单机版。只预测来袭方向并转动关节，实体盾自己负责受击。
 * 每个 ARM_L 插件持有一份状态，不依赖全局战斗插件或贴膜盾。
 */
final class AdaptiveShieldGuard {
    // 原 adaptive_shield_guard.json 中本机盾板的外法线，依据盾体 bounds 估算。
    // 换盾形或旋转贴图时要重校这个角度，它和模块枢轴朝向并不相同。
    private static final float PLATE_NORMAL = 78.693f;
    private static final float TURN_SPEED = 220f;
    private static final float SCAN_RADIUS = 2600f;
    private static final float SCAN_INTERVAL = 0.06f;
    private static final float HOLD_TIME = 0.18f;
    private static final float HORIZON = 1.2f;

    private final ShipAPI ship;
    private final Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    private float minimum = -180f;
    private float maximum = 180f;
    private float scanIn;
    private float hold;
    private float localAngle;
    private float lastFrame = Float.NaN;
    private ShieldThreat target;

    AdaptiveShieldGuard(ShipAPI ship) {
        this.ship = ship;
        // 取 .ship 里各槽扇区的交集。本机三个槽都朝正前，装饰臂 360 度，武器与盾各 90 度。
        // 必须用舰体规格，运行中的模块槽角度已被跟随船插改过。
        for (WeaponSlotAPI slot : ship.getHullSpec().getAllWeaponSlotsCopy()) {
            String id = slot.getId();
            if (!"ARM_L".equals(id) && !"ARM_L_SOURCE".equals(id) && !"SHIELD_L".equals(id)) continue;
            if (slot.getArc() >= 360f) continue;
            float center = MathUtils.getShortestRotation(0f, slot.getAngle());
            float half = slot.getArc() * 0.5f;
            minimum = Math.max(minimum, center - half);
            maximum = Math.min(maximum, center + half);
        }
    }

    void advance(float amount, CombatEngineAPI engine, WeaponAPI arm, MotionParts parts) {
        float now = engine.getTotalElapsedTime(false);
        if (lastFrame == now) return;
        lastFrame = now;
        float dt = Math.min(0.1f, amount);
        scanIn -= dt;
        hold -= dt;
        ShipAPI shield = parts.liveShield();
        WeaponAPI source = parts.left.source;
        if (shield == null || ship.controlsLocked() || minimum > maximum || parts.left.swinging()
                || (source != null && (source.isFiring() || source.getChargeLevel() > 0.001f))) {
            target = null;
            return;
        }

        // 常规举盾目标是 -50 度，本机实际下限为 -45 度。没有预测目标时也要限位。
        float observed = MathUtils.getShortestRotation(ship.getFacing(), arm.getCurrAngle());
        float start = Math.max(minimum, Math.min(maximum, observed));
        if (start != observed) writePose(arm, source, shield, start);

        boolean tracking = target != null;
        if (scanIn <= 0f) {
            scanIn = SCAN_INTERVAL;
            scan(engine);
        }
        if (hold <= 0f || target == null) {
            target = null;
            return;
        }
        float desired = jointAngle(target.angle());
        if (!reachable(desired)) {
            target = null;
            return;
        }

        // 持续追踪时沿用上帧的关节角，避免每帧都从常规举盾姿态重新起步。
        if (!tracking) localAngle = start;
        float step = TURN_SPEED * dt;
        localAngle += Math.max(-step, Math.min(step, desired - localAngle));
        writePose(arm, source, shield, localAngle);
    }

    private float jointAngle(float incoming) {
        return MathUtils.getShortestRotation(ship.getFacing(), incoming - PLATE_NORMAL);
    }

    private boolean reachable(float angle) {
        return angle >= minimum && angle <= maximum;
    }

    private void writePose(WeaponAPI arm, WeaponAPI source, ShipAPI shield, float local) {
        float world = MathUtils.clampAngle(ship.getFacing() + local);
        arm.setCurrAngle(world);
        if (source != null) source.setCurrAngle(world);
        // 和实体盾跟随船插使用同一相对角。写回本帧预测结果前必须先克隆实例槽。
        shield.ensureClonedStationSlotSpec();
        shield.getStationSlot().setAngle(local);
        shield.setFacing(world);
    }

    private void scan(CombatEngineAPI engine) {
        ShieldThreat best = null;
        ShieldThreat previous = null;
        Iterator<?> nearby = engine.getAllObjectGrid() == null ? engine.getProjectiles().iterator()
                : engine.getAllObjectGrid().getCheckIterator(ship.getLocation(), SCAN_RADIUS * 2f, SCAN_RADIUS * 2f);
        int objects = 0;
        int ships = 0;
        while (nearby.hasNext() && objects++ < 4096) {
            Object object = nearby.next();
            if (!visited.add(object)) continue;
            ShieldThreat candidate;
            if (object instanceof DamagingProjectileAPI shot && shot.getOwner() >= 0 && shot.getOwner() != ship.getOwner()
                    && !shot.didDamage() && !shot.isFading() && shot.getCollisionClass() != CollisionClass.NONE) {
                candidate = predict(shot);
            } else if (object instanceof ShipAPI enemy && ships++ < 64 && enemy.getOwner() >= 0
                    && enemy.getOwner() != ship.getOwner() && enemy.isAlive() && !enemy.isHulk()) {
                candidate = aimedWeapon(enemy);
            } else {
                continue;
            }
            // 超出关节行程的来弹不参与排序，避免挤掉真正能挡住的威胁。
            if (candidate == null || !reachable(jointAngle(candidate.angle()))) continue;
            if (target != null && candidate.origin() == target.origin()) previous = candidate;
            if (best == null || candidate.score() > best.score()) best = candidate;
        }
        visited.clear();
        if (best != null) {
            // 新目标分值至少高 22% 才抢占。短暂失去目标时维持原姿态，避免密集弹幕下抖动。
            target = previous != null && best.score() < previous.score() * 1.22 ? previous : best;
            hold = HOLD_TIME;
        }
    }

    private ShieldThreat predict(DamagingProjectileAPI shot) {
        // 在母舰参考系求弹丸首次进入安全圆的时间。导弹也用当前相对速度作短时直线预测。
        double x = shot.getLocation().x - ship.getLocation().x;
        double y = shot.getLocation().y - ship.getLocation().y;
        double vx = shot.getVelocity().x - ship.getVelocity().x;
        double vy = shot.getVelocity().y - ship.getVelocity().y;
        double speedSq = vx * vx + vy * vy;
        double dot = x * vx + y * vy;
        if (speedSq < 0.0001 || dot >= 0) return null;

        double radius = ship.getCollisionRadius() + Math.max(0f, shot.getCollisionRadius()) + 8f;
        double discriminant = dot * dot - speedSq * (x * x + y * y - radius * radius);
        if (discriminant < 0) return null;
        double first = Math.max(0, (-dot - Math.sqrt(discriminant)) / speedSq);
        if (!(first <= HORIZON)) return null;

        // 用相对速度的反向作盾面朝向。同向擦边弹的接触点差别很大，直接追接触点会来回甩盾。
        float angle = (float) Math.toDegrees(Math.atan2(-vy, -vx));
        double damage = Math.max(0f, Math.min(100000f, shot.getDamageAmount()));
        return new ShieldThreat(shot, angle, 2 + 1 / (0.08 + first) + Math.log1p(damage) * 0.13);
    }

    private ShieldThreat aimedWeapon(ShipAPI enemy) {
        int count = 0;
        for (WeaponAPI gun : enemy.getAllWeapons()) {
            if (++count > 96) break;
            if (gun.isDecorative() || gun.isDisabled() || (!gun.isFiring() && gun.getChargeLevel() <= 0.02f)) continue;
            Vector2f muzzle = gun.getLocation();
            double dx = ship.getLocation().x - muzzle.x;
            double dy = ship.getLocation().y - muzzle.y;
            double angle = Math.toRadians(gun.getCurrAngle());
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            double forward = dx * cos + dy * sin;
            // 射程内且瞄准线穿过本舰时可以预举盾，优先级低于已经飞来的弹丸。
            if (gun.getRange() > 0f && forward > 0 && forward <= gun.getRange() + ship.getCollisionRadius()
                    && Math.abs(dx * sin - dy * cos) <= ship.getCollisionRadius() + 12f) {
                return new ShieldThreat(gun, (float) Math.toDegrees(Math.atan2(-dy, -dx)), 0.5);
            }
        }
        return null;
    }
}
