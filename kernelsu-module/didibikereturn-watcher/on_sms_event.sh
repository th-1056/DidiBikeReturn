#!/system/bin/sh
# 由 inotifyd 回调：参数 $1=events $2=dir $3=filename
MODDIR="${0%/*}"
STATE_DIR="/data/adb/didibikereturn-watcher"
LOCK_DIR="$STATE_DIR/check.lock"
LAST_ID_FILE="$STATE_DIR/last_sms_id"
LOG_FILE="$STATE_DIR/watcher.log"

FILE_NAME="$3"
case "$FILE_NAME" in
  mmssms.db*) ;;
  *) exit 0 ;;
esac

mkdir -p "$STATE_DIR"

# 原子锁防抖：一条短信落地会连续触发多次 -wal/-shm 写入，只处理一次
if ! mkdir "$LOCK_DIR" 2>/dev/null; then
  exit 0
fi

# 短暂等待数据库事务提交完成
sleep 1

cleanup_lock() {
  rmdir "$LOCK_DIR" 2>/dev/null
}
trap cleanup_lock EXIT

TOP_ROW="$(content query --uri content://sms/inbox --projection _id:date:body --sort 'date DESC' 2>/dev/null | head -n 1)"
[ -z "$TOP_ROW" ] && exit 0

SMS_ID="$(echo "$TOP_ROW" | sed -n 's/.*_id=\([0-9][0-9]*\),.*/\1/p')"
SMS_DATE_MS="$(echo "$TOP_ROW" | sed -n 's/.*date=\([0-9][0-9]*\),.*/\1/p')"
SMS_BODY="$(echo "$TOP_ROW" | sed -n 's/.*body=//p')"

[ -z "$SMS_ID" ] && exit 0

LAST_ID="$(cat "$LAST_ID_FILE" 2>/dev/null || echo 0)"
[ -z "$LAST_ID" ] && LAST_ID="0"

# 仅处理比上次更新的短信
if [ "$SMS_ID" -le "$LAST_ID" ] 2>/dev/null; then
  exit 0
fi

# 立刻推进 last_sms_id，避免重复处理
echo "$SMS_ID" > "$LAST_ID_FILE"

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
