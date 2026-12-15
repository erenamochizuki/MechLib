package data.campaign.fighter;

import com.fs.starfarer.api.campaign.comm.IntelInfoPlugin;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.loading.FighterWingSpecAPI;
import com.fs.starfarer.api.ui.*;
import data.campaign.intel.Moci_CombatSquadManagerIntel;
import data.campaign.intel.Moci_CombatSquadManagerIntel.Tab;
import data.hullmods.combatsquad.Moci_CombatSquadConfigLoader;
import data.hullmods.combatsquad.Moci_StoredWingmen;
import data.scripts.util.Moci_TextLoader;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.moci.mechlib.api.ManagementPageProvider;
import org.moci.mechlib.api.MechLibAPI;
import org.moci.mechlib.tests.ui.UiFixture;
import static org.moci.mechlib.tests.ui.UiFixture.ship;

/** Same package as the loadout registry for its test-only backend. No Moci dependencies. */
public final class ManagementUiTest {
    private static final String PREFIX = "moci_combatSquad_";
    private final UiFixture f;
    private final Moci_CombatSquadManagerIntel owner;

    public static void run(UiFixture fixture, String scenario) {
        ManagementUiTest test = new ManagementUiTest(fixture);
        if (scenario.equals("standalone")) {
            test.standalone();
            test.squad();
            test.extensions();
            test.reset();
        } else {
            test.checkDirectory();
        }
    }

    ManagementUiTest(UiFixture fixture) {
        f = fixture;
        Moci_FighterLoadoutRegistry.backend = new Moci_FighterLoadoutRegistry.Backend() {
            public boolean registerVariant(ShipVariantAPI v) { throw new AssertionError("write variant"); }
            public boolean registerWing(String id, FighterWingSpecAPI w) { throw new AssertionError("write wing"); }
            public FighterWingSpecAPI createWing() { throw new AssertionError("create wing"); }
        };
        Moci_TextLoader.reload();
        Moci_CombatSquadConfigLoader.loadAllConfigs();
        owner = Moci_CombatSquadManagerIntel.ensureRegistered();
        f.check(owner == Moci_CombatSquadManagerIntel.ensureRegistered() && f.intel.equals(List.of(owner)), "register once");
        f.intel.add(new Moci_CombatSquadManagerIntel());
        f.check(Moci_CombatSquadManagerIntel.ensureRegistered() == owner && f.intel.equals(List.of(owner)), "deduplicate");
    }

    private void render() { f.render(owner, 560); }
    private void click(Object button) { owner.buttonPressConfirmed(button, f.ui); }

    private void checkDirectory() {
        render();
        f.check(f.buttons.equals(List.of(Tab.AIR_SQUADRON, Tab.FLEET, Tab.HELP)), "directory enables squads, no AI");
        f.check(f.checked.equals(List.of(Tab.AIR_SQUADRON)) && f.labels.stream().anyMatch(t -> t.contains("母舰")),
                "empty fleet still defaults to carriers");
    }

    private void standalone() {
        render();
        f.check(f.buttons.equals(List.of(Tab.AIR_SQUADRON)) && f.checked.equals(f.buttons), "only air tab");
        f.check("航空中队管理".equals(f.heading) && f.labels.stream().anyMatch(t -> t.contains("母舰")), "air empty state");
        f.ships.add(ship("carrier", null, Moci_FighterLoadoutService.HULLMOD_ID));
        render();
        var action = List.of("open_air_squadron", "carrier");
        f.check(f.buttons.contains(action) && f.labels.stream().anyMatch(t -> t.contains("未分配军官")), "officerless carrier");
        click(action);
        f.check(f.dialogs.size() == 1 && f.dialogs.get(0).getClass().getName().contains("Moci_AirSquadronDialog"), "air dialog");
        f.initDialog(0);
        click(List.of("open_air_squadron", "missing"));
        f.check(f.dialogs.size() == 1, "revalidate departed carrier");
    }

    private void squad() {
        f.ships.add(ship("flag", f.leader, "Moci_CombatSquad"));
        render();
        f.check(f.buttons.containsAll(List.of(Tab.FLEET, Tab.HELP, Tab.AIR_SQUADRON)), "installed squad enables tab");
        click(Tab.FLEET);
        render();
        var open = List.of("open_squad", "flag");
        f.check(f.buttons.contains(open) && !f.buttons.contains(List.of("open_squad", "carrier")), "filter squad ships");
        f.saved.put(PREFIX + "squadSize_lead", 1);
        f.saved.put(PREFIX + "squadName_lead", "Blue");
        f.saved.put(PREFIX + "pilot_0_lead", f.pilot);
        f.saved.put(PREFIX + "exp_0_lead", 100000f);
        click(open);
        for (float width : new float[]{560, 1100}) {
            f.render(owner, width);
            f.check(f.buttons.containsAll(List.of(0, "back_to_fleet", List.of("lead", 0, "assign_ship"),
                    List.of("lead", 0, "skill_selection"), List.of("lead", 0, "elite_selection"))), "inline controls at " + width);
        }
        // Use the actual text fields emitted by the production buttons.
        for (Object button : List.copyOf(f.buttons)) {
            if (!(button instanceof List<?> args) || !(args.get(args.size() - 1) instanceof TextFieldAPI field)) continue;
            field.setText("New");
            if (args.size() == 4) ((TextFieldAPI) args.get(2)).setText("Last");
            click(button);
        }
        f.check("New".equals(f.saved.get(PREFIX + "squadName_lead")), "rename squad");
        f.check("New".equals(f.saved.get(PREFIX + "callsign_0_lead")), "callsign");
        f.check("Last".equals(f.pilot.getName().getLast()) && "New".equals(f.pilot.getName().getFirst()), "pilot name");
        click(List.of(f.leader, 0, "portrait.png"));
        f.check("portrait.png".equals(f.pilot.getPortraitSprite()), "portrait");
        click(List.of("lead", 0, "assign_ship"));
        click(Tab.AIR_SQUADRON);
        render();
        f.check(f.buttons.contains(List.of("open_air_squadron", "carrier")), "tab switch cancels picker");
        click(Tab.FLEET);
        click(open);
        for (String action : List.of("assign_ship", "skill_selection", "elite_selection")) {
            click(List.of("lead", 0, action));
            render();
            String cancel = action.equals("assign_ship") ? "ship_cancel" : "skill_cancel";
            f.check(f.buttons.contains(cancel), action + " picker");
            click(cancel);
        }
    }

    private final class Extension implements ManagementPageProvider {
        int actions, renders, opened;
        Runnable fallback;
        public String id() { return "test.ext"; }
        public String title() { return "Test"; }
        public Page createPage(IntelInfoPlugin host) {
            f.check(host == owner, "page owner");
            return new Page() {
                public void render(CustomPanelAPI panel, TooltipMakerAPI info, float w, float h) { renders++; }
                public void buttonPressConfirmed(Object id, IntelUIAPI ui) { actions++; }
            };
        }
        public boolean openSquadDetail(IntelUIAPI ui, IntelInfoPlugin host, String id, Runnable showInline) {
            opened++;
            fallback = showInline;
            return true;
        }
    }

    private void extensions() {
        var first = new Extension();
        var current = new Extension();
        MechLibAPI.registerPage(first);
        MechLibAPI.registerPage(current);
        render();
        f.check(Collections.frequency(f.buttons, current) == 1 && !f.buttons.contains(first), "replace same page id");
        click(current);
        render();
        click("back_to_fleet");
        f.check(current.renders == 1 && current.actions == 1 && f.checked.contains(current), "extension input scoped");
        click(Tab.FLEET);
        click(List.of("open_squad", "flag"));
        f.check(current.opened == 1, "dialog hook");
        current.fallback.run();
        render();
        f.check(current.opened == 1 && f.buttons.contains("back_to_fleet"), "async fallback bypasses extension");
    }

    private void reset() {
        click(Tab.HELP);
        render();
        f.check(f.buttons.contains("reset_config") && owner.doesButtonHaveConfirmDialog("reset_config"), "confirm reset");
        String key = Moci_StoredWingmen.PREFIX + "lead_0";
        var first = ship("wingman1", null, "");
        var second = ship("wingman2", null, "");
        f.saved.put(key, first);
        f.saved.put("foreign", 7);
        f.fleetAbsent = true;
        click("reset_config");
        f.check(f.saved.get(key) == first && f.saved.get(PREFIX + "pilot_0_lead") == f.pilot, "no fleet retains original");
        f.fleetAbsent = false;
        f.saved.put(Moci_StoredWingmen.PREFIX + "lead_1", second);
        f.rejected = first;
        click("reset_config");
        f.check(f.saved.get(key) == first && f.saved.get(PREFIX + "pilot_0_lead") == f.pilot, "silent rejection retains original");
        f.check(Collections.frequency(f.ships, second) == 1, "partial return");
        f.rejected = null;
        click("reset_config");
        f.check(Collections.frequency(f.ships, first) == 1 && Collections.frequency(f.ships, second) == 1
                && f.saved.equals(Map.of("foreign", 7)), "retry returns originals once and preserves other data");
        f.ships.clear();
        render();
        f.check(f.checked.equals(List.of(Tab.AIR_SQUADRON)) && !f.buttons.contains(Tab.FLEET) && !f.buttons.contains(Tab.HELP),
                "disappearing squad tab falls back to air");
    }
}
