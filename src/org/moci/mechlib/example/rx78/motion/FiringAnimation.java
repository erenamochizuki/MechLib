package org.moci.mechlib.example.rx78.motion;

import com.fs.starfarer.api.AnimationAPI;
import com.fs.starfarer.api.combat.WeaponAPI;

/**
 * 取自 Moci_MechProjDecoWeaponEffect_noHide 的开火帧同步，供头部和右臂分别持有。
 * 模板头、臂是单张图，换成多帧 .wpn 后才播放。点射结束也要放完当前轮，再停在第 0 帧。
 */
final class FiringAnimation {
    private boolean playing;

    void follow(WeaponAPI part, WeaponAPI source) {
        AnimationAPI animation = part.getAnimation();
        if (animation == null || animation.getNumFrames() < 2) return;
        boolean firing = source.isFiring() && (source.getCooldownRemaining() == 0f
                || (source.getSpec().getBurstSize() > 1 && source.isInBurst()));
        if (firing) {
            if (!playing) animation.setFrame(0);
            playing = true;
        } else if (playing && animation.getFrame() >= animation.getNumFrames() - 1) {
            animation.setFrame(0);
            playing = false;
        }
        if (playing) animation.play();
        else animation.pause();
    }
}
