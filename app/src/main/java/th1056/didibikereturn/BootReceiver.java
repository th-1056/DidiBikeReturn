package th1056.didibikereturn;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 开机自启恢复前台监听服务。
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            if (Prefs.isEnabled(context) && Prefs.isKeepAliveMode(context)) {
                Prefs.appendLog(context, "设备重启完成，自动恢复青桔还车常驻监听服务");
                ReturnCoordinator.ensureMonitorServiceRunning(context);
            }
        }
    }
}
