package com.fgsy472.panicuninstall;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;

/**
 * 无障碍服务：
 * - 监听窗口变化记录前台应用（自身除外）
 * - 第三方应用到前台时自动拉起全屏拦截页（1.6.0；白名单/放行/系统关键应用除外）
 * - 心跳：静态实例 + 最近心跳时间戳，供自保巡检判断服务是否真活着
 *   （设置里显示已开启、但服务实际已死是无障碍“经常没有”的常见形态）
 */
public class PanicAccessibilityService extends AccessibilityService {
    private static final long HEARTBEAT_MS = 5_000;
    private static volatile PanicAccessibilityService instance;
    private static volatile long lastHeartbeatAt = 0;
    private static volatile long connectedAt = 0;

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
        // 前台记录始终更新（含系统/白名单应用），避免摇一摇误伤上一个应用；
        // 拦截判定内部会排除系统关键应用与用户白名单。
        Prefs.setForeground(this, pkg);
        Interceptor.maybeInterceptForeground(this, pkg);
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
