package th1056.didibikereturn;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;

/**
 * 通知通道与锁屏强提醒（响铃 + 震动 + 全屏唤醒）管理。
 */
public final class NotificationHelper {
    public static final String CHANNEL_MONITOR = "monitor_keepalive";
    public static final String CHANNEL_ALERT = "lockscreen_urgent_alert";
    public static final String CHANNEL_RESULT = "return_result";

    public static final int NOTIF_ID_MONITOR = 1001;
    public static final int NOTIF_ID_ALERT = 1002;
    public static final int NOTIF_ID_RESULT = 1003;
    public static final int NOTIF_ID_FALLBACK_ACTION = 1004;

    private NotificationHelper() {}

    public static void ensureChannels(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        NotificationChannel monitor = new NotificationChannel(
                CHANNEL_MONITOR, "后台监听保活", NotificationManager.IMPORTANCE_LOW);
        monitor.setDescription("维持解锁广播监听，确保锁屏收到青桔提醒后解锁即自动还车");
        monitor.setShowBadge(false);
        nm.createNotificationChannel(monitor);

        NotificationChannel alert = new NotificationChannel(
                CHANNEL_ALERT, "青桔未还车强提醒（锁屏闹钟级）", NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("手机锁屏时收到滴滴青桔还车提醒，触发强响铃与震动，解锁后立即自动还车");
        alert.enableVibration(true);
        alert.setVibrationPattern(new long[]{0, 600, 250, 600, 250, 800});
        alert.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        alert.setBypassDnd(true);
        Uri alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (alarmSound == null) {
            alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        }
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        alert.setSound(alarmSound, attrs);
        nm.createNotificationChannel(alert);

        NotificationChannel result = new NotificationChannel(
                CHANNEL_RESULT, "自动还车结果通知", NotificationManager.IMPORTANCE_HIGH);
        result.setDescription("汇报自动还车成功、无进行中订单或异常需要人工处理");
        nm.createNotificationChannel(result);
    }

    public static Notification buildMonitorNotification(Context ctx, String statusText) {
        ensureChannels(ctx);
        Intent openIntent = new Intent(ctx, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                ctx, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(ctx, CHANNEL_MONITOR)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("青桔自动还车监听中")
                .setContentText(statusText)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    public static void showLockScreenUrgentAlert(Context ctx, String sourceDesc) {
        ensureChannels(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        Intent fsIntent = new Intent(ctx, LockScreenAlertActivity.class);
        fsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        fsIntent.putExtra("source", sourceDesc);

        PendingIntent fullScreenPi = PendingIntent.getActivity(
                ctx, 201, fsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notif = new Notification.Builder(ctx, CHANNEL_ALERT)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("青桔单车尚未还车！请解锁手机")
                .setContentText("已收到还车提醒，解锁后将立即自动打开滴滴执行还车。")
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setFullScreenIntent(fullScreenPi, true)
                .setContentIntent(fullScreenPi)
                .build();

        nm.notify(NOTIF_ID_ALERT, notif);

        // 额外触发一次强震动，确保在静音/兜里也能察觉
        try {
            Vibrator vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (vib != null && vib.hasVibrator()) {
                vib.vibrate(VibrationEffect.createWaveform(
                        new long[]{0, 500, 200, 500, 200, 700}, -1));
            }
        } catch (Throwable ignored) {}
    }

    public static void cancelMonitorNotification(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(NOTIF_ID_MONITOR);
    }

    public static void cancelLockScreenAlert(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(NOTIF_ID_ALERT);
    }

    public static void showResultNotification(Context ctx, String title, String content) {
        ensureChannels(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        Intent openIntent = new Intent(ctx, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                ctx, 301, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notif = new Notification.Builder(ctx, CHANNEL_RESULT)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(content)
                .setStyle(new Notification.BigTextStyle().bigText(content))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        nm.notify(NOTIF_ID_RESULT, notif);
    }

    /**
     * 跨品牌 BAL 拦截兜底通知：
     * 当非 Root 手机未开悬浮窗权限、后台直接弹出 3 秒确认窗被系统拦截时，
     * 推送一条高优先级可点击横幅通知，用户点一下即可 100% 豁免 BAL 立刻拉起自动还车。
     */
    public static void showManualFallbackNotification(Context ctx, String source) {
        ensureChannels(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        Intent confirm = new Intent(ctx, UnlockConfirmActivity.class);
        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        confirm.putExtra("source", source);
        confirm.putExtra("from_module", false);
        confirm.putExtra("ephemeral", !Prefs.isKeepAliveMode(ctx));

        PendingIntent pi = PendingIntent.getActivity(
                ctx, 401, confirm,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notif = new Notification.Builder(ctx, CHANNEL_RESULT)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("青桔尚未还车 · 点此立即自动还车")
                .setContentText("本机未开悬浮窗权限导致后台弹窗受限，点此通知立即打开滴滴自动还车。")
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        nm.notify(NOTIF_ID_FALLBACK_ACTION, notif);
    }
}
