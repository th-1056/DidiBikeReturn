package th1056.didibikereturn;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.util.Locale;

/**
 * 跨品牌 Android 适配助手：
 * 1. 按 Build.MANUFACTURER / BRAND 实时识别国产与海外品牌，提供精准后台保活与防拦截指引；
 * 2. 尝试跳转各品牌专属自启动/后台管理页，失败自动兜底系统应用详情页；
 * 3. 一键生成不含手机号与位置的脱敏诊断报告，便于远程协助不同品牌朋友排障。
 */
public final class BrandCompatHelper {
    private BrandCompatHelper() {}

    public static String getBrandKey() {
        String m = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(Locale.ROOT);
        String b = Build.BRAND == null ? "" : Build.BRAND.toLowerCase(Locale.ROOT);
        String s = m + " " + b;
        if (s.contains("xiaomi") || s.contains("redmi") || s.contains("poco")) return "xiaomi";
        if (s.contains("huawei")) return "huawei";
        if (s.contains("honor")) return "honor";
        if (s.contains("oppo") || s.contains("oneplus") || s.contains("realme")) return "oppo";
        if (s.contains("vivo") || s.contains("iqoo")) return "vivo";
        if (s.contains("samsung")) return "samsung";
        return "other";
    }

    public static String getBrandDisplayName() {
        switch (getBrandKey()) {
            case "xiaomi": return "小米 / Redmi (HyperOS / MIUI)";
            case "huawei": return "华为 (HarmonyOS / EMUI)";
            case "honor": return "荣耀 (MagicOS)";
            case "oppo": return "OPPO / 一加 / 真我 (ColorOS)";
            case "vivo": return "vivo / iQOO (OriginOS)";
            case "samsung": return "三星 (One UI)";
            default: return Build.MANUFACTURER + " (Android " + Build.VERSION.RELEASE + ")";
        }
    }

    public static String buildBrandGuideText() {
        StringBuilder sb = new StringBuilder();
        sb.append("当前识别机型：").append(getBrandDisplayName()).append(" · Android ").append(Build.VERSION.RELEASE).append("\n\n");

        sb.append("一、Android 13+ 侧载受限设置（通用）：\n");
        sb.append("若开启无障碍或通知读取提示“受限设置”，请进入「应用信息 → 右上角 ⋮ → 允许受限设置」，再返回开启。\n\n");

        sb.append("二、本品牌专属后台与防拦截设置：\n");
        switch (getBrandKey()) {
            case "xiaomi":
                sb.append("• 应用信息 → 开启「自启动」\n");
                sb.append("• 省电策略 → 选「无限制」\n");
                sb.append("• 权限管理 → 开启「后台弹出界面」「锁屏显示」「显示悬浮窗」\n");
                sb.append("• 短信设置：若开启了隐私隐藏，请同时授予本应用「短信权限」以便自动回查。");
                break;
            case "huawei":
            case "honor":
                sb.append("• 设置 → 应用 → 应用启动管理 → 找到「青桔自动还车」→ 关闭自动管理，手动全开「允许自启动 / 允许关联启动 / 允许后台活动」\n");
                sb.append("• 应用信息 → 权限 → 开启「悬浮窗」\n");
                sb.append("• 若系统开启“验证码/短信隐私保护”，请授予「短信权限」确保能读取正文。");
                break;
            case "oppo":
                sb.append("• 应用信息 → 耗电管理 → 开启「允许完全后台行为」与「允许应用自启动」\n");
                sb.append("• 权限管理 → 开启「悬浮窗」\n");
                sb.append("• 多任务界面下拉本应用卡片加锁，防止夜间清理。");
                break;
            case "vivo":
                sb.append("• 应用信息 → 电池 → 后台耗电管理 → 选「允许后台高耗电」\n");
                sb.append("• 权限管理 → 开启「自启动」「后台弹出界面」「悬浮窗」\n");
                sb.append("• 关闭“通知隐藏短信内容”或授予「短信权限」。");
                break;
            case "samsung":
                sb.append("• 应用信息 → 电池 → 选「不受限制」\n");
                sb.append("• 设置 → 电池 → 后台使用限制 → 从“休眠/深度休眠应用”移除本应用\n");
                sb.append("• 开启「出现在顶部（悬浮窗）」权限。");
                break;
            default:
                sb.append("• 电池优化设为「不受限制」\n");
                sb.append("• 开启「显示在其他应用上层（悬浮窗）」以允许解锁后弹出 3 秒确认与拉起滴滴\n");
                sb.append("• 确保通知读取、无障碍服务与短信权限已授权。");
                break;
        }
        sb.append("\n\n三、适用说明：\n本工具适配通过「滴滴出行 App」扫码的青桔单车（暂不支持微信/支付宝小程序扫码订单）。");
        return sb.toString();
    }

    /**
     * 尝试跳转各品牌专属自启动/后台管理页，失败自动兜底到系统应用详情页。
     */
    public static void openBrandAutoStartOrDetails(Context ctx) {
        Intent[] candidates;
        switch (getBrandKey()) {
            case "xiaomi":
                candidates = new Intent[]{
                        compIntent("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                        compIntent("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                                .putExtra("extra_pkgname", ctx.getPackageName())
                };
                break;
            case "huawei":
            case "honor":
                candidates = new Intent[]{
                        compIntent("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                        compIntent("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                        compIntent("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity")
                };
                break;
            case "oppo":
                candidates = new Intent[]{
                        compIntent("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                        compIntent("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
                        compIntent("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity")
                };
                break;
            case "vivo":
                candidates = new Intent[]{
                        compIntent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                        compIntent("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
                };
                break;
            default:
                candidates = new Intent[0];
                break;
        }

        for (Intent intent : candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
                return;
            } catch (Throwable ignored) {}
        }
        openAppDetails(ctx);
    }

    public static void openAppDetails(Context ctx) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + ctx.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable ignored) {}
    }

    public static void openOverlaySettings(Context ctx) {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + ctx.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable t) {
            openAppDetails(ctx);
        }
    }

    /**
     * 对可能含手机号、长短信号码的文本进行脱敏处理。
     */
    public static String sanitizeSensitiveText(String raw) {
        if (raw == null) return "";
        // 脱敏 11 位及以上数字串（手机号、1068/1069 长通道号、订单号等）
        return raw.replaceAll("\\d{7,}", "[NUM]");
    }

    /**
     * 生成一键可复制的脱敏诊断报告（不含手机号、隐私短信和位置信息）。
     */
    public static String buildSanitizedDiagnostics(Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("=== 青桔自动还车 · 脱敏诊断报告 ===\n");
        sb.append("App风味: ").append(AppFlavor.FLAVOR_NAME).append(" (v1.2.0)\n");
        sb.append("设备: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
                .append(" (Brand=").append(Build.BRAND).append(")\n");
        sb.append("系统: Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");

        // 真实物理屏分辨率
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null && Build.VERSION.SDK_INT >= 30) {
                Rect r = wm.getMaximumWindowMetrics().getBounds();
                sb.append("物理屏尺寸: ").append(r.width()).append("x").append(r.height()).append("\n");
            } else {
                DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                sb.append("显示尺寸: ").append(dm.widthPixels).append("x").append(dm.heightPixels).append("\n");
            }
        } catch (Throwable ignored) {}

        boolean keepAlive = Prefs.isKeepAliveMode(ctx);
        boolean didiOk = RootHelper.isDidiInstalled(ctx);
        boolean netOk = RootHelper.isNetworkAvailable(ctx);
        boolean notifOk = isNotificationListenerEnabled(ctx);
        boolean a11yOk = AutoReturnAccessibilityService.getInstance() != null || isAccessibilityEnabled(ctx);
        boolean overlayOk = Settings.canDrawOverlays(ctx);
        boolean smsOk = ctx.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
                && ctx.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
        boolean postNotifOk = Build.VERSION.SDK_INT < 33
                || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        boolean batteryOk = pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());

        sb.append("总开关: ").append(Prefs.isEnabled(ctx)).append("\n");
        sb.append("当前模式: ").append(keepAlive ? "免Root模式" : "KernelSU零常驻模式").append("\n");
        sb.append("滴滴已安装: ").append(didiOk).append(" | 网络可用: ").append(netOk).append("\n");
        sb.append("权限状态: 通知读取=").append(notifOk)
                .append(", 无障碍=").append(a11yOk)
                .append(", 悬浮窗=").append(overlayOk)
                .append(", 电池白名单=").append(batteryOk)
                .append(", 短信=").append(smsOk)
                .append(", 通知发送=").append(postNotifOk).append("\n");
        sb.append("按钮规则: ").append(Prefs.getReturnKeywordsRaw(ctx)).append("\n");
        sb.append("--- 最近运行记录（已脱敏，最新20条） ---\n");

        String rawLogs = Prefs.getLogs(ctx);
        if (rawLogs == null || rawLogs.trim().isEmpty()) {
            sb.append("(暂无)\n");
        } else {
            String[] lines = rawLogs.trim().split("\\r?\\n");
            int start = Math.max(0, lines.length - 20);
            for (int i = start; i < lines.length; i++) {
                String l = lines[i].trim();
                if (!l.isEmpty()) {
                    sb.append(sanitizeSensitiveText(l)).append('\n');
                }
            }
        }
        return sb.toString();
    }

    public static boolean isNotificationListenerEnabled(Context ctx) {
        String flat = Settings.Secure.getString(ctx.getContentResolver(), "enabled_notification_listeners");
        if (TextUtils.isEmpty(flat)) return false;
        ComponentName cn = new ComponentName(ctx, BikeNotificationListenerService.class);
        return flat.contains(cn.flattenToString()) || flat.contains(cn.flattenToShortString());
    }

    public static boolean isAccessibilityEnabled(Context ctx) {
        String flat = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(flat)) return false;
        ComponentName cn = new ComponentName(ctx, AutoReturnAccessibilityService.class);
        return flat.contains(cn.flattenToString()) || flat.contains(cn.flattenToShortString());
    }

    private static Intent compIntent(String pkg, String cls) {
        Intent i = new Intent();
        i.setComponent(new ComponentName(pkg, cls));
        return i;
    }
}
