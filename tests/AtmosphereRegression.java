package org.moci.mechlib.tests;

import com.fs.starfarer.api.combat.MutableShipStatsAPI;
import com.fs.starfarer.api.combat.MutableStat;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.loading.WeaponSlotAPI;
import org.moci.mechlib.api.AtmosphereAPI;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Offline API contract. No game, campaign or external atmospheric effect required. */
public final class AtmosphereRegression {
    private static int checks;

    public static void main(String[] args) {
        permanentRules();
        temporarySources();
        attachedModules();
        maneuverPenalty();
        System.out.println("AtmosphereRegression: " + checks + " checks passed");
    }

    private static void maneuverPenalty() {
        Unit ship = new Unit(), frame = new Unit();
        String key = "test_atmo";
        for (MutableStat stat : ship.maneuver.values()) {
            stat.modifyFlat(key, 12f);
            stat.modifyPercent(key, 15f);
            stat.modifyMult("other", .75f);
        }
        check(AtmosphereAPI.applyManeuverPenalty(ship.ship, key, .8f), "active maneuver penalty");
        checkModifiers(ship, key, .8f);
        check(AtmosphereAPI.applyManeuverPenalty(ship.ship, key, .6f), "change multiplier");
        checkModifiers(ship, key, .6f);
        for (float invalid : new float[]{Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -.1f, 1.1f}) {
            reject(() -> AtmosphereAPI.applyManeuverPenalty(ship.ship, key, invalid));
        }
        reject(() -> AtmosphereAPI.applyManeuverPenalty(ship.ship, " ", .5f));
        reject(() -> AtmosphereAPI.clearManeuverPenalty(ship.ship, null));
        checkModifiers(ship, key, .6f);
        AtmosphereAPI.grant(ship.ship, "pack");
        check(!AtmosphereAPI.applyManeuverPenalty(ship.ship, key, .6f), "new temporary adaptation clears old malus");
        checkModifiers(ship, key, null);
        AtmosphereAPI.revoke(ship.ship, "pack");
        check(AtmosphereAPI.applyManeuverPenalty(ship.ship, key, .5f), "penalty restored after revoke");
        checkModifiers(ship, key, .5f);
        frame.tags.add("pack_air");
        ship.parent = frame.ship;
        check(!AtmosphereAPI.applyManeuverPenalty(ship.ship, key, .5f), "parent adaptation clears old malus");
        checkModifiers(ship, key, null);
        ship.parent = null;
        check(AtmosphereAPI.applyManeuverPenalty(ship.ship, key, 0f), "zero multiplier after detachment");
        checkModifiers(ship, key, 0f);
        check(!AtmosphereAPI.applyManeuverPenalty(ship.ship, key, 1f), "neutral multiplier removes penalty");
        checkModifiers(ship, key, null);
        AtmosphereAPI.applyManeuverPenalty(ship.ship, key, .8f);
        AtmosphereAPI.clearManeuverPenalty(ship.ship, key);
        AtmosphereAPI.clearManeuverPenalty(ship.ship, key);
        checkModifiers(ship, key, null);
        check(!AtmosphereAPI.applyManeuverPenalty(null, key, .5f), "no player ship");
    }

    private static void checkModifiers(Unit ship, String key, Float expected) {
        ship.maneuver.forEach((name, stat) -> {
            var actual = stat.getMultStatMod(key);
            check((expected == null ? actual == null : actual != null && actual.value == expected)
                    && stat.getMultStatMod("other").value == .75f && stat.getFlatStatMod(key).value == 12f
                    && stat.getPercentStatMod(key).value == 15f, name + " modifier isolation");
        });
    }

    private static void permanentRules() {
        Unit unit = new Unit();
        check(!AtmosphereAPI.isAdapted((ShipAPI) null) && !AtmosphereAPI.isAdapted((ShipVariantAPI) null),
                "null targets");
        unit.mods.add("mechlib_mobile_suit");
        check(!AtmosphereAPI.isAdapted(unit.ship) && unit.data.isEmpty(), "identity alone confers no adaptation");
        unit.mods.add("pack_atmo");
        check(!AtmosphereAPI.isAdapted(unit.variant), "no implicit hullmod registration");
        AtmosphereAPI.registerHullmod(" pack_atmo ");
        AtmosphereAPI.registerHullmod("pack_atmo");
        check(AtmosphereAPI.isAdapted(unit.variant) && AtmosphereAPI.isAdapted(unit.ship), "hullmod");
        unit.mods.clear();
        check(!AtmosphereAPI.isAdapted(unit.ship), "hullmod removed");
        AtmosphereAPI.registerHull("pack_frame");
        unit.hullId = "pack_frame_skin";
        check(!AtmosphereAPI.isAdapted(unit.variant), "skin is a distinct hull");
        unit.hullId = "pack_frame_skin_default_D";
        check(!AtmosphereAPI.isAdapted(unit.ship), "damaged skin stays distinct");
        unit.hullId = "pack_frame_default_D";
        check(AtmosphereAPI.isAdapted(unit.ship) && AtmosphereAPI.isAdapted(unit.variant), "default D-hull suffix");
        unit.dParent = new Unit();
        unit.dParent.hullId = "pack_frame_skin";
        check(!AtmosphereAPI.isAdapted(unit.ship), "explicit parent wins over the ID suffix");
        unit.dParent.hullId = "pack_frame";
        unit.hullId = "custom_damaged_model";
        check(AtmosphereAPI.isAdapted(unit.variant), "D-parent metadata without suffix");
        unit.dParent = null;
        unit.hullId = "pack_frame";
        check(AtmosphereAPI.isAdapted(unit.ship) && AtmosphereAPI.isAdapted(unit.variant), "actual hull id");
        unit.variant = null;
        check(AtmosphereAPI.isAdapted(unit.ship), "hull without variant");
        Unit tagged = new Unit();
        AtmosphereAPI.registerHullTag("pack_air");
        check(!AtmosphereAPI.isAdapted(tagged.ship), "variant tag alone does not qualify");
        tagged.tags.add("pack_air");
        check(AtmosphereAPI.isAdapted(tagged.ship) && AtmosphereAPI.isAdapted(tagged.variant), "hull tag");
        unit.dParent = tagged;
        unit.hullId = "tagged_default_D";
        check(AtmosphereAPI.isAdapted(unit.ship), "D-parent tag");
        reject(() -> AtmosphereAPI.registerHullmod(null));
        reject(() -> AtmosphereAPI.registerHullTag(" "));
        reject(() -> AtmosphereAPI.registerHull(""));
    }

    private static void temporarySources() {
        Unit one = new Unit(), two = new Unit();
        two.variant = one.variant;
        AtmosphereAPI.grant(one.ship, "pack_a");
        AtmosphereAPI.grant(one.ship, "pack_a");
        AtmosphereAPI.grant(one.ship, "pack_b");
        check(AtmosphereAPI.isAdapted(one.ship) && !AtmosphereAPI.isAdapted(two.ship)
                && !AtmosphereAPI.isAdapted(one.variant), "ship-local grant");
        AtmosphereAPI.revoke(one.ship, "absent");
        AtmosphereAPI.revoke(one.ship, "pack_b");
        check(AtmosphereAPI.isAdapted(one.ship), "independent sources");
        AtmosphereAPI.revoke(one.ship, " pack_a ");
        AtmosphereAPI.revoke(one.ship, "pack_a");
        check(!AtmosphereAPI.isAdapted(one.ship) && one.data.isEmpty(), "idempotent grant, release and cleanup");
        one.mods.add("pack_atmo");
        AtmosphereAPI.grant(one.ship, "pack_a");
        AtmosphereAPI.revoke(one.ship, "pack_a");
        check(AtmosphereAPI.isAdapted(one.ship), "permanent grants survive removal");
        reject(() -> AtmosphereAPI.grant(one.ship, "  "));
        check(one.data.isEmpty(), "invalid source has no side effects");
    }

    private static void attachedModules() {
        Unit frame = new Unit(), core = new Unit(), module = new Unit();
        core.parent = frame.ship;
        module.parent = core.ship;
        AtmosphereAPI.grant(frame.ship, "pack_a");
        check(AtmosphereAPI.isAdapted(core.ship) && AtmosphereAPI.isAdapted(module.ship),
                "mounted core and nested module inherit");
        core.slot = null;
        check(!AtmosphereAPI.isAdapted(module.ship), "no inheritance through an empty slot");
        core.slot = SLOT;
        core.module = false;
        check(!AtmosphereAPI.isAdapted(core.ship), "detached core with stale parent");
        core.module = true;
        core.parent = null;
        check(!AtmosphereAPI.isAdapted(core.ship), "no inheritance after ejection");
        AtmosphereAPI.revoke(frame.ship, "pack_a");
        core.parent = frame.ship;
        frame.tags.add("pack_air");
        check(AtmosphereAPI.isAdapted(core.ship), "redocked core inherits current hull rules");
        frame.tags.clear();
        AtmosphereAPI.grant(core.ship, "pack_b");
        check(!AtmosphereAPI.isAdapted(frame.ship) && AtmosphereAPI.isAdapted(module.ship), "no upward propagation");
        AtmosphereAPI.revoke(core.ship, "pack_b");
        frame.parent = core.ship;
        check(!AtmosphereAPI.isAdapted(frame.ship) && !AtmosphereAPI.isAdapted(module.ship),
                "direct cycle and tail entering a cycle terminate");
        frame.parent = frame.ship;
        check(!AtmosphereAPI.isAdapted(frame.ship), "self-parent terminates");
    }

    private static final WeaponSlotAPI SLOT = proxy(WeaponSlotAPI.class, (p, m, a) -> null);

    private static final class Unit {
        final Set<String> mods = new HashSet<>(), tags = new HashSet<>();
        final Map<String, Object> data = new HashMap<>();
        final Map<String, MutableStat> maneuver = Map.of(
                "getMaxSpeed", new MutableStat(100f), "getAcceleration", new MutableStat(50f),
                "getMaxTurnRate", new MutableStat(90f), "getTurnAcceleration", new MutableStat(40f));
        final MutableShipStatsAPI stats = proxy(MutableShipStatsAPI.class, (p, m, a) -> {
            if (!maneuver.containsKey(m.getName())) throw new AssertionError(m);
            return maneuver.get(m.getName());
        });
        String hullId = "ordinary";
        Unit dParent;
        ShipAPI parent;
        boolean module = true;
        WeaponSlotAPI slot = SLOT;
        final ShipHullSpecAPI hull = proxy(ShipHullSpecAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getHullId" -> hullId;
            case "getDParentHullId" -> dParent == null ? null : dParent.hullId;
            case "getDParentHull" -> dParent == null ? null : dParent.hull;
            case "getBaseHullId" -> "pack_frame";
            case "hasTag" -> tags.contains(a[0]);
            default -> throw new AssertionError(m);
        });
        ShipVariantAPI variant = proxy(ShipVariantAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getHullSpec" -> hull;
            case "hasHullMod" -> mods.contains(a[0]);
            case "hasTag" -> "pack_air".equals(a[0]);
            default -> throw new AssertionError(m);
        });
        final ShipAPI ship = proxy(ShipAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getVariant" -> variant;
            case "getMutableStats" -> stats;
            case "getHullSpec" -> hull;
            case "getStationSlot" -> slot;
            case "getParentStation" -> parent;
            case "isStationModule" -> module && parent != null;
            case "getCustomData" -> data;
            case "setCustomData" -> data.put((String) a[0], a[1]);
            case "removeCustomData" -> data.remove(a[0]);
            default -> throw new AssertionError(m);
        });
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    private static void reject(Runnable invalid) {
        try {
            invalid.run();
            throw new AssertionError("Accepted invalid id");
        } catch (IllegalArgumentException expected) {
            checks++;
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
}
