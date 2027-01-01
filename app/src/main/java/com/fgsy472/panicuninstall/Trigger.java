package com.fgsy472.panicuninstall;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.widget.Toast;

/** 触发入口：音量键 / 摇一摇 / 模拟触发统一走这里。 */
public final class Trigger {
    private static volatile long lastTriggerAt = 0;

    private Trigger() {}

    public static void fire(Context ctx, String triggerName) {
        Context app = ctx.getApplicationContext();
        long now = System.currentTimeMillis();
        if (now - lastTriggerAt < 3000) return; // 全局 3 秒冷却，防重复触发
        lastTriggerAt = now;

        if (!Prefs.masterEnabled(app)) {
            LogStore.append(app, triggerName, Prefs.foregroundPkg(app), "总开关关闭，已忽略");
            return;
        }

        String pkg = Prefs.foregroundPkg(app);
        String reason = Whitelist.protectedReason(app, pkg);
        vibrate(app);
        if (reason != null) {
            LogStore.append(app, triggerName, pkg, "白名单拦截：" + reason);
            toast(app, "紧急卸载：" + reason + "，未卸载");
            return;
        }

        if (Prefs.confirmEnabled(app)) {
            Intent intent = new Intent(app, ConfirmActivity.class);
            intent.putExtra(ConfirmActivity.EXTRA_PKG, pkg);
            intent.putExtra(ConfirmActivity.EXTRA_TRIGGER, triggerName);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(intent);
            LogStore.append(app, triggerName, pkg, "已弹出倒计时确认");
        } else {
            toast(app, "紧急卸载：" + Whitelist.appLabel(app, pkg));
            Uninstaller.uninstall(app, pkg, triggerName, (result, detail) ->
                    toast(app, resultText(result, pkg)));
        }
    }

    private static void vibrate(Context ctx) {
        try {
            Vibrator vibrator = ctx.getSystemService(Vibrator.class);
            if (vibrator != null) {
                vibrator.vibrate(VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (Exception ignored) {}
    }

    static String resultText(int result, String pkg) {
        switch (result) {
            case Uninstaller.RESULT_UNINSTALLED:
                return "已卸载 " + pkg;
            case Uninstaller.RESULT_FROZEN:
                return "卸载失败，已冻结 " + pkg + "（可在主界面解冻）";
            case Uninstaller.RESULT_SYSTEM_DIALOG:
                return "请在系统弹窗/设置中完成处置（设备管理员需先取消激活）";
            default:
                return "处置失败，详见主界面日志";
        }
    }

    static void toast(Context ctx, String text) {
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(ctx, text, Toast.LENGTH_LONG).show());
    }
}
