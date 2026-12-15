package org.moci.mechlib.tests.ui;

import com.fs.starfarer.api.*;
import com.fs.starfarer.api.campaign.*;
import com.fs.starfarer.api.campaign.comm.*;
import com.fs.starfarer.api.characters.*;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.ui.*;
import com.fs.starfarer.api.util.DynamicStatsAPI;
import org.json.JSONArray;
import org.json.JSONObject;

import java.awt.Color;
import java.io.FileNotFoundException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Engine-side fixtures. No mod classes are on this class loader's classpath. */
public final class UiFixture {
    private static final Color BASE = new Color(80, 180, 190);
    private static final Color DARK = new Color(9, 19, 25);
    private static final Color BRIGHT = new Color(160, 245, 255);
    public final List<FleetMemberAPI> ships = new ArrayList<>();
    public final List<IntelInfoPlugin> intel = new ArrayList<>();
    public final Map<String, Object> saved = new HashMap<>();
    public final List<Object> buttons = new ArrayList<>();
    public final List<String> labels = new ArrayList<>();
    public final List<Object> checked = new ArrayList<>();
    public final List<String> images = new ArrayList<>();
    public final List<InteractionDialogPlugin> dialogs = new ArrayList<>();
    public final PersonAPI leader = person("lead"), pilot = person("pilot");
    public final CustomPanelAPI panel;
    public final IntelUIAPI ui;
    public FleetMemberAPI rejected;
    public boolean fleetAbsent;
    public String heading;
    public int checks;
    private float tabsWidth;

    @FunctionalInterface
    private interface Handler { Object call(Object[] args) throws Exception; }

    /** Minimal mutable API proxy. Object identity matters for stored wingmen. */
    private static final class Api<T> {
        final T value;
        final Map<String, Handler> handlers = new HashMap<>();
        final Map<String, Object> props = new HashMap<>();

        Api(Class<T> type) {
            value = type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) -> {
                String name = method.getName();
                switch (name) {
                    case "equals": return self == args[0];
                    case "hashCode": return System.identityHashCode(self);
                    case "toString": return type.getSimpleName() + props.getOrDefault("Id", "");
                }
                if (handlers.containsKey(name)) return handlers.get(name).call(args);
                if (name.startsWith("set") && method.getParameterCount() == 1) props.put(name.substring(3), args[0]);
                if (name.startsWith("get") && props.containsKey(name.substring(3))) return props.get(name.substring(3));
                Class<?> result = method.getReturnType();
                if (result == void.class) return null;
                if (result == boolean.class) return false;
                if (result == float.class) return 0f;
                if (result == int.class) return 0;
                if (result == long.class) return 0L;
                if (result == String.class) return "";
                if (result == Color.class) return Color.WHITE;
                if (result == List.class || result == Collection.class) return new ArrayList<>();
                if (result == Set.class) return new LinkedHashSet<>();
                if (result == Map.class) return new HashMap<>();
                if (result.isEnum()) return result.getEnumConstants()[0];
                if (result.isInstance(self)) return self;
                if (result.isInterface() && result.getName().startsWith("com.fs.starfarer.api.")) return new Api<>(result).value;
                return null;
            }));
        }
        Api<T> on(String method, Handler handler) { handlers.put(method, handler); return this; }
        Api<T> set(String property, Object v) { props.put(property, v); return this; }
    }

    public static PersonAPI person(String id) {
        var dynamic = new Api<>(DynamicStatsAPI.class).on("getMod", a -> new StatBonus());
        var stats = new Api<>(MutableCharacterStatsAPI.class).set("Level", 2).set("Dynamic", dynamic.value);
        return new Api<>(PersonAPI.class).set("Stats", stats.value).set("Id", id).set("NameString", "Test")
                .set("Name", new FullName("P", "Test", FullName.Gender.MALE)).set("PortraitSprite", "test.png").value;
    }

    public static FleetMemberAPI ship(String id, PersonAPI captain, String mod) {
        var hull = new Api<>(ShipHullSpecAPI.class).set("HullNameWithDashClass", "Hull").set("HullId", "test_hull")
                .set("DParentHullId", null);
        var variant = new Api<>(ShipVariantAPI.class).set("HullSpec", hull.value).on("hasHullMod", a -> mod.equals(a[0]));
        var stats = new Api<>(MutableShipStatsAPI.class).set("NumFighterBays", new MutableStat(1));
        return new Api<>(FleetMemberAPI.class).set("Id", id).set("HullSpec", hull.value).set("Variant", variant.value)
                .set("Captain", captain).set("ShipName", id).set("Stats", stats.value).value;
    }

    public UiFixture(String input) throws Exception {
        JSONObject assets = new JSONObject(Files.readString(Path.of(input)));
        JSONObject csv = assets.getJSONObject("csv"), text = assets.getJSONObject("text");
        JSONArray providers = assets.getJSONArray("providers");
        Set<String> enabled = new HashSet<>();
        for (int i = 0; i < providers.length(); i++) enabled.add(providers.getJSONObject(i).getString("modId"));
        var modManager = new Api<>(ModManagerAPI.class).on("isModEnabled", a -> enabled.contains(a[0]));
        var settings = new Api<>(SettingsAPI.class).set("ModManager", modManager.value)
                .set("ScreenWidth", 1280f).set("ScreenHeight", 720f)
                .on("getMergedSpreadsheetData", a -> providers)
                .on("loadJSON", a -> new JSONObject(text.getString((String) a[0])))
                .on("loadText", a -> text.getString((String) a[0]))
                .on("loadCSV", a -> {
                    String key = (String) a[0];
                    if (!csv.has(key)) throw new FileNotFoundException(key);
                    return csv.getJSONArray(key);
                });
        Global.setSettings(settings.value);
        Global.setFactory(new Api<>(FactoryAPI.class).on("createPerson", a -> person("ai")).value);
        var manager = new Api<>(IntelManagerAPI.class).on("getIntel", a -> new ArrayList<>(intel))
                .on("addIntel", a -> intel.add((IntelInfoPlugin) a[0])).on("removeIntel", a -> intel.remove(a[0]));
        var data = new Api<>(FleetDataAPI.class).set("Commander", leader).on("getMembersListCopy", a -> new ArrayList<>(ships))
                .on("addFleetMember", a -> { if (a[0] != rejected) ships.add((FleetMemberAPI) a[0]); return null; });
        var fleet = new Api<>(CampaignFleetAPI.class).set("FleetData", data.value);
        var faction = new Api<>(FactionAPI.class).set("BaseUIColor", BASE).set("DarkUIColor", DARK).set("BrightUIColor", BRIGHT);
        var sector = new Api<>(SectorAPI.class).on("getPlayerFleet", a -> fleetAbsent ? null : fleet.value)
                .set("PlayerPerson", leader).set("PlayerFaction", faction.value).set("PersistentData", saved).set("IntelManager", manager.value);
        for (String hook : List.of("addScript", "addTransientScript", "addListener", "addTransientListener")) {
            sector.on(hook, a -> { throw new AssertionError("Unexpected Intel hook: " + hook); });
        }
        Global.setSector(sector.value);
        var tip = new Api<>(TooltipMakerAPI.class).on("addButton", this::button).on("addAreaCheckbox", this::button)
                .on("addPara", a -> { labels.add(String.valueOf(a[0])); return null; })
                .on("addSectionHeading", a -> { if (heading == null) heading = String.valueOf(a[0]); return null; })
                .on("addImage", a -> { images.add(String.valueOf(a[0])); return null; });
        var container = new Api<>(CustomPanelAPI.class).on("createUIElement", a -> tip.value);
        panel = container.on("createCustomPanel", a -> container.value).value;
        ui = new Api<>(IntelUIAPI.class).on("showDialog", a -> dialogs.add((InteractionDialogPlugin) a[1]))
                .on("updateUIForItem", a -> {
                    if (intel.size() != 1 || a[0] != intel.get(0)) throw new AssertionError("Unexpected refresh owner");
                    return null;
                }).value;
    }

    /** Reach the handoff to the visual delegate. No GL context or frame rendering required. */
    public void initDialog(int index) {
        List<CustomVisualDialogDelegate> delegates = new ArrayList<>();
        var dialog = new Api<>(InteractionDialogAPI.class).on("showCustomVisualDialog", a -> {
            float width = (float) a[0], height = (float) a[1];
            check(width > 0 && width <= 1280 && height > 0 && height <= 720, "dialog fits viewport");
            delegates.add((CustomVisualDialogDelegate) a[2]);
            return null;
        });
        dialogs.get(index).init(dialog.value);
        check(delegates.size() == 1 && delegates.get(0).getCustomPanelPlugin() != null, "visual delegate created");
    }

    private ButtonAPI button(Object[] a) {
        Object id = a[1];
        buttons.add(id);
        labels.add(String.valueOf(a[0]));
        if (a[0] instanceof String label && !label.isEmpty() && a.length == 8 && a[4] instanceof Color) {
            if (!BASE.equals(a[2]) || !DARK.equals(a[3]) || !BRIGHT.equals(a[4])) throw new AssertionError("Tab colors: " + label);
            if ((float) a[5] <= 0 || (float) a[6] <= 0) throw new AssertionError("Tab size: " + label);
            tabsWidth += (tabsWidth == 0 ? 0 : 4) + (float) a[5];
        }
        return new Api<>(ButtonAPI.class).on("setChecked", v -> { if ((boolean) v[0]) checked.add(id); return null; }).value;
    }

    public void render(IntelInfoPlugin owner, float width) {
        buttons.clear(); labels.clear(); images.clear(); checked.clear(); heading = null; tabsWidth = 0;
        owner.createLargeDescription(panel, width, 500);
        check(tabsWidth > 0 && tabsWidth <= width + 0.01f && checked.size() == 1 && heading != null,
                "tab widths, colors, selection and heading at " + width);
    }

    public void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label + " heading=" + heading + " labels=" + labels + " buttons=" + buttons);
        checks++;
    }
}
