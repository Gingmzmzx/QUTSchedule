package com.netessx.qutschedule.capture;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;

import java.lang.ref.WeakReference;

/**
 * 只做一件事的无障碍服务：替应用截一张当前屏幕。
 *
 * <p>安卓不允许普通应用在后台静默截图，无障碍服务的 {@code takeScreenshot} 是唯一不需要
 * 每次弹授权框的方式。服务不读取窗口内容、不监听输入，只提供截图能力。
 */
public class ScreenshotAccessibilityService extends AccessibilityService {

    public interface Callback {
        void onCaptured(Bitmap bitmap);

        void onFailed(String message);
    }

    private static WeakReference<ScreenshotAccessibilityService> instance =
            new WeakReference<>(null);

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = new WeakReference<>(this);
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        if (instance.get() == this) {
            instance = new WeakReference<>(null);
        }
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (instance.get() == this) {
            instance = new WeakReference<>(null);
        }
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 只用于截图，不处理任何事件
    }

    @Override
    public void onInterrupt() {
        // 只用于截图，不需要响应中断
    }

    /** 服务是否已开启并连上。 */
    public static boolean isReady() {
        return instance.get() != null;
    }

    /** 发起一次截图；回调在主线程。 */
    public static void capture(Callback callback) {
        ScreenshotAccessibilityService service = instance.get();
        if (service == null) {
            callback.onFailed("无障碍服务没有开启");
            return;
        }
        service.captureNow(callback);
    }

    private void captureNow(final Callback callback) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            callback.onFailed("系统版本过低，不支持静默截图");
            return;
        }
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(),
                    new TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(ScreenshotResult result) {
                            Bitmap bitmap = toBitmap(result);
                            if (bitmap == null) {
                                callback.onFailed("截图解析失败，请重试");
                                return;
                            }
                            callback.onCaptured(bitmap);
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            callback.onFailed("截图失败（错误码 " + errorCode + "）");
                        }
                    });
        } catch (RuntimeException e) {
            callback.onFailed("截图失败：" + e.getMessage());
        }
    }

    private static Bitmap toBitmap(ScreenshotResult result) {
        HardwareBuffer buffer = result.getHardwareBuffer();
        if (buffer == null) {
            return null;
        }
        try {
            Bitmap hardware = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
            return hardware == null ? null : hardware.copy(Bitmap.Config.ARGB_8888, false);
        } catch (RuntimeException e) {
            return null;
        } finally {
            buffer.close();
        }
    }
}
