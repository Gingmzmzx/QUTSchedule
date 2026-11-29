package com.netessx.qutschedule.ai;

import android.graphics.Bitmap;
import android.util.Log;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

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

    private static final String TAG = "AiClient";
    private static final int MAX_TOKENS = 2000;
    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private AiClient() {
    }

    public static final class Result {
        public final List<Todo> todos;
        public final String error;
        public final String raw;

        private Result(List<Todo> todos, String error, String raw) {
            this.todos = todos == null ? Collections.emptyList() : todos;
            this.error = error;
            this.raw = raw;
        }

        public boolean ok() {
            return !todos.isEmpty();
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
            content.put(new JSONObject().put("type", "text").put("text", prompt(now, settings.prompt())));
            content.put(new JSONObject().put("type", "image_url")
                    .put("image_url", new JSONObject().put("url", dataUrl)));
            payload.put("messages", new JSONArray().put(
                    new JSONObject().put("role", "user").put("content", content)));
            payload.put("temperature", 0.2);
            payload.put("max_tokens", MAX_TOKENS);

            String body = post(settings.chatEndpoint(), settings.apiKey(), payload.toString());
            String answer = extractContent(body);
            if (answer == null) {
                Log.i(TAG, "answer=null bodyLen=" + body.length());
                return new Result(null, "模型返回格式不对，请确认这个模型支持图片输入", null);
            }
            Parsed parsed = parseOutput(answer, now.toLocalDate());
            if (parsed.problem != null && looksTruncated(answer, body)) {
                // 输出被 max_tokens 截断时，放宽预算重试一次
                JSONObject bigger = new JSONObject();
                bigger.put("model", settings.model());
                bigger.put("messages", payload.getJSONArray("messages"));
                bigger.put("temperature", 0.2);
                bigger.put("max_tokens", 4000);
                String biggerBody = post(settings.chatEndpoint(), settings.apiKey(), bigger.toString());
                String biggerAnswer = extractContent(biggerBody);
                if (biggerAnswer != null) {
                    Parsed again = parseOutput(biggerAnswer, now.toLocalDate());
                    if (again.problem == null) {
                        Log.i(TAG, "retry after truncation todos=" + again.todos.size());
                        return new Result(again.todos, null, biggerAnswer);
                    }
                }
            }
            if ("invalid".equals(parsed.problem)) {
                // 有些模型会先回一段解释文字，再补一次「只要 JSON」往往就能拿到结构化结果
                JSONArray retry = new JSONArray(payload.getJSONArray("messages").toString());
                retry.put(new JSONObject().put("role", "assistant").put("content", answer));
                retry.put(new JSONObject().put("role", "user").put("content",
                        "你上一条回答不是合法的 JSON。请严格只输出下面这一种 JSON 对象，"
                                + "不要解释、不要 markdown：{\"found\": true, \"todos\": [...]}"
                                + " 或 {\"found\": false}。"));
                JSONObject retryPayload = new JSONObject();
                retryPayload.put("model", settings.model());
                retryPayload.put("messages", retry);
                retryPayload.put("temperature", 0);
                retryPayload.put("max_tokens", MAX_TOKENS);
                String retryBody = post(settings.chatEndpoint(), settings.apiKey(),
                        retryPayload.toString());
                String retryAnswer = extractContent(retryBody);
                if (retryAnswer != null) {
                    Parsed again = parseOutput(retryAnswer, now.toLocalDate());
                    if (again.problem == null) {
                        Log.i(TAG, "retry repaired answer todos=" + again.todos.size());
                        return new Result(again.todos, null, retryAnswer);
                    }
                }
            }
            Log.i(TAG, "answerLen=" + answer.length() + " problem=" + parsed.problem
                    + " todos=" + parsed.todos.size());
            Log.i(TAG, "answer=" + clip(answer, 4000));
            switch (parsed.problem == null ? "" : parsed.problem) {
                case "none":
                    return new Result(null, "模型判断截图里没有待办，可以在设置里「查看最近一次识别结果」看看它怎么理解的", answer);
                case "empty":
                    return new Result(null, "模型识别到内容但没有给出标题", answer);
                case "novision":
                    return new Result(null, "这个模型看不到你发的图片，请换一个支持图片的多模态模型", answer);
                case "invalid":
                    return new Result(null, "模型的回答不是可解析的 JSON，可以在「查看最近一次识别结果」里看它回了什么", answer);
                default:
                    return new Result(parsed.todos, null, answer);
            }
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

    /** 组装发给模型的提示词：自定义提示词优先，占位符按当前时间替换，末尾固定补 JSON 输出契约。 */
    static String prompt(LocalDateTime now, String custom) {
        String base = custom == null || custom.trim().isEmpty() ? defaultPrompt(now) : custom.trim();
        return fillPlaceholders(base, now) + "\n\n" + outputContract();
    }

    static String fillPlaceholders(String text, LocalDateTime now) {
        String weekday = "周" + "一二三四五六日".charAt(now.getDayOfWeek().getValue() - 1);
        return text
                .replace("{date}", now.toLocalDate().toString())
                .replace("{weekday}", weekday)
                .replace("{time}", now.format(DateTimeFormatter.ofPattern("HH:mm")));
    }

    private static String outputContract() {
        return "输出要求（必须遵守）：只输出一个 JSON 对象，不要 markdown 代码块，不要任何解释文字：\n"
                + "{\"found\": true 或 false, \"todos\": [{\"title\": \"不超过30字的待办标题\", "
                + "\"type\": \"TODO 或 ACTIVITY 或 EXAM 或 HOMEWORK 或 OTHER\", "
                + "\"date\": \"yyyy-MM-dd\", \"time\": \"HH:mm 或空字符串\", "
                + "\"note\": \"补充信息，可为空\"}]}\n"
                + "todos 是一组待办，不是一条；没有提取到任何事项时输出 {\"found\": false}。";
    }

    /** 内置默认规则：面向聊天记录、群通知、作业与日程截图，尽量不漏掉口语化的要求。 */
    static String defaultPrompt(LocalDateTime now) {
        String weekday = "周" + "一二三四五六日".charAt(now.getDayOfWeek().getValue() - 1);
        return "你是待办提取助手。截图可能来自聊天记录、群通知、作业要求、考试安排、通知公告或日程页面。\n"
                + "今天是 " + now.toLocalDate() + "（" + weekday + "），当前时间 "
                + now.format(DateTimeFormatter.ofPattern("HH:mm")) + "。\n"
                + "任务：从图片里找出需要用户去完成、提交、准备或记住的事项，整理成一条待办。\n"
                + "重点规则：\n"
                + "1. 聊天记录里对方提出的要求、约定、催促，即使很口语、没有“待办”两个字，也算待办。"
                + "例如“今晚把视频发给他”“明天记得带身份证”“周五之前交实验报告”。\n"
                + "2. 只有图片里确实没有任何要用户做的事（纯寒暄、纯表情、无信息量）才输出 {\"found\": false}；"
                + "不确定时宁可提取。\n"
                + "3. “今晚/今天晚上”按今天算，“明早/明天”按明天算，“后天”按后天算，"
                + "“下周三”“这周末”“月底前”按今天的日期换算成具体日期。\n"
                + "4. 没有出现日期就用今天；时间不确定就留空字符串。\n"
                + "5. title 用动词开头的简洁中文（如“给同学发视频”“提交实验报告”），不要包含日期、时间，"
                + "也不要写“对方说”“群里通知”之类的来源前缀。\n"
                + "6. 截图里有多件不同的事，就输出多条待办，一条都不要漏。\n"
                + "7. 同一个任务有多个不同截止时间（例如作业分两次提交、同一门课两个考试日期），"
                + "要拆成多条待办、各自一个日期时间，不要合并成一条；title 可以相同。\n"
                + "8. 多个截止时间若只写了一个时间点、其余没有具体日期，就不要拆；只有出现两个及以上明确的"
                + "日期/时间时才拆分。\n"
                + "9. note 放截止时间、提交方式、地点、对方身份等补充信息，可以为空。";
    }

    /** 兼容旧格式：模型只返回一条时也走批量解析。 */
    static Todo parseTodo(String content, LocalDate today) throws JSONException {
        List<Todo> todos = parseTodos(content, today);
        return todos.isEmpty() ? null : todos.get(0);
    }

    /** 解析结果：problem 为 null 表示成功，否则是 none / empty / invalid。 */
    static final class Parsed {
        final List<Todo> todos;
        final String problem;

        Parsed(List<Todo> todos, String problem) {
            this.todos = todos;
            this.problem = problem;
        }
    }

    /**
     * 解析模型输出，可能是一条或多条待办。
     *
     * <p>支持三种形态：{"found":true,"title":...}、{"todos":[...]}、直接返回 [...]
     * （数组里每项字段与单条一致）。同一条内容出现在列表里就各自保留，不做合并。
     */
    static Parsed parseOutput(String content, LocalDate today) {
        if (content == null) {
            return new Parsed(Collections.emptyList(), "invalid");
        }
        List<Todo> result = new ArrayList<>();
        int objectStart = content.indexOf('{');
        int arrayStart = content.indexOf('[');
        if (objectStart < 0 && arrayStart < 0) {
            String prose = content.toLowerCase(java.util.Locale.ROOT);
            if (prose.contains("无法查看图片") || prose.contains("看不到图片")
                    || prose.contains("无法识别图片") || prose.contains("不支持图片")
                    || prose.contains("cannot see") || prose.contains("can't see")
                    || prose.contains("unable to view") || prose.contains("does not support image")) {
                return new Parsed(result, "novision");
            }
            if (prose.contains("没有待办") || prose.contains("未发现待办")
                    || prose.contains("暂无待办") || prose.contains("没有需要记录")
                    || prose.contains("no todo")) {
                return new Parsed(result, "none");
            }
            return new Parsed(result, "invalid");
        }
        boolean arrayFirst = arrayStart >= 0 && (objectStart < 0 || arrayStart < objectStart);
        boolean sawFoundFalse = false;
        if (arrayFirst) {
            JSONArray array = extractJsonArray(content);
            if (array == null) {
                return new Parsed(result, "invalid");
            }
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                if (!item.optBoolean("found", true)) {
                    sawFoundFalse = true;
                    continue;
                }
                addTodo(result, item, today);
            }
            return new Parsed(result, !result.isEmpty() ? null
                    : (sawFoundFalse ? "none" : "empty"));
        }
        String json = extractJsonObject(content);
        if (json == null) {
            List<Todo> salvaged = salvageObjects(content, today);
            return new Parsed(salvaged, salvaged.isEmpty() ? "invalid" : null);
        }
        JSONObject object;
        try {
            object = new JSONObject(json);
        } catch (JSONException e) {
            try {
                object = new JSONObject(sanitizeJson(json));
            } catch (JSONException again) {
                List<Todo> salvaged = salvageObjects(content, today);
                return new Parsed(salvaged, salvaged.isEmpty() ? "invalid" : null);
            }
        }
        if (!object.optBoolean("found", true) && object.optJSONArray("todos") == null) {
            return new Parsed(result, "none");
        }
        JSONArray nested = object.optJSONArray("todos");
        if (nested == null) {
            nested = object.optJSONArray("items");
        }
        if (nested != null) {
            for (int i = 0; i < nested.length(); i++) {
                JSONObject item = nested.optJSONObject(i);
                if (item != null) {
                    addTodo(result, item, today);
                }
            }
            return new Parsed(result, result.isEmpty() ? "empty" : null);
        }
        addTodo(result, object, today);
        return new Parsed(result, result.isEmpty() ? "empty" : null);
    }

    static List<Todo> parseTodos(String content, LocalDate today) {
        return parseOutput(content, today).todos;
    }

    private static String clip(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static void addTodo(List<Todo> out, JSONObject object, LocalDate today) {
        if (!object.optBoolean("found", true)) {
            return;
        }
        String title = object.optString("title", "").trim();
        if (title.isEmpty()) {
            return;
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
        out.add(todo);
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

    static JSONArray extractJsonArray(String content) {
        if (content == null) {
            return null;
        }
        int start = content.indexOf('[');
        int end = content.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return null;
        }
        String raw = content.substring(start, end + 1);
        try {
            return new JSONArray(raw);
        } catch (JSONException ignored) {
            try {
                return new JSONArray(sanitizeJson(raw));
            } catch (JSONException e) {
                return null;
            }
        }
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

    /** 模型常写中文引号、尾逗号，先做一次宽松清洗再解析。 */
    static String sanitizeJson(String json) {
        if (json == null) {
            return null;
        }
        String cleaned = json
                .replace('\u201c', '"').replace('\u201d', '"')
                .replace('\u2018', '\'').replace('\u2019', '\'');
        cleaned = cleaned.replaceAll(",\\s*([}\\]])", "$1");
        return cleaned;
    }

    /** 回答像是被输出长度截断：JSON 没结束，或接口明确说 finish_reason=length。 */
    static boolean looksTruncated(String answer, String body) {
        if ("length".equals(finishReason(body))) {
            return true;
        }
        if (answer == null) {
            return false;
        }
        String trimmed = answer.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return !(trimmed.endsWith("}") || trimmed.endsWith("]"));
        }
        return false;
    }

    static String finishReason(String body) {
        try {
            JSONArray choices = new JSONObject(body).optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                return null;
            }
            return choices.getJSONObject(0).optString("finish_reason", null);
        } catch (JSONException e) {
            return null;
        }
    }

    /** 从可能被截断的文本里，把每个完整的 JSON 对象捞出来单独解析。 */
    private static List<Todo> salvageObjects(String content, LocalDate today) {
        List<Todo> out = new ArrayList<>();
        for (int i = 0; i < content.length(); i++) {
            if (content.charAt(i) != '{') {
                continue;
            }
            int end = matchBrace(content, i);
            if (end <= i) {
                continue;
            }
            String object = content.substring(i, end + 1);
            if (!object.contains("\"title\"")) {
                continue;
            }
            try {
                addTodo(out, new JSONObject(object), today);
            } catch (JSONException ignored) {
                // 单个坏对象不影响其它
            }
        }
        return out;
    }

    private static int matchBrace(String text, int start) {
        int depth = 0;
        boolean inString = false;
        boolean escape = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escape) {
                    escape = false;
                } else if (c == '\\') {
                    escape = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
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
