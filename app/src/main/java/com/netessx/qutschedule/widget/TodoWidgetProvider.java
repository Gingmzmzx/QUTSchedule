package com.netessx.qutschedule.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.widget.RemoteViews;

import com.netessx.qutschedule.MainActivity;
import com.netessx.qutschedule.R;
import com.netessx.qutschedule.data.ScheduleRepository;
import com.netessx.qutschedule.model.Todo;
import com.netessx.qutschedule.util.Dates;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

/** 桌面小组件：列出所有未完成的待办，按日期从早到晚，按距离 DDL 的远近着色。 */
public class TodoWidgetProvider extends AppWidgetProvider {

    /** 待办数据变化后用它手动刷新。 */
    public static final String ACTION_REFRESH = "com.netessx.qutschedule.action.TODO_WIDGET_REFRESH";

    private static final String TAG = "TodoWidget";
    /** 行数随小组件高度变化：至少 1 条，最多 12 条。 */
    private static final int MIN_ROWS = 1;
    private static final int MAX_ROWS = 12;
    /** 头部、尾部与内边距占掉的高度（dp），以及每条待办大致占用的高度（dp）。 */
    private static final int CHROME_HEIGHT_DP = 58;
    private static final int ROW_HEIGHT_DP = 24;
    private static final int DEFAULT_ROWS = 3;

    /** 距 DDL 的分档（分钟）。 */
    private static final long URGENT_MINUTES = 6 * 60;
    private static final long SOON_MINUTES = 24 * 60;
    private static final long WEEK_MINUTES = 7 * 24 * 60;

    static final int TIER_URGENT = 0;
    static final int TIER_SOON = 1;
    static final int TIER_WEEK = 2;
    static final int TIER_LATER = 3;

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            manager.updateAppWidget(id, render(context, manager, id));
        }
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager,
                                          int appWidgetId, android.os.Bundle newOptions) {
        manager.updateAppWidget(appWidgetId, render(context, manager, appWidgetId));
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (intent != null && ACTION_REFRESH.equals(intent.getAction())) {
            updateAll(context);
        }
    }

    public static void updateAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, TodoWidgetProvider.class));
        for (int id : ids) {
            manager.updateAppWidget(id, render(context, manager, id));
        }
    }

    private static RemoteViews render(Context context, AppWidgetManager manager, int id) {
        try {
            return build(context, rowsFor(manager, id));
        } catch (RuntimeException e) {
            Log.e(TAG, "渲染待办小组件失败，退回最简样式", e);
            RemoteViews fallback = new RemoteViews(context.getPackageName(),
                    R.layout.widget_todo);
            fallback.removeAllViews(R.id.widget_todo_rows);
            fallback.setTextViewText(R.id.widget_todo_footer,
                    context.getString(R.string.widget_todo_none));
            return fallback;
        }
    }

    /** 小组件当前高度能放下的行数。 */
    static int rowsFor(AppWidgetManager manager, int id) {
        int height = 0;
        if (manager != null) {
            android.os.Bundle options = manager.getAppWidgetOptions(id);
            if (options != null) {
                height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
                if (height <= 0) {
                    height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0);
                }
            }
        }
        return rowsFor(height);
    }

    /** 纯函数便于单测：heightDp<=0 时用默认行数。 */
    static int rowsFor(int heightDp) {
        if (heightDp <= 0) {
            return DEFAULT_ROWS;
        }
        int usable = heightDp - CHROME_HEIGHT_DP;
        int rows = usable / ROW_HEIGHT_DP;
        return Math.max(MIN_ROWS, Math.min(MAX_ROWS, rows));
    }

    private static RemoteViews build(Context context, int maxRows) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_todo);
        views.removeAllViews(R.id.widget_todo_rows);

        List<Todo> todos = ScheduleRepository.openTodos(context);
        int shown = Math.min(maxRows, todos.size());
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        for (int i = 0; i < shown; i++) {
            Todo todo = todos.get(i);
            LocalDateTime deadline = deadlineOf(todo);
            long minutes = deadline == null ? Long.MAX_VALUE
                    : Duration.between(now, deadline).toMinutes();
            views.addView(R.id.widget_todo_rows, row(context, todo, today, minutes));
        }

        if (todos.isEmpty()) {
            views.setTextViewText(R.id.widget_todo_footer,
                    context.getString(R.string.widget_todo_none));
        } else if (todos.size() > shown) {
            views.setTextViewText(R.id.widget_todo_footer,
                    context.getString(R.string.widget_todo_more, todos.size() - shown));
        } else {
            views.setTextViewText(R.id.widget_todo_footer, "");
        }

        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(context, 0,
                new Intent(context, MainActivity.class), flags);
        views.setOnClickPendingIntent(R.id.widget_todo_root, open);
        return views;
    }

    private static RemoteViews row(Context context, Todo todo, LocalDate today, long minutes) {
        RemoteViews row = new RemoteViews(context.getPackageName(), R.layout.widget_todo_row);
        row.setTextViewText(R.id.widget_todo_row_text, label(context, todo, today));
        row.setTextViewText(R.id.widget_todo_due, remaining(context, minutes));

        int accent;
        int background;
        switch (tierOf(minutes)) {
            case TIER_URGENT:
                accent = context.getColor(R.color.colorError);
                background = R.drawable.widget_todo_row_urgent;
                break;
            case TIER_SOON:
                accent = context.getColor(R.color.due_soon);
                background = R.drawable.widget_todo_row_soon;
                break;
            case TIER_WEEK:
                accent = context.getColor(R.color.due_week);
                background = R.drawable.widget_todo_row_week;
                break;
            default:
                accent = context.getColor(R.color.text_secondary);
                background = R.drawable.widget_todo_row_normal;
                break;
        }
        row.setInt(R.id.widget_todo_accent, "setBackgroundColor", accent);
        row.setInt(R.id.widget_todo_row_root, "setBackgroundResource", background);
        row.setTextColor(R.id.widget_todo_due, accent);
        return row;
    }

    /** 距 DDL 的分钟数分档：逾期与 6 小时内算紧急，1 天内、7 天内依次降级。 */
    static int tierOf(long minutes) {
        if (minutes <= URGENT_MINUTES) {
            return TIER_URGENT;
        }
        if (minutes <= SOON_MINUTES) {
            return TIER_SOON;
        }
        if (minutes <= WEEK_MINUTES) {
            return TIER_WEEK;
        }
        return TIER_LATER;
    }

    private static LocalDateTime deadlineOf(Todo todo) {
        LocalDate date = Dates.parse(todo.date);
        if (date == null) {
            return null;
        }
        LocalTime time = LocalTime.of(23, 59);
        String raw = todo.endTime != null && !todo.endTime.isEmpty()
                ? todo.endTime : todo.startTime;
        if (raw != null && !raw.isEmpty()) {
            try {
                time = LocalTime.parse(raw);
            } catch (RuntimeException ignored) {
                // 时间格式异常就按当天结束算
            }
        }
        return LocalDateTime.of(date, time);
    }

    private static String remaining(Context context, long minutes) {
        if (minutes == Long.MAX_VALUE) {
            return "";
        }
        if (minutes < 0) {
            return context.getString(R.string.widget_due_overdue, duration(context, -minutes));
        }
        if (minutes < 1) {
            return context.getString(R.string.widget_due_now);
        }
        if (minutes < 60) {
            return context.getString(R.string.widget_due_minutes, (int) minutes);
        }
        if (minutes < 24 * 60) {
            return context.getString(R.string.widget_due_hours, (int) (minutes / 60));
        }
        return context.getString(R.string.widget_due_days, (int) (minutes / (24 * 60)));
    }

    private static String duration(Context context, long minutes) {
        if (minutes < 60) {
            return context.getString(R.string.widget_duration_minutes, (int) minutes);
        }
        if (minutes < 24 * 60) {
            return context.getString(R.string.widget_duration_hours, (int) (minutes / 60));
        }
        return context.getString(R.string.widget_duration_days, (int) (minutes / (24 * 60)));
    }

    private static String label(Context context, Todo todo, LocalDate today) {
        LocalDate date = Dates.parse(todo.date);
        String when = "";
        if (date != null) {
            when = date.equals(today) ? context.getString(R.string.today) : Dates.MD.format(date);
        }
        String time = todo.hasTime() ? " " + todo.startTime : "";
        return when.isEmpty() ? todo.title : when + time + "  " + todo.title;
    }
}
