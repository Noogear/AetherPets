# AetherPets

适用于 Paper 与 Folia **1.21.4 - 最新版本（26.x）** 的浮空宠物插件。

## 主要功能

- **丰富外观支持**：支持全部原版生物（含开心恶魂、铜傀儡、假人、嘎枝、鹦鹉螺等版本新生物）、迷你盔甲架装扮、玩家皮肤镜像（以及指定玩家名/皮肤链接）与浮空物品/方块展示实体，支持独立缩放、发光与幼年形态。
- **多样动作与物种绝技**：内置 14 种通用待机/互动/外观/战斗动作，以及 46 种按生物量身定制的专属动画（如悦灵音符起舞、犰狳缩壳翻滚、熊猫啃竹打喷嚏、监守者音波咆哮、河豚膨胀、嘎枝抽搐落叶等）。
- **主人动作智能回应**：宠物会根据主人的行为做出对应反应——主人潜行/骑乘时乖巧休憩、入睡时一起打盹、疾跑/滑翔时加速同行、受伤时惊呼护主、进食时撒娇乞食，甚至还能识别主人的快速点头与摇头。
- **右键互动与宠物换装**：主人右键可抚摸宠物、潜行右键快捷打开宠物菜单；手持头盔/胸甲/护腿/靴子/武器/马铠/狼铠/背带等右键即可为宠物穿戴装备（支持纯外观投影与真实物品消耗两种模式），手持剪刀右键可一键卸下；其他玩家点击时会害羞闪避。
- **可视化菜单与名牌**：提供分页宠物选择菜单（支持开启/隐藏宠物、复活随机切换宠物与头顶名牌管理）。
- **依赖与数据存储**：需搭配 PacketEvents 使用；原生支持 Paper `PlayerProfile` 皮肤镜像、PlaceholderAPI 双向占位符及 CraftEngine/ItemsAdder/Nexo/Oraxen 自定义物品图标；支持 YAML、SQLite、MySQL 与 MariaDB 存储玩家宠物数据。

## 命令与权限

主命令为 `/aetherpets`，别名 `/apets`、`/pets`。

| 命令 | 说明 | 权限 |
| :--- | :--- | :--- |
| `/apets` 或 `/apets menu` | 打开宠物选择菜单 | `aetherpets.use` |
| `/apets set <宠物>` | 切换并召唤指定宠物 | `aetherpets.use` |
| `/apets toggle` / `show` / `hide` | 切换、显示或隐藏当前宠物 | `aetherpets.use` |
| `/apets rename <昵称>` | 设置宠物自定义昵称 | `aetherpets.rename` |
| `/apets nametag <on\|off\|toggle>` | 控制宠物头顶名牌显示与隐藏 | `aetherpets.use` |
| `/apets random <on\|off\|toggle>` | 开关复活后随机切换已解锁宠物 | `aetherpets.random` |
| `/apets equip clear` | 卸下当前宠物的全部自定义穿戴装备 | `aetherpets.use` |
| `/apets action <动作ID\|stop>` | 播放或停止宠物动作（如 `special`） | `aetherpets.use` |
| `/apets action list [生物\|宠物]` | 查看指定生物/宠物的可用动作列表（点击试播） | `aetherpets.use` |
| `/apets action test <生物> [动作\|all]` | 生成临时生物预览并测试指定或全部动作 | `aetherpets.action.test` |
| `/apets action restore` | 退出动作测试预览并恢复原宠物 | `aetherpets.use` |
| `/apets list` | 查看已加载的全部宠物模板 | `aetherpets.list` |
| `/apets info <宠物>` | 查看指定宠物模板详情与专属动作 | `aetherpets.info` |
| `/apets save` | 手动保存待写入的玩家宠物数据 | `aetherpets.save` |
| `/apets reload` | 重载配置文件、消息文本与宠物模板 | `aetherpets.reload` |
| `/apets debug` | 查看插件运行状态面板 | `aetherpets.debug` |

其他权限：`aetherpets.admin`（拥有全部管理权限，默认 `op`）、`aetherpets.pet.<宠物ID>` 或 `aetherpets.pet.*`（解锁指定/全部宠物）。

## 配置文件

首次启动后会在 `plugins/AetherPets/` 生成以下文件：

- `config.yml`：数据库设置、全局默认值、跟随手感与可见距离、右键交互与换装模式、主人动作回应开关、权限缓存策略、PlaceholderAPI 开关、名牌样式及菜单界面配置
- `messages.yml`：插件提示消息与调试面板文本（支持 MiniMessage 格式）
- `pets/`：模块化宠物模板目录（预设 `mobs.yml` 与 `cosmetics.yml`），可自由新增或调整宠物外观、缩放、装备、权限与待机动作

## 构建

```bash
./gradlew :aetherpets-plugin:shadowJar
```

构建产物位于 `aetherpets-plugin/build/libs/AetherPets-<version>.jar`。
