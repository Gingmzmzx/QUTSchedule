package com.netessx.qutschedule.data;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * 只在本机保存「最近一次识别的原始回答」，供用户排查为什么没识别出待办。
 *
 * <p>回答里可能带有截图中的文字，因此放在应用私有目录、权限 0600、不参与备份和迁移，
 * 也不写进日志；只有用户主动点「查看最近一次识别结果」时才会显示。
 */
public final class AiDebugStore {

    private static final String DIR = "ai";
    private static final String FILE = "last_answer.txt";
    private static final int MAX_CHARS = 64 * 1024;

    private AiDebugStore() {
    }

    public static synchronized void save(Context context, String answer) {
        if (answer == null || answer.trim().isEmpty()) {
            return;
        }
        String text = answer.length() > MAX_CHARS ? answer.substring(0, MAX_CHARS) : answer;
        File dir = new File(context.getFilesDir(), DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            return;
        }
        File target = new File(dir, FILE);
        File temp = new File(dir, FILE + ".tmp");
        try {
            Files.write(temp.toPath(), text.getBytes(StandardCharsets.UTF_8));
            restrict(temp);
            try {
                Files.move(temp.toPath(), target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                Files.deleteIfExists(target.toPath());
                Files.move(temp.toPath(), target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING);
            }
            restrict(target);
        } catch (IOException ignored) {
            // 排查用途，写失败不影响主流程
        }
    }

    public static synchronized String last(Context context) {
        File file = new File(new File(context.getFilesDir(), DIR), FILE);
        if (!file.isFile()) {
            return "";
        }
        try {
            byte[] bytes = Files.readAllBytes(file.toPath());
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    public static synchronized void clear(Context context) {
        File file = new File(new File(context.getFilesDir(), DIR), FILE);
        try {
            Files.deleteIfExists(file.toPath());
        } catch (IOException ignored) {
            // 忽略
        }
    }

    private static void restrict(File file) {
        // 应用私有目录只有本 uid 可访问，这里再收紧到 0600
        //noinspection ResultOfMethodCallIgnored
        file.setReadable(false, false);
        //noinspection ResultOfMethodCallIgnored
        file.setReadable(true, true);
        //noinspection ResultOfMethodCallIgnored
        file.setWritable(false, false);
        //noinspection ResultOfMethodCallIgnored
        file.setWritable(true, true);
    }
}
