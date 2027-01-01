package com.fgsy472.panicuninstall;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * 无障碍服务：
 * - 监听窗口变化记录前台应用（排除自身与白名单类应用，避免覆盖目标）
 * - 前台应用风险达阈值时拉起全屏拦截页（1.5.0）
 * - flagRequestFilterKeyEvents 拦截音量下键：1.5 秒内连按 3 次触发
 * - 心跳：静态实例 + 最近心跳时间戳，供自保巡检判断服务是否真活着
 *   （设置里显示已开启、但服务实际已死是无障碍“经常没有”的常见形态）
 */
public class PanicAccessibilityService extends AccessibilityService {
    private static final long WINDOW_MS = 1500;
    private static final long HEARTBEAT_MS = 5_000;
    private static volatile PanicAccessibilityService instance;
    private static volatile long lastHeartbeatAt = 0;
    private static volatile long connectedAt = 0;

    private final long[] pressTimes = new long[3];
    private int pressCount = 0;
    private final Handler heartbeatHandler = new Handler(Looper.getMainLooper());
    private final Runnable heartbeatRunnable = new Runnable() {
        @Override public void run() {
            lastHeartbeatAt = System.currentTimeMillis();
            heartbeatHandler.postDelayed(this, HEARTBEAT_MS);
        }
    };

    /** 服务实例是否真活着：实例存在且心跳新鲜（15 秒内）。 */
    public static boolean isAlive() {
        return instance != null
                && System.currentTimeMillis() - lastHeartbeatAt < 15_000;
    }

    public static long lastHeartbeatAt() {
        return lastHeartbeatAt;
    }

    public static long connectedAt() {
        return connectedAt;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        lastHeartbeatAt = System.currentTimeMillis();
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkgCs = event.getPackageName();
        if (pkgCs == null) return;
        String pkg = pkgCs.toString();
        if (pkg.equals(getPackageName())) return;
        if (Whitelist.isProtected(this, pkg)) return;
        Prefs.setForeground(this, pkg);
        Interceptor.maybeInterceptForeground(this, pkg);
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        lastHeartbeatAt = System.currentTimeMillis();
        if (event.getKeyCode() != KeyEvent.KEYCODE_VOLUME_DOWN
                || event.getAction() != KeyEvent.ACTION_DOWN
                || event.getRepeatCount() > 0) {
            return false;
        }
        if (!Prefs.masterEnabled(this) || !Prefs.volumeEnabled(this)) return false;
        long now = System.currentTimeMillis();
        if (pressCount > 0 && now - pressTimes[0] > WINDOW_MS) {
            pressCount = 0;
        }
        if (pressCount < 3) {
            pressTimes[pressCount++] = now;
        }
        if (pressCount >= 3 && pressTimes[2] - pressTimes[0] <= WINDOW_MS) {
            pressCount = 0;
            Trigger.fire(this, "音量下键x3");
            return true;
        }
        return false;
    }

    @Override
    public void onInterrupt() {
        lastHeartbeatAt = System.currentTimeMillis();
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        connectedAt = System.currentTimeMillis();
        lastHeartbeatAt = connectedAt;
        heartbeatHandler.removeCallbacks(heartbeatRunnable);
        heartbeatHandler.post(heartbeatRunnable);
        LogStore.append(this, "自保", getPackageName(), "无障碍服务已连接（心跳启动）");
    }

    @Override
    public boolean onUnbind(Intent intent) {
        if (instance == this) instance = null;
        heartbeatHandler.removeCallbacks(heartbeatRunnable);
        LogStore.append(this, "自保", getPackageName(), "无障碍服务被解绑（onUnbind）");
        SelfProtectService.inspectNow(this);
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        heartbeatHandler.removeCallbacks(heartbeatRunnable);
        LogStore.append(this, "自保", getPackageName(), "无障碍服务已销毁（onDestroy）");
        SelfProtectService.inspectNow(this);
        super.onDestroy();
    }
}
