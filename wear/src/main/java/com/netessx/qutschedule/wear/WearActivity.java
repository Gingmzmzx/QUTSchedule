package com.netessx.qutschedule.wear;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;

/**
 * 手表主界面：三屏，上下滑切换。
 *
 * <p>第一屏是某一天的课表（左右滑换日期），第二屏是未完成待办（按紧急程度着色），
 * 第三屏是月历（有 DDL 的日期标红，点日期跳回当天课表）。方形表盘，自绘一个 View，
 * 不引布局库与资源库，APK 才能压到极小。
 *
 * <p>课表与待办都来自手机经蓝牙推送的 {@code schedule.json}（{@link BtSyncService}），
 * 也可以 adb push。
 */
public class WearActivity extends Activity {

    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter MD = DateTimeFormatter.ofPattern("M/d");
    private static final long TICK_MS = 20_000L;

    private static final int SCREEN_DAY = 0;
    private static final int SCREEN_TODO = 1;
    private static final int SCREEN_MONTH = 2;
    private static final int SCREEN_COUNT = 3;

    private static final int COLOR_BG = 0xFF000000;
    private static final int COLOR_TEXT = 0xFFE6E1E5;
    private static final int COLOR_MUTED = 0xFF9E9A9F;
    private static final int COLOR_ACCENT = 0xFFD0BCFF;
    private static final int COLOR_TITLE = 0xFF8E86A8;
    private static final int COLOR_TRACK = 0xFF2A2A2E;
    private static final int COLOR_CURRENT_BG = 0xFF2B2536;

    /** 待办紧急程度配色，和手机小组件一致，只是手表底色深、调亮一档。 */
    private static final int COLOR_DUE_URGENT = 0xFFFF6B6B;
    private static final int COLOR_DUE_SOON = 0xFFFFA726;
    private static final int COLOR_DUE_WEEK = 0xFFFFD54F;
    private static final int COLOR_DUE_LATER = 0xFF9E9A9F;
    private static final int COLOR_DUE_OVER = 0xFFFF5252;

    private static final String[] WEEK_CN = {"一", "二", "三", "四", "五", "六", "日"};

    private FaceView face;
    private WatchData data;
    /** 相对今天的天数：0 = 今天，1 = 明天，-1 = 昨天。 */
    private int dayOffset;
    /** 当前屏：0 课表 / 1 待办 / 2 月历。 */
    private int screen;
    /** 月历相对当前月的偏移。 */
    private int monthOffset;
    /** 待办每页几条，多条时左右滑翻页。 */
    private static final int TODO_PER_PAGE = 4;
    private int todoPage;

    private final BroadcastReceiver syncReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            // 手机刚通过蓝牙传完：立刻换成本地这份
            data = WatchData.load(WearActivity.this);
            if (face != null) {
                face.invalidate();
            }
        }
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (face != null) {
                face.invalidate();
            }
            handler.postDelayed(this, TICK_MS);
        }
    };

    private float downX;
    private float downY;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 抬腕看课时别让它黑屏
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // 全屏沉浸：手表上从边缘左滑常被系统当成「返回」，先把系统栏藏掉
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        face = new FaceView();
        setContentView(face);
        data = WatchData.load(this);
        // 打开应用就开始等手机推课表，收完会广播回来
        try {
            startService(new Intent(this, BtSyncService.class));
        } catch (Throwable ignored) {
            // 蓝牙不可用/被系统限制时静默，adb push 仍然能用
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 回到前台重新读一次：手机端改了课表、adb push 过新文件都能生效
        data = WatchData.load(this);
        registerReceiver(syncReceiver, new IntentFilter(BtSyncService.ACTION_SYNCED));
        face.invalidate();
        handler.removeCallbacks(ticker);
        handler.postDelayed(ticker, TICK_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
        try {
            unregisterReceiver(syncReceiver);
        } catch (Throwable ignored) {
            // 没注册成功过
        }
    }

    /** 边缘左滑会被系统当作返回：这里拦下来，改成「上一屏」，第一屏直接吞掉不退出。 */
    @Override
    public void onBackPressed() {
        if (screen > 0) {
            screen--;
            face.invalidate();
            return;
        }
        // 第一屏：不退出，避免误触把应用关掉
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && face != null) {
            // Android 10+ 的返回手势可以按区域排除；低版本无此 API，靠 onBackPressed 兜底
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                int w = face.getWidth();
                int h = face.getHeight();
                if (w > 0 && h > 0) {
                    face.setSystemGestureExclusionRects(
                            Collections.singletonList(new Rect(0, 0, w, h)));
                }
            }
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                return true;
            case MotionEvent.ACTION_UP:
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                float w = getResources().getDisplayMetrics().widthPixels;
                float h = getResources().getDisplayMetrics().heightPixels;
                boolean vertical = Math.abs(dy) > h * 0.10f
                        && Math.abs(dy) > Math.abs(dx) * 1.2f;
                if (vertical) {
                    // 下滑进入下一屏，上滑回到上一屏
                    shiftScreen(dy < 0 ? 1 : -1);
                } else if (Math.abs(dx) > w * 0.12f && Math.abs(dx) > Math.abs(dy)) {
                    if (screen == SCREEN_DAY) {
                        // 左滑看后一天，右滑看前一天
                        shiftDay(dx < 0 ? 1 : -1);
                    } else if (screen == SCREEN_TODO) {
                        shiftTodoPage(dx < 0 ? 1 : -1);
                    } else if (screen == SCREEN_MONTH) {
                        shiftMonth(dx < 0 ? 1 : -1);
                    }
                } else if (Math.abs(dx) < 24 && Math.abs(dy) < 24) {
                    onTap(event.getX(), event.getY(), w, h);
                }
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    private void onTap(float x, float y, float w, float h) {
        if (screen == SCREEN_MONTH) {
            // 顶部左右两侧：上/下个月；点日期：跳到那天
            if (y < h * 0.20f) {
                if (x < w * 0.30f) {
                    shiftMonth(-1);
                } else if (x > w * 0.70f) {
                    shiftMonth(1);
                }
                return;
            }
            LocalDate picked = monthCellAt(x, y, w, h);
            if (picked != null) {
                long days = Duration.between(LocalDate.now().atStartOfDay(),
                        picked.atStartOfDay()).toDays();
                dayOffset = (int) Math.max(-180, Math.min(180, days));
                screen = SCREEN_DAY;
                face.invalidate();
            }
            return;
        }
        if (screen == SCREEN_TODO) {
            // 系统把「向右滑」当成返回，翻页主要靠点两侧
            if (x < w * 0.32f) {
                shiftTodoPage(-1);
            } else if (x > w * 0.68f) {
                shiftTodoPage(1);
            }
            return;
        }
        // 第一屏：左右两侧点一下换日期，中间回到今天
        if (x < w * 0.32f) {
            shiftDay(-1);
        } else if (x > w * 0.68f) {
            shiftDay(1);
        } else if (dayOffset != 0) {
            dayOffset = 0;
            face.invalidate();
        }
    }

    private void shiftScreen(int delta) {
        int next = Math.max(0, Math.min(SCREEN_COUNT - 1, screen + delta));
        if (next != screen) {
            screen = next;
            if (screen == SCREEN_TODO) {
                todoPage = Math.min(todoPage, todoPageCount() - 1);
            }
            face.invalidate();
        }
    }

    private int todoPageCount() {
        int count = data == null ? 0 : data.openTodos().size();
        return Math.max(1, (count + TODO_PER_PAGE - 1) / TODO_PER_PAGE);
    }

    private void shiftTodoPage(int delta) {
        int next = Math.max(0, Math.min(todoPageCount() - 1, todoPage + delta));
        if (next != todoPage) {
            todoPage = next;
            face.invalidate();
        }
    }

    private void shiftDay(int delta) {
        int next = Math.max(-60, Math.min(180, dayOffset + delta));
        if (next != dayOffset) {
            dayOffset = next;
            face.invalidate();
        }
    }

    private void shiftMonth(int delta) {
        int next = Math.max(-12, Math.min(12, monthOffset + delta));
        if (next != monthOffset) {
            monthOffset = next;
            face.invalidate();
        }
    }

    // ---------------- 月历几何 ----------------

    private LocalDate monthBase() {
        return LocalDate.now().withDayOfMonth(1).plusMonths(monthOffset);
    }

    /** 月历 6×7 网格里，某天格子的矩形（含表头行）。 */
    private void monthGrid(RectF out, float w, float h) {
        float pad = w * 0.06f;
        float top = h * 0.205f;
        float bottom = h * 0.90f;
        out.set(pad, top, w - pad, bottom);
    }

    private LocalDate monthCellAt(float x, float y, float w, float h) {
        RectF grid = new RectF();
        monthGrid(grid, w, h);
        if (!grid.contains(x, y)) {
            return null;
        }
        float cellW = grid.width() / 7f;
        float cellH = grid.height() / 6f;
        int col = (int) Math.floor((x - grid.left) / cellW);
        int row = (int) Math.floor((y - grid.top) / cellH);
        if (col < 0 || col > 6 || row < 0 || row > 5) {
            return null;
        }
        LocalDate first = monthBase();
        LocalDate cellStart = first.minusDays(first.getDayOfWeek().getValue() - 1);
        return cellStart.plusDays((long) row * 7 + col);
    }

    /** 自绘的界面：按 screen 画三屏之一。 */
    private class FaceView extends View {

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bar = new RectF();

        FaceView() {
            super(WearActivity.this);
            paint.setTypeface(Typeface.DEFAULT);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(COLOR_BG);
            float w = getWidth();
            float h = getHeight();
            float pad = w * 0.08f;

            if (data == null || !data.configured()) {
                drawCentered(canvas, "还没有课表数据", h * 0.30f, w * 0.10f, COLOR_TEXT);
                drawCentered(canvas, "手机：我的 → 备份与恢复", h * 0.47f, w * 0.048f, COLOR_MUTED);
                drawCentered(canvas, "→ 蓝牙发送到手表", h * 0.56f, w * 0.048f, COLOR_MUTED);
                drawCentered(canvas, "也可以用 adb push", h * 0.67f, w * 0.048f, COLOR_MUTED);
                drawCentered(canvas, "点屏幕重新读取", h * 0.82f, w * 0.044f, COLOR_MUTED);
                drawDots(canvas, w, h);
                return;
            }

            if (screen == SCREEN_TODO) {
                drawTodoScreen(canvas, w, h, pad);
            } else if (screen == SCREEN_MONTH) {
                drawMonthScreen(canvas, w, h, pad);
            } else {
                drawDayScreen(canvas, w, h, pad);
            }
            drawDots(canvas, w, h);
        }

        // ---------------- 第一屏：当天课表 ----------------

        private void drawDayScreen(Canvas canvas, float w, float h, float pad) {
            LocalDateTime now = LocalDateTime.now();
            LocalDate today = now.toLocalDate();
            LocalDate date = today.plusDays(dayOffset);
            LocalTime nowTime = now.toLocalTime();

            // 最顶部：正在上什么 / 马上要上什么 —— 抬腕一眼就要看到的信息
            List<WatchData.Occurrence> todays = data.occurrences(today);
            WatchData.Occurrence current = null;
            WatchData.Occurrence nextToday = null;
            for (WatchData.Occurrence item : todays) {
                if (item.ongoing(nowTime)) {
                    current = item;
                } else if (nextToday == null && item.start.isAfter(nowTime)) {
                    nextToday = item;
                }
            }
            LocalDate nextDate = today;
            WatchData.Occurrence next = nextToday;
            if (next == null) {
                for (int offset = 1; offset <= 7 && next == null; offset++) {
                    List<WatchData.Occurrence> later = data.occurrences(today.plusDays(offset));
                    if (!later.isEmpty()) {
                        next = later.get(0);
                        nextDate = today.plusDays(offset);
                    }
                }
            }
            drawCentered(canvas, "QUT课表", pad + h * 0.030f, w * 0.050f, COLOR_TITLE);
            drawCentered(canvas, statusText(current, next, nextDate, nowTime),
                    pad + h * 0.088f, w * 0.060f, COLOR_ACCENT);

            String head = relativeLabel() + " · " + MD.format(date) + " 周"
                    + WEEK_CN[date.getDayOfWeek().getValue() - 1];
            int week = data.weekOf(date);
            if (week >= 1) {
                head += " · 第 " + week + " 周";
            }
            drawCentered(canvas, head, pad + h * 0.145f, w * 0.046f, COLOR_MUTED);

            // 左右两侧可点：‹ 前一天 / 后一天 ›
            paint.setTextAlign(Paint.Align.LEFT);
            paint.setTextSize(w * 0.070f);
            paint.setColor(COLOR_MUTED);
            canvas.drawText("\u2039", w * 0.10f, pad + h * 0.155f, paint);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText("\u203a", w * 0.90f, pad + h * 0.155f, paint);
            paint.setTextAlign(Paint.Align.LEFT);

            List<WatchData.Occurrence> items = data.occurrences(date);
            if (items.isEmpty()) {
                drawCentered(canvas, "这天没有课", h * 0.50f, w * 0.100f, COLOR_MUTED);
                drawCentered(canvas, "左右滑动看别的日期", h * 0.60f, w * 0.050f, COLOR_MUTED);
                drawCentered(canvas, "下滑看待办与月历", h * 0.68f, w * 0.050f, COLOR_MUTED);
                return;
            }

            float top = pad + h * 0.195f;
            float bottom = h * 0.92f;
            float rowH = Math.min(h * 0.190f, (bottom - top) / items.size());
            boolean isToday = dayOffset == 0;
            for (int i = 0; i < items.size(); i++) {
                WatchData.Occurrence item = items.get(i);
                boolean ongoing = isToday && item.ongoing(nowTime);
                boolean upcoming = isToday && !ongoing && item.start.isAfter(nowTime);
                drawRow(canvas, item, top + rowH * i, rowH, w, pad,
                        ongoing, ongoing ? nowTime : null, upcoming);
            }
        }

        // ---------------- 第二屏：未完成待办 ----------------

        private void drawTodoScreen(Canvas canvas, float w, float h, float pad) {
            List<WatchData.Todo> all = data.openTodos();
            LocalDateTime now = LocalDateTime.now();
            int pages = Math.max(1, (all.size() + TODO_PER_PAGE - 1) / TODO_PER_PAGE);
            todoPage = Math.max(0, Math.min(pages - 1, todoPage));

            drawCentered(canvas, "待办", pad + h * 0.030f, w * 0.050f, COLOR_TITLE);
            String sub = all.isEmpty() ? "没有未完成的待办" : all.size() + " 条未完成";
            if (pages > 1) {
                sub += " · " + (todoPage + 1) + "/" + pages;
            }
            drawCentered(canvas, sub, pad + h * 0.095f, w * 0.062f,
                    all.isEmpty() ? COLOR_MUTED : COLOR_TEXT);

            if (all.isEmpty()) {
                drawCentered(canvas, "下滑看月历", h * 0.55f, w * 0.050f, COLOR_MUTED);
                return;
            }

            int from = todoPage * TODO_PER_PAGE;
            int to = Math.min(all.size(), from + TODO_PER_PAGE);
            List<WatchData.Todo> page = all.subList(from, to);

            float top = pad + h * 0.165f;
            float bottom = h * 0.86f;
            float rowH = (bottom - top) / TODO_PER_PAGE;
            for (int i = 0; i < page.size(); i++) {
                drawTodoRow(canvas, page.get(i), now, top + rowH * i, rowH, w, pad);
            }

            if (pages > 1) {
                drawCentered(canvas, "左右滑动看更多待办", bottom + h * 0.050f,
                        w * 0.044f, COLOR_MUTED);
            } else if (all.size() > page.size()) {
                drawCentered(canvas, "还有 " + (all.size() - page.size()) + " 条",
                        bottom + h * 0.050f, w * 0.046f, COLOR_MUTED);
            }
        }

        private void drawTodoRow(Canvas canvas, WatchData.Todo todo, LocalDateTime now,
                                 float top, float rowH, float w, float pad) {
            int color = tierColor(todo, now);
            float left = pad;
            float right = w - pad;

            // 左侧紧急度色条：和手机小组件同一套配色
            float barW = Math.max(3f, rowH * 0.07f);
            bar.set(left, top + rowH * 0.16f, left + barW, top + rowH * 0.84f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            canvas.drawRoundRect(bar, barW / 2, barW / 2, paint);

            float textLeft = left + barW + rowH * 0.18f;
            float textRight = right - rowH * 0.04f;

            paint.setTextAlign(Paint.Align.LEFT);
            paint.setColor(COLOR_TEXT);
            float size = rowH * 0.34f;
            paint.setTextSize(size);
            String title = todo.title == null || todo.title.isEmpty() ? "未命名待办" : todo.title;
            while (size > rowH * 0.20f && paint.measureText(title) > textRight - textLeft) {
                size -= rowH * 0.02f;
                paint.setTextSize(size);
            }
            canvas.drawText(title, textLeft, top + rowH * 0.40f, paint);

            paint.setTextSize(rowH * 0.24f);
            paint.setColor(color);
            canvas.drawText(deadlineText(todo, now), textLeft, top + rowH * 0.74f, paint);
        }

        // ---------------- 第三屏：月历 ----------------

        private void drawMonthScreen(Canvas canvas, float w, float h, float pad) {
            YearMonth month = YearMonth.from(monthBase());
            drawCentered(canvas, month.getYear() + "年" + month.getMonthValue() + "月",
                    pad + h * 0.030f, w * 0.050f, COLOR_TITLE);

            RectF grid = new RectF();
            monthGrid(grid, w, h);
            float cellW = grid.width() / 7f;
            float cellH = grid.height() / 6f;

            // 星期表头
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(cellH * 0.30f);
            paint.setColor(COLOR_TITLE);
            for (int c = 0; c < 7; c++) {
                canvas.drawText(WEEK_CN[c], grid.left + cellW * (c + 0.5f),
                        grid.top - cellH * 0.12f, paint);
            }

            LocalDate first = monthBase();
            LocalDate cellStart = first.minusDays(first.getDayOfWeek().getValue() - 1);
            LocalDate today = LocalDate.now();
            LocalDate selected = today.plusDays(dayOffset);

            for (int row = 0; row < 6; row++) {
                for (int col = 0; col < 7; col++) {
                    LocalDate date = cellStart.plusDays((long) row * 7 + col);
                    float cx = grid.left + cellW * (col + 0.5f);
                    float cy = grid.top + cellH * (row + 0.55f);
                    boolean inMonth = date.getMonth() == month.getMonth()
                            && date.getYear() == month.getYear();
                    boolean isToday = date.equals(today);
                    boolean isSelected = date.equals(selected) && dayOffset != 0;
                    boolean due = data.hasDue(date);

                    float radius = Math.min(cellW, cellH) * 0.34f;
                    if (isToday) {
                        paint.setStyle(Paint.Style.FILL);
                        paint.setColor(COLOR_ACCENT);
                        canvas.drawCircle(cx, cy, radius, paint);
                    } else if (isSelected) {
                        paint.setStyle(Paint.Style.STROKE);
                        paint.setStrokeWidth(Math.max(2f, cellW * 0.045f));
                        paint.setColor(COLOR_ACCENT);
                        canvas.drawCircle(cx, cy, radius, paint);
                    }
                    if (due && !isToday) {
                        paint.setStyle(Paint.Style.STROKE);
                        paint.setStrokeWidth(Math.max(2f, cellW * 0.045f));
                        paint.setColor(COLOR_DUE_OVER);
                        float half = cellH * 0.30f;
                        bar.set(cx - half, cy - half, cx + half, cy + half);
                        canvas.drawRoundRect(bar, cellW * 0.12f, cellW * 0.12f, paint);
                    }

                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(isToday ? COLOR_BG : (inMonth ? COLOR_TEXT : COLOR_MUTED));
                    paint.setTextAlign(Paint.Align.CENTER);
                    paint.setTextSize(cellH * 0.34f);
                    canvas.drawText(String.valueOf(date.getDayOfMonth()), cx,
                            cy + cellH * 0.10f, paint);

                    // 每天下面用课程色点表示当天有几门课，颜色和手机课表一致
                    List<WatchData.Occurrence> dayItems = data.occurrences(date);
                    int dotCount = Math.min(3, dayItems.size());
                    if (dotCount > 0) {
                        float dotR = Math.max(1.6f, cellW * 0.048f);
                        float gap = dotR * 2.6f;
                        float dotY = cy + cellH * 0.44f;
                        float startX = cx - (dotCount - 1) * gap / 2f;
                        for (int i = 0; i < dotCount; i++) {
                            paint.setColor(ColorPalette.colorOf(dayItems.get(i).course));
                            canvas.drawCircle(startX + gap * i, dotY, dotR, paint);
                        }
                    }
                }
            }
        }

        // ---------------- 共用绘制 ----------------

        /** 右上角三个小圆点，提示上下滑还有别的屏。 */
        private void drawDots(Canvas canvas, float w, float h) {
            float x = w - w * 0.035f;
            float gap = h * 0.030f;
            float startY = h * 0.50f - gap;
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < SCREEN_COUNT; i++) {
                paint.setColor(i == screen ? COLOR_ACCENT : COLOR_TRACK);
                canvas.drawCircle(x, startY + gap * i, w * 0.012f, paint);
            }
        }

        /** 顶部那行：正在上的课优先，其次是最近一节要上的课。 */
        private String statusText(WatchData.Occurrence current, WatchData.Occurrence next,
                                  LocalDate nextDate, LocalTime now) {
            if (current != null) {
                long left = Math.max(0, Duration.between(now, current.end).toMinutes());
                return "正在上 · " + current.course.name + " · 还剩 " + left + " 分";
            }
            if (next == null) {
                return "最近没有课";
            }
            String when;
            if (nextDate.equals(LocalDate.now())) {
                long minutes = Duration.between(now, next.start).toMinutes();
                when = minutes <= 0 ? "马上" : minutes + " 分后";
            } else {
                when = MD.format(nextDate) + " " + HM.format(next.start);
            }
            return "下一节 · " + when + " · " + next.course.name;
        }

        private String relativeLabel() {
            if (dayOffset == 0) {
                return "今天";
            }
            if (dayOffset == 1) {
                return "明天";
            }
            if (dayOffset == -1) {
                return "昨天";
            }
            return dayOffset > 0 ? (dayOffset + " 天后") : (-dayOffset + " 天前");
        }

        /** 一行课：课名、时间地点；正在上的那行加底色、进度条与剩余时间。 */
        private void drawRow(Canvas canvas, WatchData.Occurrence item, float top, float rowH,
                             float w, float pad, boolean ongoing, LocalTime now, boolean upcoming) {
            float left = pad;
            float right = w - pad;
            int courseColor = ColorPalette.colorOf(item.course);

            // 保持黑底，只用课程色：左侧细色条 + 彩色课名，和手机课表同一套配色
            float barW = Math.max(3f, rowH * 0.055f);
            bar.set(left, top + rowH * 0.14f, left + barW, top + rowH * 0.86f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(courseColor);
            canvas.drawRoundRect(bar, barW / 2, barW / 2, paint);

            float textLeft = left + barW + rowH * 0.18f;
            float textRight = right - rowH * 0.05f;

            paint.setTextAlign(Paint.Align.LEFT);
            paint.setColor(courseColor);
            float nameSize = rowH * 0.38f;
            paint.setTextSize(nameSize);
            String name = item.course.name;
            while (nameSize > rowH * 0.22f && paint.measureText(name) > textRight - textLeft) {
                nameSize -= rowH * 0.02f;
                paint.setTextSize(nameSize);
            }
            canvas.drawText(name, textLeft, top + rowH * 0.40f, paint);

            paint.setTextSize(rowH * 0.26f);
            paint.setColor(COLOR_MUTED);
            String sub = HM.format(item.start) + " - " + HM.format(item.end);
            if (item.course.location != null && !item.course.location.isEmpty()) {
                sub += " · " + item.course.location;
            }
            canvas.drawText(sub, textLeft, top + rowH * 0.74f, paint);

            if (ongoing && now != null) {
                long total = Math.max(1, Duration.between(item.start, item.end).toMinutes());
                long passed = Math.max(0, Duration.between(item.start, now).toMinutes());
                float ratio = Math.min(1f, passed / (float) total);
                float y = top + rowH * 0.88f;
                bar.set(textLeft, y, textRight, y + rowH * 0.06f);
                paint.setColor(COLOR_TRACK);
                canvas.drawRoundRect(bar, bar.height() / 2, bar.height() / 2, paint);
                bar.right = textLeft + (textRight - textLeft) * ratio;
                paint.setColor(courseColor);
                canvas.drawRoundRect(bar, bar.height() / 2, bar.height() / 2, paint);

                long minutesLeft = Math.max(0, Duration.between(now, item.end).toMinutes());
                paint.setTextAlign(Paint.Align.RIGHT);
                paint.setTextSize(rowH * 0.23f);
                paint.setColor(courseColor);
                canvas.drawText("还剩 " + minutesLeft + " 分",
                        textRight, top + rowH * 0.42f, paint);
                paint.setTextAlign(Paint.Align.LEFT);
            }
        }

        /** 居中写一行，字号过大时自动缩小，避免长课名被裁掉。 */
        private void drawCentered(Canvas canvas, String text, float y, float size, int color) {
            if (text == null || text.isEmpty()) {
                return;
            }
            float maxWidth = getWidth() * 0.88f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setTextAlign(Paint.Align.CENTER);
            float current = size;
            paint.setTextSize(current);
            while (current > size * 0.55f && paint.measureText(text) > maxWidth) {
                current -= size * 0.05f;
                paint.setTextSize(current);
            }
            canvas.drawText(text, getWidth() / 2f, y, paint);
        }
    }

    /** 截止时间文案：今天 / 明天 / M/d，带具体时刻时补 HH:mm。 */
    private static String deadlineText(WatchData.Todo todo, LocalDateTime now) {
        LocalDateTime deadline = todo.deadline();
        if (deadline == null) {
            return "";
        }
        boolean hasTime = todo.endTime != null || todo.startTime != null;
        String clock = hasTime ? " " + HM.format(deadline.toLocalTime()) : "";
        LocalDate today = now.toLocalDate();
        LocalDate day = deadline.toLocalDate();
        if (deadline.isBefore(now)) {
            long days = Math.max(0, Duration.between(day.atStartOfDay(),
                    today.atStartOfDay()).toDays());
            return "已逾期" + (days > 0 ? " " + days + " 天" : "");
        }
        if (day.equals(today)) {
            return "今天" + clock;
        }
        if (day.equals(today.plusDays(1))) {
            return "明天" + clock;
        }
        return MD.format(day) + clock;
    }

    /** 紧急程度：6 小时内、24 小时内、7 天内、之后。 */
    private static int tierColor(WatchData.Todo todo, LocalDateTime now) {
        LocalDateTime deadline = todo.deadline();
        if (deadline == null) {
            return COLOR_DUE_LATER;
        }
        long minutes = Duration.between(now, deadline).toMinutes();
        if (minutes < 0) {
            return COLOR_DUE_OVER;
        }
        if (minutes <= 6 * 60) {
            return COLOR_DUE_URGENT;
        }
        if (minutes <= 24 * 60) {
            return COLOR_DUE_SOON;
        }
        if (minutes <= 7 * 24 * 60) {
            return COLOR_DUE_WEEK;
        }
        return COLOR_DUE_LATER;
    }
}
