package org.moci.mechlib.tests;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.loading.*;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.*;
import org.moci.mechlib.example.rx78.weapons.*;

/** No Moci or FilmShield on the classpath. Exercise both hands on two independent variants. */
public class Rx78Regression {
    static final String ROOT = "Gundam_RX_78_2";
    static final String SWAP = ROOT + "_WeaponSwap_";
    static final Moci_WeaponSwitchHullMod manager = new Moci_WeaponSwitchHullMod();
    static int checks;

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }

    static <T> T mock(Class<T> type, InvocationHandler h) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, h));
    }

    static final class Build {
        final Set<String> mods = new LinkedHashSet<>();
        final Map<String,String> guns = new HashMap<>();
        final ShipAPI ship;
        final MutableShipStatsAPI stats;
        final ShipVariantAPI variant;

        Build(String id) {
            ShipHullSpecAPI hull = mock(ShipHullSpecAPI.class, (p,m,a) ->
                    "getHullId".equals(m.getName()) ? id : null);
            WeaponSlotAPI slot = mock(WeaponSlotAPI.class, (p,m,a) -> null);
            variant = mock(ShipVariantAPI.class, (p,m,a) -> switch (m.getName()) {
                case "equals" -> p == a[0];
                case "hashCode" -> System.identityHashCode(p);
                case "getHullSpec" -> hull;
                case "getHullMods" -> mods;
                case "hasHullMod" -> mods.contains(a[0]);
                case "addMod" -> mods.add((String)a[0]);
                case "getSlot" -> slot;
                case "getWeaponId" -> guns.get(a[0]);
                case "clearSlot" -> guns.remove(a[0]);
                case "addWeapon" -> guns.put((String)a[0], (String)a[1]);
                default -> throw new AssertionError(m);
            });
            stats = mock(MutableShipStatsAPI.class, (p,m,a) -> variant);
            ship = mock(ShipAPI.class, (p,m,a) -> switch (m.getName()) {
                case "getVariant" -> variant;
                case "getOriginalOwner" -> 0;
                default -> throw new AssertionError(m);
            });
        }

        void apply() {
            manager.applyEffectsBeforeShipCreation(ShipAPI.HullSize.FRIGATE, stats, ROOT + "_WeaponSwap");
            manager.applyEffectsAfterShipCreation(ship, ROOT + "_WeaponSwap");
            for (String id : mods) {
                var mode = new Moci_WeaponSwitchHullMod2();
                mode.init(mock(HullModSpecAPI.class, (p,m,a) -> id));
                mode.applyEffectsAfterShipCreation(ship, id);
            }
        }

        void expect(String left, String right) {
            check(mods.equals(Set.of(SWAP+"left_"+left, SWAP+"right_"+right)), mods.toString());
            check(guns.equals(Map.of("ARM_L_SOURCE", ROOT+"_arm_left_gun_"+left,
                    "ARM_R_SOURCE", ROOT+"_arm_right_gun_"+right)), guns.toString());
        }
    }

    public static void main(String[] args) {
        var spec = mock(WeaponSpecAPI.class, (p,m,a) -> null);
        Global.setSettings(mock(SettingsAPI.class, (p,m,a) ->
                "getWeaponSpec".equals(m.getName()) ? spec : null));
        Build one = new Build(ROOT), two = new Build(ROOT), original = new Build("Moci_RX_78_2");
        original.apply();
        check(original.mods.isEmpty() && original.guns.isEmpty(), "original hull modified");
        one.apply();
        one.expect("bazooka","rifle");
        Build damaged = new Build(ROOT + "_default_D");
        damaged.apply();
        damaged.expect("bazooka","rifle");
        two.mods.addAll(Set.of(SWAP+"left_Sabre", SWAP+"right_Sabre"));
        two.apply();
        two.expect("Sabre","Sabre");
        one.mods.remove(SWAP+"right_rifle");
        one.apply();
        one.expect("bazooka","bazooka");
        one.mods.remove(SWAP+"left_bazooka");
        one.mods.remove(SWAP+"right_bazooka");
        one.apply();
        one.expect("Sabre","Sabre");
        one.mods.clear();
        one.apply();
        one.expect("bazooka","rifle");
        two.apply();
        two.expect("Sabre","Sabre");
        check(Moci_BladeEffectPlugin.calculateDistanceDamageMultiplier(70f,70f)==1f,"base range");
        check(Moci_BladeEffectPlugin.calculateDistanceDamageMultiplier(210f,70f)==0.3f,"falloff floor");
        System.out.println("RX-78-2: " + checks + " checks passed");
    }
}
