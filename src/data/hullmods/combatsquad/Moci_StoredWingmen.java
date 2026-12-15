package data.hullmods.combatsquad;

import com.fs.starfarer.api.campaign.SectorAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import java.util.ArrayList;
import java.util.List;

/** 被指派为僚机时，原舰暂存于星区，不在玩家舰队或货舱里。 */
public final class Moci_StoredWingmen {
    public static final String PREFIX = "moci_combatSquad_removedShip_";

    static final String VARIANT_PREFIX = "moci_combatSquad_customShip_variantObj_";

    private Moci_StoredWingmen() {}

    /** 存档既可持有暂存原舰，也可只保留完整的装配快照。两者都可能引用自定义联队。 */
    public static List<ShipVariantAPI> savedVariants(SectorAPI sector) {
        List<ShipVariantAPI> result = new ArrayList<>();
        for (java.util.Map.Entry<?, ?> entry : sector.getPersistentData().entrySet()) {
            if (!(entry.getKey() instanceof String key)) continue;
            if (key.startsWith(PREFIX) && entry.getValue() instanceof FleetMemberAPI member) {
                ShipVariantAPI variant = member.getVariant();
                if (variant != null) result.add(variant);
            } else if (key.startsWith(VARIANT_PREFIX) && entry.getValue() instanceof ShipVariantAPI variant) {
                result.add(variant);
            }
        }
        return List.copyOf(result);
    }
}
