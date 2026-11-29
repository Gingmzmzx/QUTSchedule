package com.netessx.qutschedule.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.netessx.qutschedule.model.Todo;

import org.json.JSONException;
import org.junit.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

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

    @Test
    public void defaultPromptTreatsChatRequestsAsTodos() {
        String text = AiClient.prompt(LocalDateTime.of(2026, 11, 29, 17, 30), "");
        assertTrue(text.contains("聊天记录"));
        assertTrue(text.contains("今晚把视频发给他"));
        assertTrue(text.contains("{\"found\": false}"));
        assertTrue(text.contains("2026-11-29"));
    }

    @Test
    public void customPromptReplacesRulesAndFillsPlaceholders() {
        String text = AiClient.prompt(LocalDateTime.of(2026, 11, 29, 8, 5),
                "今天是 {date} {weekday} {time}，只提取实验课相关事项。");
        assertTrue(text.startsWith("今天是 2026-11-29 周日 08:05，只提取实验课相关事项。"));
        assertTrue(text.contains("\"title\""));
        assertTrue(!text.contains("聊天记录里对方提出的要求"));
    }

    @Test
    public void parsesMultipleTodosFromArray() throws JSONException {
        List<Todo> todos = AiClient.parseTodos("[{\"title\":\"交实验报告\",\"date\":\"2026-11-30\"},"
                + "{\"title\":\"给同学发视频\",\"date\":\"2026-11-29\",\"time\":\"20:00\"}]", TODAY);
        assertEquals(2, todos.size());
        assertEquals("交实验报告", todos.get(0).title);
        assertEquals("给同学发视频", todos.get(1).title);
        assertEquals("20:00", todos.get(1).startTime);
    }

    @Test
    public void keepsSeparateDeadlinesOfSameTask() throws JSONException {
        Todo first = AiClient.parseTodo("{\"found\":true,\"title\":\"提交作业\",\"date\":\"2026-12-01\"}", TODAY);
        List<Todo> todos = AiClient.parseTodos("{\"found\":true,\"todos\":["
                + "{\"title\":\"提交作业\",\"date\":\"2026-12-01\"},"
                + "{\"title\":\"提交作业\",\"date\":\"2026-12-08\"}]}", TODAY);
        assertEquals(2, todos.size());
        assertEquals("提交作业", todos.get(0).title);
        assertEquals("提交作业", todos.get(1).title);
        assertEquals("2026-12-01", todos.get(0).date);
        assertEquals("2026-12-08", todos.get(1).date);
        assertNotNull(first);
    }

    @Test
    public void parsesNestedTodosObject() throws JSONException {
        List<Todo> todos = AiClient.parseTodos("```json\n{\"found\":true,\"todos\":["
                + "{\"title\":\"取快递\",\"date\":\"2026-11-30\",\"time\":\"18:00\"},"
                + "{\"title\":\"交电费\",\"date\":\"2026-12-02\"}]}\n```", TODAY);
        assertEquals(2, todos.size());
        assertEquals("18:00", todos.get(0).startTime);
    }

    @Test
    public void singleObjectStillParsesAsOneTodo() throws JSONException {
        List<Todo> todos = AiClient.parseTodos("{\"found\":true,\"title\":\"交实验报告\","
                + "\"date\":\"2026-11-30\"}", TODAY);
        assertEquals(1, todos.size());
        assertEquals("交实验报告", todos.get(0).title);
    }

    @Test
    public void notFoundReturnsEmptyList() throws JSONException {
        assertTrue(AiClient.parseTodos("{\"found\":false}", TODAY).isEmpty());
        assertTrue(AiClient.parseTodos("[{\"found\":false}]", TODAY).isEmpty());
    }
}
