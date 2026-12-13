#!/system/bin/sh
MODDIR="${0%/*}"

# 兜底确保所有模块脚本具备可执行权限（防止手动拷贝或个别管理器未触发 customize.sh）
chmod 0755 "$MODDIR"/*.sh 2>/dev/null

# 等待 Android 系统启动完成
while [ "$(getprop sys.boot_completed)" != "1" ]; do
  sleep 2
done
sleep 5

# 文件级加密(FBE)下，开机后用户首次解锁前 /data/data 内的短信库不可见。
# 等待短信库目录出现（最长 6 小时），避免只监听到 user_de 副本而漏听真正收短信的库。
WAITED=0
while [ ! -d /data/data/com.android.providers.telephony/databases ] && [ "$WAITED" -lt 21600 ]; do
  sleep 5
  WAITED=$((WAITED + 5))
done

# 守护循环：每 2 分钟确认 inotifyd 存活并且监听目录完整，异常自动重启（watcher.sh 自身幂等）。
# 该循环 99.9% 时间处于 sleep，不占 CPU。
while true; do
  "$MODDIR/watcher.sh" </dev/null >/dev/null 2>&1
  sleep 120
done
