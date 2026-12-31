# 武器互斥与协同

MechLib 1.5.0 在单舰范围内给一组武器或一个脚本动作分配使用权。基础接入只需要编辑 `weapon_data.csv` 的 `tags`。保留原有 `SYSTEM`、浮游兵器标签、原版 `hints` 和 `groupTag`。

## 给武器填标签

| 武器 | 追加到 tags 的内容 |
|---|---|
| 左手枪 | `Mech_WP_GROUP_ARM_L` |
| 右手枪 | `Mech_WP_GROUP_ARM_R` |
| 左右两管联装炮，每管相同 | `Mech_WP_COOP_1, Mech_WP_GROUP_ARM_L, Mech_WP_GROUP_ARM_R` |

同舰的两把枪可并射。联装炮两管一起争取双臂，获准时不会互相禁火。名称区分大小写，允许自定义后缀，例如 `Mech_WP_GROUP_1`。互斥组可有多个，所有必需部位一次取得。武器最多填写一个协同组。两个前缀的编号互不关联。

每个协同组只参选一次，组内取本轮有效成员的最高优先级。成员可分别瞄准，沿用原生武器组的联动、交替和自动开火设置。各管独立检查弹药、幅能、冷却、损伤和射界。新就绪的成员不能在另一个动作占手时擅自加入已经开火的轮次。同步齐射、分配目标或共享弹仓的武器由自己的脚本控制这些行为。

使用 MechLib 机体身份船插的舰船自动识别声明。普通舰船可从 `applyEffectsAfterShipCreation` 调用 `MechActionAPI.installIfTagged(ship)`。若该舰直到战斗中才首次换入带标签的武器，换装方应在完成后调用 `MechActionAPI.install(ship).refresh()`。

## 用槽位接入可更换的武器

在船包通过 `providers.csv` 登记的 JSON 中增加以下内容。

```json
{
  "weaponActions": {
    "my_pack_mech": {
      "priority": ["gun_pair", "ARM_L_SOURCE", "ARM_R_SOURCE"],
      "slots": {
        "ARM_L_SOURCE": {"groups": ["ARM_L"]},
        "ARM_R_SOURCE": {"groups": ["ARM_R"]},
        "CANNON_1": {"action": "gun_pair", "groups": ["ARM_L", "ARM_R"], "heavy": true},
        "CANNON_2": {"action": "gun_pair", "groups": ["ARM_L", "ARM_R"], "heavy": true}
      }
    }
  }
}
```

`groups` 填互斥组后缀，与武器本身的声明合并。`action` 可以明确指定该槽的逻辑武器，优先于武器上的协同标签。没有协同声明时以槽位 ID 作为独立动作名。D 舰沿用未损坏型号，其他皮肤按自身 ID 配置。

原生武器只在有效开火组中申请，手操选中组按下扳机时优先。自动组使用已有的目标与武器状态预选，原生 AI 最终决定是否开火。处理器不会再次执行其他 AI 的 `advance` 或 `shouldFire`。原生 AI 不公开瞄准目标的特殊武器应注册脚本动作。普通攻击优先级为 100，`heavy` 提升到 200。相同条件先按 `priority` 顺序选择，上一轮试射未启动时给其他候选机会。已启动的蓄力、连射和收势先完成。

持续光束完成蓄力后，同优先级的武器不会打断照射。优先级更高的动作可以接手，有限时长的脉冲光束则会完成本次发射。

## 用 Java 接入动作

以下示例仅注册脚本姿态。每舰安装一次，控制器用自己的时间轴维护 `moving`。统一裁决由 MechLib 的舰船监听器推进。

```java
import com.fs.starfarer.api.combat.ShipAPI;
import org.moci.mechlib.api.MechActionAPI;

final class Guard implements MechActionAPI.Driver {
    final MechActionAPI.Action arm;
    boolean incoming, moving;
    Guard(ShipAPI ship) {
        var api = MechActionAPI.install(ship);
        arm = api.register("my_guard", "ARM_L");
        api.addDriver(this);
    }
    public void collect(ShipAPI ship, float dt) {
        if (moving) arm.commit();
        else if (incoming) arm.request(0);
        else arm.release();
    }
    public void afterDecision(ShipAPI ship, float dt) {
        if (arm.isGranted()) {
            // 在这里启动动作，或允许部件的原生回调写入姿态。
        }
    }
}
```

- `register` 可以接管同名协同组的意图提交。每步在 `collect` 调用 `request(priority, ...)`，附加本次所需部位。用 `prefer(...)` 申请可以整体让出的辅助部位。优先级 0 用于其他动作都不占用时的后备姿态。
- 脚本组可通过 `include(weapon)` 声明本轮参与者，未调用时默认包括全部成员。双刀按实用手申请，单刀只使用对应侧。多管齐射只加入本轮有预算的挂架。
- `afterDecision` 在原生武器组推进前执行。此时查询 `action.isGranted()`、`api.isGranted(weapon)` 或 `api.owner("ARM_L")`。只让获准者扣扳机、开始连段和写入对应部位。原生武器自身的每帧回调对本步首发已经太晚。
- 已启动动作在后续每个 `collect` 里调用 `commit()` 续用上一步的部位，直至所有参与者完成并收势。停止续用或调用 `release()` 即可释放。等待续招、普通冷却、扫描及离筒后的制导不占手。武器损毁和过载由动作控制器按自己的规则安全收尾。
- `dt` 使用本舰推进步长，不再乘时流。舰体或变体更改时重建索引，同一变体默认每 0.5 秒复核一次。动态替换武器可调用 `refresh()` 在下一步立即重绑。每舰独立，不跨战斗保存实体。
- 诊断时读取 `MechActionAPI.status(ship)`。快照含 `step`、`owners` 和 `actions`，后者区分成员、当步参与者、是否获准、是否续用和拒绝它的动作。只按需读取，不放进每帧热路径。
