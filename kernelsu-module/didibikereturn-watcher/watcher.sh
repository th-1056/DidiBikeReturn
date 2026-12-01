#!/system/bin/sh
# 内核 inotifyd 事件驱动短信监听守护：平时完全阻塞在内核系统调用上（0% CPU、零轮询、零 App 常驻）
MODDIR="${0%/*}"
STATE_DIR="/data/adb/didibikereturn-watcher"
PID_FILE="$STATE_DIR/inotifyd.pid"
LAST_ID_FILE="$STATE_DIR/last_sms_id"
LOG_FILE="$STATE_DIR/watcher.log"

# 按优先级自动探测 KernelSU / SukiSU / APatch / Magisk 内置 busybox
BB=""
for candidate in \
  "/data/adb/ksu/bin/busybox" \
  "/data/adb/ap/bin/busybox" \
  "/data/adb/magisk/busybox"
do
  if [ -x "$candidate" ]; then
    BB="$candidate"
    break
  fi
done

mkdir -p "$STATE_DIR"
chmod 0755 "$MODDIR/on_sms_event.sh" "$MODDIR/trigger_return.sh" 2>/dev/null

log() {
  echo "[$(date '+%Y-%m-%d %H:%M:%S')] $*" >> "$LOG_FILE"
  # 限制日志大小，避免长期运行膨胀
  if [ -f "$LOG_FILE" ] && [ "$(wc -c < "$LOG_FILE" 2>/dev/null || echo 0)" -gt 65536 ]; then
    tail -n 120 "$LOG_FILE" > "$LOG_FILE.tmp" && mv "$LOG_FILE.tmp" "$LOG_FILE"
  fi
}

# 防止重复启动
if [ -f "$PID_FILE" ]; then
  OLD_PID="$(cat "$PID_FILE" 2>/dev/null)"
  if [ -n "$OLD_PID" ] && kill -0 "$OLD_PID" 2>/dev/null; then
    log "watcher 已在运行 (pid=$OLD_PID)，跳过重复启动"
    exit 0
  fi
fi

# 初始化 last_sms_id 为当前收件箱最新 _id，避免开机把旧短信重新触发
if [ ! -f "$LAST_ID_FILE" ]; then
  TOP_ROW="$(content query --uri content://sms/inbox --projection _id --sort 'date DESC' 2>/dev/null | head -n 1)"
  TOP_ID="$(echo "$TOP_ROW" | sed -n 's/.*_id=\([0-9][0-9]*\).*/\1/p')"
  [ -z "$TOP_ID" ] && TOP_ID="0"
  echo "$TOP_ID" > "$LAST_ID_FILE"
  log "初始化 last_sms_id=$TOP_ID"
fi

# 收集存在的短信数据库目录（监听目录而非单文件，防止 SQLite checkpoint 重建 WAL 后失联）
WATCH_ARGS=""
for d in \
  "/data/data/com.android.providers.telephony/databases" \
  "/data/user_de/0/com.android.providers.telephony/databases"
do
  if [ -d "$d" ]; then
    WATCH_ARGS="$WATCH_ARGS $d:w"
  fi
done

if [ -z "$WATCH_ARGS" ]; then
  log "错误：未找到 telephony databases 目录，退出监听"
  exit 1
fi

if [ -n "$BB" ] && [ -x "$BB" ]; then
  INOTIFY_BIN="$BB inotifyd"
else
  INOTIFY_BIN="/system/bin/inotifyd"
fi

log "启动事件驱动短信监听: $INOTIFY_BIN $MODDIR/on_sms_event.sh$WATCH_ARGS"
# 彻底重定向 stdin/stdout/stderr 并 setsid 脱离会话，不阻塞调用方且零句柄泄漏
if [ -n "$BB" ] && [ -x "$BB" ]; then
  # shellcheck disable=SC2086
  "$BB" setsid "$BB" inotifyd "$MODDIR/on_sms_event.sh" $WATCH_ARGS </dev/null >/dev/null 2>&1 &
else
  # shellcheck disable=SC2086
  /system/bin/inotifyd "$MODDIR/on_sms_event.sh" $WATCH_ARGS </dev/null >/dev/null 2>&1 &
fi
INOTIFY_PID="$!"
echo "$INOTIFY_PID" > "$PID_FILE"
log "inotifyd 已启动 (pid=$INOTIFY_PID)"
