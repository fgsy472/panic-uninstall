package com.fgsy472.panicuninstall;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * 自保巡检前台服务（1.5.0 强化）：每 10 秒双状态巡检无障碍
 * （设置已开启 + 服务心跳），任一环掉线走恢复链：
 * WRITE_SECURE_SETTINGS → Shizuku shell → su shell → 通知提醒。
 * 恢复尝试节流 60 秒，避免反复写设置；通知节流 10 分钟。
 * 注意：应用被 shell 冻结（disable/suspend）后进程无法运行，
 * 本服务也无法自救，需用户手动解冻。
 */
public class SelfProtectService extends Service {
    private static final String CHANNEL_ID = "self_protect_channel";
    private static final String ALERT_CHANNEL_ID = "self_protect_alert";
    private static final int NOTIFICATION_ID = 1002;
    private static final int ALERT_ID = 1003;
    private static final long INTERVAL_MS = 10_000;
    private static final long RECOVERY_THROTTLE_MS = 60_000;
    private static final long ALERT_THROTTLE_MS = 10 * 60_000;

    public static volatile boolean running = false;
    private static volatile SelfProtectService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private long lastAlertAt = 0;
    private long lastRecoveryAt = 0;
    private boolean lastKnownHealthy = true;
    private volatile boolean inspecting = false;

    private final Runnable inspectRunnable = new Runnable() {
        @Override public void run() {
            inspect();
            handler.postDelayed(this, INTERVAL_MS);
        }
    };

    public static void start(Context ctx) {
        ctx.startForegroundService(new Intent(ctx, SelfProtectService.class));
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, SelfProtectService.class));
    }

    /** 无障碍 onUnbind/onDestroy 时立即巡检一次（服务未运行时按开关尝试拉起）。 */
    public static void inspectNow(Context ctx) {
        SelfProtectService svc = instance;
        if (svc != null) {
            svc.handler.post(() -> svc.inspect(true));
        } else if (Prefs.selfProtectEnabled(ctx)) {
            try {
                start(ctx);
            } catch (Exception ignored) {
                // 后台启动前台服务可能被系统限制，等待用户打开应用或开机恢复
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        running = true;
        createChannels();
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        lastKnownHealthy = SelfProtect.isAccessibilityHealthy(this);
        handler.post(inspectRunnable);
        LogStore.append(this, "自保", getPackageName(), "自保巡检服务已启动");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(inspectRunnable);
        running = false;
        if (instance == this) instance = null;
        LogStore.append(this, "自保", getPackageName(), "自保巡检服务已停止");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void inspect() {
        inspect(false);
    }

    /** 巡检在后台线程跑恢复链（shell 执行阻塞），force 时绕过节流。 */
    private void inspect(boolean force) {
        if (!Prefs.selfProtectEnabled(this) || inspecting) return;
        if (SelfProtect.isAccessibilityHealthy(this)) {
            if (!lastKnownHealthy) {
                LogStore.append(this, "自保", getPackageName(),
                        "无障碍已恢复正常（" + SelfProtect.accessibilityStatusText(this) + "）");
            }
            lastKnownHealthy = true;
            return;
        }
        long now = System.currentTimeMillis();
        if (!force && now - lastRecoveryAt < RECOVERY_THROTTLE_MS) return;
        lastRecoveryAt = now;
        inspecting = true;
        new Thread(() -> {
            try {
                SelfProtect.RecoveryResult result =
                        SelfProtect.recoverAccessibilityChain(this, "自保巡检");
                if (result.recovered) {
                    lastKnownHealthy = SelfProtect.isAccessibilityHealthy(this);
                    LogStore.append(this, "自保", getPackageName(),
                            "巡检恢复结果：" + result.detail);
                } else {
                    lastKnownHealthy = false;
                    long t = System.currentTimeMillis();
                    if (t - lastAlertAt > ALERT_THROTTLE_MS) {
                        lastAlertAt = t;
                        notifyAccessibilityDropped();
                    }
                }
            } finally {
                inspecting = false;
            }
        }).start();
    }

    private void notifyAccessibilityDropped() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notification = new Notification.Builder(this, ALERT_CHANNEL_ID)
                .setContentTitle("紧急卸载：无障碍服务已掉线")
                .setContentText("恢复链（设置权限/Shizuku/su）均失败，点此打开应用一键修复或手动开启")
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        nm.notify(ALERT_ID, notification);
    }

    private void createChannels() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "自保巡检", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("紧急卸载自保巡检运行中");
            nm.createNotificationChannel(channel);
        }
        if (nm.getNotificationChannel(ALERT_CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(
                    ALERT_CHANNEL_ID, "自保提醒", NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("无障碍掉线等自保异常提醒");
            nm.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("紧急卸载：自保巡检运行中")
                .setContentText("每 10 秒双状态巡检无障碍，掉线自动恢复或提醒，点此管理")
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
