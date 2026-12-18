package org.moci.mechlib.example.rx78.mobility;

import com.fs.starfarer.api.combat.BaseHullMod;
import com.fs.starfarer.api.combat.ShipAPI;
import org.magiclib.subsystems.MagicSubsystem;
import org.magiclib.subsystems.MagicSubsystemsManager;

import java.util.List;

/**
 * 源自 xi.arsenal.SmoothMobilityHullmod。复制模板时，将 hull_mods.csv 的脚本列指向
 * 本类的完整包名和类名，在 .ship 的 builtInMods 里填同一行的船插 ID。
 * 这里仅安装背包。按键、充能和每帧推进都交给 MagicLib，船插再调用 advance 会加速计时和喷焰。
 */
public final class SmoothMobilityHullmod extends BaseHullMod {
    // 复制为另一款背包时连同数据表一起改名，避免两种背包覆盖彼此的属性修正。
    static final String ID = "Gundam_RX_78_2_Mobility";

    @Override
    public void applyEffectsAfterShipCreation(ShipAPI ship, String id) {
        List<MagicSubsystem> existing = MagicSubsystemsManager.getSubsystemsForShipCopy(ship);
        if (existing != null) {
            for (MagicSubsystem subsystem : existing) {
                if (subsystem instanceof SmoothMobilitySubsystem) {
                    return;
                }
            }
        }
        MagicSubsystemsManager.addSubsystemToShip(ship, new SmoothMobilitySubsystem(ship));
    }
}
