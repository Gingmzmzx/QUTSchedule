package com.netessx.qutschedule.reminder;

import static org.junit.Assert.assertEquals;

import com.netessx.qutschedule.model.Todo;

import org.junit.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;

public class TodoReminderSchedulerTest {

    @Test
    public void allDayUsesNineAm() {
        Todo todo = new Todo();
        todo.date = "2026-11-20";
        assertEquals(at("2026-11-20T08:00"), TodoReminderScheduler.triggerAt(todo, 60));
    }

    @Test
    public void timedUsesStartTime() {
        Todo todo = new Todo();
        todo.date = "2026-11-20";
        todo.startTime = "18:00";
        assertEquals(at("2026-11-20T17:30"), TodoReminderScheduler.triggerAt(todo, 30));
    }

    @Test
    public void zeroLeadFiresOnTime() {
        Todo todo = new Todo();
        todo.date = "2026-11-20";
        todo.startTime = "23:59";
        assertEquals(at("2026-11-20T23:59"), TodoReminderScheduler.triggerAt(todo, 0));
    }

    @Test
    public void invalidDateReturnsZero() {
        Todo todo = new Todo();
        todo.date = "not-a-date";
        assertEquals(0, TodoReminderScheduler.triggerAt(todo, 60));
    }

    private static long at(String local) {
        return LocalDateTime.parse(local).atZone(ZoneId.systemDefault())
                .toInstant().toEpochMilli();
    }
}
