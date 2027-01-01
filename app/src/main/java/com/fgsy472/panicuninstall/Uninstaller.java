package com.fgsy472.panicuninstall;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 处置执行（1.3.0，通道优先级：Shizuku shell → su → 系统弹窗/引导）：
 * 1) 静默卸载 pm uninstall <pkg>：先试 Shizuku（已授权时以 shell/root 身份），
 *    失败再试 su（root / 临时 root）。
 * 2) 卸载失败（包括目标激活了设备管理员被拦截）且有特权通道时，自动冻结：
 *    am force-stop + pm disable-user --user 0，失败再试 pm disable，并验证禁用状态；
 *    冻结成功记入已冻结列表，主界面可解冻。
 * 3) 无特权通道 / 冻结也失败时回退系统卸载确认弹窗；目标有设备管理员时额外引导
 *    去系统设置取消激活设备管理员，取消后再触发卸载。
 * 日志记录实际使用的通道。冻结只是禁用应用（不能运行、图标通常消失），数据仍在。
 */
public final class Uninstaller {
    public static final int RESULT_UNINSTALLED = 0;
    public static final int RESULT_FROZEN = 1;
    public static final int RESULT_SYSTEM_DIALOG = 2;
    public static final int RESULT_FAILED = 3;

    private Uninstaller() {}

    public interface Callback {
        void onResult(int result, String detail);
    }

    private static final class SuResult {
        final boolean ran;
        final String output;
        SuResult(boolean ran, String output) {
            this.ran = ran;
            this.output = output == null ? "" : output;
        }
    }

    /** 特权命令通道：Shizuku 优先，su 其次。 */
    private interface Channel {
        String name();
        SuResult exec(String command, int timeoutSeconds);
    }

    private static java.util.List<Channel> channels() {
        java.util.List<Channel> list = new java.util.ArrayList<>();
        if (ShizukuHelper.isGranted()) {
            list.add(new Channel() {
                @Override public String name() { return "Shizuku"; }
                @Override public SuResult exec(String command, int timeoutSeconds) {
                    ShizukuHelper.ExecResult r = ShizukuHelper.exec(command, timeoutSeconds);
                    return new SuResult(r.ran, r.output);
                }
            });
        }
        if (suBinaryExists()) {
            list.add(new Channel() {
                @Override public String name() { return "su"; }
                @Override public SuResult exec(String command, int timeoutSeconds) {
                    return runSu(command, timeoutSeconds);
                }
            });
        }
        return list;
    }

    /** 快速检测 su 二进制是否存在（不代表已授权）。 */
    public static boolean suBinaryExists() {
        String[] paths = {
                "/system/bin/su", "/system/xbin/su", "/sbin/su",
                "/data/adb/ksu/bin/su", "/data/adb/ap/bin/su", "/data/adb/magisk/su"
        };
        for (String p : paths) {
            if (new File(p).exists()) return true;
        }
        return false;
    }

    /** 实际尝试 su -c id 检测授权（会弹 root 授权框），在后台线程调用。 */
    public static boolean checkRootGranted() {
        SuResult r = runSu("id", 8);
        return r.ran && r.output.contains("uid=0");
    }

    /** 目标包是否有激活的设备管理员组件。 */
    public static boolean hasActiveDeviceAdmin(Context ctx, String pkg) {
        try {
            DevicePolicyManager dpm = ctx.getSystemService(DevicePolicyManager.class);
            if (dpm == null) return false;
            List<ComponentName> admins = dpm.getActiveAdmins();
            if (admins == null) return false;
            for (ComponentName cn : admins) {
                if (pkg.equals(cn.getPackageName())) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    static boolean isValidPackage(String pkg) {
        return pkg != null && pkg.matches("[A-Za-z0-9_.]+");
    }

    /**
     * 执行卸载/冻结处置（后台线程）。调用前必须已通过白名单检查，
     * 这里再校验一次（双重校验），白名单应用永不卸载也永不冻结。
     */
    public static void uninstall(Context ctx, String pkg, String trigger, Callback callback) {
        Context app = ctx.getApplicationContext();
        new Thread(() -> {
            int result = RESULT_FAILED;
            StringBuilder detail = new StringBuilder();

            if (!isValidPackage(pkg)) {
                detail.append("包名不合法，已拒绝");
                finish(app, trigger, pkg, result, detail.toString(), callback);
                return;
            }
            String reason = Whitelist.protectedReason(app, pkg);
            if (reason != null) {
                detail.append("白名单拦截：").append(reason).append("，未卸载未冻结");
                finish(app, trigger, pkg, result, detail.toString(), callback);
                return;
            }

            boolean hasAdmin = hasActiveDeviceAdmin(app, pkg);
            if (hasAdmin) {
                LogStore.append(app, trigger, pkg,
                        "检测到目标已激活设备管理员，可能卸载失败，失败将自动冻结");
                detail.append("目标已激活设备管理员；");
            }

            java.util.List<Channel> channels = channels();
            boolean uninstalled = false;

            if (!channels.isEmpty()) {
                for (Channel channel : channels) {
                    SuResult r = channel.exec("pm uninstall " + pkg, 15);
                    if (r.ran && r.output.contains("Success")) {
                        uninstalled = true;
                        detail.append(channel.name()).append(" 静默卸载成功");
                        break;
                    }
                    detail.append(channel.name()).append(" 卸载失败：")
                            .append(summarize(r.output)).append("；");
                }
            } else {
                detail.append("无 Shizuku 授权且无 su，无法静默卸载/冻结");
            }

            if (uninstalled) {
                FrozenStore.remove(app, pkg);
                finish(app, trigger, pkg, RESULT_UNINSTALLED, detail.toString(), callback);
                return;
            }

            for (Channel channel : channels) {
                String freezeDetail = freeze(app, pkg, channel);
                detail.append("；").append(freezeDetail);
                if (isDisabled(app, pkg)) {
                    FrozenStore.add(app, pkg);
                    detail.append("；已冻结（禁用）并记入已冻结列表，可在主界面解冻");
                    notifyFrozen(app, pkg);
                    finish(app, trigger, pkg, RESULT_FROZEN, detail.toString(), callback);
                    return;
                }
                detail.append("；").append(channel.name()).append(" 冻结未生效");
            }

            if (hasAdmin) {
                boolean opened = openDeviceAdminSettings(app);
                detail.append(opened
                        ? "；已打开设备管理员设置，请先取消激活该应用的设备管理员，再重新触发卸载"
                        : "；请到系统设置→安全→设备管理应用中取消激活该应用的设备管理员，再重新触发卸载");
                try {
                    startDeleteDialog(app, pkg);
                } catch (Exception ignored) {}
                result = RESULT_SYSTEM_DIALOG;
            } else {
                try {
                    startDeleteDialog(app, pkg);
                    detail.append("；已弹出系统卸载确认框");
                    result = RESULT_SYSTEM_DIALOG;
                } catch (Exception e) {
                    detail.append("；系统确认框拉起失败：").append(e.getMessage());
                }
            }
            finish(app, trigger, pkg, result, detail.toString(), callback);
        }).start();
    }

    /** 冻结：先停进程，再 disable-user，失败再 disable。返回过程摘要（含通道）。 */
    private static String freeze(Context ctx, String pkg, Channel channel) {
        StringBuilder sb = new StringBuilder("开始冻结（通道：")
                .append(channel.name()).append("）");
        SuResult stop = channel.exec("am force-stop " + pkg, 10);
        sb.append("；force-stop ").append(stop.ran ? "完成" : "失败");
        SuResult d1 = channel.exec("pm disable-user --user 0 " + pkg, 10);
        sb.append("；disable-user：").append(summarize(d1.output));
        if (!isDisabled(ctx, pkg)) {
            SuResult d2 = channel.exec("pm disable " + pkg, 10);
            sb.append("；disable：").append(summarize(d2.output));
        }
        LogStore.append(ctx, "冻结", pkg, sb.toString()
                + "；验证禁用状态：" + (isDisabled(ctx, pkg) ? "已禁用" : "未禁用"));
        return sb.toString();
    }

    /** 直接冻结（拦截页「冻结应用」）：不先卸载，Shizuku → su，无通道则失败说明。 */
    public static void freezeOnly(Context ctx, String pkg, String trigger, Callback callback) {
        Context app = ctx.getApplicationContext();
        new Thread(() -> {
            if (!isValidPackage(pkg)) {
                finish(app, trigger, pkg, RESULT_FAILED, "包名不合法，已拒绝", callback);
                return;
            }
            String reason = Whitelist.protectedReason(app, pkg);
            if (reason != null) {
                finish(app, trigger, pkg, RESULT_FAILED,
                        "白名单拦截：" + reason + "，未冻结", callback);
                return;
            }
            if (isDisabled(app, pkg)) {
                FrozenStore.add(app, pkg);
                finish(app, trigger, pkg, RESULT_FROZEN, "应用已处于冻结（禁用）状态", callback);
                return;
            }
            java.util.List<Channel> channels = channels();
            if (channels.isEmpty()) {
                finish(app, trigger, pkg, RESULT_FAILED,
                        "无 Shizuku 授权且无 su，无法冻结；请授权 Shizuku 或改用卸载", callback);
                return;
            }
            StringBuilder detail = new StringBuilder();
            for (Channel channel : channels) {
                detail.append(freeze(app, pkg, channel)).append("；");
                if (isDisabled(app, pkg)) {
                    FrozenStore.add(app, pkg);
                    detail.append("已冻结（禁用）并记入已冻结列表，可在主界面解冻");
                    notifyFrozen(app, pkg);
                    finish(app, trigger, pkg, RESULT_FROZEN, detail.toString(), callback);
                    return;
                }
                detail.append(channel.name()).append(" 冻结未生效；");
            }
            finish(app, trigger, pkg, RESULT_FAILED, detail + "冻结失败", callback);
        }).start();
    }

    /** 解冻（后台线程）：Shizuku 优先、su 其次 pm enable，成功后从已冻结列表移除。 */
    public static void unfreeze(Context ctx, String pkg, Callback callback) {
        Context app = ctx.getApplicationContext();
        new Thread(() -> {
            if (!isValidPackage(pkg)) {
                finish(app, "解冻", pkg, RESULT_FAILED, "包名不合法，已拒绝", callback);
                return;
            }
            java.util.List<Channel> channels = channels();
            if (channels.isEmpty()) {
                finish(app, "解冻", pkg, RESULT_FAILED,
                        "无 Shizuku 授权且无 su，无法解冻；可在系统设置→应用中手动启用", callback);
                return;
            }
            StringBuilder detail = new StringBuilder();
            for (Channel channel : channels) {
                channel.exec("pm enable " + pkg, 10);
                detail.append(channel.name()).append(" 解冻尝试；");
                if (!isDisabled(app, pkg)) break;
            }
            if (!isDisabled(app, pkg)) {
                FrozenStore.remove(app, pkg);
                finish(app, "解冻", pkg, RESULT_UNINSTALLED,
                        detail + "已解冻（重新启用）", callback);
            } else {
                finish(app, "解冻", pkg, RESULT_FAILED,
                        detail + "解冻失败，应用仍为禁用状态", callback);
            }
        }).start();
    }

    /** 包是否处于禁用状态（冻结验证）。 */
    public static boolean isDisabled(Context ctx, String pkg) {
        try {
            int state = ctx.getPackageManager().getApplicationEnabledSetting(pkg);
            return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                    || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED;
        } catch (Exception e) {
            return false;
        }
    }

    private static void startDeleteDialog(Context ctx, String pkg) {
        Intent intent = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(intent);
    }

    /** 打开设备管理员设置页，失败回退安全设置。 */
    private static boolean openDeviceAdminSettings(Context ctx) {
        String[] actions = {"android.settings.DEVICE_ADMIN_SETTINGS",
                Settings.ACTION_SECURITY_SETTINGS};
        for (String action : actions) {
            try {
                Intent intent = new Intent(action);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
                return true;
            } catch (Exception ignored) {}
        }
        return false;
    }

    private static void notifyFrozen(Context ctx, String pkg) {
        try {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm == null) return;
            String channelId = "panic_result";
            nm.createNotificationChannel(new NotificationChannel(
                    channelId, "处置结果", NotificationManager.IMPORTANCE_HIGH));
            Notification n = new Notification.Builder(ctx, channelId)
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentTitle("已冻结：" + Whitelist.appLabel(ctx, pkg))
                    .setContentText(pkg + " 卸载失败，已冻结（禁用）。可在紧急卸载主界面解冻。")
                    .setAutoCancel(true)
                    .build();
            nm.notify(pkg.hashCode(), n);
        } catch (Exception ignored) {}
    }

    private static void finish(Context ctx, String trigger, String pkg, int result,
                               String detail, Callback callback) {
        LogStore.append(ctx, trigger, pkg, detail);
        if (callback != null) callback.onResult(result, detail);
    }

    private static String summarize(String out) {
        if (out == null) return "无输出";
        String s = out.trim().replaceAll("\\s+", " ");
        if (s.isEmpty()) return "无输出";
        return s.length() > 120 ? s.substring(0, 120) + "…" : s;
    }

    private static SuResult runSu(String command, int timeoutSeconds) {
        try {
            Process process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true).start();
            String out = readAll(process);
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroy();
                return new SuResult(false, out + "（超时）");
            }
            return new SuResult(true, out);
        } catch (Exception e) {
            return new SuResult(false, "su 不可用：" + e.getMessage());
        }
    }

    private static String readAll(Process process) {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) sb.append(line).append("\n");
        } catch (Exception ignored) {}
        return sb.toString();
    }
}
