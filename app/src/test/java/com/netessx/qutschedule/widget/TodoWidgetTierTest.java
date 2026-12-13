package com.netessx.qutschedule.widget;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class TodoWidgetTierTest {

    @org.junit.Test
    public void rowsScaleWithHeight() {
        org.junit.Assert.assertEquals(1, TodoWidgetProvider.rowsFor(82));
        org.junit.Assert.assertEquals(1, TodoWidgetProvider.rowsFor(110));
        org.junit.Assert.assertEquals(3, TodoWidgetProvider.rowsFor(160));
        org.junit.Assert.assertEquals(5, TodoWidgetProvider.rowsFor(230));
        org.junit.Assert.assertEquals(7, TodoWidgetProvider.rowsFor(284));
    }

    @org.junit.Test
    public void rowsClampedToRange() {
        org.junit.Assert.assertEquals(1, TodoWidgetProvider.rowsFor(20));
        org.junit.Assert.assertEquals(12, TodoWidgetProvider.rowsFor(2000));
    }

    @org.junit.Test
    public void rowsFallBackWhenHeightUnknown() {
        org.junit.Assert.assertEquals(3, TodoWidgetProvider.rowsFor(0));
        org.junit.Assert.assertEquals(3, TodoWidgetProvider.rowsFor(-1));
    }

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
