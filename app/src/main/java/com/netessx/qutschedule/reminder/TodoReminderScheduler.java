package com.netessx.qutschedule.reminder;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import com.netessx.qutschedule.data.ScheduleStore;
import com.netessx.qutschedule.model.Prefs;
import com.netessx.qutschedule.model.Todo;
import com.netessx.qutschedule.util.Dates;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;

/**
 * 待办截止提醒：按「截止时间 − 提前量」排精确闹钟，每次数据变化整体重建。
 *
 * <p>已排的键记在 SharedPreferences 里，重建时先取消，避免修改时间后残留旧闹钟。
 */
public final class TodoReminderScheduler {

    public static final String ACTION_TODO_REMIND =
            "com.netessx.qutschedule.action.TODO_REMIND";
    public static final String EXTRA_TODO_ID = "todo_id";

    private static final String PREFS = "reminders";
    private static final String KEY_SCHEDULED = "todo_scheduled_keys";
    private static final int WINDOW_DAYS = 60;
    private static final LocalTime ALL_DAY_TIME = LocalTime.of(9, 0);

    private TodoReminderScheduler() {
    }

    public static void sync(Context context) {
        Context app = context.getApplicationContext();
        AlarmManager alarmManager = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) {
            return;
        }
        SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        cancelAll(app, alarmManager, prefs.getStringSet(KEY_SCHEDULED, new HashSet<>()));

        Set<String> scheduled = new HashSet<>();
        Prefs appPrefs = ScheduleStore.get(app).data().prefs;
        if (appPrefs.todoReminderEnabled) {
            long now = System.currentTimeMillis();
            long window = now + WINDOW_DAYS * 24L * 60L * 60L * 1000L;
            for (Todo todo : ScheduleStore.get(app).data().todos) {
                if (todo == null || todo.done) {
                    continue;
                }
                for (int lead : appPrefs.leadList()) {
                    long trigger = triggerAt(todo, lead);
                    if (trigger <= 0 || trigger <= now || trigger > window) {
                        continue;
                    }
                    String key = todo.id + "|" + trigger;
                    PendingIntent pending = PendingIntent.getBroadcast(app, key.hashCode(),
                            new Intent(app, TodoReminderReceiver.class)
                                    .setAction(ACTION_TODO_REMIND)
                                    .putExtra(EXTRA_TODO_ID, todo.id),
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    if (setExact(alarmManager, trigger, pending)) {
                        scheduled.add(key);
                    }
                }
            }
        }
        prefs.edit().putStringSet(KEY_SCHEDULED, scheduled).apply();
    }

    /** 截止前提前量对应的触发时间；日期无效返回 0。 */
    static long triggerAt(Todo todo, int leadMinutes) {
        LocalDate date = Dates.parse(todo.date);
        if (date == null) {
            return 0;
        }
        LocalTime time = ALL_DAY_TIME;
        if (todo.hasTime()) {
            try {
                time = LocalTime.parse(todo.startTime);
            } catch (RuntimeException e) {
                time = ALL_DAY_TIME;
            }
        }
        return LocalDateTime.of(date, time)
                .minusMinutes(Math.max(0, leadMinutes))
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli();
    }

    private static void cancelAll(Context app, AlarmManager alarmManager, Set<String> keys) {
        for (String key : keys) {
            PendingIntent pending = PendingIntent.getBroadcast(app, key.hashCode(),
                    new Intent(app, TodoReminderReceiver.class).setAction(ACTION_TODO_REMIND),
                    PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
            if (pending != null) {
                alarmManager.cancel(pending);
                pending.cancel();
            }
        }
    }

    private static boolean setExact(AlarmManager alarmManager, long trigger, PendingIntent pending) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending);
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending);
            }
            return true;
        } catch (SecurityException e) {
            try {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending);
                return true;
            } catch (SecurityException ignored) {
                return false;
            }
        }
    }
}
