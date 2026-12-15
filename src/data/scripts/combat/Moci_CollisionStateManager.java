package data.scripts.combat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.fs.starfarer.api.combat.CollisionClass;
import com.fs.starfarer.api.combat.ShipAPI;

/**
 * 碰撞状态管理器
 *
 * 用于统一管理舰船的碰撞状态，解决多个mod功能同时修改碰撞类型时的冲突问题
 * 通过优先级系统和默认状态恢复机制确保碰撞状态的正确性
 *
 * 特性：
 * - 默认碰撞状态存储：在战斗开始时记录每个舰船的原始碰撞类型
 * - 优先级管理：多个修改器可以按优先级设置碰撞类型
 * - 自动恢复：当移除修改器时，自动恢复到次高优先级的修改器或默认状态
 * - 仅在战斗线程使用，弱键不跨战场持有机体
 */
public class Moci_CollisionStateManager {

    private static Moci_CollisionStateManager instance;

    // 存储每个舰船的默认碰撞类型
    private final Map<ShipAPI, CollisionClass> defaultCollisionClasses = new WeakHashMap<>();

    // 存储每个舰船的所有碰撞修改器（按优先级排序）
    private final Map<ShipAPI, List<CollisionModifier>> activeModifiers = new WeakHashMap<>();

    /**
     * 碰撞修改器类
     * 包含修改器ID、优先级和目标碰撞类型
     */
    public static class CollisionModifier {
        public final String modifierId;
        public final int priority;
        public final CollisionClass collisionClass;

        public CollisionModifier(String modifierId, int priority, CollisionClass collisionClass) {
            this.modifierId = modifierId;
            this.priority = priority;
            this.collisionClass = collisionClass;
        }
    }

    /**
     * 获取管理器实例（单例模式）
     */
    public static Moci_CollisionStateManager getInstance() {
        if (instance == null) {
            instance = new Moci_CollisionStateManager();
        }
        return instance;
    }

    /**
     * 初始化舰船的默认碰撞状态
     * 应在战斗开始时或首次遇到舰船时调用
     *
     * 注意：由于所有使用碰撞管理器的系统都是临时修改碰撞类型，
     * 因此默认碰撞类型应该是舰船的原始碰撞类型
     *
     * @param ship 目标舰船
     */
    public void initializeDefaultCollision(ShipAPI ship) {
        if (ship == null) return;

        // 只在首次遇到时记录默认状态
        if (!defaultCollisionClasses.containsKey(ship)) {
            CollisionClass defaultClass;

            // 根据舰船类型判断默认碰撞类型
            if (ship.isFighter()) {
                // 真正的战机，默认是FIGHTER
                defaultClass = CollisionClass.FIGHTER;
            } else {
                // 非战机的舰船，默认是SHIP
                // 即使当前碰撞类型是FIGHTER（被其他系统修改过），默认值也应该是SHIP
                defaultClass = CollisionClass.SHIP;
            }

            defaultCollisionClasses.put(ship, defaultClass);
        }
    }

    /**
     * 强制设置舰船的默认碰撞状态
     * 用于在确定真正的默认碰撞类型时覆盖之前的记录
     *
     * @param ship 目标舰船
     * @param defaultClass 默认碰撞类型
     */
    public void setDefaultCollision(ShipAPI ship, CollisionClass defaultClass) {
        if (ship == null || defaultClass == null) return;
        defaultCollisionClasses.put(ship, defaultClass);
    }

    /**
     * 设置舰船的碰撞修改器
     * 如果新修改器优先级更高，则立即应用；否则保持当前状态
     *
     * @param ship 目标舰船
     * @param modifierId 修改器唯一ID
     * @param priority 优先级（数值越大优先级越高）
     * @param collisionClass 目标碰撞类型
     */
    public void setCollisionModifier(ShipAPI ship, String modifierId, int priority, CollisionClass collisionClass) {
        if (ship == null || modifierId == null || collisionClass == null) return;

        // 确保默认状态已初始化
        initializeDefaultCollision(ship);

        // 获取或创建修改器列表
        List<CollisionModifier> modifiers = activeModifiers.get(ship);
        if (modifiers == null) {
            modifiers = new ArrayList<>();
            activeModifiers.put(ship, modifiers);
        }

        boolean ownedNone = ownsNone(modifiers);
        for (int i = 0; i < modifiers.size(); i++) {
            CollisionModifier previous = modifiers.get(i);
            if (!previous.modifierId.equals(modifierId)) continue;
            if (previous.priority == priority && previous.collisionClass == collisionClass) {
                applyCollision(ship, modifiers, ownedNone);
                return;
            }
            modifiers.remove(i);
            break;
        }
        int index = 0;
        while (index < modifiers.size() && modifiers.get(index).priority >= priority) index++;
        modifiers.add(index, new CollisionModifier(modifierId, priority, collisionClass));
        applyCollision(ship, modifiers, ownedNone);
    }

    private static boolean ownsNone(List<CollisionModifier> modifiers) {
        return modifiers != null && !modifiers.isEmpty() && modifiers.get(0).collisionClass == CollisionClass.NONE;
    }

    private void applyCollision(ShipAPI ship, List<CollisionModifier> modifiers, boolean ownedNone) {
        CollisionClass desired = modifiers == null || modifiers.isEmpty()
                ? defaultCollisionClasses.get(ship) : modifiers.get(0).collisionClass;
        if (desired == null) return;
        if (ship.isPhased()) desired = CollisionClass.NONE;
        // 原生起降只在 getter 中临时返回 NONE，底层仍需写入动画结束后的值。
        else if (ship.getCollisionClass() == CollisionClass.NONE && !ownedNone && !ship.isLanding()
                && !ship.isLiftingOff() && desired != CollisionClass.NONE) return;
        ship.setCollisionClass(desired);
    }

    /** 恢复原生相位后，仍然存在的修正可能尚未到刷新时间。 */
    public void refresh(ShipAPI ship) {
        List<CollisionModifier> modifiers = activeModifiers.get(ship);
        if (modifiers != null && !modifiers.isEmpty()) applyCollision(ship, modifiers, ownsNone(modifiers));
    }

    /**
     * 移除舰船的碰撞修改器
     * 如果移除的是当前活跃的修改器，则恢复到次高优先级的修改器或默认状态
     *
     * @param ship 目标舰船
     * @param modifierId 要移除的修改器ID
     */
    public void removeCollisionModifier(ShipAPI ship, String modifierId) {
        if (ship == null || modifierId == null) return;

        List<CollisionModifier> modifiers = activeModifiers.get(ship);
        if (modifiers == null || modifiers.isEmpty()) return;

        boolean ownedNone = ownsNone(modifiers);
        // 移除指定ID的修改器
        boolean removed = false;
        for (int i = modifiers.size() - 1; i >= 0; i--) {
            if (modifiers.get(i).modifierId.equals(modifierId)) {
                modifiers.remove(i);
                removed = true;
                break;
            }
        }

        if (!removed) return;

        applyCollision(ship, modifiers, ownedNone);
        if (modifiers.isEmpty()) activeModifiers.remove(ship);
    }

    /**
     * 强制恢复舰船到默认碰撞状态
     * 清除所有修改器并恢复原始状态
     *
     * @param ship 目标舰船
     */
    public void restoreDefaultCollision(ShipAPI ship) {
        if (ship == null) return;

        applyCollision(ship, null, ownsNone(activeModifiers.remove(ship)));
    }

    /**
     * 获取舰船的默认碰撞类型
     *
     * @param ship 目标舰船
     * @return 默认碰撞类型，如果未记录则返回null
     */
    public CollisionClass getDefaultCollision(ShipAPI ship) {
        if (ship == null) return null;
        return defaultCollisionClasses.get(ship);
    }

    /**
     * 检查舰船是否有活跃的碰撞修改器
     *
     * @param ship 目标舰船
     * @return 是否有活跃修改器
     */
    public boolean hasActiveModifier(ShipAPI ship) {
        if (ship == null) return false;
        List<CollisionModifier> modifiers = activeModifiers.get(ship);
        return modifiers != null && !modifiers.isEmpty();
    }

    /**
     * 按 ID 查询碰撞修改器，包括被更高优先级状态遮盖的修改器。
     * 调用方应以管理器记录为准，避免额外标记在修改器被清理后失效。
     */
    public CollisionModifier getCollisionModifier(ShipAPI ship, String modifierId) {
        if (ship == null || modifierId == null) return null;
        List<CollisionModifier> modifiers = activeModifiers.get(ship);
        if (modifiers == null) return null;
        for (int i = 0; i < modifiers.size(); i++) {
            CollisionModifier modifier = modifiers.get(i);
            if (modifierId.equals(modifier.modifierId)) return modifier;
        }
        return null;
    }

    /**
     * 获取舰船当前的碰撞修改器（最高优先级的）
     *
     * @param ship 目标舰船
     * @return 当前修改器，如果没有则返回null
     */
    public CollisionModifier getCurrentModifier(ShipAPI ship) {
        if (ship == null) return null;
        List<CollisionModifier> modifiers = activeModifiers.get(ship);
        if (modifiers == null || modifiers.isEmpty()) return null;
        return modifiers.get(0); // 返回最高优先级的
    }

    /**
     * 清理无效的引用
     * 在战斗结束时调用以防止内存泄漏
     */
    public void cleanup() {
        defaultCollisionClasses.clear();
        activeModifiers.clear();
    }
}
