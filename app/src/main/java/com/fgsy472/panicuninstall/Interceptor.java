package com.fgsy472.panicuninstall;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 拦截触发判定（1.5.0）：借鉴游龙安全护盾「风险评估弹窗」思路——
 * 高风险应用被打开/新装时，先弹全屏拦截页让用户决定放行还是处置。
 * 本项目自有实现，未复制其代码。
 *
 * 前台拦截：无障碍窗口事件 → 后台评估风险（带缓存）→ 达阈值拉起拦截页。
 * 新装拦截：安装广播后台无法直接拉起 Activity，改用全屏 Intent 通知
 * （USE_FULL_SCREEN_INTENT，Android 后台启动的合规方式）。
 */
public final class Interceptor {
    private static final String CHANNEL_ID = "intercept_alert";
    private static final long EVAL_CACHE_MS = 10 * 60_000L;
    private static final Map<String, long[]> evalCache = new ConcurrentHashMap<>();

    private Interceptor() {}

    /** 是否应拦截：开关开、达阈值、非白名单、非信任、非本会话放行、不在冷却。 */
    public static boolean shouldIntercept(Context ctx, String pkg, int score) {
        if (pkg == null || pkg.equals(ctx.getPackageName())) return false;
        if (!Prefs.interceptEnabled(ctx)) return false;
        if (score < Prefs.interceptThreshold(ctx)) return false;
        if (Whitelist.isProtected(ctx, pkg)) return false;
        if (InterceptStore.isTrusted(ctx, pkg)) return false;
        if (InterceptStore.isSessionAllowed(pkg)) return false;
        return !InterceptStore.inCooldown(pkg);
    }

    /** 无障碍前台变化时调用：后台评估，达阈值拉起全屏拦截页。 */
    public static void maybeInterceptForeground(Context ctx, String pkg) {
        if (pkg == null || !Prefs.interceptEnabled(ctx)) return;
        if (InterceptStore.isTrusted(ctx, pkg)
                || InterceptStore.isSessionAllowed(pkg)
                || InterceptStore.inCooldown(pkg)) return;
        Context app = ctx.getApplicationContext();
        long now = System.currentTimeMillis();
        long[] cached = evalCache.get(pkg);
        if (cached != null && now - cached[1] < EVAL_CACHE_MS) {
            if (shouldIntercept(app, pkg, (int) cached[0])) {
                launch(app, pkg, "前台打开", (int) cached[0]);
            }
            return;
        }
        new Thread(() -> {
            try {
                if (Whitelist.isProtected(app, pkg)) return;
                RiskScanner.RiskApp risk = RiskScanner.evaluatePackage(app, pkg);
                evalCache.put(pkg, new long[]{risk.score, System.currentTimeMillis()});
                if (shouldIntercept(app, pkg, risk.score)) {
                    launch(app, pkg, "前台打开", risk.score);
                }
            } catch (Exception ignored) {}
        }).start();
    }

    /** 直接拉起拦截页（前台触发、安全扫描「拦截处置」）。 */
    public static void launch(Context ctx, String pkg, String source, int score) {
        InterceptStore.markIntercepted(pkg);
        Intent intent = new Intent(ctx, InterceptActivity.class);
        intent.putExtra(InterceptActivity.EXTRA_PKG, pkg);
        intent.putExtra(InterceptActivity.EXTRA_SOURCE, source);
        intent.putExtra(InterceptActivity.EXTRA_SCORE, score);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            ctx.startActivity(intent);
            LogStore.append(ctx, "拦截", pkg,
                    source + "触发拦截页，风险分 " + score
                            + "（阈值 " + Prefs.interceptThreshold(ctx) + "）");
        } catch (Exception e) {
            LogStore.append(ctx, "拦截", pkg, "拦截页拉起失败：" + e.getMessage());
        }
    }

    /**
     * 新装/更新达阈值时用全屏 Intent 通知拉起拦截页。
     * 返回 true 表示已发全屏拦截通知，调用方无需再发普通提醒。
     */
    public static boolean notifyFullScreenIntercept(Context ctx, RiskScanner.RiskApp risk,
                                                      String kind) {
        if (!shouldIntercept(ctx, risk.pkg, risk.score)) return false;
        try {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm == null) return false;
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "高风险拦截", NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("高风险应用安装/打开时全屏拦截提醒");
            nm.createNotificationChannel(channel);
            InterceptStore.markIntercepted(risk.pkg);
            Intent intent = new Intent(ctx, InterceptActivity.class);
            intent.putExtra(InterceptActivity.EXTRA_PKG, risk.pkg);
            intent.putExtra(InterceptActivity.EXTRA_SOURCE, kind);
            intent.putExtra(InterceptActivity.EXTRA_SCORE, risk.score);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent fullScreen = PendingIntent.getActivity(
                    ctx, risk.pkg.hashCode(), intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            String text = risk.label + "（" + risk.pkg + "）风险分 " + risk.score
                    + "，已被拦截，点此决定放行或处置";
            Notification notification = new Notification.Builder(ctx, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentTitle("高风险应用已被拦截：" + risk.label)
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setFullScreenIntent(fullScreen, true)
                    .setContentIntent(fullScreen)
                    .setAutoCancel(true)
                    .build();
            nm.notify(("intercept_" + risk.pkg).hashCode(), notification);
            LogStore.append(ctx, "拦截", risk.pkg,
                    kind + "达阈值，已发全屏拦截通知，风险分 " + risk.score);
            return true;
        } catch (Exception e) {
            LogStore.append(ctx, "拦截", risk.pkg, "全屏拦截通知失败：" + e.getMessage());
            return false;
        }
    }
}
