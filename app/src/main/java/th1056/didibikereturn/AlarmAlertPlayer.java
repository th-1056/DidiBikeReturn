package th1056.didibikereturn;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

/**
 * 锁屏强提醒的持续闹铃：走闹钟音频流（USAGE_ALARM）循环响铃 + 循环震动，
 * 不依赖全屏页面是否被系统放行，揣在口袋里也能听见。
 * 解锁、取消、任务开始或 40 秒超时后自动停止，并恢复被临时调高的闹钟音量。
 */
public final class AlarmAlertPlayer {
    private static final long AUTO_STOP_MS = 40_000L;
    private static final float MIN_VOLUME_RATIO = 0.8f;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable AUTO_STOP = AlarmAlertPlayer::stopInternal;

    private static Ringtone ringtone;
    private static Vibrator vibrator;
    private static PowerManager.WakeLock wakeLock;
    private static AudioManager audio;
    private static int savedAlarmVolume = -1;
    private static boolean playing = false;

    private AlarmAlertPlayer() {}

    public static void start(Context ctx) {
        final Context app = ctx.getApplicationContext();
        MAIN.post(() -> startInternal(app));
    }

    public static void stop(Context ctx) {
        MAIN.post(AlarmAlertPlayer::stopInternal);
    }

    public static boolean isPlaying() {
        return playing;
    }

    private static void startInternal(Context app) {
        if (playing) return;
        playing = true;
        MAIN.removeCallbacks(AUTO_STOP);
        MAIN.postDelayed(AUTO_STOP, AUTO_STOP_MS);

        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DidiBikeReturn:AlarmPlayer");
                wakeLock.acquire(AUTO_STOP_MS + 3_000L);
            }
        } catch (Throwable ignored) {}

        try {
            audio = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (audio != null) {
                int max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM);
                int cur = audio.getStreamVolume(AudioManager.STREAM_ALARM);
                int target = Math.max(1, Math.round(max * MIN_VOLUME_RATIO));
                if (cur < target) {
                    savedAlarmVolume = cur;
                    audio.setStreamVolume(AudioManager.STREAM_ALARM, target, 0);
                }
            }
        } catch (Throwable ignored) {}

        try {
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            ringtone = RingtoneManager.getRingtone(app, uri);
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
        } catch (Throwable t) {
            Prefs.appendLog(app, "闹铃播放失败：" + t.getMessage());
        }

        try {
            vibrator = (Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator != null && vibrator.hasVibrator()) {
                AudioAttributes va = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                @SuppressWarnings("deprecation")
                Runnable r = () -> vibrator.vibrate(VibrationEffect.createWaveform(
                        new long[]{0, 700, 400, 700, 400}, 0), va);
                r.run();
            }
        } catch (Throwable ignored) {}

        Prefs.appendLog(app, "锁屏闹铃已响起（闹钟音量，解锁或取消后停止）");
    }

    private static void stopInternal() {
        MAIN.removeCallbacks(AUTO_STOP);
        if (!playing) return;
        playing = false;
        try {
            if (ringtone != null && ringtone.isPlaying()) ringtone.stop();
        } catch (Throwable ignored) {}
        ringtone = null;
        try {
            if (vibrator != null) vibrator.cancel();
        } catch (Throwable ignored) {}
        try {
            if (audio != null && savedAlarmVolume >= 0) {
                audio.setStreamVolume(AudioManager.STREAM_ALARM, savedAlarmVolume, 0);
            }
        } catch (Throwable ignored) {}
        savedAlarmVolume = -1;
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {}
        wakeLock = null;
    }
}
