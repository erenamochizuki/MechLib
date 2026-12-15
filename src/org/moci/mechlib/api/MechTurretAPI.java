package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.ShipAPI;
import data.hullmods.mechturret.Moci_MechTurretMode;
import data.scripts.ships.ai.Moci_MechTurretAI;

/** 战斗线程使用。查询不会创建停靠监听器或占用槽位。 */
public final class MechTurretAPI {
    public static final String HULLMOD_ID = Moci_MechTurretMode.HULLMOD_ID;

    private MechTurretAPI() {}

    public static boolean hasTurretMode(ShipAPI ship) {
        return Moci_MechTurretAI.shouldAssignTurretAI(ship);
    }

    /** 未安装炮塔模式时返回 null。 */
    public static Moci_MechTurretMode.TurretAIMode getMode(ShipAPI ship) {
        return hasTurretMode(ship) ? Moci_MechTurretMode.getTurretAIMode(ship) : null;
    }

    /** 包含接近和已停靠两个阶段，不包含玩家的鼠标预览。 */
    public static boolean isActive(ShipAPI ship) {
        return Moci_MechTurretAI.hasActiveTurretProcess(ship);
    }

    public static boolean isDocked(ShipAPI ship) {
        return Moci_MechTurretAI.isDocked(ship);
    }

    /** 返回当前预订槽位所属的宿主，无预订时返回 null。 */
    public static ShipAPI getHost(ShipAPI ship) {
        var listener = Moci_MechTurretAI.getExistingMechDockListener(ship);
        return listener == null ? null : listener.getTargetShip();
    }

    /** 取消本次停靠并释放槽位。不改变主动档位，也不禁止后续自动寻找宿主。 */
    public static boolean release(ShipAPI ship) {
        var listener = Moci_MechTurretAI.getExistingMechDockListener(ship);
        if (listener == null || !listener.hasTarget()) return false;
        listener.forceReleaseTarget();
        return true;
    }
}
