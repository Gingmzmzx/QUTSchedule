package com.netessx.qutschedule.data;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 多模态模型的接入配置（OpenAI 兼容格式）。
 *
 * <p>Base URL、API Key、模型名单独存在 {@code ai_settings.xml}，不写进课表数据、不进日志、
 * 不参与云备份和设备迁移（见 backup_rules.xml / data_extraction_rules.xml）。
 */
public final class AiSettings {

    public static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";

    private static final String PREFS = "ai_settings";
    private static final String KEY_BASE_URL = "base_url";
    private static final String KEY_API_KEY = "api_key";
    private static final String KEY_MODEL = "model";
    private static final String KEY_PROMPT = "prompt";

    private final SharedPreferences prefs;

    private AiSettings(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static AiSettings get(Context context) {
        return new AiSettings(context.getApplicationContext());
    }

    public String baseUrl() {
        String value = prefs.getString(KEY_BASE_URL, "");
        return value == null || value.trim().isEmpty() ? DEFAULT_BASE_URL : value.trim();
    }

    public String apiKey() {
        String value = prefs.getString(KEY_API_KEY, "");
        return value == null ? "" : value.trim();
    }

    public String model() {
        String value = prefs.getString(KEY_MODEL, "");
        return value == null ? "" : value.trim();
    }

    /** 自定义提示词；空字符串表示用内置默认规则。 */
    public String prompt() {
        String value = prefs.getString(KEY_PROMPT, "");
        return value == null ? "" : value.trim();
    }

    /** 有 Key 和模型名才算配置完成。 */
    public boolean isConfigured() {
        return !apiKey().isEmpty() && !model().isEmpty();
    }

    /** 拼出 /chat/completions 地址，兼容用户把路径直接写到 /chat/completions 的情况。 */
    public String chatEndpoint() {
        String base = baseUrl();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.endsWith("/chat/completions")) {
            return base;
        }
        return base + "/chat/completions";
    }

    public void save(String baseUrl, String apiKey, String model) {
        save(baseUrl, apiKey, model, prompt());
    }

    public void save(String baseUrl, String apiKey, String model, String prompt) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        if (base.isEmpty()) {
            base = DEFAULT_BASE_URL;
        }
        prefs.edit()
                .putString(KEY_BASE_URL, base)
                .putString(KEY_API_KEY, apiKey == null ? "" : apiKey.trim())
                .putString(KEY_MODEL, model == null ? "" : model.trim())
                .putString(KEY_PROMPT, prompt == null ? "" : prompt.trim())
                .apply();
    }

    public void clear() {
        prefs.edit().clear().apply();
    }
}
