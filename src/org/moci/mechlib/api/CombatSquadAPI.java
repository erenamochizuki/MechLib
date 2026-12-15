package org.moci.mechlib.api;

import com.fs.starfarer.api.combat.ShipAPI;
import data.hullmods.combatsquad.Moci_CombatSquadConfigLoader;
import data.hullmods.combatsquad.Moci_CombatSquadV2;
import data.scripts.combatsquad.Moci_SquadRecallController;

import java.util.List;
import java.util.Set;

/** Configuration is available after application load. Query deployed ships on the battle thread. */
public final class CombatSquadAPI {
    public static final String HULLMOD_ID = "Moci_CombatSquad";

    private CombatSquadAPI() {}

    /** Only this provider's manufacturers. Use this for provider-specific markets. */
    public static Set<String> getManufacturers(String modId) {
        return Moci_CombatSquadConfigLoader.getManufacturers(modId);
    }

    /** Combined eligibility for custom wingmen across all registered squad providers. */
    public static Set<String> getSquadManufacturers() {
        return Moci_CombatSquadConfigLoader.getSquadManufacturers();
    }

    public static boolean hasSquad(String leaderHullId) {
        return Moci_CombatSquadConfigLoader.hasSquad(leaderHullId);
    }

    /** Default variants in slot order. An unknown leader has no slots. */
    public static List<String> getDefaultWingmanVariants(String leaderHullId) {
        var slots = Moci_CombatSquadConfigLoader.getSquadConfig(leaderHullId);
        return slots == null ? List.of() : slots.stream().map(member -> member.variantId).toList();
    }

    /** Resolves D-hulls and campaign assignments. These ships may not have deployed yet. */
    public static List<String> getWingmanVariants(ShipAPI leader) {
        return Moci_CombatSquadV2.getSquadConfig(leader).stream().map(member -> member.variantId).toList();
    }

    /** Live wingmen in deployment order. */
    public static List<ShipAPI> getWingmen(ShipAPI leader) {
        return List.copyOf(Moci_SquadRecallController.getWingmenOf(leader));
    }

    /** Returns the associated leader, or null for a ship that is not a wingman. */
    public static ShipAPI getCommander(ShipAPI wingman) {
        if (wingman == null || wingman.getCustomData() == null) return null;
        Object leader = wingman.getCustomData().get(Moci_SquadRecallController.COMMANDER_KEY);
        return leader instanceof ShipAPI ship ? ship : null;
    }
}
