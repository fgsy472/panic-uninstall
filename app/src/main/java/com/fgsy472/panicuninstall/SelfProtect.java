package com.fgsy472.panicuninstall;

import android.Manifest;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 自保工具：检测/恢复无障碍服务、设备管理员、电池优化白名单与自身状态。
 * 1.5.0 无障碍恢复链（解决“经常没有”）：双状态检测（设置已开启 +
 * 服务实例心跳）→ WRITE_SECURE_SETTINGS 写回 → Shizuku shell
 * settings put secure → su shell 同样恢复 → 都不行才通知提醒。
 * shell 命令只用固定模板 + 自身组件名，现有启用列表读出后校验字符集
 * 再追加自身，保留其他应用的无障碍服务，不拼接外部输入。
 */
public final class SelfProtect {
    public static final String ADB_GRANT_COMMAND =
            "adb shell pm grant com.fgsy472.panicuninstall "
                    + "android.permission.WRITE_SECURE_SETTINGS";

    private SelfProtect() {}

    public static ComponentName accessibilityComponent(Context ctx) {
        return new ComponentName(ctx, PanicAccessibilityService.class);
    }

    public static boolean hasWriteSecureSettings(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isAccessibilityEnabled(Context ctx) {
        String enabled = Settings.Secure.getString(
                ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(enabled)) return false;
        ComponentName mine = accessibilityComponent(ctx);
        for (String part : enabled.split(":")) {
            ComponentName cn = ComponentName.unflattenFromString(part.trim());
            if (mine.equals(cn)) return true;
        }
        return false;
    }

    /** 把本应用无障碍服务写回已启用列表（保留其他应用的服务）。 */
    public static boolean restoreAccessibility(Context ctx) {
        if (!hasWriteSecureSettings(ctx)) return false;
        try {
            String enabled = Settings.Secure.getString(
                    ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            String mine = accessibilityComponent(ctx).flattenToString();
            StringBuilder sb = new StringBuilder();
            boolean found = false;
            if (!TextUtils.isEmpty(enabled)) {
                for (String part : enabled.split(":")) {
                    String item = part.trim();
                    if (item.isEmpty()) continue;
                    ComponentName cn = ComponentName.unflattenFromString(item);
                    if (accessibilityComponent(ctx).equals(cn)) found = true;
                    if (sb.length() > 0) sb.append(':');
                    sb.append(item);
                }
            }
            if (!found) {
                if (sb.length() > 0) sb.append(':');
                sb.append(mine);
            }
            if (found && !PanicAccessibilityService.isAlive()) {
                // 设置显示已开启但服务已死：先移除自身再写回，促使系统重新绑定
                StringBuilder without = new StringBuilder();
                for (String part : enabled.split(":")) {
                    String item = part.trim();
                    if (item.isEmpty()) continue;
                    ComponentName cn = ComponentName.unflattenFromString(item);
                    if (accessibilityComponent(ctx).equals(cn)) continue;
                    if (without.length() > 0) without.append(':');
                    without.append(item);
                }
                Settings.Secure.putString(ctx.getContentResolver(),
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, without.toString());
                try { Thread.sleep(800); } catch (InterruptedException ignored) {}
            }
            boolean ok = Settings.Secure.putString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, sb.toString());
            Settings.Secure.putInt(ctx.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            return ok && isAccessibilityEnabled(ctx);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isDeviceAdminActive(Context ctx) {
        DevicePolicyManager dpm = ctx.getSystemService(DevicePolicyManager.class);
        return dpm != null && dpm.isAdminActive(
                new ComponentName(ctx, PanicDeviceAdminReceiver.class));
    }

    public static boolean isIgnoringBatteryOptimizations(Context ctx) {
        PowerManager pm = ctx.getSystemService(PowerManager.class);
        return pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
    }

    public static boolean isSelfDisabled(Context ctx) {
        try {
            int state = ctx.getPackageManager()
                    .getApplicationEnabledSetting(ctx.getPackageName());
            return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                    || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isSelfSuspended(Context ctx) {
        try {
            ApplicationInfo info = ctx.getPackageManager()
                    .getApplicationInfo(ctx.getPackageName(), 0);
            return (info.flags & ApplicationInfo.FLAG_SUSPENDED) != 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** 双状态：设置中已启用且服务实例心跳新鲜，才算真正常。 */
    public static boolean isAccessibilityHealthy(Context ctx) {
        return isAccessibilityEnabled(ctx) && PanicAccessibilityService.isAlive();
    }

    /** 双状态文案，明确指出哪一环掉了。 */
    public static String accessibilityStatusText(Context ctx) {
        boolean setting = isAccessibilityEnabled(ctx);
        boolean alive = PanicAccessibilityService.isAlive();
        if (setting && alive) return "设置已开启 / 服务运行中（正常）";
        if (setting) return "设置已开启 / 服务未运行（服务被系统杀掉，正在尝试恢复）";
        if (alive) return "设置未开启 / 服务运行中（状态不一致，正在尝试恢复）";
        return "设置未开启 / 服务未运行（无障碍已掉线）";
    }

    public static final class RecoveryResult {
        public final boolean recovered;
        public final String detail;
        RecoveryResult(boolean recovered, String detail) {
            this.recovered = recovered;
            this.detail = detail;
        }
    }

    /**
     * 无障碍恢复链（后台线程调用）：依次尝试
     * 1) WRITE_SECURE_SETTINGS 直接写回
     * 2) Shizuku shell settings put secure
     * 3) su shell settings put secure
     * 每步记日志；成功以“设置已启用”为据，心跳恢复可能稍晚几秒。
     * 设置已含自身但服务已死时，先移除再写回，促使系统重新绑定服务。
     */
    public static RecoveryResult recoverAccessibilityChain(Context ctx, String source) {
        Context app = ctx.getApplicationContext();
        if (isAccessibilityHealthy(app)) {
            return new RecoveryResult(true, "无障碍已正常（设置开启且服务运行中）");
        }
        StringBuilder detail = new StringBuilder();
        boolean settingOn = isAccessibilityEnabled(app);
        boolean alive = PanicAccessibilityService.isAlive();
        LogStore.append(app, "自保", app.getPackageName(),
                source + "触发无障碍恢复链：设置=" + (settingOn ? "已开启" : "未开启")
                        + "，服务=" + (alive ? "运行中" : "未运行"));

        // 1) WRITE_SECURE_SETTINGS
        if (hasWriteSecureSettings(app)) {
            boolean ok = restoreAccessibility(app);
            LogStore.append(app, "自保", app.getPackageName(),
                    "恢复链① WRITE_SECURE_SETTINGS 写回：" + (ok ? "成功" : "失败"));
            detail.append("WRITE_SECURE_SETTINGS ").append(ok ? "成功" : "失败").append("；");
            if (ok && waitHealthy(app, 3000)) {
                return new RecoveryResult(true, detail + "无障碍已恢复");
            }
            if (ok && isAccessibilityEnabled(app)) {
                return new RecoveryResult(true, detail + "设置已写回，服务绑定中");
            }
        } else {
            detail.append("WRITE_SECURE_SETTINGS 未授权，跳过；");
            LogStore.append(app, "自保", app.getPackageName(),
                    "恢复链① WRITE_SECURE_SETTINGS 未授权，跳过");
        }

        String command = buildSettingsCommand(app);
        if (command == null) {
            detail.append("现有无障碍列表含异常字符，已中止 shell 恢复；");
            LogStore.append(app, "自保", app.getPackageName(),
                    "恢复链中止：现有启用列表字符校验未通过");
            return new RecoveryResult(false, detail.toString());
        }

        // 2) Shizuku shell
        if (ShizukuHelper.isGranted()) {
            ShizukuHelper.ExecResult r = ShizukuHelper.exec(command, 10);
            boolean ok = r.ran && isAccessibilityEnabled(app);
            LogStore.append(app, "自保", app.getPackageName(),
                    "恢复链② Shizuku shell settings put secure：" + (ok ? "成功" : "失败")
                            + (r.output == null || r.output.trim().isEmpty()
                            ? "" : "（" + summarize(r.output) + "）"));
            detail.append("Shizuku ").append(ok ? "成功" : "失败").append("；");
            if (ok) {
                waitHealthy(app, 3000);
                return new RecoveryResult(true, detail + "无障碍已恢复（Shizuku）");
            }
        } else {
            detail.append("Shizuku 未授权，跳过；");
            LogStore.append(app, "自保", app.getPackageName(),
                    "恢复链② Shizuku 未授权，跳过");
        }

        // 3) su shell
        if (Uninstaller.suBinaryExists()) {
            String out = runSu(command, 10);
            boolean ok = out != null && isAccessibilityEnabled(app);
            LogStore.append(app, "自保", app.getPackageName(),
                    "恢复链③ su shell settings put secure：" + (ok ? "成功" : "失败")
                            + (out == null || out.trim().isEmpty()
                            ? "" : "（" + summarize(out) + "）"));
            detail.append("su ").append(ok ? "成功" : "失败").append("；");
            if (ok) {
                waitHealthy(app, 3000);
                return new RecoveryResult(true, detail + "无障碍已恢复（su）");
            }
        } else {
            detail.append("无 su，跳过；");
            LogStore.append(app, "自保", app.getPackageName(), "恢复链③ 无 su，跳过");
        }

        detail.append("全部通道失败，需手动开启");
        LogStore.append(app, "自保", app.getPackageName(),
                "恢复链全部失败，将通知提醒手动开启");
        return new RecoveryResult(false, detail.toString());
    }

    private static boolean waitHealthy(Context ctx, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (isAccessibilityHealthy(ctx)) return true;
            try { Thread.sleep(300); } catch (InterruptedException e) { return false; }
        }
        return isAccessibilityHealthy(ctx);
    }

    /**
     * 构造 settings put secure 命令：读现有启用列表，校验字符集，
     * 保留其他服务并确保包含自身组件。设置已含自身但服务已死时，
     * 先写不含自身的列表、稍停、再写回完整列表，促使系统重新绑定。
     * 返回 null 表示现有值异常、拒绝拼接。
     */
    private static String buildSettingsCommand(Context ctx) {
        String enabled = Settings.Secure.getString(
                ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        List<String> others = new ArrayList<>();
        String mine = accessibilityComponent(ctx).flattenToString();
        if (!TextUtils.isEmpty(enabled)) {
            for (String part : enabled.split(":")) {
                String item = part.trim();
                if (item.isEmpty()) continue;
                if (!item.matches("[A-Za-z0-9_./]+")) return null;
                ComponentName cn = ComponentName.unflattenFromString(item);
                if (!accessibilityComponent(ctx).equals(cn)) others.add(item);
            }
        }
        String withoutMine = String.join(":", others);
        List<String> full = new ArrayList<>(others);
        full.add(mine);
        String withMine = String.join(":", full);
        boolean settingOn = isAccessibilityEnabled(ctx);
        boolean alive = PanicAccessibilityService.isAlive();
        StringBuilder cmd = new StringBuilder();
        if (settingOn && !alive) {
            cmd.append("settings put secure enabled_accessibility_services '")
                    .append(withoutMine).append("'; sleep 1; ");
        }
        cmd.append("settings put secure enabled_accessibility_services '")
                .append(withMine).append("'; ");
        cmd.append("settings put secure accessibility_enabled 1");
        return cmd.toString();
    }

    private static String runSu(String command, int timeoutSeconds) {
        try {
            Process process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true).start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) out.append(line).append("\n");
            }
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroy();
                return null;
            }
            return out.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String summarize(String out) {
        String s = out.trim().replaceAll("\\s+", " ");
        return s.length() > 100 ? s.substring(0, 100) + "…" : s;
    }
}
