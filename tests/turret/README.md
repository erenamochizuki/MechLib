# MechLib 炮塔与变形离线回归

在 MechLib 根目录运行。脚本只编译本目录的 Java 测试文件，使用现有 `jars/MechLib.jar`，不启动游戏。

```powershell
python tests/turret/test_turret.py
```

需要 Python 3 和 JDK 17。脚本按 `--jdk`、`JAVA_HOME`、`PATH` 的顺序选择 JDK。默认先找 `MechLib/lib` 中的 `starfarer.api.jar`，没有时使用 `../Moci/lib`。也可指定任意已有构建和依赖目录。

```powershell
python tests/turret/test_turret.py --jar jars/MechLib.jar --lib ../Moci/lib --jdk "C:/Program Files/Java/jdk-17"
```

`--lib` 需要下列 Starsector 0.98a、LazyLib 和 MagicLib 文件。

```text
starfarer.api.jar    starfarer_obf.jar    fs.common_obf.jar    fs.sound_obf.jar
lwjgl.jar            lwjgl_util.jar       log4j-1.2.9.jar      json.jar
LazyLib.jar          MagicLib.jar
```

## 如何核对结果

脚本打印受测 JAR 的绝对路径和 SHA-256。测试进程会检查炮塔、碰撞、整备及出舱类的实际加载路径。运行结束后脚本再次核对哈希。以退出码 0 为通过，缺少依赖、断言失败、类来源异常或运行期间 JAR 变化都会返回非零退出码。

临时目录用于编译和运行，结束后自动清理。类路径逐项列出依赖，无需 Moci 本体 JAR、任何项目的 `target/classes`、生产源码、BoxUtil 或贴膜盾。载入 Starsector 的混淆类 `BasicShipAI` 时，测试进程使用 `-Xverify:none`。JDK 17 会提示该选项已弃用。只使用可信的本地 JAR。

## 覆盖范围

导航预览另测射界端点、2.2 秒缩放呼吸、挂点跟随、取消清理和整备引导灯。整备预览不应占用泊位。

| 组别 | 断言 | 核验内容 |
|---|---:|---|
| 基线 · 身份和档位 | 10 | 新旧机体身份、高级机体排除、查询无副作用、四个档位、B/Z 默认键值 |
| 基线 · 低主动和释放 | 13 | 需要整备却无母舰时选槽和持续接近、起降让位、释放后复用、射程加成清除、接近及停靠后母舰重新可用 |
| 基线 · 槽位指示 | 5 | 原生图层、暂停、固定位置、卡扣收拢、固定方向、白色确认、描边与加法发光和 0.25 秒消退 |
| 玩家接管 | 6 | 接近途中关闭自动驾驶，分别保留和取消友舰目标，检查槽位释放及手操保持 |
| 接近阶段 AI 交接 | 4 | 正常归还一次、外部 AI 接管、船插回调先于停靠监听器时玩家抢接 |
| 整备出舱 | 8 | 真实着陆预约、维修锁、玩家接管后出舱、原生起飞标记尚未生效时对其他 AI 的保护、收尾和再次停靠 |
| 初次弹射 | 3 | 真实甲板预约、弹射期间拒绝炮塔接管、释放后可再次停靠 |
| 低主动边界 | 7 | 受损部署 50% 和正常部署 70% 阈值、唯一甲板被其他机体占用后再开放、弹药全空 |
| 受损宿主 | 2 | 受损后保留禁止停靠标签 |
| 导航预览 | 9 | 真实射界、卡扣与引导灯的缩放和发光、预览不占位 |
| 整备泊位 | 8 | 双泊位连续预览、移动和转向、被抢占后重选、接管落在预览位置 |

炮塔套件通过时显示 `75 checks (28 baseline + 47 extra)`。脚本使用 1.4 秒的模拟步长跨过随机搜索间隔，避免因查询缓存尚未过期造成误判。

随后在独立 JVM 中运行 `TransformRegression.java`。它使用同一套模拟舰船，调用真实的提供方加载器和战斗插件，检查三模式切换、错误配置、属性权重、武器禁射、回调、AI 替换、玩家控制、过载、起降、整备、炮塔、核心挂载和离场清理。挂载状态由测试设置，核心的弹出与回收由独立合体测试覆盖。

## 模拟边界

`TurretFixture.java` 模拟战斗引擎、舰船、输入状态和精灵，`TurretRegression.java` 调用受测 JAR 的监听器、整备会话和起飞预约。测试直接调用 `dock()` 模拟抵达。出舱测试在获得泊位后调用 `enterRepair()`、`beginLaunch()` 和 `finishLaunch()` 推进阶段。

引擎的接近 AI 构造器要求具体的 `Ship` 实例。测试用 `MethodHandles` 在临时监听器实例上设置 `originalAI` 和 `installedAI`，模拟已安装接近 AI 的状态。接管、释放和归还由 JAR 执行。若构建版本缺少这两个字段，测试会明确报错，需核对 JAR 版本和测试夹具。

实际 AI 构造与引擎包装、飞行路径、键盘事件、Luna 自定义键、真实动画和画面仍需游戏内验收。离线检查只读取模拟精灵的绘制参数。
