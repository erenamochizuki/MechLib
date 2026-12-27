package org.moci.mechlib.example.rx78.weapons;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CargoAPI;
import com.fs.starfarer.api.campaign.CargoStackAPI;
import com.fs.starfarer.api.combat.BaseHullMod;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import org.moci.mechlib.core.HullIds;

import java.util.List;

/**
 * 由 data.hullmods.weaponswitch.Moci_WeaponSwitchHullMod2 的元祖配置裁出。
 * hull_mods.csv 的五个可移除模式共用本类，隐藏管理器另挂 Moci_WeaponSwitchHullMod。
 * 复制到新机时，改底盘 ID 和下面两张表。每行依次为船插 ID、武器 ID、装配界面排序。
 * 模式顺序决定轮换方向，第一项是缺省装配。注意 Sabre 的大小写，机体动作也会检查这个后缀。
 */
public class Moci_WeaponSwitchHullMod2 extends BaseHullMod {
    private static final String HULL_ID = "Gundam_RX_78_2";

    record Mode(String modId, String weaponId, int sortOrder) {}

    // ARM_R 和 ARM_L 只是装饰臂。实际武器在同侧的 _SOURCE 槽，分组也按这个槽保存。
    static final List<Mode> RIGHT = List.of(
            new Mode("Gundam_RX_78_2_WeaponSwap_right_rifle", "Gundam_RX_78_2_arm_right_gun_rifle", 3500),
            new Mode("Gundam_RX_78_2_WeaponSwap_right_bazooka", "Gundam_RX_78_2_arm_right_gun_bazooka", 3501),
            new Mode("Gundam_RX_78_2_WeaponSwap_right_Sabre", "Gundam_RX_78_2_arm_right_gun_Sabre", 3502));
    static final List<Mode> LEFT = List.of(
            new Mode("Gundam_RX_78_2_WeaponSwap_left_bazooka", "Gundam_RX_78_2_arm_left_gun_bazooka", 3550),
            new Mode("Gundam_RX_78_2_WeaponSwap_left_Sabre", "Gundam_RX_78_2_arm_left_gun_Sabre", 3551));

    static boolean supports(ShipVariantAPI variant) {
        return variant != null && variant.getHullSpec() != null
                && (HULL_ID.equals(HullIds.undamagedId(variant.getHullSpec()))
                    || HULL_ID.equals(HullIds.baseId(variant.getHullSpec())));
    }

    private static Mode find(List<Mode> modes, String id) {
        for (Mode mode : modes) {
            if (mode.modId().equals(id)) return mode;
        }
        return null;
    }

    @Override
    public void applyEffectsAfterShipCreation(ShipAPI ship, String id) {
        ShipVariantAPI variant = ship.getVariant();
        if (!supports(variant)) return;

        // 使用 CSV 注册的原始 ID，避免把带引擎后缀的修正项 ID 当成船插 ID。
        String modId = spec.getId();
        boolean right = find(RIGHT, modId) != null;
        List<Mode> modes = right ? RIGHT : LEFT;
        Mode mode = find(modes, modId);
        String slot = right ? "ARM_R_SOURCE" : "ARM_L_SOURCE";
        if (mode == null || variant.getSlot(slot) == null) return;

        // 已配好的 variant 不反复清槽。换装只改当前方案，不改所有同型舰共用的 hullSpec。
        if (!mode.weaponId().equals(variant.getWeaponId(slot))) {
            if (Global.getSettings().getWeaponSpec(mode.weaponId()) == null) return;
            variant.clearSlot(slot);
            variant.addWeapon(slot, mode.weaponId());
        }
        cleanupManagedWeapons(ship, modes);
    }

    /**
     * 装配预览会把卸下的内置武器退进货舱。只清理本手表中列出的专用武器，
     * 不按机体前缀整批匹配。若要让武器自由买卖，请另外注册可流通的 ID。
     */
    private void cleanupManagedWeapons(ShipAPI ship, List<Mode> modes) {
        if (ship.getOriginalOwner() >= 0 || !Moci_WeaponSwitchHullMod.isInRefit()
                || Global.getSector() == null || Global.getSector().getPlayerFleet() == null) return;
        CargoAPI cargo = Global.getSector().getPlayerFleet().getCargo();
        if (cargo == null) return;
        for (CargoStackAPI stack : cargo.getStacksCopy()) {
            if (!stack.isWeaponStack() || stack.getWeaponSpecIfWeapon() == null) continue;
            String weaponId = stack.getWeaponSpecIfWeapon().getWeaponId();
            for (Mode candidate : modes) {
                if (candidate.weaponId().equals(weaponId)) {
                    cargo.removeStack(stack);
                    break;
                }
            }
        }
    }

    @Override
    public boolean isApplicableToShip(ShipAPI ship) {
        return ship != null && supports(ship.getVariant());
    }

    @Override
    public int getDisplaySortOrder() {
        Mode mode = find(RIGHT, spec.getId());
        if (mode == null) mode = find(LEFT, spec.getId());
        return mode == null ? super.getDisplaySortOrder() : mode.sortOrder();
    }

    @Override
    public int getDisplayCategoryIndex() {
        return 2; // 保持原舰船系统分类，两手的选项不会因切换而互换位置。
    }
}
