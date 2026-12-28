# MechLib 1.4.1

MechLib 为玩家提供航空中队改装，为船包提供机动兵器碰撞、起降整备、炮塔停靠和作战小队。

## 1.4.1 更新

- 增加可复用的 `AuraManager`、`AuraSpec` 和 `CombatPresence`。覆盖查询按来源缓存，重叠光环支持唯一、求和、封顶、取强和最近来源。队长机迁移到通用管理器。
- NTD 共振从全舰队每帧识别改为战斗内按身份登记。返航母舰查询保持即时的泊位检查，同时避免生成临时友军列表。
- 增加 `CombatQuery`，让返航整备、起飞母舰和炮塔停靠使用舰船网格执行一次性候选查询，同时保留实时泊位、容量和距离判定。
- Captain machine uses the public aura service. NTD resonance uses battle-local registered presence. Carrier selection uses the shared grid-backed query while keeping berth, capacity and distance checks live.

## 1.3.4 更新

- 队长机光环由 MechLib 按战斗统一维护。友舰离开所有有效队长的 1500 范围，或最后一台队长阵亡、撤离时，移除 30% 航速与机动加成。多个队长重叠时仍只生效一次。
- 队长机说明和战斗状态按实际倍率显示减伤，满编为 24%。更新整备湾和机动兵器专用整备库的说明。

## 1.3.3 更新

- 0.98a-RC8 与 0.98.5a-RC10 共用一份 JAR。修复新版航空中队无法注册改装联队的问题。
- [带 D 插的舰船](docs/接入指南.md#损坏舰体与皮肤)沿用损坏前的配置，皮肤仍可单独登记。
- 打捞外框时保留幸存分离核心的结构值。船包可按外框开启 [`keepCoreOnFrameLoss`](docs/复合机.md#玩家损失外框后)，允许核心独立入队并扣除一次部署战备，默认关闭。
- 炮塔指示显示射界和朝向，整备引导灯直接标在可用泊位。两种模式都用发光边框提示接管。

## 船包接入

各 Mod 可分别配置[自定义僚机与 MS 战机碰撞的舰级](docs/接入指南.md#允许的舰船级别)。省略配置时，两项均保持护卫舰限制。[浮游兵器出击参数](docs/Funnels.md)支持调整移动速度、回充速度、攻击轮数和出击时长。

开发者可注册第三方身份、变形模式和复合机，按来源调整大气层机动惩罚及浮游兵器的伤害和射程。这些能力由接入的船包或战斗插件启用。详见[版本记录](CHANGES.md)、[中文接入指南](docs/接入指南.md)和 [English API guide](docs/Unit-API.md)。

## 安装与存档

按游戏版本选择一个主包，内含 RX-78-2 试驾任务。示例包仅供开发者测试联队授权和双僚机，需要同时安装对应的主包。

| 游戏版本 | 玩家主包 | 开发者可选示例 |
|---|---|---|
| 0.98a-RC8 | [MechLib 1.4.1](https://github.com/erenamochizuki/MechLib/releases/download/v1.4.1/MechLib-1.4.1-0.98a-RC8.zip) | [MechLibExample 1.4.1](https://github.com/erenamochizuki/MechLib/releases/download/v1.4.1/MechLibExample-1.4.1-0.98a-RC8.zip) |
| 0.98.5a-RC10 | [MechLib 1.4.1](https://github.com/erenamochizuki/MechLib/releases/download/v1.4.1/MechLib-1.4.1-0.98.5a-RC10.zip) | [MechLibExample 1.4.1](https://github.com/erenamochizuki/MechLib/releases/download/v1.4.1/MechLibExample-1.4.1-0.98.5a-RC10.zip) |

1. 启用 LazyLib、MagicLib 及其自身的必要前置。安装 LunaLib 后可以修改快捷键和机师选项，未安装时使用默认设置。
2. 把发布包内的 `MechLib` 目录解压到游戏的 `mods` 下，在启动器中启用。目录内应当直接包含 `mod_info.json` 和 `jars/MechLib.jar`。
3. 只玩航空改装时，以上步骤已经足够。搭配 Moci 时可使用 [MociShipPack 中文包](https://github.com/erenamochizuki/Moci-ShipPack/releases/latest)，保留其原有前置。旧版 Moci 内含同名实现，请勿混用。
4. 本版按新开档设计。改装型号、暂存僚机和管理情报属于存档内容，游玩期间请保留相关 Mod。升级前备份存档和 `saves/common`。本版没有提供旧型号库迁移或安全卸载工具。

## 试驾 RX-78-2

从主菜单进入 **任务 → MechLib · RX-78-2 机甲试验场**。可选标准武装、双火箭炮、双军刀。随本库安装，不需要 Moci 船包或 MechLibExample，不用新开战役。启用贴膜盾前置及其依赖后使用 GN 盾，未启用时使用普通能量盾。两种情况下都保留左臂实体盾。示例机及专用武器不投放到正常战役。

[机甲制作教程](docs/RX78.md) 从第一份装配讲到关节、动作、换装与双盾。发布包包含带中文注释的示例源码。

## 第一次改装原版联队

在改装界面选择一艘有人驾驶、有可替换机库的航母。装上 0 OP 的“航空中队管理”，退出改装界面，打开情报中的“航空中队管理”。启用作战小队或其他扩展时，入口会合并为“编队与中队管理”。选择母舰和机库，调整战术插件，核对装配结果后应用。每个机库单独保存。

- 船插已解锁，无需军官，不能永久内置。自动化舰船不能安装，内置联队不可编辑。
- 集成的五项战术改装中，强化护盾、重型装甲属于防御组，扩展弹仓、扩展发射架、先进光学器件属于火力组。每组最多一项。原型和插件不匹配时会显示原因。
- 默认只开放战术插件。接入的 Mod 可为特定联队开放武器换装。同一艘航母的机库可以拥有不同权限。提交前会检查原型、合法槽位、库存和花费。
- 卸下管理船插并退出改装及市场界面后，系统会恢复舰上联队原型，退回额外投入的武器。货舱内的自定义 LPC 保留装配。

## 接入机体的战斗操作

- 机体可以从友军航母弹射，战斗中按结构、战备和弹药情况返航。选中可接纳的友舰，使用自动导航可以指定返航目标。整备中母舰发生异常时会中止或紧急释放。
- 安装“炮塔模式”的机体可停靠友军空置的大型炮塔槽。可选四档主动程度。手动模式下选中友舰、用鼠标指定槽位并开启自动导航。默认 B 键释放或禁止停靠，Z 键在整备和炮塔之间切换。以游戏内提示及当前键位为准。
- 已接入编队的队长机可携带两架默认僚机。打开管理页可以编组、指派及归还机体，训练机师并配置技能。集结键默认由 MagicLib 分配。

手动驾驶时选中友舰，发光的绿色卡扣标出可停靠的炮塔槽，金色刻度和白色方向标显示炮塔射界与中线。整备模式下，蓝色引导灯跟随母舰上的实际空泊位。预览不占位，若该位置被占用会改选其他空位。边框缓慢放大缩小。自动导航接管后，指示器在实际挂点或泊位闪白收拢。

## 使用与署名 / Use and attribution

Moci 有权授权的原创代码采用 [PolyForm Noncommercial License 1.0.0 + NO CLAUDE Exclusion](LICENSE)（保留非商业限制，并叠加源自 `MITNC-1.0` 的 NO CLAUDE 排除与文本/数据挖掘退出条款，明确排除 Anthropic, PBC 及其爬虫、模型与训练/评估流水线）。非商业 Mod（且不属于受排除方）可以调用接口。分发代码或编译结果时，向接收者提供完整的 [LICENSE](LICENSE) 文件，并保留 [NOTICE.md](NOTICE.md) 中的必需声明。中文说明也在该文件中。

Original code that Moci can license is offered under [PolyForm Noncommercial License 1.0.0 + NO CLAUDE Exclusion](LICENSE) (retaining noncommercial terms with an overriding NO CLAUDE exclusion and TDM opt-out adapted from `MITNC-1.0`, excluding Anthropic, PBC and its crawlers, models, and training/evaluation pipelines). Non-excluded noncommercial mods may use the APIs. When distributing covered code or binaries, provide the full [LICENSE](LICENSE) file and pass on the required notice in [NOTICE.md](NOTICE.md).

**Moci 的美术资源禁止商用。** 非商业 Mod 可直接引用玩家另行安装的 MechLib 中的贴图，无需申请。将原图或改图放进自己的 Mod 或补丁前，须先取得 Moci 明确的书面同意，免费发布也一样。

**Commercial use of Moci’s artwork is prohibited.** Noncommercial mods may reference textures directly from a separately installed copy of MechLib without asking. Including original or modified artwork in your own mod or patch requires Moci’s prior express written permission, even for free releases.

[素材使用许可 / Asset terms](ASSET-LICENSE.md) · [作者署名 / Credits](CREDITS.md) · [第三方声明 / Third-party notices](THIRD-PARTY-NOTICES.md)

## 更多资料

- [作者接入指南](docs/接入指南.md)
- [编译、测试与发布](docs/构建与验证.md)
- [版本记录](CHANGES.md)
