package th1056.didibikereturn;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * Root 辅助类：
 * 1. 检测当前设备是否已获取 su 权限；
 * 2. 使用实测验证通过的“两步法”直达滴滴青桔骑行页：
 *    先确保滴滴主进程启动（避免冷启动框架未初始化退回桌面），再以 root 拉起 RideHomeEntranceActivity。
 */
public final class RootHelper {
    public static final String DIDI_PKG = "com.sdu.didi.psnger";
    public static final String RIDE_ENTRANCE_CMP =
            "com.sdu.didi.psnger/com.didi.ride.ui.activity.RideHomeEntranceActivity";
    public static final String DIMINA_ACTIVITY = "com.didi.ride.dimina.DMActivity";

    private RootHelper() {}

    public static boolean isRootAvailable() {
        if (!AppFlavor.ENABLE_KERNELSU_MODE) return false;
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
            if (!p.waitFor(3, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return false;
            }
            if (p.exitValue() != 0) return false;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line = br.readLine();
                return line != null && line.contains("uid=0");
            }
        } catch (Throwable t) {
            return false;
        } finally {
            if (p != null) p.destroy();
        }
    }

    public static boolean execSu(String cmd, int timeoutSec) {
        if (!AppFlavor.ENABLE_KERNELSU_MODE) return false;
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0;
        } catch (Throwable t) {
            return false;
        } finally {
            if (p != null) p.destroy();
        }
    }

    /**
     * 把触发交给已刷入的 Root 模块执行（兼容正式模块 ID 与早期原型模块 ID），成功返回 true。
     */
    public static boolean delegateToModule(Context ctx, String source, String body) {
        if (!AppFlavor.ENABLE_KERNELSU_MODE) return false;
        String safeSrc = shellQuote(source);
        String safeBody = shellQuote(body);
        String script = "for p in /data/adb/modules/didibikereturn-watcher /data/adb/modules/qingju-sms-watcher; do "
                + "if [ -x \"$p/trigger_return.sh\" ]; then \"$p/trigger_return.sh\" " + safeSrc + " " + safeBody
                + " </dev/null >/dev/null 2>&1; exit 0; fi; done; exit 3";
        return execSu(script, 10);
    }

    private static String shellQuote(String s) {
        if (s == null) s = "";
        String t = s.replace('\n', ' ').replace('\r', ' ').replace("'", " ");
        return "'" + t + "'";
    }

    public static boolean isDidiProcessRunning() {
        return execSu("pidof " + DIDI_PKG + " >/dev/null 2>&1", 3);
    }

    public static boolean isDidiInstalled(Context ctx) {
        try {
            PackageManager pm = ctx.getPackageManager();
            pm.getPackageInfo(DIDI_PKG, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isNetworkAvailable(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * 标准方式拉起滴滴（免 Root 与 Root 模式冷启动都可复用）。
     */
    public static boolean launchDidiStandard(Context ctx) {
        try {
            Intent intent = ctx.getPackageManager().getLaunchIntentForPackage(DIDI_PKG);
            if (intent == null) {
                Prefs.appendLog(ctx, "错误：未找到滴滴出行(" + DIDI_PKG + ")启动入口");
                return false;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            ctx.startActivity(intent);
            return true;
        } catch (Throwable t) {
            Prefs.appendLog(ctx, "拉起滴滴失败：" + t.getMessage());
            return false;
        }
    }

    /**
     * 在后台线程调用：Root 模式两步直达青桔骑行页。
     */
    public static boolean launchQingjuDirectViaRoot(Context ctx) {
        boolean running = isDidiProcessRunning();
        if (!running) {
            Prefs.appendLog(ctx, "Root模式：滴滴未在后台运行，先冷启动主进程...");
            if (!execSu("monkey -p " + DIDI_PKG + " -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1", 6)) {
                launchDidiStandard(ctx);
            }
            try {
                Thread.sleep(4200L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        } else {
            Prefs.appendLog(ctx, "Root模式：滴滴已在运行，直接拉起青桔入口");
        }

        boolean ok = execSu("am start -n " + RIDE_ENTRANCE_CMP + " >/dev/null 2>&1", 6);
        if (!ok) {
            Prefs.appendLog(ctx, "Root直达命令失败，降级使用标准方式拉起滴滴");
            return launchDidiStandard(ctx);
        }
        return true;
    }
}
