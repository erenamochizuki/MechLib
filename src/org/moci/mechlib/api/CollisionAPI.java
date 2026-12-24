package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.CollisionClass;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import data.scripts.combat.Moci_CollisionStateManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * 机体身份及碰撞入口。身份规则在应用加载时注册，判定函数不要捕获战役或战斗对象。
 * 碰撞修改只在战斗线程调用，使用带有模组前缀的独立 ID，并在效果结束时移除。
 */
public final class CollisionAPI {
    public static final String MOBILE_SUIT_ID = "mechlib_mobile_suit";
    public static final String MOCI_MOBILE_SUIT_ID = "Moci_MobileSuits";
    public static final String MODULE_SYNC_ID = "Moci_module_collision_controller";

    private record AdvancedRule(String id, Predicate<ShipVariantAPI> matches, boolean advanced) {}
    // 通用身份始终排在末尾，旧 Moci 身份是第一个派生身份。
    private static final List<String> mobileSuitHullmods = new ArrayList<>(List.of(MOCI_MOBILE_SUIT_ID, MOBILE_SUIT_ID));
    private static final List<String> advancedHullmods = new ArrayList<>();
    private static final List<AdvancedRule> overrides = new ArrayList<>();

    private CollisionAPI() {}

    /** 在 onApplicationLoad 追加机动兵器身份船插。重复注册相同 ID 不改变优先级。 */
    public static void registerMobileSuitHullmod(String hullmodId) {
        if (hullmodId == null || hullmodId.isBlank()) throw new IllegalArgumentException("Missing hullmod id");
        String id = hullmodId.trim();
        if (!mobileSuitHullmods.contains(id)) mobileSuitHullmods.add(mobileSuitHullmods.size() - 1, id);
    }

    /** 多张身份卡共存时，由最先注册的派生身份推进公共逻辑，通用身份兜底。未安装时返回 null。 */
    public static String getPrimaryMobileSuitHullmod(ShipVariantAPI variant) {
        if (variant == null) return null;
        for (int i = 0; i < mobileSuitHullmods.size(); i++) {
            String id = mobileSuitHullmods.get(i);
            if (variant.hasHullMod(id)) return id;
        }
        return null;
    }

    /** 仅判断身份船插，原生战机、禁用状态和舰体尺寸由具体功能另行判断。 */
    public static boolean isMobileSuit(ShipVariantAPI variant) {
        return getPrimaryMobileSuitHullmod(variant) != null;
    }

    /** 命中任一已注册船插即使用高级机体规则。重复注册同一 ID 无副作用。 */
    public static void registerAdvancedHullmod(String hullmodId) {
        if (hullmodId == null || hullmodId.isBlank()) throw new IllegalArgumentException("Missing hullmod id");
        if (!advancedHullmods.contains(hullmodId)) advancedHullmods.add(hullmodId);
    }

    /**
     * 按变体覆盖高级机体判定。只对 matches 命中的变体生效，advanced=false 可强制用普通规则。
     * 先注册的规则优先，同名注册就地替换。未命中时才检查高级船插名单。
     */
    public static void registerAdvancedRule(String ruleId, Predicate<ShipVariantAPI> matches, boolean advanced) {
        if (ruleId == null || ruleId.isBlank()) throw new IllegalArgumentException("Missing rule id");
        AdvancedRule rule = new AdvancedRule(ruleId, Objects.requireNonNull(matches), advanced);
        for (int i = 0; i < overrides.size(); i++) {
            if (ruleId.equals(overrides.get(i).id())) {
                overrides.set(i, rule);
                return;
            }
        }
        overrides.add(rule);
    }

    /** 供整备、碰撞、模块和装配提示共用，不要求变体已安装身份船插。 */
    public static boolean hasAdvancedFrigateHullmod(ShipVariantAPI variant) {
        if (variant == null) return false;
        for (int i = 0; i < overrides.size(); i++) {
            AdvancedRule rule = overrides.get(i);
            if (rule.matches().test(variant)) return rule.advanced();
        }
        for (int i = 0; i < advancedHullmods.size(); i++) {
            if (variant.hasHullMod(advancedHullmods.get(i))) return true;
        }
        return false;
    }

    /** 优先级越高越优先。轻型机体常态为 100，失能为 250，起降及整备另行管理。 */
    public static void setCollisionModifier(ShipAPI ship, String id, int priority, CollisionClass collision) {
        Moci_CollisionStateManager.getInstance().setCollisionModifier(ship, id, priority, collision);
    }

    public static void removeCollisionModifier(ShipAPI ship, String id) {
        Moci_CollisionStateManager.getInstance().removeCollisionModifier(ship, id);
    }

    public static void refresh(ShipAPI ship) {
        Moci_CollisionStateManager.getInstance().refresh(ship);
    }

    /** 未登记过默认值时返回 null。 */
    public static CollisionClass getDefaultCollision(ShipAPI ship) {
        return Moci_CollisionStateManager.getInstance().getDefaultCollision(ship);
    }
}
