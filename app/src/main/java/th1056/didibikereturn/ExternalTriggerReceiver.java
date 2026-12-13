package th1056.didibikereturn;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 接收来自 SukiSU Ultra 模块（didibikereturn-watcher）的按需唤醒广播。
 * 当系统处于零常驻模式时，平时 App 完全不运行；模块监测到青桔短信后发送此显式广播，
 * 系统瞬间拉起本进程接管自动还车或锁屏强提醒。
 */
public class ExternalTriggerReceiver extends BroadcastReceiver {
    public static final String ACTION_MODULE_TRIGGER =
            "th1056.didibikereturn.ACTION_MODULE_TRIGGER";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_MODULE_TRIGGER.equals(intent.getAction())) return;

        String source = intent.getStringExtra("source");
        if (source == null || source.trim().isEmpty()) source = "KernelSU模块";
        String body = intent.getStringExtra("body");
        if (body == null) body = "【滴滴青桔】还车提醒（由KernelSU模块按需唤醒）";
        boolean force = intent.getBooleanExtra("force", true);
        boolean ephemeral = intent.getBooleanExtra("ephemeral", true);
        boolean didiPrelaunched = intent.getBooleanExtra("didi_prelaunched", false);

        Prefs.appendLog(context, "收到外部模块按需唤醒[" + source + "] prelaunched=" + didiPrelaunched);
        ReturnCoordinator.onExternalModuleTrigger(context, source, body, force, ephemeral, didiPrelaunched, true);
    }
}
