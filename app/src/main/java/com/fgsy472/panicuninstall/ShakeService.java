package com.fgsy472.panicuninstall;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.IBinder;

/**
 * 摇一摇检测前台服务：加速度合量超过阈值触发，3 秒冷却防误触。
 * 常驻通知说明服务正在运行，可在主界面关闭。
 */
public class ShakeService extends Service implements SensorEventListener {
    private static final String CHANNEL_ID = "shake_channel";
    private static final int NOTIFICATION_ID = 1001;
    /** 合加速度阈值（m/s²，含重力约 9.8）：约 25 相当于明显摇晃。 */
    private static final float THRESHOLD = 25f;
    private static final long COOLDOWN_MS = 3000;

    public static volatile boolean running = false;

    private SensorManager sensorManager;
    private long lastShakeAt = 0;

    public static void start(Context ctx) {
        Intent intent = new Intent(ctx, ShakeService.class);
        ctx.startForegroundService(intent);
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, ShakeService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification());
        sensorManager = getSystemService(SensorManager.class);
        if (sensorManager != null) {
            Sensor accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (accel != null) {
                sensorManager.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME);
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (sensorManager != null) sensorManager.unregisterListener(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        float x = event.values[0], y = event.values[1], z = event.values[2];
        float magnitude = (float) Math.sqrt(x * x + y * y + z * z);
        long now = System.currentTimeMillis();
        if (magnitude > THRESHOLD && now - lastShakeAt > COOLDOWN_MS) {
            lastShakeAt = now;
            if (Prefs.masterEnabled(this) && Prefs.shakeEnabled(this)) {
                Trigger.fire(this, "摇一摇");
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "摇一摇触发", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("紧急卸载摇一摇检测运行中");
            nm.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("紧急卸载：摇一摇已开启")
                .setContentText("摇一摇手机将触发卸载当前前台应用，点此管理")
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
