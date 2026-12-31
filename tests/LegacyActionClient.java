package org.moci.mechlib.tests;

import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.input.InputEventAPI;
import data.hullmods.mobilesuit.Moci_MobileSuitsIDcard;
import org.moci.mechlib.core.UnitCombatPlugin;
import java.util.List;

import static org.moci.mechlib.tests.AuraRegression.proxy;

/** Compile against the previous release, then run with the replacement JAR only. */
public final class LegacyActionClient {
    static final class Card extends Moci_MobileSuitsIDcard {
        @Override public void applyEffectsAfterShipCreation(ShipAPI ship,String id) {
            super.applyEffectsAfterShipCreation(ship,id);
        }
    }
    public static void main(String[] args) {
        Global.setSettings(proxy(SettingsAPI.class,(m,a)->null));
        var card = new Card();
        card.applyEffectsAfterShipCreation(null,"legacy");
        card.advanceInCombat(null, .01f);
        var engine = proxy(CombatEngineAPI.class,(m,a)->null);
        UnitCombatPlugin plugin = new UnitCombatPlugin();
        plugin.init(engine);
        plugin.processInputPreCoreControls(.01f,List.<InputEventAPI>of());
        plugin.advance(.01f,List.of());
        System.out.println("Legacy identity subclass and combat callbacks passed");
    }
}
