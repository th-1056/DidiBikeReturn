#requires -Version 5.1
<#
.SYNOPSIS
  一键回滚移除 KernelSU 短信监听模块与 DidiBikeReturn 应用（不影响手机原有其他模块与无障碍服务）
#>
param(
    [switch]$KeepApp
)

$ErrorActionPreference = "Stop"
$pkg       = "th1056.didibikereturn"
$a11yCmp   = "$pkg/$pkg.AutoReturnAccessibilityService"
$notifCmp  = "$pkg/$pkg.BikeNotificationListenerService"
$remoteMod = "/data/adb/modules/didibikereturn-watcher"
$stateDir  = "/data/adb/didibikereturn-watcher"

if (-not (& adb devices | Select-String -Pattern "\tdevice$")) { throw "未检测到可用 ADB 设备。" }

Write-Host "[1/2] 停止并移除 KernelSU 模块..." -ForegroundColor Cyan
& adb shell "su -c 'if [ -f $stateDir/inotifyd.pid ]; then PID=\$(cat $stateDir/inotifyd.pid 2>/dev/null); [ -n \"\$PID\" ] && kill \"\$PID\" 2>/dev/null; fi; rm -rf $remoteMod $stateDir'" 2>$null

if (-not $KeepApp) {
    Write-Host "[2/2] 清理服务登记并卸载 $pkg..." -ForegroundColor Cyan
    function Remove-SecureListComponent([string]$key, [string]$comp) {
        $cur = (& adb shell settings get secure $key).Trim()
        if ($cur -eq "null" -or [string]::IsNullOrWhiteSpace($cur)) { return }
        $items = @($cur.Split(':') | Where-Object { $_ -and $_ -ne $comp -and $_ -notlike "$pkg/*" })
        $hasSu = (& adb shell "su -c 'id' 2>/dev/null") -match "uid=0"
        if ($items.Count -eq 0) {
            if ($hasSu) { & adb shell "su -c 'settings delete secure $key'" } else { & adb shell settings delete secure $key }
        } else {
            $next = ($items -join ':')
            if ($hasSu) { & adb shell "su -c 'settings put secure $key $next'" } else { & adb shell settings put secure $key $next }
        }
    }
    & adb shell cmd notification disallow_listener $notifCmp 2>$null
    Remove-SecureListComponent "enabled_notification_listeners" $notifCmp
    Remove-SecureListComponent "enabled_accessibility_services" $a11yCmp
    & adb shell dumpsys deviceidle whitelist "-$pkg" 2>$null | Out-Null
    & adb uninstall $pkg 2>$null
}

Write-Host "回滚清理完成。" -ForegroundColor Green
