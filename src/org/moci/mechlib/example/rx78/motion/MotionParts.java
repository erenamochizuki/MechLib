package org.moci.mechlib.example.rx78.motion;

import com.fs.starfarer.api.AnimationAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.combat.WeaponGroupAPI;

/**
 * 从原版 data.scripts.weapons.mech 各装饰插件的初始化和 Moci_MechDecoWeaponMutexControl 提取。
 * 复制机体时先核对 .ship 的槽名。ARM 接装饰，SOURCE 接真武器，SHIELD_L 接子模块。
 * 这里只在本舰上缓存零件和原始中心，不跨舰、不跨战斗，也不需要在插件入口注册。
 */
final class MotionParts {
    private static final String KEY = "org.moci.mechlib.example.rx78.motion.parts";

    final ArmMotion left;
    final ArmMotion right;
    final WeaponAPI body;
    final WeaponAPI vulcan;
    private final ShipAPI ship;
    private ShipAPI shield;
    private float shieldCenterY;

    private MotionParts(ShipAPI ship) {
        this.ship = ship;
        left = new ArmMotion(find("ARM_L"), find("ARM_L_SOURCE"), find("SHOULDER_L"));
        right = new ArmMotion(find("ARM_R"), find("ARM_R_SOURCE"), find("SHOULDER_R"));
        body = find("BODY");
        vulcan = find("HEAD_SOURCE");
    }

    static MotionParts of(ShipAPI ship) {
        if (ship.getCustomData().get(KEY) instanceof MotionParts parts) return parts;
        MotionParts parts = new MotionParts(ship);
        ship.setCustomData(KEY, parts);
        return parts;
    }

    // 假武器可能使用名为 blah 的槽。先筛掉无效回调，避免在预览和暂停中绑定半成品。
    static boolean ready(CombatEngineAPI engine, WeaponAPI part) {
        return engine != null && !engine.isPaused() && part != null
                && part.getShip() != null && part.getSlot() != null;
    }

    private WeaponAPI find(String slot) {
        for (WeaponAPI w : ship.getAllWeapons()) {
            if (w.getSlot() != null && slot.equals(w.getSlot().getId())) return w;
        }
        return null;
    }

    static boolean selected(ShipAPI ship, WeaponAPI weapon) {
        WeaponGroupAPI group = ship.getSelectedGroupAPI();
        return weapon != null && group != null
                && (group.getActiveWeapon() == weapon || ship.getWeaponGroupFor(weapon) == group);
    }

    static boolean isSabre(String weaponId) {
        // 改武器前缀不影响动作。若改军刀后缀，背包与挥刀在这里一起改。
        return weaponId != null && weaponId.endsWith("_Sabre");
    }

    static void hold(AnimationAPI animation, int frame) {
        if (animation == null || animation.getNumFrames() == 0) return;
        animation.pause();
        animation.setFrame(Math.max(0, Math.min(frame, animation.getNumFrames() - 1)));
    }

    ShipAPI liveShield() {
        // 子模块可能比武器晚创建。只缓存找到的盾，盾破后不再控制残骸。
        if (shield == null) {
            for (ShipAPI module : ship.getChildModulesCopy()) {
                if (module.getStationSlot() != null && "SHIELD_L".equals(module.getStationSlot().getId())) {
                    shield = module;
                    if (module.getSpriteAPI() != null) shieldCenterY = module.getSpriteAPI().getCenterY();
                    break;
                }
            }
        }
        return shield != null && shield.isAlive() && !shield.isHulk()
                && shield.getParentStation() == ship && shield.getStationSlot() != null ? shield : null;
    }

    void extendShield(float pixels) {
        ShipAPI module = liveShield();
        if (module != null && module.getSpriteAPI() != null) {
            // 只挪图像。模块锚点、碰撞、受击仍归实体盾。
            module.getSpriteAPI().setCenterY(shieldCenterY - pixels);
        }
    }
}
