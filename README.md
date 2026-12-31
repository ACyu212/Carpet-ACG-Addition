# Carpet ACG Addition

[English](README_en.md) · [构建指南](BUILD.md) · [反馈与贡献](CONTRIBUTING.md) · [来源与许可](NOTICE.md)

Minecraft Java 版的 Fabric Carpet 附属模组。可以让假人按名单交易，调整假人加载半径，监控世吞排水机，也可以单独开启玻璃秒破。

**1.8.1.3 测试候选版。** 对应 Minecraft 1.21 至 1.21.11、26.1 至 26.1.2、26.2、26.3 和 26.4。各版本单独打包，详见[版本表](BUILD.md#versions)。重要存档先备份，用副本试用。

## 安装

1. 安装匹配游戏版本的 Fabric Loader、Fabric API 和 [Carpet](https://github.com/gnembon/fabric-carpet)。
2. 只把文件名末尾 `-mc<游戏版本>.jar` 完全匹配的一个模组放进 `mods/`。多人游戏由服务端安装，操作交易名单和使用客户端选区补全的玩家也安装同版模组。
3. 用 `/carpet list acg` 检查规则。建议先只给管理员开放命令。

Fabric API 的最低版本见[版本表](BUILD.md#versions)。交易界面从客户端当前资源包读取简体中文名，即使游戏选用其他语言也可搜索中文。找不到中文资源时显示物品 ID，仍可按 ID 搜索。更换资源包后重新打开名单。

## 让假人交易

先开规则，用 `/tradelist` 选中**想从村民手里买到的物品**。名单由当前存档共用。让生存模式假人持有足够的付款物品，面对可交易的村民。以下用已经生成的假人 Alex 举例。

```mcfunction
/carpet listCommands ops
/carpet playerTrade ops
/tradelist
/player Alex tradeitem
/player Alex use once
```

`tradeitem` 处理打开的交易菜单，`use once` 负责交互。连续交易可改用 `use continuous`，用 `/player Alex stop` 停止假人动作。交易产物会丢到地上，先做好收集，背包留出退回付款物的空间。

## 监控世吞

1. 用 `/carpet worldEater true` 启用。开机前执行 `/WorldEater Learn 1 <x1> <y1> <z1> <x2> <y2> <z2> [采样高度]`，两个角点包住两端车站、轰炸机和全部下降空间。编号可取 1～99。
2. 启动机器，等排水机出发，用 `/WorldEater List` 核对识别结果。自动识别失败时，可在末尾指定排水机当前高度再学习。
3. `/WorldEater Faults [页码]` 查看报警，`/WorldEater Help` 查看帮助。这两项向所有玩家开放。`Learn`、`List`、`Clear <编号>` 需要管理权限。检修前先停机并核对现场，报警不能保证覆盖所有故障。

## 规则速查

| 规则 | 默认 | 用途 |
| --- | --- | --- |
| `listCommands` | false | 打开交易名单的权限 |
| `playerTrade` | false | 假人自动交易权限 |
| `fakePlayerLoad` | false | 实验性加载控制。用 `/player Alex load 4` 设置 0～31 的半径，省略数字查询，填 `default` 恢复默认。关闭规则会清除自定义范围 |
| `worldEater` | false | 世吞监控和推送总开关 |
| `worldEaterStuckSeconds` | 60 | 停滞超时秒数，可选 5、10、15、20、30、60、120 |
| `worldEaterQQ` | ops | QQ 命令权限和推送开关。设为 false 仍可使用游戏内警告 |
| `stricterInstantGlassBreaking` | false | 急迫 II 及以上配合效率 V 钻石斧或下界合金斧秒破玻璃和玻璃板 |

加载半径 0 仍会让中心区块运算。移动时前缘可能短暂滞后。假人命令还受 Carpet 自身权限限制。

## 存档与隐私

交易名单、监控数据和可选推送凭据分别写入存档中的 `carpetacg_lists.conf`、`carpetacg_drains.json` 和 `carpetacg-qmsg.json`。启用 QQ 前先看 `/WorldEaterQQ Help`。推送会把报警内容交给外部 Qmsg 服务，可能包括坐标。只允许可信管理员绑定，避免在共享终端输入密钥。命令历史、录屏、配置和日志可能泄露隐私。

**从旧版升级**  已有存档内的绑定继续有效。旧全局文件 `config/carpetacg-qmsg.json` 保留原位，新版不会读取、移动或删除它。只有旧全局绑定时，请在目标存档中重新绑定，并妥善保管或自行清理旧文件。绑定和状态回显只区分私聊或群聊。关闭推送不会删除明文凭据，分享存档或备份前务必检查。

遇到问题请按[反馈指南](CONTRIBUTING.md)提供最小复现。不要直接上传存档、完整日志或绑定命令。

项目许可见 [MIT](LICENSE)。第三方材料的来源与条款见 [NOTICE](NOTICE.md)。
