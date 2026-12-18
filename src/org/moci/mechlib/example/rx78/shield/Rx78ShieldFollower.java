package org.moci.mechlib.example.rx78.shield;

import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.combat.listeners.AdvanceableListener;
import org.lazywizard.lazylib.MathUtils;

/** 从 Moci_ShieldModuleController.ShieldControllerListener 拆出的单舰状态。 */
final class Rx78ShieldFollower implements AdvanceableListener {
    // 复制到别的机体时换成 .ship 里的槽位 ID。ARM_L 是可见左臂，ARM_L_SOURCE 会随换装改变。
    private static final String ARM_SLOT = "ARM_L";
    private static final String SHIELD_SLOT = "SHIELD_L";

    private final ShipAPI parent;
    private WeaponAPI arm;
    private ShipAPI shield;
    private float retryIn;

    Rx78ShieldFollower(ShipAPI parent) {
        this.parent = parent;
    }

    @Override
    public void advance(float amount) {
        if (!parent.isAlive() || parent.isHulk()) return;

        // 创建母舰时模块可能还没挂好。仅在缺件时限频重查，正常跟随仍逐帧执行。
        if (!isAttached(shield)) {
            retryIn -= amount;
            if (retryIn > 0f) return;
            bind();
            if (shield == null) {
                retryIn = 0.25f;
                return;
            }
        }
        if (arm.isDisabled()) return;

        // 武器朝向是世界角，模块槽需要相对母舰的角度。跨过 0 度时也要取最短转角。
        float angle = MathUtils.getShortestRotation(parent.getFacing(), arm.getCurrAngle());
        if (!Float.isFinite(angle)) return;
        // 先克隆再取槽，直接改共享规格会让同型号的其他舰船一起转盾。
        shield.ensureClonedStationSlotSpec();
        shield.getStationSlot().setAngle(angle);
    }

    private boolean isAttached(ShipAPI module) {
        return module != null && module.isAlive() && !module.isHulk()
                && module.getParentStation() == parent && module.getStationSlot() != null
                && SHIELD_SLOT.equals(module.getStationSlot().getId());
    }

    private void bind() {
        arm = null;
        shield = null;
        for (WeaponAPI weapon : parent.getAllWeapons()) {
            if (weapon.getSlot() != null && ARM_SLOT.equals(weapon.getSlot().getId())) {
                arm = weapon;
                break;
            }
        }
        if (arm == null) return;
        for (ShipAPI module : parent.getChildModulesCopy()) {
            if (isAttached(module)) {
                shield = module;
                return;
            }
        }
    }
}
