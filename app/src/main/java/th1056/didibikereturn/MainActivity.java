package th1056.didibikereturn;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 青桔自动还车助手 · 现代精简主界面（纯原生 Android View，零第三方依赖）：
 * - 顶部青桔渐变 Hero 状态卡 + 主开关
 * - KernelSU 零常驻 / 免 Root 独立版 分段切换
 * - 按模式动态呈现的清晰权限列表 + 弹窗式高级识别规则设置
 * - 仅保留一个「模拟收到还车短信」全流程测试入口与倒序精简日志
 */
public class MainActivity extends Activity {
    private static final int REQ_PERMS = 1001;
    private static final String MODULE_TRIGGER_SCRIPT =
            "/data/adb/modules/didibikereturn-watcher/trigger_return.sh";
    private static final String GITHUB_RELEASES_URL =
            "https://github.com/th-1056/DidiBikeReturn/releases/latest";

    private static final int COLOR_BG = Color.parseColor("#F2F6F5");
    private static final int COLOR_PRIMARY = Color.parseColor("#0FB89B");
    private static final int COLOR_PRIMARY_DARK = Color.parseColor("#088F79");
    private static final int COLOR_TEXT_MAIN = Color.parseColor("#142220");
    private static final int COLOR_TEXT_SUB = Color.parseColor("#647673");
    private static final int COLOR_DIVIDER = Color.parseColor("#ECF1F0");

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private boolean rootAvailable = false;
    private boolean moduleInstalled = false;

    // 顶部 Hero
    private TextView tvHeroModeSub;
    private TextView tvHeroStatusDot;
    private TextView tvHeroToggle;

    // 分段切换
    private TextView tabKernelSu;
    private TextView tabNonRoot;
    private TextView tvModeDesc;

    // 动态权限容器
    private LinearLayout permListContainer;
    private TextView tvGuideLink;

    // 测试与日志
    private TextView tvTestHint;
    private TextView tvLogs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 纯免 Root 分享版强制运行在免 Root 模式，隐藏 KernelSU 入口
        if (!AppFlavor.ENABLE_KERNELSU_MODE && !Prefs.isKeepAliveMode(this)) {
            Prefs.setKeepAliveMode(this, true);
        }
        NotificationHelper.ensureChannels(this);
        buildUi();
        configureSystemBars();
        detectEnvironmentAsync();
        requestBasicPermissionsIfNeeded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUi();
        if (Prefs.isEnabled(this) && Prefs.isKeepAliveMode(this)) {
            ReturnCoordinator.ensureMonitorServiceRunning(this);
        }
    }

    @SuppressWarnings("deprecation")
    private void configureSystemBars() {
        try {
            Window win = getWindow();
            if (win == null) return;
            win.setStatusBarColor(COLOR_BG);
            win.setNavigationBarColor(COLOR_BG);
            View decor = win.getDecorView();
            if (decor == null) return;
            if (Build.VERSION.SDK_INT >= 30) {
                win.setDecorFitsSystemWindows(true);
                WindowInsetsController ctrl = decor.getWindowInsetsController();
                if (ctrl != null) {
                    ctrl.setSystemBarsAppearance(
                            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                }
            } else {
                decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
        } catch (Throwable ignored) {}
    }

    private void buildUi() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(COLOR_BG);

        // 顶部状态栏独立占位条，彻底防止列表滚动时内容与状态栏时间电量重叠
        View statusSpacer = new View(this);
        statusSpacer.setBackgroundColor(COLOR_BG);
        LinearLayout.LayoutParams spacerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
        outer.addView(statusSpacer, spacerLp);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int hPad = dp(18);
        root.setPadding(hPad, dp(10), hPad, dp(28));

        outer.setOnApplyWindowInsetsListener((v, insets) -> {
            int top = insets.getSystemWindowInsetTop();
            int bottom = insets.getSystemWindowInsetBottom();
            spacerLp.height = Math.max(dp(24), top);
            statusSpacer.setLayoutParams(spacerLp);
            root.setPadding(hPad, dp(10), hPad, Math.max(dp(24), bottom + dp(14)));
            return insets;
        });

        // 1. 顶部 Hero 渐变卡片
        root.addView(buildHeroCard());

        // 2. 运行模式分段切换卡片（纯免 Root 分享版自动隐藏，保持界面极简）
        if (AppFlavor.ENABLE_KERNELSU_MODE) {
            root.addView(buildModeCard());
        }

        // 3. 权限与规则卡片
        root.addView(buildPermissionCard());

        // 4. 全流程测试卡片（仅保留模拟收到短信一个入口）
        root.addView(buildTestCard());

        // 5. 最近运行记录卡片
        root.addView(buildLogCard());

        scroll.addView(root);
        outer.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(outer);
    }

    private View buildHeroCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable grad = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#14C8A8"), Color.parseColor("#0A8E7A")});
        grad.setCornerRadius(dp(22));
        card.setBackground(grad);
        card.setElevation(dp(4));
        card.setPadding(dp(20), dp(20), dp(20), dp(18));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(16);
        card.setLayoutParams(cardLp);

        // 上半：图标 + 标题 + 胶囊总开关
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_launcher);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        iconLp.rightMargin = dp(12);
        topRow.addView(icon, iconLp);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleBox.setLayoutParams(titleLp);

        TextView tvTitle = new TextView(this);
        tvTitle.setText("青桔自动还车");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(20f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        titleBox.addView(tvTitle);

        tvHeroModeSub = new TextView(this);
        tvHeroModeSub.setTextColor(Color.parseColor("#D8FFF7"));
        tvHeroModeSub.setTextSize(12.5f);
        tvHeroModeSub.setPadding(0, dp(2), 0, 0);
        titleBox.addView(tvHeroModeSub);
        topRow.addView(titleBox);

        tvHeroToggle = new TextView(this);
        tvHeroToggle.setTextSize(13f);
        tvHeroToggle.setTypeface(Typeface.DEFAULT_BOLD);
        tvHeroToggle.setPadding(dp(14), dp(7), dp(14), dp(7));
        tvHeroToggle.setOnClickListener(v -> toggleMasterEnabled());
        topRow.addView(tvHeroToggle);

        card.addView(topRow);

        // 下半：半透明状态胶囊条
        tvHeroStatusDot = new TextView(this);
        tvHeroStatusDot.setTextColor(Color.WHITE);
        tvHeroStatusDot.setTextSize(12.5f);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(Color.parseColor("#26FFFFFF"));
        pillBg.setCornerRadius(dp(12));
        tvHeroStatusDot.setBackground(pillBg);
        tvHeroStatusDot.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(16);
        card.addView(tvHeroStatusDot, statusLp);

        return card;
    }

    private View buildModeCard() {
        LinearLayout card = makeWhiteCard();
        card.addView(makeCardTitle("运行模式"));

        // 分段胶囊槽
        LinearLayout segWrap = new LinearLayout(this);
        segWrap.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable segBg = new GradientDrawable();
        segBg.setColor(Color.parseColor("#E8F0EE"));
        segBg.setCornerRadius(dp(14));
        segWrap.setBackground(segBg);
        segWrap.setPadding(dp(4), dp(4), dp(4), dp(4));

        tabKernelSu = makeSegmentTab("KernelSU 模式", v -> switchMode(false));
        tabNonRoot = makeSegmentTab("免 Root 模式", v -> switchMode(true));
        segWrap.addView(tabKernelSu);
        segWrap.addView(tabNonRoot);

        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        segLp.topMargin = dp(10);
        card.addView(segWrap, segLp);

        tvModeDesc = new TextView(this);
        tvModeDesc.setTextSize(12.5f);
        tvModeDesc.setTextColor(COLOR_TEXT_SUB);
        tvModeDesc.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = dp(10);
        card.addView(tvModeDesc, descLp);

        return card;
    }

    private View buildPermissionCard() {
        LinearLayout card = makeWhiteCard();
        card.addView(makeCardTitle("权限与规则"));

        permListContainer = new LinearLayout(this);
        permListContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        listLp.topMargin = dp(6);
        card.addView(permListContainer, listLp);

        tvGuideLink = new TextView(this);
        tvGuideLink.setText(BrandCompatHelper.getBrandDisplayName() + " 后台与受限设置指引 ›");
        tvGuideLink.setTextSize(12.5f);
        tvGuideLink.setTextColor(COLOR_PRIMARY_DARK);
        tvGuideLink.setPadding(0, dp(10), 0, dp(2));
        tvGuideLink.setOnClickListener(v -> showSetupGuideDialog());
        card.addView(tvGuideLink);

        return card;
    }

    private View buildTestCard() {
        LinearLayout card = makeWhiteCard();
        card.addView(makeCardTitle("全流程验证"));

        tvTestHint = new TextView(this);
        tvTestHint.setTextSize(12.5f);
        tvTestHint.setTextColor(COLOR_TEXT_SUB);
        tvTestHint.setLineSpacing(dp(3), 1f);
        tvTestHint.setPadding(0, dp(4), 0, dp(12));
        card.addView(tvTestHint);

        Button btnSim = new Button(this);
        btnSim.setText("模拟收到还车短信");
        btnSim.setAllCaps(false);
        btnSim.setTextSize(15f);
        btnSim.setTypeface(Typeface.DEFAULT_BOLD);
        btnSim.setTextColor(Color.WHITE);
        GradientDrawable btnBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{COLOR_PRIMARY, COLOR_PRIMARY_DARK});
        btnBg.setCornerRadius(dp(14));
        btnSim.setBackground(btnBg);
        btnSim.setStateListAnimator(null);
        btnSim.setPadding(dp(16), dp(13), dp(16), dp(13));
        btnSim.setOnClickListener(v -> runFullFlowSimulation());
        card.addView(btnSim);

        return card;
    }

    private View buildLogCard() {
        LinearLayout card = makeWhiteCard();

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = makeCardTitle("运行记录");
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(title, tlp);

        header.addView(makeTextAction("刷新", v -> refreshUi()));
        TextView btnDiag = makeTextAction("复制诊断", v -> copyDiagnosticsReport());
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.leftMargin = dp(10);
        header.addView(btnDiag, dlp);
        TextView btnClear = makeTextAction("清空", v -> {
            Prefs.clearLogs(this);
            refreshUi();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(10);
        header.addView(btnClear, clp);
        card.addView(header);

        tvLogs = new TextView(this);
        tvLogs.setTextSize(11.5f);
        tvLogs.setTypeface(Typeface.MONOSPACE);
        tvLogs.setTextColor(Color.parseColor("#354542"));
        tvLogs.setLineSpacing(dp(3), 1f);
        GradientDrawable logBg = new GradientDrawable();
        logBg.setColor(Color.parseColor("#F6F9F8"));
        logBg.setCornerRadius(dp(12));
        tvLogs.setBackground(logBg);
        tvLogs.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        logLp.topMargin = dp(10);
        card.addView(tvLogs, logLp);

        return card;
    }

    private void toggleMasterEnabled() {
        boolean next = !Prefs.isEnabled(this);
        Prefs.setEnabled(this, next);
        if (next && Prefs.isKeepAliveMode(this)) {
            ReturnCoordinator.ensureMonitorServiceRunning(this);
            Prefs.appendLog(this, "已开启自动还车（免 Root 独立模式）");
        } else if (next) {
            Prefs.appendLog(this, "已开启自动还车（KernelSU 零常驻模式）");
        } else {
            stopService(new Intent(this, MonitorForegroundService.class));
            Prefs.appendLog(this, "已暂停自动还车");
        }
        refreshUi();
    }

    private void switchMode(boolean keepAliveMode) {
        if (Prefs.isKeepAliveMode(this) == keepAliveMode) return;
        Prefs.setKeepAliveMode(this, keepAliveMode);
        if (keepAliveMode) {
            if (Prefs.isEnabled(this)) {
                ReturnCoordinator.ensureMonitorServiceRunning(this);
            }
            Prefs.appendLog(this, "已切换为：免 Root 独立版（常驻通知与无障碍）");
        } else {
            ReturnCoordinator.stopMonitorCompletely(this);
            Prefs.appendLog(this, "已切换为：KernelSU 零常驻模式（无常驻保活通知）");
        }
        refreshUi();
    }

    private void runFullFlowSimulation() {
        // 前置错误拦截：未安装滴滴或无网络时直接弹窗报错，避免空转
        if (!RootHelper.isDidiInstalled(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("未检测到滴滴出行 App")
                    .setMessage("本设备尚未安装「滴滴出行」（com.sdu.didi.psnger），无法打开青桔骑行还车。请先安装并登录滴滴出行。")
                    .setPositiveButton("知道了", null)
                    .show();
            Prefs.appendLog(this, "[报错] 模拟测试取消：未安装滴滴出行 App");
            refreshUi();
            return;
        }
        if (!RootHelper.isNetworkAvailable(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("当前无网络连接")
                    .setMessage("检测到手机处于断网或飞行模式，无法访问滴滴青桔还车，请先联网后再试。")
                    .setPositiveButton("知道了", null)
                    .show();
            Prefs.appendLog(this, "[报错] 模拟测试取消：当前无网络连接");
            refreshUi();
            return;
        }

        String fakeSms = "【滴滴青桔】还车提醒：检测到您的车辆已静止较长时间但未还车，目前仍在计费。若您已使用完毕，请尽快前往APP结束订单，避免额外费用。";

        // 情况 1：无障碍服务已经运行 -> 直接走完整状态机流程
        if (AutoReturnAccessibilityService.getInstance() != null) {
            ReturnCoordinator.onTriggerReceived(this, "手动模拟", fakeSms, true);
            refreshUi();
            return;
        }

        // 情况 2：KernelSU 零常驻模式下平时关闭无障碍 -> 尝试直接调用 KernelSU 模块脚本走真实按需唤醒 + 回收链路
        if (!Prefs.isKeepAliveMode(this)) {
            Toast.makeText(this, "正在通过 KernelSU 模块触发全流程测试...", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                boolean ok = RootHelper.execSu(
                        "/data/adb/ksu/bin/busybox setsid " + MODULE_TRIGGER_SCRIPT
                                + " \"App模拟短信\" </dev/null >/dev/null 2>&1 &", 4);
                uiHandler.post(() -> {
                    if (ok) {
                        Prefs.appendLog(this, "已通过 KernelSU 模块触发零常驻全流程测试");
                        refreshUi();
                    } else {
                        new AlertDialog.Builder(this)
                                .setTitle("当前处于 KernelSU 零常驻模式")
                                .setMessage("零常驻模式下平时不保持无障碍常开，且本应用尚未获取 Root 权限来直接调用模块测试脚本。\n\n你可以：\n1. 在 KernelSU 管理器中授予「青桔自动还车」Root 权限后再点测试；\n2. 或先去系统设置临时开启无障碍服务，再回来点模拟测试。")
                                .setPositiveButton("去开启无障碍", (d, w) ->
                                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                                .setNegativeButton("知道了", null)
                                .show();
                    }
                });
            }, "ksu-sim-trigger").start();
            return;
        }

        // 情况 3：免 Root 独立版但未开无障碍 -> 引导开启
        new AlertDialog.Builder(this)
                .setTitle("请先开启无障碍服务")
                .setMessage("自动进入青桔页并点击“还车”需要开启「青桔自动还车无障碍」服务。开启后即可一键走完整测试流程。")
                .setPositiveButton("去开启", (d, w) ->
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                .setNegativeButton("取消", null)
                .show();
    }

    private void detectEnvironmentAsync() {
        if (!AppFlavor.ENABLE_KERNELSU_MODE) {
            rootAvailable = false;
            moduleInstalled = false;
            uiHandler.post(this::refreshUi);
            return;
        }
        new Thread(() -> {
            boolean avail = RootHelper.isRootAvailable();
            boolean hasMod = avail && RootHelper.execSu("[ -x " + MODULE_TRIGGER_SCRIPT + " ]", 3);
            rootAvailable = avail;
            moduleInstalled = hasMod;
            if (!Prefs.isRootInitialized(MainActivity.this)) {
                Prefs.setUseRoot(MainActivity.this, avail);
            }
            uiHandler.post(this::refreshUi);
        }, "env-check").start();
    }

    private void refreshUi() {
        boolean enabled = Prefs.isEnabled(this);
        boolean keepAlive = !AppFlavor.ENABLE_KERNELSU_MODE || Prefs.isKeepAliveMode(this);
        boolean notifOk = isNotificationListenerEnabled();
        boolean a11yOk = AutoReturnAccessibilityService.getInstance() != null || isAccessibilityEnabled();
        boolean overlayOk = Settings.canDrawOverlays(this);
        boolean smsOk = checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
        boolean postNotifOk = Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean batteryOk = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());

        // 1. 刷新顶部 Hero
        tvHeroModeSub.setText(keepAlive
                ? (AppFlavor.ENABLE_KERNELSU_MODE ? "免 Root 独立模式" : "通用免 Root 版")
                : "KernelSU 零常驻模式");

        GradientDrawable toggleBg = new GradientDrawable();
        toggleBg.setCornerRadius(dp(18));
        if (enabled) {
            toggleBg.setColor(Color.WHITE);
            tvHeroToggle.setText("已开启");
            tvHeroToggle.setTextColor(COLOR_PRIMARY_DARK);
        } else {
            toggleBg.setColor(Color.parseColor("#33000000"));
            tvHeroToggle.setText("已暂停");
            tvHeroToggle.setTextColor(Color.parseColor("#E6F7F4"));
        }
        tvHeroToggle.setBackground(toggleBg);

        if (!enabled) {
            tvHeroStatusDot.setText("○ 自动还车当前已暂停，点击右上角可随时恢复");
        } else if (!keepAlive) {
            String ksuTip = moduleInstalled
                    ? "● KernelSU 监听模块运行就绪，平时零进程、零保活通知"
                    : "● 已启用 KernelSU 零常驻模式，由内核模块收到短信后按需唤醒";
            tvHeroStatusDot.setText(ksuTip);
        } else if (notifOk && a11yOk) {
            tvHeroStatusDot.setText(overlayOk
                    ? "● 通知监听、无障碍与防拦截悬浮窗均已就绪"
                    : "● 核心监听已就绪（建议开启悬浮窗防解锁弹窗被拦截）");
        } else {
            tvHeroStatusDot.setText("● 还有必要权限未开启，请先完成下方标注“去开启”的项目");
        }

        // 2. 刷新分段器样式（仅完整版可见）
        if (tabKernelSu != null && tabNonRoot != null && tvModeDesc != null) {
            styleSegmentTab(tabKernelSu, !keepAlive);
            styleSegmentTab(tabNonRoot, keepAlive);
            tvModeDesc.setText(keepAlive
                    ? "适合未 Root 手机：通过通知监听 + 无障碍独立完成还车，可直接把安装包分享给不同品牌朋友使用。"
                    : "适合已 Root 手机：搭配 KernelSU 短信监听模块，平时完全不驻留 App 与无障碍，也无需保活通知。");
        }

        // 3. 动态重建权限与规则列表
        boolean didiInstalled = RootHelper.isDidiInstalled(this);
        permListContainer.removeAllViews();
        boolean firstRowAdded = false;
        if (!didiInstalled) {
            addSettingRow(
                    "滴滴出行 App（未安装）",
                    "未检测到 com.sdu.didi.psnger，请先安装并登录滴滴出行",
                    "需安装", false,
                    v -> Toast.makeText(this, "请前往应用商店安装“滴滴出行”并登录账号", Toast.LENGTH_LONG).show(),
                    false);
            firstRowAdded = true;
        }
        if (!keepAlive) {
            String ksuBadge = moduleInstalled ? "已连接" : (rootAvailable ? "去下载" : "查看/下载");
            boolean ksuOk = moduleInstalled;
            String ksuSub = moduleInstalled
                    ? "已检测到 didibikereturn-watcher，无需常驻保活通知"
                    : (rootAvailable
                            ? "未检测到监听模块，点此前往 GitHub Releases 下载并在 KernelSU 刷入"
                            : "若已装模块可忽略；未安装请点此前往 GitHub Releases 下载模块");
            addSettingRow(
                    "KernelSU 监听模块",
                    ksuSub,
                    ksuBadge, ksuOk,
                    v -> {
                        if (moduleInstalled) {
                            Toast.makeText(this, "KernelSU 监听模块已连接运行中", Toast.LENGTH_SHORT).show();
                            detectEnvironmentAsync();
                        } else {
                            showModuleDownloadDialog();
                        }
                    }, firstRowAdded);
            addSettingRow(
                    "通知发送与锁屏提醒",
                    postNotifOk ? "已授权，用于结果/报错通知与锁屏强提醒" : "用于发送还车结果、报错提示与锁屏强提醒",
                    postNotifOk ? "已就绪" : "去开启", postNotifOk,
                    v -> requestBasicPermissionsIfNeeded(), true);
            addSettingRow(
                    "还车按钮识别规则",
                    "当前优先词：" + shortPreview(Prefs.getReturnKeywordsRaw(this), 18),
                    "编辑", true, v -> showKeywordsDialog(), true);
            tvGuideLink.setVisibility(View.GONE);
            tvTestHint.setText("将模拟收到滴滴青桔“还车提醒”短信，依次拉起滴滴进青桔页、等待 3 秒稳定后点击底部「还车」，结束后自动回收零常驻状态。");
        } else {
            addSettingRow(
                    "通知读取权限（必备）",
                    "捕获滴滴青桔提醒短信，避开国产系统短信广播拦截",
                    notifOk ? "已就绪" : "去开启", notifOk,
                    v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)), firstRowAdded);
            addSettingRow(
                    "无障碍服务（必备）",
                    "自动进入滴滴青桔骑行页、关闭营销弹窗并点击还车",
                    a11yOk ? "已就绪" : "去开启", a11yOk,
                    v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)), true);
            addSettingRow(
                    "悬浮窗防拦截（推荐）",
                    "豁免 Android 14+ 后台限制，确保解锁后能弹出 3 秒确认并拉起滴滴",
                    overlayOk ? "已就绪" : "去开启", overlayOk,
                    v -> BrandCompatHelper.openOverlaySettings(this), true);
            addSettingRow(
                    "忽略电池优化（推荐）",
                    "防止后台或锁屏时被厂商省电策略清理中断",
                    batteryOk ? "已就绪" : "去开启", batteryOk,
                    v -> requestIgnoreBatteryOptimization(), true);
            addSettingRow(
                    "短信读取与结果通知",
                    (smsOk && postNotifOk) ? "支持隐私隐藏时回查短信库与结果通知" : "规避国产系统隐藏短信正文并推送结果通知",
                    (smsOk && postNotifOk) ? "已就绪" : "去授权", smsOk && postNotifOk,
                    v -> requestBasicPermissionsIfNeeded(), true);
            addSettingRow(
                    "还车按钮识别规则",
                    "当前优先词：" + shortPreview(Prefs.getReturnKeywordsRaw(this), 18),
                    "编辑", true, v -> showKeywordsDialog(), true);
            tvGuideLink.setVisibility(View.VISIBLE);
            tvTestHint.setText("将模拟收到滴滴青桔“还车提醒”短信，自动打开滴滴进入青桔页、等待 3 秒稳定后点击底部「还车」（失败每 3 秒周期补点）。");
        }

        // 4. 刷新倒序精简日志（最新记录置顶，最多展示 12 条）
        tvLogs.setText(formatRecentLogs(Prefs.getLogs(this), 12));
    }

    private void addSettingRow(String title, String sub, String badgeText, boolean ok,
                               View.OnClickListener click, boolean withTopDivider) {
        if (withTopDivider) {
            View div = new View(this);
            div.setBackgroundColor(COLOR_DIVIDER);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
            permListContainer.addView(div, dlp);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        row.setOnClickListener(click);

        View dot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(ok ? COLOR_PRIMARY : Color.parseColor("#E67E22"));
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.rightMargin = dp(10);
        row.addView(dot, dotLp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.rightMargin = dp(10);
        texts.setLayoutParams(tlp);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(14.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(COLOR_TEXT_MAIN);
        texts.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setText(sub);
        tvSub.setTextSize(12f);
        tvSub.setTextColor(COLOR_TEXT_SUB);
        tvSub.setPadding(0, dp(2), 0, 0);
        texts.addView(tvSub);
        row.addView(texts);

        TextView badge = new TextView(this);
        badge.setText(badgeText);
        badge.setTextSize(12f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable bBg = new GradientDrawable();
        bBg.setCornerRadius(dp(12));
        if (ok) {
            bBg.setColor(Color.parseColor("#E6F7F3"));
            badge.setTextColor(COLOR_PRIMARY_DARK);
        } else {
            bBg.setColor(Color.parseColor("#FFF2E2"));
            badge.setTextColor(Color.parseColor("#C2620A"));
        }
        badge.setBackground(bBg);
        badge.setPadding(dp(11), dp(5), dp(11), dp(5));
        row.addView(badge);

        permListContainer.addView(row);
    }

    private void showKeywordsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));

        TextView l1 = new TextView(this);
        l1.setText("还车按钮候选文案（逗号分隔，按先后优先）：");
        l1.setTextSize(13f);
        l1.setTextColor(COLOR_TEXT_SUB);
        box.addView(l1);

        EditText etReturn = new EditText(this);
        etReturn.setText(Prefs.getReturnKeywordsRaw(this));
        etReturn.setTextSize(13.5f);
        box.addView(etReturn);

        TextView l2 = new TextView(this);
        l2.setText("二次确认弹窗候选文案：");
        l2.setTextSize(13f);
        l2.setTextColor(COLOR_TEXT_SUB);
        l2.setPadding(0, dp(10), 0, 0);
        box.addView(l2);

        EditText etConfirm = new EditText(this);
        etConfirm.setText(Prefs.getConfirmKeywordsRaw(this));
        etConfirm.setTextSize(13.5f);
        box.addView(etConfirm);

        new AlertDialog.Builder(this)
                .setTitle("自定义还车按钮规则")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    Prefs.setReturnKeywordsRaw(this, etReturn.getText().toString());
                    Prefs.setConfirmKeywordsRaw(this, etConfirm.getText().toString());
                    Prefs.appendLog(this, "已更新自定义还车按钮文案");
                    Toast.makeText(this, "规则已保存", Toast.LENGTH_SHORT).show();
                    refreshUi();
                })
                .setNeutralButton("恢复默认", (d, w) -> {
                    Prefs.setReturnKeywordsRaw(this, Prefs.DEFAULT_RETURN_KEYWORDS);
                    Prefs.setConfirmKeywordsRaw(this, Prefs.DEFAULT_CONFIRM_KEYWORDS);
                    Toast.makeText(this, "已恢复默认规则", Toast.LENGTH_SHORT).show();
                    refreshUi();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showModuleDownloadDialog() {
        String msg = rootAvailable
                ? "当前设备已获取 Root，但未检测到 KernelSU 监听模块（didibikereturn-watcher）。\n\n"
                        + "请点击下方前往 GitHub Releases 下载最新的 didibikereturn-kernelsu-module.zip，在 KernelSU 管理器中刷入并重启，即可实现平时零进程、零常驻通知的按需还车。"
                : "未检测到本应用的 Root 授权或模块尚未安装。\n\n"
                        + "• 若你已在 KernelSU 刷入 didibikereturn-watcher 模块，可授予本应用 Root 以显示实时连接状态（不授 Root 模块也照常在内核工作）；\n"
                        + "• 若尚未安装模块，请前往 GitHub Releases 下载模块压缩包并在 KernelSU 管理器中刷入。";
        new AlertDialog.Builder(this)
                .setTitle("KernelSU 监听模块安装")
                .setMessage(msg)
                .setPositiveButton("前往 GitHub 下载", (d, w) -> openUrl(GITHUB_RELEASES_URL))
                .setNeutralButton("重新检测", (d, w) -> {
                    Toast.makeText(this, "正在重新检测模块状态...", Toast.LENGTH_SHORT).show();
                    detectEnvironmentAsync();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void openUrl(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开浏览器，请手动访问：" + url, Toast.LENGTH_LONG).show();
        }
    }

    private void showSetupGuideDialog() {
        new AlertDialog.Builder(this)
                .setTitle("跨品牌配置指引")
                .setMessage(BrandCompatHelper.buildBrandGuideText())
                .setPositiveButton("去自启动/后台管理", (d, w) ->
                        BrandCompatHelper.openBrandAutoStartOrDetails(this))
                .setNeutralButton("应用信息", (d, w) ->
                        BrandCompatHelper.openAppDetails(this))
                .setNegativeButton("知道了", null)
                .show();
    }

    private void copyDiagnosticsReport() {
        String report = BrandCompatHelper.buildSanitizedDiagnostics(this);
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("DidiBikeReturnDiagnostics", report));
            Toast.makeText(this, "已复制脱敏诊断报告（不含手机号与位置），可直接发给开发者排障", Toast.LENGTH_LONG).show();
        }
    }

    private void requestBasicPermissionsIfNeeded() {
        List<String> req = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) {
            req.add(Manifest.permission.RECEIVE_SMS);
        }
        if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            req.add(Manifest.permission.READ_SMS);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            req.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!req.isEmpty()) {
            requestPermissions(req.toArray(new String[0]), REQ_PERMS);
        }
    }

    private void requestIgnoreBatteryOptimization() {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    private boolean isNotificationListenerEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        if (TextUtils.isEmpty(flat)) return false;
        ComponentName cn = new ComponentName(this, BikeNotificationListenerService.class);
        return flat.contains(cn.flattenToString()) || flat.contains(cn.flattenToShortString());
    }

    private boolean isAccessibilityEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(flat)) return false;
        ComponentName cn = new ComponentName(this, AutoReturnAccessibilityService.class);
        return flat.contains(cn.flattenToString()) || flat.contains(cn.flattenToShortString());
    }

    private LinearLayout makeWhiteCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(18));
        bg.setStroke(dp(1), Color.parseColor("#E8EFEF"));
        card.setBackground(bg);
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        card.setLayoutParams(lp);
        return card;
    }

    private TextView makeCardTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(15f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(COLOR_TEXT_MAIN);
        return tv;
    }

    private TextView makeSegmentTab(String text, View.OnClickListener click) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(8), dp(10), dp(8), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(click);
        return tv;
    }

    private void styleSegmentTab(TextView tv, boolean selected) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(11));
        if (selected) {
            bg.setColor(Color.WHITE);
            tv.setTextColor(COLOR_PRIMARY_DARK);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setElevation(dp(2));
        } else {
            bg.setColor(Color.TRANSPARENT);
            tv.setTextColor(COLOR_TEXT_SUB);
            tv.setTypeface(Typeface.DEFAULT);
            tv.setElevation(0f);
        }
        tv.setBackground(bg);
    }

    private TextView makeTextAction(String text, View.OnClickListener click) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12.5f);
        tv.setTextColor(COLOR_PRIMARY_DARK);
        tv.setPadding(dp(6), dp(4), dp(6), dp(4));
        tv.setOnClickListener(click);
        return tv;
    }

    private static String shortPreview(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "...";
    }

    private static String formatRecentLogs(String raw, int limit) {
        if (raw == null || raw.trim().isEmpty()) return "暂无运行记录";
        String[] lines = raw.trim().split("\\r?\\n");
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (int i = lines.length - 1; i >= 0 && count < limit; i--) {
            String l = lines[i].trim();
            if (l.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(l);
            count++;
        }
        return sb.length() == 0 ? "暂无运行记录" : sb.toString();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
