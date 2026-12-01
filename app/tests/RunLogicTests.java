import th1056.didibikereturn.BikeDecisionRules;

import java.util.Arrays;
import java.util.List;

/**
 * 电脑端零依赖逻辑回归测试集（1 秒跑完，每次构建自动验证核心决策不回归）：
 * 覆盖：短信文案匹配与防误触、物理屏幕边界过滤（含屏外 x=1791 与底部 y=2466）、
 * 还车按钮排除词与脱敏正则。
 */
public class RunLogicTests {
    private static int passed = 0;
    private static int failed = 0;

    private static void assertTrue(String name, boolean cond) {
        if (cond) {
            passed++;
        } else {
            failed++;
            System.err.println("FAIL: " + name);
        }
    }

    public static void main(String[] args) {
        // 1. 短信匹配测试
        assertTrue("真实滴滴青桔还车提醒应命中", BikeDecisionRules.matchesReminderText(
                "【滴滴青桔】还车提醒：检测到您的车辆已静止较长时间但未还车，目前仍在计费。若您已使用完毕，请尽快前往APP结束订单，避免额外费用。"));
        assertTrue("简短变体含青桔+未还车+计费应命中", BikeDecisionRules.matchesReminderText(
                "青桔单车提示：您的车辆长时间未还车仍在计费中"));
        assertTrue("青桔优惠券营销短信绝不误触发", !BikeDecisionRules.matchesReminderText(
                "【滴滴青桔】校园7天畅骑卡限时6.9元，立即抢购！回TD退订"));
        assertTrue("美团/哈啰无关短信不误触发", !BikeDecisionRules.matchesReminderText(
                "【哈啰单车】还车提醒：您的车辆尚未还车"));
        assertTrue("空字符串不触发", !BikeDecisionRules.matchesReminderText(""));

        // 2. 物理屏幕坐标边界测试（复现小米 15 1200x2670 的两个真实历史坑）
        assertTrue("屏外横向轮播幽灵节点 (1791,1911) 必须被过滤",
                !BikeDecisionRules.isCenterInsideRealScreen(1700, 1850, 1882, 1972, 1200, 2670));
        assertTrue("屏幕内首页青桔入口 (601,2204) 必须放行",
                BikeDecisionRules.isCenterInsideRealScreen(520, 2140, 682, 2268, 1200, 2670));
        assertTrue("物理屏底部【还车】按钮 (599,2466) 在 1200x2670 物理高下必须放行",
                BikeDecisionRules.isCenterInsideRealScreen(60, 2390, 1140, 2542, 1200, 2670));
        assertTrue("旧版错误可用高 2478 会误杀 y=2475 节点，2670 物理高则放行",
                BikeDecisionRules.isCenterInsideRealScreen(60, 2400, 1140, 2550, 1200, 2670));
        assertTrue("折叠屏展开 2200x2480 右半屏按钮必须放行",
                BikeDecisionRules.isCenterInsideRealScreen(1400, 2200, 1900, 2320, 2200, 2480));

        // 3. 按钮词与排除词测试
        List<String> kws = Arrays.asList("立即还车", "一键还车", "我要还车", "结束用车", "还车");
        assertTrue("底部精确【还车】按钮应命中",
                BikeDecisionRules.isReturnButtonMatch("还车", kws, true));
        assertTrue("【立即还车】应命中",
                BikeDecisionRules.isReturnButtonMatch("立即还车", kws, true));
        assertTrue("说明文案“还车请在手机上点击【还车】按钮”必须被排除",
                !BikeDecisionRules.isReturnButtonMatch("还车请在手机上点击【还车】按钮", kws, false));
        assertTrue("“搜停车点”/“附近还车点”必须被排除",
                !BikeDecisionRules.isReturnButtonMatch("附近还车点", kws, false));
        assertTrue("“扫码用车”与“购买畅骑卡”必须被排除",
                !BikeDecisionRules.isReturnButtonMatch("扫码用车", kws, false)
                        && !BikeDecisionRules.isReturnButtonMatch("购买畅骑卡", kws, false));

        // 4. 脱敏规则测试
        String masked = BikeDecisionRules.sanitizeNumbers("短信-106800000000001 手机号13800001234 坐标(599,2466)");
        assertTrue("长通道号与手机号必须被脱敏，4位坐标保留",
                !masked.contains("106800000000001")
                        && !masked.contains("13800001234")
                        && masked.contains("(599,2466)"));

        System.out.println("LOGIC TESTS SUMMARY: passed=" + passed + ", failed=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }
}
