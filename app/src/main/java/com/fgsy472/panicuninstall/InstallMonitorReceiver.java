package com.fgsy472.panicuninstall;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

/**
 * 实时防护：监听新应用安装/更新，自动做风险检查。
 * 自动拦截开启时（1.6.0 默认），任意第三方新装/更新都发全屏 Intent
 * 通知拉起拦截页；关闭自动拦截后仅达阈值拦截，中风险发普通通知。
 * 白名单应用不拦截。处置始终由用户在拦截页选择，不擅自卸载任何应用。
 */
public class InstallMonitorReceiver extends BroadcastReceiver {
    private static final String CHANNEL_ID = "install_monitor";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getData() == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_PACKAGE_ADDED.equals(action)
                && !Intent.ACTION_PACKAGE_REPLACED.equals(action)) return;
        if (!Prefs.installMonitorEnabled(context)) return;
        Uri data = intent.getData();
        String pkg = data.getSchemeSpecificPart();
        if (pkg == null || pkg.equals(context.getPackageName())) return;
        boolean replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false);
        if (Intent.ACTION_PACKAGE_ADDED.equals(action) && replacing) return;

        Context app = context.getApplicationContext();
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                RiskScanner.RiskApp risk = RiskScanner.evaluatePackage(app, pkg);
                String kind = Intent.ACTION_PACKAGE_REPLACED.equals(action) ? "应用更新" : "新应用安装";
                LogStore.append(app, "实时防护", pkg,
                        kind + "：" + risk.label + "，风险分 " + risk.score
                                + "（" + risk.level() + "）"
                                + (risk.signals.isEmpty() ? "" : "；" + String.join("；", risk.signals)));
                if (!Interceptor.notifyFullScreenIntercept(app, risk, kind)
                        && risk.score >= 35) {
                    notifyRisk(app, risk, kind);
                }
            } catch (Exception ignored) {
            } finally {
                pending.finish();
            }
        }).start();
    }

    private void notifyRisk(Context ctx, RiskScanner.RiskApp risk, String kind) {
        try {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm == null) return;
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "安装实时防护", NotificationManager.IMPORTANCE_HIGH);
            nm.createNotificationChannel(channel);
            Intent open = new Intent(ctx, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(ctx, risk.pkg.hashCode(), open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            String text = risk.label + "（" + risk.pkg + "）风险分 " + risk.score
                    + "：" + String.join("；", risk.signals);
            Notification notification = new Notification.Builder(ctx, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentTitle(kind + "风险提醒：" + risk.level())
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(risk.pkg.hashCode(), notification);
        } catch (Exception ignored) {}
    }
}
