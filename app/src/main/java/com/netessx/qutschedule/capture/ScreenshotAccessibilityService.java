package com.netessx.qutschedule.capture;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.lang.ref.WeakReference;

/**
 * 只做一件事的无障碍服务：替应用截一张当前屏幕。
 *
 * <p>安卓不允许普通应用在后台静默截图，无障碍服务的 {@code takeScreenshot} 是唯一不需要
 * 每次弹授权框的方式。服务不读取任何窗口里的文字，只用 {@code getWindows()} 判断通知栏
 * 是否还在屏幕上（避免把通知列表截进去）。
 */
public class ScreenshotAccessibilityService extends AccessibilityService {

    public interface Callback {
        void onCaptured(Bitmap bitmap);

        void onFailed(String message);
    }

    private static WeakReference<ScreenshotAccessibilityService> instance =
            new WeakReference<>(null);

    private static final long SETTLE_MS = 700;
    private static final long RETRY_MS = 120;
    private static final int MAX_RETRIES = 25;

    private final Handler main = new Handler(Looper.getMainLooper());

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

    /** 发起一次截图；回调在主线程。会先等通知栏收起，避免把通知列表截进去。 */
    public static void capture(Callback callback) {
        ScreenshotAccessibilityService service = instance.get();
        if (service == null) {
            callback.onFailed("无障碍服务没有开启");
            return;
        }
        service.awaitShadeClosed(0, callback);
    }

    private void awaitShadeClosed(int attempt, Callback callback) {
        boolean shade = isShadeVisible();
        if (attempt == 0 || shade) {
            Log.i("QutShot", "shadeVisible=" + shade + " attempt=" + attempt);
        }
        if (shade && attempt < MAX_RETRIES) {
            main.postDelayed(() -> awaitShadeClosed(attempt + 1, callback), RETRY_MS);
            return;
        }
        // 通知栏刚收起时界面还在做动画，留一点时间让底层页面稳定下来
        main.postDelayed(() -> captureNow(callback), attempt == 0 ? SETTLE_MS : 300);
    }

    /**
     * 通知栏（下拉通知中心）是否还占着大半屏幕。只看窗口包名与尺寸，不读里面的文字。
     *
     * <p>系统没有公开「通知栏」窗口类型，只能按「com.android.systemui 且高度超过屏幕 60%」判断；
     * 状态栏高度很小，不会被误判。
     */
    private boolean isShadeVisible() {
        try {
            DisplayMetrics metrics = getResources().getDisplayMetrics();
            int screenHeight = metrics.heightPixels;
            Rect bounds = new Rect();
            for (AccessibilityWindowInfo window : getWindows()) {
                if (window == null) {
                    continue;
                }
                window.getBoundsInScreen(bounds);
                if (bounds.height() < screenHeight * 0.6f) {
                    continue;
                }
                AccessibilityNodeInfo root = window.getRoot();
                CharSequence pkg = root == null ? null : root.getPackageName();
                if (pkg != null && "com.android.systemui".contentEquals(pkg)) {
                    return true;
                }
            }
        } catch (RuntimeException ignored) {
            // 系统不允许读取窗口列表时直接截图
        }
        return false;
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
