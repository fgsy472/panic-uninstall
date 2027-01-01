package com.fgsy472.panicuninstall;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 触发日志：保存在应用私有目录 log.txt，最多保留最近 200 行。 */
public final class LogStore {
    private static final String FILE_NAME = "log.txt";
    private static final int MAX_LINES = 200;

    private LogStore() {}

    public static synchronized void append(Context ctx, String trigger, String pkg, String result) {
        String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
        String line = time + " | " + trigger + " | " + (pkg == null ? "-" : pkg) + " | " + result + "\n";
        try {
            File file = new File(ctx.getFilesDir(), FILE_NAME);
            List<String> lines = readLines(file);
            lines.add(line.trim());
            while (lines.size() > MAX_LINES) lines.remove(0);
            try (FileOutputStream out = new FileOutputStream(file, false)) {
                for (String l : lines) out.write((l + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
            // 日志失败不影响主功能
        }
    }

    public static synchronized String readRecent(Context ctx, int max) {
        try {
            List<String> lines = readLines(new File(ctx.getFilesDir(), FILE_NAME));
            if (lines.isEmpty()) return "暂无日志";
            int from = Math.max(0, lines.size() - max);
            StringBuilder sb = new StringBuilder();
            for (int i = lines.size() - 1; i >= from; i--) {
                sb.append(lines.get(i)).append("\n");
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "暂无日志";
        }
    }

    public static synchronized void clear(Context ctx) {
        try {
            new File(ctx.getFilesDir(), FILE_NAME).delete();
        } catch (Exception ignored) {}
    }

    private static List<String> readLines(File file) {
        List<String> lines = new ArrayList<>();
        if (!file.exists()) return lines;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.trim().isEmpty()) lines.add(line);
            }
        } catch (Exception ignored) {}
        return lines;
    }
}
