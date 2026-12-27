# MechLib unit API for Starsector 0.98a

See [atmospheric adaptation and the ArmaA integration example](Atmosphere.md#english) and [funnel weapon modifiers](Funnels.md#english). Both features work independently of identity cards, transformation and composite frames.

## Build and install

Download [MechLib-1.3.2.zip](https://github.com/erenamochizuki/MechLib/releases/download/v1.3.2/MechLib-1.3.2.zip) and install the JAR and data together. If using the release archive, skip to step 4. To build from source, use JDK 17 and Maven 3.8 or later.

1. Check the JAR names in [pom.xml](https://github.com/erenamochizuki/MechLib/blob/v1.3.2/pom.xml). Supply the 0.98a game libraries, the mod libraries (LazyLib, MagicLib and LunaLib with their Kotlin dependencies) and the FilmShield compile dependency for the optional example integration.
2. From the MechLib root, run the following command with your paths. If you already have the default sibling Moci project layout, `mvn clean package` is sufficient.

```sh
mvn clean package "-Dmechlib.lib=D:/dev/game-libs" "-Dmechlib.lib97=D:/dev/mod-libs" "-Dmechlib.filmshield.jar=D:/dev/FilmShield.jar"
```

3. Run `python package.py --output-dir releases/preview` and install the resulting MechLib folder with the game closed. Keep its JAR and data together. LazyLib and MagicLib are required at runtime. LunaLib and FilmShield are optional at runtime.
4. Add `moci_mechlib` to your mod dependencies. Compile against `jars/MechLib.jar` and import `org.moci.mechlib.api.*`. Leave the library classes in MechLib's JAR.

## Register units

Create `data/config/mechlib/providers.csv` in your mod. If you already have a row, extend its JSON file. Replace `my_pack` with your mod ID.

```csv
modId,config
my_pack,data/config/my_pack/units.json
```

These three sections are independent. The example uses a pilotable core with two flight modes and a third mode for docking. The frame carries it in the native station module slot named `CORE`.

```json
{
  "mobileSuitHullmods": ["my_pack_suit"],
  "transformProfiles": {
    "my_pack_pilot": {
      "initialMode": "soldier",
      "dockingMode": "folded",
      "turretMode": "soldier",
      "modes": [
        {"id": "soldier", "transitionTime": 0.4, "disabledSlots": ["WING"]},
        {"id": "fighter", "transitionTime": 0.6, "disabledSlots": ["HAND"],
         "statPercent": {"maxSpeed": 40, "maxTurnRate": -20}},
        {"id": "folded", "disabledSlots": ["HAND", "WING"]}
      ]
    }
  },
  "compositeProfiles": {
    "my_pack_frame": {
      "moduleSlotId": "CORE",
      "coreDependent": true,
      "ejectHullFraction": 0.25,
      "manualEject": true,
      "allowRedock": true,
      "coreDeploymentPoints": {"my_pack_pilot": 0, "my_pack_heavy": 4}
    }
  }
}
```

Profiles match hull IDs. A ship with D-mods uses the undamaged hull's profile unless its `_default_D` hull is registered itself. List skins separately. Java registration in `onApplicationLoad` is also available through `CollisionAPI.registerMobileSuitHullmod`, `TransformAPI.registerHull`, `CompositeUnitAPI.registerFrame` and `CompositeCampaignAPI.registerCore`.

To inherit collision and landing behavior, point your hullmod script at `data.hullmods.mobilesuit.Moci_MobileSuitsIDcard` or extend it and override `advanceIdentityEffects`. Registering an ID alone grants recognition. The two original IDs remain registered. If several cards are installed, the first registered derived card owns shared updates, with `mechlib_mobile_suit` as the fallback. Use `CollisionAPI.isMobileSuit(variant)` for identity checks.

## Allowed hull sizes

Since 1.3.1, the JSON referenced by your row in `data/config/mechlib/providers.csv` accepts two independent top-level arrays.

```json
{
  "squadAllowedHullSizes": ["FRIGATE", "DESTROYER"],
  "fighterCollisionAllowedHullSizes": ["DESTROYER"]
}
```

The provider of the leader's squad row controls custom wingman selection. Deployment costs, manufacturers, officers, leader eligibility and preset wingmen retain their existing rules. The hull's source mod controls fighter collision for mobile suits. D-hulls use the undamaged hull. Advanced hullmod exclusions still apply. This setting does not grant turret docking or frigate-specific stat changes.

Each list replaces its default. Use `FRIGATE`, `DESTROYER`, `CRUISER` or `CAPITAL_SHIP`. Missing, null, empty or invalid lists fall back to frigates only. Invalid entries generate a warning for that field.

## Control and animate

Call ship methods on the combat thread. Subscribe once per ship. MechLib drives the timer and applies stats and firing restrictions. Your mod draws the sprites and handles input.

```java
TransformAPI.addListener(ship, (unit, from, to) -> unit.setCustomData("my_pack_pose", to));
TransformAPI.setPolicy(ship, (unit, current, dt) ->
        unit.getShipTarget() == null ? "fighter" : "soldier");
boolean accepted = TransformAPI.requestMode(ship, "fighter");
// Read these in your animation loop.
String from = TransformAPI.getMode(ship);
String to = TransformAPI.getTargetMode(ship);
float progress = TransformAPI.getTransitionLevel(ship);
```

While transforming, the source mode stays current until progress reaches 1. At rest the target is null and progress is 1. Transition time belongs to the destination mode. Weapons must be enabled in both modes to fire during the transition. Java `ModeEffect` callbacks receive complementary weights for the two modes. Use the supplied modifier ID and remove it in `unapply`.

Ordinary requests fail during another transition, overload, launch, landing, refit, docking or turret operation. A docking or turret lock snaps to its configured mode. Use `forceMode` for an external docking sequence. A configured lock takes precedence. A per-ship policy runs under AI control, including autopilot. Pass null to `setPolicy` to disable it.

## Eject, return and swap

Add a `STATION_MODULE` slot to the frame and assign the core variant in the frame's `modules` array. Give the core engines, weapons and a positive top speed. Either participant can be a mech. No identity card is required for transformation or separation.

- Set `manualEject` and `allowRedock` to true to enable the two commands. Both default to false. `CompositeUnitAPI.eject(frame)` detaches the actual module and transfers player control if piloting the frame. A hull threshold or fatal hit can eject it automatically. A dependent frame stays idle while separated. An autonomous frame can keep fighting.
- `getCore(frame)` and `getFrame(core)` track the original pair. Fly back to that same living frame within the sum of both collision radii plus 50 units, then call `requestRedock(core)`. A rejected request returns false immediately. Reattaching below the threshold will not cause a loop.
- Register a `CompositeListener` with `CompositeUnitAPI.addListener` to receive `onEject`, `onRedock` and campaign `onCoreSwapped` events. Keep campaign and combat objects out of application-level fields.
- A core ejected through MechLib can retreat independently. At the end of each campaign engagement, MechLib saves the core's final hull, armor grid and limited ammo in its original slot, even if the frame retreated first. A destroyed core stays lost. Actual redocking returns the slot to vanilla handling. Settlement never fires `onRedock` or revives the frame. If a lost player frame is recovered, its surviving core keeps the hull it had after the engagement instead of vanilla's random reset. Vanilla repair and end-of-encounter ammo rules still apply.
- By default a surviving core is lost with an unrecovered frame. Set `keepCoreOnFrameLoss` to true and a player core joins the fleet as its own ship after the engagement, ready for the next one. It keeps its loadout, hull, armor and ammo, and the frame's officer moves to it. CR drops by the core's own deployment cost. Recovering the frame puts the core back in its slot with its overall armor level, and nothing is duplicated in salvage. If the core is lost later and only the frame is recovered, the slot returns without the core's weapons, which are already in the salvage.
- Custom campaign dialogs should keep the normal `FleetEncounterContext.processEngagementResults` path. MechLib needs `reportPlayerEngagement` while deployment records are still available. Missions, simulations and autoresolve have no detached-core writeback.
- For DP accounting add the built-in hullmod `mechlib_composite_frame` to the frame. Listed costs are flat additions before other DP multipliers. Include the starting core, using 0 if prepaid. Separation never charges DP again.
- In an open market use `CompositeCampaignAPI.parkCore(key, variant)` for a detached loadout your mod owns. Consume your inventory item on success. Use a unique mod-prefixed key. `swapCore(frameMember, key)` exchanges it with the player's installed module at that market. `getParkedCores()` returns preview copies and `takeCore(key)` withdraws one loadout. Your mod owns the market UI, prices, officers and inventory. MechLib saves parked variants and tracks custom wing references across all markets. For your own storage, register a `VariantReferenceProvider` with `MechLibAPI.registerVariantProvider`.
