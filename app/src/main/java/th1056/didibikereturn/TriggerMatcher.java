package th1056.didibikereturn;

import android.content.Context;

/**
 * 滴滴青桔“还车提醒”短信/通知文案匹配与防重去抖。
 * 实测历史短信的 1068/1069 发件号段每次会变化，但正文固定包含：
 * “【滴滴青桔】还车提醒：检测到您的车辆已静止较长时间但未还车，目前仍在计费。若您已使用完毕，请尽快前往APP结束订单，避免额外费用。”
 */
public final class TriggerMatcher {
    private static final long DEDUP_WINDOW_MS = 90_000L; // 90 秒内防重复触发

    private TriggerMatcher() {}

    public static boolean matchesReminderText(String text) {
        return BikeDecisionRules.matchesReminderText(text);
    }

    public static synchronized boolean acquireTriggerSlot(Context ctx, boolean force) {
        long now = System.currentTimeMillis();
        if (!force) {
            long last = Prefs.getLastTriggerTs(ctx);
            if (now - last < DEDUP_WINDOW_MS) {
                return false;
            }
        }
        Prefs.setLastTriggerTs(ctx, now);
        return true;
    }
}
