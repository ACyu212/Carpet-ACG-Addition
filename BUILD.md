# 从源码构建 / Building from source

使用 Windows、PowerShell 7 和 Gradle 9.9.1。建议使用较短的本地路径，过长的 Gradle 缓存路径可能超过 Windows 工具限制。

## 准备 / Setup

1. 安装 [Gradle](https://gradle.org/releases/)。把解压后的目录放在 `_multiver/gradle-9.9.1`，或将环境变量 `ACG_GRADLE_HOME` 指向包含 `bin/gradle.bat` 的目录。
2. 用 `JAVA_HOME` 指向 JDK 21。构建 26 系列时还需要 JDK 25，放在 `_multiver/jdk25` 或设置 `JAVA25_HOME`。
3. 点击[版本表](#versions)里的 Carpet 文件名，下载对应的公开运行包，按表中名称放进 `_multiver/libs/`。脚本按 [SHA-256 清单](CARPET-SHA256.txt)核对字节。校验失败时先检查是否选错了游戏版本或下载了源码包。
4. 1.21.11 选用 [Carpet 1.4.194+v251223](https://modrinth.com/mod/carpet/version/HzPcczDK)。请将下载的 `fabric-carpet-1.21.11-1.4.194+v251223.jar` 改名为 `fabric-carpet-1.4.194.jar`。此前的本地定制包不用于公开构建。
5. 在仓库根目录运行以下命令。无需本地游戏资源或中文表生成步骤。

```powershell
./_multiver/build-all.ps1 -Versions 1.21.11
```

多版本示例（需备齐依赖）

```powershell
./_multiver/build-all.ps1 -Versions '1.21,1.21.11,26.4'
```

首次构建需要联网下载 Gradle 插件、Fabric 与游戏依赖。已有完整项目缓存时，可添加 `-Offline`。构建脚本会重建带有 `.acg-work` 标记的 `_multiver/<版本>/` 临时目录。不要往里面放个人文件。结果在 `release/<版本>/`，同名旧包可能来自上次成功构建，以本次命令输出的 OK 和退出码为准。

**请使用上面的脚本。** 它会选择源码树、适配版本接口、生成资源声明并核对 JAR。根目录的 Gradle 文件是模板。构建不会启动游戏或服务器。

表中 Fabric API 版本去掉 `+` 后的游戏版本后缀，就是该构建声明的最低版本。例如 1.21.11 要求 `>=0.141.6`。选择与 Minecraft 匹配的发行包。构建会检查这一声明，并拒绝包含旧中文表的 JAR。

## English quick start

On Windows, use PowerShell 7, Gradle 9.9.1 (`ACG_GRADLE_HOME`), JDK 21 (`JAVA_HOME`) and JDK 25 (`JAVA25_HOME` for 26.x). Download the runtime JAR from the Carpet link in the table. Rename it exactly as shown and place it in `_multiver/libs/`. The script checks its SHA-256 against [the manifest](CARPET-SHA256.txt). For 1.21.11 use public build 1.4.194+v251223. Run the commands above from the repository root. No installed game assets are required. The Fabric API version before the plus sign is the declared minimum for the corresponding target.

Use the PowerShell driver, which prepares a disposable version directory, checks the resulting JAR and writes it to `release/<version>/`. Keep personal files out of the generated directories. The first build needs network access. Use `-Offline` only with a populated project cache. Check the exit code and result lines, as earlier JARs may still exist.

## Versions

| Minecraft | Java | Source | Carpet JAR | Fabric API (build) |
| --- | --- | --- | --- | --- |
| 1.21 | 21 | `src-1_21_old` | [`carpet-1.4.147.jar`](https://modrinth.com/mod/carpet/version/f2mvlGrg) | 0.102.0+1.21 |
| 1.21.1 | 21 | `src-1_21_old` | [`carpet-1.4.147.jar`](https://modrinth.com/mod/carpet/version/f2mvlGrg) | 0.116.18+1.21.1 |
| 1.21.2 | 21 | `src-1_21_old` | [`carpet-1.4.158.jar`](https://modrinth.com/mod/carpet/version/ZF8ufR9V) | 0.106.1+1.21.2 |
| 1.21.3 | 21 | `src-1_21_old` | [`carpet-1.4.158.jar`](https://modrinth.com/mod/carpet/version/ZF8ufR9V) | 0.114.1+1.21.3 |
| 1.21.4 | 21 | `src-1_21_old` | [`carpet-1.4.161.jar`](https://modrinth.com/mod/carpet/version/aVB2lYQQ) | 0.119.4+1.21.4 |
| 1.21.5 | 21 | `src-1_21_b5` | [`carpet-1.4.169.jar`](https://modrinth.com/mod/carpet/version/oXn7up6k) | 0.128.2+1.21.5 |
| 1.21.6 | 21 | `src-1_21_b` | [`carpet-1.4.176.jar`](https://modrinth.com/mod/carpet/version/NXZ9k9lc) | 0.128.2+1.21.6 |
| 1.21.7 | 21 | `src-1_21_b` | [`carpet-1.4.177.jar`](https://modrinth.com/mod/carpet/version/RXcxPvgC) | 0.129.0+1.21.7 |
| 1.21.8 | 21 | `src-1_21_b` | [`carpet-1.4.177.jar`](https://modrinth.com/mod/carpet/version/RXcxPvgC) | 0.136.1+1.21.8 |
| 1.21.9 | 21 | `src-1_21_c` | [`carpet-1.4.185.jar`](https://modrinth.com/mod/carpet/version/jcWK0Ziq) | 0.134.1+1.21.9 |
| 1.21.10 | 21 | `src-1_21_c` | [`carpet-1.4.188.jar`](https://modrinth.com/mod/carpet/version/oiUqSOMA) | 0.138.4+1.21.10 |
| 1.21.11 | 21 | `src` | [`fabric-carpet-1.4.194.jar`](https://modrinth.com/mod/carpet/version/HzPcczDK) | 0.141.6+1.21.11 |
| 26.1 | 25 | `src-26_1` | [`carpet-26.1.jar`](https://modrinth.com/mod/carpet/version/ygtmLbO3) | 0.145.1+26.1 |
| 26.1.1 | 25 | `src-26_1` | [`carpet-26.1.jar`](https://modrinth.com/mod/carpet/version/ygtmLbO3) | 0.145.4+26.1.1 |
| 26.1.2 | 25 | `src-26_1` | [`carpet-26.1.jar`](https://modrinth.com/mod/carpet/version/ygtmLbO3) | 0.155.3+26.1.2 |
| 26.2 | 25 | `src-26_2` | [`carpet-26.2.jar`](https://modrinth.com/mod/carpet/version/bGrLxJ8v) | 0.161.0+26.2 |
| 26.3 | 25 | `src-26` | [`fabric-carpet-26.3.jar`](https://modrinth.com/mod/carpet/version/yt9oDFOj) | 0.166.2+26.3 |
| 26.4 | 25 | `src-26_4` | [`fabric-carpet-26.4.jar`](https://modrinth.com/mod/carpet/version/njLz4gX0) | 0.169.2+26.4 |
