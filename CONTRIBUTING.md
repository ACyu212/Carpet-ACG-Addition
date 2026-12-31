# 反馈与贡献 / Contributing

## 遇到问题

先搜索已有 Issue。一个问题开一条，按模板写清以下信息。

1. 游戏版本、ACG 的完整文件名、Carpet、Fabric Loader、Fabric API、Java 版本。说明单人或服务端，哪些客户端装了 ACG。
2. 在测试世界中能重现的最少步骤。写明规则值、命令顺序、预期、实际结果和复现次数。
3. 交易问题请区分 `use once` 和 `use continuous`，说明付款物品、名单、村民是否补货、其他玩家能否立即交易。加载问题注明半径、游戏模式和移动方式。世吞问题注明机器类型、行进阶段、停机位置和游戏刻。
4. 只贴必要的报错片段。删掉真实玩家名、服务器地址、坐标、群号、密钥及含密钥的 URL。不要上传原始存档、命令历史、完整日志或绑定截图。

涉及凭据泄露或可能破坏存档的问题见 [SECURITY.md](SECURITY.md)。

## 提交改动

从[版本表](BUILD.md#versions)确认目标源码树。共用源码树的版本会一起受影响。请说明改动原因、覆盖的游戏版本、构建结果、实际测试和未验证项。不要提交第三方 JAR、生成的语言表、启动器文件或构建缓存。引入外部材料时附来源和许可。仅在隔离的测试世界验证。

## English

Search existing issues first. Report one problem at a time with exact versions, installation sides, relevant rules, minimal steps, expected and observed behavior, and frequency. For trading, compare one interaction against continuous use and say whether another player can trade immediately. Redact identifying details and credentials. See [security guidance](SECURITY.md).

For a pull request, identify the shared source tree and affected versions. Describe your change, builds, tests and unknowns. Include provenance for external material. Keep generated resources, JARs and local data out of commits.
