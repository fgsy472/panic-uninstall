package com.fgsy472.panicuninstall;

import android.content.Context;
import android.content.SharedPreferences;

/** 设置存储：开关状态与最近前台应用。 */
public final class Prefs {
    private static final String NAME = "panic_prefs";
    public static final String KEY_MASTER = "master_enabled";
    public static final String KEY_SHAKE = "shake_enabled";
    public static final String KEY_CONFIRM = "confirm_enabled";
    public static final String KEY_FOREGROUND_PKG = "foreground_pkg";
    public static final String KEY_FOREGROUND_TIME = "foreground_time";
    public static final String KEY_ROOT_STATE = "root_state"; // unknown/yes/no
    public static final String KEY_SELF_PROTECT = "self_protect_enabled";
    public static final String KEY_LIQUID_GLASS = "liquid_glass_enabled";
    public static final String KEY_INSTALL_MONITOR = "install_monitor_enabled";
    public static final String KEY_LAST_SCAN = "last_scan_summary";
    public static final String KEY_INTERCEPT = "intercept_enabled";
    public static final String KEY_INTERCEPT_THRESHOLD = "intercept_threshold";
    public static final String KEY_AUTO_INTERCEPT = "auto_intercept_enabled";

    private Prefs() {}

    public static SharedPreferences get(Context ctx) {
        return ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static boolean masterEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_MASTER, true);
    }

    public static boolean shakeEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_SHAKE, false);
    }

    public static boolean confirmEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_CONFIRM, true);
    }

    public static boolean selfProtectEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_SELF_PROTECT, true);
    }

    /** 液态玻璃 UI 默认开启，让用户升级后一眼看到新效果；可自由切换并持久化。 */
    public static boolean liquidGlassEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_LIQUID_GLASS, true);
    }


    /** 实时防护：新应用安装/更新自动风险检查，默认开启。 */
    public static boolean installMonitorEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_INSTALL_MONITOR, true);
    }

    /** 拦截页面：前台/新装第三方应用全屏拦截，默认开启。 */
    public static boolean interceptEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_INTERCEPT, true);
    }

    /**
     * 自动拦截所有第三方应用（1.6.0，默认开启）：除安全护盾自身、用户白名单、
     * 本会话放行与系统关键应用外，任意第三方应用到前台/新装即弹拦截页。
     * 关闭后恢复为仅风险分达阈值时拦截。
     */
    public static boolean autoInterceptEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_AUTO_INTERCEPT, true);
    }

    /** 高风险阈值：40/60/80，默认 60（自动拦截关闭时的拦截线，也是高风险判定线）。 */
    public static int interceptThreshold(Context ctx) {
        int value = get(ctx).getInt(KEY_INTERCEPT_THRESHOLD, 60);
        return (value == 40 || value == 80) ? value : 60;
    }

    public static void setForeground(Context ctx, String pkg) {
        get(ctx).edit()
                .putString(KEY_FOREGROUND_PKG, pkg)
                .putLong(KEY_FOREGROUND_TIME, System.currentTimeMillis())
                .apply();
    }

    public static String foregroundPkg(Context ctx) {
        return get(ctx).getString(KEY_FOREGROUND_PKG, null);
    }
}
