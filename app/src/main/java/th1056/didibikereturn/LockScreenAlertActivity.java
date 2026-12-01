package th1056.didibikereturn;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 锁屏全屏强提醒页：
 * 在锁屏状态下响铃与持续震动提醒用户“青桔未还车”，
 * 用户一旦解锁手机自动停止提醒并立即拉起滴滴青桔还车；也可点按钮取消本次自动还车。
 */
public class LockScreenAlertActivity extends Activity {
    private Ringtone ringtone;
    private Vibrator vibrator;
    private boolean unlockReceiverReg = false;

    private final BroadcastReceiver unlockReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_USER_PRESENT.equals(intent.getAction())) {
                stopAlarmAndFinish();
                ReturnCoordinator.onDeviceUnlocked(context);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // 如果打开瞬间已经解锁，直接接续执行
        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (km != null && !km.isKeyguardLocked()) {
            ReturnCoordinator.onDeviceUnlocked(this);
            finish();
            return;
        }

        buildUi();
        registerUnlockListener();
        startAlarm();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.parseColor("#112622"));
        int pad = dp(28);
        root.setPadding(pad, pad, pad, pad);

        TextView badge = new TextView(this);
        badge.setText("滴滴青桔 · 未还车告警");
        badge.setTextColor(Color.parseColor("#4CE0C1"));
        badge.setTextSize(16f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        root.addView(badge);

        TextView title = new TextView(this);
        title.setText("\n检测到青桔还车提醒！\n请解锁手机");
        title.setTextColor(Color.WHITE);
        title.setTextSize(26f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("\n解锁后将弹出 3 秒可取消倒计时，未取消则自动打开滴滴青桔还车。");
        sub.setTextColor(Color.parseColor("#C7E3DD"));
        sub.setTextSize(15f);
        sub.setGravity(Gravity.CENTER);
        root.addView(sub);

        Button btnUnlock = makeRoundButton("解锁并立即自动还车", "#0FB89B", Color.WHITE, 16f, dp(36));
        btnUnlock.setOnClickListener(v -> {
            stopAlarm();
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && km.isKeyguardLocked()) {
                km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                    @Override
                    public void onDismissSucceeded() {
                        stopAlarmAndFinish();
                        ReturnCoordinator.onDeviceUnlocked(LockScreenAlertActivity.this);
                    }
                });
            } else {
                stopAlarmAndFinish();
                ReturnCoordinator.onDeviceUnlocked(this);
            }
        });
        root.addView(btnUnlock);

        Button btnMute = makeRoundButton("仅静音（解锁后仍自动还车）", "#24443E", Color.WHITE, 14.5f, dp(14));
        btnMute.setOnClickListener(v -> stopAlarm());
        root.addView(btnMute);

        Button btnCancel = makeRoundButton("我还在骑车，取消本次自动还车", "#3D2424", Color.parseColor("#FFB4A9"), 14f, dp(14));
        btnCancel.setOnClickListener(v -> {
            ReturnCoordinator.cancelPendingTask(this);
            stopAlarmAndFinish();
        });
        root.addView(btnCancel);

        setContentView(root);
    }

    private Button makeRoundButton(String text, String bgHex, int textColor, float textSize, int topMargin) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(textSize);
        btn.setTextColor(textColor);
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(dp(16));
        btn.setBackground(gd);
        btn.setStateListAnimator(null);
        btn.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        btn.setLayoutParams(lp);
        return btn;
    }

    private void registerUnlockListener() {
        IntentFilter filter = new IntentFilter(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(unlockReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(unlockReceiver, filter);
        }
        unlockReceiverReg = true;
    }

    private void startAlarm() {
        try {
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            ringtone = RingtoneManager.getRingtone(this, uri);
            if (ringtone != null) {
                ringtone.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
                if (Build.VERSION.SDK_INT >= 28) {
                    ringtone.setLooping(true);
                }
                ringtone.play();
            }
        } catch (Throwable ignored) {}

        try {
            vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator != null && vibrator.hasVibrator()) {
                vibrator.vibrate(VibrationEffect.createWaveform(
                        new long[]{0, 600, 400, 600, 400}, 0));
            }
        } catch (Throwable ignored) {}
    }

    private void stopAlarm() {
        try {
            if (ringtone != null && ringtone.isPlaying()) ringtone.stop();
        } catch (Throwable ignored) {}
        try {
            if (vibrator != null) vibrator.cancel();
        } catch (Throwable ignored) {}
    }

    private void stopAlarmAndFinish() {
        stopAlarm();
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopAlarm();
        if (unlockReceiverReg) {
            try {
                unregisterReceiver(unlockReceiver);
            } catch (Throwable ignored) {}
            unlockReceiverReg = false;
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
