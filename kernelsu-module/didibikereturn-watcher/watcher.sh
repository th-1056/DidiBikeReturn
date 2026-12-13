#!/system/bin/sh
# 内核 inotifyd 事件驱动短信监听守护：平时完全阻塞在内核系统调用上（0% CPU、零轮询、零 App 常驻）
# 幂等：可被 service.sh 守护循环反复调用；仅在 inotifyd 不存活或监听目录集合变化时才（重）启动。
MODDIR="${0%/*}"
STATE_DIR="/data/adb/didibikereturn-watcher"     # 持久：日志、last_sms_id
RUN_DIR="/dev/didibikereturn-watcher"            # 易失(tmpfs)：PID、防抖锁，重启自动清空，杜绝跨重启 PID 撞号与死锁
PID_FILE="$RUN_DIR/inotifyd.pid"
ARGS_FILE="$RUN_DIR/watch_args"
LAST_STATE_FILE="$STATE_DIR/last_sms_state"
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

mkdir -p "$STATE_DIR" "$RUN_DIR"
chmod 0755 "$MODDIR/on_sms_event.sh" "$MODDIR/trigger_return.sh" 2>/dev/null

log() {
  echo "[$(date '+%Y-%m-%d %H:%M:%S')] $*" >> "$LOG_FILE"
  # 限制日志大小，避免长期运行膨胀
  if [ -f "$LOG_FILE" ] && [ "$(wc -c < "$LOG_FILE" 2>/dev/null || echo 0)" -gt 65536 ]; then
    tail -n 120 "$LOG_FILE" > "$LOG_FILE.tmp" && mv "$LOG_FILE.tmp" "$LOG_FILE"
  fi
}

# 收集存在的短信数据库目录（监听目录而非单文件，防止 SQLite checkpoint 重建 WAL 后失联）。\n# 事件掩码用 c+w：c=文件被修改(WAL 写入期间文件一直保持打开，只有 c 才能在短信落库的瞬间触发)，w=写后关闭(checkpoint)。\n# 只用 w 会漏掉绝大多数真实短信。
WATCH_ARGS=""
for d in \
  "/data/data/com.android.providers.telephony/databases" \
  "/data/user_de/0/com.android.providers.telephony/databases"
do
  if [ -d "$d" ]; then
    WATCH_ARGS="$WATCH_ARGS $d:cw"
  fi
done

if [ -z "$WATCH_ARGS" ]; then
  log "错误：未找到 telephony databases 目录，稍后重试"
  exit 1
fi

# 判断现有 inotifyd 是否健康：PID 存活 + 命令行确含 inotifyd + 监听目录集合与当前一致
is_inotifyd_pid() {
  [ -n "$1" ] && [ -r "/proc/$1/cmdline" ] && tr '\0' ' ' < "/proc/$1/cmdline" 2>/dev/null | grep -q "inotifyd"
}

if [ -f "$PID_FILE" ]; then
  OLD_PID="$(cat "$PID_FILE" 2>/dev/null)"
  if is_inotifyd_pid "$OLD_PID"; then
    if [ "$(cat "$ARGS_FILE" 2>/dev/null)" = "$WATCH_ARGS" ]; then
      exit 0
    fi
    log "监听目录集合已变化，重启 inotifyd (旧 pid=$OLD_PID)"
    kill "$OLD_PID" 2>/dev/null
    sleep 1
  fi
fi

# 初始化 last_sms_state 为当前收件箱最新 date:_id，避免开机把旧短信重新触发（且删短信复用 _id 也不漏）
if [ ! -f "$LAST_STATE_FILE" ]; then
  TOP_ROW="$(content query --uri content://sms/inbox --projection _id:date --sort 'date DESC' 2>/dev/null | head -n 1)"
  TOP_ID="$(echo "$TOP_ROW" | sed -n 's/.*_id=\([0-9][0-9]*\).*/\1/p')"
  TOP_DATE="$(echo "$TOP_ROW" | sed -n 's/.*date=\([0-9][0-9]*\).*/\1/p')"
  [ -z "$TOP_ID" ] && TOP_ID="0"
  [ -z "$TOP_DATE" ] && TOP_DATE="0"
  echo "${TOP_DATE}:${TOP_ID}" > "$LAST_STATE_FILE"
  log "初始化 last_sms_state=${TOP_DATE}:${TOP_ID}"
fi

# 清理可能残留的陈旧防抖锁
rm -rf "$RUN_DIR/check.lock" 2>/dev/null

log "启动事件驱动短信监听:${BB:+ $BB} inotifyd $MODDIR/on_sms_event.sh$WATCH_ARGS"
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
echo "$WATCH_ARGS" > "$ARGS_FILE"
log "inotifyd 已启动 (pid=$INOTIFY_PID)"
