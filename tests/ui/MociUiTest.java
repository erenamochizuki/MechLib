package data.campaign.fighter;

import data.campaign.intel.Moci_CombatSquadManagerIntel.Tab;
import data.campaign.intel.Moci_ShipboardAIManagerIntel;
import data.campaign.intel.ui.Moci_CombatSquadDialog;
import data.campaign.intel.ui.Moci_UILayout;
import org.moci.mechlib.api.MechLibAPI;
import org.moci.mechlib.tests.ui.UiFixture;
import java.util.Collections;
import java.util.List;

/** Compiled and loaded only for the optional content-pack scenario. */
public final class MociUiTest {
    public static void run(UiFixture f, String scenario) {
        var page = new Moci_ShipboardAIManagerIntel();
        MechLibAPI.registerPage(new Moci_ShipboardAIManagerIntel());
        MechLibAPI.registerPage(page);
        new ManagementUiTest(f);
        var owner = f.intel.get(0);
        for (float width : new float[]{560, 960}) {
            f.render(owner, width);
            f.check(f.intel.size() == 1 && Collections.frequency(f.buttons, page) == 1, "one Intel and one AI tab");
            f.check(f.checked.equals(List.of(Tab.AIR_SQUADRON)) && f.buttons.containsAll(List.of(Tab.FLEET, Tab.HELP)),
                    "Moci default and tabs");
        }
        owner.buttonPressConfirmed(page, f.ui);
        f.render(owner, 560);
        f.check(f.checked.equals(List.of(page)) && "舰载AI管理".equals(f.heading)
                && f.labels.stream().anyMatch(t -> t.contains("当前没有安装舰载AI")), "AI empty state");
        f.ships.add(UiFixture.ship("system", null, "Moci_System99"));
        f.render(owner, 560);
        var action = List.of("open_detail", "system");
        f.check(f.buttons.contains(action) && f.images.stream().anyMatch(path -> path.endsWith("Moci_system99.png")),
                "AI entry and portrait");
        owner.buttonPressConfirmed(action, f.ui);
        f.check(f.dialogs.size() == 1 && f.dialogs.get(0).getClass().getName().contains("Moci_CombatSquadDialog"), "AI detail dialog");
        f.initDialog(0);
        Moci_UILayout layout = Moci_UILayout.get(Moci_CombatSquadDialog.LAYOUT_ID);
        f.check("file".equals(layout.source()) && layout.dialogW() > 0 && layout.dialogH() > 0
                && layout.rect("aiStage").w > 0 && layout.rect("aiFigure").h > 0, "AI layout from content pack");
        f.ships.add(UiFixture.ship("flag", f.leader, "Moci_CombatSquad"));
        owner.buttonPressConfirmed(Tab.FLEET, f.ui);
        f.render(owner, 560);
        owner.buttonPressConfirmed(List.of("open_squad", "flag"), f.ui);
        f.check(f.dialogs.size() == 2, "Moci custom squad dialog");
        f.initDialog(1);
        System.out.println("Negative control: the next missing-ship dialog error is expected.");
        f.check(!page.openSquadDetail(f.ui, owner, "missing", () -> {}), "missing ship declines dialog");
    }
}
