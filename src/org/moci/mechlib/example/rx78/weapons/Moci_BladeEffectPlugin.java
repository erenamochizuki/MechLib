package org.moci.mechlib.example.rx78.weapons;

import com.fs.starfarer.api.combat.BeamAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.DamagingProjectileAPI;
import com.fs.starfarer.api.combat.EveryFrameWeaponEffectPlugin;
import com.fs.starfarer.api.combat.MissileAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.util.IntervalUtil;
import org.lwjgl.util.vector.Vector2f;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * 源自 data.scripts.weapons.melee.Moci_BladeEffectPlugin。挂在军刀 .wpn 的 everyFrameEffect。
 * weapon_data.csv 两把军刀都带 mechlib_rx78_blade，主动伤害穿过刀身的敌方导弹。
 * 原机没有普通切弹能力。若要演示这项可选功能，可额外加 mechlib_rx78_blade_cut。
 * .wpn 的 pierceSet 让射线穿过弹体，命中舰船的伤害由配套的 beamEffect 处理。
 */
public class Moci_BladeEffectPlugin implements EveryFrameWeaponEffectPlugin {
    private static final String BLADE_TAG = "mechlib_rx78_blade";
    private static final String CUT_TAG = "mechlib_rx78_blade_cut";
    public static final float DAMAGE_FALLOFF_RANGE_MULTIPLIER = 3f;
    public static final float MINIMUM_DAMAGE_RATIO = 0.3f;

    private final IntervalUtil checkInterval = new IntervalUtil(0.1f, 0.15f);
    private final Map<BeamAPI, InterceptionState> interceptionStates = new IdentityHashMap<>();
    private final List<DamagingProjectileAPI> contacts = new ArrayList<>();

    // 每条射线对应一次挥砍。两把刀分别记账，不能让同一枚导弹每隔 0.1 秒再吃一次满伤。
    private static final class InterceptionState {
        boolean attacking;
        final Map<MissileAPI, Float> damageByTarget = new IdentityHashMap<>();
    }

    /** 假武器和装饰臂没有可用的挥砍槽位，两个回调都跳过。 */
    static boolean isArmWeapon(WeaponAPI weapon) {
        if (weapon == null || weapon.getShip() == null || weapon.getSlot() == null) return false;
        String slot = weapon.getSlot().getId();
        return "ARM_L_SOURCE".equals(slot) || "ARM_R_SOURCE".equals(slot);
    }

    /** 武器回调先于光束回调。新射线等配套的 beamEffect 发布阶段后才允许拦截。 */
    static void setAttackPhase(BeamAPI beam, int phase) {
        if (beam.getWeapon().getEffectPlugin() instanceof Moci_BladeEffectPlugin effect) {
            InterceptionState state = effect.interceptionStates.computeIfAbsent(beam, key -> new InterceptionState());
            state.attacking = phase != 0;
        }
    }

    /** 从基础射程到三倍射程线性降至 30%，不受射程加成改变。导弹拦截不衰减。 */
    public static float calculateDistanceDamageMultiplier(float distance, float baseRange) {
        if (distance <= baseRange) return 1f;
        if (distance >= baseRange * DAMAGE_FALLOFF_RANGE_MULTIPLIER) return MINIMUM_DAMAGE_RATIO;
        float fraction = (distance - baseRange) / (baseRange * (DAMAGE_FALLOFF_RANGE_MULTIPLIER - 1f));
        return 1f - fraction * (1f - MINIMUM_DAMAGE_RATIO);
    }

    @Override
    public void advance(float amount, CombatEngineAPI engine, WeaponAPI weapon) {
        if (engine == null || engine.isPaused() || !isArmWeapon(weapon)) return;
        List<BeamAPI> beams = weapon.getBeams();
        if (beams.isEmpty() || weapon.getChargeLevel() <= 0f) {
            interceptionStates.clear();
            return;
        }
        interceptionStates.keySet().removeIf(beam -> !beams.contains(beam));

        // 多炮口也只推进一次计时器。普通军刀只查导弹网格，避免逐帧遍历全场弹丸。
        checkInterval.advance(amount);
        if (!checkInterval.intervalElapsed()) return;
        boolean blade = weapon.getSpec().hasTag(BLADE_TAG);
        boolean cut = weapon.getSpec().hasTag(CUT_TAG);
        if (!blade && !cut) return;
        for (BeamAPI beam : beams) {
            InterceptionState state = interceptionStates.get(beam);
            if (state == null || !state.attacking || beam.getBrightness() < 0.7f) continue;
            if (blade) {
                state.damageByTarget.keySet().removeIf(m -> m.isExpired() || !engine.isEntityInPlay(m));
                collectContacts(engine, beam, true, false);
                for (DamagingProjectileAPI contact : contacts) {
                    damageMissile(engine, beam, (MissileAPI) contact, state);
                }
                contacts.clear();
            }
            if (cut) {
                // 双标签时导弹已经走过伤害分支，只切除普通弹丸。
                collectContacts(engine, beam, false, blade);
                for (DamagingProjectileAPI contact : contacts) engine.removeEntity(contact);
                contacts.clear();
            }
        }
    }

    /** 先收集再处理，遍历网格时直接移除实体或触发伤害监听器可能改变网格。 */
    private void collectContacts(CombatEngineAPI engine, BeamAPI beam, boolean missilesOnly, boolean skipMissiles) {
        Vector2f start = beam.getFrom();
        Vector2f end = beam.getTo();
        float dx = end.x - start.x;
        float dy = end.y - start.y;
        float lengthSquared = dx * dx + dy * dy;
        float inverseLengthSquared = lengthSquared > 0f ? 1f / lengthSquared : 0f;
        float width = beam.getWidth();
        float radius = (float) Math.sqrt(lengthSquared) + width + 100f;
        Vector2f center = new Vector2f((start.x + end.x) * 0.5f, (start.y + end.y) * 0.5f);
        Iterator<Object> objects = missilesOnly
                ? engine.getMissileGrid().getCheckIterator(center, radius * 1.5f, radius * 3f)
                : engine.getAllObjectGrid().getCheckIterator(center, radius * 2f, radius * 2f);
        int owner = beam.getWeapon().getShip().getOwner();
        while (objects.hasNext()) {
            if (!(objects.next() instanceof DamagingProjectileAPI projectile)) continue;
            if (missilesOnly && !(projectile instanceof MissileAPI)) continue;
            if (skipMissiles && projectile instanceof MissileAPI) continue;
            if (projectile.getOwner() == owner || projectile.isExpired() || !engine.isEntityInPlay(projectile)) continue;

            // 投影限制在刀柄到刀尖之间，长度为零时也可按刀柄位置判断。
            float x = projectile.getLocation().x - start.x;
            float y = projectile.getLocation().y - start.y;
            float t = Math.max(0f, Math.min(1f, (x * dx + y * dy) * inverseLengthSquared));
            x -= t * dx;
            y -= t * dy;
            float reach = width + projectile.getCollisionRadius();
            if (x * x + y * y <= reach * reach) contacts.add(projectile);
        }
    }

    private static void damageMissile(CombatEngineAPI engine, BeamAPI beam, MissileAPI missile, InterceptionState state) {
        WeaponAPI weapon = beam.getWeapon();
        // 保留原机设定，导弹武器倍率也增强拦截。引擎会另算对导弹伤害加成。
        float bonus = weapon.getShip().getMutableStats().getMissileWeaponDamageMult().computeMultMod();
        float limit = Moci_MeleeDamage.calculateFullDamage(weapon) * bonus;
        float damage = limit - state.damageByTarget.getOrDefault(missile, 0f);
        if (damage > 0f) {
            state.damageByTarget.put(missile, limit);
            Moci_MeleeDamage.applyDamage(engine, beam, missile, missile.getLocation(), damage, damage);
        }
    }
}
