package org.moci.mechlib.api;

import com.fs.starfarer.api.campaign.comm.IntelInfoPlugin;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.ui.CustomPanelAPI;
import com.fs.starfarer.api.ui.IntelUIAPI;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import java.util.List;

/**
 * Application-scoped extension of the single MechLib management Intel.
 * Register with {@link MechLibAPI#registerPage(ManagementPageProvider)}. Keep campaign
 * and UI state in the transient Page, never in the registered provider.
 */
public interface ManagementPageProvider {
    /** Stable, mod-qualified key. Re-registering the same key replaces the provider. */
    String id();
    String title();

    /** Called when the tab is selected. Refresh the supplied owner after changes. */
    Page createPage(IntelInfoPlugin owner);

    interface Page {
        /** Add content to the supplied scrolling element. The host attaches it. */
        void render(CustomPanelAPI panel, TooltipMakerAPI info, float width, float height);
        void buttonPressConfirmed(Object buttonId, IntelUIAPI ui);
    }

    /**
     * Optional custom squad dialog. Return false to use the built-in details.
     * If an accepted dialog fails asynchronously, invoke showInline once instead.
     */
    default boolean openSquadDetail(IntelUIAPI ui, IntelInfoPlugin owner, String memberId, Runnable showInline) {
        return false;
    }

    /** Optional pilot portrait pool for a custom commander. Empty uses the standard pool. */
    default List<String> pilotPortraits(PersonAPI commander) {
        return List.of();
    }
}
