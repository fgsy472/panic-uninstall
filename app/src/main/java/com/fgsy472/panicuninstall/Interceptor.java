package com.fgsy472.panicuninstall;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 拦截触发判定（借鉴游龙安全护盾「风险评估弹窗」思路，本项目自有实现）：
 *
 * 1.6.0 起默认「自动拦截所有第三方应用」：除安全护盾自身、用户白名单、
 * 本会话已放行、系统关键应用（桌面/设置/SystemUI/电话短信/包安装器等）外，
 * 任意第三方应用到前台或新装/更新，即弹全屏拦截页让用户选择放行或处置，
 * 不再只看风险分。关闭自动拦截后恢复为仅风险分达阈值时拦截；
 * 关闭拦截页面总开关则完全不拦截。
 *
 * 前台拦截：无障碍窗口事件 → 后台评估风险（带缓存）→ 拉起拦截页。
 * 新装拦截：安装广播后台无法直接拉起 Activity，改用全屏 Intent 通知
 * （USE_FULL_SCREEN_INTENT，Android 后台启动的合规方式）。
 * 防死循环：拦截/确认页属自身包名不触发；本次放行后本会话不再拦截；
 * 加入白名单后永久放行；关闭拦截页后同包 5 分钟冷却不重复弹。
 */
public final class Interceptor {
    private static final String CHANNEL_ID = "intercept_alert";
    private static final long EVAL_CACHE_MS = 10 * 60_000L;
    private static final Map<String, long[]> evalCache = new ConcurrentHashMap<>();

    private Interceptor() {}

    /**
     * 是否应拦截：拦截开关开、非自身、非白名单（含用户白名单与系统关键应用）、
     * 非本会话放行、不在冷却；自动拦截开时任意第三方应用都拦截，
     * 关时仅风险分达阈值拦截。默认输入法不拦截（打字时弹键盘不算打开应用，
     * 否则每次输入都会被拦；想处置输入法可走安全扫描/摇一摇）。
     */
    public static boolean shouldIntercept(Context ctx, String pkg, int score) {
        if (pkg == null || pkg.equals(ctx.getPackageName())) return false;
        if (!Prefs.interceptEnabled(ctx)) return false;
        if (Whitelist.isProtected(ctx, pkg)) return false;
        if (InterceptStore.isSessionAllowed(pkg)) return false;
        if (InterceptStore.inCooldown(pkg)) return false;
        if (isDefaultInputMethod(ctx, pkg)) return false;
        if (Prefs.autoInterceptEnabled(ctx)) {
            return Whitelist.isThirdParty(ctx, pkg);
        }
        return score >= Prefs.interceptThreshold(ctx);
    }

    private static boolean isDefaultInputMethod(Context ctx, String pkg) {
        try {
            String ime = Settings.Secure.getString(
                    ctx.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            if (ime == null) return false;
            ComponentName cn = ComponentName.unflattenFromString(ime);
            return cn != null && pkg.equals(cn.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    /** 无障碍前台变化时调用：后台评估后按自动拦截/阈值规则拉起拦截页。 */
    public static void maybeInterceptForeground(Context ctx, String pkg) {
        if (pkg == null || !Prefs.interceptEnabled(ctx)) return;
        if (Whitelist.isProtected(ctx, pkg)
                || InterceptStore.isSessionAllowed(pkg)
                || InterceptStore.inCooldown(pkg)
                || isDefaultInputMethod(ctx, pkg)) return;
        // 自动拦截模式下系统应用直接跳过，连评估都不做
        if (Prefs.autoInterceptEnabled(ctx) && !Whitelist.isThirdParty(ctx, pkg)) return;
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
                            + (Prefs.autoInterceptEnabled(ctx)
                                    ? "（自动拦截第三方应用）"
                                    : "（阈值 " + Prefs.interceptThreshold(ctx) + "）"));
        } catch (Exception e) {
            LogStore.append(ctx, "拦截", pkg, "拦截页拉起失败：" + e.getMessage());
        }
    }

    /**
     * 新装/更新第三方应用（自动拦截开时不论风险分，关时达阈值）
     * 用全屏 Intent 通知拉起拦截页。
     * 返回 true 表示已发全屏拦截通知，调用方无需再发普通提醒。
     */
    public static boolean notifyFullScreenIntercept(Context ctx, RiskScanner.RiskApp risk,
                                                      String kind) {
        if (!shouldIntercept(ctx, risk.pkg, risk.score)) return false;
        try {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm == null) return false;
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "应用拦截", NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("第三方应用安装/打开时全屏拦截提醒");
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
            boolean high = risk.score >= Prefs.interceptThreshold(ctx);
            String title = (high ? "高风险应用已被拦截：" : "第三方应用已被拦截：") + risk.label;
            String text = risk.label + "（" + risk.pkg + "）风险分 " + risk.score
                    + "，已被拦截，点此决定放行或处置";
            Notification notification = new Notification.Builder(ctx, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setFullScreenIntent(fullScreen, true)
                    .setContentIntent(fullScreen)
                    .setAutoCancel(true)
                    .build();
            nm.notify(("intercept_" + risk.pkg).hashCode(), notification);
            LogStore.append(ctx, "拦截", risk.pkg,
                    kind + "已发全屏拦截通知，风险分 " + risk.score
                            + (Prefs.autoInterceptEnabled(ctx) ? "（自动拦截）" : "（达阈值）"));
            return true;
        } catch (Exception e) {
            LogStore.append(ctx, "拦截", risk.pkg, "全屏拦截通知失败：" + e.getMessage());
            return false;
        }
    }
}
