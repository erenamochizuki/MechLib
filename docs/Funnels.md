# 浮游兵器 / Funnel weapons

[English](#english) · [作者接入指南](接入指南.md)

MechLib 1.2.0 起提供 `org.moci.mechlib.api.FunnelAPI`。库只处理已识别的武器，注册标签或绑定母舰本身不会改变数值。没有注册修正的舰船沿用现有平衡。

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
