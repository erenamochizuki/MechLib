# Combat auras and population

## Combat-scoped aura service

`AuraManager` owns one manager for the current combat engine. Call it on the combat thread. It keeps no static engine or ship reference. An `AuraSpec` is immutable. Create one spec per aura ID and reuse that exact instance for every source. Two different specs cannot share one ID in the same combat. Requests made inside a callback are queued until the next tick.

Each active source has a candidate cache. Discovery uses the ship grid, applies the broad source-plus-radius query once for all fields due on that source, then evaluates each field's own candidate predicate. On every unpaused frame the manager rechecks distance, liveness, coverage filter and strength for cached candidates. A ship moving outside, changing owner, dying or leaving play stops affecting the aura immediately. Discovery interval applies to new candidates. Longer intervals can delay detection of freshly spawned or teleported ships until the next discovery pass. Use zero when discovery must be immediate.

The grid is a broad phase. Actual range uses center-to-center distance and squared comparisons. For an edge-to-edge rule, include the desired collision radii in the range calculation or configure the spec's dynamic range accordingly. The fixed `prefetch` margin only expands discovery, never actual coverage.

### Minimal integration

```java
private static final AuraSpec COMMAND = AuraSpec.builder("example.command")
    .range(1500f)
    .refreshInterval(0.25f)
    .prefetch(250f)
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

`CombatPresence` is for explicit, non-spatial memberships, such as a whole-battle resonance counter.

```java
private static final CombatPresence RX0 = CombatPresence.of(
    "example.rx0",
    ship -> !ship.wasRemoved() && isPrimaryRx0(ship));

RX0.register(ship);            // from that ship's combat callback
int live = RX0.count(engine);   // removes dead, absent or no-longer-valid entries first
RX0.unregister(ship);           // optional explicit retirement
```

Registration is identity-deduplicated and count is scoped to the current combat. Counting does not enumerate `engine.getShips()`. Validity is checked against current engine presence and the supplied predicate. Membership is held only while the member remains alive and in play.

### One-shot ship queries

Use `CombatQuery.forEachNearby` for center-distance queries and `CombatQuery.forEachBroadPhase` when the final rule includes the candidate collision radius or another dynamic edge condition. The query uses the combat ship grid, deduplicates identity references and leaves availability, berth, capacity and tie-breaking rules to the visitor. Use `CombatQuery.forEachShip` when the decision intentionally searches the whole battle. This avoids repeatedly allocating `AIUtils.getAlliesOnMap()` or `CombatUtils.getShipsWithinRange()` results while preserving synchronous selection. Collision, interception and swept-hit queries must remain timely.

## 战斗光环与在场集合

`AuraManager` 在当前战斗引擎中惰性安装一个管理器。所有接口都在战斗线程调用。它不使用静态字段保存引擎或舰船。每种光环使用不可变的 `AuraSpec`。同一个光环 ID 在一场战斗中只能对应同一个 spec 实例，所有来源都复用它。回调内部发生的注册或注销会排到下一管理器帧。

每个来源分别缓存候选舰船。刷新时先合并该来源到期的查询，调用一次舰船网格，再分别计算各个光环的稳定候选条件。未暂停时每帧复查缓存候选的距离、存活、覆盖关系和数值。离圈、换边、阵亡或离场会立即解除效果。刷新周期只延迟发现新候选，远距离舰船突然传送进圈可能要等一次刷新。必须立即发现的光环将周期设为零。

网格只做宽相筛选。实际范围为舰船中心间距离，使用平方距离。边缘到边缘范围需要在动态 range 中自行计入所需碰撞半径。`prefetch` 只扩大候选发现范围，不改变实际效果范围。

`register` 对同来源、同 spec 幂等。受控退场可调用 `unregister`。来源阵亡、离场、战斗结束或 `whileValid` 返回 false 时也会清理。`onExit` 清理光环自有目标效果，`onRemove` 清理来源自有状态。为自己的属性修饰使用唯一 ID，只撤销自己添加的修饰。

叠加方式分别为 `UNIQUE`、`ADDITIVE`、`CAPPED`、`STRONGEST` 和 `NEAREST`。前两种带来源和有上限的求和回调会收到 null source。最强或最近的平局按来源登记顺序决胜。目标首次进入总覆盖时调用 `onEnter`。生效数值变化时调用 `onApply`，最强或最近的胜出来源切换时也调用。目标离开所有来源后调用一次 `onExit`。`onSourceFrame` 每帧给每个有效来源自己的符合条件数量，包括零。玩家船被覆盖时，`onPlayer` 每帧触发以维持 HUD。

稳定的舰体身份过滤放到 `candidates`，会变化的阵营或资格判断放到每帧 `filter`。来源终止条件放到 `whileValid`。回调位于战斗线程，应保持轻量，也不能在回调里结构性修改引擎舰船列表。

`CombatPresence` 用于整个战场、不按距离判断的身份登记，比如精神共振。每台符合条件的舰船在自己的战斗回调中登记，读取计数时会先清除死亡、离场或不再满足 predicate 的成员。它不遍历全场舰船列表，按对象身份去重，范围限制在当前战斗。游戏对象消失后的无效登记会被管理器清除。

一次性选目标应使用 `CombatQuery.forEachNearby` 或 `CombatQuery.forEachBroadPhase`，并在访问器中保留原有资格、泊位、容量、距离、平局和优先目标规则。需要全战场搜索时使用 `CombatQuery.forEachShip`。这套入口直接使用舰船网格，不再为 `AIUtils.getAlliesOnMap()` 或 `CombatUtils.getShipsWithinRange()` 创建中间列表。碰撞、拦截和扫掠命中等对反应时序敏感的查询仍然保持即时检查，不能用有延迟的光环刷新替代。
