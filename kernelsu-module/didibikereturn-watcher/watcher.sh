#!/system/bin/sh
# 内核 inotifyd 事件驱动短信监听启动器：
# - 仅监听 CE 单目录 /data/data/com.android.providers.telephony/databases:cw（避免 DE 目录重复事件）
# - 启动前预生成 "青桔" UTF-8 字节偏移摘要 /dev/didibikereturn-watcher/qingju_fp，供 on_sms_event.sh 毫秒级预筛
# - 传 --exec 时由 service.sh 原地替换为 inotifyd（零常驻 sh）；不传参数时后台热启动并立即退出
MODDIR="${0%/*}"
STATE_DIR="/data/adb/didibikereturn-watcher"     # 持久：日志、last_sms_state
RUN_DIR="/dev/didibikereturn-watcher"            # 易失(tmpfs)：PID、防抖锁、青桔指纹，重启自动清空
PID_FILE="$RUN_DIR/inotifyd.pid"
ARGS_FILE="$RUN_DIR/watch_args"
FP_FILE="$RUN_DIR/qingju_fp"
LAST_STATE_FILE="$STATE_DIR/last_sms_state"
LOG_FILE="$STATE_DIR/watcher.log"
DB_DIR="/data/data/com.android.providers.telephony/databases"
WATCH_ARGS="$DB_DIR:cw"

EXEC_MODE=0
FORCE_RESTART=0
for arg in "$@"; do
  case "$arg" in
    --exec) EXEC_MODE=1 ;;
    --restart) FORCE_RESTART=1 ;;
  esac
done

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

SHA1_BIN="/system/bin/sha1sum"
SORT_BIN="/system/bin/sort"
if [ -n "$BB" ] && [ -x "$BB" ]; then
  SHA1_BIN="$BB sha1sum"
  SORT_BIN="$BB sort"
fi

mkdir -p "$STATE_DIR" "$RUN_DIR"
chmod 0755 "$MODDIR/on_sms_event.sh" "$MODDIR/trigger_return.sh" 2>/dev/null

log() {
  echo "[$(date '+%Y-%m-%d %H:%M:%S')] $*" >> "$LOG_FILE"
  # 限制日志大小，避免长期运行膨胀
  if [ -f "$LOG_FILE" ] && [ "$(wc -c < "$LOG_FILE" 2>/dev/null || echo 0)" -gt 65536 ]; then
    tail -n 120 "$LOG_FILE" > "$LOG_FILE.tmp" && mv "$LOG_FILE.tmp" "$LOG_FILE"
  fi
}

if [ ! -r "$DB_DIR/mmssms.db" ]; then
  log "错误：CE 短信库 $DB_DIR/mmssms.db 不可读，退出启动"
  exit 1
fi

# 判断现有 inotifyd 是否健康：PID 存活且命令行确含 inotifyd
is_inotifyd_pid() {
  [ -n "$1" ] && [ -r "/proc/$1/cmdline" ] && tr '\0' ' ' < "/proc/$1/cmdline" 2>/dev/null | grep -q "inotifyd"
}

if [ -f "$PID_FILE" ]; then
  OLD_PID="$(cat "$PID_FILE" 2>/dev/null)"
  if is_inotifyd_pid "$OLD_PID"; then
    if [ "$FORCE_RESTART" = "0" ] && [ "$EXEC_MODE" = "0" ] && [ "$(cat "$ARGS_FILE" 2>/dev/null)" = "$WATCH_ARGS" ]; then
      exit 0
    fi
    log "替换现有 inotifyd (旧 pid=$OLD_PID)"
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

# 预生成当前短信库的 "青桔" 去重上下文集合摘要（22 字节前缀含 6B 毫秒时间戳，免疫 WAL 4KB 页拷贝与 checkpoint）
calc_qingju_fp() {
  FILES=""
  [ -r "$DB_DIR/mmssms.db" ] && FILES="$DB_DIR/mmssms.db"
  [ -r "$DB_DIR/mmssms.db-wal" ] && FILES="$FILES $DB_DIR/mmssms.db-wal"
  [ -z "$FILES" ] && return 1
  # shellcheck disable=SC2086
  FP_LINE="$(LC_ALL=C /system/bin/grep -a -h -E -o '.{0,22}青桔' $FILES 2>/dev/null | $SORT_BIN -u | $SHA1_BIN)"
  printf '%s' "${FP_LINE%% *}"
}

LC_ALL=C /system/bin/grep -a -h -E -o '.{0,22}x' /dev/null >/dev/null 2>&1
RC=$?
if [ "$RC" -le 1 ]; then
  GREP_OK=1
else
  GREP_OK=0
fi

if [ "$GREP_OK" = "1" ]; then
  INIT_FP="$(calc_qingju_fp)"
  if [ -n "$INIT_FP" ]; then
    printf '%s\n' "$INIT_FP" > "$FP_FILE"
    log "初始化 qingju_fp=$INIT_FP"
  fi
else
  rm -f "$FP_FILE" 2>/dev/null
  log "提示：/system/bin/grep 不支持 -b，回退常规检查模式"
fi

# 清理可能残留的陈旧防抖锁
rm -rf "$RUN_DIR/check.lock" 2>/dev/null

log "启动单目录事件驱动短信监听:${BB:+ $BB} inotifyd $MODDIR/on_sms_event.sh $WATCH_ARGS (exec=$EXEC_MODE)"
if [ "$EXEC_MODE" = "1" ]; then
  echo "$$" > "$PID_FILE"
  echo "$WATCH_ARGS" > "$ARGS_FILE"
  if [ -n "$BB" ] && [ -x "$BB" ]; then
    exec "$BB" inotifyd "$MODDIR/on_sms_event.sh" "$WATCH_ARGS" </dev/null >/dev/null 2>&1
  else
    exec /system/bin/inotifyd "$MODDIR/on_sms_event.sh" "$WATCH_ARGS" </dev/null >/dev/null 2>&1
  fi
fi

# 非 exec 模式（手动热重启）：后台脱离会话拉起并立即退出
if [ -n "$BB" ] && [ -x "$BB" ]; then
  "$BB" setsid "$BB" inotifyd "$MODDIR/on_sms_event.sh" "$WATCH_ARGS" </dev/null >/dev/null 2>&1 &
else
  /system/bin/inotifyd "$MODDIR/on_sms_event.sh" "$WATCH_ARGS" </dev/null >/dev/null 2>&1 &
fi
INOTIFY_PID="$!"
echo "$INOTIFY_PID" > "$PID_FILE"
echo "$WATCH_ARGS" > "$ARGS_FILE"
log "inotifyd 已热启动 (pid=$INOTIFY_PID)"
