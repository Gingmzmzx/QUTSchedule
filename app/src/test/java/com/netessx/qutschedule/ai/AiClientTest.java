package com.netessx.qutschedule.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import com.netessx.qutschedule.model.Todo;

import org.json.JSONException;
import org.junit.Test;

import java.time.LocalDate;

public class AiClientTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);

    @Test
    public void parsesFullTodo() throws JSONException {
        Todo todo = AiClient.parseTodo("{\"found\":true,\"title\":\"交实验报告\","
                + "\"type\":\"homework\",\"date\":\"2026-12-01\",\"time\":\"18:00\","
                + "\"note\":\"发邮件给老师\"}", TODAY);
        assertNotNull(todo);
        assertEquals("交实验报告", todo.title);
        assertEquals(Todo.HOMEWORK, todo.type);
        assertEquals("2026-12-01", todo.date);
        assertEquals("18:00", todo.startTime);
        assertEquals("发邮件给老师", todo.note);
    }

    @Test
    public void padsSingleDigitHour() throws JSONException {
        Todo todo = AiClient.parseTodo("{\"title\":\"取快递\",\"time\":\"9:30\"}", TODAY);
        assertNotNull(todo);
        assertEquals("09:30", todo.startTime);
    }

    @Test
    public void defaultsToTodayWhenDateMissing() throws JSONException {
        Todo todo = AiClient.parseTodo("{\"title\":\"交作业\"}", TODAY);
        assertNotNull(todo);
        assertEquals("2026-11-29", todo.date);
        assertNull(todo.startTime);
    }

    @Test
    public void ignoresWhenNotFound() throws JSONException {
        assertNull(AiClient.parseTodo("{\"found\":false}", TODAY));
    }

    @Test
    public void ignoresEmptyTitle() throws JSONException {
        assertNull(AiClient.parseTodo("{\"found\":true,\"title\":\"  \"}", TODAY));
    }

    @Test
    public void fallsBackToDefaultType() throws JSONException {
        Todo todo = AiClient.parseTodo("{\"title\":\"开会\",\"type\":\"unknown\"}", TODAY);
        assertNotNull(todo);
        assertEquals(Todo.TODO, todo.type);
    }

    @Test
    public void acceptsJsonInsideCodeFence() throws JSONException {
        Todo todo = AiClient.parseTodo("```json\n{\"title\":\"体测\",\"type\":\"EXAM\"}\n```", TODAY);
        assertNotNull(todo);
        assertEquals(Todo.EXAM, todo.type);
    }
}
