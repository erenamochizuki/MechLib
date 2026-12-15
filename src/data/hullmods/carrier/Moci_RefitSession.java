package data.hullmods.carrier;

import data.hullmods.module.Moci_ModuleCollisionSync;

import java.util.ArrayList;
import java.util.List;

import org.lwjgl.util.vector.Vector2f;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.CollisionClass;
import com.fs.starfarer.api.combat.ShipAIConfig;
import com.fs.starfarer.api.combat.ShipAIPlugin;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.combat.entities.Ship.ShipAIWrapper;

import data.scripts.combat.Moci_CollisionStateManager;
import data.scripts.util.Moci_AIRestoreUtil;
import data.scripts.util.Moci_TravelDriveControl;

/** 独立管理一次整备流程，不依赖舰船当前安装的 AI 持续运行。 */
public final class Moci_RefitSession {
    public static final String DATA_KEY = "Moci_RefitSession";
    public static final String LANDING_ABORT_REASON_KEY = "Moci_LandingAbortReason";
    private static final String LANDING_COLLISION_ID = "Moci_LandingAI";
    private static final String REPAIR_COLLISION_ID = "Moci_RefitSession";
    private static final float LAUNCH_FIRE_DELAY = 1.5f;
    // 降落检测按全局战斗模拟时间（秒）计时，受全局时间倍率影响，暂停不计时。
    // 同一帧多次检查不会重复累计时间；此处不按现实时间或单船时间倍率计时。
    // 启动宽限：从调用 beginLandingAnimation() 起，允许原生降落状态延迟出现的时间。
    // 原生实现通常立即置为降落状态；这里留 2 秒兼容余量。需要调整启动宽限时修改此值。
    private static final float LANDING_START_GRACE_SECONDS = 2f;
    // 整备移交宽限：从首次检测到动画完成起，等待降落 AI 调用 startRepair() 的最长时间。
    // 正常流程也可能跨两次 AI 更新；留 2 秒容纳较慢的调度，避免 0.5 秒过早中止。
    // 需要调整移交宽限时修改此值；该值不控制整备耗时，也不延长下方的动画总超时。
    private static final float LANDING_HANDOFF_GRACE_SECONDS = 2f;
    // 动画总超时：从触发原生动画起，等待动画完成的最长时间，与上述两个宽限分别判定。
    // 正常时间倍率下原生动画约 3 秒；这里给 6 秒。此处使用全局时间，单船时间减速需另行适配。
    private static final float LANDING_ANIMATION_TIMEOUT_SECONDS = 6f;

    private enum Stage { APPROACHING, REPAIRING, LAUNCHING, CLOSED }

    private final ShipAPI ship;
    private final ShipAIPlugin originalAI;
    private final ShipAIConfig originalConfig;
    private final SavedState savedShip;
    private final List<SavedState> savedModules = new ArrayList<SavedState>();
    private Moci_RepairBayScript.Moci_RepairBay bay;
    private Moci_RepairBayScript.Moci_RepairBayStatus reservedBayStatus;
    private ShipAIPlugin installedAI;
    private Moci_LandingAI controller;
    private Stage stage = Stage.APPROACHING;
    private boolean controlsChanged;
    private boolean withdrawAfterPhase;
    private float launchStartedAt;
    private boolean landingAnimationStarted;
    private boolean landingAnimationObserved;
    private float landingAnimationStartedAt;
    private float landingAnimationFinishedAt = -1f;

    private Moci_RefitSession(ShipAPI ship) {
        this.ship = ship;
        originalAI = ship.getShipAI();
        originalConfig = originalAI != null ? originalAI.getConfig() : null;
        savedShip = new SavedState(ship);
        for (ShipAPI module : Moci_RepairBayScript.getRepairableParts(ship)) {
            if (module != ship) savedModules.add(new SavedState(module));
        }
        Moci_MobileSuitRepairTracker tracker = Moci_MobileSuitRepairTracker.get(ship);
        if (tracker != null) bay = tracker.getBay();
        reservedBayStatus = getBayStatus();
    }

    public static Moci_RefitSession get(ShipAPI ship) {
        if (ship == null) return null;
        Object existing = ship.getCustomData().get(DATA_KEY);
        return existing instanceof Moci_RefitSession ? (Moci_RefitSession) existing : null;
    }

    public static Moci_RefitSession getOrCreate(ShipAPI ship) {
        if (ship == null) return null;
        Moci_RefitSession session = get(ship);
        if (session == null || !session.isActive()) {
            session = new Moci_RefitSession(ship);
            ship.setCustomData(DATA_KEY, session);
        }
        return session;
    }

    public boolean isActive() {
        return stage != Stage.CLOSED;
    }

    void beginApproach(Moci_RepairBayScript.Moci_RepairBay target, Moci_LandingAI landingAI) {
        bay = target;
        reservedBayStatus = getBayStatus();
        controller = landingAI;
        stage = Stage.APPROACHING;
        Moci_MobileSuitRepairTracker.getOrCreate(ship).beginApproach(target.getShip(), target);
        ship.setCustomData("Moci_LandingAIActive", true);
    }

    /** ShipAPI 可能包装自定义 AI，因此保存实际安装的包装对象，用于判断 AI 是否被替换。 */
    void bindInstalledAI() {
        installedAI = ship.getShipAI();
    }

    public ShipAIConfig getRestoreAIConfig() {
        return originalConfig;
    }

    /** 即使导航 AI 已被移除或替换，船体改造仍会调用此方法推进并清理整备流程。 */
    public void advance() {
        if (!isActive()) return;
        if (!ship.isAlive() || ship.isHulk()
                || (Global.getCombatEngine() != null && !Global.getCombatEngine().isEntityInPlay(ship))) {
            abort(false);
            return;
        }
        if (stage == Stage.LAUNCHING) {
            // 母舰移除后，机体上的观察器也可能被清理。只在观察器缺失时启用超时兜底。
            if (!ship.hasListenerOfClass(Moci_RepairBayScript.Moci_LaunchAnimationObserver.class)
                    && combatTime() - launchStartedAt >= Moci_RepairBayScript.LAUNCH_ANIM_OBSERVER_TIMEOUT) {
                Moci_RepairBayScript.markLaunchAnimationFinished(ship, "launch_timeout_recovery");
                finishLaunch();
            }
            return;
        }
        // 已经入舱时，母舰离场必须先执行紧急出舱，不能因撤退命令抢先中止。
        boolean carrierValid = reservedBayStatus != null && reservedBayStatus.hasValidHost(ship);
        if (stage == Stage.REPAIRING && !carrierValid && reservedBayStatus != null && reservedBayStatus.rs == ship
                && reservedBayStatus.isOccupied()) {
            reservedBayStatus.emergencyRelease();
            return;
        }
        if (!carrierValid || getBayStatus() != reservedBayStatus) {
            abort(true);
            return;
        }
        if (bay.getShip().isPhased()) {
            if (stage == Stage.APPROACHING) abort(true);
            else {
                withdrawAfterPhase |= Moci_RefitPolicy.isWithdrawing(ship);
                maintainRepairState();
            }
            return;
        }
        if (withdrawAfterPhase && reservedBayStatus.rs == ship) {
            reservedBayStatus.forceFinishRepair();
            return;
        }
        if (Moci_RefitPolicy.isWithdrawing(ship)) {
            abort(true);
            return;
        }
        if (installedAI != null && ship.getShipAI() != installedAI) {
            // 保留玩家手动控制，或其他功能替换的新 AI，不用旧 AI 覆盖它们。
            if (landingAnimationStarted) {
                ship.setCustomData(LANDING_ABORT_REASON_KEY,
                        ship.getShipAI() == null ? "manual_control_takeover" : "landing_ai_replaced");
            }
            abort(false);
            return;
        }
        if (installedAI == null && controller != null && ship.getShipAI() == null) {
            if (landingAnimationStarted) ship.setCustomData(LANDING_ABORT_REASON_KEY, "manual_control_takeover");
            abort(false);
            return;
        }
        advanceLandingAnimation();
    }

    /** 导航 AI 停止更新时，船体改造仍会推进此检测，避免舰船永久卡在降落状态。 */
    private void advanceLandingAnimation() {
        if (stage != Stage.APPROACHING || !landingAnimationStarted) return;
        float elapsed = Math.max(0f, combatTime() - landingAnimationStartedAt);
        if (ship.isLanding()) {
            landingAnimationObserved = true;
            if (ship.isFinishedLanding()) {
                if (landingAnimationFinishedAt < 0f) {
                    landingAnimationFinishedAt = combatTime();
                } else if (combatTime() - landingAnimationFinishedAt >= LANDING_HANDOFF_GRACE_SECONDS) {
                    // AI 虽仍安装但已停止推进时，也要释放动画结束后仍未进入整备的舰船。
                    abortLandingAnimation("native_landing_handoff_timeout");
                }
                return;
            }
        } else if (landingAnimationObserved || elapsed >= LANDING_START_GRACE_SECONDS) {
            // 曾经进入降落状态后又消失，视为中途被打断，直接中止；启动宽限只用于从未进入的情况。
            abortLandingAnimation(landingAnimationObserved
                    ? "native_landing_interrupted" : "native_landing_not_started");
            return;
        }
        if (elapsed >= LANDING_ANIMATION_TIMEOUT_SECONDS) {
            abortLandingAnimation("native_landing_timeout");
        }
    }

    private void abortLandingAnimation(String reason) {
        // 清理后保留本次中断原因，等下一次开始降落动画时再清除。
        ship.setCustomData(LANDING_ABORT_REASON_KEY, reason);
        abort(true);
    }

    private float combatTime() {
        return Global.getCombatEngine() != null
                ? Global.getCombatEngine().getTotalElapsedTime(false) : 0f;
    }

    boolean isLandingAnimationComplete() {
        return stage == Stage.APPROACHING && landingAnimationStarted
                && ship.isLanding() && ship.isFinishedLanding();
    }

    void maintainApproachCollision() {
        if (stage == Stage.APPROACHING) {
            Moci_CollisionStateManager.getInstance().setCollisionModifier(
                    ship, LANDING_COLLISION_ID, 300, CollisionClass.FIGHTER);
        }
    }

    void beginLandingAnimation() {
        if (!isActive() || landingAnimationStarted || bay == null) return;
        landingAnimationStarted = true;
        landingAnimationStartedAt = combatTime();
        ship.removeCustomData(LANDING_ABORT_REASON_KEY);
        ship.beginLandingAnimation(bay.getShip());
        landingAnimationObserved = ship.isLanding();
        Moci_RepairBayScript.markLandingAnimationStarted(ship, bay, true);
        for (SavedState saved : savedModules) {
            ShipAPI module = saved.ship;
            if (!Moci_RepairBayScript.isAttachedLivingPart(ship, module)) continue;
            saved.landingStarted = true;
            module.beginLandingAnimation(bay.getShip());
            if (module.getVariant() != null
                    && module.getVariant().hasHullMod("Moci_module_collision_controller")) {
                saved.beginRepairHiding();
            }
        }
        lockLandingControls();
    }

    void lockLandingControls() {
        if (!isActive()) return;
        // 接近期间其他效果仍可能改变控制权，只在首次接管时保存一次。
        if (!controlsChanged) savedShip.captureLandingControls();
        controlsChanged = true;
        ship.setControlsLocked(true);
        ship.setShipSystemDisabled(true);
        ship.setInvalidTransferCommandTarget(true);
    }

    public void enterRepair() {
        if (!isActive() || stage == Stage.LAUNCHING) return;
        Moci_MobileSuitRepairTracker tracker = Moci_MobileSuitRepairTracker.getOrCreate(ship);
        if (bay == null) bay = tracker.getBay();
        if (reservedBayStatus == null) reservedBayStatus = getBayStatus();
        if (stage != Stage.REPAIRING) savedShip.captureRepairControls();
        stage = Stage.REPAIRING;
        tracker.beginRepair(bay != null ? bay.getShip() : tracker.getCarrier(), bay);
        Moci_RepairBayScript.clearLaunchAnimationMarkers(ship);
        maintainRepairState();
    }

    public void maintainRepairState() {
        if (stage != Stage.REPAIRING) return;
        lockLandingControls();
        ship.setDefenseDisabled(true);
        ship.setPhased(true);
        Moci_CollisionStateManager.getInstance().setCollisionModifier(
                ship, REPAIR_COLLISION_ID, 400, CollisionClass.NONE);
        if (ship.getSystem() != null && (ship.getSystem().isOn() || ship.getSystem().isActive()
                || ship.getSystem().isChargeup() || ship.getSystem().isChargedown())) {
            ship.getSystem().deactivate();
        }
    }

    /** 开始一次起飞；动画结束后，由整备湾的起飞观察器调用 finishLaunch 完成收尾。 */
    public void beginLaunch(ShipAIConfig fallbackConfig) {
        if (!isActive() || stage == Stage.LAUNCHING) return;
        stage = Stage.LAUNCHING;
        launchStartedAt = combatTime();
        if (controller != null) controller.sessionFinished();
        Moci_MobileSuitRepairTracker tracker = Moci_MobileSuitRepairTracker.getOrCreate(ship);
        tracker.beginTakeoff(bay != null ? bay.getShip() : tracker.getCarrier(), bay);
        restoreOwnedState(false);
        // 只有出舱淡入会写 extraAlpha2。此时再取值，避免复活接近时的临时隐身。
        savedShip.beginFade();
        for (SavedState saved : savedModules) {
            if (Moci_RepairBayScript.isAttachedLivingPart(ship, saved.ship)) saved.beginFade();
        }
        clearActiveData();
        if (Global.getCombatEngine() != null && Global.getCombatEngine().getPlayerShip() == ship
                && bay != null && ship.getShipTarget() == bay.getShip()) {
            ship.setShipTarget(null);
        }
        ship.removeListenerOfClass(Moci_RepairBayScript.Moci_AnimationLanding.class);
        Moci_RepairBayScript.markLaunchAnimationStarted(ship, "refit_session_launch");
        ship.setAnimatedLaunch();
        for (SavedState saved : savedModules) {
            if (Moci_RepairBayScript.isAttachedLivingPart(ship, saved.ship)) saved.ship.setAnimatedLaunch();
        }
        Global.getSoundPlayer().playSound("fighter_takeoff", 1f, 1f, ship.getLocation(), new Vector2f());
        // 释放泊位时，不覆盖已被玩家移除或被其他功能替换的 AI。
        if (ship.getShipAI() != null && (installedAI == null || ship.getShipAI() == installedAI)) {
            restoreAI(fallbackConfig);
        }
        if (ship.getShipAI() != null) ship.getShipAI().setDoNotFireDelay(LAUNCH_FIRE_DELAY);
        tracker.markTakingOff();
    }

    public void finishLaunch() {
        if (stage != Stage.LAUNCHING) return;
        ship.removeListenerOfClass(Moci_RepairBayScript.Moci_AnimationLaunch.class);
        ship.removeListenerOfClass(Moci_RepairBayScript.Moci_LaunchAnimationObserver.class);
        finishFade();
        releaseReservation();
        stage = Stage.CLOSED;
        Moci_MobileSuitRepairTracker.getOrCreate(ship).markCompleted();
        removeSessionReference();
    }

    public void abort() {
        abort(true);
    }

    public void abort(boolean restoreAI) {
        if (!isActive()) return;
        boolean wasLaunching = stage == Stage.LAUNCHING;
        stage = Stage.CLOSED;
        if (controller != null) controller.sessionFinished();
        ship.removeListenerOfClass(Moci_RepairBayScript.Moci_AnimationLanding.class);
        ship.removeListenerOfClass(Moci_RepairBayScript.Moci_AnimationLaunch.class);
        ship.removeListenerOfClass(Moci_RepairBayScript.Moci_LaunchAnimationObserver.class);
        if (wasLaunching) finishFade();
        else restoreOwnedState(true);
        releaseReservation();
        clearActiveData();
        clearAnimationData();
        if (restoreAI && installedAI != null && ship.getShipAI() == installedAI && ship.isAlive()) {
            restoreAI(originalConfig);
        }
        Moci_MobileSuitRepairTracker.getOrCreate(ship).markAborted();
        removeSessionReference();
    }

    private void restoreAI(ShipAIConfig fallbackConfig) {
        ShipAIPlugin unwrapped = originalAI;
        while (unwrapped instanceof ShipAIWrapper) {
            unwrapped = ((ShipAIWrapper) unwrapped).getAI();
        }
        ShipAIPlugin savedAI = unwrapped instanceof Moci_LandingAI ? null : originalAI;
        Moci_AIRestoreUtil.restoreSavedOrDefaultAI(ship, savedAI,
                fallbackConfig != null ? fallbackConfig : originalConfig);
    }

    private void restoreOwnedState(boolean abortAnimation) {
        if (abortAnimation && landingAnimationStarted) {
            if (ship.isLanding()) ship.abortLanding();
            for (SavedState saved : savedModules) {
                if (saved.landingStarted && Moci_RepairBayScript.isAttachedLivingPart(ship, saved.ship)
                        && saved.ship.isLanding()) saved.ship.abortLanding();
            }
        }
        if (controlsChanged) {
            savedShip.restoreControlState();
            controlsChanged = false;
        }
        Moci_CollisionStateManager manager = Moci_CollisionStateManager.getInstance();
        manager.removeCollisionModifier(ship, REPAIR_COLLISION_ID);
        manager.removeCollisionModifier(ship, LANDING_COLLISION_ID);
        // 受管的临时碰撞由管理器按现存优先级恢复，不能重新写回过期的修改器。
        savedShip.restoreCollision(manager);
        for (SavedState saved : savedModules) {
            if (Moci_RepairBayScript.isAttachedLivingPart(ship, saved.ship)) saved.restoreCollision(manager);
        }
        for (SavedState saved : savedModules) saved.finishRepairHiding(ship);
        Moci_TravelDriveControl.stopTravelDrive(ship);
    }

    void advanceFade(float brightness) {
        if (stage != Stage.LAUNCHING) return;
        savedShip.fade(brightness);
        for (SavedState saved : savedModules) {
            if (Moci_RepairBayScript.isAttachedLivingPart(ship, saved.ship)) saved.fade(brightness);
            else saved.finishFade();
        }
    }

    private void finishFade() {
        savedShip.finishFade();
        for (SavedState saved : savedModules) saved.finishFade();
    }

    private Moci_RepairBayScript.Moci_RepairBayStatus getBayStatus() {
        if (bay == null || bay.getShip() == null) return null;
        Moci_RepairBayScript script = Moci_RepairBayScript.getInstance(bay.getShip());
        return script != null ? script.getBay(bay) : null;
    }

    private void releaseReservation() {
        if (reservedBayStatus != null) {
            reservedBayStatus.releaseReservation(ship);
            reservedBayStatus = null;
        }
    }

    private void clearActiveData() {
        ship.setCustomData("Moci_LandingAIActive", false);
        ship.removeCustomData("Moci_ActiveRefitReason");
        ship.removeCustomData("Moci_LastLandingPosition");
        ship.removeCustomData("Moci_StuckTimer");
    }

    private void clearAnimationData() {
        Moci_RepairBayScript.clearLaunchAnimationMarkers(ship);
        ship.removeCustomData(Moci_RepairBayScript.LANDING_ANIM_STARTED_KEY);
        ship.removeCustomData(Moci_RepairBayScript.LANDING_ANIM_FINISHED_KEY);
        ship.removeCustomData(Moci_RepairBayScript.LANDING_ANIM_FINISH_REASON_KEY);
    }

    private void removeSessionReference() {
        if (get(ship) == this) ship.removeCustomData(DATA_KEY);
    }

    private static final class SavedState {
        final ShipAPI ship;
        final CollisionClass collision;
        private boolean controlsLocked, systemDisabled, invalidTransferTarget;
        private boolean defenseDisabled;
        private boolean phased, repairControls;
        private boolean landingStarted;
        private float extraAlpha;
        private float fadeAlpha, lastFadeAlpha;
        private boolean fading;

        SavedState(ShipAPI ship) {
            this.ship = ship;
            collision = ship.isPhased() || Moci_CollisionStateManager.getInstance().hasActiveModifier(ship)
                    ? null : ship.getCollisionClass();
        }

        void beginRepairHiding() {
            if (Boolean.TRUE.equals(ship.getCustomData().get(Moci_ModuleCollisionSync.MODULE_REPAIRING_KEY))) return;
            extraAlpha = ship.getExtraAlphaMult();
            Moci_ModuleCollisionSync.startRepairingHiding(ship, this);
        }

        void finishRepairHiding(ShipAPI root) {
            if (!Moci_ModuleCollisionSync.ownsRepairHiding(ship, this)) return;
            if (ship.isLanding() && !Moci_RepairBayScript.isAttachedLivingPart(root, ship)) ship.abortLanding();
            Moci_ModuleCollisionSync.endRepairingHiding(ship);
            // 初次弹射的计时器独立推进。只有它也已结束时才归还透明度。
            if (ship.getCustomData().get(Moci_ModuleCollisionSync.MODULE_HIDE_TIMER_KEY) instanceof Float timer && timer > 0f) return;
            Object original = ship.getCustomData().get(Moci_ModuleCollisionSync.MODULE_HIDE_ALPHA_KEY);
            if (ship.getExtraAlphaMult() == 0f) ship.setExtraAlphaMult(original instanceof Number n ? n.floatValue() : extraAlpha);
            ship.removeCustomData(Moci_ModuleCollisionSync.MODULE_HIDE_ALPHA_KEY);
        }

        void captureLandingControls() {
            controlsLocked = ship.controlsLocked();
            systemDisabled = ship.isShipSystemDisabled();
            invalidTransferTarget = ship.isInvalidTransferCommandTarget();
        }

        void captureRepairControls() {
            repairControls = true;
            defenseDisabled = ship.isDefenseDisabled();
            phased = ship.isPhased();
        }

        void restoreControlState() {
            ship.setControlsLocked(controlsLocked);
            ship.setShipSystemDisabled(systemDisabled);
            ship.setInvalidTransferCommandTarget(invalidTransferTarget);
            if (repairControls) {
                ship.setDefenseDisabled(defenseDisabled);
                ship.setPhased(phased);
            }
        }

        void restoreCollision(Moci_CollisionStateManager manager) {
            if (ship.isPhased()) ship.setCollisionClass(CollisionClass.NONE);
            else if (collision != null && !manager.hasActiveModifier(ship)) {
                if (ship.getCollisionClass() != CollisionClass.NONE || repairControls || landingStarted) ship.setCollisionClass(collision);
            }
        }

        void beginFade() {
            fadeAlpha = lastFadeAlpha = ship.getExtraAlphaMult2();
            fading = fadeAlpha > 0f;
        }

        void fade(float brightness) {
            if (!fading) return;
            // 其它效果已接手透明度，后续淡入与收尾都不覆盖它。
            if (ship.getExtraAlphaMult2() != lastFadeAlpha) {
                fading = false;
                return;
            }
            lastFadeAlpha = fadeAlpha * brightness;
            ship.setExtraAlphaMult2(lastFadeAlpha);
        }

        void finishFade() {
            if (fading && ship.getExtraAlphaMult2() == lastFadeAlpha) ship.setExtraAlphaMult2(fadeAlpha);
            fading = false;
        }
    }
}
