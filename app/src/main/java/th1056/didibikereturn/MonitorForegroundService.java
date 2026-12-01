package th1056.didibikereturn;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * 前台保活服务：
 * Android 8.0+ 要求 ACTION_USER_PRESENT（用户解锁屏幕广播）必须动态注册，
 * 因此由本常驻服务维护解锁监听，保证锁屏收到短信后一旦解锁即可零延迟拉起滴滴还车。
 */
public class MonitorForegroundService extends Service {
    private boolean receiverRegistered = false;

    private final BroadcastReceiver unlockReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            if (Intent.ACTION_USER_PRESENT.equals(intent.getAction())) {
                ReturnCoordinator.onDeviceUnlocked(context);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        startForegroundCompat("等待滴滴青桔还车提醒...");
        if (!receiverRegistered) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_USER_PRESENT);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(unlockReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(unlockReceiver, filter);
            }
            receiverRegistered = true;
        }
    }

    private void startForegroundCompat(String text) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                    NotificationHelper.NOTIF_ID_MONITOR,
                    NotificationHelper.buildMonitorNotification(this, text),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(
                    NotificationHelper.NOTIF_ID_MONITOR,
                    NotificationHelper.buildMonitorNotification(this, text));
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // KernelSU 模式（keepAliveMode=false）绝不运行常驻保活通知
        if (!Prefs.isEnabled(this) || !Prefs.isKeepAliveMode(this)) {
            stopSelf();
            NotificationHelper.cancelMonitorNotification(this);
            return START_NOT_STICKY;
        }
        startForegroundCompat("免 Root 模式监听中（等待滴滴青桔提醒）");
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (receiverRegistered) {
            try {
                unregisterReceiver(unlockReceiver);
            } catch (Throwable ignored) {}
            receiverRegistered = false;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
