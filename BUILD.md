# 从源码构建 / Building from source

使用 Windows、PowerShell 7、Python 3.9+ 和 Gradle 9.9.1。建议使用较短的本地路径，过长的 Gradle 缓存路径可能超过 Windows 工具限制。

## 准备 / Setup

1. 安装 [Gradle](https://gradle.org/releases/)。把解压后的目录放在 `_multiver/gradle-9.9.1`，或将环境变量 `ACG_GRADLE_HOME` 指向包含 `bin/gradle.bat` 的目录。
2. 用 `JAVA_HOME` 指向 JDK 21。构建 26 系列时还需要 JDK 25，放在 `_multiver/jdk25` 或设置 `JAVA25_HOME`。
3. 从 [Fabric Carpet 上游](https://github.com/gnembon/fabric-carpet/releases)取得目标版本对应的运行时 JAR，按下表命名并放进 `_multiver/libs/`。只需准备本次目标所用的文件。[依赖指纹](CARPET-SHA256.txt)记录验证基线，同名文件可能来自不同构建。不要拿源码包代替运行包。
4. 本地安装过 Minecraft Java 1.21.11 的客户端后，确认游戏资源目录含 `indexes/29.json` 和 `objects/`。所有版本共用这份中文索引。以下示例使用默认资源目录，其他启动器请换成自己的 assets 路径。

```powershell
python tools/prepare_names.py "$env:APPDATA\.minecraft\assets"
./_multiver/build-all.ps1 -Versions 1.21.11
```

多版本示例（需备齐依赖）

```powershell
./_multiver/build-all.ps1 -Versions '1.21,1.21.11,26.4'
```

首次构建需要联网下载 Gradle 插件、Fabric 与游戏依赖。已有完整项目缓存时，可添加 `-Offline`。构建脚本会重建带有 `.acg-work` 标记的 `_multiver/<版本>/` 临时目录。不要往里面放个人文件。结果在 `release/<版本>/`，同名旧包可能来自上次成功构建，以本次命令输出的 OK 和退出码为准。

**请使用上面的脚本。** 它会选择源码树、适配版本接口、注入中文表、生成资源声明并核对 JAR。根目录的 Gradle 文件是模板。构建不会启动游戏或服务器。

## English quick start

On Windows, use PowerShell 7, Python 3.9+, Gradle 9.9.1 (`ACG_GRADLE_HOME`), JDK 21 (`JAVA_HOME`) and JDK 25 (`JAVA25_HOME` for 26.x). Put the runtime Carpet JAR listed below in `_multiver/libs/`. Run the commands above from the repository root, passing the assets directory of a local 1.21.11 installation. The Python helper reads index 29 and generates a local Chinese lookup table. All targets share that input.

Use the PowerShell driver, which prepares a disposable version directory, checks the resulting JAR and writes it to `release/<version>/`. Keep personal files out of the generated directories. The first build needs network access. Use `-Offline` only with a populated project cache. Check the exit code and result lines, as earlier JARs may still exist.

## Versions

| Minecraft | Java | Source | Carpet JAR | Fabric API (build) |
| --- | --- | --- | --- | --- |
| 1.21 | 21 | `src-1_21_old` | `carpet-1.4.147.jar` | 0.102.0+1.21 |
| 1.21.1 | 21 | `src-1_21_old` | `carpet-1.4.147.jar` | 0.116.18+1.21.1 |
| 1.21.2 | 21 | `src-1_21_old` | `carpet-1.4.158.jar` | 0.106.1+1.21.2 |
| 1.21.3 | 21 | `src-1_21_old` | `carpet-1.4.158.jar` | 0.114.1+1.21.3 |
| 1.21.4 | 21 | `src-1_21_old` | `carpet-1.4.161.jar` | 0.119.4+1.21.4 |
| 1.21.5 | 21 | `src-1_21_b5` | `carpet-1.4.169.jar` | 0.128.2+1.21.5 |
| 1.21.6 | 21 | `src-1_21_b` | `carpet-1.4.176.jar` | 0.128.2+1.21.6 |
| 1.21.7 | 21 | `src-1_21_b` | `carpet-1.4.177.jar` | 0.129.0+1.21.7 |
| 1.21.8 | 21 | `src-1_21_b` | `carpet-1.4.177.jar` | 0.136.1+1.21.8 |
| 1.21.9 | 21 | `src-1_21_c` | `carpet-1.4.185.jar` | 0.134.1+1.21.9 |
| 1.21.10 | 21 | `src-1_21_c` | `carpet-1.4.188.jar` | 0.138.4+1.21.10 |
| 1.21.11 | 21 | `src` | `fabric-carpet-1.4.194.jar` | 0.141.6+1.21.11 |
| 26.1 | 25 | `src-26_1` | `carpet-26.1.jar` | 0.145.1+26.1 |
| 26.1.1 | 25 | `src-26_1` | `carpet-26.1.jar` | 0.145.4+26.1.1 |
| 26.1.2 | 25 | `src-26_1` | `carpet-26.1.jar` | 0.155.3+26.1.2 |
| 26.2 | 25 | `src-26_2` | `carpet-26.2.jar` | 0.161.0+26.2 |
| 26.3 | 25 | `src-26` | `fabric-carpet-26.3.jar` | 0.166.2+26.3 |
| 26.4 | 25 | `src-26_4` | `fabric-carpet-26.4.jar` | 0.169.2+26.4 |
