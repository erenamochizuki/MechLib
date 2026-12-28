package data.shipsystems.scripts.travel;

import data.scripts.util.Moci_TextLoader;
import java.awt.Color;

import org.lazywizard.lazylib.MathUtils;
import org.lazywizard.lazylib.VectorUtils;
import org.lazywizard.lazylib.combat.CombatUtils;
import org.lwjgl.util.vector.Vector2f;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.BoundsAPI;
import com.fs.starfarer.api.combat.BoundsAPI.SegmentAPI;
import com.fs.starfarer.api.combat.CollisionClass;
import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.WeaponAPI.WeaponType;
import com.fs.starfarer.api.impl.combat.BaseShipSystemScript;
import com.fs.starfarer.api.loading.WeaponSlotAPI;
import com.fs.starfarer.api.plugins.ShipSystemStatsScript;
import com.fs.starfarer.api.util.Misc;

import java.util.List;
import data.hullmods.carrier.Moci_LandingSequence;
import data.hullmods.module.Moci_ModuleCollisionSync;
import org.moci.mechlib.api.AuraManager;
import data.scripts.combat.Moci_LaunchLifecycle;
import data.scripts.combat.Moci_LaunchLifecycle.Reservation;
import data.scripts.util.Moci_TravelDriveControl;

/**
 * Moci模组 - 母舰起飞旅行驱动系统
 * 
 * 主要功能：
 * 1. 检测附近的航母并从中起飞
 * 2. 根据舰船舰级匹配合适的载机平台
 * 3. 动态调整舰船速度和加速度
 * 4. 管理起飞动画和音效
 * 5. 智能计算起飞位置，避免卡在航母内部
 * 
 * 舰级匹配规则：
 * - 护卫舰：只能在驱逐舰以上的载机起飞
 * - 驱逐舰：只能在巡洋舰以上的载机起飞
 * - 巡洋舰：只能在主力舰上起飞
 * - 主力舰：不能使用此系统起飞
 * 
 * @author Moci
 */
public class Moci_MSLaunchTravelDrive extends BaseShipSystemScript {
    private static final float CARRIER_QUERY_MARGIN = 5000f;
    private static final boolean ENABLE_DEBUG_LOGS = false;
    private static final String LOG_PREFIX = "[MOCI_LAUNCH] ";

    // 巡航驱动脚本与即时起飞时创建的临时脚本共用船上的完成标记。
    private static final String LAUNCHED_KEY = "moci_mslaunch_completed";

    // 载机航母引用
    private ShipAPI carrier;

    // 起飞计时器存储键（存储在舰船的customData中）
    // 用于碰撞管理和槽位释放，2秒后两者都会被处理
    public static final String LAUNCH_TIMER_KEY = "moci_mslaunch_timer";
    
    // 起飞后的持续时间（秒）- 2秒后恢复碰撞并释放槽位
    public static final float LAUNCH_DURATION = 2f;
    
    // 是否启用安全起飞位置计算（用于测试碰撞管理器）
    private static final boolean ENABLE_SAFE_LAUNCH_POSITION = false;

    // 起飞记忆：Carrier/Slot/位置, 供后续复用
    public static final String MEMORY_CARRIER_KEY = "moci_launch_memory_carrier_id";
    public static final String MEMORY_SLOT_KEY = "moci_launch_memory_slot_id";
    public static final String MEMORY_POSITION_KEY = "moci_launch_memory_position";

    /**
     * 系统主要逻辑处理方法
     * 
     * @param stats       舰船属性统计对象
     * @param id          系统唯一标识符
     * @param state       系统当前状态
     * @param effectLevel 效果强度等级 (0.0-1.0)
     */
    public void apply(MutableShipStatsAPI stats, String id, State state, float effectLevel) {
        if (Global.getCombatEngine() == null || Global.getCombatEngine().isPaused()
                || !(stats.getEntity() instanceof ShipAPI)) return;
        ShipAPI ship = (ShipAPI) stats.getEntity();
        boolean launched = Boolean.TRUE.equals(ship.getCustomData().get(LAUNCHED_KEY));
        boolean retreating = ship.isRetreating() || ship.isDirectRetreat();
        if (launched && !retreating) {
            Moci_TravelDriveControl.stopTravelDrive(ship);
            unapply(stats, id);
            return;
        }
        boolean standardDeploy = ship.getFacing() == (ship.getOwner() == 1 ? 270f : 90f);
        boolean alreadyDone = Boolean.TRUE.equals(Global.getCombatEngine().getCustomData()
                .get("moci_carrierDeployDone_" + ship.getId()));
        if (!retreating && standardDeploy && !alreadyDone && !ship.isLanding()
                && beginLaunchSequence(ship)) {
            unapply(stats, id);
            return;
        }
        // 无法从母舰部署，或舰船确实正在撤退时，使用正常的巡航推进效果。
        if (state == ShipSystemStatsScript.State.OUT) {
            stats.getMaxSpeed().unmodify(id);
        } else {
            stats.getMaxSpeed().modifyFlat(id, 600f * effectLevel);
            stats.getAcceleration().modifyFlat(id, 600f * effectLevel);
        }
        Global.getCombatEngine().getCustomData().put("moci_carrierDeployDone_" + ship.getId(), true);
    }

    /**
     * 计算安全的起飞位置，避免卡在航母内部
     * 修正边界计算逻辑，参考RiftCascadeEffect的正确实现
     * 
     * @param ship        起飞的舰船
     * @param carrier     航母
     * @param originalLoc 原始起飞位置
     * @return 调整后的安全起飞位置
     */
    private Vector2f calculateSafeLaunchPosition(ShipAPI ship, ShipAPI carrier, Vector2f originalLoc) {
        // 如果舰船已经是战机碰撞，不需要调整位置
        if (ship.getCollisionClass() == CollisionClass.FIGHTER) {
            return originalLoc;
        }
        // 计算从航母中心指向原始位置的方向和距离
        Vector2f carrierLoc = carrier.getLocation();
        // 如果原始位置就是航母中心（没有找到起飞湾的情况），随机选择一个方向
        float angle;
        float distanceFromCenter = Misc.getDistance(carrierLoc, originalLoc);
        if (distanceFromCenter < 10f) {
            // 原始位置太接近航母中心，随机选择一个方向
            angle = (float) Math.random() * 360f;
        } else {
            angle = Misc.getAngleInDegrees(carrierLoc, originalLoc);
        }
        
        // 如果原始位置已经在航母外部足够远，直接使用
        float carrierRadius = carrier.getCollisionRadius();
        float safeDistance = ship.getCollisionRadius() + 50f; // 额外50单位安全距离
        
        if (distanceFromCenter >= carrierRadius + safeDistance) {
            return originalLoc;
        }

        // 先计算圆形基准位置（参考RiftCascadeEffect的actualRadius计算）
        Vector2f direction = Misc.getUnitVectorAtDegreeAngle(angle);
        float actualRadius = carrierRadius + 30f + 50f * (float) Math.random(); // 仿照RiftCascadeEffect的逻辑
        direction.scale(actualRadius);
        Vector2f circularPos = new Vector2f();
        Vector2f.add(carrierLoc, direction, circularPos);

        // 尝试使用航母的精确边界来优化位置
        BoundsAPI bounds = carrier.getExactBounds();
        if (bounds != null) {
            // 找到边界上最接近圆形基准位置的点（参考RiftCascadeEffect逻辑）
            Vector2f bestBoundaryPoint = null;
            float bestDist = Float.MAX_VALUE;

            for (SegmentAPI segment : bounds.getSegments()) {
                // 将边界点从舰船局部坐标转换为世界坐标
                Vector2f worldP1 = new Vector2f(segment.getP1());
                Vector2f worldP2 = new Vector2f(segment.getP2());
                
                // 应用舰船的朝向和位置变换
                VectorUtils.rotate(worldP1, carrier.getFacing(), worldP1);
                VectorUtils.rotate(worldP2, carrier.getFacing(), worldP2);
                Vector2f.add(worldP1, carrierLoc, worldP1);
                Vector2f.add(worldP2, carrierLoc, worldP2);
                
                // 检查转换后的世界坐标点，找到最接近圆形基准位置的边界点
                float dist1 = Misc.getDistance(worldP1, circularPos);
                float dist2 = Misc.getDistance(worldP2, circularPos);

                if (dist1 < bestDist) {
                    bestDist = dist1;
                    bestBoundaryPoint = new Vector2f(worldP1);
                }
                if (dist2 < bestDist) {
                    bestDist = dist2;
                    bestBoundaryPoint = new Vector2f(worldP2);
                }
            }

            if (bestBoundaryPoint != null) {
                // 从边界点向圆形基准位置方向偏移安全距离（参考RiftCascadeEffect）
                Vector2f dir = Misc.getUnitVectorAtDegreeAngle(
                        Misc.getAngleInDegrees(bestBoundaryPoint, circularPos));
                dir.scale(safeDistance * 0.9f); // 使用0.9倍安全距离，避免过远
                Vector2f safePos = new Vector2f();
                Vector2f.add(bestBoundaryPoint, dir, safePos);
                

                return safePos;
            }
        }

        // 如果无法获取精确边界，使用圆形计算
        return circularPos;
    }

    private static boolean finitePosition(Vector2f location) {
        return location != null && Float.isFinite(location.x) && Float.isFinite(location.y);
    }

    /**
     * 取消系统效果，恢复舰船属性到默认状态
     * 
     * @param stats 舰船属性统计对象
     * @param id    系统唯一标识符
     */
    public void unapply(MutableShipStatsAPI stats, String id) {
        // 移除所有属性修改
        stats.getMaxSpeed().unmodify(id);
        stats.getMaxTurnRate().unmodify(id);
        stats.getTurnAcceleration().unmodify(id);
        stats.getAcceleration().unmodify(id);
        stats.getDeceleration().unmodify(id);
    }

    /**
     * 获取系统状态显示信息
     * 
     * @param index       状态索引
     * @param state       系统状态
     * @param effectLevel 效果等级
     * @return 状态数据对象
     */
    public StatusData getStatusData(int index, State state, float effectLevel) {
        if (index == 0) {
            return new StatusData(Moci_TextLoader.getText("code_Moci_MSLaunchTravelDrive", "t001", "起飞中.."), false);
        }
        return null;
    }

    /**
     * 获取附近可用的载机
     * 
     * @param ship    当前舰船
     * @return 可用的载机，如果没有则返回null
     */
    private ShipAPI getRandomCarrier(ShipAPI ship) {
        String remembered = Moci_LandingSequence.getRememberedLandingCarrierId(ship);
        ShipAPI[] preferred = {null};
        ShipAPI[] fallback = {null};
        AuraManager.forEachBroadPhase(ship, 20000f, CARRIER_QUERY_MARGIN,
                (source, candidate) -> !candidate.isShuttlePod(), candidate -> {
                    float radius = 20000f + candidate.getCollisionRadius();
                    if (Misc.getDistanceSq(ship.getLocation(), candidate.getLocation()) > radius * radius
                            || !canLaunchFrom(ship, candidate)) return;
                    if (preferred[0] == null && (remembered == null || remembered.equals(candidate.getId()))) {
                        preferred[0] = candidate;
                    } else if (fallback[0] == null) {
                        fallback[0] = candidate;
                    }
                });
        return preferred[0] != null ? preferred[0] : fallback[0];
    }

    private static boolean canLaunchFrom(ShipAPI ship, ShipAPI carrier) {
        if (carrier == ship || carrier.getOwner() != ship.getOwner() || carrier.isFighter()
                || (carrier.isAlly() && !ship.isAlly()) || !Moci_LaunchLifecycle.hasCapacity(carrier)) return false;
        if (ship.isCapital() || (ship.isCruiser() && !carrier.isCapital())
                || (ship.isDestroyer() && (carrier.isDestroyer() || carrier.isFrigate()))
                || (ship.isFrigate() && carrier.isFrigate())) return false;
        List<String> builtIns = carrier.getHullSpec().getBuiltInWings();
        return builtIns == null || carrier.getNumFighterBays() > builtIns.size()
                || !carrier.getLaunchBaysCopy().isEmpty();
    }

    private WeaponSlotAPI getMemoryWeaponSlot(ShipAPI ship, ShipAPI carrier) {
        if (ship == null || carrier == null) {
            return null;
        }

        String rememberedCarrierId = Moci_LandingSequence.getRememberedLandingCarrierId(ship);
        String rememberedSlotId = Moci_LandingSequence.getRememberedLandingBaySlotId(ship);
        if (rememberedCarrierId == null || rememberedSlotId == null || !rememberedCarrierId.equals(carrier.getId())) {
            return null;
        }

        for (WeaponSlotAPI slot : carrier.getHullSpec().getAllWeaponSlotsCopy()) {
            if (rememberedSlotId.equals(slot.getId())) {
                return slot;
            }
        }
        return null;
    }

    private LaunchSlotResult claimLaunchSlot(ShipAPI ship, ShipAPI carrier, WeaponSlotAPI slot, Reservation reservation) {
        if (ship == null || carrier == null || slot == null) {
            return null;
        }
        if (slot.getWeaponType() != WeaponType.LAUNCH_BAY) {
            return null;
        }
        Vector2f location = slot.computePosition(carrier);
        float facing = carrier.getFacing() + slot.getAngle();
        if (!finitePosition(location) || !Float.isFinite(facing) || !reservation.claimSlot(slot.getId())) return null;

        if (Global.getCombatEngine().getPlayerShip() == ship) {
            Global.getSoundPlayer().playSound("ui_noise_static",
                    1f + MathUtils.getRandomNumberInRange(-0.3f, .3f), 1f,
                    carrier.getLocation(), new Vector2f());
            carrier.getFluxTracker().showOverloadFloatyIfNeeded(Moci_TextLoader.getText("code_Moci_MSLaunchTravelDrive", "t002", "祝你好运！"), Color.white, 2f, true);
        }

        ship.setFacing(facing);
        return new LaunchSlotResult(slot, new Vector2f(location));
    }

    private void rememberLaunchPoint(ShipAPI ship, ShipAPI carrier, WeaponSlotAPI slot, Vector2f takeOffLoc) {
        if (ship == null) {
            return;
        }

        if (carrier != null) {
            ship.setCustomData(MEMORY_CARRIER_KEY, carrier.getId());
        }
        if (slot != null) {
            ship.setCustomData(MEMORY_SLOT_KEY, slot.getId());
        } else ship.removeCustomData(MEMORY_SLOT_KEY);
        if (takeOffLoc != null) {
            ship.setCustomData(MEMORY_POSITION_KEY, new Vector2f(takeOffLoc));
        }
    }

    public static boolean launchImmediately(ShipAPI ship) {
        if (ship == null || Global.getCombatEngine() == null) return false;
        if (Moci_LaunchLifecycle.isLaunching(ship)) return true;
        boolean launched = new Moci_MSLaunchTravelDrive().beginLaunchSequence(ship);
        ship.setCustomData("Moci_ImmediateLaunchUsed", launched);
        return launched;
    }

    private boolean beginLaunchSequence(ShipAPI ship) {
        carrier = getRandomCarrier(ship);
        if (carrier == null) return false;
        Reservation reservation = Moci_LaunchLifecycle.reserve(ship, carrier);
        if (reservation == null) return false;
        boolean completed = false;
        try {
            Vector2f takeOffLoc = null;
            WeaponSlotAPI usedSlot = null;
            LaunchSlotResult slotResult = null;
            WeaponSlotAPI memorySlot = getMemoryWeaponSlot(ship, carrier);
            if (memorySlot != null) {
                slotResult = claimLaunchSlot(ship, carrier, memorySlot, reservation);
            }
            if (slotResult == null) {
                for (WeaponSlotAPI wep : carrier.getHullSpec().getAllWeaponSlotsCopy()) {
                    slotResult = claimLaunchSlot(ship, carrier, wep, reservation);
                    if (slotResult != null) break;
                }
            }
            if (slotResult != null) {
                takeOffLoc = slotResult.location;
                usedSlot = slotResult.slot;
            }
            if (takeOffLoc == null) {
                if (!finitePosition(carrier.getLocation())) return false;
                takeOffLoc = new Vector2f(carrier.getLocation());
            }
            if (ENABLE_SAFE_LAUNCH_POSITION) {
                takeOffLoc = calculateSafeLaunchPosition(ship, carrier, takeOffLoc);
            }
            if (!finitePosition(takeOffLoc)) return false;
            logLaunchEvent(ship, "起飞点确定。carrier=" + carrier.getName()
                    + ", slot=" + (usedSlot != null ? usedSlot.getId() : "fallback_center")
                    + ", location=" + takeOffLoc);
            ship.setLaunchingShip(carrier);
            ship.getLocation().set(takeOffLoc);
            ship.setAnimatedLaunch();
            List<ShipAPI> modules = ship.getChildModulesCopy();
            if (modules != null) {
                for (ShipAPI module : modules) {
                    if (Moci_ModuleCollisionSync.isAttachedTo(module, ship) && module.getVariant() != null
                            && module.getVariant().hasHullMod("Moci_module_collision_controller")) {
                        Moci_ModuleCollisionSync.startModuleHiding(module);
                    }
                }
            }
            Global.getSoundPlayer().playSound("fighter_takeoff", 1f, 1f, ship.getLocation(), new Vector2f());
            CombatUtils.applyForce(ship, ship.getFacing(), (float) Math.random() * carrier.getMaxSpeed() * 0.50f);
            reservation.start();
            Moci_TravelDriveControl.stopTravelDrive(ship);
            ship.setCustomData(LAUNCHED_KEY, true);
            Global.getCombatEngine().getCustomData().put("moci_carrierDeployDone_" + ship.getId(), true);
            rememberLaunchPoint(ship, carrier, usedSlot, ship.getLocation());
            completed = true;
            return true;
        } finally {
            if (!completed) reservation.release();
        }
    }

    private void logLaunchEvent(ShipAPI ship, String message) {
        if (!ENABLE_DEBUG_LOGS) {
            return;
        }
        if (ship == null) {
            return;
        }
        Global.getLogger(Moci_MSLaunchTravelDrive.class).info(LOG_PREFIX + ship.getName() + " - " + message);
    }

    private static class LaunchSlotResult {
        private final WeaponSlotAPI slot;
        private final Vector2f location;

        private LaunchSlotResult(WeaponSlotAPI slot, Vector2f location) {
            this.slot = slot;
            this.location = location;
        }
    }

}
