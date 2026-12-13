package th1056.didibikereturn;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 锁屏解锁后的 3 秒可取消倒计时提示弹窗：
 * - 解锁后弹出清晰卡片，倒计时 3 -> 2 -> 1 秒；
 * - 3 秒内可点「取消还车」中止本次任务；
 * - 3 秒结束默认自动开始还车（也可点「立即还车」跳过等待）。
 */
public class UnlockConfirmActivity extends Activity {
    private static final int COUNTDOWN_SEC = 3;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView tvCountdown;
    private int remaining = COUNTDOWN_SEC;
    private boolean decided = false;

    private String source = "解锁续跑";
    private boolean fromModule = false;
    private boolean ephemeral = true;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (decided || isFinishing()) return;
            remaining--;
            if (remaining <= 0) {
                proceedReturn();
            } else {
                updateCountdownText();
                handler.postDelayed(this, 1000L);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        // 若仍在锁屏界面被误拉起，绝不掐断正在响的锁屏闹铃，也不在锁屏背后空跑倒计时
        if (ReturnCoordinator.isDeviceLockedOrScreenOff(this)) {
            finish();
            return;
        }
        AlarmAlertPlayer.stop(this);

        if (getIntent() != null) {
            String s = getIntent().getStringExtra("source");
            if (s != null && !s.trim().isEmpty()) source = s;
            fromModule = getIntent().getBooleanExtra("from_module", false);
            ephemeral = getIntent().getBooleanExtra("ephemeral", !Prefs.isKeepAliveMode(this));
        }

        // 先前置校验滴滴是否已安装与网络状态，异常时直接报错不倒计时
        if (!RootHelper.isDidiInstalled(this)) {
            decided = true;
            ReturnCoordinator.reportPrecheckError(
                    this,
                    "无法自动还车：未安装滴滴出行",
                    "未检测到滴滴出行（com.sdu.didi.psnger），请先安装并登录滴滴出行。");
            finish();
            return;
        }
        if (!RootHelper.isNetworkAvailable(this)) {
            decided = true;
            ReturnCoordinator.reportPrecheckError(
                    this,
                    "无法自动还车：当前无网络连接",
                    "检测到手机处于断网或飞行模式，无法访问滴滴青桔还车，请联网后手动检查订单。");
            finish();
            return;
        }

        buildUi();
        updateCountdownText();
        handler.postDelayed(tickRunnable, 1000L);
    }

    private void buildUi() {
        Window win = getWindow();
        if (win != null) {
            win.setBackgroundDrawableResource(android.R.color.transparent);
            win.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.dimAmount = 0.45f;
            win.setAttributes(lp);
        }

        LinearLayout backdrop = new LinearLayout(this);
        backdrop.setOrientation(LinearLayout.VERTICAL);
        backdrop.setGravity(Gravity.CENTER);
        backdrop.setPadding(dp(24), dp(24), dp(24), dp(24));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.WHITE);
        cardBg.setCornerRadius(dp(22));
        card.setBackground(cardBg);
        card.setElevation(dp(8));
        card.setPadding(dp(22), dp(24), dp(22), dp(20));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_launcher);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        card.addView(icon, iconLp);

        TextView title = new TextView(this);
        title.setText("即将自动归还青桔单车");
        title.setTextColor(Color.parseColor("#142220"));
        title.setTextSize(18f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(12), 0, dp(6));
        card.addView(title);

        tvCountdown = new TextView(this);
        tvCountdown.setTextColor(Color.parseColor("#088F79"));
        tvCountdown.setTextSize(15f);
        tvCountdown.setTypeface(Typeface.DEFAULT_BOLD);
        tvCountdown.setGravity(Gravity.CENTER);
        tvCountdown.setPadding(0, dp(2), 0, dp(4));
        card.addView(tvCountdown);

        TextView sub = new TextView(this);
        sub.setText("若你仍在骑行或暂不需要还车，请点击下方取消");
        sub.setTextColor(Color.parseColor("#647673"));
        sub.setTextSize(12.5f);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(2), 0, dp(18));
        card.addView(sub);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);

        Button btnCancel = makeButton("取消还车", "#F0F4F3", Color.parseColor("#3B4D4A"));
        btnCancel.setOnClickListener(v -> cancelReturn());
        LinearLayout.LayoutParams lpLeft = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lpLeft.rightMargin = dp(10);
        btnRow.addView(btnCancel, lpLeft);

        Button btnNow = makeButton("立即还车", "#0FB89B", Color.WHITE);
        btnNow.setOnClickListener(v -> proceedReturn());
        LinearLayout.LayoutParams lpRight = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        btnRow.addView(btnNow, lpRight);

        card.addView(btnRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        backdrop.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        setContentView(backdrop);
    }

    private void updateCountdownText() {
        if (tvCountdown != null) {
            tvCountdown.setText(remaining + " 秒后自动打开滴滴执行还车...");
        }
    }

    private void cancelReturn() {
        if (decided) return;
        decided = true;
        handler.removeCallbacks(tickRunnable);
        ReturnCoordinator.cancelPendingTask(this);
        Toast.makeText(this, "已取消本次自动还车", Toast.LENGTH_SHORT).show();
        NotificationHelper.showResultNotification(
                this,
                "已取消本次自动还车",
                "你在解锁后 3 秒内手动取消了自动还车，服务已停止。");
        finish();
    }

    private void proceedReturn() {
        if (decided) return;
        decided = true;
        handler.removeCallbacks(tickRunnable);
        Prefs.appendLog(this, "解锁 3 秒确认通过，立即开始自动还车(" + source + ")");

        if (fromModule) {
            // 通知 KernelSU 模块由 uid=0 直接拉起滴滴青桔（免疫 MIUI 后台弹出限制）
            writeUnlockConfirmedFlag(this);
        } else {
            ReturnCoordinator.executeNowWithOptions(this, "解锁确认-" + source, false, ephemeral);
        }
        finish();
    }

    public static void writeUnlockConfirmedFlag(Context ctx) {
        try {
            File dir = ctx.getExternalFilesDir(null);
            if (dir != null) {
                File out = new File(dir, "unlock_confirmed.flag");
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    fos.write((System.currentTimeMillis() + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onBackPressed() {
        cancelReturn();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(tickRunnable);
    }

    private Button makeButton(String text, String bgHex, int textColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(textColor);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(dp(14));
        b.setBackground(gd);
        b.setStateListAnimator(null);
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
