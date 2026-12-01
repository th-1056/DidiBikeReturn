package th1056.didibikereturn;

import java.util.List;

/**
 * 纯 Java 核心规则层（零 Android 依赖，同时服务手机运行时与电脑端快速回归单元测试）：
 * - 短信文案匹配
 * - 物理屏幕边界过滤
 * - 还车/确认按钮排除词与优先级匹配
 * - 脱敏规则
 */
public final class BikeDecisionRules {
    private static final String[] EXCLUDED_RETURN_FRAGMENTS = {
            "还车提醒", "停车点", "还车点", "规则", "必读", "说明", "如何",
            "记录", "故障", "上报", "申诉", "客服", "扫码", "购卡", "购买",
            "抢购", "开通", "领券", "领任务", "优惠", "月卡", "畅骑卡", "请点击", "按钮"
    };

    private BikeDecisionRules() {}

    public static boolean matchesReminderText(String text) {
        if (text == null) return false;
        String s = text.trim();
        if (s.isEmpty()) return false;

        boolean hasBrand = s.contains("滴滴青桔") || s.contains("青桔");
        if (!hasBrand) return false;

        boolean hasReminderHeader = s.contains("还车提醒");
        boolean hasUnreturned = s.contains("未还车")
                && (s.contains("计费") || s.contains("结束订单") || s.contains("静止"));
        return hasReminderHeader || hasUnreturned;
    }

    public static boolean isExcludedReturnLabel(String lbl) {
        if (lbl == null || lbl.isEmpty()) return true;
        for (String bad : EXCLUDED_RETURN_FRAGMENTS) {
            if (lbl.contains(bad)) return true;
        }
        return false;
    }

    public static boolean isCenterInsideRealScreen(int left, int top, int right, int bottom, int screenW, int screenH) {
        if (right <= left || bottom <= top || screenW <= 16 || screenH <= 16) return false;
        int cx = (left + right) / 2;
        int cy = (top + bottom) / 2;
        return cx >= 8 && cx <= screenW - 8 && cy >= 8 && cy <= screenH - 8;
    }

    public static boolean isReturnButtonMatch(String label, List<String> keywords, boolean exactOnly) {
        if (label == null || label.isEmpty() || isExcludedReturnLabel(label)) return false;
        for (String kw : keywords) {
            if (kw == null || kw.isEmpty()) continue;
            if (exactOnly) {
                if (label.equals(kw)) return true;
            } else {
                if (label.length() <= 10 && label.contains(kw)) return true;
            }
        }
        return false;
    }

    public static String sanitizeNumbers(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("\\d{7,}", "[NUM]");
    }
}
