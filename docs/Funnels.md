# 浮游兵器 / Funnel weapons

[English](#english) · [作者接入指南](接入指南.md)

MechLib 1.2.0 起提供 `org.moci.mechlib.api.FunnelAPI`。库只处理已识别的武器，注册标签或绑定母舰本身不会改变数值。没有注册修正的舰船沿用现有平衡。

## 统一调整出击参数

以下接口在 **1.2.0 之后的开发版** 中新增，需要同步使用接入这些参数的船包。船插、技能、战斗系统或敌方干扰脚本可以直接对目标舰应用同一种修正。它与下文的伤害和射程接口独立结算，保留母舰传给子机的能量、实弹等原有加成。

```java
import org.moci.mechlib.api.FunnelAPI;
import org.moci.mechlib.api.FunnelSortieStats;

// 充能速度 +50%，移动速度 +20%，每组攻击多 1 轮，在外时长 +25%。
FunnelSortieStats boost = new FunnelSortieStats(1.5f, 1.2f, 1, 1.25f);
FunnelAPI.setSortieModifier(ship, "my_mod_pilot", boost);

// 敌方干扰可对同一艘船施加独立来源。第四项省略时为 1。
FunnelAPI.setSortieModifier(ship, "enemy_jammer", new FunnelSortieStats(0.5f, 0.8f, -1));
// 离开干扰范围或效果中止时只撤销干扰，保留机师加成。
FunnelAPI.removeSortieModifier(ship, "enemy_jammer");
```

| 构造参数 | 默认值 | 作用 |
|---|---|---|
| `rechargeRateMult` | 1 | 充能的推进速度。2 倍使剩余等待时间减半，0 暂停充能，恢复时保留进度 |
| `moveSpeedMult` | 1 | 子机移动或导弹飞行速度，独立于母舰航速、时流和开火节奏 |
| `extraAttacks` | 0 | 每组攻击增加或扣除的轮数。基础 3 轮加 2 轮得到 5 轮。有攻击循环时至少 1 轮 |
| `activeTimeMult` | 1 | 按时间返航的浮游单元可在外活动的时长。如 10 秒乘 1.25 变为 12.5 秒 |

- 船插在 `applyEffectsBeforeShipCreation` 中可直接传 `MutableShipStatsAPI stats`，使用 `setSortieModifier(stats, id, boost)`。战斗中可传 `ShipAPI`。同一作用范围和来源 ID 重复写入会替换旧值，不同来源的倍率相乘、额外轮数相加。持续效果结束时用相同作用范围和来源撤销。
- 只影响一把实际挂架时，调用 `FunnelAPI.setLauncherModifier(launcher, id, boost)`，用 `removeLauncherModifier(launcher, id)` 撤销。挂架修正与全舰修正分别保存。未识别的挂架会返回 `false`。同一把武器同时发射导弹并造成伤害时可同时标记两个 tag。
- 充能和移动速度随每次查询更新。轮数和在外时长在离架时确定，中途更改留到下一次出击。默认倍率不会重复计算母舰武器类型的属性。传入的倍率须有限，移动和时长须大于零。为保护运动和计时计算，舰船和挂架的结算结果各自限制在充能 0 到 100、移速 0.05 到 10、时长 0.01 到 100 倍。

### 控制器如何读取

给指令武器加 `mechlib_funnel_launcher`，在真正驱动子机行为的脚本里读取。同一挂架每帧可共用一份不可变结果。子机的 `bindDrone` 处理伤害与射程关联，自定义飞行和攻击状态机仍需消费出击参数。

```java
// 离架时记录，攻击次数按完整一轮射击计数。
FunnelSortieStats launch = FunnelAPI.getSortieStats(launcher);
int attackLimit = launch.attackCount(baseAttacks);
float activeSeconds = baseActiveSeconds * launch.activeTimeMult();

// 每帧按当前阶段使用，充能期间才扣减剩余工作量。
FunnelSortieStats current = FunnelAPI.getSortieStats(launcher);
float flightStep = baseSpeed * amount * current.moveSpeedMult();
float rechargeStep = baseRechargeRate * amount * current.rechargeRateMult();
```

没有物理挂架时，控制器可从 `FunnelAPI.getShipSortieStats(mothership)` 读取全舰值。普通未标记武器的 `getSortieStats` 返回 `FunnelSortieStats.DEFAULT`。

| 配套 Moci 机型 | 实际采用的参数 |
|---|---|
| 刹帝利、夜莺 | 回仓充能、离架和转场及返航速度、每组攻击轮数、原有的在外超时。换目标和原有备选目标规则保留 |
| ν 高达、Hi-ν 高达及 HWS、卡碧尼 | 回仓充能、移动速度、每次出击攻击轮数。保留击杀奖励、传送间隔和原有母舰修正 |
| 吉翁号、瓦索龙线控炮 | 回收后的充能、飞行速度和在外时长。仍由原生武器组开火，受损维修不受充能加速影响 |
| 原生 AI 子机、龙骑兵、支援尾刃 | 飞行速度。有自然回弹的挂架还会调整回弹速度，固定弹量不新增弹药 |
| Ξ 高达、佩涅罗佩的浮游导弹 | 弹仓充能和单枚导弹飞行速度，保留原有弹量与齐射安排 |
| 夏日花的蒲公英浮游单元 | 读取母舰提供的移动速度。沿用原生联队补充机制，不修改通用轨道炮 |

## 标记武器

在 `data/weapons/weapon_data.csv` 的 `tags` 列追加标记。保留原有的 `hints`、`tags` 和 `groupTag`。内置武器继续保留 `SYSTEM`。

| 用途 | 默认 tag | 判断方法 |
|---|---|---|
| 实际开火的浮游炮、线控炮或浮游导弹 | `mechlib_funnel` | `FunnelAPI.isFunnelWeapon(weapon)` |
| 发射子机的挂仓、指令武器 | `mechlib_funnel_launcher` | `FunnelAPI.isFunnelLauncher(weapon)` |

如果挂仓只发出指令，把第一种标记放在子机实际开火的炮上。只标挂仓不会给普通枪炮加成。装饰武器不作为输出，仅显式标记的装饰指令器可被识别为发射器。通用武器 ID 会被多个舰体共用，给普通舰炮添加标签前先检查其他装配。

船包已有专用标签时，在提供方 JSON 顶层登记自己的识别规则即可。以下提示组合只演示语法，实际使用时请选能区分自家武器的组合。全局规则对所有 Mod 生效，建议优先用独有标签。

```json
{
  "funnelWeaponTags": ["my_pack_bit_gun"],
  "funnelLauncherTags": ["my_pack_bit_rack"],
  "funnelWeaponHints": [["SYSTEM", "PD_ALSO", "NO_MANUAL_FIRE"]],
  "funnelLauncherHints": [["SYSTEM", "DO_NOT_AIM", "CONSERVE_ALL"]]
}
```

提示取现有 `WeaponAPI.AIHints` 枚举名。内层数组须全部满足，外层各项任选一项。单个字符串表示单条提示。默认不启用任何提示规则。显式标签优先于另一类的提示。若两类都显式标记或同时匹配两组提示，两个查询均可为真，输出修正只结算一次。也可在 `onApplicationLoad` 调用 `registerWeaponTag`、`registerLauncherTag`、`registerWeaponHints` 和 `registerLauncherHints`。

## 在战斗中应用

公开类位于 `org.moci.mechlib.api`。在子机生成并设置阵营后调用一次 `FunnelAPI.bindDrone(drone, mothership)`，线控模块脱离原生槽位时也要绑定，回收或改派时调用 `FunnelAPI.unbindDrone(drone)`。普通直接挂载模块可由库读取父舰。动态新增模块后调用 `FunnelAPI.refreshModules(mothership)`。绑定只继承同阵营、存活且未移除的母舰修正。母舰和子机各自维护自己的来源，建议将同一项加成只注册在一边。

```java
// 增加 20% 输出伤害和 10% 射程，发射器和普通武器不受影响。
String id = "my_pack_psycommu";
FunnelAPI.setModifier(mothership, id, new FunnelModifier(1.2f, 1.1f));
// 效果结束或中止时移除同一来源。
FunnelAPI.removeModifier(mothership, id);
```

同一艘舰船上同名来源会替换，独立来源的倍率相乘、固定射程相加。只修正一把武器时，用 `setWeaponModifier(weapon, id, modifier)`，对未识别的武器返回 `false`。移除时把该武器所属的 `weapon.getShip()` 传给 `removeModifier`。

完整构造参数依次为伤害倍率、射程倍率、射程固定值、是否禁射、伤害回调。禁射逐帧生效，不改装弹、损坏或其他脚本的禁用状态。控制器自行选择目标、移动和发射子机，武器射程不改变这些脚本自定义的搜索半径。

```java
// 这一把炮增加 100 射程，命中护盾时再提高 25% 伤害。
FunnelModifier antiShield = new FunnelModifier(1f, 1f, 100f, false,
        (gun, attack, target, point, shieldHit) -> shieldHit ? 1.25f : 1f);
FunnelAPI.setWeaponModifier(weapon, "my_pack_shield", antiShield);
```

回调处理带武器来源的原生弹体、导弹和光束伤害。每个光束伤害周期都会调用。可以在其中附加效果，仅需副作用时返回 1。避免在回调中用相同来源递归造成伤害。倍率和回调返回值必须是有限非负数。原生伤害修正也可能影响附带的 EMP，纯 EMP、没有武器来源的脚本伤害及系统攻击不保证触发。不要同时在母舰和子机脚本中再次乘同一伤害倍率。

## English

### Sortie modifiers

The development build after 1.2.0 adds `FunnelSortieStats`. Hullmods, skills, systems and hostile effects can use the same API. Use `FunnelAPI.setSortieModifier(ship, "my_mod_link", new FunnelSortieStats(1.5f, 1.2f, 1, 1.25f))` to increase recharge rate by 50%, movement speed by 20%, attacks per cycle by one and active duration by 25%. The last argument defaults to 1. You can also pass mutable ship stats during hull creation. Call `removeSortieModifier(ship, "my_mod_link")` on cleanup. Use `setLauncherModifier` and `removeLauncherModifier` to adjust one physical launcher.

Read `FunnelAPI.getSortieStats(launcher)` in the controller that owns the flight and recharge timers. Read `moveSpeedMult()` and `rechargeRateMult()` live. A zero recharge rate pauses recovery. At launch, snapshot `attackCount(baseAttacks)` and `activeTimeMult()` for whichever limits your controller supports. A native wing without a command weapon can read `FunnelAPI.getShipSortieStats(carrier)`. These values leave ordinary weapon stats alone. See the [controller example](#控制器如何读取).

Append `mechlib_funnel` to the firing weapon's **tags** in `weapon_data.csv`. For a separate command emitter or launch rack, use `mechlib_funnel_launcher`. Mark the gun on the remote unit too. A launcher alone never boosts every gun on a drone. Keep the existing hints. The [provider example](#标记武器) shows alternative tag and AI hint rules. Each nested group requires all its hints. No hints are enabled by default. Rules are global, so prefer a unique tag.

```java
// When spawning a drone or detaching a wired module, after assigning its side.
FunnelAPI.bindDrone(drone, mothership);
// When the effect starts. Factors are damage and range.
FunnelAPI.setModifier(mothership, "my_pack_link", new FunnelModifier(1.2f, 1.1f));
// When the effect ends.
FunnelAPI.removeModifier(mothership, "my_pack_link");
// When releasing or repurposing a drone.
FunnelAPI.unbindDrone(drone);
```

Use `isFunnelWeapon` for guns and `isFunnelLauncher` for controllers. To target one gun, call `setWeaponModifier(weapon, sourceId, modifier)`. Remove it on `weapon.getShip()`. Reusing a source ID on one ship replaces its old rule. Independent multipliers stack. Direct attached modules inherit from their parent. Call `refreshModules(parent)` after adding modules dynamically.

The full `FunnelModifier` constructor takes damage multiplier, range multiplier, flat range, suppress-fire flag and an optional `FunnelEffect`. The callback runs on projectile and beam damage, including each beam tick. Return an extra non-negative multiplier or 1 for a side effect only. The engine may skip pure EMP or scripted damage with no weapon. Suppression uses a one-frame firing lock. The library leaves targeting, flight paths, scripted engagement distances and graphics to the content pack.
