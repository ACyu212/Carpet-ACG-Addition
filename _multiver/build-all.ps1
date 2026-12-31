param(
    [Parameter(Mandatory=$true)][string[]]$Versions,
    [switch]$Offline
)

# ---------------------------------------------------------------------------
# Multi-version build driver for Carpet ACG Addition.
#
# Fix set (C1..C11, D1):
#   C1  exclusive lock per version; a work dir that cannot be removed
#       aborts that version instead of being ignored
#   C2  the source tree is copied only into a non-existing target, then the
#       copied java file count is verified
#   C3  success = packaged code file count + exact declared minecraft version +
#       file size inside a sane range (all three, else the version fails)
#   C4  per-version try/catch, every failure is recorded, the run exits non-zero
#   C5  the release jar is written to a temp file and then renamed; a failed
#       build leaves earlier artifacts intact
#   C6  JAVA_HOME / GRADLE_USER_HOME / PATH are reset to the captured baseline
#       before every version and restored afterwards
#   C7  the snapshot loom plugin version is pinned to a concrete version in the
#       generated build.gradle copy
#   C8  fabric.mod.json declares the exact minecraft version (no range)
#   C9  one broken version never stops the remaining versions
#   C10 the mixin compatibilityLevel follows the bytecode level supported by Mixin;
#       class file versions are checked independently
#   C11 mod version / archive base name come from the root gradle.properties
#   D1  gradle output is redirected by cmd.exe (no PowerShell error-record
#       wrapping) and the failure summary picks real compiler error lines
# ---------------------------------------------------------------------------

$ErrorActionPreference = "Stop"

$Mv   = $PSScriptRoot
$Root = Split-Path -Parent $Mv
$enc  = New-Object System.Text.UTF8Encoding($false)

# --- fixed expectations -----------------------------------------------------
# java files per source tree == top level classes per jar.
# 1.21～1.21.10 额外需要 CameraPickInvoker，所以期望值放在 $MAP 的
# expect 字段里按版本给；这里只是缺省值。
$EXPECT_JAVA_FILES = 38
$MIN_JAR_KB        = 64      # below this the jar is truncated / empty
$MAX_JAR_KB        = 1024    # above this dependencies got bundled by accident
$LOCK_WAIT_SEC     = 120
$PIN_LOOM_OLD      = "1.16.3"   # resolved from fabric-loom.gradle.plugin:1.16-SNAPSHOT
$PIN_LOOM_NEW      = "1.19.4"   # resolved from net.fabricmc.fabric-loom.gradle.plugin:1.19-SNAPSHOT
# 26.4 起 lwjgl 的版本号变成 "3.4.3-mojang" 这种带后缀的格式，1.19.4 解析不了，
# 会报 NumberFormatException: For input string: "3-mojang"。1.19.7 实测可过。
# 只有需要更高 loom 的版本才在 $MAP 里写 loom 字段，其余继续用 $PIN_LOOM_NEW。
$PIN_LOOM_264      = "1.19.7"
$CLS_MAJOR_JAVA21  = 65
$CLS_MAJOR_JAVA25  = 69

$MAP = @{
    "1.21"    = @{ api="0.102.0+1.21";    carpet="carpet-1.4.147.jar"; src="src-1_21_old"; expect=60 }
    "1.21.1"  = @{ api="0.116.18+1.21.1"; carpet="carpet-1.4.147.jar"; src="src-1_21_old"; expect=60 }
    "1.21.2"  = @{ api="0.106.1+1.21.2";  carpet="carpet-1.4.158.jar"; src="src-1_21_old"; expect=60 }
    "1.21.3"  = @{ api="0.114.1+1.21.3";  carpet="carpet-1.4.158.jar"; src="src-1_21_old"; expect=60 }
    "1.21.4"  = @{ api="0.119.4+1.21.4";  carpet="carpet-1.4.161.jar"; src="src-1_21_old"; expect=60 }
    "1.21.5"  = @{ api="0.128.2+1.21.5";  carpet="carpet-1.4.169.jar"; src="src-1_21_b5"; expect=60 }
    "1.21.6"  = @{ api="0.128.2+1.21.6";  carpet="carpet-1.4.176.jar"; src="src-1_21_b"; expect=60 }
    "1.21.7"  = @{ api="0.129.0+1.21.7";  carpet="carpet-1.4.177.jar"; src="src-1_21_b"; expect=60 }
    "1.21.8"  = @{ api="0.136.1+1.21.8";  carpet="carpet-1.4.177.jar"; src="src-1_21_b"; expect=60 }
    "1.21.9"  = @{ api="0.134.1+1.21.9";  carpet="carpet-1.4.185.jar"; src="src-1_21_c"; expect=60 }
    "1.21.10" = @{ api="0.138.4+1.21.10"; carpet="carpet-1.4.188.jar"; src="src-1_21_c"; expect=60 }
    "1.21.11" = @{ api="0.141.6+1.21.11"; carpet="fabric-carpet-1.4.194.jar"; src="src"; expect=59 }
    "26.1"    = @{ api="0.145.1+26.1";    carpet="carpet-26.1.jar";     src="src-26_1"; jdk25=$true; expect=59 }
    "26.1.1"  = @{ api="0.145.4+26.1.1";  carpet="carpet-26.1.jar";     src="src-26_1"; jdk25=$true; expect=59 }
    "26.1.2"  = @{ api="0.155.3+26.1.2";  carpet="carpet-26.1.jar";     src="src-26_1"; jdk25=$true; expect=59 }
    "26.2"    = @{ api="0.161.0+26.2";    carpet="carpet-26.2.jar";     src="src-26_2"; jdk25=$true; expect=59 }
    "26.3"    = @{ api="0.166.2+26.3";    carpet="fabric-carpet-26.3.jar"; src="src-26"; jdk25=$true; expect=59 }
    "26.4"    = @{ api="0.169.2+26.4";    carpet="fabric-carpet-26.4.jar"; src="src-26_4"; jdk25=$true; loom=$PIN_LOOM_264; expect=59 }
}

# --- C11: project version comes from the root gradle.properties -------------
function Get-PropValue([string]$file, [string]$key) {
    if (-not (Test-Path -LiteralPath $file)) { throw ("missing property file: " + $file) }
    foreach ($line in [System.IO.File]::ReadAllLines($file)) {
        $t = $line.Trim()
        if ($t.Length -eq 0) { continue }
        if ($t.StartsWith("#")) { continue }
        $i = $t.IndexOf("=")
        if ($i -lt 1) { continue }
        if ($t.Substring(0, $i).Trim() -eq $key) { return $t.Substring($i + 1).Trim() }
    }
    return $null
}

$RootProps   = Join-Path $Root "gradle.properties"
$ModVersion  = Get-PropValue $RootProps "mod_version"
$ArchiveBase = Get-PropValue $RootProps "archives_base_name"
if (-not $ModVersion)  { throw ("mod_version not found in " + $RootProps) }
if (-not $ArchiveBase) { throw ("archives_base_name not found in " + $RootProps) }
$CoreJarName = $ArchiveBase + "-" + $ModVersion + ".jar"

# --- C6: environment baseline ----------------------------------------------
$BaseEnv = @{
    JavaHome        = $env:JAVA_HOME
    GradleUserHome  = $env:GRADLE_USER_HOME
    Path            = $env:Path
}

function Reset-BuildEnv {
    if ($BaseEnv.JavaHome) { $env:JAVA_HOME = $BaseEnv.JavaHome }
    else { Remove-Item Env:JAVA_HOME -ErrorAction SilentlyContinue }
    if ($BaseEnv.GradleUserHome) { $env:GRADLE_USER_HOME = $BaseEnv.GradleUserHome }
    else { Remove-Item Env:GRADLE_USER_HOME -ErrorAction SilentlyContinue }
    $env:Path = $BaseEnv.Path
}

function Set-VersionEnv([bool]$is26) {
    Reset-BuildEnv
    $env:GRADLE_USER_HOME = Join-Path $Mv ".gradle_cache"
    if ($is26) {
        $jdk = if ($env:JAVA25_HOME) { $env:JAVA25_HOME } else { Join-Path $Mv "jdk25" }
        if (-not (Test-Path -LiteralPath $jdk)) { throw ("jdk25 not found: " + $jdk) }
        $env:JAVA_HOME = $jdk
        $env:Path = $jdk + "\bin;" + $env:Path
    }
}

# --- C1: exclusive lock -----------------------------------------------------
$script:LockNote = ""

function Enter-BuildLock {
    param([string]$LockName = "global")
    # 每版本一把锁：同版本禁止并发（会互删工作目录），不同版本可并行（目录物理隔离）
    $lockPath = Join-Path $Mv (".build-" + $LockName + ".lock")
    $deadline = (Get-Date).AddSeconds($LOCK_WAIT_SEC)
    $waited   = $false
    while ($true) {
        try {
            $fs = [System.IO.File]::Open($lockPath, [System.IO.FileMode]::OpenOrCreate, [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::Read)
            $note = "pid=" + $PID + " host=" + $env:COMPUTERNAME + " start=" + (Get-Date).ToString("yyyy-MM-dd HH:mm:ss")
            $bytes = [System.Text.Encoding]::ASCII.GetBytes($note)
            $fs.SetLength(0)
            $fs.Write($bytes, 0, $bytes.Length)
            $fs.Flush()
            if ($waited) { $script:LockNote = "--- LOCK acquired after waiting for the other instance" }
            return $fs
        } catch [System.IO.IOException] {
            if ((Get-Date) -gt $deadline) {
                throw ("another build-all.ps1 instance is still running (lock busy: " + $lockPath + ", waited " + $LOCK_WAIT_SEC + "s) - aborting")
            }
            if (-not $waited) {
                $script:LockNote = "--- LOCK busy: another instance is running, waiting up to " + $LOCK_WAIT_SEC + "s"
                $waited = $true
            }
            Start-Sleep -Seconds 2
        }
    }
}

function Exit-BuildLock($fs, [string]$LockName = "global") {
    # Only the owner may delete the lock file: if this run never got the handle
    # (waited out and aborted) the file belongs to the other instance.
    if (-not $fs) { return }
    try { $fs.Dispose() } catch { }
    try { Remove-Item -LiteralPath (Join-Path $Mv (".build-" + $LockName + ".lock")) -Force -ErrorAction SilentlyContinue } catch { }
}

# --- helpers ----------------------------------------------------------------
function Write-Result([string]$ver, [string]$state, [string]$detail) {
    if ($null -eq $detail) { $detail = "" }
    $detail = ($detail -replace "[\r\n]+", " ").Trim()
    if ($detail.Length -gt 400) { $detail = $detail.Substring(0, 400) }
    Write-Output ("RESULT|" + $ver + "|" + $state + "|" + $detail)
}

# D1: scan the plain gradle log for real compiler / resolution errors.
function Get-BuildErrorLines([string]$logPath) {
    if (-not (Test-Path -LiteralPath $logPath)) { return "build.log missing" }
    $lines = @(Get-Content -LiteralPath $logPath -ErrorAction SilentlyContinue)
    $hits = @($lines | Where-Object { $_ -match "error:|What went wrong|Execution failed for task|Could not resolve|^FAILURE:" } |
                        Where-Object { $_.Trim().Length -gt 0 } |
                        ForEach-Object { $_.Trim() } |
                        Select-Object -First 5)
    if ($hits.Count -eq 0) {
        $tail = @($lines | Where-Object { $_.Trim().Length -gt 0 } | Select-Object -Last 3 | ForEach-Object { $_.Trim() })
        if ($tail.Count -gt 0) { return ("(no error line) " + ($tail -join " ; ")) }
        return "(empty build log)"
    }
    return ($hits -join " ; ")
}

# Read facts out of a built jar without launching any build tool.
function Get-JarFacts([string]$jarPath) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem | Out-Null
    try {
        $zip = [System.IO.Compression.ZipFile]::OpenRead($jarPath)
    } catch {
        return @{ Readable = $false; Reason = "jar cannot be opened: " + $_.Exception.Message }
    }
    try {
        $classes = @($zip.Entries | Where-Object { $_.FullName -like "*.class" })
        $top     = @($classes | Where-Object { -not $_.FullName.Contains('$') })
        $major = -1
        if ($classes.Count -gt 0) {
            $st = $classes[0].Open()
            try {
                $buf = New-Object byte[] 8
                $n = $st.Read($buf, 0, 8)
                if ($n -ge 8) { $major = ([int]$buf[6] * 256) + [int]$buf[7] }
            } finally { $st.Dispose() }
        }
        $fabricJson = ""
        $fe = $zip.GetEntry("fabric.mod.json")
        if ($fe) {
            $rd = New-Object System.IO.StreamReader($fe.Open())
            try { $fabricJson = $rd.ReadToEnd() } finally { $rd.Dispose() }
        }
        $mixinsJson = ""
        $me = @($zip.Entries | Where-Object { $_.FullName -like "*.mixins.json" })
        if ($me.Count -gt 0) {
            $rd2 = New-Object System.IO.StreamReader($me[0].Open())
            try { $mixinsJson = $rd2.ReadToEnd() } finally { $rd2.Dispose() }
        }
        return @{
            Readable   = $true
            Reason     = ""
            ClassTotal = $classes.Count
            ClassTop   = $top.Count
            Major      = $major
            FabricJson = $fabricJson
            BundledNames = ($null -ne $zip.GetEntry("assets/carpetacg/itemnames/zh_cn.json"))
            MixinsJson = $mixinsJson
        }
    } finally { $zip.Dispose() }
}

# C3 + C10: returns the list of problems; an empty list means the package is good.
function Test-JarPackage([string]$jarPath, [string]$ver, [bool]$is26, [int]$expectFiles) {
    $problems = New-Object System.Collections.ArrayList
    if (-not (Test-Path -LiteralPath $jarPath)) {
        [void]$problems.Add("jar was not produced: " + $jarPath)
        return $problems.ToArray()
    }

    $facts = Get-JarFacts $jarPath
    if (-not $facts.Readable) {
        [void]$problems.Add($facts.Reason)
        return $problems.ToArray()
    }

    # condition 1: packaged code file count
    if ($facts.ClassTop -ne $expectFiles) {
        [void]$problems.Add("code files " + $facts.ClassTop + " != " + $expectFiles + " (classes total " + $facts.ClassTotal + ")")
    }

    # condition 2: declared minecraft version must equal this build version
    $declared = ""
    $m = [regex]::Match($facts.FabricJson, '"minecraft"\s*:\s*"([^"]*)"')
    if ($m.Success) { $declared = $m.Groups[1].Value }
    if ($declared -ne $ver) {
        [void]$problems.Add("fabric.mod.json minecraft '" + $declared + "' != '" + $ver + "'")
    }

    $apiFloor = ">=" + $MAP[$ver].api.Split('+')[0]
    $metadata = $facts.FabricJson | ConvertFrom-Json -AsHashtable
    if ($metadata.depends.'fabric-api' -ne $apiFloor) {
        [void]$problems.Add("fabric-api requirement differs from $apiFloor")
    }
    if ($facts.BundledNames) { [void]$problems.Add("unexpected bundled Chinese item index") }

    # condition 3: file size inside the sane range
    $kb = [math]::Round((Get-Item -LiteralPath $jarPath).Length / 1KB)
    if ($kb -lt $MIN_JAR_KB -or $kb -gt $MAX_JAR_KB) {
        [void]$problems.Add("jar size " + $kb + "KB outside [" + $MIN_JAR_KB + ".." + $MAX_JAR_KB + "]KB")
    }

    # C10: code level and mixin compatibility level must agree
    $wantMajor  = $CLS_MAJOR_JAVA21
    $wantCompat = "JAVA_21"
    if ($is26) { $wantMajor = $CLS_MAJOR_JAVA25 }   # 字节码跟随 MC 版本；兼容声明不跟着涨（框架只支持到 JAVA_22）
    if ($facts.Major -ne $wantMajor) {
        [void]$problems.Add("bytecode major " + $facts.Major + " != " + $wantMajor)
    }
    $cm = [regex]::Match($facts.MixinsJson, '"compatibilityLevel"\s*:\s*"([^"]*)"')
    $gotCompat = ""
    if ($cm.Success) { $gotCompat = $cm.Groups[1].Value }
    if ($gotCompat -ne $wantCompat) {
        [void]$problems.Add("mixin compatibilityLevel '" + $gotCompat + "' != '" + $wantCompat + "'")
    }

    return $problems.ToArray()
}

# C5: copy to a temp file first, then rename onto the final name.
function Publish-Jar([string]$jarPath, [string]$targetPath) {
    if (-not (Test-Path -LiteralPath $jarPath)) { throw ("publish source missing: " + $jarPath) }
    $tmp = $targetPath + ".tmp"
    if (Test-Path -LiteralPath $tmp) { Remove-Item -LiteralPath $tmp -Force }
    Copy-Item -LiteralPath $jarPath -Destination $tmp -Force
    $srcLen = (Get-Item -LiteralPath $jarPath).Length
    $tmpLen = (Get-Item -LiteralPath $tmp).Length
    if ($srcLen -ne $tmpLen) {
        Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue
        throw ("temp copy size mismatch: " + $tmpLen + " != " + $srcLen)
    }
    $hasOverwrite = $false
    foreach ($mi in [System.IO.File].GetMethods()) {
        if ($mi.Name -eq "Move" -and $mi.GetParameters().Count -eq 3) { $hasOverwrite = $true; break }
    }
    if ($hasOverwrite) {
        [System.IO.File]::Move($tmp, $targetPath, $true)
    } else {
        if (Test-Path -LiteralPath $targetPath) { Remove-Item -LiteralPath $targetPath -Force }
        [System.IO.File]::Move($tmp, $targetPath)
    }
    if (-not (Test-Path -LiteralPath $targetPath)) { throw ("publish failed, target missing: " + $targetPath) }
    if ((Get-Item -LiteralPath $targetPath).Length -ne $srcLen) { throw ("publish size mismatch: " + $targetPath) }
}

function Get-ReleaseDir([string]$ver) {
    # 产物按 MC 版本归档到 release\<MC版本>\,例如 release\1.21.11\
    return Join-Path (Join-Path $Root "release") $ver
}

function Build-One([string]$ver) {
    $cfg = $MAP[$ver]
    if (-not $cfg) { throw ("no mapping for version " + $ver) }

    $carpetSrc = Join-Path $Mv ("libs\" + $cfg.carpet)
    if (!(Test-Path -LiteralPath $carpetSrc -PathType Leaf)) {
        $carpetSrc = Join-Path $Root ("libs\" + $cfg.carpet)
    }
    $fingerprints = Get-Content -LiteralPath (Join-Path $Root "CARPET-SHA256.txt")
    $expected = @($fingerprints | Where-Object { $_ -match ('^[a-f0-9]{64}  ' + [regex]::Escape($cfg.carpet) + '$') })
    if ($expected.Count -ne 1) { throw ("Missing or duplicate Carpet fingerprint: " + $cfg.carpet) }
    if (!(Test-Path -LiteralPath $carpetSrc -PathType Leaf)) { throw ("Missing Carpet runtime: " + $cfg.carpet) }
    if ((Get-FileHash -Algorithm SHA256 -LiteralPath $carpetSrc).Hash -ne $expected[0].Substring(0, 64)) {
        throw ("Carpet SHA-256 mismatch for " + $cfg.carpet + ". See BUILD.md for the public runtime.")
    }

    $is26 = $false
    if ($cfg.ContainsKey("jdk25") -and $cfg.jdk25) { $is26 = $true }

    # 该版本期望的源文件数 / jar 内顶级 class 数；没写的版本用全局缺省值
    $expectFiles = $EXPECT_JAVA_FILES
    if ($cfg.ContainsKey("expect") -and $cfg.expect) { $expectFiles = [int]$cfg.expect }

    $dir       = Join-Path $Mv $ver
    $release   = Get-ReleaseDir $ver
    $targetJar = Join-Path $release ($ArchiveBase + "-" + $ModVersion + "-mc" + $ver + ".jar")

    # C1: wipe the work dir and stop this version if the wipe does not work
    if (Test-Path -LiteralPath $dir) {
        $existing = Get-Item -LiteralPath $dir -Force
        if (($existing.Attributes -band [IO.FileAttributes]::ReparsePoint) -or
            !(Test-Path -LiteralPath (Join-Path $dir ".acg-work") -PathType Leaf)) {
            throw "Not a generated work directory: $dir"
        }
        try {
            Remove-Item -LiteralPath $dir -Recurse -Force -ErrorAction Stop
        } catch {
            throw ("cannot remove work dir " + $dir + ": " + $_.Exception.Message)
        }
        if (Test-Path -LiteralPath $dir) {
            throw ("work dir still exists after Remove-Item: " + $dir)
        }
    }
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    New-Item -ItemType File -Path (Join-Path $dir ".acg-work") | Out-Null
    New-Item -ItemType Directory -Force -Path (Join-Path $dir "libs") | Out-Null

    foreach ($notice in @("LICENSE","NOTICE.md","LICENSES")) {
        Copy-Item -LiteralPath (Join-Path $Root $notice) -Destination $dir -Recurse
    }
    # C2: copy the source tree into a target that must not exist yet
    $srcDir = Join-Path $Root $cfg.src
    $dstDir = Join-Path $dir "src"
    if (-not (Test-Path -LiteralPath $srcDir)) { throw ("source tree not found: " + $srcDir) }
    if (Test-Path -LiteralPath $dstDir) { throw ("copy target already exists (would nest another folder): " + $dstDir) }
    Copy-Item -LiteralPath $srcDir -Destination $dstDir -Recurse -Force -ErrorAction Stop
    $copied = (Get-ChildItem -LiteralPath $dstDir -Recurse -Filter *.java -File -ErrorAction Stop | Measure-Object).Count
    if ($copied -ne $expectFiles) {
        throw ("copied " + $copied + " java files, expected " + $expectFiles + " (" + $srcDir + " -> " + $dstDir + ")")
    }
    if (-not (Test-Path -LiteralPath (Join-Path $dstDir "main\java"))) {
        throw ("copied source has no main\java (source folder got nested): " + $dstDir)
    }

    Copy-Item -LiteralPath (Join-Path $Root "settings.gradle") -Destination (Join-Path $dir "settings.gradle") -Force
    Copy-Item -LiteralPath $carpetSrc -Destination (Join-Path $dir "libs\carpet.jar") -Force

    # Per-version symbol fixes for the shared src-1_21_old tree.
    # v1: RegistryAccess.registryOrThrow(into Registry) exists only in 1.21 / 1.21.1.
    #     1.21.2+ renamed it to lookupOrThrow. Verified against cached jars.
    $legacyReg = $ver -eq "1.21" -or $ver -eq "1.21.1"
    if (-not $legacyReg -and $cfg.src -like "src-1_21*") {
        Get-ChildItem -LiteralPath $dstDir -Recurse -Filter "*.java" | ForEach-Object {
            $rx = [System.IO.File]::ReadAllText($_.FullName, [System.Text.Encoding]::UTF8)
            $orig = $rx
            $rx = $rx.Replace(".registryOrThrow(", ".lookupOrThrow(")
            # v2: getHolderOrThrow does not exist on Registry in 1.21.2+; HolderGetter.getOrThrow is the equivalent
            $rx = $rx.Replace(".lookupOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(", ".lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(")
            # v3: Registry has no holders(); iterate entrySet() instead
            if ($rx -ne $orig) { [System.IO.File]::WriteAllText($_.FullName, $rx, $enc) }
        }
    }
    # 1.21 and 1.21.1 still use ClientboundSetCarriedItemPacket;
    # 1.21.2+ renamed it to ClientboundSetHeldSlotPacket (verified against cached jars).
    $oldPkt = $ver -eq "1.21" -or $ver -eq "1.21.1"
    if (-not $oldPkt -and $cfg.src -like "src-1_21*") {
        $axeFile = Join-Path $dstDir "main\java\com\acg\carpet\util\ACGGlassAxeSwitcher.java"
        if (Test-Path -LiteralPath $axeFile) {
            $fa = [System.IO.File]::ReadAllText($axeFile, [System.Text.Encoding]::UTF8)
            $fa = $fa.Replace("ClientboundSetCarriedItemPacket", "ClientboundSetHeldSlotPacket")
            [System.IO.File]::WriteAllText($axeFile, $fa, $enc)
        }
    }

    # C11: mod_version / archives_base_name are no longer hardcoded here
    $gp = "org.gradle.jvmargs=-Xmx2G`norg.gradle.parallel=true`norg.gradle.configuration-cache=false`n`nmod_version=" + $ModVersion + "`nmaven_group=com.acg.carpet`narchives_base_name=" + $ArchiveBase + "`n`nminecraft_version=" + $ver + "`nloader_version=0.20.1`nfabric_api_version=" + $cfg.api + "`n"
    [System.IO.File]::WriteAllText((Join-Path $dir "gradle.properties"), $gp, $enc)

    $bg = [System.IO.File]::ReadAllText((Join-Path $Root "build.gradle"), [System.Text.Encoding]::UTF8)
    if ($is26) {
        $bg = $bg -replace "id 'fabric-loom' version '[^']+'", "id 'net.fabricmc.fabric-loom' version '1.19-SNAPSHOT'"
        $bg = $bg -replace "(?m)^\s*mappings\s+loom\.[^\r\n]*$", "    // 26.x+ unobfuscated"
        $bg = $bg.Replace('modImplementation "net.fabricmc:fabric-loader:', 'implementation "net.fabricmc:fabric-loader:')
        $bg = $bg.Replace('modCompileOnly "net.fabricmc.fabric-api:fabric-api:', 'compileOnly "net.fabricmc.fabric-api:fabric-api:')
        $bg = $bg.Replace("modCompileOnly files('libs/carpet.jar')", "compileOnly files('libs/carpet.jar')")
        $bg = $bg.Replace("it.options.release.set(21)", "it.options.release.set(25)")
        $bg = $bg.Replace("JavaVersion.VERSION_21", "JavaVersion.VERSION_25")
        $bg = $bg.Replace("JavaLanguageVersion.of(21)", "JavaLanguageVersion.of(25)")
    }
    # Point the binary carpet dependency at the per-version jar.
    # The separate sources line MUST be removed: aliasing it to the same binary jar
    # puts an un-remapped copy on the classpath, which surfaces as
    # "cannot access class_3222" / "EntityPlayerMPFake cannot be converted to Player".
    $bg = $bg.Replace("libs/fabric-carpet-1.4.194.jar", "libs/carpet.jar")
    $bg = $bg -replace "(?m)^\s*compileOnly files\('libs/fabric-carpet-1\.4\.194-sources\.jar'\)\s*\r?\n", ""
    # NOTE: must run AFTER the carpet jar rename above; the earlier replace
    # targets libs/carpet.jar which does not exist until the rename happens.
    if ($is26) {
        $bg = $bg.Replace("modCompileOnly files('libs/carpet.jar')", "compileOnly files('libs/carpet.jar')")
    }
    # C7: pin the snapshot loom plugin to the version that is already resolved,
    # so the same sources always build with the same plugin.
    # 需要更高 loom 的版本（如 26.4）在 $MAP 里带 loom 字段，用它覆盖缺省值。
    $loomNew = $PIN_LOOM_NEW
    if ($cfg.ContainsKey("loom") -and $cfg.loom) { $loomNew = [string]$cfg.loom }
    $bg = $bg -replace "id 'net\.fabricmc\.fabric-loom' version '[^']+'", ("id 'net.fabricmc.fabric-loom' version '" + $loomNew + "'")
    $bg = $bg -replace "id 'fabric-loom' version '[^']+'", ("id 'fabric-loom' version '" + $PIN_LOOM_OLD + "'")
    if ($bg -match "SNAPSHOT") { throw "generated build.gradle still asks for a SNAPSHOT plugin, refusing to build" }
    [System.IO.File]::WriteAllText((Join-Path $dir "build.gradle"), $bg, $enc)

    $fmj = Join-Path $dstDir "main\resources\fabric.mod.json"
    if (-not (Test-Path -LiteralPath $fmj)) { throw ("fabric.mod.json not found: " + $fmj) }
    $t = [System.IO.File]::ReadAllText($fmj, [System.Text.Encoding]::UTF8)
    # C8: exact version, not a range, so a 1.21 jar never claims 1.21.11
    $t = $t -replace '"minecraft":\s*"[^"]*"', ('"minecraft": "' + $ver + '"')
    # Loader floor per version: match what carpet itself requires, so we never gate
    # out users that carpet already accepts.
    $loaderFloor = switch -Regex ($ver) {
        '^1\.21(\.1)?$'          { "0.14.18" }
        '^1\.21\.[23]$'        { "0.14.18" }
        '^1\.21\.4$'           { "0.16.9" }
        '^1\.21\.(5|6|7|8|9|10|11)$' { "0.16.10" }
        '^26\.1'               { "0.18.3" }
        '^26\.2$'              { "0.19.3" }
        '^26\.3$'              { "0.19.5" }
        '^26\.4$'              { "0.20.1" }
        default                { "0.16.10" }
    }
    $t = $t -replace '"fabricloader":\s*"[^"]*"', ('"fabricloader": ">=' + $loaderFloor + '"')
    if ($is26) {
        $t = $t -replace '"java":\s*"[^"]*"', '"java": ">=25"'
    }
    # Carpet floor must match the carpet build we compile against.
    $carpetFloor = switch ($cfg.carpet) {
        'carpet-1.4.147.jar'      { "1.4.147" }
        'carpet-1.4.158.jar'      { "1.4.158" }
        'carpet-1.4.161.jar'      { "1.4.161" }
        'carpet-1.4.169.jar'      { "1.4.169" }
        'carpet-1.4.176.jar'      { "1.4.176" }
        'carpet-1.4.177.jar'      { "1.4.177" }
        'carpet-1.4.185.jar'      { "1.4.185" }
        'carpet-1.4.188.jar'      { "1.4.188" }
        'carpet-26.1.jar'         { "26.1" }
        'carpet-26.2.jar'         { "26.2" }
        'fabric-carpet-26.3.jar'  { "26.3" }
        'fabric-carpet-26.4.jar'  { "26.4" }
        default                   { "1.4.194" }
    }
    $t = $t -replace '"carpet":\s*"[^"]*"', ('"carpet": ">=' + $carpetFloor + '"')
    [System.IO.File]::WriteAllText($fmj, $t, $enc)
    if ($t -notmatch ('"minecraft"\s*:\s*"' + [regex]::Escape($ver) + '"')) {
        throw ("could not write exact minecraft version " + $ver + " into fabric.mod.json")
    }

    # C10: mixin compatibility level must follow the code level of this build
    $wantCompat = "JAVA_21"   # mixin 框架自身只支持到 JAVA_22，写 JAVA_25 会报不支持的配置
    $mixinFiles = @(Get-ChildItem -LiteralPath $dstDir -Recurse -Filter "*.mixins.json" -File)
    foreach ($mf in $mixinFiles) {
        $mj = [System.IO.File]::ReadAllText($mf.FullName, [System.Text.Encoding]::UTF8)
        $mj2 = $mj -replace '"compatibilityLevel"\s*:\s*"[^"]*"', ('"compatibilityLevel": "' + $wantCompat + '"')
        if ($mj2 -eq $mj -and $mj -notmatch ('"compatibilityLevel"\s*:\s*"' + $wantCompat + '"')) {
            throw ("compatibilityLevel not found in " + $mf.Name)
        }
        [System.IO.File]::WriteAllText($mf.FullName, $mj2, $enc)
        $chk = [System.IO.File]::ReadAllText($mf.FullName, [System.Text.Encoding]::UTF8)
        if ($chk -notmatch ('"compatibilityLevel"\s*:\s*"' + $wantCompat + '"')) {
            throw ("compatibilityLevel write failed in " + $mf.Name)
        }
    }

    $gradle = if ($env:ACG_GRADLE_HOME) { Join-Path $env:ACG_GRADLE_HOME "bin\gradle.bat" } else { Join-Path $Mv "gradle-9.9.1\bin\gradle.bat" }
    if (-not (Test-Path -LiteralPath $gradle)) { throw ("gradle launcher not found: " + $gradle) }
    $logPath = Join-Path $dir "build.log"
    $exit = 1

    # C6: baseline environment in, baseline environment out - even on failure
    try {
        Set-VersionEnv $is26
        Push-Location -LiteralPath $dir
        try {
            # D1: cmd.exe does the redirection, so PowerShell never wraps native
            # stderr into NativeCommandError / RemoteException records.
            $cmdLine = 'call "' + $gradle + '" --no-daemon build -x test > "' + $logPath + '" 2>&1'
            if ($Offline) { $cmdLine = $cmdLine.Replace("--no-daemon build", "--no-daemon --offline build") }
            & cmd.exe /c $cmdLine
            $exit = $LASTEXITCODE
        } finally { Pop-Location }
    } finally { Reset-BuildEnv }

    $jar = Join-Path $dir ("build\libs\" + $CoreJarName)
    if ($exit -ne 0) {
        throw ("gradle exit " + $exit + ": " + (Get-BuildErrorLines $logPath))
    }

    # C3: three conditions, all required
    $problems = @(Test-JarPackage $jar $ver $is26 $expectFiles)
    if ($problems.Count -gt 0) {
        throw ("package check failed: " + ($problems -join " ; "))
    }

    $kb = [math]::Round((Get-Item -LiteralPath $jar).Length / 1KB)
    New-Item -ItemType Directory -Force -Path $release | Out-Null
    # C5: temp file then rename, so a half written jar never sits under the release name
    Publish-Jar $jar $targetJar
    Write-Output ("--- PUBLISHED " + (Split-Path -Parent $targetJar) + "\" + (Split-Path -Leaf $targetJar) + " (" + $kb + "KB, code " + $expectFiles + ")")
    Write-Result $ver "OK" ($kb.ToString() + "KB")
}

# Normalize: allow both array and comma-separated single string
$flat = @()
foreach ($item in $Versions) {
    foreach ($piece in ($item -split ',')) {
        $trimmed = $piece.Trim()
        if ($trimmed -ne "") { $flat += $trimmed }
    }
}

Write-Output ("--- VERSION " + $ModVersion + " | JAR " + $CoreJarName + " | LOCK " + $LOCK_WAIT_SEC + "s")

if (!$flat.Count) { throw "Specify at least one Minecraft version" }
foreach ($version in $flat) {
    if (!$MAP.ContainsKey($version)) { throw "Unsupported Minecraft version: $version" }
}
$script:Failures = New-Object System.Collections.ArrayList
$exitCode = 0

foreach ($v in $flat) {
    Write-Output ("--- START " + $v)
    # 锁的粒度是「每个版本」：不同版本的工作目录互相隔离，可以并行构建；
    # 只有同一版本被两个进程同时跑才会互删目录，所以只在这一层互斥。
    $lockHandle = $null
    try {
        $lockHandle = Enter-BuildLock $v
        if ($script:LockNote -ne "") { Write-Output $script:LockNote; $script:LockNote = "" }
        # C4 / C9: 单版本出错不影响后续版本，但要记下来
        try {
            Build-One $v
        } catch {
            $msg = $_.Exception.Message
            [void]$script:Failures.Add($v + ": " + $msg)
            Write-Result $v "FAIL" $msg
        }
    } catch {
        $msg = $_.Exception.Message
        [void]$script:Failures.Add($v + ": " + $msg)
        Write-Result $v "FAIL" $msg
    } finally {
        Exit-BuildLock $lockHandle $v
    }
}

if ($script:Failures.Count -gt 0) {
    Write-Output ("--- SUMMARY " + $script:Failures.Count + "/" + $flat.Count + " version(s) FAILED")
    foreach ($f in $script:Failures) { Write-Output ("--- FAILED " + $f) }
    $exitCode = 1
} else {
    Write-Output ("--- ALL DONE (" + $flat.Count + "/" + $flat.Count + " ok)")
}

exit $exitCode
