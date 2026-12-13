package th1056.didibikereturn;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

/**
 * 自动还车总调度中枢：
 * - KernelSU 模式（keepAliveMode=false）：全程不启动前台保活通知，由 KernelSU 模块内核监听短信与解锁；
 * - 免 Root 模式（keepAliveMode=true）：由前台保活服务动态监听屏幕解锁；
 * - 锁屏收到提醒：响铃震动强提醒，解锁后弹出 3 秒可取消倒计时窗口（UnlockConfirmActivity），3 秒后默认运行；
 * - 前置校验：触发前校验滴滴是否已安装、网络是否可用，异常时立即发明确报错通知并终止。
 */
public final class ReturnCoordinator {
    private ReturnCoordinator() {}

    public static void ensureMonitorServiceRunning(Context ctx) {
        // KernelSU 模式下彻底不启用常驻通知保活
        if (!Prefs.isEnabled(ctx) || !Prefs.isKeepAliveMode(ctx)) {
            stopMonitorCompletely(ctx);
            return;
        }
        try {
            Intent svc = new Intent(ctx, MonitorForegroundService.class);
            ctx.startForegroundService(svc);
        } catch (Throwable t) {
            Prefs.appendLog(ctx, "启动前台监听服务受限：" + t.getMessage());
        }
    }

    public static void stopMonitorCompletely(Context ctx) {
        try {
            ctx.stopService(new Intent(ctx, MonitorForegroundService.class));
        } catch (Throwable ignored) {}
        NotificationHelper.cancelMonitorNotification(ctx);
    }

    public static void stopMonitorIfNotKeepAlive(Context ctx) {
        if (!Prefs.isKeepAliveMode(ctx)) {
            stopMonitorCompletely(ctx);
        }
    }

    public static void reportPrecheckError(Context ctx, String title, String detail) {
        Context app = ctx.getApplicationContext();
        Prefs.setPendingReturn(app, false, "", false);
        Prefs.clearPendingA11yRun(app);
        NotificationHelper.cancelLockScreenAlert(app);
        Prefs.appendLog(app, "[报错] " + title + " - " + detail);
        NotificationHelper.showResultNotification(app, title, detail);
        AutoReturnAccessibilityService.writeTaskFinishedFlag(app, title);
        stopMonitorIfNotKeepAlive(app);
    }

    public static void onTriggerReceived(Context ctx, String source, String body, boolean force) {
        onExternalModuleTrigger(ctx, source, body, force, !Prefs.isKeepAliveMode(ctx), false);
    }

    public static void onExternalModuleTrigger(
            Context ctx, String source, String body, boolean force,
            boolean ephemeral, boolean didiPrelaunched) {
        onExternalModuleTrigger(ctx, source, body, force, ephemeral, didiPrelaunched, false);
    }

    public static void onExternalModuleTrigger(
            Context ctx, String source, String body, boolean force,
            boolean ephemeral, boolean didiPrelaunched, boolean fromModule) {
        Context app = ctx.getApplicationContext();
        if (!force && !Prefs.isEnabled(app)) {
            Prefs.appendLog(app, "总开关已关闭，忽略来源[" + source + "]的提醒");
            return;
        }
        if (!TriggerMatcher.acquireTriggerSlot(app, force)) {
            Prefs.appendLog(app, "90秒防重窗口内，忽略重复触发[" + source + "]");
            return;
        }

        // 前置校验 1：是否已安装滴滴出行
        if (!RootHelper.isDidiInstalled(app)) {
            reportPrecheckError(
                    app,
                    "无法自动还车：未安装滴滴出行",
                    "未检测到滴滴出行（com.sdu.didi.psnger），请先安装并登录滴滴出行后再使用。");
            return;
        }

        // 前置校验 2：是否有网络连接
        if (!RootHelper.isNetworkAvailable(app)) {
            reportPrecheckError(
                    app,
                    "无法自动还车：当前无网络连接",
                    "检测到手机处于断网或飞行模式，无法访问滴滴青桔结束订单，请联网后手动还车。");
            return;
        }

        String preview = body == null ? "" : body.replace('\n', ' ');
        if (preview.length() > 48) preview = preview.substring(0, 48) + "...";
        Prefs.appendLog(app, "命中还车提醒[" + source + "]：" + preview);

        // KernelSU 模式下由 App 自己（通知监听/手动模拟）收到的提醒，统一交给 Root 模块执行：
        // 模块以 uid=0 拉起滴滴（免疫后台启动限制）、处理锁屏解锁监听、防 SmartPower 冻结。
        if (!fromModule && AppFlavor.ENABLE_KERNELSU_MODE && !Prefs.isKeepAliveMode(app)) {
            final String src = source;
            final String bd = body == null ? "" : body;
            final boolean eph = ephemeral;
            final boolean prelaunched = didiPrelaunched;
            new Thread(() -> {
                boolean delegated = RootHelper.delegateToModule(app, src, bd);
                if (delegated) {
                    Prefs.appendLog(app, "已交由 KernelSU 模块执行还车流程[" + src + "]");
                } else {
                    Prefs.appendLog(app, "未找到可用的 KernelSU 模块，改由 App 本地流程执行");
                    new Handler(Looper.getMainLooper()).post(
                            () -> proceedLocal(app, src, eph, prelaunched, false));
                }
            }, "delegate-to-module").start();
            return;
        }
        proceedLocal(app, source, ephemeral, didiPrelaunched, fromModule);
    }

    private static void proceedLocal(
            Context app, String source, boolean ephemeral, boolean didiPrelaunched, boolean fromModule) {
        if (isDeviceLockedOrScreenOff(app)) {
            Prefs.setPendingReturn(app, true, source, ephemeral, fromModule);
            Prefs.appendLog(app, "当前处于锁屏/息屏状态 -> 触发强响铃震动提醒，解锁后将倒计时 3 秒自动还车");
            // 仅免 Root 模式需要前台服务监听解锁；KernelSU 模式由模块内核协程监听，不挂常驻通知
            if (Prefs.isKeepAliveMode(app)) {
                ensureMonitorServiceRunning(app);
            }
            NotificationHelper.showLockScreenUrgentAlert(app, source);
            wakeScreenBriefly(app);
        } else {
            Prefs.setPendingReturn(app, false, "", false);
            NotificationHelper.cancelLockScreenAlert(app);
            executeNowWithOptions(app, source, didiPrelaunched, ephemeral);
        }
    }

    /**
     * 解锁屏幕时调用（免 Root 模式通过 ACTION_USER_PRESENT / 无障碍触发）：
     * 弹出 3 秒可取消倒计时提示框，3 秒内可取消，3 秒后默认运行。
     */
    public static void onDeviceUnlocked(Context ctx) {
        Context app = ctx.getApplicationContext();
        AlarmAlertPlayer.stop(app);
        if (!Prefs.hasValidPendingReturn(app)) return;
        String reason = Prefs.getPendingReason(app);
        boolean ephemeral = Prefs.isPendingEphemeral(app);
        boolean fromModule = Prefs.isPendingFromModule(app);
        Prefs.setPendingReturn(app, false, "", false);
        NotificationHelper.cancelLockScreenAlert(app);

        // 仅当本次提醒确由 KernelSU 模块发起时，才交给模块拉起 3 秒确认弹窗，避免重复弹出
        if (fromModule) {
            Prefs.appendLog(app, "屏幕已解锁，交由 KernelSU 模块拉起 3 秒确认弹窗");
            return;
        }

        Prefs.appendLog(app, "检测到屏幕已解锁 -> 弹出 3 秒可取消倒计时(" + reason + ")");
        // 若免 Root 手机未授予悬浮窗权限，部分 Android 14+ 机型会静默拦截后台 startActivity，
        // 同步发一条高优先级行动通知作为 100% 豁免 BAL 的兜底入口
        if (!android.provider.Settings.canDrawOverlays(app)) {
            NotificationHelper.showManualFallbackNotification(app, reason);
        }
        try {
            Intent confirm = new Intent(app, UnlockConfirmActivity.class);
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            confirm.putExtra("source", reason);
            confirm.putExtra("from_module", false);
            confirm.putExtra("ephemeral", ephemeral);
            app.startActivity(confirm);
        } catch (Throwable t) {
            Prefs.appendLog(app, "后台弹出解锁倒计时受限(" + t.getMessage() + ")，已发横幅通知兜底");
            NotificationHelper.showManualFallbackNotification(app, reason);
        }
    }

    public static void cancelPendingTask(Context ctx) {
        Context app = ctx.getApplicationContext();
        Prefs.setPendingReturn(app, false, "", false);
        Prefs.clearPendingA11yRun(app);
        NotificationHelper.cancelLockScreenAlert(app);
        stopMonitorIfNotKeepAlive(app);
        AutoReturnAccessibilityService svc = AutoReturnAccessibilityService.getInstance();
        if (svc != null) {
            svc.cancelActiveTask("用户手动取消");
        }
        AutoReturnAccessibilityService.writeTaskFinishedFlag(app, "用户手动取消");
        Prefs.appendLog(app, "用户已取消待执行的自动还车任务");
    }

    public static void executeNow(Context ctx, String triggerSource) {
        executeNowWithOptions(ctx, triggerSource, false, !Prefs.isKeepAliveMode(ctx));
    }

    public static void executeNowWithOptions(
            Context ctx, String triggerSource, boolean didiPrelaunched, boolean ephemeral) {
        Context app = ctx.getApplicationContext();
        if (!RootHelper.isDidiInstalled(app)) {
            reportPrecheckError(
                    app,
                    "无法自动还车：未安装滴滴出行",
                    "未检测到滴滴出行 App，请先安装并登录后再使用。");
            return;
        }
        AutoReturnAccessibilityService a11y = AutoReturnAccessibilityService.getInstance();
        if (a11y == null) {
            if (didiPrelaunched || !Prefs.isKeepAliveMode(app)) {
                // KernelSU 模块按需启用无障碍时可能有 0.5~2s 绑定延迟，挂起等待无缝接管
                Prefs.setPendingA11yRun(app, triggerSource, didiPrelaunched, ephemeral);
                Prefs.appendLog(app, "无障碍服务正在连接，已挂起等待接管(" + triggerSource + ")");
            } else {
                // 免 Root 模式且未开启无障碍：直接清晰报错并尝试打开滴滴让用户手动还车
                reportPrecheckError(
                        app,
                        "无法自动点击还车：无障碍服务未开启",
                        "已收到青桔还车提醒并尝试打开滴滴，但「青桔自动还车无障碍」未启用，请先手动还车并在系统设置中开启无障碍。");
                launchDidiOnly(app);
            }
            return;
        }
        Prefs.clearPendingA11yRun(app);
        a11y.startAutoReturnTask(triggerSource, didiPrelaunched, ephemeral);
    }

    private static void launchDidiOnly(Context app) {
        new Thread(() -> {
            if (Prefs.isUseRoot(app) && RootHelper.isRootAvailable()) {
                RootHelper.launchQingjuDirectViaRoot(app);
            } else {
                RootHelper.launchDidiStandard(app);
            }
        }, "didi-launch-only").start();
    }

    public static boolean isDeviceLockedOrScreenOff(Context ctx) {
        KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        boolean locked = km != null && km.isKeyguardLocked();
        boolean screenOff = pm != null && !pm.isInteractive();
        return locked || screenOff;
    }

    @SuppressWarnings("deprecation")
    private static void wakeScreenBriefly(Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                PowerManager.WakeLock wl = pm.newWakeLock(
                        PowerManager.FULL_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP | PowerManager.ON_AFTER_RELEASE,
                        "DidiBikeReturn:WakeAlert");
                wl.acquire(6000L);
            }
        } catch (Throwable ignored) {}
    }
}
