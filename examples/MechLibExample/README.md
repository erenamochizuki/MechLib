# MechLib 1.4.2 简易接入示例

在 [registration.json](data/config/example/registration.json) 中，`squadAllowedHullSizes` 和 `fighterCollisionAllowedHullSizes` 分别配置自定义僚机与机动兵器战机碰撞的舰级。示例显式使用默认值 `["FRIGATE"]`。若要增加驱逐舰，可将对应列表改为 `["FRIGATE", "DESTROYER"]`。

本包演示联队授权和双僚机。主包的 `docs/AuraExample.java` 另附可直接编译的船插示例，演示范围光环、全场名单和即时查询。RX-78-2 机甲试验场已包含在 MechLib 主包内，单独试驾无需安装本示例。

本示例的接入模板采用 PolyForm Noncommercial License 1.0.0 + NO CLAUDE Exclusion（保留非商业限制，并叠加 NO CLAUDE 排除与 TDM 退出条款）。分发模板时请同时保留完整的 `LICENSE` 和 `NOTICE.md`。源码仓库的许可及署名在 MechLib 根目录，示例发布包的对应文件在本说明旁。

非商业 Mod 可直接引用玩家已安装的 MechLib 贴图。把原图或改图放进自己的 Mod 前，须先取得 Moci 明确的书面同意。美术资源禁止商用，详见 `ASSET-LICENSE.md`。

这是单独安装的开发样例。将 `MechLibExample` 作为独立 Mod 放在 `MechLib` 旁边，仅在测试档启用。

1. 在任一航母的可编辑机库中同时安装利爪和其他未授权联队。两者都能改装战术插件，利爪还可以更换可编辑槽中的武器。授权来自 `data/config/example/registration.json`。
2. 示例基于游戏已有的 `lasher` 创建独立皮肤 `mechlib_example_leader`。在测试任务或支持直接部署装配的工具中使用 `mechlib_example_leader_Test`。例子没有向玩家舰队发船，也不改变势力和市场。它会根据小队表部署两架僚机。
3. 该机体使用通用身份、队长机、作战小队和炮塔模式。部署友军航母测试整备，部署带空置大型炮塔槽的友军测试停靠。示例的结构返航线为 65%。
4. 复制模板时替换示例 mod ID、路径、舰体和装配 ID，删除不需要的功能声明。本例直接引用游戏已有资源。
