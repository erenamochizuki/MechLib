# 大气层适性 / Atmospheric adaptation

[English](#english) · [作者接入指南](接入指南.md) · [Unit API](Unit-API.md)

MechLib 提供适性查询和可选的机动减益函数。大气战插件决定生效区域、时机和倍率。仅安装 MechLib 或登记适性不会改变战斗数值。以下示例需要包含 `org.moci.mechlib.api.AtmosphereAPI` 的新版 MechLib，1.1.0 尚未提供此接口。

## 船包登记

在船包的 `data/config/mechlib/providers.csv` 登记声明文件。已有条目时，直接扩展它指向的文件。

```csv
modId,config
my_pack,data/config/my_pack/mechs.json
```

在声明文件顶层添加所需数组。各提供方取并集，命中任意一项即具备适性。

```json
{
  "atmosphereHullmods": ["my_pack_all_terrain"],
  "atmosphereHulls": ["my_pack_glider"],
  "atmosphereHullTags": ["my_pack_atmospheric"]
}
```

也可在主插件的 `onApplicationLoad` 注册。重复登记无副作用。

```java
import org.moci.mechlib.api.AtmosphereAPI;

// Inside onApplicationLoad()
AtmosphereAPI.registerHullmod("my_pack_all_terrain");
AtmosphereAPI.registerHull("my_pack_glider");
AtmosphereAPI.registerHullTag("my_pack_atmospheric");
```

- `AtmosphereAPI.isAdapted(variant)` 检查已安装的船插、实际舰体 ID 和 `ship_data.csv` 的舰体标签。皮肤按自己的 ID 登记。机动兵器身份本身不授予适性。
- `AtmosphereAPI.isAdapted(ship)` 还检查临时适性和当前挂载的母舰。弹出的核心立即失去继承，保留自身适性。重新挂载后按当时的母舰状态判断。
- 战斗线程调用 `AtmosphereAPI.grant(ship, "my_pack_booster")` 临时授予适性，结束或中止时调用 `AtmosphereAPI.revoke(ship, "my_pack_booster")`。每个来源独立，重复授予同一来源只需撤销一次。下次大气战插件更新时刷新减益。

## ArmaA 接入

已核对 `gomarz/SS-armaa` 的 `master` 提交 `15fb21c8`。两个战斗插件的接入位置均在 `data.scripts.plugins` 的 `advance` 中。保留原有的 `ship.getId() + "_atmo"`，这样已经施加的减益也能清除。Moci 的注册示例为 `"atmosphereHullmods": ["Moci_MinovskyFlightUnit"]`，大气战插件无需写死这个 ID。

| 插件 | 接入位置 |
|---|---|
| `armaa_atmosphericBattlePlugin` | 在烟雾和再入粒子逻辑之后，替换含 `getMultMods().containsKey(key)` 的整个缓存判断及其四项倍率写入。每次更新都要重新判断适性。 |
| `armaa_atmosphericBossBattlePlugin` | 在舰船循环内替换原有四项 `_atmo` 倍率写入。 |

两处都用下方[示例代码](#integration-example)替换原有减益和无条件玩家提示。只在当前玩家舰船确实受到惩罚时维持减益提示。不要因适性跳过整艘船的其他逻辑，烟雾、粒子和剧情照常执行。若大气战中途结束，对仍在场的受影响舰船调用清理接口。

倍率须为 0 到 1 的有限数，0 表示对应机动属性乘零，1 表示清除。无效倍率或空白来源会抛出 `IllegalArgumentException`。接口仅改动最高航速、加速度、最大转向速度和转向加速度的指定来源倍率，保留同名固定值、百分比和其他来源。若只需检测适性，可调用 `isAdapted(ship)`，由接入方负责撤销已有减益。

## English

MechLib exposes an adaptation query and an optional helper for maneuver penalties. The battle plugin decides when and where to apply them. Registering an adaptation rule has no automatic effect on stats. Use a MechLib build containing `org.moci.mechlib.api.AtmosphereAPI`. The released 1.1.0 build predates this API.

### Content packs

Use the [provider CSV, JSON and Java examples above](#船包登记). Each mod has one row in `data/config/mechlib/providers.csv`. Extend the referenced provider JSON with any of the three top-level arrays, or call the equivalent registration methods during `onApplicationLoad`. Entries are additive across providers and duplicates are harmless.

| Provider array | Java registration | Matches |
|---|---|---|
| `atmosphereHullmods` | `registerHullmod` | An installed hullmod |
| `atmosphereHulls` | `registerHull` | The exact hull ID, including the skin ID for a skin |
| `atmosphereHullTags` | `registerHullTag` | A hull tag from `ship_data.csv` |

`AtmosphereAPI.isAdapted(variant)` returns true if any permanent rule matches. Mobile suit identity alone grants no adaptation. In combat, use `AtmosphereAPI.isAdapted(ship)` to include temporary grants and adaptation inherited through attached modules. An ejected core keeps its own adaptation and loses inheritance until it docks again.

Call `AtmosphereAPI.grant(ship, "my_pack_booster")` on the combat thread. Call `AtmosphereAPI.revoke(ship, "my_pack_booster")` when the effect ends or is cancelled. One revoke releases all repeated grants from that source. Other sources stay active. The battle plugin refreshes the penalty on its next update.

### ArmaA integration

For `gomarz/SS-armaa` at `15fb21c8`, update both `advance` methods in `data.scripts.plugins`. Keep the existing `ship.getId() + "_atmo"` source so a ship gaining adaptation can shed an existing penalty. Moci registers its Minovsky flight unit through the provider file. You do not need to test Moci hullmod IDs.

- In `armaa_atmosphericBattlePlugin`, replace the entire `getMultMods().containsKey(key)` guard and its four multiplier writes. Run the helper on every atmospheric update, outside the old cache check.
- In `armaa_atmosphericBossBattlePlugin`, replace the four `_atmo` multiplier writes inside the ship loop.

Replace the unconditional player warning in both plugins. Show it only if the current player ship is actually penalized. Keep smoke, reentry particles and scripted events running for adapted ships. The helper only updates this source's multipliers for max speed, acceleration, max turn rate and turn acceleration. It preserves flat and percent modifiers under the same ID and all other sources.

Pass a finite multiplier from 0 through 1. Zero scales the four stats to zero. One clears the penalty. Invalid multipliers or blank source IDs throw `IllegalArgumentException`. If you prefer to manage your own stats, query `isAdapted(ship)` and remove any stale penalty when adaptation begins.

### Integration example

Import `org.moci.mechlib.api.AtmosphereAPI`. If MechLib is optional, isolate these calls in an integration class loaded only with a compatible MechLib build. Keep your existing penalty path for installations without that build.

```java
// In each plugin's existing ship loop, where the four maneuver modifiers were applied.
String key = ship.getId() + "_atmo";
Number factor = (Number) MANUVER_MALUS.get(ship.getHullSize());
boolean penalized = AtmosphereAPI.applyManeuverPenalty(
        ship, key, factor == null ? 1f : factor.floatValue());
if (ship == engine.getPlayerShip() && penalized) {
    engine.maintainStatusForPlayerShip("atmo", "graphics/ui/icons/icon_repair_refit.png",
            "In atmosphere", "Maneuverability reduced", true);
}
```

```java
// On leaving the atmosphere, once per affected ship still in play.
AtmosphereAPI.clearManeuverPenalty(ship, ship.getId() + "_atmo");
```
