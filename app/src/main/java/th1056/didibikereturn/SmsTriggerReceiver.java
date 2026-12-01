package th1056.didibikereturn;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Telephony;
import android.telephony.SmsMessage;

/**
 * 短信广播接收器（补充通道）：
 * 即使系统短信关闭了通知栏提醒，只要授予 RECEIVE_SMS 权限仍可实时捕获。
 */
public class SmsTriggerReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) {
            return;
        }
        try {
            SmsMessage[] msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent);
            if (msgs == null || msgs.length == 0) return;

            StringBuilder body = new StringBuilder();
            String sender = "";
            for (SmsMessage m : msgs) {
                if (m == null) continue;
                if (sender.isEmpty() && m.getOriginatingAddress() != null) {
                    sender = m.getOriginatingAddress();
                }
                if (m.getMessageBody() != null) {
                    body.append(m.getMessageBody());
                }
            }
            String fullBody = body.toString();
            if (TriggerMatcher.matchesReminderText(fullBody)) {
                ReturnCoordinator.onTriggerReceived(context, "短信-" + sender, fullBody, false);
            }
        } catch (Throwable t) {
            Prefs.appendLog(context, "解析短信广播异常：" + t.getMessage());
        }
    }
}
