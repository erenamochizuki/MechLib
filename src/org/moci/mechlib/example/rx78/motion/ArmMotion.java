package org.moci.mechlib.example.rx78.motion;

import com.fs.starfarer.api.combat.WeaponAPI;

/**
 * 原 Moci_MechBodyController_RX93 与 data.scripts.util.Moci_Util 的手臂位移、分层后坐。
 * 两种动作共用同一组零点。若按当前中心累加，连续开火后枪会逐帧漂出手掌。
 */
final class ArmMotion {
    final WeaponAPI arm;
    final WeaponAPI source;
    final WeaponAPI shoulder;
    private final SpriteLayers armLayers;
    private final SpriteLayers sourceLayers;
    private final SpriteLayers shoulderLayers;

    ArmMotion(WeaponAPI arm, WeaponAPI source, WeaponAPI shoulder) {
        this.arm = arm;
        this.source = source;
        this.shoulder = shoulder;
        armLayers = new SpriteLayers(arm);
        sourceLayers = new SpriteLayers(source);
        shoulderLayers = new SpriteLayers(shoulder);
    }

    boolean swinging() {
        // 直接读与军刀脚本共用的真实充能值，各插件不必等 LEGS 先写互斥标记。
        return source != null && !source.isDisabled() && MotionParts.isSabre(source.getId())
                && source.getChargeLevel() > 0f;
    }

    void extend(float pixels) {
        armLayers.move(-pixels);
        sourceLayers.move(-pixels);
        shoulderLayers.move(-pixels * 0.5f);
    }

    void recoil(float armPixels, float gunPixels) {
        armLayers.move(armPixels);
        sourceLayers.move(gunPixels);
    }
}
