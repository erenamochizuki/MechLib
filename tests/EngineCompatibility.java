package org.moci.mechlib.tests;

import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.campaign.CampaignUIAPI.CoreUITradeMode;
import com.fs.starfarer.api.campaign.CoreUIAPI;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.loading.VariantSource;
import com.fs.starfarer.api.combat.WeaponAPI.WeaponSize;
import com.fs.starfarer.api.loading.WeaponSpecAPI;
import data.campaign.fighter.Moci_FighterLoadoutRegistry;
import data.campaign.fighter.Moci_FighterMarketAccess;
import data.campaign.fighter.Moci_FighterRefitBudget;

import java.lang.reflect.Modifier;
import java.util.Arrays;

/** Host JVM only. Each run owns its real, initially empty engine registries. */
public final class EngineCompatibility {
    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }

    public static void main(String[] args) throws Exception {
        check(Moci_FighterLoadoutRegistry.init(), Moci_FighterLoadoutRegistry.getUnavailableReason());
        // Global stays unset. Full campaign lookups require the economy and game settings.
        var factory = Arrays.stream(Class.forName("com.fs.starfarer.settings.StarfarerSettings").getMethods())
                .filter(m -> Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 0
                        && m.getReturnType() == SettingsAPI.class).findFirst().orElseThrow();
        var settings = (SettingsAPI) factory.invoke(null);
        var hullType = Arrays.stream(Class.forName("com.fs.starfarer.loading.specs.HullVariantSpec").getConstructors())
                .filter(c -> c.getParameterCount() == 2 && ShipHullSpecAPI.class.isAssignableFrom(c.getParameterTypes()[1]))
                .findFirst().orElseThrow().getParameterTypes()[1];
        var hull = (ShipHullSpecAPI) hullType.getConstructor(String.class).newInstance("mechlib_fixture");
        var variant = settings.createEmptyVariant("mechlib_fixture_Test", hull);
        settings.putSpec(variant.getClass(), variant.getHullVariantId(), variant);
        check(!settings.getAllVariantIds().contains(variant.getHullVariantId()), "re-evaluate the public variant writer");
        check(Moci_FighterLoadoutRegistry.registerVariant(variant)
                && settings.getAllVariantIds().contains(variant.getHullVariantId()), "variant not visible to SettingsAPI");
        var wing = Moci_FighterLoadoutRegistry.createWingSpec();
        var source = Moci_FighterLoadoutRegistry.createWingSpec();
        check(wing != null && source != null && Moci_FighterLoadoutRegistry.inheritUnsettableWingFields(wing, source),
                "native wing fields unavailable");
        wing.setId("mechlib_fixture_wing");
        wing.setVariantId(variant.getHullVariantId());
        settings.putSpec(wing.getClass(), wing.getId(), wing);
        check(settings.getFighterWingSpec(wing.getId()) == null && !settings.getAllFighterWingSpecs().contains(wing),
                "re-evaluate the public wing writer");
        check(Moci_FighterLoadoutRegistry.registerWing(wing.getId(), wing)
                && settings.getFighterWingSpec(wing.getId()) == wing && settings.getAllFighterWingSpecs().contains(wing),
                "wing not visible to SettingsAPI");
        checkWreck(settings, hull);

        var type = Class.forName("com.fs.starfarer.loading.specs.BaseWeaponSpec");
        var weapon = (WeaponSpecAPI) type.getConstructor(String.class).newInstance("fixture");
        type.getMethod("setSize", WeaponSize.class).invoke(weapon, WeaponSize.SMALL);
        weapon.setOrdnancePointCost(12.125f);
        check(weapon.getOrdnancePointCost(null) == 12f && Moci_FighterRefitBudget.weaponPoints(weapon, "") == 13,
                "fractional OP lost before the ceiling");
        weapon.setOrdnancePointCost(8f);
        check(Moci_FighterRefitBudget.weaponPoints(weapon, "") == 8, "runtime OP change ignored");

        var coreUI = Moci_FighterMarketAccess.class.getDeclaredMethod("coreUI", CoreUITradeMode.class);
        coreUI.setAccessible(true);
        var ui = (CoreUIAPI) coreUI.invoke(null, CoreUITradeMode.OPEN);
        check(ui.getTradeMode() == CoreUITradeMode.OPEN, "trade mode");
        for (var method : CoreUIAPI.class.getMethods()) {
            if (!Modifier.isAbstract(method.getModifiers())) continue;
            var implementation = ui.getClass().getMethod(method.getName(), method.getParameterTypes());
            check(!Modifier.isAbstract(implementation.getModifiers()), "missing CoreUI method " + method);
        }
        System.out.println("Native variant, wing, OP and market compatibility checks passed");
    }

    private static void checkWreck(SettingsAPI settings, ShipHullSpecAPI hull) throws Exception {
        var core = settings.createEmptyVariant("core", hull);
        core.setSource(VariantSource.REFIT);
        core.setWingId(0, "mechlib_fixture_wing");
        core.setWingId(2, "mechlib_fixture_wing");
        ShipVariantAPI[] frame = {settings.createEmptyVariant("frame", hull)};
        frame[0].setModuleVariant("CORE", core);
        var member = (FleetMemberAPI) java.lang.reflect.Proxy.newProxyInstance(FleetMemberAPI.class.getClassLoader(),
                new Class<?>[]{FleetMemberAPI.class}, (p, method, args) -> switch (method.getName()) {
                    case "getVariant" -> frame[0];
                    case "setVariant" -> { frame[0] = (ShipVariantAPI) args[0]; yield null; }
                    default -> throw new AssertionError(method);
                });
        var strip = Class.forName("org.moci.mechlib.core.SurvivingCore")
                .getDeclaredMethod("stripWreck", FleetMemberAPI.class, String.class);
        strip.setAccessible(true);
        strip.invoke(null, member, "CORE");
        check(frame[0].getModuleVariant("CORE").getFittedWings().isEmpty() && core.getFittedWings().size() == 2,
                "removable wings in sparse bays duplicated on wreck");
    }
}
