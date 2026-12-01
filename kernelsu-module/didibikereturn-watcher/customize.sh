#!/system/bin/sh
# KernelSU / SukiSU / APatch / Magisk 模块安装回调：显式赋予所有脚本 0755 可执行权限
ui_print "- Installing DidiBikeReturn Zero-Keepalive SMS Watcher..."

for f in service.sh watcher.sh on_sms_event.sh trigger_return.sh uninstall.sh; do
  if [ -f "$MODPATH/$f" ]; then
    set_perm "$MODPATH/$f" 0 0 0755
  fi
done

ui_print "- Permissions set (0755) for all watcher scripts."
ui_print "- Reboot your device to start zero-keepalive SMS monitoring."
