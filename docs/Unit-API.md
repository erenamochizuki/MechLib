# MechLib unit API

MechLib 1.4.1 supports Starsector 0.98a-RC8 and 0.98.5a-RC10 with a shared JAR.

See [atmospheric adaptation and the ArmaA integration example](Atmosphere.md#english) and [funnel weapon modifiers](Funnels.md#english). Both features work independently of identity cards, transformation and composite frames.

See [Combat Aura API](Aura.md) for shared spatial discovery, stacking and battle presence.

## Build and install

Choose [MechLib-1.4.1-0.98a-RC8.zip](https://github.com/erenamochizuki/MechLib/releases/download/v1.4.1/MechLib-1.4.1-0.98a-RC8.zip) or [MechLib-1.4.1-0.98.5a-RC10.zip](https://github.com/erenamochizuki/MechLib/releases/download/v1.4.1/MechLib-1.4.1-0.98.5a-RC10.zip) for your game build. Install the JAR and data together. To build from source, use JDK 17 and Maven 3.8 or later.

1. Check the JAR names in [pom.xml](https://github.com/erenamochizuki/MechLib/blob/v1.4.1/pom.xml). Supply the 0.98a game libraries, the mod libraries (LazyLib, MagicLib and LunaLib with their Kotlin dependencies) and the FilmShield compile dependency for the optional example integration.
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

Register the undamaged hull ID for each skin separately. An explicit damaged-hull entry takes priority. Otherwise the library uses `getDParentHullId()` and falls back to the terminal `_default_D` suffix when no parent ID is available. This applies to mech profiles, transformations, composite frames and cores, squad leaders and atmospheric adaptation. The actual variants retain their damage and loadouts.

Use `TransformAPI.getProfileForHull(spec)` and `CompositeUnitAPI.getProfileForHull(spec)` for custom D-parent IDs. The string methods recognize the vanilla suffix. Java registration in `onApplicationLoad` is available through `CollisionAPI.registerMobileSuitHullmod`, `TransformAPI.registerHull`, `CompositeUnitAPI.registerFrame` and `CompositeCampaignAPI.registerCore`.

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

Keep the same slot ID in the loadout and in combat. If another plugin moves the core to a decorative slot, the original slot no longer matches the mounted core. Using the decorative slot as the registration key also prevents DP and campaign status lookups from finding the installed module.

- Set `manualEject` and `allowRedock` to true to enable the two commands. Both default to false. `CompositeUnitAPI.eject(frame)` detaches the actual module and transfers player control if piloting the frame. A hull threshold or fatal hit can eject it automatically. A dependent frame stays idle while separated. An autonomous frame can keep fighting.
- `getCore(frame)` and `getFrame(core)` track the original pair. Fly back to that same living frame within the sum of both collision radii plus 50 units, then call `requestRedock(core)`. A rejected request returns false immediately. Reattaching below the threshold will not cause a loop.
- Register a `CompositeListener` with `CompositeUnitAPI.addListener` to receive `onEject`, `onRedock` and campaign `onCoreSwapped` events. Keep campaign and combat objects out of application-level fields.
- If the frame survives, an ejected core can retreat separately and retain its hull, armor grid and limited ammo in its original slot. Redocking during combat restores vanilla handling. Campaign settlement does not fire `onRedock`.
- By default, recovering a lost player frame restores its surviving ejected core's actual hull fraction after vanilla recovery. Leaving the frame behind also leaves the core behind. Custom recovery dialogs should call `ListenerUtil.reportShipsRecovered` after `recoverShips` and before ending the encounter.
- Set `"keepCoreOnFrameLoss": true` on a frame to let its surviving core join the player's fleet after the engagement. The five-argument Java constructor defaults to false. The optional sixth argument enables this behavior. The independent ship retains its loadout, hull, armor grid and limited ammo. A transferable ordinary officer follows it. AI cores stay with the wreck.
- Joining the fleet costs one deployment's combat readiness, using the core's `getDeployCost()` CR fraction. Start from its current CR, fall back to the frame's CR if the core reads zero or less, and clamp the result at zero. For example, 70% CR minus a 10% deployment cost leaves 60%. Neither DP nor `coreDeploymentPoints` affects this deduction.
- If the player recovers the frame while the core is in the fleet or recovers both together, the core returns to its slot with its latest loadout, hull and average armor level. The independent ship is removed. The wreck's removable weapons and wings are cleared to avoid duplicate salvage, including when the core is lost later and only the frame is recovered.
- Custom campaign dialogs should keep the normal `FleetEncounterContext.processEngagementResults` path. MechLib needs `reportPlayerEngagement` while deployment records are still available. Missions, simulations and autoresolve have no detached-core writeback.
- For DP accounting add the built-in hullmod `mechlib_composite_frame` to the frame. Listed costs are flat additions before other DP multipliers. Include the starting core, using 0 if prepaid. Separation never charges DP again.
- In an open market use `CompositeCampaignAPI.parkCore(key, variant)` for a detached loadout your mod owns. Consume your inventory item on success. Use a unique mod-prefixed key. `swapCore(frameMember, key)` exchanges it with the player's installed module at that market. `getParkedCores()` returns preview copies and `takeCore(key)` withdraws one loadout. Your mod owns the market UI, prices, officers and inventory. MechLib saves parked variants and tracks custom wing references across all markets. For your own storage, register a `VariantReferenceProvider` with `MechLibAPI.registerVariantProvider`.
