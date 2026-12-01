package th1056.didibikereturn;

import android.Manifest;
import android.app.Notification;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Telephony;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.Locale;

/**
 * 通知栏监听引擎（免 Root 通用主力通道 + 国产 ROM 隐私隐藏自动回查短信库）：
 * 1. 直接匹配系统短信/滴滴通知正文；
 * 2. 若国产 ROM（华为/荣耀/OPPO/vivo/小米）开启了短信隐私隐藏导致通知栏看不到正文，
 *    在拥有 READ_SMS 权限时延迟 1 秒自动回查一次收件箱最新 1 条 3 分钟内的短信，彻底消除盲区。
 */
public class BikeNotificationListenerService extends NotificationListenerService {
    private static final long SMS_LOOKBACK_MS = 180_000L;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        Prefs.appendLog(this, "通知监听服务已连接");
        ReturnCoordinator.ensureMonitorServiceRunning(this);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        String pkg = sbn.getPackageName();
        if (pkg == null || pkg.equals(getPackageName())) {
            return; // 严禁响应自身发出的通知
        }
        Notification notif = sbn.getNotification();
        if (notif == null) return;
        Bundle extras = notif.extras;

        StringBuilder sb = new StringBuilder();
        if (extras != null) {
            appendExtra(sb, extras.getCharSequence(Notification.EXTRA_TITLE));
            appendExtra(sb, extras.getCharSequence(Notification.EXTRA_TEXT));
            appendExtra(sb, extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
            appendExtra(sb, extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
        }
        if (notif.tickerText != null) {
            appendExtra(sb, notif.tickerText);
        }

        String fullText = sb.toString();
        if (TriggerMatcher.matchesReminderText(fullText)) {
            ReturnCoordinator.onTriggerReceived(this, "通知-" + pkg, fullText, false);
            return;
        }

        // 若是短信应用通知且正文可能被国产 ROM 隐私策略折叠隐藏，自动延迟 1 秒回查短信收件箱
        if (isLikelySmsPackage(pkg) && mightBeRedactedSms(fullText)) {
            scheduleInboxFallbackCheck(pkg);
        }
    }

    private boolean isLikelySmsPackage(String pkg) {
        String p = pkg.toLowerCase(Locale.ROOT);
        return p.contains("mms") || p.contains("messaging") || p.contains(".sms");
    }

    private boolean mightBeRedactedSms(String text) {
        if (text == null || text.trim().isEmpty()) return true;
        return text.contains("新短信") || text.contains("条信息") || text.contains("新消息")
                || text.contains("隐藏") || text.contains("敏感") || text.length() <= 16;
    }

    private void scheduleInboxFallbackCheck(String sourcePkg) {
        if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        handler.postDelayed(() -> new Thread(() -> checkLatestInboxSms(sourcePkg), "sms-fallback").start(), 1000L);
    }

    private void checkLatestInboxSms(String sourcePkg) {
        Cursor c = null;
        try {
            c = getContentResolver().query(
                    Telephony.Sms.Inbox.CONTENT_URI,
                    new String[]{Telephony.Sms.DATE, Telephony.Sms.BODY},
                    null, null,
                    Telephony.Sms.DATE + " DESC LIMIT 1");
            if (c != null && c.moveToFirst()) {
                long dateMs = c.getLong(0);
                String body = c.getString(1);
                long diff = System.currentTimeMillis() - dateMs;
                if (diff >= -60_000L && diff <= SMS_LOOKBACK_MS && TriggerMatcher.matchesReminderText(body)) {
                    Prefs.appendLog(this, "通知正文被系统隐藏，已通过短信库回查命中青桔提醒(" + sourcePkg + ")");
                    ReturnCoordinator.onTriggerReceived(this, "短信回查-" + sourcePkg, body, false);
                }
            }
        } catch (Throwable t) {
            Prefs.appendLog(this, "回查短信库失败：" + t.getMessage());
        } finally {
            if (c != null) c.close();
        }
    }

    private static void appendExtra(StringBuilder sb, CharSequence cs) {
        if (cs == null) return;
        String s = cs.toString().trim();
        if (!s.isEmpty()) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(s);
        }
    }
}
