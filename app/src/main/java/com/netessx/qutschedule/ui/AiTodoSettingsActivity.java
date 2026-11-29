package com.netessx.qutschedule.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.google.android.material.textfield.TextInputLayout;
import com.netessx.qutschedule.R;
import com.netessx.qutschedule.ai.AiClient;
import com.netessx.qutschedule.capture.QuickTodoNotifier;
import com.netessx.qutschedule.capture.ScreenshotAccessibilityService;
import com.netessx.qutschedule.capture.TodoCaptureReceiver;
import com.netessx.qutschedule.capture.TodoCaptureService;
import com.netessx.qutschedule.data.AiSettings;
import com.netessx.qutschedule.data.ScheduleStore;
import com.netessx.qutschedule.model.Prefs;
import com.netessx.qutschedule.reminder.TodoReminderScheduler;

/** AI 截图待办的配置页：模型接入、截止提醒、快捷入口与无障碍状态。 */
public class AiTodoSettingsActivity extends BaseActivity {

    private static final int REQUEST_NOTIFICATIONS = 71;

    private AiSettings ai;
    private Prefs prefs;
    private TextInputLayout baseUrlField;
    private TextInputLayout apiKeyField;
    private TextInputLayout modelField;
    private TextInputLayout promptField;
    private TextInputLayout leadField;
    private TextView accessibilityStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ai = AiSettings.get(this);
        prefs = ScheduleStore.get(this).data().prefs;
        setTitle(R.string.ai_todo_title);
        setPageTitle(getString(R.string.ai_todo_title));
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        LinearLayout column = SettingsUi.column(this);

        SettingsUi.section(this, column, getString(R.string.ai_todo_how_title));
        column.addView(SettingsUi.label(this, getString(R.string.ai_todo_how_body)));
        column.addView(SettingsUi.label(this, getString(R.string.ai_todo_privacy)));

        SettingsUi.section(this, column, getString(R.string.ai_todo_model_title));
        LinearLayout modelCard = SettingsUi.card(this, column);
        baseUrlField = SettingsUi.textRow(this, getString(R.string.ai_todo_base_url), ai.baseUrl());
        baseUrlField.setHint(getString(R.string.ai_todo_base_url_hint));
        modelCard.addView(baseUrlField);
        apiKeyField = SettingsUi.textRow(this, getString(R.string.ai_todo_api_key), ai.apiKey());
        if (apiKeyField.getEditText() != null) {
            apiKeyField.getEditText().setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        modelCard.addView(apiKeyField);
        modelField = SettingsUi.textRow(this, getString(R.string.ai_todo_model), ai.model());
        modelField.setHint(getString(R.string.ai_todo_model_hint));
        modelCard.addView(modelField);
        modelCard.addView(SettingsUi.buttonRow(this, getString(R.string.ai_todo_save),
                v -> saveModel()));
        modelCard.addView(SettingsUi.buttonRow(this, getString(R.string.ai_todo_test),
                v -> testConnection()));

        SettingsUi.section(this, column, getString(R.string.ai_todo_prompt_title));
        LinearLayout promptCard = SettingsUi.card(this, column);
        promptCard.addView(SettingsUi.label(this, getString(R.string.ai_todo_prompt_body)));
        promptField = SettingsUi.multilineRow(this, getString(R.string.ai_todo_prompt_hint),
                ai.prompt(), 6);
        promptCard.addView(promptField);
        promptCard.addView(SettingsUi.label(this, getString(R.string.ai_todo_prompt_contract)));
        promptCard.addView(SettingsUi.buttonRow(this, getString(R.string.ai_todo_prompt_save),
                v -> savePrompt()));
        promptCard.addView(SettingsUi.buttonRow(this, getString(R.string.ai_todo_prompt_reset),
                v -> resetPrompt()));
        promptCard.addView(SettingsUi.buttonRow(this, getString(R.string.ai_todo_debug_view),
                v -> showLastAnswer()));

        SettingsUi.section(this, column, getString(R.string.ai_todo_reminder_title));
        LinearLayout reminderCard = SettingsUi.card(this, column);
        reminderCard.addView(SettingsUi.switchRow(this,
                getString(R.string.ai_todo_reminder_switch), prefs.todoReminderEnabled,
                (button, checked) -> {
                    prefs.todoReminderEnabled = checked;
                    ScheduleStore.get(this).save();
                    TodoReminderScheduler.sync(this);
                    com.netessx.qutschedule.widget.TodoWidgetProvider.updateAll(this);
                }));
        leadField = SettingsUi.textRow(this, getString(R.string.ai_todo_lead),
                prefs.todoReminderLeads);
        reminderCard.addView(leadField);
        reminderCard.addView(SettingsUi.label(this, getString(R.string.ai_todo_lead_hint)));
        reminderCard.addView(SettingsUi.buttonRow(this, getString(R.string.ai_todo_lead_save),
                v -> saveLead()));

        SettingsUi.section(this, column, getString(R.string.ai_todo_shortcut_title));
        LinearLayout shortcutCard = SettingsUi.card(this, column);
        shortcutCard.addView(SettingsUi.switchRow(this,
                getString(R.string.ai_todo_shortcut_switch), prefs.quickCaptureEnabled,
                (button, checked) -> setQuickEnabled(checked)));
        accessibilityStatus = SettingsUi.label(this, accessibilityText());
        shortcutCard.addView(accessibilityStatus);
        shortcutCard.addView(SettingsUi.buttonRow(this,
                getString(R.string.ai_todo_open_accessibility), v -> openAccessibility()));
        shortcutCard.addView(SettingsUi.buttonRow(this,
                getString(R.string.ai_todo_capture_now), v -> captureNow()));

        setPageContent(SettingsUi.scrollWrap(this, column));
    }

    private String accessibilityText() {
        return getString(ScreenshotAccessibilityService.isReady()
                ? R.string.ai_todo_accessibility_ready
                : R.string.ai_todo_accessibility_missing);
    }

    private void saveModel() {
        ai.save(SettingsUi.text(baseUrlField), SettingsUi.text(apiKeyField),
                SettingsUi.text(modelField), ai.prompt());
        toast(getString(R.string.ai_todo_saved));
    }

    private void testConnection() {
        saveModel();
        toast(getString(R.string.ai_todo_testing));
        AiSettings snapshot = AiSettings.get(this);
        new Thread(() -> {
            String error = AiClient.test(snapshot);
            runOnUiThread(() -> toast(error == null
                    ? getString(R.string.ai_todo_test_ok)
                    : error));
        }, "ai-test").start();
    }

    private void savePrompt() {
        ai.save(ai.baseUrl(), ai.apiKey(), ai.model(), SettingsUi.text(promptField));
        SettingsUi.setText(promptField, ai.prompt());
        toast(ai.prompt().isEmpty()
                ? getString(R.string.ai_todo_prompt_reset_done)
                : getString(R.string.ai_todo_saved));
    }

    private void showLastAnswer() {
        String answer = com.netessx.qutschedule.data.AiDebugStore.last(this);
        if (answer.trim().isEmpty()) {
            toast(getString(R.string.ai_todo_debug_empty));
            return;
        }
        TextView body = new TextView(this);
        body.setText(answer);
        body.setTextIsSelectable(true);
        body.setTextSize(12);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad, pad, pad);
        android.widget.ScrollView scroller = new android.widget.ScrollView(this);
        scroller.addView(body);
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.ai_todo_debug_title)
                .setMessage(R.string.ai_todo_debug_note)
                .setView(scroller)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void resetPrompt() {
        ai.save(ai.baseUrl(), ai.apiKey(), ai.model(), "");
        SettingsUi.setText(promptField, "");
        toast(getString(R.string.ai_todo_prompt_reset_done));
    }

    private void saveLead() {
        prefs.todoReminderLeads = Prefs.normalizeLeads(SettingsUi.text(leadField));
        ScheduleStore.get(this).save();
        TodoReminderScheduler.sync(this);
        com.netessx.qutschedule.widget.TodoWidgetProvider.updateAll(this);
        SettingsUi.setText(leadField, prefs.todoReminderLeads);
        toast(getString(R.string.ai_todo_saved));
    }

    private void setQuickEnabled(boolean enabled) {
        prefs.quickCaptureEnabled = enabled;
        ScheduleStore.get(this).save();
        if (enabled) {
            ensureNotificationPermission();
            QuickTodoNotifier.showShortcut(this);
        } else {
            QuickTodoNotifier.hideShortcut(this);
        }
    }

    private void ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATIONS);
        }
    }

    private void openAccessibility() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (RuntimeException e) {
            toast(getString(R.string.ai_todo_accessibility_missing));
        }
    }

    private void captureNow() {
        if (!ai.isConfigured()) {
            toast(getString(R.string.ai_todo_need_config));
            return;
        }
        if (!ScreenshotAccessibilityService.isReady()) {
            toast(getString(R.string.ai_todo_need_accessibility));
            openAccessibility();
            return;
        }
        Intent service = new Intent(this, TodoCaptureService.class)
                .setAction(TodoCaptureReceiver.ACTION_CAPTURE);
        ContextCompat.startForegroundService(this, service);
        finish();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
