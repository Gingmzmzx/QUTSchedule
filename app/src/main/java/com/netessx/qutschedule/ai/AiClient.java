package com.netessx.qutschedule.ai;

import android.graphics.Bitmap;
import android.util.Base64;

import com.netessx.qutschedule.data.AiSettings;
import com.netessx.qutschedule.model.Todo;
import com.netessx.qutschedule.util.Dates;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 用 OpenAI 兼容的多模态接口识别截图里的待办。
 *
 * <p>只发一张压缩后的 JPEG 与一段提取提示，不发送任何本地数据；API Key 只放在请求头，
 * 不写日志、不进通知。
 */
public final class AiClient {

    private static final int MAX_EDGE = 1280;
    private static final int JPEG_QUALITY = 82;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 90_000;

    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private AiClient() {
    }

    public static final class Result {
        public final Todo todo;
        public final String error;
        public final String raw;

        private Result(Todo todo, String error, String raw) {
            this.todo = todo;
            this.error = error;
            this.raw = raw;
        }

        public boolean ok() {
            return todo != null;
        }
    }

    /** 识别截图并返回一条待办；失败时 {@link Result#error} 是给用户看的中文原因。 */
    public static Result recognize(Bitmap screenshot, AiSettings settings, LocalDateTime now) {
        if (screenshot == null) {
            return new Result(null, "截图失败，请重试", null);
        }
        if (!settings.isConfigured()) {
            return new Result(null, "还没有配置 AI 模型，请先在设置里填写", null);
        }
        try {
            String dataUrl = "data:image/jpeg;base64,"
                    + Base64.encodeToString(toJpeg(screenshot), Base64.NO_WRAP);
            JSONObject payload = new JSONObject();
            payload.put("model", settings.model());
            JSONArray content = new JSONArray();
            content.put(new JSONObject().put("type", "text").put("text", prompt(now)));
            content.put(new JSONObject().put("type", "image_url")
                    .put("image_url", new JSONObject().put("url", dataUrl)));
            payload.put("messages", new JSONArray().put(
                    new JSONObject().put("role", "user").put("content", content)));
            payload.put("temperature", 0.2);
            payload.put("max_tokens", 600);

            String body = post(settings.chatEndpoint(), settings.apiKey(), payload.toString());
            String answer = extractContent(body);
            if (answer == null) {
                return new Result(null, "模型返回格式不对，请确认支持多模态", null);
            }
            Todo todo = parseTodo(answer, now.toLocalDate());
            if (todo == null) {
                return new Result(null, "截图里没识别出待办，换一张更清楚的试试", answer);
            }
            return new Result(todo, null, answer);
        } catch (ApiException e) {
            return new Result(null, e.userMessage(), null);
        } catch (IOException e) {
            return new Result(null, "网络请求失败：" + safeMessage(e), null);
        } catch (JSONException e) {
            return new Result(null, "请求内容构造失败", null);
        }
    }

    /** 测试连接：发一条纯文本，能正常返回就认为配置可用。 */
    public static String test(AiSettings settings) {
        if (!settings.isConfigured()) {
            return "请先填写 Base URL、API Key 和模型名";
        }
        try {
            JSONObject payload = new JSONObject();
            payload.put("model", settings.model());
            payload.put("messages", new JSONArray().put(
                    new JSONObject().put("role", "user").put("content", "只回复 OK")));
            payload.put("max_tokens", 16);
            post(settings.chatEndpoint(), settings.apiKey(), payload.toString());
            return null;
        } catch (ApiException e) {
            return e.userMessage();
        } catch (IOException e) {
            return "网络请求失败：" + safeMessage(e);
        } catch (JSONException e) {
            return "请求内容构造失败";
        }
    }

    static String prompt(LocalDateTime now) {
        String weekday = "周" + "一二三四五六日".charAt(now.getDayOfWeek().getValue() - 1);
        return "你是待办提取助手。截图可能来自课程群通知、作业要求、考试安排或日程页面。\n"
                + "今天是 " + now.toLocalDate() + "（" + weekday + "），当前时间 "
                + now.format(DateTimeFormatter.ofPattern("HH:mm")) + "。\n"
                + "请从图片中提取需要用户完成的事项，只输出一个 JSON 对象，不要 markdown 代码块：\n"
                + "{\"found\": true, \"title\": \"不超过30字的待办标题\", \"type\": \"TODO 或 ACTIVITY 或 EXAM 或 HOMEWORK 或 OTHER\", \"date\": \"yyyy-MM-dd\", \"time\": \"HH:mm 或空字符串\", \"note\": \"补充信息，可为空\"}\n"
                + "规则：\n"
                + "1. 只提取图片里明确出现的事项；没有则输出 {\"found\": false}。\n"
                + "2. 出现“明天”“下周三”“11月30日”等相对日期时，按今天的日期换算成具体日期。\n"
                + "3. 没有日期就用今天；时间不确定就留空字符串。\n"
                + "4. title 用简洁中文，不要包含日期和时间。\n"
                + "5. note 可以放截止时间、提交方式、地点等补充信息。";
    }

    static Todo parseTodo(String content, LocalDate today) throws JSONException {
        String json = extractJsonObject(content);
        if (json == null) {
            return null;
        }
        JSONObject object = new JSONObject(json);
        if (!object.optBoolean("found", true)) {
            return null;
        }
        String title = object.optString("title", "").trim();
        if (title.isEmpty()) {
            return null;
        }
        Todo todo = new Todo();
        todo.title = title.length() > 60 ? title.substring(0, 60) : title;
        todo.type = normalizeType(object.optString("type", ""));
        LocalDate date = Dates.parse(object.optString("date", ""));
        todo.date = (date == null ? today : date).toString();
        String time = object.optString("time", "").trim();
        todo.startTime = time.matches("\\d{1,2}:\\d{2}") ? padTime(time) : null;
        todo.endTime = null;
        todo.note = object.optString("note", "").trim();
        todo.normalize();
        return todo;
    }

    private static String normalizeType(String raw) {
        String value = raw == null ? "" : raw.trim().toUpperCase();
        for (String type : Todo.ALL) {
            if (type.equals(value)) {
                return type;
            }
        }
        return Todo.TODO;
    }

    private static String padTime(String time) {
        int colon = time.indexOf(':');
        String hour = time.substring(0, colon);
        if (hour.length() == 1) {
            hour = "0" + hour;
        }
        return hour + time.substring(colon);
    }

    static String extractJsonObject(String content) {
        if (content == null) {
            return null;
        }
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        return content.substring(start, end + 1);
    }

    private static String extractContent(String body) {
        try {
            JSONObject root = new JSONObject(body);
            JSONArray choices = root.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                return null;
            }
            JSONObject message = choices.getJSONObject(0).optJSONObject("message");
            if (message == null) {
                return null;
            }
            Object content = message.opt("content");
            if (content instanceof String) {
                return (String) content;
            }
            if (content instanceof JSONArray) {
                StringBuilder builder = new StringBuilder();
                JSONArray parts = (JSONArray) content;
                for (int i = 0; i < parts.length(); i++) {
                    JSONObject part = parts.optJSONObject(i);
                    if (part != null && "text".equals(part.optString("type"))) {
                        builder.append(part.optString("text", ""));
                    }
                }
                return builder.length() == 0 ? null : builder.toString();
            }
            return null;
        } catch (JSONException e) {
            return null;
        }
    }

    private static String post(String endpoint, String apiKey, String body)
            throws IOException, ApiException {
        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", "Bearer " + apiKey);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = connection.getResponseCode();
            String text = readAll(code >= 200 && code < 300
                    ? connection.getInputStream()
                    : connection.getErrorStream());
            if (code < 200 || code >= 300) {
                throw new ApiException(code, text);
            }
            return text;
        } finally {
            connection.disconnect();
        }
    }

    private static String readAll(InputStream input) throws IOException {
        if (input == null) {
            return "";
        }
        try (InputStream stream = input) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = stream.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
                if (buffer.size() > 2 * 1024 * 1024) {
                    break;
                }
            }
            return buffer.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static byte[] toJpeg(Bitmap source) {
        int width = source.getWidth();
        int height = source.getHeight();
        float scale = Math.min(1f, MAX_EDGE / (float) Math.max(width, height));
        Bitmap scaled = source;
        if (scale < 1f) {
            scaled = Bitmap.createScaledBitmap(source,
                    Math.max(1, Math.round(width * scale)),
                    Math.max(1, Math.round(height * scale)), true);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out);
        if (scaled != source) {
            scaled.recycle();
        }
        return out.toByteArray();
    }

    private static String safeMessage(IOException e) {
        String message = e.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return "请检查网络";
        }
        return message.length() > 120 ? message.substring(0, 120) : message;
    }

    static final class ApiException extends Exception {
        final int code;
        final String body;

        ApiException(int code, String body) {
            this.code = code;
            this.body = body == null ? "" : body;
        }

        String userMessage() {
            switch (code) {
                case 401:
                case 403:
                    return "API Key 无效或没有权限";
                case 404:
                    return "Base URL 或模型名不正确";
                case 429:
                    return "请求太频繁或额度不足";
                default:
                    if (code >= 500) {
                        return "模型服务暂时不可用（HTTP " + code + "）";
                    }
                    return "请求失败（HTTP " + code + "）";
            }
        }
    }
}
