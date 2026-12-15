#requires -Version 5.1
<#
.SYNOPSIS
  一键热部署 DidiBikeReturn Full APK 与 KernelSU 零常驻短信监听模块到已连接 ADB 的 Root 手机
#>
param(
    [switch]$SkipBuild,
    [string]$ToolsDir = ""
)

$ErrorActionPreference = "Stop"
$repoRoot  = Split-Path -Parent $PSScriptRoot
$buildDir  = Join-Path $repoRoot "build"
$apkPath   = Join-Path $buildDir "DidiBikeReturn-Full.apk"
$modStage  = Join-Path $buildDir "mod_stage"
$pkg       = "th1056.didibikereturn"
$a11yCmp   = "$pkg/$pkg.AutoReturnAccessibilityService"
$notifCmp  = "$pkg/$pkg.BikeNotificationListenerService"
$remoteMod = "/data/adb/modules/didibikereturn-watcher"

if (-not (& adb devices | Select-String -Pattern "\tdevice$")) { throw "未检测到可用 ADB 设备。" }
if (-not ((& adb shell "su -c 'id' 2>/dev/null") -match "uid=0")) { throw "当前设备未获取 Root，无法部署 KernelSU 模块。" }

if (-not $SkipBuild -or -not (Test-Path $apkPath)) {
    & pwsh -File (Join-Path $PSScriptRoot "build.ps1") -Flavor full -ToolsDir $ToolsDir
}

Write-Host "[1/3] 安装 DidiBikeReturn-Full.apk 并放行必要权限..." -ForegroundColor Cyan
& adb install -r -g $apkPath
if ($LASTEXITCODE -ne 0) { throw "APK 安装失败" }
& adb shell appops set $pkg ACCESS_RESTRICTED_SETTINGS allow 2>$null
& adb shell appops set $pkg USE_FULL_SCREEN_INTENT allow 2>$null
& adb shell appops set $pkg SYSTEM_ALERT_WINDOW allow 2>$null
& adb shell appops set $pkg RUN_ANY_IN_BACKGROUND allow 2>$null
& adb shell appops set $pkg RUN_IN_BACKGROUND allow 2>$null
& adb shell appops set $pkg 10021 allow 2>$null
& adb shell dumpsys deviceidle whitelist "+$pkg" | Out-Null

Write-Host "[2/3] 热部署 KernelSU 模块到 $remoteMod..." -ForegroundColor Cyan
& adb shell "rm -rf /data/local/tmp/dbr_mod_stage && mkdir -p /data/local/tmp/dbr_mod_stage"
& adb shell "su -c 'if [ -f /dev/didibikereturn-watcher/inotifyd.pid ]; then kill `cat /dev/didibikereturn-watcher/inotifyd.pid` 2>/dev/null; rm -f /dev/didibikereturn-watcher/inotifyd.pid; fi; if [ -f /data/adb/didibikereturn-watcher/inotifyd.pid ]; then kill `cat /data/adb/didibikereturn-watcher/inotifyd.pid` 2>/dev/null; rm -f /data/adb/didibikereturn-watcher/inotifyd.pid; fi; for p in `ps -A -o PID,ARGS | grep \"didibikereturn-watcher/service.sh\" | grep -v grep | awk \"{print \\\$1}\"`; do kill \$p 2>/dev/null; done; mkdir -p $remoteMod'"
Get-ChildItem $modStage -File | ForEach-Object {
    & adb push $_.FullName "/data/local/tmp/dbr_mod_stage/$($_.Name)" | Out-Null
}
& adb shell "su -c 'cp -f /data/local/tmp/dbr_mod_stage/* $remoteMod/ && chmod 644 $remoteMod/module.prop && chmod 755 $remoteMod/*.sh && rm -rf /data/local/tmp/dbr_mod_stage'"

Write-Host "[3/3] 切换为零常驻模式并热启动 inotifyd 监听守护..." -ForegroundColor Cyan
function Remove-SecureListComponent([string]$key, [string]$comp) {
    $cur = (& adb shell settings get secure $key).Trim()
    if ($cur -eq "null" -or [string]::IsNullOrWhiteSpace($cur)) { return }
    $items = @($cur.Split(':') | Where-Object { $_ -and $_ -ne $comp -and $_ -notlike "$pkg/*" })
    if ($items.Count -eq 0) {
        & adb shell "su -c 'settings delete secure $key'"
    } else {
        $next = ($items -join ':')
        & adb shell "su -c 'settings put secure $key $next'"
    }
}
& adb shell cmd notification disallow_listener $notifCmp 2>$null
Remove-SecureListComponent "enabled_notification_listeners" $notifCmp
Remove-SecureListComponent "enabled_accessibility_services" $a11yCmp
& adb shell "su -c 'am force-stop $pkg'"
& adb shell "su -c '$remoteMod/watcher.sh --restart'"
Start-Sleep -Seconds 2
& adb shell "su -c 'tail -n 5 /data/adb/didibikereturn-watcher/watcher.log'"
Write-Host "部署完成！App 已切为零常驻，KernelSU 模块正在通过 inotifyd 监听短信。" -ForegroundColor Green
