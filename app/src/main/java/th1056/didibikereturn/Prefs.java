package th1056.didibikereturn;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 轻量配置与环形运行日志管理。
 */
public final class Prefs {
    private static final String PREF_NAME = "didi_bike_return_prefs";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_KEEP_ALIVE = "keep_alive_mode";
    private static final String KEY_USE_ROOT = "use_root";
    private static final String KEY_ROOT_INITIALIZED = "root_initialized";
    private static final String KEY_DRY_RUN = "dry_run";
    private static final String KEY_RETURN_KEYWORDS = "return_keywords";
    private static final String KEY_CONFIRM_KEYWORDS = "confirm_keywords";
    private static final String KEY_PENDING_RETURN = "pending_return";
    private static final String KEY_PENDING_TS = "pending_ts";
    private static final String KEY_PENDING_REASON = "pending_reason";
    private static final String KEY_PENDING_EPHEMERAL = "pending_ephemeral";
    private static final String KEY_PENDING_FROM_MODULE = "pending_from_module";
    private static final String KEY_PENDING_A11Y_RUN = "pending_a11y_run";
    private static final String KEY_PENDING_A11Y_TS = "pending_a11y_ts";
    private static final String KEY_PENDING_A11Y_SRC = "pending_a11y_src";
    private static final String KEY_PENDING_A11Y_PRELAUNCHED = "pending_a11y_prelaunched";
    private static final String KEY_PENDING_A11Y_EPHEMERAL = "pending_a11y_ephemeral";
    private static final String KEY_LAST_TRIGGER_TS = "last_trigger_ts";
    private static final String KEY_LOGS = "logs";
    private static final String KEY_LAST_DUMP = "last_dump";

    public static final String DEFAULT_RETURN_KEYWORDS =
            "立即还车,一键还车,我要还车,结束用车,关锁还车,确认还车,还车";
    public static final String DEFAULT_CONFIRM_KEYWORDS =
            "确认还车,确定还车,继续还车,确认结束,仍要还车,确定";

    private static final int MAX_LOG_CHARS = 16000;
    private static final long PENDING_TTL_MS = 30L * 60L * 1000L; // 30 分钟内解锁自动执行

    private Prefs() {}

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context ctx) {
        return sp(ctx).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        sp(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    /**
     * true = 免 Root 独立常驻模式（维持前台保活服务与通知监听）；
     * false = SukiSU 模块按需唤醒模式（平时零常驻、状态栏无图标）。
     */
    public static boolean isKeepAliveMode(Context ctx) {
        return sp(ctx).getBoolean(KEY_KEEP_ALIVE, true);
    }

    public static void setKeepAliveMode(Context ctx, boolean keepAlive) {
        sp(ctx).edit().putBoolean(KEY_KEEP_ALIVE, keepAlive).apply();
    }

    public static boolean isRootInitialized(Context ctx) {
        return sp(ctx).getBoolean(KEY_ROOT_INITIALIZED, false);
    }

    public static boolean isUseRoot(Context ctx) {
        return sp(ctx).getBoolean(KEY_USE_ROOT, false);
    }

    public static void setUseRoot(Context ctx, boolean useRoot) {
        sp(ctx).edit()
                .putBoolean(KEY_USE_ROOT, useRoot)
                .putBoolean(KEY_ROOT_INITIALIZED, true)
                .apply();
    }

    public static boolean isDryRun(Context ctx) {
        return sp(ctx).getBoolean(KEY_DRY_RUN, false);
    }

    public static void setDryRun(Context ctx, boolean dryRun) {
        sp(ctx).edit().putBoolean(KEY_DRY_RUN, dryRun).apply();
    }

    public static String getReturnKeywordsRaw(Context ctx) {
        return sp(ctx).getString(KEY_RETURN_KEYWORDS, DEFAULT_RETURN_KEYWORDS);
    }

    public static void setReturnKeywordsRaw(Context ctx, String raw) {
        String value = (raw == null || raw.trim().isEmpty()) ? DEFAULT_RETURN_KEYWORDS : raw.trim();
        sp(ctx).edit().putString(KEY_RETURN_KEYWORDS, value).apply();
    }

    public static List<String> getReturnKeywords(Context ctx) {
        return splitKeywords(getReturnKeywordsRaw(ctx));
    }

    public static String getConfirmKeywordsRaw(Context ctx) {
        return sp(ctx).getString(KEY_CONFIRM_KEYWORDS, DEFAULT_CONFIRM_KEYWORDS);
    }

    public static void setConfirmKeywordsRaw(Context ctx, String raw) {
        String value = (raw == null || raw.trim().isEmpty()) ? DEFAULT_CONFIRM_KEYWORDS : raw.trim();
        sp(ctx).edit().putString(KEY_CONFIRM_KEYWORDS, value).apply();
    }

    public static List<String> getConfirmKeywords(Context ctx) {
        return splitKeywords(getConfirmKeywordsRaw(ctx));
    }

    private static List<String> splitKeywords(String raw) {
        List<String> list = new ArrayList<>();
        if (raw == null) return list;
        String[] parts = raw.split("[,，\\n]");
        for (String p : parts) {
            String t = p.trim();
            if (!t.isEmpty()) list.add(t);
        }
        return list;
    }

    public static void setPendingReturn(Context ctx, boolean pending, String reason) {
        setPendingReturn(ctx, pending, reason, false);
    }

    public static void setPendingReturn(Context ctx, boolean pending, String reason, boolean ephemeral) {
        setPendingReturn(ctx, pending, reason, ephemeral, false);
    }

    public static void setPendingReturn(Context ctx, boolean pending, String reason,
                                        boolean ephemeral, boolean fromModule) {
        sp(ctx).edit()
                .putBoolean(KEY_PENDING_RETURN, pending)
                .putLong(KEY_PENDING_TS, pending ? System.currentTimeMillis() : 0L)
                .putString(KEY_PENDING_REASON, reason == null ? "" : reason)
                .putBoolean(KEY_PENDING_EPHEMERAL, pending && ephemeral)
                .putBoolean(KEY_PENDING_FROM_MODULE, pending && fromModule)
                .apply();
    }

    public static boolean isPendingFromModule(Context ctx) {
        return sp(ctx).getBoolean(KEY_PENDING_FROM_MODULE, false);
    }

    public static boolean isPendingEphemeral(Context ctx) {
        return sp(ctx).getBoolean(KEY_PENDING_EPHEMERAL, false);
    }

    /**
     * 当 SukiSU 模块刚动态开启无障碍服务并立刻唤醒 App 时，无障碍 onServiceConnected 可能有 0.5~2s 延迟，
     * 通过此短期挂起标记（25 秒有效）保证服务连上后无缝接管，绝不丢单。
     */
    public static void setPendingA11yRun(Context ctx, String source, boolean prelaunched, boolean ephemeral) {
        sp(ctx).edit()
                .putBoolean(KEY_PENDING_A11Y_RUN, true)
                .putLong(KEY_PENDING_A11Y_TS, System.currentTimeMillis())
                .putString(KEY_PENDING_A11Y_SRC, source == null ? "" : source)
                .putBoolean(KEY_PENDING_A11Y_PRELAUNCHED, prelaunched)
                .putBoolean(KEY_PENDING_A11Y_EPHEMERAL, ephemeral)
                .apply();
    }

    public static boolean hasValidPendingA11yRun(Context ctx) {
        SharedPreferences p = sp(ctx);
        if (!p.getBoolean(KEY_PENDING_A11Y_RUN, false)) return false;
        long ts = p.getLong(KEY_PENDING_A11Y_TS, 0L);
        if (System.currentTimeMillis() - ts > 25_000L) {
            clearPendingA11yRun(ctx);
            return false;
        }
        return true;
    }

    public static String getPendingA11ySrc(Context ctx) {
        return sp(ctx).getString(KEY_PENDING_A11Y_SRC, "KernelSU模块");
    }

    public static boolean isPendingA11yPrelaunched(Context ctx) {
        return sp(ctx).getBoolean(KEY_PENDING_A11Y_PRELAUNCHED, false);
    }

    public static boolean isPendingA11yEphemeral(Context ctx) {
        return sp(ctx).getBoolean(KEY_PENDING_A11Y_EPHEMERAL, false);
    }

    public static void clearPendingA11yRun(Context ctx) {
        sp(ctx).edit().putBoolean(KEY_PENDING_A11Y_RUN, false).apply();
    }

    public static boolean hasValidPendingReturn(Context ctx) {
        SharedPreferences p = sp(ctx);
        if (!p.getBoolean(KEY_PENDING_RETURN, false)) return false;
        long ts = p.getLong(KEY_PENDING_TS, 0L);
        if (System.currentTimeMillis() - ts > PENDING_TTL_MS) {
            setPendingReturn(ctx, false, "");
            return false;
        }
        return true;
    }

    public static String getPendingReason(Context ctx) {
        return sp(ctx).getString(KEY_PENDING_REASON, "");
    }

    public static long getLastTriggerTs(Context ctx) {
        return sp(ctx).getLong(KEY_LAST_TRIGGER_TS, 0L);
    }

    public static void setLastTriggerTs(Context ctx, long ts) {
        sp(ctx).edit().putLong(KEY_LAST_TRIGGER_TS, ts).apply();
    }

    public static synchronized void appendLog(Context ctx, String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date());
        String line = "[" + ts + "] " + msg + "\n";
        SharedPreferences p = sp(ctx);
        String old = p.getString(KEY_LOGS, "");
        String next = old + line;
        if (next.length() > MAX_LOG_CHARS) {
            int cut = next.indexOf('\n', next.length() - MAX_LOG_CHARS);
            next = (cut > 0) ? next.substring(cut + 1) : next.substring(next.length() - MAX_LOG_CHARS);
        }
        p.edit().putString(KEY_LOGS, next).apply();
    }

    public static synchronized String getLogs(Context ctx) {
        return sp(ctx).getString(KEY_LOGS, "");
    }

    public static synchronized void clearLogs(Context ctx) {
        sp(ctx).edit().putString(KEY_LOGS, "").apply();
    }

    public static void saveLastDump(Context ctx, String dump) {
        sp(ctx).edit().putString(KEY_LAST_DUMP, dump == null ? "" : dump).apply();
    }

    public static String getLastDump(Context ctx) {
        return sp(ctx).getString(KEY_LAST_DUMP, "");
    }
}
