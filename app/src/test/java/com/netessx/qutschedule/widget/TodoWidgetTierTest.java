package com.netessx.qutschedule.widget;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class TodoWidgetTierTest {

    private static final long HOUR = 60;

    @Test
    public void overdueIsUrgent() {
        assertEquals(TodoWidgetProvider.TIER_URGENT, TodoWidgetProvider.tierOf(-1));
        assertEquals(TodoWidgetProvider.TIER_URGENT, TodoWidgetProvider.tierOf(-3 * 24 * HOUR));
    }

    @Test
    public void withinSixHoursIsUrgent() {
        assertEquals(TodoWidgetProvider.TIER_URGENT, TodoWidgetProvider.tierOf(6 * HOUR));
        assertEquals(TodoWidgetProvider.TIER_SOON, TodoWidgetProvider.tierOf(6 * HOUR + 1));
    }

    @Test
    public void withinOneDayIsSoon() {
        assertEquals(TodoWidgetProvider.TIER_SOON, TodoWidgetProvider.tierOf(24 * HOUR));
        assertEquals(TodoWidgetProvider.TIER_WEEK, TodoWidgetProvider.tierOf(24 * HOUR + 1));
    }

    @Test
    public void withinOneWeekIsWeek() {
        assertEquals(TodoWidgetProvider.TIER_WEEK, TodoWidgetProvider.tierOf(7 * 24 * HOUR));
        assertEquals(TodoWidgetProvider.TIER_LATER, TodoWidgetProvider.tierOf(7 * 24 * HOUR + 1));
    }
}
