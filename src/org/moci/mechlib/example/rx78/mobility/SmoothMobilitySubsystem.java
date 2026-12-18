package org.moci.mechlib.example.rx78.mobility;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.CollisionGridAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipEngineControllerAPI;
import com.fs.starfarer.api.combat.ShipSystemAPI;
import com.fs.starfarer.api.combat.ShipwideAIFlags;
import com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags;
import com.fs.starfarer.api.combat.WeaponAPI;
import data.hullmods.carrier.Moci_MobileSuitRepairTracker;
import org.lwjgl.util.vector.Vector2f;
import org.magiclib.subsystems.MagicSubsystem;

import java.awt.Color;
import java.util.Iterator;
import java.util.concurrent.ThreadLocalRandom;

/**
 * RX-78-2 的紧急机动。将 xi.arsenal.SmoothMobilitySubsystem 的平滑退场和
 * data.subsystems.Moci_MobilitySubsystem 的护卫舰参数、战术 AI、尾焰合在这里。
 * 复制时先调下方数值和各阶段时长。只改机动属性，方向始终由驾驶员或舰船 AI 控制。
 */
public final class SmoothMobilitySubsystem extends MagicSubsystem {
    private static final String EFFECT_ID = SmoothMobilityHullmod.ID;
    private static final float SPEED_BONUS = 450f;
    // 原平滑版对护卫舰的加速和制动各翻倍。转向两项用百分比，前三项用绝对值。
    private static final float ACCELERATION_BONUS = 1000f * 2f;
    private static final float DECELERATION_BONUS = 1000f * 2f;
    private static final float TURN_PERCENT = 50f;

    private static final float CHASE_MIN_DISTANCE = 300f;
    private static final float CHASE_MAX_DISTANCE = 2000f;
    private static final float FLEE_HULL_THRESHOLD = 0.4f;
    private static final float FLEE_DISTANCE = 1000f;
    private static final float AI_DECISION_MIN_INTERVAL = 0.15f;
    private static final float AI_DECISION_INTERVAL_STEP = 0.01f;
    private static final int AI_DECISION_INTERVAL_STEPS = 16;
    private static final float WEAPON_RANGE_REFRESH_INTERVAL = 1f;
    private static final float TRAVEL_MIN_DISTANCE = 2000f;
    private static final float TRAVEL_THREAT_RANGE = 2000f;
    private static final float PARTICLE_INTERVAL = 1f / 30f;
    private static final int MAX_PARTICLE_BATCHES_PER_FRAME = 3;

    private float aiDecisionInterval = nextAiDecisionInterval();
    private float aiDecisionElapsed = ThreadLocalRandom.current().nextFloat() * aiDecisionInterval;
    private float weaponRangeElapsed = WEAPON_RANGE_REFRESH_INTERVAL;
    private float cachedWeaponRange = CHASE_MIN_DISTANCE;
    private float particleElapsed;
    private boolean effectsApplied;
    private float cachedStateDuration = -1f;
    private float cachedStateReciprocal;

    public SmoothMobilitySubsystem(ShipAPI ship) {
        super(ship);
    }

    // MagicLib 按优先级降序分配按键。沿用默认的单次触发、无需目标、启动扣一格充能。
    @Override
    public int getOrder() {
        return ORDER_SHIP_MODULAR + 1;
    }

    @Override
    public float getBaseInDuration() {
        return 0.33f;
    }

    @Override
    public float getBaseActiveDuration() {
        return 0.66f;
    }

    @Override
    public float getBaseOutDuration() {
        return 0.33f;
    }

    @Override
    public float getBaseCooldownDuration() {
        return 0f;
    }

    @Override
    public int getMaxCharges() {
        return 4;
    }

    @Override
    public float getBaseChargeRechargeDuration() {
        return 6f;
    }

    @Override
    public float getFluxCostFlatPerSecondWhileActive() {
        return 1f;
    }

    @Override
    public boolean canActivate() {
        return !mustStop() && !ship.getFluxTracker().isOverloaded() && !ship.getFluxTracker().isVenting();
    }

    private boolean mustStop() {
        // 这个跟踪器随 MechLib 发布。只在实际整备时停机，LandingAPI.isRefitting 还包含进场和起飞。
        return !ship.isAlive() || ship.isHulk() || Moci_MobileSuitRepairTracker.isShipRepairing(ship);
    }

    @Override
    public void onActivate() {
        particleElapsed = 0f;
        Global.getSoundPlayer().playSound("system_maneuvering_jets", 1f, 1f,
                ship.getLocation(), ship.getVelocity());
    }

    @Override
    public void advance(float amount, boolean paused) {
        if (paused) {
            return;
        }
        aiDecisionElapsed = Math.min(aiDecisionInterval, aiDecisionElapsed + amount);
        weaponRangeElapsed = Math.min(WEAPON_RANGE_REFRESH_INTERVAL, weaponRangeElapsed + amount);
        if (mustStop()) {
            forceStop();
            return;
        }

        float level = getEffectLevel();
        if (!Float.isFinite(level)) {
            throw new IllegalStateException("Invalid RX-78-2 backpack effect level");
        }
        if (level <= 0f) {
            clearEffects();
            return;
        }

        // IN 由 0 升到 1，ACTIVE 保持 1，OUT 自行降到 0。原版另外补回 OUT 的速度上限，
        // 合并后用同一 ID 覆盖各阶段即可。不要在收尾时清零速度或再叠一份加成。
        if (state == State.OUT && ship.wasRemoved()) {
            stats.getMaxSpeed().unmodify(EFFECT_ID);
        } else {
            stats.getMaxSpeed().modifyFlat(EFFECT_ID, SPEED_BONUS * level);
        }
        stats.getAcceleration().modifyFlat(EFFECT_ID, ACCELERATION_BONUS * level);
        stats.getDeceleration().modifyFlat(EFFECT_ID, DECELERATION_BONUS * level);
        stats.getTurnAcceleration().modifyPercent(EFFECT_ID, TURN_PERCENT * level);
        stats.getMaxTurnRate().modifyPercent(EFFECT_ID, TURN_PERCENT * level);
        effectsApplied = true;

        updateVisualEffects(amount, level);
        ShipEngineControllerAPI engines = ship.getEngineController();
        if (engines != null) {
            engines.extendFlame(this, 1f + 2f * level, 1f + level, 1f + 2f * level);
        }
    }

    @Override
    public void onFinished() {
        clearEffects();
    }

    @Override
    public void onShipDeath() {
        forceStop();
    }

    private void forceStop() {
        clearEffects();
        activeElapsed = false;
        if (state != State.READY) {
            setState(State.READY);
        }
    }

    private void clearEffects() {
        particleElapsed = 0f;
        if (!effectsApplied) {
            return;
        }
        stats.getMaxSpeed().unmodify(EFFECT_ID);
        stats.getAcceleration().unmodify(EFFECT_ID);
        stats.getDeceleration().unmodify(EFFECT_ID);
        stats.getTurnAcceleration().unmodify(EFFECT_ID);
        stats.getMaxTurnRate().unmodify(EFFECT_ID);
        effectsApplied = false;
    }

    // 按战斗时间错开各机的决策。不要在 shouldActivateAI 里再累加一次 amount。
    @Override
    public boolean shouldActivateAI(float amount) {
        if (!canActivate() || !canActivateInternal()) {
            return false;
        }
        if (aiDecisionElapsed < aiDecisionInterval) {
            return false;
        }
        boolean shouldActivate = shouldActivateTacticalAI();
        aiDecisionElapsed = 0f;
        aiDecisionInterval = nextAiDecisionInterval();
        return shouldActivate;
    }

    private static float nextAiDecisionInterval() {
        return AI_DECISION_MIN_INTERVAL
                + ThreadLocalRandom.current().nextInt(AI_DECISION_INTERVAL_STEPS) * AI_DECISION_INTERVAL_STEP;
    }

    private boolean shouldActivateTacticalAI() {
        CombatEngineAPI combat = Global.getCombatEngine();
        ShipEngineControllerAPI engines = ship.getEngineController();
        if (combat == null || engines == null || engines.isDisabled() || engines.isFlamedOut()
                || engines.isDecelerating()) {
            return false;
        }
        // 读取当前前后推力和侧移，转到世界坐标。AI 只决定是否开背包，不发送转向或移动指令。
        float forward = (engines.isAccelerating() ? 1f : 0f) - (engines.isAcceleratingBackwards() ? 1f : 0f);
        float sideways = (engines.isStrafingLeft() ? 1f : 0f) - (engines.isStrafingRight() ? 1f : 0f);
        float movementSquared = forward * forward + sideways * sideways;
        if (movementSquared == 0f) {
            return false;
        }
        if (ship.isRetreating()) {
            return true;
        }
        float facing = (float) Math.toRadians(ship.getFacing());
        float facingCos = (float) Math.cos(facing);
        float facingSin = (float) Math.sin(facing);
        float movementX = facingCos * forward - facingSin * sideways;
        float movementY = facingSin * forward + facingCos * sideways;
        float preferredRange = getPreferredWeaponRange();
        float shipRadius = ship.getCollisionRadius();
        float shipX = ship.getLocation().x;
        float shipY = ship.getLocation().y;
        ShipwideAIFlags flags = ship.getAIFlags();
        boolean backingOff = flags != null && (flags.hasFlag(AIFlags.BACK_OFF)
                || flags.hasFlag(AIFlags.BACKING_OFF) || flags.hasFlag(AIFlags.RUN_QUICKLY));
        float fluxLevel = ship.getFluxLevel();
        boolean travelCandidate = !backingOff && fluxLevel <= 0.5f
                && shouldBoostForTravel(engines, flags, movementX, movementY, movementSquared);
        boolean travelSafe = travelCandidate;
        float travelThreatRange = TRAVEL_THREAT_RANGE;
        if (travelCandidate) {
            float horizon = getInDuration() + getActiveDuration() + getOutDuration();
            float boostTravel = SPEED_BONUS * horizon;
            Vector2f velocity = ship.getVelocity();
            travelThreatRange += boostTravel + (Math.abs(velocity.x) + Math.abs(velocity.y)) * horizon;
        }

        // 一次查询兼顾赶路与避让。敌机也会打断安全赶路，但近身威胁数只统计敌舰。
        ShipAPI nearestThreat = null;
        float nearestDistanceSquared = Float.MAX_VALUE;
        int nearbyThreats = 0;
        CollisionGridAPI grid = combat.getShipGrid();
        float scanRange = travelCandidate ? Math.max(FLEE_DISTANCE, travelThreatRange) : FLEE_DISTANCE;
        float queryDiameter = (scanRange + shipRadius) * 2f;
        Iterator<?> candidates = grid != null
                ? grid.getCheckIterator(ship.getLocation(), queryDiameter, queryDiameter)
                : combat.getShips().iterator();
        while (candidates.hasNext()) {
            if (!(candidates.next() instanceof ShipAPI other) || !isValidEnemy(other, combat)) {
                continue;
            }
            float offsetX = other.getLocation().x - shipX;
            float offsetY = other.getLocation().y - shipY;
            float distanceSquared = offsetX * offsetX + offsetY * offsetY;
            if (travelSafe) {
                float safeRange = travelThreatRange + shipRadius + other.getCollisionRadius();
                if (distanceSquared < safeRange * safeRange) {
                    travelSafe = false;
                }
            }
            if (other.isFighter()) {
                continue;
            }
            float threatRange = FLEE_DISTANCE + shipRadius + other.getCollisionRadius();
            if (distanceSquared >= threatRange * threatRange) {
                continue;
            }
            nearbyThreats++;
            if (distanceSquared < nearestDistanceSquared) {
                nearestDistanceSquared = distanceSquared;
                nearestThreat = other;
            }
        }

        // 受压或即将贴脸时，只沿已经远离威胁的方向加力。点积先判正负，再与方向余弦的平方比较。
        float hullLevel = ship.getHullLevel();
        if (nearestThreat != null) {
            float offsetX = nearestThreat.getLocation().x - shipX;
            float offsetY = nearestThreat.getLocation().y - shipY;
            float movementDot = movementX * offsetX + movementY * offsetY;
            float relativeX = ship.getVelocity().x - nearestThreat.getVelocity().x;
            float relativeY = ship.getVelocity().y - nearestThreat.getVelocity().y;
            float closeRange = preferredRange * 0.7f + shipRadius + nearestThreat.getCollisionRadius();
            boolean tooClose = nearestDistanceSquared < closeRange * closeRange
                    && relativeX * offsetX + relativeY * offsetY > 0f;
            boolean underPressure = hullLevel < FLEE_HULL_THRESHOLD || fluxLevel > 0.8f
                    || nearbyThreats >= 3 || backingOff;
            if ((underPressure || tooClose) && movementDot < 0f
                    && movementDot * movementDot > 0.1225f * movementSquared * nearestDistanceSquared) {
                return true;
            }
        }
        if (travelSafe) {
            return true;
        }

        // 追击要给主武器留出开火距离，并预测加速期间的相对位移，避免冲过目标。
        ShipAPI target = ship.getShipTarget();
        if (backingOff || hullLevel < FLEE_HULL_THRESHOLD || fluxLevel > 0.8f
                || !isValidEnemy(target, combat) || target.isFighter()) {
            return false;
        }
        float offsetX = target.getLocation().x - shipX;
        float offsetY = target.getLocation().y - shipY;
        float distanceSquared = offsetX * offsetX + offsetY * offsetY;
        float movementDot = movementX * offsetX + movementY * offsetY;
        if (distanceSquared <= CHASE_MIN_DISTANCE * CHASE_MIN_DISTANCE
                || distanceSquared >= CHASE_MAX_DISTANCE * CHASE_MAX_DISTANCE || movementDot <= 0f
                || movementDot * movementDot < 0.4225f * movementSquared * distanceSquared) {
            return false;
        }
        float boostTravel = SPEED_BONUS * (getActiveDuration() + getInDuration() * 0.5f);
        float preferredDistance = preferredRange + shipRadius + target.getCollisionRadius();
        float safeDistance = preferredDistance + Math.max(100f, boostTravel * 0.65f);
        if (distanceSquared <= safeDistance * safeDistance) {
            return false;
        }
        float horizon = getInDuration() + getActiveDuration();
        float predictedX = offsetX - (ship.getVelocity().x - target.getVelocity().x) * horizon;
        float predictedY = offsetY - (ship.getVelocity().y - target.getVelocity().y) * horizon;
        if (predictedX * offsetX + predictedY * offsetY <= 0f
                || predictedX * predictedX + predictedY * predictedY <= safeDistance * safeDistance) {
            return false;
        }
        // 最后一格尽量留给脱离。
        if (usesChargesOnActivate() && getCharges() <= 1) {
            float reserveDistance = preferredDistance + Math.max(400f, boostTravel);
            if (nearbyThreats > 1 || fluxLevel > 0.5f || hullLevel < 0.6f
                    || distanceSquared < reserveDistance * reserveDistance) {
                return false;
            }
        }
        return true;
    }

    // 赶路要满充能、朝目的地直行且剩余距离足够。用实际充能上限，计入系统使用次数加成。
    private boolean shouldBoostForTravel(ShipEngineControllerAPI engines, ShipwideAIFlags flags,
                                        float movementX, float movementY, float movementSquared) {
        if (!usesChargesOnActivate() || flags == null || !engines.isAccelerating()
                || engines.isTurningLeft() || engines.isTurningRight()) {
            return false;
        }
        int chargeCapacity = calcMaxCharges();
        if (chargeCapacity <= 0 || getCharges() < chargeCapacity) {
            return false;
        }
        ShipSystemAPI travelDrive = ship.getTravelDrive();
        if (travelDrive != null && travelDrive.isOn()) {
            return false;
        }
        Object destination = flags.getCustom(AIFlags.MOVEMENT_DEST);
        if (!(destination instanceof Vector2f destinationLocation)) {
            return false;
        }
        float offsetX = destinationLocation.x - ship.getLocation().x;
        float offsetY = destinationLocation.y - ship.getLocation().y;
        float distanceSquared = offsetX * offsetX + offsetY * offsetY;
        float movementDot = movementX * offsetX + movementY * offsetY;
        float minimumDistance = TRAVEL_MIN_DISTANCE + ship.getCollisionRadius();
        if (!Float.isFinite(distanceSquared) || distanceSquared <= minimumDistance * minimumDistance
                || movementDot <= 0f || movementDot * movementDot < 0.81f * movementSquared * distanceSquared) {
            return false;
        }
        Vector2f velocity = ship.getVelocity();
        float velocityDot = velocity.x * offsetX + velocity.y * offsetY;
        float speedSquared = velocity.x * velocity.x + velocity.y * velocity.y;
        if (velocityDot < 0f || velocityDot * velocityDot < 0.81f * speedSquared * distanceSquared) {
            return false;
        }
        float horizon = getInDuration() + getActiveDuration() + getOutDuration();
        float boostTravel = SPEED_BONUS * horizon;
        float safeDistance = minimumDistance + boostTravel;
        float predictedX = offsetX - velocity.x * horizon;
        float predictedY = offsetY - velocity.y * horizon;
        return predictedX * offsetX + predictedY * offsetY > 0f
                && predictedX * predictedX + predictedY * predictedY > safeDistance * safeDistance;
    }

    private boolean isValidEnemy(ShipAPI other, CombatEngineAPI combat) {
        int owner = ship.getOwner();
        return other != null && other != ship && other.isAlive() && !other.isHulk()
                && owner >= 0 && owner <= 1 && other.getOwner() == 1 - owner && combat.isEntityInPlay(other);
    }

    // 每秒按持续 DPS 加权估算射程。换装武器无需在这里登记槽位，只有导弹时用最远射程。
    private float getPreferredWeaponRange() {
        if (weaponRangeElapsed < WEAPON_RANGE_REFRESH_INTERVAL) {
            return cachedWeaponRange;
        }
        weaponRangeElapsed = 0f;
        float weightedRange = 0f;
        float totalWeight = 0f;
        float missileRange = 0f;
        for (WeaponAPI weapon : ship.getAllWeapons()) {
            if (weapon.isDecorative() || weapon.isDisabled() || weapon.hasAIHint(WeaponAPI.AIHints.PD_ONLY)
                    || (weapon.usesAmmo() && weapon.getAmmo() <= 0) || weapon.getRange() <= 0f) {
                continue;
            }
            if (weapon.getType() == WeaponAPI.WeaponType.MISSILE) {
                missileRange = Math.max(missileRange, weapon.getRange());
            } else if (weapon.getType() == WeaponAPI.WeaponType.BALLISTIC
                    || weapon.getType() == WeaponAPI.WeaponType.ENERGY) {
                float weight = Math.max(1f, weapon.getDerivedStats().getSustainedDps());
                weightedRange += weapon.getRange() * weight;
                totalWeight += weight;
            }
        }
        float weaponRange = totalWeight > 0f ? weightedRange / totalWeight : missileRange;
        cachedWeaponRange = Math.max(CHASE_MIN_DISTANCE, weaponRange * 0.9f);
        return cachedWeaponRange;
    }

    private void updateVisualEffects(float amount, float effectLevel) {
        if (Global.getCombatEngine() == null) {
            particleElapsed = 0f;
            return;
        }
        // 按 30 批/秒累计，不随帧率改变密度。卡顿时单帧最多补三批。
        particleElapsed = Math.min(particleElapsed + amount, PARTICLE_INTERVAL * MAX_PARTICLE_BATCHES_PER_FRAME);
        while (particleElapsed + 0.000001f >= PARTICLE_INTERVAL) {
            particleElapsed = Math.max(0f, particleElapsed - PARTICLE_INTERVAL);
            spawnEngineParticles(effectLevel);
        }
    }

    // 喷口位置、尺寸和方向来自 .ship 的 engineSlots，颜色取自引擎本身，无需另配尾焰贴图。
    private void spawnEngineParticles(float effectLevel) {
        ShipEngineControllerAPI engines = ship.getEngineController();
        if (engines == null || engines.isDisabled() || engines.isFlamedOut()) {
            return;
        }
        for (ShipEngineControllerAPI.ShipEngineAPI engine : engines.getShipEngines()) {
            if (engine.isActive() && !engine.isDisabled() && engine.getEngineSlot() != null) {
                float angle = engine.getEngineSlot().getAngle() + ship.getFacing();
                float length = engine.getEngineSlot().getLength() * 2f * effectLevel;
                spawnTrailParticles(engine.getLocation(), angle, length, engine.getEngineSlot().getWidth(),
                        effectLevel, engine);
            }
        }
    }

    private static final float PARTICLE_VEL_MIN = 0.25f;  // 粒子速度最小倍数
    private static final float PARTICLE_VEL_MAX = 0.5f;  // 粒子速度最大倍数
    private static final float PARTICLE_CONE_ANGLE = 30f;  // 粒子扩散角度
    private static final float PARTICLE_DURATION_MIN = 0.4f;  // 粒子最小持续时间
    private static final float PARTICLE_DURATION_MAX = 0.6f;  // 粒子最大持续时间

    // 粒子尺寸和速度的最小保底值
    private static final float PARTICLE_SIZE_MIN_FALLBACK = 1f;  // 粒子最小尺寸保底值
    private static final float PARTICLE_SPEED_MIN_FALLBACK = 200f;  // 粒子最小速度保底值

    private void spawnTrailParticles(Vector2f engineLoc, float angle, float length, float width, float effectLevel,
                                     ShipEngineControllerAPI.ShipEngineAPI engine) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Color engineColor = engine.getEngineColor();
        if (engineColor == null) {
            engineColor = Color.CYAN;
        }
        Color particleColor = new Color(engineColor.getRed() * (1f / 255f),
                engineColor.getGreen() * (1f / 255f), engineColor.getBlue() * (1f / 255f), effectLevel);
        float randomOffset = random.nextFloat() * PARTICLE_CONE_ANGLE - PARTICLE_CONE_ANGLE * 0.5f;
        float particleAngle = (float) Math.toRadians(angle + randomOffset);
        float baseSpeed = Math.max(length * 50f + 100f, PARTICLE_SPEED_MIN_FALLBACK);
        float velocity = (random.nextFloat() * (PARTICLE_VEL_MAX - PARTICLE_VEL_MIN) + PARTICLE_VEL_MIN)
                * baseSpeed;
        Vector2f particleVelocity = new Vector2f((float) Math.cos(particleAngle) * velocity,
                (float) Math.sin(particleAngle) * velocity);
        float engineAngle = (float) Math.toRadians(angle);
        Vector2f particleLocation = new Vector2f(engineLoc.x - (float) Math.cos(engineAngle),
                engineLoc.y - (float) Math.sin(engineAngle));
        float minSize = Math.max(width * 0.5f, PARTICLE_SIZE_MIN_FALLBACK);
        float particleSize = minSize * (1f + random.nextFloat() * 2f);
        float duration = PARTICLE_DURATION_MIN + random.nextFloat() * (PARTICLE_DURATION_MAX - PARTICLE_DURATION_MIN);
        Global.getCombatEngine().addHitParticle(particleLocation, particleVelocity, particleSize, effectLevel,
                duration, particleColor);
    }

    // 本机固定显示“紧急机动”。这些文案取自原背包及原简体中文文本表，可随模板直接替换。
    @Override
    public String getDisplayText() {
        return "紧急机动";
    }

    @Override
    public String getBriefText() {
        return "短时大幅提高速度";
    }

    @Override
    public String getStateText() {
        return switch (state) {
            case READY -> "就绪";
            case IN -> "启动中";
            case ACTIVE -> "增强中";
            case OUT -> "结束中";
            case COOLDOWN -> "冷却中";
        };
    }

    @Override
    public String getExtraInfoText() {
        if (!isOn()) {
            return null;
        }
        float level = getEffectLevel();
        // 沿用原 HUD 口径，OUT 时主推力读数归零，实际速度上限仍随进度条平滑回落。
        int speed = state == State.OUT ? 0 : (int) (SPEED_BONUS * level);
        return "速度+ " + speed + " 机动+ " + (int) (ACCELERATION_BONUS * level);
    }

    @Override
    public Color getHUDColor() {
        if (isOn()) {
            return Color.CYAN;
        }
        return isCooldown() ? Color.ORANGE : Color.GREEN;
    }

    @Override
    public float getBarFill() {
        return isCooldown() ? 1f - getStateCompleteRatio() : getEffectLevel();
    }

    @Override
    public float getStateCompleteRatio() {
        if (stateInterval == null) {
            return 0f;
        }
        float duration = stateInterval.getIntervalDuration();
        if (duration <= 0f) {
            return 1f;
        }
        if (duration != cachedStateDuration) {
            cachedStateDuration = duration;
            cachedStateReciprocal = 1f / duration;
        }
        return Math.max(0f, Math.min(1f, stateInterval.getElapsed() * cachedStateReciprocal));
    }
}
