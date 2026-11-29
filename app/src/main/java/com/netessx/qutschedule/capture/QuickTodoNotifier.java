package com.netessx.qutschedule.capture;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.netessx.qutschedule.R;
import com.netessx.qutschedule.data.ScheduleStore;
import com.netessx.qutschedule.model.Todo;
import com.netessx.qutschedule.ui.AiTodoSettingsActivity;
import com.netessx.qutschedule.ui.TodoEditActivity;
import com.netessx.qutschedule.util.Dates;

import java.time.LocalDate;
import java.util.List;

/** 截图记待办相关的通知：常驻快捷入口、识别中、结果与截止提醒。 */
public final class QuickTodoNotifier {

    public static final String CHANNEL_QUICK = "quick_todo";
    public static final String CHANNEL_CAPTURE = "todo_capture";
    public static final String CHANNEL_REMIND = "todo_reminder";

    private static final int ID_QUICK = 0x71110001;
    private static final int ID_WORKING = 0x71110002;
    private static final int ID_RESULT = 0x71110003;

    private QuickTodoNotifier() {
    }

    /** 按设置同步常驻入口：开启就补发，关闭就撤掉。 */
    public static void syncShortcut(Context context) {
        if (ScheduleStore.get(context).data().prefs.quickCaptureEnabled) {
            showShortcut(context);
        } else {
            hideShortcut(context);
        }
    }

    /** 常驻的「截图记待办」入口，低优先级、静音。 */
    public static void showShortcut(Context context) {
        ensureChannels(context);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent tap = PendingIntent.getBroadcast(context, 1,
                new Intent(context, TodoCaptureReceiver.class)
                        .setAction(TodoCaptureReceiver.ACTION_CAPTURE), flags);
        Notification notification = new NotificationCompat.Builder(context, CHANNEL_QUICK)
                .setSmallIcon(R.drawable.ic_day)
                .setContentTitle(context.getString(R.string.quick_todo_title))
                .setContentText(context.getString(R.string.quick_todo_text))
                .setStyle(new NotificationCompat.BigTextStyle()
                        .bigText(context.getString(R.string.quick_todo_text)))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setContentIntent(tap)
                .build();
        notify(context, ID_QUICK, notification);
    }

    public static void hideShortcut(Context context) {
        NotificationManagerCompat.from(context).cancel(ID_QUICK);
    }

    /** 前台服务的占位通知：识别期间显示。 */
    public static Notification working(Context context) {
        ensureChannels(context);
        return new NotificationCompat.Builder(context, CHANNEL_CAPTURE)
                .setSmallIcon(R.drawable.ic_day)
                .setContentTitle(context.getString(R.string.todo_capture_working))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setSilent(true)
                .build();
    }

    public static void notifyResult(Context context, List<Todo> todos) {
        if (todos == null || todos.isEmpty()) {
            return;
        }
        ensureChannels(context);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < todos.size() && i < 3; i++) {
            Todo todo = todos.get(i);
            if (i > 0) {
                text.append("\n");
            }
            String when = describe(context, todo);
            text.append(when.isEmpty() ? todo.title : when + " · " + todo.title);
        }
        if (todos.size() > 3) {
            text.append("\n…还有 ").append(todos.size() - 3).append(" 条");
        }
        Todo first = todos.get(0);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(context, first.id.hashCode(),
                TodoEditActivity.intentFor(context, first), flags);
        String title = todos.size() == 1
                ? context.getString(R.string.todo_capture_added)
                : context.getString(R.string.todo_capture_added_multi, todos.size());
        Notification notification = new NotificationCompat.Builder(context, CHANNEL_CAPTURE)
                .setSmallIcon(R.drawable.ic_day)
                .setContentTitle(title)
                .setContentText(text.toString())
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text.toString()))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build();
        notify(context, ID_RESULT, notification);
    }

    public static void notifyError(Context context, String message) {
        ensureChannels(context);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(context, 2,
                new Intent(context, AiTodoSettingsActivity.class), flags);
        Notification notification = new NotificationCompat.Builder(context, CHANNEL_CAPTURE)
                .setSmallIcon(R.drawable.ic_day)
                .setContentTitle(context.getString(R.string.todo_capture_failed))
                .setContentText(message)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build();
        notify(context, ID_RESULT, notification);
    }

    /** 截止提醒。 */
    public static void notifyReminder(Context context, Todo todo) {
        ensureChannels(context);
        String when = describe(context, todo);
        String text = when.isEmpty() ? todo.title : when + " · " + todo.title;
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(context, todo.id.hashCode(),
                TodoEditActivity.intentFor(context, todo), flags);
        Notification notification = new NotificationCompat.Builder(context, CHANNEL_REMIND)
                .setSmallIcon(R.drawable.ic_day)
                .setContentTitle(context.getString(R.string.todo_remind_title, todo.title))
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(open)
                .setWhen(System.currentTimeMillis())
                .build();
        notify(context, 0x71110004 + todo.id.hashCode(), notification);
    }

    /** 待办完成或删除时撤掉已经弹出的截止提醒。 */
    public static void cancelReminder(Context context, String todoId) {
        if (todoId == null || todoId.isEmpty()) {
            return;
        }
        try {
            NotificationManagerCompat.from(context).cancel(0x71110004 + todoId.hashCode());
        } catch (RuntimeException ignored) {
            // 通知权限被关时忽略
        }
    }

    private static String describe(Context context, Todo todo) {
        if (todo.date == null || todo.date.isEmpty()) {
            return "";
        }
        LocalDate date = Dates.parse(todo.date);
        String day = date == null ? todo.date : Dates.MD.format(date);
        return todo.hasTime() ? day + " " + todo.startTime : day;
    }

    private static void notify(Context context, int id, Notification notification) {
        try {
            NotificationManagerCompat.from(context).notify(id, notification);
        } catch (SecurityException ignored) {
            // 用户关掉了通知权限
        }
    }

    static void ensureChannels(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }
        NotificationChannel quick = new NotificationChannel(CHANNEL_QUICK,
                context.getString(R.string.channel_quick_todo_name),
                NotificationManager.IMPORTANCE_LOW);
        quick.setDescription(context.getString(R.string.channel_quick_todo_desc));
        manager.createNotificationChannel(quick);

        NotificationChannel capture = new NotificationChannel(CHANNEL_CAPTURE,
                context.getString(R.string.channel_todo_capture_name),
                NotificationManager.IMPORTANCE_DEFAULT);
        capture.setDescription(context.getString(R.string.channel_todo_capture_desc));
        manager.createNotificationChannel(capture);

        NotificationChannel reminder = new NotificationChannel(CHANNEL_REMIND,
                context.getString(R.string.channel_todo_remind_name),
                NotificationManager.IMPORTANCE_HIGH);
        reminder.setDescription(context.getString(R.string.channel_todo_remind_desc));
        reminder.enableVibration(true);
        manager.createNotificationChannel(reminder);
    }
}
