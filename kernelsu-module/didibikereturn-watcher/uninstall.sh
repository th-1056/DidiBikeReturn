#!/system/bin/sh
# SukiSU Ultra / KernelSU 卸载模块时自动清理守护进程与状态目录
STATE_DIR="/data/adb/didibikereturn-watcher"
if [ -f "$STATE_DIR/inotifyd.pid" ]; then
  PID="$(cat "$STATE_DIR/inotifyd.pid" 2>/dev/null)"
  [ -n "$PID" ] && kill "$PID" 2>/dev/null
fi
rm -rf "$STATE_DIR"
