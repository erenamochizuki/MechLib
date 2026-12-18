package org.moci.mechlib.example.rx78.motion;

import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.graphics.SpriteAPI;

/**
 * 原 Moci_Util.SpriteRecoilState。只用实例已经加载的各层贴图，无需额外注册。
 * 步枪的 turretSprite 为空，实际图像在枪管层。只挪主图会让枪管和发光层错位。
 */
final class SpriteLayers {
    private final WeaponAPI weapon;
    private final float main, barrel, under, glow;

    SpriteLayers(WeaponAPI weapon) {
        this.weapon = weapon;
        main = weapon == null ? 0f : center(weapon.getSprite());
        barrel = weapon == null ? 0f : center(weapon.getBarrelSpriteAPI());
        under = weapon == null ? 0f : center(weapon.getUnderSpriteAPI());
        glow = weapon == null ? 0f : center(weapon.getGlowSpriteAPI());
    }

    private static float center(SpriteAPI sprite) {
        return sprite == null ? 0f : sprite.getCenterY();
    }

    void move(float offset) {
        if (weapon == null) return;
        shift(weapon.getSprite(), main + offset);
        shift(weapon.getBarrelSpriteAPI(), barrel + offset);
        shift(weapon.getUnderSpriteAPI(), under + offset);
        shift(weapon.getGlowSpriteAPI(), glow + offset);
    }

    private static void shift(SpriteAPI sprite, float centerY) {
        if (sprite != null) sprite.setCenterY(centerY);
    }
}
