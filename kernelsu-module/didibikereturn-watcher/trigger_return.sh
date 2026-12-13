#!/system/bin/sh
# KernelSU 按需唤醒执行脚本（无 App 常驻通知保活）：
# 1. 前置检查目标 App 与滴滴出行是否安装（未装滴滴直接唤醒 App 发报错通知并退出）
# 2. 动态开启 QingjuAutoReturn 无障碍服务（保留原有所有服务，结束后自动摘除）
# 3. 亮屏已解锁：短暂前台唤醒豁免 SmartPower 3 秒冻结，再由 uid=0 两步直达青桔页（免疫 BAL）
# 4. 锁屏/息屏中：唤醒 App 响铃震动强提醒，内核协程监测解锁后弹出 3 秒可取消倒计时窗（UnlockConfirmActivity），
#    3 秒内可点取消立即止损回收；3 秒确认后立即以 uid=0 直达青桔页还车
# 5. 任务结束（成功还车 / 已还车无需操作 / 报错 / 取消）后 2 秒自动摘除临时无障碍，彻底回归零常驻
STATE_DIR="/data/adb/didibikereturn-watcher"
LOG_FILE="$STATE_DIR/watcher.log"
PKG="th1056.didibikereturn"
A11Y_CMP="$PKG/$PKG.AutoReturnAccessibilityService"
DIDI_PKG="com.sdu.didi.psnger"
RIDE_CMP="$DIDI_PKG/com.didi.ride.ui.activity.RideHomeEntranceActivity"
FLAG_FILE="/sdcard/Android/data/$PKG/files/task_finished.flag"
CONFIRM_FILE="/sdcard/Android/data/$PKG/files/unlock_confirmed.flag"

SOURCE="${1:-KernelSU模块}"
BODY="${2:-【滴滴青桔】还车提醒：检测到您的车辆已静止较长时间但未还车，目前仍在计费。}"

RUN_DIR="/dev/didibikereturn-watcher"
mkdir -p "$STATE_DIR" "$RUN_DIR"
log() {
  echo "[$(date '+%Y-%m-%d %H:%M:%S')] $*" >> "$LOG_FILE"
}

is_screen_locked() {
  POWER_STATE="$(dumpsys power 2>/dev/null | grep -m 1 'mWakefulness=')"
  case "$POWER_STATE" in
    *Asleep*|*Dozing*) return 0 ;;
  esac
  # 兼容 Android 10~16 / HyperOS 3：新版在 dumpsys window policy 输出 mIsShowing=true / showing=true
  WIN_LOCK="$(dumpsys window policy 2>/dev/null | grep -E 'mShowingLockscreen=true|isStatusBarKeyguard=true|mDreamingLockscreen=true|mIsShowing=true|^[[:space:]]*showing=true' | head -n 1)"
  [ -n "$WIN_LOCK" ] && return 0
  # 兜底校验主用户 (id=0) 的 Trust 锁定状态
  TRUST_LOCK="$(dumpsys trust 2>/dev/null | grep -E '\(id=0,.*deviceLocked=1' | head -n 1)"
  [ -n "$TRUST_LOCK" ] && return 0
  return 1
}

didi_in_foreground() {
  dumpsys activity activities 2>/dev/null | grep -m 1 -E 'topResumedActivity|mResumedActivity' | grep -q "$DIDI_PKG"
}

launch_qingju_as_root() {
  if ! pidof "$DIDI_PKG" >/dev/null 2>&1; then
    log "滴滴未运行，先以 root 冷启动主进程..."
    monkey -p "$DIDI_PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
    sleep 4
  fi
  am start -n "$RIDE_CMP" >/dev/null 2>&1
  # 校验滴滴是否真正到了前台，未到则最多补拉 2 次（应对冷启动框架未就绪或被锁屏动画吞掉）
  TRY=0
  while [ "$TRY" -lt 2 ]; do
    sleep 3
    if didi_in_foreground; then
      return 0
    fi
    TRY=$((TRY + 1))
    log "滴滴尚未到前台，第 $TRY 次补拉青桔入口"
    am start -n "$RIDE_CMP" >/dev/null 2>&1
  done
}

restore_temp_a11y() {
  NOW_A11Y="$(settings get secure enabled_accessibility_services 2>/dev/null | tr -d '\r')"
  NEW_A11Y=""
  OLD_IFS="$IFS"
  IFS=":"
  for item in $NOW_A11Y; do
    [ -z "$item" ] && continue
    [ "$item" = "$A11Y_CMP" ] && continue
    if [ -z "$NEW_A11Y" ]; then
      NEW_A11Y="$item"
    else
      NEW_A11Y="$NEW_A11Y:$item"
    fi
  done
  IFS="$OLD_IFS"
  if [ -z "$NEW_A11Y" ]; then
    settings delete secure enabled_accessibility_services
  else
    settings put secure enabled_accessibility_services "$NEW_A11Y"
  fi
}

if ! pm path "$PKG" >/dev/null 2>&1; then
  log "错误：未安装 $PKG，无法拉起自动还车"
  exit 1
fi

# 防重：模块短信监听与 App 通知监听可能对同一条短信各触发一次，90 秒内只执行一次
NOW_TRIG="$(date +%s)"
LAST_TRIG="$(cat "$RUN_DIR/last_trigger_ts" 2>/dev/null)"
[ -z "$LAST_TRIG" ] && LAST_TRIG=0
if [ $((NOW_TRIG - LAST_TRIG)) -lt 90 ]; then
  log "90 秒内已处理过同一提醒，忽略重复触发($SOURCE)"
  exit 0
fi
echo "$NOW_TRIG" > "$RUN_DIR/last_trigger_ts"

rm -f "$FLAG_FILE" "$CONFIRM_FILE" 2>/dev/null

APP_UID="$(stat -c %u /data/data/$PKG 2>/dev/null)"

# 兼容 Android 12~16 / HyperOS 3 的 UID 级与 PID 级 cgroup.freeze 路径，防止 SmartPower 冻结闹铃或无障碍
unfreeze_app() {
  [ -z "$APP_UID" ] && return
  for f in \
    "/sys/fs/cgroup/uid_$APP_UID/cgroup.freeze" \
    "/sys/fs/cgroup/uid_$APP_UID"/pid_*/cgroup.freeze \
    "/sys/fs/cgroup/apps/uid_$APP_UID/cgroup.freeze" \
    "/sys/fs/cgroup/apps/uid_$APP_UID"/pid_*/cgroup.freeze
  do
    [ -w "$f" ] && echo 0 > "$f" 2>/dev/null
  done
}

# 防止 HyperOS SmartPower 在任务执行那十几秒内将刚唤醒的后台进程冻结（无需保活通知）
unfreeze_app
dumpsys deviceidle whitelist "+$PKG" >/dev/null 2>&1
cmd deviceidle tempwhitelist -d 90000 "$PKG" >/dev/null 2>&1
am set-standby-bucket "$PKG" active >/dev/null 2>&1
appops set "$PKG" RUN_ANY_IN_BACKGROUND allow 2>/dev/null
appops set "$PKG" RUN_IN_BACKGROUND allow 2>/dev/null
appops set "$PKG" 10021 allow 2>/dev/null
appops set "$PKG" USE_FULL_SCREEN_INTENT allow 2>/dev/null

# 若未安装滴滴出行：直接唤醒 App 发出“未安装滴滴出行”报错通知，不临时开启无障碍
if ! pm path "$DIDI_PKG" >/dev/null 2>&1; then
  log "前置校验失败：未安装滴滴出行($DIDI_PKG)，通知 App 报错并中止"
  am broadcast \
    -a "$PKG.ACTION_MODULE_TRIGGER" \
    -n "$PKG/.ExternalTriggerReceiver" \
    --include-stopped-packages \
    --es source "$SOURCE" \
    --es body "$BODY" \
    --ez ephemeral true \
    --ez didi_prelaunched false \
    --ez force true >/dev/null 2>&1
  exit 0
fi

# 检查是否原本已启用本应用无障碍，未启用则临时开启，结束后自动摘除
CUR_A11Y="$(settings get secure enabled_accessibility_services 2>/dev/null | tr -d '\r')"
TEMP_A11Y=0
case ":$CUR_A11Y:" in
  *":$A11Y_CMP:"*)
    TEMP_A11Y=0
    ;;
  *)
    TEMP_A11Y=1
    appops set "$PKG" ACCESS_RESTRICTED_SETTINGS allow 2>/dev/null
    if [ -z "$CUR_A11Y" ] || [ "$CUR_A11Y" = "null" ]; then
      NEXT_A11Y="$A11Y_CMP"
    else
      NEXT_A11Y="$CUR_A11Y:$A11Y_CMP"
    fi
    settings put secure enabled_accessibility_services "$NEXT_A11Y"
    settings put secure accessibility_enabled 1
    log "已临时启用无障碍服务（任务完成后将自动摘除恢复原状）"
    ;;
esac

RUNNER='
  if [ "$1" = "locked" ]; then
    log "设备处于锁屏/息屏状态 -> 唤醒 App 强提醒，由模块监测解锁（无保活通知）"
    unfreeze_app
    am broadcast \
      -a "$PKG.ACTION_MODULE_TRIGGER" \
      -n "$PKG/.ExternalTriggerReceiver" \
      --include-stopped-packages \
      --es source "$SOURCE" \
      --es body "$BODY" \
      --ez ephemeral true \
      --ez didi_prelaunched false \
      --ez force true >/dev/null 2>&1

    # 等待用户解锁或取消（最长 30 分钟）；前 45 秒持续防冻结，确保口袋闹铃响满不被 SmartPower 掐断
    WAIT_UNLOCK=0
    UNLOCKED=0
    while [ "$WAIT_UNLOCK" -lt 1800 ]; do
      if [ -f "$FLAG_FILE" ]; then
        log "检测到用户取消或已完成，终止解锁等待"
        break
      fi
      if ! is_screen_locked; then
        UNLOCKED=1
        break
      fi
      if [ "$WAIT_UNLOCK" -lt 45 ]; then
        unfreeze_app
        sleep 1
        WAIT_UNLOCK=$((WAIT_UNLOCK + 1))
      else
        sleep 2
        WAIT_UNLOCK=$((WAIT_UNLOCK + 2))
      fi
    done

    if [ "$UNLOCKED" = "1" ] && [ ! -f "$FLAG_FILE" ]; then
      log "检测到屏幕已解锁 -> 弹出 3 秒可取消倒计时窗口"
      unfreeze_app
      rm -f "$CONFIRM_FILE" 2>/dev/null
      am start -n "$PKG/.UnlockConfirmActivity" \
        --es source "$SOURCE" \
        --ez from_module true \
        --ez ephemeral true >/dev/null 2>&1

      # 等待用户 3 秒倒计时确认或取消（最长等 10 秒防止弹窗被意外关闭）
      WAIT_CFM=0
      CONFIRMED=0
      while [ "$WAIT_CFM" -lt 10 ]; do
        unfreeze_app
        if [ -f "$FLAG_FILE" ]; then
          log "用户在 3 秒倒计时内取消了自动还车"
          break
        fi
        if [ -f "$CONFIRM_FILE" ]; then
          CONFIRMED=1
          break
        fi
        sleep 1
        WAIT_CFM=$((WAIT_CFM + 1))
      done

      if [ "$CONFIRMED" = "1" ] && [ ! -f "$FLAG_FILE" ]; then
        log "3 秒确认通过 -> 以 root 两步直达青桔页并唤醒 App 接管点击"
        unfreeze_app
        am broadcast \
          -a "$PKG.ACTION_MODULE_TRIGGER" \
          -n "$PKG/.ExternalTriggerReceiver" \
          --include-stopped-packages \
          --es source "解锁确认-$SOURCE" \
          --es body "$BODY" \
          --ez ephemeral true \
          --ez didi_prelaunched true \
          --ez force true >/dev/null 2>&1
        launch_qingju_as_root
      fi
    fi
  else
    log "设备已亮屏解锁 -> 先前台唤醒免冻结，再 Root 两步直达青桔页并接管点击"
    unfreeze_app
    am start -n "$PKG/.MainActivity" >/dev/null 2>&1
    sleep 0.8
    unfreeze_app
    am broadcast \
      -a "$PKG.ACTION_MODULE_TRIGGER" \
      -n "$PKG/.ExternalTriggerReceiver" \
      --include-stopped-packages \
      --es source "$SOURCE" \
      --es body "$BODY" \
      --ez ephemeral true \
      --ez didi_prelaunched true \
      --ez force true >/dev/null 2>&1
    launch_qingju_as_root
  fi

  # 等待任务完成标记（最长 55 秒），每秒同时解冻 UID 级与 PID 级 cgroup.freeze（彻底零保活通知且不断流）
  ELAPSED=0
  while [ "$ELAPSED" -lt 55 ]; do
    unfreeze_app
    if [ -f "$FLAG_FILE" ]; then
      sleep 2
      break
    fi
    sleep 1
    ELAPSED=$((ELAPSED + 1))
  done

  if [ "$TEMP_A11Y" = "1" ]; then
    restore_temp_a11y
    log "收尾完成（耗时 ${ELAPSED}s）：已自动摘除临时无障碍服务，恢复零常驻状态"
  fi
'

MODE="unlocked"
if is_screen_locked; then
  MODE="locked"
fi

(
  set -- "$MODE"
  eval "$RUNNER"
) </dev/null >/dev/null 2>&1 &
