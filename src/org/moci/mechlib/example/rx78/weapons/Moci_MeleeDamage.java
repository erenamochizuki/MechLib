package org.moci.mechlib.example.rx78.weapons;

import com.fs.starfarer.api.combat.BeamAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatEntityAPI;
import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.MutableStat;
import com.fs.starfarer.api.combat.WeaponAPI;
import org.lwjgl.util.vector.Vector2f;

/**
 * 摘自 data.scripts.weapons.melee.Moci_MeleeDamage。两手军刀和拦截导弹共用同一套单刀伤害。
 * 调整武器威力优先改 weapon_data.csv。这里保留武器类型及光束两类加成，避免重复计算目标加成。
 */
public final class Moci_MeleeDamage {
    private Moci_MeleeDamage() {
    }

    public static float calculateFullDamage(WeaponAPI weapon) {
        if (weapon == null || weapon.getShip() == null) {
            return 0f;
        }

        // 基础时长最少按一秒计。先取下限再乘修正，避免伤害减益被下限抵消。
        float duration = weapon.getSpec().getBurstDuration();
        float baseDamage = weapon.getDamage().getDamage() * Math.max(1f, duration);
        MutableShipStatsAPI stats = weapon.getShip().getMutableStats();
        MutableStat weaponDamage = null;
        if (weapon.getType() == WeaponAPI.WeaponType.ENERGY) {
            weaponDamage = stats.getEnergyWeaponDamageMult();
        } else if (weapon.getType() == WeaponAPI.WeaponType.BALLISTIC) {
            weaponDamage = stats.getBallisticWeaponDamageMult();
        } else if (weapon.getType() == WeaponAPI.WeaponType.MISSILE) {
            weaponDamage = stats.getMissileWeaponDamageMult();
        }

        float percent = 0f;
        float flat = 0f;
        float mult = 1f;
        if (weaponDamage != null) {
            percent += weaponDamage.getPercentMod();
            flat += weaponDamage.getFlatMod();
            mult *= weaponDamage.getMult();
        }
        if (weapon.isBeam()) {
            MutableStat beamDamage = stats.getBeamWeaponDamageMult();
            percent += beamDamage.getPercentMod();
            flat += beamDamage.getFlatMod();
            mult *= beamDamage.getMult();
        }

        // 各项百分比与固定修正先相加，最后再乘倍率。
        return Math.max(0f, baseDamage * (1f + percent * 0.01f + flat) * mult);
    }

    /**
     * 传入原光束，让伤害监听器认出来源。applyDamage 仍按瞬时伤害结算并造成硬幅能，
     * 因此不能再让原生光束每帧扣血。依赖幅能的加成留给监听器计算。
     */
    public static void applyDamage(CombatEngineAPI engine, BeamAPI beam,
            CombatEntityAPI target, Vector2f point, float damage, float emp) {
        WeaponAPI weapon = beam.getWeapon();
        engine.applyDamage(beam, target, point, damage, weapon.getDamageType(), emp,
                false, false, weapon.getShip(), false);
    }
}
