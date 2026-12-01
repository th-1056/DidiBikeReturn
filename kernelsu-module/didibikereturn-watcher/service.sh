#!/system/bin/sh
MODDIR="${0%/*}"

# 等待 Android 系统启动完成
while [ "$(getprop sys.boot_completed)" != "1" ]; do
  sleep 2
done
sleep 8

"$MODDIR/watcher.sh" >/dev/null 2>&1 &
