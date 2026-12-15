#!/system/bin/sh
# 由 inotifyd 回调：参数 $1=events $2=dir $3=filename
# 高性能低功耗过滤链路：
#   1. 仅放行 mmssms.db / mmssms.db-wal，直接丢弃 mmssms.db-shm 读锁变更（零外部进程）；
#   2. C 层毫秒级去重上下文集合指纹预筛（LC_ALL=C grep -a -h -E -o '.{0,22}青桔' | sort -u | sha1sum），
#      22 字节前缀精确覆盖每条记录自身的 6B 毫秒时间戳，免疫 SQLite WAL 4KB 页拷贝与 checkpoint；
#      非青桔短信或无关状态同步直接 exit 0，彻底避免冷启动 /system/bin/content (ART JVM)；
#   3. 仅指纹变化时才加锁、sleep 1 等事务落盘、重算落盘指纹，并执行一次 content query 精准核验。
MODDIR="${0%/*}"
STATE_DIR="/data/adb/didibikereturn-watcher"
RUN_DIR="/dev/didibikereturn-watcher"
LOCK_DIR="$RUN_DIR/check.lock"
FP_FILE="$RUN_DIR/qingju_fp"
LAST_STATE_FILE="$STATE_DIR/last_sms_state"
LOG_FILE="$STATE_DIR/watcher.log"
DB_DIR="${2:-/data/data/com.android.providers.telephony/databases}"

# 1. 精确文件名过滤：显式忽略 mmssms.db-shm 读锁文件及其他临时文件
case "$3" in
  mmssms.db|mmssms.db-wal) ;;
  *) exit 0 ;;
esac

# 选择 sort 与 sha1sum（优先 KernelSU/APatch/Magisk busybox，回退系统命令）
SHA1_CMD="/system/bin/sha1sum"
SORT_CMD="/system/bin/sort"
for bb in /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox /data/adb/magisk/busybox; do
  if [ -x "$bb" ]; then
    SHA1_CMD="$bb sha1sum"
    SORT_CMD="$bb sort"
    break
  fi
done

calc_qingju_fp() {
  FILES=""
  [ -r "$DB_DIR/mmssms.db" ] && FILES="$DB_DIR/mmssms.db"
  [ -r "$DB_DIR/mmssms.db-wal" ] && FILES="$FILES $DB_DIR/mmssms.db-wal"
  [ -z "$FILES" ] && return 1
  # shellcheck disable=SC2086
  FP_LINE="$(LC_ALL=C /system/bin/grep -a -h -E -o '.{0,22}青桔' $FILES 2>/dev/null | $SORT_CMD -u | $SHA1_CMD)"
  printf '%s' "${FP_LINE%% *}"
}

# 2. C 层字节指纹预筛（非青桔短信 0 sleep、0 锁竞争、0 JVM 启动）
if [ -r "$FP_FILE" ]; then
  OLD_FP=""
  read -r OLD_FP < "$FP_FILE" 2>/dev/null
  if [ -n "$OLD_FP" ]; then
    CUR_FP="$(calc_qingju_fp)"
    if [ -n "$CUR_FP" ] && [ "$CUR_FP" = "$OLD_FP" ]; then
      exit 0
    fi
  fi
fi

mkdir -p "$STATE_DIR" "$RUN_DIR"

# 3. 原子锁防抖：仅在青桔指纹变化时进入；锁放在 tmpfs（重启自动清空），超 20 秒视为陈旧锁自动回收
NOW_TS="$(date +%s)"
if ! mkdir "$LOCK_DIR" 2>/dev/null; then
  LOCK_TS=""
  read -r LOCK_TS < "$LOCK_DIR/ts" 2>/dev/null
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

# 等待 SQLite 事务完整落盘后重算并持久化提交后的指纹
sleep 1
if [ -r "$FP_FILE" ]; then
  POST_FP="$(calc_qingju_fp)"
  [ -n "$POST_FP" ] && printf '%s\n' "$POST_FP" > "$FP_FILE"
fi

TOP_ROW="$(content query --uri content://sms/inbox --projection _id:date:body --sort 'date DESC' 2>/dev/null | head -n 1)"
[ -z "$TOP_ROW" ] && exit 0

SMS_ID="$(echo "$TOP_ROW" | sed -n 's/.*_id=\([0-9][0-9]*\),.*/\1/p')"
SMS_DATE_MS="$(echo "$TOP_ROW" | sed -n 's/.*date=\([0-9][0-9]*\),.*/\1/p')"
SMS_BODY="$(echo "$TOP_ROW" | sed -n 's/.*body=//p')"

[ -z "$SMS_ID" ] && exit 0
[ -z "$SMS_DATE_MS" ] && SMS_DATE_MS="0"

# 按 (date_ms, _id) 联合去重：即使删掉最新短信导致 SQLite 复用旧 _id，只要时间戳更新仍会准确命中
LAST_LINE="0:0"
[ -r "$LAST_STATE_FILE" ] && read -r LAST_LINE < "$LAST_STATE_FILE" 2>/dev/null
LAST_DATE_MS="${LAST_LINE%%:*}"
LAST_ID="${LAST_LINE#*:}"
[ -z "$LAST_DATE_MS" ] && LAST_DATE_MS="0"
[ -z "$LAST_ID" ] && LAST_ID="0"

# 32 位安全毫秒比较（Android mksh 整数算术为 32 位，直接 -gt 比较 13 位毫秒数每 49.7 天会溢出回绕）
IS_NEW=0
if [ "$SMS_DATE_MS" = "$LAST_DATE_MS" ]; then
  [ "$SMS_ID" != "$LAST_ID" ] && IS_NEW=1
elif [ "${#SMS_DATE_MS}" -gt "${#LAST_DATE_MS}" ]; then
  IS_NEW=1
elif [ "${#SMS_DATE_MS}" -eq "${#LAST_DATE_MS}" ]; then
  if [ "${#SMS_DATE_MS}" -gt 3 ]; then
    S_HI="${SMS_DATE_MS%???}"
    L_HI="${LAST_DATE_MS%???}"
    S_LO="1${SMS_DATE_MS#"$S_HI"}"
    L_LO="1${LAST_DATE_MS#"$L_HI"}"
    if [ "$S_HI" -gt "$L_HI" ] 2>/dev/null || { [ "$S_HI" -eq "$L_HI" ] 2>/dev/null && [ "$S_LO" -gt "$L_LO" ] 2>/dev/null; }; then
      IS_NEW=1
    fi
  elif [ "$SMS_DATE_MS" -gt "$LAST_DATE_MS" ] 2>/dev/null; then
    IS_NEW=1
  fi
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
