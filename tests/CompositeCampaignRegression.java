package org.moci.mechlib.tests;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.ModManagerAPI;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.campaign.FleetDataAPI;
import com.fs.starfarer.api.campaign.SectorAPI;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.impl.campaign.ids.Stats;
import com.fs.starfarer.api.loading.VariantSource;
import com.fs.starfarer.api.util.DynamicStatsAPI;
import org.json.JSONArray;
import org.json.JSONObject;
import org.moci.mechlib.api.*;
import org.moci.mechlib.core.CompositeFrameHullmod;
import org.moci.mechlib.core.ContentRegistry;

import java.lang.reflect.Proxy;
import java.util.*;
import java.util.function.BiFunction;

import static org.moci.mechlib.api.CompositeCampaignAPI.*;

/** Two real provider registrations and an in-memory player's market, fleet and loadout store. */
public final class CompositeCampaignRegression {
    private static int checks;
    private static String market;
    private static final Map<String, Object> saved = new LinkedHashMap<>();
    private static final List<FleetMemberAPI> fleet = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        loadProviders();
        var fleetData = fake(FleetDataAPI.class, (n,a) -> n.equals("getMembersListCopy") ? List.copyOf(fleet) : null);
        var player = fake(CampaignFleetAPI.class, (n,a) -> n.equals("getFleetData") ? fleetData : null);
        var open = fake(MarketAPI.class, (n,a) -> n.equals("getId") ? market : null);
        Global.setSector(fake(SectorAPI.class, (n,a) -> switch (n) {
            case "getPersistentData" -> saved;
            case "getCurrentlyOpenMarket" -> market == null ? null : open;
            case "getPlayerFleet" -> player;
            default -> null;
        }));
        marketStorage();
        swap();
        damagedCores();
        System.out.println("CompositeCampaignRegression: " + checks + " checks passed");
    }

    private static void loadProviders() throws Exception {
        var ordinary = new CompositeProfile("PARENT", true, 0f, false, false);
        CompositeUnitAPI.registerFrame("custom", ordinary);
        var rows = new JSONArray().put(new JSONObject().put("modId", "pack").put("config", "units.json"));
        var mods = fake(ModManagerAPI.class, (n,a) -> n.equals("isModEnabled"));
        var data = new JSONObject("""
                {
                  "mobileSuitHullmods":["my_suit"],
                  "transformProfiles":{"pilot":{"initialMode":"a","modes":[{"id":"a"}]}},
                  "compositeProfiles":{"frame":{"moduleSlotId":"CORE","coreDependent":true,
                    "manualEject":true,"allowRedock":true,"ejectHullFraction":0.25,
                    "coreDeploymentPoints":{"pilot":0,"heavy":4}},
                    "custom_default_D":{"moduleSlotId":"CORE","manualEject":true,"keepCoreOnFrameLoss":true,
                    "coreDeploymentPoints":{"heavy":7}}}
                }
                """);
        Global.setSettings(fake(SettingsAPI.class, (n,a) -> switch (n) {
            case "getMergedSpreadsheetData" -> rows;
            case "getModManager" -> mods;
            case "loadJSON" -> data;
            default -> null;
        }));
        ContentRegistry.initialize();
        check(CompositeUnitAPI.getProfile("custom") == ordinary
                && CompositeUnitAPI.getProfile("custom_default_D").manualEject()
                && getExtraDeploymentPoints(new Variant("custom_default_D", core("heavy")).api) == 7f,
                "an earlier parent registration must not hide a provider's explicit D-hull row");
        check(!ordinary.keepCoreOnFrameLoss() && !CompositeUnitAPI.getProfile("frame_default_D").keepCoreOnFrameLoss()
                && CompositeUnitAPI.getProfile("custom_default_D").keepCoreOnFrameLoss(),
                "independent cores are opt-in for Java and JSON, including damaged models");
        check(new CompositeProfile("CORE", true, .25f, true, true).equals(CompositeUnitAPI.getProfile("frame")),
                "JSON frame profile");
        check(TransformAPI.getProfile("pilot") != null && CollisionAPI.isMobileSuit(fake(ShipVariantAPI.class,
                (n,a) -> n.equals("hasHullMod") && "my_suit".equals(a[0]))), "sibling registry entries coexist");
        registerCore("frame", "extra", 2f);
        check(getExtraDeploymentPoints(new Variant("frame", core("extra")).api) == 2f, "Java cost extension");
        for (float value : new float[]{Float.NaN, Float.POSITIVE_INFINITY, -1f}) {
            try {
                registerCore("frame", "heavy", value);
                throw new AssertionError("invalid surcharge accepted");
            } catch (IllegalArgumentException expected) { checks++; }
        }
    }

    private static void marketStorage() {
        var deposit = core("heavy");
        check(!parkCore("slot", deposit) && takeCore("slot") == null && getParkedCores().isEmpty(), "closed market");
        market = "a";
        check(!parkCore(" ", deposit) && !parkCore("invalid", null) && !parkCore("fighter", core("fighter")),
                "invalid parking input");
        check(parkCore("b_slot", deposit) && !parkCore("b_slot", core("pilot")), "occupied slot protected");
        deposit.setHullVariantId("inventory");
        Map<String, ShipVariantAPI> preview = getParkedCores();
        check("heavy".equals(preview.get("b_slot").getHullVariantId()), "park clones input");
        try {
            preview.clear();
            throw new AssertionError("writable preview");
        } catch (UnsupportedOperationException expected) { checks++; }
        preview.get("b_slot").setHullVariantId("preview");
        check("heavy".equals(getParkedCores().get("b_slot").getHullVariantId()), "detached preview");
        market = "a_b";
        check(getParkedCores().isEmpty() && takeCore("slot") == null && parkCore("slot", core("pilot")),
                "market and slot separators do not alias");
        market = null;
        MechLibAPI.registerVariantProvider("external", sector -> List.of(core("external")));
        List<String> wings = new ArrayList<>();
        for (var variant : MechLibAPI.referencedVariants(Global.getSector())) {
            wings.addAll(variant.getWings());
            variant.setHullVariantId("cleanup");
        }
        Collections.sort(wings);
        check(wings.equals(List.of("external_wing", "heavy_wing", "pilot_wing")),
                "all parked markets and independent provider visible with no market open");
        market = "a_b";
        check("pilot".equals(takeCore("slot").getHullVariantId()) && takeCore("slot") == null,
                "cleanup isolated, withdraw once");
        market = "a";
        check("heavy".equals(getParkedCores().get("b_slot").getHullVariantId()), "first market survives");
    }

    private static void swap() {
        Frame frame = new Frame();
        var member = frame.api;
        ShipVariantAPI original = frame.variant;
        var events = new ArrayList<String>();
        var listener = new CompositeListener() {
            @Override public void onCoreSwapped(FleetMemberAPI who, ShipVariantAPI previous, ShipVariantAPI next) {
                check(who == member && next.getHullVariantId().equals(frame.coreId()), "callback after commit");
                events.add(previous.getHullVariantId() + ">" + next.getHullVariantId());
                previous.setHullVariantId("event-prev");
                next.setHullVariantId("event-next");
            }
        };
        CompositeUnitAPI.addListener(listener);
        CompositeUnitAPI.addListener(listener);
        check(!swapCore(member, "b_slot"), "foreign frame rejected");
        fleet.add(member);
        check(parkCore("other", core("other")) && !swapCore(member, "other"), "unsupported core rejected");
        check(!swapCore(member, "missing") && !swapCore(member, "b_slot"), "missing slot or DP hullmod");
        frame.base.dpHullmod = true;
        market = "a_b";
        check(!swapCore(member, "b_slot") && frame.updates == 0, "wrong market cannot swap");
        market = "a";
        frame.rejectNext = true;
        check(!swapCore(member, "b_slot") && frame.variant == original && frame.updates == 2,
                "engine rejects module, original restored");
        frame.failUpdate = true;
        try {
            swapCore(member, "b_slot");
            throw new AssertionError("lost engine error");
        } catch (IllegalStateException expected) {
            check("update failed".equals(expected.getMessage()), "engine error preserved");
        }
        check(frame.variant == original && "pilot".equals(frame.coreId()) && frame.dp.getFlatBonus() == 1f
                && events.isEmpty() && "heavy".equals(getParkedCores().get("b_slot").getHullVariantId()),
                "failed update rolls back DP, module and parked core without callbacks");
        check(swapCore(member, "b_slot") && "heavy".equals(frame.coreId()) && frame.variant != original
                && "pilot".equals(original.getModuleVariant("CORE").getHullVariantId()), "swap on frame copy");
        check(frame.variant.getSource() == VariantSource.REFIT
                && frame.variant.getModuleVariant("CORE").getSource() == VariantSource.REFIT, "refit sources");
        check("pilot".equals(getParkedCores().get("b_slot").getHullVariantId())
                && events.equals(List.of("pilot>heavy")), "callback copies and no duplicates");
        member.updateStats();
        check(getExtraDeploymentPoints(frame.variant) == 4f && frame.dp.getFlatBonus() == 5f,
                "surcharge does not stack on repeated update");
        CompositeUnitAPI.removeListener(listener);
        check(swapCore(member, "b_slot") && "pilot".equals(frame.coreId()) && events.size() == 1
                && frame.dp.getFlatBonus() == 1f, "prepaid core clears only its own DP and unsubscribes");
    }

    private static void damagedCores() {
        Frame frame = new Frame();
        fleet.add(frame.api);
        frame.variant = new Variant("frame_default_D", core("pilot_default_D")).api;
        check(parkCore("damaged", core("heavy_default_D")) && !swapCore(frame.api, "damaged"),
                "damaged frame cannot evade the DP hullmod requirement");
        var paid = new Variant("frame_default_D", core("pilot_default_D"));
        paid.dpHullmod = true;
        frame.variant = paid.api;
        check(swapCore(frame.api, "damaged") && getExtraDeploymentPoints(frame.variant) == 4f
                && frame.dp.getFlatBonus() == 5f, "frame and core both inherit their DP rules");
        check("heavy_default_D".equals(frame.coreId())
                && "pilot_default_D".equals(getParkedCores().get("damaged").getHullSpec().getHullId()),
                "exchange preserves actual damaged loadouts");
        check(parkCore("skin", core("heavy_skin_default_D")) && !swapCore(frame.api, "skin"),
                "damaged skin remains unlisted");
        registerCore("frame", "heavy_default_D", 0f);
        check(getExtraDeploymentPoints(frame.variant) == 0f, "explicit zero cost overrides inherited cost");
        CompositeUnitAPI.registerFrame("free", CompositeUnitAPI.getProfile("frame"));
        frame.variant = new Variant("free_default_D", core("heavy")).api;
        check(parkCore("same", core("heavy_default_D")) && swapCore(frame.api, "same")
                && swapCore(frame.api, "same") && !swapCore(frame.api, "skin"),
                "no cost table allows the same hull in either damage state only");
    }

    private static ShipVariantAPI core(String hull) { return new Variant(hull, null).api; }

    private static final class Variant {
        final ShipVariantAPI api;
        String id;
        ShipVariantAPI module;
        VariantSource source = VariantSource.STOCK;
        boolean dpHullmod;

        Variant(String hull, ShipVariantAPI installed) {
            id = hull;
            module = installed;
            var spec = fake(ShipHullSpecAPI.class, (n,a) -> n.equals("getHullId") ? hull : null);
            api = fake(ShipVariantAPI.class, (n,a) -> switch (n) {
                case "getHullSpec" -> spec;
                case "isFighter" -> hull.equals("fighter");
                case "getWings" -> List.of(hull + "_wing");
                case "getHullVariantId" -> id;
                case "setHullVariantId" -> id = (String) a[0];
                case "hasHullMod" -> dpHullmod && DP_HULLMOD.equals(a[0]);
                case "getStationModules" -> module == null ? Map.of() : Map.of("CORE", module.getHullVariantId());
                case "getModuleVariant" -> "CORE".equals(a[0]) ? module : null;
                case "setModuleVariant" -> module = (ShipVariantAPI) a[1];
                case "setSource" -> source = (VariantSource) a[0];
                case "getSource" -> source;
                case "clone" -> {
                    var copy = new Variant(hull, module == null ? null : module.clone());
                    copy.id = id;
                    copy.source = source;
                    copy.dpHullmod = dpHullmod;
                    yield copy.api;
                }
                default -> null;
            });
        }
    }

    private static final class Frame {
        final Variant base = new Variant("frame", core("pilot"));
        ShipVariantAPI variant = base.api;
        final StatBonus dp = new StatBonus();
        final FleetMemberAPI api;
        boolean rejectNext, failUpdate;
        int updates;

        Frame() {
            dp.modifyFlat("other_mod", 1f);
            var dynamic = fake(DynamicStatsAPI.class, (n,a) ->
                    n.equals("getMod") && Stats.DEPLOYMENT_POINTS_MOD.equals(a[0]) ? dp : null);
            var stats = fake(MutableShipStatsAPI.class, (n,a) -> switch (n) {
                case "getVariant" -> variant;
                case "getDynamic" -> dynamic;
                default -> null;
            });
            var hullmod = new CompositeFrameHullmod();
            api = fake(FleetMemberAPI.class, (n,a) -> switch (n) {
                case "getVariant" -> variant;
                case "setVariant" -> {
                    variant = (ShipVariantAPI) a[0];
                    if (rejectNext) {
                        rejectNext = false;
                        variant = variant.clone();
                        variant.setModuleVariant("CORE", core("wrong"));
                    }
                    yield null;
                }
                case "updateStats" -> {
                    updates++;
                    hullmod.applyEffectsBeforeShipCreation(ShipAPI.HullSize.CRUISER, stats, DP_HULLMOD);
                    if (failUpdate) {
                        failUpdate = false;
                        throw new IllegalStateException("update failed");
                    }
                    yield null;
                }
                default -> null;
            });
        }

        String coreId() { return variant.getModuleVariant("CORE").getHullVariantId(); }
    }

    private static <T> T fake(Class<T> type, BiFunction<String, Object[], Object> handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p,m,a) -> {
            if (m.getName().equals("equals")) return p == a[0];
            if (m.getName().equals("hashCode")) return System.identityHashCode(p);
            Object value = handler.apply(m.getName(), a);
            if (value == null && m.getReturnType() == boolean.class) return false;
            return value;
        }));
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }
}
