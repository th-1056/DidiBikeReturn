#requires -Version 5.1
<#
.SYNOPSIS
  Windows 构建脚本：运行纯 Java 逻辑回归测试，编译签名 DidiBikeReturn 双版 APK，并打包 KernelSU 模块 ZIP
.DESCRIPTION
  自动从环境变量 JAVA_HOME / ANDROID_HOME / ANDROID_SDK_ROOT、Android Studio 默认 SDK 路径或 -ToolsDir 参数发现构建工具，
  无需配置 Gradle，开箱即用。
.PARAMETER Flavor
  full（仅完整版）、noroot（仅纯免 Root 分享版）或 all（默认，同时构建双版 + KernelSU 模块 ZIP）。
.PARAMETER ToolsDir
  可选：指向包含 android.jar / aapt2.exe / r8.jar / apksig.jar 的离线轻工具目录。
#>
param(
    [ValidateSet("full", "noroot", "all")]
    [string]$Flavor = "all",
    [string]$ToolsDir = "",
    [switch]$SkipTests
)

$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$appDir   = Join-Path $repoRoot "app"
$modDir   = Join-Path $repoRoot "kernelsu-module\didibikereturn-watcher"
$buildDir = Join-Path $repoRoot "build"

# 1. 自动发现 JDK (javac / java / keytool)
function Find-JdkBin {
    $candidates = @()
    if ($env:JAVA_HOME) { $candidates += (Join-Path $env:JAVA_HOME "bin") }
    $cmdJavac = Get-Command javac -ErrorAction SilentlyContinue
    if ($cmdJavac) { $candidates += (Split-Path -Parent $cmdJavac.Source) }
    $candidates += @(
        "C:\Program Files\Android\Android Studio\jbr\bin",
        "$env:LOCALAPPDATA\Programs\Android Studio\jbr\bin"
    )
    Get-ChildItem "C:\Program Files\Java\jdk*\bin" -ErrorAction SilentlyContinue | ForEach-Object { $candidates += $_.FullName }
    Get-ChildItem "C:\Program Files\Eclipse Adoptium\jdk*\bin" -ErrorAction SilentlyContinue | ForEach-Object { $candidates += $_.FullName }
    Get-ChildItem "C:\Program Files\JetBrains\*\jbr\bin" -ErrorAction SilentlyContinue | ForEach-Object { $candidates += $_.FullName }

    foreach ($dir in ($candidates | Select-Object -Unique)) {
        if ($dir -and (Test-Path (Join-Path $dir "javac.exe")) -and (Test-Path (Join-Path $dir "java.exe"))) {
            return $dir
        }
    }
    throw "未找到 JDK (javac/java)，请安装 JDK 11+ 并配置 JAVA_HOME 或安装 Android Studio。"
}

$jdkBin  = Find-JdkBin
$javac   = Join-Path $jdkBin "javac.exe"
$java    = Join-Path $jdkBin "java.exe"
$keytool = Join-Path $jdkBin "keytool.exe"

# 2. 自动发现 Android 构建工具（支持标准 Android SDK 或离线轻工具目录）
$sdkRoot = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$useAndroidSdk = $false
$androidJar = $null; $aapt2 = $null; $d8Bat = $null; $r8Jar = $null; $apksignerBat = $null; $apksigJar = $null

if (-not $ToolsDir -and (Test-Path (Join-Path $repoRoot ".tools"))) {
    $ToolsDir = Join-Path $repoRoot ".tools"
}

if ($ToolsDir -and (Test-Path (Join-Path $ToolsDir "android.jar")) -and (Test-Path (Join-Path $ToolsDir "aapt2.exe"))) {
    $androidJar = Join-Path $ToolsDir "android.jar"
    $aapt2      = Join-Path $ToolsDir "aapt2.exe"
    $r8Jar      = Join-Path $ToolsDir "r8.jar"
    $apksigJar  = Join-Path $ToolsDir "apksig.jar"
} elseif (Test-Path (Join-Path $sdkRoot "platforms")) {
    $useAndroidSdk = $true
    $androidJar = (Get-ChildItem (Join-Path $sdkRoot "platforms") -Directory | Sort-Object Name | Select-Object -Last 1 | ForEach-Object { Join-Path $_.FullName "android.jar" })
    $btDir      = (Get-ChildItem (Join-Path $sdkRoot "build-tools") -Directory | Sort-Object Name | Select-Object -Last 1).FullName
    $aapt2      = Join-Path $btDir "aapt2.exe"
    $d8Bat      = Join-Path $btDir "d8.bat"
    $apksignerBat = Join-Path $btDir "apksigner.bat"
} else {
    throw "未找到 Android SDK（请设置 ANDROID_HOME）或轻工具目录（-ToolsDir）。"
}

New-Item -ItemType Directory -Force -Path $buildDir | Out-Null

# 3. 运行纯 Java 逻辑回归测试
if (-not $SkipTests) {
    $testDir = Join-Path $buildDir "test_classes"
    if (Test-Path $testDir) { Remove-Item -Recurse -Force $testDir }
    New-Item -ItemType Directory -Force -Path $testDir | Out-Null

    Write-Host "[0/5] 运行纯 Java 核心逻辑回归测试..." -ForegroundColor Cyan
    & $javac -encoding UTF-8 --release 11 -d $testDir `
        (Join-Path $appDir "src\main\java\th1056\didibikereturn\BikeDecisionRules.java") `
        (Join-Path $appDir "tests\RunLogicTests.java")
    if ($LASTEXITCODE -ne 0) { throw "逻辑回归测试编译失败" }
    & $java -cp $testDir RunLogicTests
    if ($LASTEXITCODE -ne 0) { throw "逻辑回归测试未通过！" }
}

# 4. 准备签名密钥（仅保存在本地 build/，已被 .gitignore 忽略）
$keystore = Join-Path $buildDir "debug.keystore"
if (-not (Test-Path $keystore)) {
    & $keytool -genkeypair -v -keystore $keystore -storepass android -alias didibikereturn -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=DidiBikeReturn,OU=OpenSource,O=th-1056,L=Local,S=Local,C=CN" 2>&1 | Out-Null
}

$signerDir = Join-Path $buildDir "signer"
if (-not $useAndroidSdk) {
    New-Item -ItemType Directory -Force -Path $signerDir | Out-Null
    $signerJava = Join-Path $signerDir "SignApk.java"
    $signerCode = @'
import com.android.apksig.ApkSigner;
import java.io.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;

public class SignApk {
    public static void main(String[] args) throws Exception {
        File inApk = new File(args[0]);
        File outApk = new File(args[1]);
        File ksFile = new File(args[2]);
        char[] pass = "android".toCharArray();
        KeyStore ks = KeyStore.getInstance("JKS");
        try (FileInputStream fis = new FileInputStream(ksFile)) {
            ks.load(fis, pass);
        }
        PrivateKey key = (PrivateKey) ks.getKey("didibikereturn", pass);
        X509Certificate cert = (X509Certificate) ks.getCertificate("didibikereturn");
        ApkSigner.SignerConfig cfg = new ApkSigner.SignerConfig.Builder("didibikereturn", key, Collections.singletonList(cert)).build();
        new ApkSigner.Builder(Collections.singletonList(cfg))
                .setInputApk(inApk)
                .setOutputApk(outApk)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setMinSdkVersion(29)
                .build()
                .sign();
        System.out.println("SIGNED OK: " + outApk.getAbsolutePath());
    }
}
'@
    Set-Content -Path $signerJava -Value $signerCode -Encoding utf8
    & $javac -encoding UTF-8 -cp $apksigJar -d $signerDir $signerJava
    if ($LASTEXITCODE -ne 0) { throw "SignApk 编译失败" }
}

function Build-OneFlavor([string]$targetFlavor) {
    $workDir    = Join-Path $buildDir "work_$targetFlavor"
    $appClasses = Join-Path $workDir "app_classes"
    $dexDir     = Join-Path $workDir "dex"
    $genDir     = Join-Path $workDir "gen"
    $flavorSrc  = Join-Path $workDir "flavor_src\th1056\didibikereturn"
    if (Test-Path $workDir) { Remove-Item -Recurse -Force $workDir }
    New-Item -ItemType Directory -Force -Path $appClasses, $dexDir, $genDir, $flavorSrc | Out-Null

    $enableKsu   = ($targetFlavor -eq "full")
    $flavorLabel = if ($enableKsu) { "Full (KernelSU + 免Root)" } else { "NoRoot (纯免Root通用版)" }
    $apkName     = if ($enableKsu) { "DidiBikeReturn-Full.apk" } else { "DidiBikeReturn-NoRoot.apk" }
    $enableBool  = if ($enableKsu) { "true" } else { "false" }

    Write-Host "`n=== 开始构建风味: $flavorLabel -> $apkName ===" -ForegroundColor Yellow

    $flavorJava = Join-Path $flavorSrc "AppFlavor.java"
    $flavorCode = @"
package th1056.didibikereturn;

public final class AppFlavor {
    public static final boolean ENABLE_KERNELSU_MODE = $enableBool;
    public static final String FLAVOR_NAME = "$flavorLabel";
    private AppFlavor() {}
}
"@
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($flavorJava, $flavorCode, $utf8NoBom)

    Write-Host "[1/5] aapt2 编译资源..." -ForegroundColor Cyan
    $resFlatZip = Join-Path $workDir "res_flat.zip"
    & $aapt2 compile --dir (Join-Path $appDir "src\main\res") -o $resFlatZip
    if ($LASTEXITCODE -ne 0) { throw "aapt2 compile 失败" }

    $baseApk = Join-Path $workDir "base_unaligned.apk"
    & $aapt2 link `
        -I $androidJar `
        --manifest (Join-Path $appDir "src\main\AndroidManifest.xml") `
        --auto-add-overlay `
        --java $genDir `
        --min-sdk-version 29 `
        --target-sdk-version 35 `
        -o $baseApk `
        $resFlatZip
    if ($LASTEXITCODE -ne 0) { throw "aapt2 link 失败" }

    Write-Host "[2/5] javac 编译 Java 源码..." -ForegroundColor Cyan
    $javaFiles = @(Get-ChildItem (Join-Path $appDir "src\main\java") -Recurse -Filter "*.java" |
        Where-Object { $_.Name -ne "AppFlavor.java" } |
        Select-Object -ExpandProperty FullName)
    $genFiles  = @(Get-ChildItem $genDir -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName)
    $allSrc    = $javaFiles + $genFiles + @($flavorJava)
    & $javac -encoding UTF-8 --release 11 -cp $androidJar -d $appClasses @allSrc
    if ($LASTEXITCODE -ne 0) { throw "Java 编译失败 ($targetFlavor)" }

    Write-Host "[3/5] D8 生成 classes.dex..." -ForegroundColor Cyan
    $classFiles = Get-ChildItem $appClasses -Recurse -Filter "*.class" | Select-Object -ExpandProperty FullName
    if ($useAndroidSdk) {
        & $d8Bat --min-api 29 --lib $androidJar --output $dexDir @classFiles
    } else {
        & $java -cp $r8Jar com.android.tools.r8.D8 --min-api 29 --lib $androidJar --output $dexDir @classFiles
    }
    if ($LASTEXITCODE -ne 0) { throw "D8 失败 ($targetFlavor)" }

    Write-Host "[4/5] 写入 classes.dex..." -ForegroundColor Cyan
    $unsignedApk = Join-Path $workDir "unsigned.apk"
    Copy-Item $baseApk $unsignedApk -Force
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::Open($unsignedApk, [System.IO.Compression.ZipArchiveMode]::Update)
    try {
        $dexFile = Join-Path $dexDir "classes.dex"
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $dexFile, "classes.dex", [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    } finally { $zip.Dispose() }

    Write-Host "[5/5] V1+V2+V3 签名 APK..." -ForegroundColor Cyan
    $finalApk = Join-Path $buildDir $apkName
    if ($useAndroidSdk) {
        & $apksignerBat sign --ks $keystore --ks-key-alias didibikereturn --ks-pass pass:android --key-pass pass:android --out $finalApk $unsignedApk | Out-Host
    } else {
        & $java -cp "$signerDir;$apksigJar" SignApk $unsignedApk $finalApk $keystore | Out-Host
    }
    if ($LASTEXITCODE -ne 0) { throw "APK 签名失败 ($targetFlavor)" }

    return (Get-Item $finalApk)
}

$targets = if ($Flavor -eq "all") { @("full", "noroot") } else { @($Flavor) }
$outputs = @()
foreach ($t in $targets) {
    $outputs += Build-OneFlavor $t
}

# 打包 KernelSU / Magisk / APatch 通用模块 ZIP（递归保留 META-INF，强制 Unix LF 换行与正斜杠路径）
Write-Host "`n=== 打包 KernelSU 模块 ZIP ===" -ForegroundColor Yellow
$modStage = Join-Path $buildDir "mod_stage"
if (Test-Path $modStage) { Remove-Item -Recurse -Force $modStage }
New-Item -ItemType Directory -Force -Path $modStage | Out-Null
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$modRootResolved = (Resolve-Path $modDir).Path
$modZip = Join-Path $buildDir "didibikereturn-kernelsu-module.zip"
if (Test-Path $modZip) { Remove-Item -Force $modZip }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zipOut = [System.IO.Compression.ZipFile]::Open($modZip, [System.IO.Compression.ZipArchiveMode]::Create)
try {
    Get-ChildItem $modRootResolved -Recurse -File | Sort-Object FullName | ForEach-Object {
        $relPath = $_.FullName.Substring($modRootResolved.Length).TrimStart('\', '/')
        $stagePath = Join-Path $modStage $relPath
        $stageParent = Split-Path -Parent $stagePath
        if (-not (Test-Path $stageParent)) { New-Item -ItemType Directory -Force -Path $stageParent | Out-Null }
        $txt = [System.IO.File]::ReadAllText($_.FullName, [System.Text.Encoding]::UTF8) -replace "`r`n", "`n"
        [System.IO.File]::WriteAllText($stagePath, $txt, $utf8NoBom)
        $entryName = $relPath -replace '\\', '/'
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
            $zipOut, $stagePath, $entryName, [System.IO.Compression.CompressionLevel]::Optimal
        ) | Out-Null
    }
} finally {
    $zipOut.Dispose()
}
$outputs += (Get-Item $modZip)

Write-Host "`n构建完成，产物清单：" -ForegroundColor Green
$outputs | Select-Object FullName, Length | Format-Table -AutoSize
