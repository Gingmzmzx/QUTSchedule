package com.netessx.qutschedule.capture;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.core.content.ContextCompat;

/** 通知被点一下之后，把识别工作交给前台服务，避免广播超时。 */
public class TodoCaptureReceiver extends BroadcastReceiver {

    public static final String ACTION_CAPTURE = "com.netessx.qutschedule.action.CAPTURE_TODO";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_CAPTURE.equals(intent.getAction())) {
            return;
        }
        Intent service = new Intent(context, TodoCaptureService.class)
                .setAction(ACTION_CAPTURE);
        try {
            ContextCompat.startForegroundService(context, service);
        } catch (RuntimeException e) {
            QuickTodoNotifier.notifyError(context, "无法启动截图识别，请从应用内重试");
        }
    }
}
