# MechLib 版本记录

## MechLib 1.5.0 · Starsector 0.98a-RC8 / 0.98.5a-RC10

- 新增 [MechActionAPI](docs/WeaponActions.md)，同舰武器按互斥组申请部位，协同组共享一次决策和许可，玩家武器编组及各挂架的独立弹仓保持原样。
- 船包可通过 `weaponActions` 声明槽位、优先顺序和重武器，也可接入持盾、军刀、组合武器等脚本动作。保留已有公开接口。

## MechLib 1.4.3 · Starsector 0.98a-RC8 / 0.98.5a-RC10

修正船插说明中数值与高亮文字的间距，统一作战小队、星币和设置菜单的用语。战斗逻辑和接入接口沿用 1.4.2。

## MechLib 1.4.2 · Starsector 0.98a-RC8 / 0.98.5a-RC10

- 队长机持续覆盖、全场身份登记和母舰即时查询统一由 `AuraManager` 提供。光环与即时查询共用网格遍历和身份去重。即时查询仍在调用时检查泊位、容量和距离。
- `AuraManager.members` 返回按登记顺序排列的只读快照。Moci 用同一份 RX-0 名单维护共振和增强机体，成员替换时即使总数没变也会更新。
- **不兼容调整**。删除 `CombatPresence`、`CombatQuery`。调用这些类的船包须按[接入指南](docs/接入指南.md#兼容边界)迁移并重新编译。附[可编译的船插示例](docs/AuraExample.java)。
- Breaking change for consumers of the former presence and query classes. Rebuild against `AuraManager` using the [examples and migration notes](docs/Aura.md).

## MechLib 1.4.1 · Starsector 0.98a-RC8 / 0.98.5a-RC10

- 新增 `CombatQuery` 公共查询入口，使用舰船网格处理一次性附近舰船选择，并保留访问器中的实时泊位、容量、距离和优先级判断。
- 返航整备、起飞母舰和炮塔停靠迁移到共享查询入口。
- Added the shared combat query API and moved repair-carrier, launch-carrier and turret-host selection to grid-backed queries.

## MechLib 1.4.0 · Starsector 0.98a-RC8 / 0.98.5a-RC10

- 增加战斗光环 API，支持共享候选查询、逐帧有效性复核、来源清理和多种重叠策略。
- 队长机改用公开管理器。NTD 共振按活体身份登记，停止逐帧扫描全舰队。机动兵器附近母舰、返航母舰和起飞母舰保留实时泊位检查。
- Added public aura and battle-presence APIs. Captain overlap and NTD live count use the shared battle manager.
## MechLib 1.3.4 · Starsector 0.98a-RC8 / 0.98.5a-RC10

- 队长机的友军光环按战斗统一管理。范围仍为 1500，多个来源不叠加。失去最后一个有效来源后，移除航速、加减速、转向加速度和最大转速的 30% 加成，保留其他改装的加成。
- 通过附近舰船缓存减少网格查询，在覆盖关系改变时更新属性。队长自己的支援数量仍分别计算，满编减伤显示为实际的 24%。更新两种整备设施说明。
- A single combat plugin tracks captain auras. Overlapping coverage grants one 30% mobility bonus. Leaving the last aura or losing its source clears all five modifiers. Captain tooltips and the combat HUD now show the effective 24% damage reduction at full support.

## MechLib 1.3.3 · Starsector 0.98a-RC8 / 0.98.5a-RC10

- [复合机战后回收](docs/复合机.md#玩家损失外框后)保留幸存分离核心的真实结构值。可选 `keepCoreOnFrameLoss` 让核心在外框损失后独立入队，默认关闭。入队时按核心单次部署的 CR 消耗扣减战备。感谢 gomarz 的贡献。
- 炮塔预览采用呼吸式卡扣与射界刻度，蓝色引导灯预览真实整备泊位。仅在接管时预约，若原泊位不可用则改选空位。自动导航接管后闪白收拢。
- Recovering a player frame restores the surviving ejected core's hull. Optional `keepCoreOnFrameLoss` retains the core as a ship at the cost of one deployment's CR. Thanks to gomarz for the contribution. The turret guide shows the firing arc. The refit guide follows an available berth without reserving it until autopilot engages.

- 带 D 插的舰船沿用损坏前的机体、小队、变形、大气层适性和复合机配置。换芯和部署点按外框与核心分别匹配，保留原装配和 D 插。
- 同一份 JAR 支持 0.98a-RC8 和 0.98.5a-RC10 的航空中队注册、武器 OP 计算及市场交易检查。按游戏版本打包见[构建与验证](docs/构建与验证.md)。
- Damaged hulls inherit their original registrations, including separate registrations for skins. One JAR supports the fighter loadout registries in 0.98a-RC8 and 0.98.5a-RC10.

## MechLib 1.3.2 · Starsector 0.98a

- [复合机](docs/复合机.md#战役交战与撤退)修复了存活的分离核心在战役结算时被判定损毁的问题。核心和外框可以分别撤退，下一轮交战保留核心的实际战损和有限弹药。
- [Composite units](docs/Unit-API.md#eject-return-and-swap) now retain surviving ejected cores in their original slots across campaign engagements. Either part can retreat first. Hull damage, armor and limited ammo carry over to the next deployment.

## MechLib 1.3.1 · Starsector 0.98a

- [舰级配置](docs/接入指南.md#允许的舰船级别)分别控制自定义僚机和 MS 战机碰撞，默认保持护卫舰限制。僚机选择页会列出适用舰级。
- [Allowed hull sizes](docs/Unit-API.md#allowed-hull-sizes) let each provider select custom wingman and fighter collision classes independently. Both lists default to frigates.
- 代码与原创素材许可加入 NO CLAUDE 排除和 TDM 退出声明。详见 [LICENSE](LICENSE) 与 [NOTICE](NOTICE.md)。

- [浮游兵器出击修正](docs/Funnels.md#统一调整出击参数)支持全舰与单挂架两种范围。船插、技能和干扰效果可独立调整充能速度、移动速度、每组攻击轮数和在外时长。各船包按原有飞行与射击逻辑接入。
- [Sortie modifiers](docs/Funnels.md#sortie-modifiers) add independent recharge, movement, attack count and active duration modifiers to `FunnelAPI`. Read them in your launcher controller. Existing damage and range calls remain available.

## MechLib 1.2.0 · Starsector 0.98a

### 大气层适性与浮游兵器 / Atmospheric adaptation and funnel weapons

- 船包在提供方 JSON 里登记 `"atmosphereHullmods": ["Moci_MinovskyFlightUnit"]`，或登记自己的舰体 ID、舰体标签。大气战插件调用 `AtmosphereAPI.isAdapted(ship)` 判断适性，或直接用 `applyManeuverPenalty` 施加和清除四项机动减益。已有大气战插件需要接入后才会生效。详见[大气层接入示例](docs/Atmosphere.md)。
- 浮游输出武器的 `tags` 使用 `mechlib_funnel`，指令武器使用 `mechlib_funnel_launcher`。也可按已有的 AI 提示识别。通过 `FunnelAPI` 单独调整伤害、射程、禁射和伤害事件。默认不改平衡。详见[浮游兵器接入示例](docs/Funnels.md)。
- **ArmaA authors** can call `AtmosphereAPI.applyManeuverPenalty(ship, key, multiplier)` in both atmospheric battle plugins. Keep your existing source ID. The return value tells you whether to show a penalty for the player ship. See the [integration example](docs/Atmosphere.md#integration-example).
- **Funnel weapons** can use tags or groups of AI hints. Call `FunnelAPI.bindDrone(drone, mothership)` for a spawned firing entity and `FunnelAPI.setModifier(mothership, sourceId, modifier)` for a scoped effect. See the [English API examples](docs/Funnels.md#english).

### 机体身份、变形与复合机 / Unit APIs

感谢两位作者提出建议！本次新增了第三方机动兵器身份注册、[多模式变形](docs/变形.md)和[复合机](docs/复合机.md)。三项功能可以独立使用，原有机体无需改装。

**请先安装 [MechLib 1.2.0](https://github.com/erenamochizuki/MechLib/releases/tag/v1.2.0)。** 请一起更新 `jars/MechLib.jar` 和 `data/`。从源码编译请参阅[构建说明](docs/构建与验证.md)。船包在 `mod_info.json` 中声明依赖 `moci_mechlib`，编译时引用这份 JAR。

### 第三方身份船插怎么接入

在船包主插件的 `onApplicationLoad()` 中调用一次即可。公开接口位于 `org.moci.mechlib.api`。

```java
CollisionAPI.registerMobileSuitHullmod("Moci_SpecializedMobileArmour");
```

也可以在本 Mod 通过 `data/config/mechlib/providers.csv` 登记的 JSON 顶层添加下面这项。两种方式任选其一。

```json
{"mobileSuitHullmods": ["Moci_SpecializedMobileArmour"]}
```

- 小队、炮塔和整备等需要判断身份的地方统一使用 `CollisionAPI.isMobileSuit(variant)`。具体舰体尺寸和装配要求继续生效。
- 注册负责识别 ID。要复用公共起降和碰撞逻辑，请让船插脚本使用或继承 `data.hullmods.mobilesuit.Moci_MobileSuitsIDcard`，专属效果写在 `advanceIdentityEffects`。不需要再装一张通用身份卡。
- 原有两个 ID 默认保留。误装多张时，`Moci_MobileSuits` 优先，其他派生身份按注册顺序选择，最后由 `mechlib_mobile_suit` 兜底。只有主身份推进公共逻辑。独立脚本可用 `CollisionAPI.getPrimaryMobileSuitHullmod(variant)` 查询。详见[身份注册说明](docs/接入指南.md#注册自己的机动兵器身份)。

### How to add transforming and composite units

Thanks for the API sketches! Both systems are available in [MechLib 1.2.0](https://github.com/erenamochizuki/MechLib/releases/tag/v1.2.0). Install the matching JAR and data together. The [English guide](docs/Unit-API.md#register-units) includes a complete example with a three-mode pilot and a detachable frame.

1. **Register your hulls.** Add your mod's row to `data/config/mechlib/providers.csv`. In the referenced JSON, key `transformProfiles` and `compositeProfiles` by exact hull ID. Java users can call `TransformAPI.registerHull` and `CompositeUnitAPI.registerFrame` in `onApplicationLoad()`. Neither feature requires a mobile suit identity card.
2. **Transform.** Define each mode's transition time, stat changes and disabled weapon slots. Call `TransformAPI.requestMode(ship, "fighter")`. Drive your animation with `getMode`, `getTargetMode` and `getTransitionLevel` (0–1). Use `addListener` for mode changes and `setPolicy` to replace AI decisions. Landing, refitting, overload and an active transition block normal requests. Set `dockingMode` and `turretMode` to lock the pose during those operations.
3. **Separate and return.** Put a flyable core in the frame's `STATION_MODULE` slot and set `moduleSlotId` to that slot. Enable `manualEject` to call `CompositeUnitAPI.eject(frame)`, or set `ejectHullFraction` for automatic ejection. A lethal hit can eject the core before the frame dies. Set `coreDependent` to choose whether the empty frame stays idle. Enable `allowRedock`, fly close to the original surviving frame and call `CompositeUnitAPI.requestRedock(core)`.
4. **Swap at a market.** Use `CompositeCampaignAPI.parkCore(key, variant)` and `swapCore(frameMember, key)` from your market UI. Add the built-in `mechlib_composite_frame` to the frame and list compatible cores and their extra DP in `coreDeploymentPoints`. Parked cores automatically retain custom wing references. If you store variants yourself, register a `VariantReferenceProvider` through `MechLibAPI.registerVariantProvider`.

## MechLib 1.1.0

- 内置仅供任务试驾的 Gundam_RX_78_2，提供标准、双火箭炮和双军刀装配。左臂挂载独立实体盾，启用贴膜盾后自动使用 GN 盾。新增机甲制作教程、示例源码及装配检查。

- 素材使用许可更新至 1.1。美术禁止商用。非商业 Mod 可直接引用玩家已安装的 MechLib 贴图，随包附带原图或改图须先取得 Moci 明确的书面同意。

## MechLib 1.0.0

- 2026-12-16 文档更新。库和示例随包附带 PolyForm Noncommercial License 1.0.0 原文、中文说明、必需声明、素材许可、署名及第三方声明。航空中队图标按原版改作列示。

- 首次独立发布。加入机体碰撞与模块同步、甲板预约与整备、炮塔模式、作战小队和航空中队。
- 原版及第三方有人驾驶航母可直接安装航空中队管理。未授权的原型联队仍能使用基础战术改装。
- 加入按提供方独立加载的联队、机体和双僚机配置，增加管理页和额外装配引用接口。
- 炮塔指示器改用原生分层绘制，保留四档主动程度和 B/Z 切换。低主动模式可以在整备舰不可用时选择停靠。
- 配套 Moci 移除“全向盾 AI 感知”实验选项，保留 GN 护盾、伤害处理和关盾装甲记录。舰载 AI 通过管理页面扩展接入。
- 本版适配 Starsector 0.98a，动态装配使用独立的 `mechlib_fighter_loadouts_v1.json` 和 `mechlib_flo_` 命名。以新档为支持范围。
