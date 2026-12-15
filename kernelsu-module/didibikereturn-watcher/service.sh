#!/system/bin/sh
# 开机引导脚本：等待系统启动与 FBE CE 短信库解密就绪后，用 exec 直接将自身替换为单实例 inotifyd
# 彻底消除常驻 sh 进程与定时轮询循环（开机完成后 ps 中零 service.sh 残留）
MODDIR="${0%/*}"
DB_FILE="/data/data/com.android.providers.telephony/databases/mmssms.db"

# 兜底确保所有模块脚本具备可执行权限（防止手动拷贝或个别管理器未触发 customize.sh）
chmod 0755 "$MODDIR"/*.sh 2>/dev/null

# 等待 Android 系统启动完成
while [ "$(getprop sys.boot_completed)" != "1" ]; do
  sleep 2
done

# 文件级加密(FBE)下，开机首次解锁前 /data/data 内的 CE 短信库不可读。
# 低频等待 mmssms.db 可读（最长 6 小时），避免早于解锁导致监听失败。
WAITED=0
while [ ! -r "$DB_FILE" ] && [ "$WAITED" -lt 21600 ]; do
  sleep 5
  WAITED=$((WAITED + 5))
done

[ -r "$DB_FILE" ] || exit 1

# 直接原地替换为单实例 inotifyd 监听进程（0 常驻 sh）
exec "$MODDIR/watcher.sh" --exec </dev/null >/dev/null 2>&1
