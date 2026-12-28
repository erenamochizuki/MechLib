package example;

import com.fs.starfarer.api.combat.BaseHullMod;
import com.fs.starfarer.api.combat.ShipAPI;
import org.moci.mechlib.api.AuraFilter;
import org.moci.mechlib.api.AuraManager;
import org.moci.mechlib.api.AuraSpec;

import java.util.List;
import java.util.function.Consumer;

/** 示例船插。复制到自己的工程后替换包名和修饰符 ID，再注册到 hull_mods.csv。 */
public final class AuraExample extends BaseHullMod {
    private static final String SPEED = "example.command.speed";

    // 1. 友军在 1500 范围内获得一次 15% 航速加成。最后一个来源消失时撤销。
    private static final AuraSpec COMMAND = AuraSpec.builder(SPEED)
            .range(1500f).refreshInterval(0.25f).prefetch(300f)
            .filter(AuraFilter.ALLIES).stacking(AuraSpec.Stacking.UNIQUE)
            .whileValid(ship -> !ship.wasRemoved())
            .strength(ship -> 15f)
            .onApply((target, source, percent) ->
                    target.getMutableStats().getMaxSpeed().modifyPercent(SPEED, percent))
            .onExit(target -> target.getMutableStats().getMaxSpeed().unmodify(SPEED))
            .build();

    // 2. 不限距离和阵营。稳定身份在加入时判断，动态资格在读取名单时复核。
    private static final AuraManager.Presence COMMANDERS = AuraManager.presence(
            "example.command.members", ship -> !ship.isDrone(), ship -> !ship.wasRemoved());

    @Override public void advanceInCombat(ShipAPI ship, float amount) {
        if (amount <= 0f || !ship.isAlive() || ship.wasRemoved()) return;
        AuraManager.register(ship, COMMAND);
        AuraManager.register(ship, COMMANDERS);
    }

    // 可从战斗插件调用。人数用 size() 读取，同数量替换也会产生新快照。
    public static List<ShipAPI> commanders() {
        return AuraManager.members(COMMANDERS);
    }

    // 3. 只在需要选择时调用。访问器可继续检查当前泊位、容量等业务条件。
    public static void visitNearbyAllies(ShipAPI ship, float range, Consumer<ShipAPI> visitor) {
        AuraManager.forEachNearby(ship, range, AuraFilter.ALLIES, target -> {
            if (target.isAlive() && !target.isHulk() && !target.wasRemoved()) visitor.accept(target);
        });
    }
}
