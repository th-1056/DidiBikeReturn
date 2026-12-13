package th1056.didibikereturn;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 青桔自动还车核心无障碍状态机（强健版）：
 * 1. 严格屏幕可见区域过滤，彻底杜绝点击滴滴横滑轮播中的屏外幽灵节点；
 * 2. 统一事件+定时防重节流，消除骨架屏 0.1 秒瞬时误判；
 * 3. 免 Root 与 KernelSU 全模式统一启用：首页 0.9s 动画稳定、青桔页 3.5s 无单稳定确认、命中【还车】缓冲 3s（定位中顺延）；
 * 4. 全面识别未登录、定位失败、禁停区、蓝牙/物理关锁、网络加载失败、隐私协议弹窗与分阶段超时，推送明确可操作报错通知。
 */
public class AutoReturnAccessibilityService extends AccessibilityService {
    private static volatile AutoReturnAccessibilityService sInstance;

    public static AutoReturnAccessibilityService getInstance() {
        return sInstance;
    }

    private enum State {
        IDLE,
        LAUNCHING_ROOT,
        FINDING_QINGJU_ENTRY,
        IN_QINGJU_SCAN,
        CONFIRMING_RETURN
    }

    private static final class UiNode {
        String text;
        String desc;
        String viewId;
        String className;
        boolean clickable;
        Rect bounds;

        String label() {
            if (text != null && !text.isEmpty()) return text;
            if (desc != null && !desc.isEmpty()) return desc;
            return "";
        }
    }

    private static final long TASK_TIMEOUT_MS = 48_000L;
    private static final long TICK_INTERVAL_MS = 1_100L;
    private static final long STEP_MIN_GAP_MS = 700L;          // 防止 tick 与 event 同一毫秒重入
    private static final long ENTRY_STABLE_DELAY_MS = 900L;    // 滴滴首页动画停稳后再点“青桔骑行”
    private static final long RETURN_CLICK_DELAY_MS = 3_000L;  // 发现【还车】后缓冲 3 秒防秒点
    private static final long RETURN_RETRY_INTERVAL_MS = 3_000L; // 周期补点【还车】间隔 3 秒，直到成功
    private static final int RETURN_MAX_CLICK_ATTEMPTS = 8;    // 周期点击上限，防死循环
    private static final long RETURN_LOCATING_MAX_MS = 6_000L; // 若正在定位中最多顺延至 6 秒
    private static final long NO_ORDER_MIN_IN_PAGE_MS = 3_500L;// 进青桔页至少 3.5 秒后才允许判定无订单
    private static final long NO_ORDER_HOLD_MS = 3_000L;       // “扫码用车”持续稳定 3 秒才确认已还车

    private static final String[] EXCLUDED_RETURN_FRAGMENTS = {
            "还车提醒", "停车点", "还车点", "规则", "必读", "说明", "如何",
            "记录", "故障", "上报", "申诉", "客服", "扫码", "购卡", "购买",
            "抢购", "开通", "领券", "领任务", "优惠", "月卡", "畅骑卡", "请点击", "按钮"
    };

    private static final String[] SUCCESS_KEYWORDS = {
            "还车成功", "期待与您的下次相遇", "这次骑行感觉怎么样", "行程免费", "骑行卡节省",
            "订单已结束", "行程已结束", "已还车", "本次骑行", "支付成功"
    };

    private static final String[] LOGIN_REQUIRED_KEYWORDS = {
            "登录/注册", "一键登录", "本机号码一键登录", "手机号登录", "登录已过期", "请输入手机号"
    };

    private static final String[] LOCATION_ERROR_KEYWORDS = {
            "未开启定位", "定位失败", "获取位置失败", "定位权限", "开启位置服务", "无法获取当前位置"
    };

    private static final String[] PARKING_ERROR_KEYWORDS = {
            "不在停车区", "禁停区", "非停车区", "超出运营区", "请将车停至", "调度费", "此处不可停车", "不可停车"
    };

    private static final String[] BLUETOOTH_LOCK_ERROR_KEYWORDS = {
            "蓝牙未连接", "开启蓝牙", "靠近车辆", "未检测到车辆", "请先关锁", "请手动关锁", "锁车失败"
    };

    private static final String[] NETWORK_ERROR_KEYWORDS = {
            "网络异常", "网络连接失败", "网络不给力", "加载失败", "请检查网络", "服务器开小差", "请求超时"
    };

    private static final String[] GENERIC_FAIL_KEYWORDS = {
            "无法还车", "还车失败", "结束用车失败", "关锁异常"
    };

    private static final String[] LOCATING_HINT_KEYWORDS = {
            "定位中", "正在定位", "获取位置中", "加载中"
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile State state = State.IDLE;
    private long taskStartMs = 0L;
    private long stateEnterMs = 0L;
    private long lastStepMs = 0L;
    private long lastActionMs = 0L;
    private long entryFirstSeenMs = 0L;
    private long returnBtnFirstSeenMs = 0L;
    private long noOrderFirstSeenMs = 0L;
    private String currentPkg = "";
    private String currentCls = "";
    private int popupDismissAttempts = 0;
    private int entryClickAttempts = 0;
    private int returnClickAttempts = 0;
    private long lastReturnClickMs = 0L;
    private String clickedReturnLabel = "";
    private boolean currentTaskEphemeral = false;
    private boolean launchFallbackShown = false;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (state == State.IDLE) return;
            long now = System.currentTimeMillis();
            if (now - taskStartMs > TASK_TIMEOUT_MS) {
                reportStageTimeout();
                return;
            }
            tryStepStateMachine();
            if (state != State.IDLE) {
                handler.postDelayed(this, TICK_INTERVAL_MS);
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        sInstance = this;
        Prefs.appendLog(this, "无障碍服务已连接");
        ReturnCoordinator.ensureMonitorServiceRunning(this);

        // 若由 KernelSU 模块刚动态唤醒并挂起了任务，立即无缝接管
        if (Prefs.hasValidPendingA11yRun(this)) {
            String src = Prefs.getPendingA11ySrc(this);
            boolean pre = Prefs.isPendingA11yPrelaunched(this);
            boolean eph = Prefs.isPendingA11yEphemeral(this);
            Prefs.clearPendingA11yRun(this);
            Prefs.appendLog(this, "无障碍已就绪，无缝接管挂起任务[" + src + "]");
            startAutoReturnTask(src, pre, eph);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (event.getPackageName() != null) {
                currentPkg = event.getPackageName().toString();
            }
            if (event.getClassName() != null) {
                currentCls = event.getClassName().toString();
            }
            // 免 Root 模式兜底：锁屏挂起任务在离开系统锁屏窗口时拉起 3 秒确认弹窗
            if (Prefs.hasValidPendingReturn(this)
                    && !ReturnCoordinator.isDeviceLockedOrScreenOff(this)
                    && !"com.android.systemui".equals(currentPkg)
                    && !getPackageName().equals(currentPkg)) {
                ReturnCoordinator.onDeviceUnlocked(this);
            }
        }
        CharSequence evPkg = event.getPackageName();
        boolean isDidiEvent = RootHelper.DIDI_PKG.equals(currentPkg)
                || (evPkg != null && RootHelper.DIDI_PKG.equals(evPkg.toString()));
        if (state != State.IDLE && isDidiEvent) {
            tryStepStateMachine();
        }
    }

    @Override
    public void onInterrupt() {
        Prefs.appendLog(this, "无障碍服务被系统中断");
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        if (sInstance == this) sInstance = null;
    }

    public boolean isRunning() {
        return state != State.IDLE;
    }

    public void cancelActiveTask(String reason) {
        handler.removeCallbacks(tickRunnable);
        state = State.IDLE;
        Prefs.appendLog(this, "自动还车任务已中止：" + reason);
    }

    public void startAutoReturnTask(String source) {
        startAutoReturnTask(source, false, !Prefs.isKeepAliveMode(this));
    }

    public void startAutoReturnTask(String source, boolean didiPrelaunched, boolean ephemeral) {
        handler.removeCallbacks(tickRunnable);

        if (!RootHelper.isDidiInstalled(this)) {
            finishTask(false, "无法自动还车：未安装滴滴出行",
                    "未检测到滴滴出行 App，请先安装并登录滴滴出行。");
            return;
        }
        if (!RootHelper.isNetworkAvailable(this)) {
            finishTask(false, "无法自动还车：当前无网络连接",
                    "手机处于断网或飞行模式，无法访问滴滴青桔，请联网后手动还车。");
            return;
        }

        taskStartMs = System.currentTimeMillis();
        stateEnterMs = taskStartMs;
        lastStepMs = 0L;
        lastActionMs = 0L;
        entryFirstSeenMs = 0L;
        returnBtnFirstSeenMs = 0L;
        noOrderFirstSeenMs = 0L;
        popupDismissAttempts = 0;
        entryClickAttempts = 0;
        returnClickAttempts = 0;
        lastReturnClickMs = 0L;
        clickedReturnLabel = "";
        currentTaskEphemeral = ephemeral;

        launchFallbackShown = false;
        boolean wantRoot = Prefs.isUseRoot(this)
                || (AppFlavor.ENABLE_KERNELSU_MODE && !Prefs.isKeepAliveMode(this));
        Prefs.appendLog(this, "启动自动还车[" + source + "] | 模式="
                + (didiPrelaunched ? "KernelSU模块直达" : (wantRoot ? "Root直达" : "免Root通用"))
                + (ephemeral ? " | 零常驻按需" : ""));

        if (didiPrelaunched) {
            setState(State.LAUNCHING_ROOT);
        } else if (wantRoot) {
            setState(State.LAUNCHING_ROOT);
            new Thread(() -> {
                if (RootHelper.isRootAvailable()) {
                    RootHelper.launchQingjuDirectViaRoot(this);
                } else {
                    Prefs.appendLog(this, "Root不可用，自动降级为免Root通用模式");
                    RootHelper.launchDidiStandard(this);
                    handler.post(() -> {
                        if (state == State.LAUNCHING_ROOT) {
                            setState(State.FINDING_QINGJU_ENTRY);
                        }
                    });
                }
            }, "qingju-root-launch").start();
        } else {
            setState(State.FINDING_QINGJU_ENTRY);
            RootHelper.launchDidiStandard(this);
        }

        handler.postDelayed(tickRunnable, 1000L);
    }

    private void setState(State next) {
        if (state != next) {
            Prefs.appendLog(this, "状态切换：" + state + " -> " + next);
            state = next;
            stateEnterMs = System.currentTimeMillis();
            entryFirstSeenMs = 0L;
            returnBtnFirstSeenMs = 0L;
            noOrderFirstSeenMs = 0L;
        }
    }

    private void tryStepStateMachine() {
        if (state == State.IDLE) return;
        long now = System.currentTimeMillis();
        if (now - lastStepMs < STEP_MIN_GAP_MS) return;
        lastStepMs = now;
        try {
            stepStateMachine();
        } catch (Throwable t) {
            Prefs.appendLog(this, "状态机步进异常：" + t.getMessage());
        }
    }

    private void stepStateMachine() {
        List<UiNode> nodes = collectDidiNodes();

        // 任何阶段一旦检测到系统级明确错误（未登录/隐私协议/断网）立即报错停止
        if (!nodes.isEmpty() && checkCommonBlockingErrors(nodes)) {
            return;
        }

        boolean inDimina = RootHelper.DIMINA_ACTIVITY.equals(currentCls)
                || currentCls.endsWith("DMActivity")
                || hasQingjuSignature(nodes);

        switch (state) {
            case LAUNCHING_ROOT:
                if (inDimina) {
                    setState(State.IN_QINGJU_SCAN);
                    stepQingjuScan(nodes);
                } else if (System.currentTimeMillis() - stateEnterMs > 11_000L) {
                    Prefs.appendLog(this, "直达等待超时，降级查找滴滴首页“青桔骑行”入口");
                    setState(State.FINDING_QINGJU_ENTRY);
                }
                break;

            case FINDING_QINGJU_ENTRY:
                if (inDimina) {
                    setState(State.IN_QINGJU_SCAN);
                    stepQingjuScan(nodes);
                    return;
                }
                stepFindQingjuEntry(nodes);
                break;

            case IN_QINGJU_SCAN:
                if (!inDimina && System.currentTimeMillis() - stateEnterMs > 8_000L) {
                    Prefs.appendLog(this, "当前窗口不在青桔页(" + currentCls + ")，重新进入");
                    setState(State.FINDING_QINGJU_ENTRY);
                    return;
                }
                stepQingjuScan(nodes);
                break;

            case CONFIRMING_RETURN:
                stepConfirmingReturn(nodes);
                break;

            default:
                break;
        }
    }

    private boolean checkCommonBlockingErrors(List<UiNode> nodes) {
        String loginHit = findMatchedKeyword(nodes, LOGIN_REQUIRED_KEYWORDS);
        if (loginHit != null) {
            finishTask(false, "无法自动还车：滴滴尚未登录",
                    "检测到滴滴当前处于登录页（" + loginHit + "），请先打开滴滴完成登录后再试。");
            return true;
        }
        if (containsText(nodes, "隐私政策") && containsAny(nodes, new String[]{"同意并继续", "同意并使用"})) {
            finishTask(false, "无法自动还车：滴滴弹出隐私协议框",
                    "滴滴启动时弹出隐私协议/权限确认框，请先手动打开滴滴同意一次后再使用自动还车。");
            return true;
        }
        return false;
    }

    private void stepFindQingjuEntry(List<UiNode> nodes) {
        if (nodes.isEmpty()) {
            long nowMs = System.currentTimeMillis();
            if (nowMs - lastActionMs > 4_000L) {
                lastActionMs = nowMs;
                RootHelper.launchDidiStandard(this);
            }
            // 后台拉起滴滴被系统拦截（Android 14+ BAL）时，8 秒后发一条可点击横幅兜底，点一下即可继续
            if (!launchFallbackShown && nowMs - stateEnterMs > 8_000L) {
                launchFallbackShown = true;
                Prefs.appendLog(this, "滴滴未能在 8 秒内到前台（可能被系统拦截后台启动），已发点击横幅兜底");
                NotificationHelper.showManualFallbackNotification(this, "滴滴无法自动唤起");
            }
            return;
        }

        // 1. 跳过开屏广告或版本升级弹窗
        UiNode skip = findExactOrPrefixNode(nodes, new String[]{
                "跳过", "跳过广告", "暂不更新", "以后再说", "稍后再说", "暂不升级"
        });
        if (skip != null && canAct(1500L)) {
            Prefs.appendLog(this, "跳过滴滴开屏/更新弹窗：" + skip.label());
            clickNodeByGesture(skip);
            return;
        }

        // 2. 查找屏幕可见区域内的“青桔骑行”入口，首次看到后稳定 0.9s 再点击（避免切换动画期间点偏）
        UiNode entry = findBestEntryNode(nodes);
        if (entry != null) {
            long now = System.currentTimeMillis();
            if (entryFirstSeenMs == 0L) {
                entryFirstSeenMs = now;
                Prefs.appendLog(this, "免Root模式：发现可见入口[" + entry.label() + "]("
                        + entry.bounds.centerX() + "," + entry.bounds.centerY() + ")，等待页面稳定...");
                return;
            }
            if (now - entryFirstSeenMs < ENTRY_STABLE_DELAY_MS) {
                return;
            }
            if (canAct(2500L)) {
                entryClickAttempts++;
                entryFirstSeenMs = 0L;
                Prefs.appendLog(this, "免Root模式：点击青桔入口[" + entry.label() + "] 坐标("
                        + entry.bounds.centerX() + "," + entry.bounds.centerY() + ")");
                clickNodeByGesture(entry);
            }
            return;
        } else {
            entryFirstSeenMs = 0L;
        }

        // 3. 若首页有弹窗挡住金刚位，尝试关闭弹窗
        if (entryClickAttempts == 0 && System.currentTimeMillis() - stateEnterMs > 4_000L && canAct(2000L)) {
            UiNode close = findPopupCloseNode(nodes);
            if (close != null) {
                Prefs.appendLog(this, "关闭滴滴首页弹窗：" + close.label());
                clickNodeByGesture(close);
            }
        }
    }

    private void stepQingjuScan(List<UiNode> nodes) {
        if (nodes.isEmpty()) {
            Prefs.appendLog(this, "等待青桔 DMWebView 内容加载...");
            return;
        }

        // 1. 先检查各类青桔页面异常提示（定位/禁停/蓝牙/断网/失败）
        if (checkQingjuPageErrors(nodes)) {
            return;
        }

        // 2. 检查是否存在【还车】按钮（首次命中后统一缓冲 3 秒，若页面正在定位中最多顺延至 6 秒）
        List<String> returnKeywords = Prefs.getReturnKeywords(this);
        UiNode returnBtn = findReturnButton(nodes, returnKeywords);
        if (returnBtn != null) {
            noOrderFirstSeenMs = 0L;
            long now = System.currentTimeMillis();
            if (returnBtnFirstSeenMs == 0L) {
                returnBtnFirstSeenMs = now;
                Prefs.appendLog(this, "发现还车按钮【" + returnBtn.label() + "】，等待 3 秒待定位与页面稳定...");
                return;
            }
            long waited = now - returnBtnFirstSeenMs;
            if (waited < RETURN_CLICK_DELAY_MS) {
                return;
            }
            if (waited < RETURN_LOCATING_MAX_MS && containsAny(nodes, LOCATING_HINT_KEYWORDS)) {
                Prefs.appendLog(this, "青桔页面仍在定位/加载中，顺延等待...");
                return;
            }
            if (canAct(2000L)) {
                clickedReturnLabel = returnBtn.label();
                returnClickAttempts = 1;
                lastReturnClickMs = now;
                Prefs.appendLog(this, "页面已稳定(" + (waited / 1000) + "s)，第 1 次点击还车按钮【"
                        + clickedReturnLabel + "】坐标("
                        + returnBtn.bounds.centerX() + "," + returnBtn.bounds.centerY() + ")");
                clickNodeByGesture(returnBtn);
                setState(State.CONFIRMING_RETURN);
            }
            return;
        } else {
            returnBtnFirstSeenMs = 0L;
        }

        // 3. 检测并关闭青桔页营销弹窗（如“榜单排名更新啦”/“马上看看”），采用相对控件定位兼容所有屏幕比例
        if (popupDismissAttempts < 3 && hasMarketingPopup(nodes)) {
            if (canAct(1800L)) {
                popupDismissAttempts++;
                UiNode close = findPopupCloseNode(nodes);
                if (close != null) {
                    Prefs.appendLog(this, "关闭青桔营销弹窗(节点)：" + close.label());
                    clickNodeByGesture(close);
                } else {
                    Rect screen = getRealScreenBounds();
                    UiNode anchor = findExactOrPrefixNode(nodes, new String[]{"马上看看", "去看看", "立即领取", "收下"});
                    int cx = screen.width() / 2;
                    int cy;
                    if (anchor != null) {
                        int offsetPx = Math.round(68f * getResources().getDisplayMetrics().density);
                        cy = Math.min(screen.height() - Math.round(48f * getResources().getDisplayMetrics().density),
                                anchor.bounds.bottom + offsetPx);
                        Prefs.appendLog(this, "检测到营销弹窗，按相对控件位置点击下方关闭区(" + cx + "," + cy + ")");
                    } else {
                        cy = Math.round(screen.height() * 0.732f);
                        Prefs.appendLog(this, "检测到营销弹窗，尝试点击下方居中关闭区(" + cx + "," + cy + ")");
                    }
                    tapAt(cx, cy);
                }
            }
            return;
        }

        // 4. 安全检查“单车已归还 / 当前无进行中订单”：
        //    必须进入青桔页 >= 3.5 秒，且“扫码用车”或已还车结算页持续稳定 >= 3 秒，防止刚进页 0.5 秒骨架屏误判！
        long now = System.currentTimeMillis();
        boolean hasScanToRide = containsText(nodes, "扫码用车");
        boolean hasAlreadyReturnedPage = containsAny(nodes, new String[]{
                "还车成功", "行程免费", "订单已结束", "行程已结束", "这次骑行感觉怎么样"
        });
        boolean hasRidingHint = containsAny(nodes, new String[]{
                "骑行中", "已骑行", "临时锁车", "计费中", "正在计费", "此处可停车", "遇到问题", "此处为可停车区域"
        });

        if ((hasScanToRide || hasAlreadyReturnedPage) && !hasRidingHint) {
            if (noOrderFirstSeenMs == 0L) {
                noOrderFirstSeenMs = now;
                Prefs.appendLog(this, "暂未见骑行订单（" + (hasScanToRide ? "扫码用车" : "已结单页") + "），稳定观察 3 秒确认...");
                return;
            }
            if (now - stateEnterMs >= NO_ORDER_MIN_IN_PAGE_MS
                    && now - noOrderFirstSeenMs >= NO_ORDER_HOLD_MS) {
                finishTask(true, "青桔单车已归还，无需操作",
                        "已进入滴滴青桔核实，当前没有进行中的计费订单，自动还车服务已停止。");
            }
        } else {
            noOrderFirstSeenMs = 0L;
        }
    }

    private void stepConfirmingReturn(List<UiNode> nodes) {
        // 1. 检查是否已经还车成功
        String ok = findMatchedKeyword(nodes, SUCCESS_KEYWORDS);
        if (ok != null) {
            finishTask(true, "青桔自动还车成功",
                    "已点击【" + clickedReturnLabel + "】，页面确认出现【" + ok + "】，服务已自动停止。");
            return;
        }
        if (System.currentTimeMillis() - stateEnterMs > 3_000L && containsText(nodes, "扫码用车")) {
            finishTask(true, "青桔自动还车成功",
                    "点击【" + clickedReturnLabel + "】后页面已返回“扫码用车”状态，订单已结束。");
            return;
        }

        // 2. 检查各类异常受阻提示
        if (checkQingjuPageErrors(nodes)) {
            return;
        }

        // 3. 检查二次确认弹窗并点击确认
        List<String> confirmKeywords = Prefs.getConfirmKeywords(this);
        UiNode confirmBtn = findConfirmButton(nodes, confirmKeywords);
        if (confirmBtn != null && canAct(2000L)) {
            lastReturnClickMs = System.currentTimeMillis();
            Prefs.appendLog(this, "命中二次确认按钮【" + confirmBtn.label() + "】坐标("
                    + confirmBtn.bounds.centerX() + "," + confirmBtn.bounds.centerY() + ")");
            clickNodeByGesture(confirmBtn);
            return;
        }

        // 4. 周期重试点击【还车】按钮（间隔 3 秒，直到还车成功或出现明确报错；若已在“正在关锁/结算中”则耐心等待不打断）
        long now = System.currentTimeMillis();
        if (containsAny(nodes, new String[]{"正在关锁", "关锁中", "正在结算", "结算中"})) {
            lastReturnClickMs = now;
            return;
        }
        if (returnClickAttempts < RETURN_MAX_CLICK_ATTEMPTS
                && now - lastReturnClickMs >= RETURN_RETRY_INTERVAL_MS) {
            UiNode retryBtn = findReturnButton(nodes, Prefs.getReturnKeywords(this));
            if (retryBtn != null && canAct(2000L)) {
                returnClickAttempts++;
                lastReturnClickMs = now;
                clickedReturnLabel = retryBtn.label();
                Prefs.appendLog(this, "未见结单跳转，第 " + returnClickAttempts + " 次周期补点【"
                        + clickedReturnLabel + "】坐标("
                        + retryBtn.bounds.centerX() + "," + retryBtn.bounds.centerY() + ")");
                clickNodeByGesture(retryBtn);
                return;
            }
        }

        // 5. 若多次重试或超过 28 秒仍既无成功文案也无报错，提醒用户人工核对
        if (now - stateEnterMs > 28_000L) {
            finishTask(false, "多次点击还车未收到成功反馈",
                    "已累计点击【" + clickedReturnLabel + "】" + returnClickAttempts
                            + " 次，仍未捕获明确结单提示（可能网络较慢或弹出未识别提示），请打开滴滴核对。");
        }
    }

    private boolean checkQingjuPageErrors(List<UiNode> nodes) {
        String loc = findMatchedKeyword(nodes, LOCATION_ERROR_KEYWORDS);
        if (loc != null) {
            finishTask(false, "还车受阻：定位未开启或失败",
                    "青桔页面提示【" + loc + "】，请开启手机定位权限与 GPS 后手动打开滴滴还车。");
            return true;
        }
        String park = findMatchedKeyword(nodes, PARKING_ERROR_KEYWORDS);
        if (park != null) {
            finishTask(false, "还车受阻：当前位置不可停车",
                    "青桔页面提示【" + park + "】，已停止自动操作，请移至合法停车区或手动确认还车。");
            return true;
        }
        String bt = findMatchedKeyword(nodes, BLUETOOTH_LOCK_ERROR_KEYWORDS);
        if (bt != null) {
            finishTask(false, "还车受阻：蓝牙未连或需手动关锁",
                    "青桔页面提示【" + bt + "】，请靠近车辆开启蓝牙或检查车锁后手动还车。");
            return true;
        }
        String net = findMatchedKeyword(nodes, NETWORK_ERROR_KEYWORDS);
        if (net != null) {
            finishTask(false, "还车受阻：页面网络加载失败",
                    "青桔页面提示【" + net + "】，请检查网络连接后手动打开滴滴确认订单。");
            return true;
        }
        String fail = findMatchedKeyword(nodes, GENERIC_FAIL_KEYWORDS);
        if (fail != null) {
            finishTask(false, "青桔还车失败，请手动处理",
                    "页面返回异常提示【" + fail + "】，已停止自动点击，请亲自查看滴滴订单。");
            return true;
        }
        return false;
    }

    private void reportStageTimeout() {
        String title;
        String detail;
        switch (state) {
            case LAUNCHING_ROOT:
                title = "自动还车超时：未能进入滴滴青桔";
                detail = "等待拉起滴滴青桔页超时（可能滴滴冷启动过慢或后台启动受限），请手动打开滴滴检查单车订单。";
                break;
            case FINDING_QINGJU_ENTRY:
                title = "自动还车超时：未找到“青桔骑行”入口";
                detail = "已在滴滴首页查找但未能进入青桔骑行（可能首页弹窗遮挡、未登录或入口改名），请手动进入青桔还车。";
                break;
            case IN_QINGJU_SCAN:
                title = "自动还车超时：未识别到还车按钮";
                detail = "已进入青桔页但未找到【还车】按钮（可能页面加载空白、网络异常或按钮文案改版），可在 App“还车按钮识别规则”中补充文案。";
                break;
            case CONFIRMING_RETURN:
                title = "自动还车超时：未捕获结单确认";
                detail = "已点击【" + clickedReturnLabel + "】但超时未检测到结单页面，请顺手打开滴滴核对是否已扣费结单。";
                break;
            default:
                title = "自动还车超时";
                detail = "请手动打开滴滴青桔检查车辆状态。";
                break;
        }
        finishTask(false, title, detail);
    }

    private void finishTask(boolean ok, String title, String msg) {
        handler.removeCallbacks(tickRunnable);
        state = State.IDLE;
        Prefs.appendLog(this, (ok ? "[完成] " : "[报错] ") + title + " - " + msg);
        NotificationHelper.showResultNotification(this, title, msg);
        writeTaskFinishedFlag(this, title);
        if (currentTaskEphemeral) {
            ReturnCoordinator.stopMonitorIfNotKeepAlive(this);
        }
    }

    public static void writeTaskFinishedFlag(Context ctx, String summary) {
        try {
            File dir = ctx.getExternalFilesDir(null);
            if (dir != null) {
                File out = new File(dir, "task_finished.flag");
                String content = System.currentTimeMillis() + "\n" + (summary == null ? "" : summary) + "\n";
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    fos.write(content.getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Throwable ignored) {}
    }

    private boolean canAct(long cooldownMs) {
        long now = System.currentTimeMillis();
        if (now - lastActionMs < cooldownMs) return false;
        lastActionMs = now;
        return true;
    }

    /**
     * 收集滴滴窗口内所有**屏幕可见区域内**的节点快照并立即回收 AccessibilityNodeInfo。
     */
    private List<UiNode> collectDidiNodes() {
        List<UiNode> result = new ArrayList<>();
        List<AccessibilityWindowInfo> windows = getWindows();
        AccessibilityNodeInfo targetRoot = null;
        if (windows != null) {
            for (AccessibilityWindowInfo w : windows) {
                if (w == null || w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r == null) continue;
                CharSequence pkg = r.getPackageName();
                if (pkg != null && RootHelper.DIDI_PKG.equals(pkg.toString())) {
                    targetRoot = r;
                    break;
                }
                r.recycle();
            }
        }
        if (targetRoot == null) {
            AccessibilityNodeInfo active = getRootInActiveWindow();
            if (active != null) {
                CharSequence pkg = active.getPackageName();
                if (pkg != null && RootHelper.DIDI_PKG.equals(pkg.toString())) {
                    targetRoot = active;
                } else {
                    active.recycle();
                }
            }
        }
        if (targetRoot == null) return result;

        Rect screen = getRealScreenBounds();
        int sw = screen.width();
        int sh = screen.height();
        try {
            traverseCollect(targetRoot, result, 0, sw, sh);
        } finally {
            targetRoot.recycle();
        }
        return result;
    }

    private Rect getRealScreenBounds() {
        try {
            WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                if (Build.VERSION.SDK_INT >= 30) {
                    return wm.getMaximumWindowMetrics().getBounds();
                } else {
                    DisplayMetrics real = new DisplayMetrics();
                    @SuppressWarnings("deprecation")
                    android.view.Display d = wm.getDefaultDisplay();
                    if (d != null) {
                        d.getRealMetrics(real);
                        return new Rect(0, 0, real.widthPixels, real.heightPixels);
                    }
                }
            }
        } catch (Throwable ignored) {}
        DisplayMetrics dm = getResources().getDisplayMetrics();
        return new Rect(0, 0, dm.widthPixels, dm.heightPixels + 260);
    }

    private void traverseCollect(AccessibilityNodeInfo node, List<UiNode> out, int depth, int sw, int sh) {
        if (node == null || depth > 40) return;
        Rect rect = new Rect();
        node.getBoundsInScreen(rect);
        boolean visible = node.isVisibleToUser();

        String text = node.getText() == null ? "" : node.getText().toString().trim();
        String desc = node.getContentDescription() == null ? "" : node.getContentDescription().toString().trim();
        String cls = node.getClassName() == null ? "" : node.getClassName().toString();
        String vid = node.getViewIdResourceName() == null ? "" : node.getViewIdResourceName();

        // 严格过滤屏幕之外的幽灵节点（例如横向轮播隐藏页中 x > screenWidth 的副本），
        // 注意不要依赖 node.isVisibleToUser()，否则会误过滤 DMWebView 内部的虚拟 DOM 子节点
        boolean onScreen = BikeDecisionRules.isCenterInsideRealScreen(
                rect.left, rect.top, rect.right, rect.bottom, sw, sh);

        if (onScreen && (!text.isEmpty() || !desc.isEmpty() || node.isClickable())) {
            UiNode u = new UiNode();
            u.text = text;
            u.desc = desc;
            u.className = cls;
            u.viewId = vid;
            u.clickable = node.isClickable();
            u.bounds = rect;
            out.add(u);
        }

        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    traverseCollect(child, out, depth + 1, sw, sh);
                } finally {
                    child.recycle();
                }
            }
        }
    }

    private boolean hasQingjuSignature(List<UiNode> nodes) {
        return containsAny(nodes, new String[]{
                "扫码用车", "搜停车点", "编号开锁", "计价规则", "电单车",
                "骑行中", "立即还车", "结束用车", "此处可停车", "遇到问题", "此处为可停车区域"
        });
    }

    private UiNode findBestEntryNode(List<UiNode> nodes) {
        String[] priorities = {"青桔骑行", "青桔单车", "滴滴青桔", "骑行"};
        for (String kw : priorities) {
            for (UiNode n : nodes) {
                if (n.label().equals(kw)) return n;
            }
        }
        for (UiNode n : nodes) {
            String lbl = n.label();
            if (lbl.contains("青桔") && lbl.length() <= 8) return n;
        }
        return null;
    }

    private UiNode findReturnButton(List<UiNode> nodes, List<String> keywords) {
        // 1. 精确匹配优先（优先选屏幕下半部分的主操作按钮）
        UiNode bestExact = null;
        for (String kw : keywords) {
            for (UiNode n : nodes) {
                String lbl = n.label();
                if (lbl.equals(kw) && !isExcludedReturnLabel(lbl)) {
                    if (bestExact == null || n.bounds.centerY() > bestExact.bounds.centerY()) {
                        bestExact = n;
                    }
                }
            }
            if (bestExact != null) return bestExact;
        }
        // 2. 短文本包含匹配
        for (String kw : keywords) {
            for (UiNode n : nodes) {
                String lbl = n.label();
                if (lbl.length() <= 10 && lbl.contains(kw) && !isExcludedReturnLabel(lbl)) {
                    return n;
                }
            }
        }
        return null;
    }

    private UiNode findConfirmButton(List<UiNode> nodes, List<String> keywords) {
        for (String kw : keywords) {
            for (UiNode n : nodes) {
                String lbl = n.label();
                if (lbl.equals(kw) && !isExcludedReturnLabel(lbl)) {
                    return n;
                }
            }
        }
        for (String kw : keywords) {
            for (UiNode n : nodes) {
                String lbl = n.label();
                if (lbl.length() <= 8 && lbl.contains(kw) && !isExcludedReturnLabel(lbl)) {
                    return n;
                }
            }
        }
        return null;
    }

    private boolean isExcludedReturnLabel(String lbl) {
        return BikeDecisionRules.isExcludedReturnLabel(lbl);
    }

    private boolean hasMarketingPopup(List<UiNode> nodes) {
        if (findPopupCloseNode(nodes) != null) return true;
        return containsAny(nodes, new String[]{
                "榜单排名更新", "榜单排名", "马上看看"
        });
    }

    private UiNode findPopupCloseNode(List<UiNode> nodes) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = dm.widthPixels;
        int sh = dm.heightPixels;

        for (UiNode n : nodes) {
            String lbl = n.label().toLowerCase();
            if (n.bounds.top < sh * 0.14f && n.bounds.left < sw * 0.20f) continue;

            if (lbl.equals("关闭") || lbl.equals("close") || lbl.equals("×")
                    || lbl.equals("✕") || lbl.equals("我知道了") || lbl.equals("暂不需要")) {
                return n;
            }
            if (n.viewId.toLowerCase().contains("close")
                    && n.bounds.width() < sw * 0.25f && n.bounds.height() < sh * 0.12f) {
                return n;
            }
        }
        return null;
    }

    private UiNode findExactOrPrefixNode(List<UiNode> nodes, String[] words) {
        for (UiNode n : nodes) {
            String lbl = n.label();
            for (String w : words) {
                if (lbl.equals(w) || (lbl.startsWith(w) && lbl.length() <= w.length() + 3)) {
                    return n;
                }
            }
        }
        return null;
    }

    private boolean containsText(List<UiNode> nodes, String target) {
        for (UiNode n : nodes) {
            if (n.label().contains(target)) return true;
        }
        return false;
    }

    private boolean containsAny(List<UiNode> nodes, String[] targets) {
        return findMatchedKeyword(nodes, targets) != null;
    }

    private String findMatchedKeyword(List<UiNode> nodes, String[] targets) {
        for (UiNode n : nodes) {
            String lbl = n.label();
            if (lbl.isEmpty()) continue;
            for (String t : targets) {
                if (lbl.contains(t)) return t;
            }
        }
        return null;
    }

    private void clickNodeByGesture(UiNode node) {
        tapAt(node.bounds.centerX(), node.bounds.centerY());
    }

    private void tapAt(int x, int y) {
        dispatchTap(x, y, 90L, true);
    }

    /**
     * 发送点按手势并监听结果：被系统取消或派发失败时记录日志，并用更长的按压时间自动重试一次。
     */
    private void dispatchTap(final int x, final int y, long durationMs, final boolean allowRetry) {
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0L, durationMs))
                .build();
        boolean accepted = dispatchGesture(gesture, new GestureResultCallback() {
            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                Prefs.appendLog(AutoReturnAccessibilityService.this,
                        "点击手势被系统取消(" + x + "," + y + ")" + (allowRetry ? "，0.4 秒后重试一次" : ""));
                if (allowRetry) {
                    handler.postDelayed(() -> dispatchTap(x, y, 140L, false), 400L);
                }
            }
        }, handler);
        if (!accepted) {
            Prefs.appendLog(this, "点击手势未被接受(" + x + "," + y + ")，请检查无障碍服务是否具备手势能力");
            if (allowRetry) {
                handler.postDelayed(() -> dispatchTap(x, y, 140L, false), 400L);
            }
        }
    }
}
