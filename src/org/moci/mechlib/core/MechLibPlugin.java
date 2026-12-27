package org.moci.mechlib.core;

import com.fs.starfarer.api.BaseModPlugin;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.PluginPick;
import com.fs.starfarer.api.campaign.CampaignPlugin;
import com.fs.starfarer.api.combat.ShipAIPlugin;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import data.campaign.Moci_AirSquadronCoordinator;
import data.campaign.fighter.Moci_FighterLoadoutLifecycle;
import data.campaign.fighter.Moci_FighterLoadoutService;
import data.campaign.intel.Moci_CombatSquadManagerIntel;
import data.hullmods.combatsquad.Moci_CombatSquadConfigLoader;
import data.hullmods.combatsquad.deployment.Moci_DynamicDeploymentConfig;
import data.scripts.combatsquad.Moci_CombatSquadBattleListener;
import data.scripts.ships.ai.Moci_MechTurretAI;
import data.scripts.util.Moci_TextLoader;
import java.util.ArrayList;

/** Sole owner of shared game hooks. Content packs only register data and extensions. */
public final class MechLibPlugin extends BaseModPlugin {
    @Override public void onApplicationLoad() {
        ContentRegistry.initialize();
        Moci_TextLoader.reload();
        Moci_CombatSquadConfigLoader.loadAllConfigs();
        Moci_FighterLoadoutService.initializeApplication();
        Moci_MechTurretAI.loadSettings();
        Moci_DynamicDeploymentConfig.setDynamicDeployment(false);
        org.magiclib.subsystems.MagicSubsystemsManager.initialize();
    }

    @Override public PluginPick<ShipAIPlugin> pickShipAI(FleetMemberAPI member, ShipAPI ship) {
        if (!Moci_MechTurretAI.shouldAssignTurretAI(ship)) return null;
        return new PluginPick<>(new Moci_MechTurretAI(ship), CampaignPlugin.PickPriority.HIGHEST);
    }

    @Override public void beforeGameSave() {
        Moci_FighterLoadoutLifecycle.beforeGameSave();
        super.beforeGameSave();
    }

    @Override public void onGameLoad(boolean newGame) {
        Moci_FighterLoadoutLifecycle.onGameLoad(newGame);
        Moci_AirSquadronCoordinator.register();
        Moci_CombatSquadConfigLoader.loadAllConfigs();
        Moci_CombatSquadManagerIntel.ensureRegistered();
        installBattleListeners();
    }

    @Override public void onNewGame() { installBattleListeners(); }

    private static void installBattleListeners() {
        var sector = Global.getSector();
        for (var listener : new ArrayList<>(sector.getAllListeners())) {
            if (listener instanceof Moci_CombatSquadBattleListener || listener instanceof CompositeEngagementListener)
                sector.removeListener(listener);
        }
        var manager = sector.getListenerManager();
        if (manager != null) {
            for (var listener : new ArrayList<>(manager.getListeners(Moci_CombatSquadBattleListener.class))) {
                manager.removeListener(listener);
            }
            for (var listener : new ArrayList<>(manager.getListeners(CompositeEngagementListener.class))) {
                manager.removeListener(listener);
            }
        }
        var composites = new CompositeEngagementListener();
        sector.addTransientListener(composites);
        if (manager != null) manager.addListener(composites, true); // for ShipRecoveryListener
        sector.addTransientListener(new Moci_CombatSquadBattleListener());
    }
}
