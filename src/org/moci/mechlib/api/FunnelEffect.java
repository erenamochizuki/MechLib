package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.CombatEntityAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import org.lwjgl.util.vector.Vector2f;

/** Called for a marked weapon's projectile or beam damage event, including each beam tick. */
@FunctionalInterface
public interface FunnelEffect {
    /** Return an additional non-negative damage multiplier, or 1 for a side effect only. */
    float onDamage(WeaponAPI weapon, Object attack, CombatEntityAPI target, Vector2f point, boolean shieldHit);
}
