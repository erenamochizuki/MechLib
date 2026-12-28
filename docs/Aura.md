# AuraManager · 范围光环、在场名单与即时查询

[完整的 Java 船插示例 / Compilable hullmod example](AuraExample.java) · [中文版](#战斗光环与在场集合)

| 要解决的问题 | 接口 | 实际用例 |
|---|---|---|
| 附近的友军是否持续受益 | `AuraManager.register(ship, auraSpec)` | 队长机的 1500 范围机动加成 |
| 哪些已登记的机体仍在场 | `AuraManager.register(ship, presence)` 和 `members(presence)` | NTD 共振与 RX-0 增强共用名单 |
| 现在能选哪艘船 | `AuraManager.forEachNearby`、`forEachBroadPhase`、`forEachShip` | 返航整备、起飞选母舰、炮塔停靠 |

## Combat-scoped aura service

`AuraManager` owns one manager for the current combat engine. Call it on the combat thread. It keeps no static engine or ship reference. An `AuraSpec` is immutable. Create one spec per aura ID and reuse that exact instance for every source. Two different specs cannot share one ID in the same combat. Changes to spatial aura registrations during a callback take effect on the next tick. Presence registrations and one-shot queries are synchronous.

Each active source has a candidate cache. Discovery uses the ship grid, applies the broad source-plus-radius query once for all fields due on that source, then evaluates each field's own candidate predicate. On every unpaused frame the manager rechecks distance, liveness, coverage filter and strength for cached candidates. A ship moving outside, changing owner, dying or leaving play stops affecting the aura immediately. Discovery interval applies to new candidates. Longer intervals can delay detection of freshly spawned or teleported ships until the next discovery pass. Use zero when discovery must be immediate.

The grid is a broad phase. Actual range uses center-to-center distance and squared comparisons. For an edge-to-edge rule, include the desired collision radii in the range calculation or configure the spec's dynamic range accordingly. The fixed `prefetch` margin only expands discovery, never actual coverage.

### Minimal integration

```java
private static final AuraSpec COMMAND = AuraSpec.builder("example.command")
    .range(1500f)
    .refreshInterval(0.25f)
    .prefetch(250f)
    .strength(source -> 15f)
    .filter(AuraFilter.ALLIES)
    .onApply((target, source, strength) -> {
        target.getMutableStats().getMaxSpeed()
              .modifyPercent("example.command", strength);
    })
    .onExit(target ->
        target.getMutableStats().getMaxSpeed()
              .unmodify("example.command"))
    .build();

public void advanceInCombat(ShipAPI ship, float amount) {
    AuraManager.register(ship, COMMAND);
}
```

The stat-modifier ID must be unique to the provider and target. On exit, remove only the ID owned by this aura. Registering the same source/spec pair is idempotent. Unregister explicitly for a controlled retirement. Sources are also retired on death, removal from play, combat end or when `whileValid` becomes false. `onRemove` is for source-owned state, such as its own support count. `onExit` is for target-owned state. Both are optional.

### Stacking

- `UNIQUE` applies the first registered covered source's strength once. Overlap and source handoff do not reapply an unchanged value.
- `ADDITIVE` sums covered source strengths. `onApply` receives a null source.
- `CAPPED` sums then clamps to the required `cap`. `onApply` receives a null source.
- `STRONGEST` chooses the highest source strength.
- `NEAREST` chooses the source with the smallest squared center distance.

Strongest and nearest ties follow stable source registration order. `onEnter` runs once when the target enters any source coverage. `onApply` runs on first coverage and when its resolved value changes. For strongest/nearest it also runs when the winning source changes. `onExit` runs once when the target leaves all sources. `onPlayer` runs every active frame while the player's ship is covered so HUD text stays fresh. `onSourceFrame` runs for every live source each active frame with its source-specific support count, even when zero.

`candidates` is evaluated only on discovery. Use it for stable hull/provider identity. `filter` is evaluated every active frame. Use it for changing owner, allegiance or live eligibility. `whileValid` is evaluated every active frame for source retirement. Callbacks run on the combat thread and should stay small. Never mutate the engine's ship list in a callback.

### Whole-combat populations without distance

Define a group once. Every participating ship reports itself from its own combat callback. With two predicates, the first checks stable identity on admission and the second checks continued eligibility. A single predicate is checked both on entry and while registered.

```java
private static final AuraManager.Presence RX0 = AuraManager.presence(
    "example.rx0", MyHullmod::isPrimaryRx0, ship -> !ship.wasRemoved());

// In each participating hullmod
AuraManager.register(ship, RX0);

// In one combat controller
List<ShipAPI> current = AuraManager.members(engine, RX0);
boolean resonating = current.size() >= 2;
if (current != previous) {
    reconcileActors(current);
    previous = current;
}
```

Keep `previous` on the combat controller. The read-only list preserves registration order and object identity. It is reused until members change, including a replacement that leaves the count unchanged. Each ship is a live object. The group never scans all ships or the grid. The manager checks only registered members on reads and active frames. Explicitly call `AuraManager.unregister(ship, RX0)` to end participation while still in play. Keep predicates free of side effects and cyclic dependencies.

To migrate from 1.4.0/1.4.1, replace `CombatPresence.of` with `AuraManager.presence`, use the manager's register/unregister methods, and read the snapshot size for counts. Replace the `CombatQuery` class name with `AuraManager` for all three immediate queries and recompile consumers.

### One-shot ship queries

Use `AuraManager.forEachNearby` for center-distance queries and `AuraManager.forEachBroadPhase` when the final rule includes the candidate collision radius or another dynamic edge condition. The query uses the combat ship grid, deduplicates identity references and leaves availability, berth, capacity and tie-breaking rules to the visitor. Use `AuraManager.forEachShip` when the decision intentionally searches the whole battle. This avoids repeatedly allocating `AIUtils.getAlliesOnMap()` or `CombatUtils.getShipsWithinRange()` results while preserving synchronous selection. Collision, interception and swept-hit queries must remain timely.

## 战斗光环与在场集合

`AuraManager` 在当前战斗引擎中惰性安装一个管理器。所有接口都在战斗线程调用。它不使用静态字段保存引擎或舰船。每种光环使用不可变的 `AuraSpec`。同一个光环 ID 在一场战斗中只能对应同一个 spec 实例，所有来源都复用它。光环回调中请求变更空间光环的注册状态，下一帧结算。在场名单的登记与查询立即生效。

每个来源分别缓存候选舰船。刷新时先合并该来源到期的查询，调用一次舰船网格，再分别计算各个光环的稳定候选条件。未暂停时每帧复查缓存候选的距离、存活、覆盖关系和数值。离圈、换边、阵亡或离场会立即解除效果。刷新周期只延迟发现新候选，远距离舰船突然传送进圈可能要等一次刷新。必须立即发现的光环将周期设为零。

网格只做宽相筛选。实际范围为舰船中心间距离，使用平方距离。边缘到边缘范围需要在动态 range 中自行计入所需碰撞半径。`prefetch` 只扩大候选发现范围，不改变实际效果范围。

`register` 对同来源、同 spec 幂等。受控退场可调用 `unregister`。来源阵亡、离场、战斗结束或 `whileValid` 返回 false 时也会清理。`onExit` 清理光环自有目标效果，`onRemove` 清理来源自有状态。为自己的属性修饰使用唯一 ID，只撤销自己添加的修饰。

叠加方式分别为 `UNIQUE`、`ADDITIVE`、`CAPPED`、`STRONGEST` 和 `NEAREST`。求和的 `ADDITIVE` 和封顶求和的 `CAPPED` 在 `onApply` 中传入的 source 为 null。最强或最近的平局按来源登记顺序决胜。目标首次进入总覆盖时调用 `onEnter`。生效数值变化时调用 `onApply`，最强或最近的胜出来源切换时也调用。目标离开所有来源后调用一次 `onExit`。`onSourceFrame` 每帧给每个有效来源自己的符合条件数量，包括零。玩家船被覆盖时，`onPlayer` 每帧触发以维持 HUD。

稳定的舰体身份过滤放到 `candidates`，会变化的阵营或资格判断放到每帧 `filter`。来源终止条件放到 `whileValid`。回调位于战斗线程，应保持轻量，也不能在回调里结构性修改引擎舰船列表。

### 全场名单

像 NTD 共振这样不依赖距离的效果，用 `AuraManager.presence(id, admit, whileValid)` 定义名单。每台机体在自己的战斗回调里调用 `AuraManager.register(ship, group)`。重复登记按对象身份去重。稳定的舰体和派生关系只在准入时检查。会变化的条件放在 `whileValid`。只传一个谓词时，它既用于准入，也用于持续检查。谓词应无副作用，名单之间不能循环依赖。

`AuraManager.members(engine, group)` 返回按登记顺序排列的只读快照，省略 engine 时读取当前战斗。成员本身是实时舰船对象。管理器只在读取和未暂停帧检查已登记成员的存活、离场及动态资格。名单未变就复用原快照，既不遍历全场也不查空间网格。主动退出可调用 `AuraManager.unregister(ship, group)`。

在战斗实例中保存上一份快照，用 `current != previous` 判断是否需要同步。单看数量会漏掉同一帧一台离场、另一台增援。Moci 的 RX-0 主体通过共享船插登记，计数含敌我双方和同型机。增强和共振读取同一份名单，暂时变成战机时保留原开关与反噬计时，实际离场后再清理。

### 即时查询

一次性选目标应使用 `AuraManager.forEachNearby` 或 `AuraManager.forEachBroadPhase`，并在访问器中保留原有资格、泊位、容量、距离、平局和优先目标规则。需要全战场搜索时使用 `AuraManager.forEachShip`。附近查询走舰船网格，全场查询遍历舰船列表。两者都按身份去重并排除来源，不再为 `AIUtils.getAlliesOnMap()` 或 `CombatUtils.getShipsWithinRange()` 创建中间列表。碰撞、拦截和扫掠命中等对反应时序敏感的查询仍然保持即时检查，不能用有延迟的光环刷新替代。


```java
// 返航时按中心距离筛选，选中后再向母舰申请空位。
AuraManager.forEachNearby(ship, range, AuraFilter.ALLIES, candidate -> {
    if (hasFreeBerth(candidate)) considerCarrier(candidate);
});

// 炮塔停靠要计入候选母舰自己的半径，由回调做精确边界判断。
AuraManager.forEachBroadPhase(ship, radius, margin, AuraFilter.ALLIES, this::checkDockingEdge);

// 确实允许全图返航时才枚举全场。
AuraManager.forEachShip(ship, AuraFilter.ALLIES, this::considerCarrier);
```

`forEachNearby` 包含恰好位于半径上的目标。持续光环默认使用严格小于，调用 `includeBoundary()` 可包含边界。即时查询不会安装战斗插件。所有查询都在战斗线程执行，回调里不要增删引擎舰船列表。
