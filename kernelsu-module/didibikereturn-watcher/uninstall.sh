#!/system/bin/sh
# KernelSU / APatch / Magisk 卸载模块时自动清理守护进程与状态目录
STATE_DIR="/data/adb/didibikereturn-watcher"
RUN_DIR="/dev/didibikereturn-watcher"
if [ -f "$RUN_DIR/inotifyd.pid" ]; then
  PID="$(cat "$RUN_DIR/inotifyd.pid" 2>/dev/null)"
  [ -n "$PID" ] && kill "$PID" 2>/dev/null
fi
# 结束 service.sh 守护循环
for p in $(ps -A -o PID,ARGS 2>/dev/null | grep "didibikereturn-watcher/service.sh" | grep -v grep | awk '{print $1}'); do
  kill "$p" 2>/dev/null
done
rm -rf "$STATE_DIR" "$RUN_DIR"
