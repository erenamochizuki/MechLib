# 管理界面离线回归

在 MechLib 根目录运行。需要 Python 3、JDK 17 和 Starsector 的编译依赖。默认使用 0.98a 依赖，可用 `--lib` 选择 0.98.5a 的 `starsector-core`。测试只读现有发布包，在系统临时目录编译测试类、准备数据并分别启动无窗口的测试 JVM。不会运行主插件、启动游戏或写入 JAR、存档和游戏目录。

```powershell
# 独立 UI 和第三方编队目录，无需 MociShipPack 或 Moci 的测试工具
python tests/ui/test_ui.py

# 增加真实 Moci 页签，使用 0.98a 脚本类加载器
python tests/ui/test_ui.py --script-loader --moci

# 只缺一张可选头像表时，对照普通 JVM 与脚本加载器的行为
python tests/ui/test_ui.py --missing-csv
python tests/ui/test_ui.py --script-loader --missing-csv
```

- `--lib` 指向包含 `starfarer.api.jar`、`starfarer_obf.jar`、`fs.common_obf.jar`、`fs.sound_obf.jar`、`lwjgl.jar`、`lwjgl_util.jar`、`log4j-1.2.9.jar`、`json.jar` 的同版依赖目录。默认先找 `lib/`，再找 `../Moci/lib/`。
- `--jar` 默认使用 `jars/MechLib.jar`。文本和配置来自当前 MechLib 工作区。`--moci` 默认读取 `../Moci/MociShipPack`，也可直接传入包含 `jars/` 和 `data/` 的中文发布包目录。
- `--jdk` 指定 JDK 根目录，例如 `--jdk 'C:/Program Files/Java/jdk-17'`。默认使用 `JAVA_HOME` 或 `PATH`。脚本加载模式使用 0.98a 兼容的 JVM 选项，推荐 JDK 17。

## 覆盖范围

每个场景使用新 JVM，避免全局页面注册和文本缓存互相影响。运行器打印所用 JAR 的 SHA-256，若执行期间文件变化会令测试失败。独立场景不加载 Moci JAR。

| 场景 | 检查内容 |
| --- | --- |
| `standalone` | 默认航空页、无军官母舰、动态编队、内嵌编辑、切页、重复注册、扩展输入和异步回退、部分归还失败后重试 |
| `directory` | 仅有第三方编队目录时保留航空首屏，显示编队和帮助页，不出现 AI |
| `moci` | 实际 AI 扩展、文本、类型 CSV 和弹窗布局，空舰队和装有 99 系统的舰船，AI 与编队自绘弹窗的创建 |
| `missing-csv` | 第三方七张表只缺 `Moci_CombatSquad_AI_Portraits.csv`，由设置替身抛出 `FileNotFoundException`，检查是否仍能创建 Intel |

脚本模式在独立进程中给引擎设置提供 `devMode=false`，使用本机 `com.fs.starfarer.loading.scripts.B` 作为模组类加载器的父级。测试先检查该加载器确实拒绝脚本访问 `java.lang.reflect.Proxy`。代理、资源读取与引擎设置替身留在测试宿主中。航空装配服务使用已有测试接口，任何注册写入都会导致失败。

脚本会调用航空编辑器自带的几何自检。管理页另查 560 和 960 像素宽度的页签配色、选中态和宽度，编队编辑区查 560 和 1100 像素两种布局。弹窗检查到 `showCustomVisualDialog` 和自绘面板插件创建为止。实际绘制、鼠标命中、字体、纹理、存读档和完整主插件启动仍需游戏内验证。

## 如何读结果

每个场景应打印 `PASS`。进程退出码非零表示校验失败。测试故意模拟重置中止与已离队的舰船，Moci 的 `missing` 舰船错误日志用于验证回退。1280×720 下弹窗可能打印高度从 704 缩到 688 的警告。

`--missing-csv` 是独立的异常路径回归。如果普通模式通过而脚本模式在 `Moci_CombatSquadConfigLoader.read` 抛出 `SecurityException`，请检查生产类对 `java.io.FileNotFoundException` 的直接引用。测试会保留失败退出码，以便修复后复测。
