#!/system/bin/sh
# 由 inotifyd 回调：参数 $1=events $2=dir $3=filename
MODDIR="${0%/*}"
STATE_DIR="/data/adb/didibikereturn-watcher"
RUN_DIR="/dev/didibikereturn-watcher"
LOCK_DIR="$RUN_DIR/check.lock"
LAST_STATE_FILE="$STATE_DIR/last_sms_state"
LOG_FILE="$STATE_DIR/watcher.log"

FILE_NAME="$3"
case "$FILE_NAME" in
  mmssms.db*) ;;
  *) exit 0 ;;
esac

mkdir -p "$STATE_DIR" "$RUN_DIR"

# 原子锁防抖：一条短信落地会连续触发多次 -wal/-shm 写入，只处理一次。
# 锁放在 tmpfs（重启即清空），并带时间戳：超过 20 秒视为陈旧锁（上次处理被杀）自动回收，绝不永久死锁。
NOW_TS="$(date +%s)"
if ! mkdir "$LOCK_DIR" 2>/dev/null; then
  LOCK_TS="$(cat "$LOCK_DIR/ts" 2>/dev/null)"
  [ -z "$LOCK_TS" ] && LOCK_TS=0
  if [ $((NOW_TS - LOCK_TS)) -gt 20 ]; then
    rm -rf "$LOCK_DIR" 2>/dev/null
    mkdir "$LOCK_DIR" 2>/dev/null || exit 0
  else
    exit 0
  fi
fi
echo "$NOW_TS" > "$LOCK_DIR/ts"

cleanup_lock() {
  rm -rf "$LOCK_DIR" 2>/dev/null
}
trap cleanup_lock EXIT

# 短暂等待数据库事务提交完成
sleep 1

TOP_ROW="$(content query --uri content://sms/inbox --projection _id:date:body --sort 'date DESC' 2>/dev/null | head -n 1)"
[ -z "$TOP_ROW" ] && exit 0

SMS_ID="$(echo "$TOP_ROW" | sed -n 's/.*_id=\([0-9][0-9]*\),.*/\1/p')"
SMS_DATE_MS="$(echo "$TOP_ROW" | sed -n 's/.*date=\([0-9][0-9]*\),.*/\1/p')"
SMS_BODY="$(echo "$TOP_ROW" | sed -n 's/.*body=//p')"

[ -z "$SMS_ID" ] && exit 0
[ -z "$SMS_DATE_MS" ] && SMS_DATE_MS="0"

# 按 (date_ms, _id) 联合去重：即使删掉最新短信导致 SQLite 复用旧 _id，只要时间戳更新仍会准确命中
LAST_LINE="$(cat "$LAST_STATE_FILE" 2>/dev/null || echo '0:0')"
LAST_DATE_MS="${LAST_LINE%%:*}"
LAST_ID="${LAST_LINE#*:}"
[ -z "$LAST_DATE_MS" ] && LAST_DATE_MS="0"
[ -z "$LAST_ID" ] && LAST_ID="0"

IS_NEW=0
if [ "$SMS_DATE_MS" -gt "$LAST_DATE_MS" ] 2>/dev/null; then
  IS_NEW=1
elif [ "$SMS_DATE_MS" -eq "$LAST_DATE_MS" ] 2>/dev/null && [ "$SMS_ID" != "$LAST_ID" ]; then
  IS_NEW=1
fi
[ "$IS_NEW" = "0" ] && exit 0

# 立刻推进最新处理游标，避免重复处理
echo "${SMS_DATE_MS}:${SMS_ID}" > "$LAST_STATE_FILE"

# 校验时间在 5 分钟内（防止恢复短信备份误触发）
if [ -n "$SMS_DATE_MS" ] && [ "${#SMS_DATE_MS}" -ge 4 ]; then
  SMS_SEC="${SMS_DATE_MS%???}"
  NOW_SEC="$(date +%s)"
  DIFF=$((NOW_SEC - SMS_SEC))
  if [ "$DIFF" -gt 300 ] || [ "$DIFF" -lt -120 ]; then
    exit 0
  fi
fi

# 正文精准匹配：必须含“青桔”，且含“还车提醒”或（“未还车”且含“计费/结束订单/静止”）
MATCHED=0
case "$SMS_BODY" in
  *青桔*)
    case "$SMS_BODY" in
      *还车提醒*) MATCHED=1 ;;
      *未还车*)
        case "$SMS_BODY" in
          *计费*|*结束订单*|*静止*) MATCHED=1 ;;
        esac
        ;;
    esac
    ;;
esac

if [ "$MATCHED" = "1" ]; then
  echo "[$(date '+%Y-%m-%d %H:%M:%S')] 命中新短信 _id=$SMS_ID，按需唤醒自动还车" >> "$LOG_FILE"
  "$MODDIR/trigger_return.sh" "KernelSU模块-短信$SMS_ID" "$SMS_BODY" </dev/null >/dev/null 2>&1 &
fi
