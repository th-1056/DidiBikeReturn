#!/system/bin/sh
MODDIR="${0%/*}"

# 等待 Android 系统启动完成
while [ "$(getprop sys.boot_completed)" != "1" ]; do
  sleep 2
done
sleep 8

# 兜底确保所有模块脚本具备可执行权限（防止手动拷贝或个别管理器未触发 customize.sh）
chmod 0755 "$MODDIR"/*.sh 2>/dev/null

"$MODDIR/watcher.sh" >/dev/null 2>&1 &
