package com.netessx.qutschedule.capture;

import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.netessx.qutschedule.R;
import com.netessx.qutschedule.ai.AiClient;
import com.netessx.qutschedule.data.AiDebugStore;
import com.netessx.qutschedule.data.AiSettings;
import com.netessx.qutschedule.data.ScheduleStore;
import com.netessx.qutschedule.model.Todo;
import com.netessx.qutschedule.reminder.TodoReminderScheduler;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 截图 → 多模态识别 → 写入待办 → 发结果通知。
 *
 * <p>识别要几秒到十几秒，用前台服务保证进程不被回收；通知只显示「正在识别截图」，
 * 不包含任何截图内容。
 */
public class TodoCaptureService extends Service {

    private static final int WORKING_ID = 0x71110002;
    private static final long CAPTURE_DELAY_MS = 350;
    private static final long CAPTURE_TIMEOUT_MS = 30_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final AtomicBoolean running = new AtomicBoolean(false);

    private final Runnable timeout = () -> fail("识别超时了，请重试");

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(WORKING_ID, QuickTodoNotifier.working(this));
        if (!running.compareAndSet(false, true)) {
            return START_NOT_STICKY;
        }
        AiSettings settings = AiSettings.get(this);
        if (!settings.isConfigured()) {
            fail("还没有配置 AI 模型，请先在「我的 → AI 截图待办」里填写");
            return START_NOT_STICKY;
        }
        if (!ScreenshotAccessibilityService.isReady()) {
            fail("请先在系统设置里开启「截图识别待办」无障碍服务");
            return START_NOT_STICKY;
        }
        main.postDelayed(this::capture, CAPTURE_DELAY_MS);
        main.postDelayed(timeout, CAPTURE_TIMEOUT_MS);
        return START_NOT_STICKY;
    }

    private void capture() {
        ScreenshotAccessibilityService.capture(new ScreenshotAccessibilityService.Callback() {
            @Override
            public void onCaptured(Bitmap bitmap) {
                Log.i("QutShot", "captured " + bitmap.getWidth() + "x" + bitmap.getHeight());
                io.execute(() -> process(bitmap));
            }

            @Override
            public void onFailed(String message) {
                fail(message);
            }
        });
    }

    private void process(Bitmap bitmap) {
        AiClient.Result result = AiClient.recognize(bitmap, AiSettings.get(this),
                LocalDateTime.now());
        bitmap.recycle();
        AiDebugStore.save(this, result.raw);
        if (!result.ok()) {
            fail(result.error);
            return;
        }
        ScheduleStore store = ScheduleStore.get(this);
        store.data().todos.addAll(result.todos);
        store.save();
        TodoReminderScheduler.sync(this);
        com.netessx.qutschedule.widget.TodoWidgetProvider.updateAll(this);
        QuickTodoNotifier.notifyResult(this, result.todos);
        toast(result.todos.size() == 1
                ? getString(R.string.todo_capture_added) + "：" + result.todos.get(0).title
                : getString(R.string.todo_capture_added_multi, result.todos.size()));
        finish();
    }

    private void fail(String message) {
        Log.i("QutShot", "fail: " + message);
        if (running.compareAndSet(true, false)) {
            QuickTodoNotifier.notifyError(this, message);
        }
        toast(message);
        finish();
    }

    /** 不管成功、没识别出还是出错，都在屏幕上提示一下。 */
    private void toast(String message) {
        main.post(() -> {
            try {
                Toast.makeText(getApplicationContext(), message, Toast.LENGTH_SHORT).show();
            } catch (RuntimeException ignored) {
                // 通知/Toast 被系统限制时忽略
            }
        });
    }

    private void finish() {
        main.removeCallbacks(timeout);
        running.set(false);
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        super.onDestroy();
    }
}
