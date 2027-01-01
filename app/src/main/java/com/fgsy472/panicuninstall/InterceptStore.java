package com.fgsy472.panicuninstall;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 拦截页面状态（借鉴游龙安全护盾风险评估弹窗的交互思路，自有实现）：
 * - 用户白名单（1.6.0，原「信任列表」合并至此，存储键不变、旧数据自动兼容）：
 *   持久化，加入后永不自动拦截、永不被卸载/冻结，可在白名单管理页增删
 * - 本会话放行：仅进程存活期间有效
 * - 冷却：同一包 5 分钟内不重复拦截
 * - 最近拦截记录：持久化最近 10 条，主界面展示
 */
public final class InterceptStore {
    // 存储键沿用 1.5.0 信任列表的键名，升级后旧信任数据直接成为白名单
    private static final String KEY_WHITELIST = "intercept_trusted_packages";
    private static final String KEY_RECENT = "intercept_recent_records";
    public static final long COOLDOWN_MS = 5 * 60_000L;

    private static final Set<String> sessionAllowed = ConcurrentHashMap.newKeySet();
    private static final Map<String, Long> lastInterceptAt = new ConcurrentHashMap<>();

    private InterceptStore() {}

    public static synchronized List<String> whitelist(Context ctx) {
        return readList(ctx, KEY_WHITELIST);
    }

    public static synchronized boolean isWhitelisted(Context ctx, String pkg) {
        return pkg != null && whitelist(ctx).contains(pkg);
    }

    public static synchronized void addWhitelisted(Context ctx, String pkg) {
        if (pkg == null) return;
        List<String> list = whitelist(ctx);
        if (!list.contains(pkg)) {
            list.add(pkg);
            saveList(ctx, KEY_WHITELIST, list);
        }
        sessionAllowed.add(pkg);
    }

    public static synchronized void removeWhitelisted(Context ctx, String pkg) {
        List<String> list = whitelist(ctx);
        if (list.remove(pkg)) {
            saveList(ctx, KEY_WHITELIST, list);
        }
        // 移出白名单后本会话放行也一并取消，下次打开该应用会重新拦截
        sessionAllowed.remove(pkg);
        lastInterceptAt.remove(pkg);
    }

    public static synchronized void clearWhitelist(Context ctx) {
        saveList(ctx, KEY_WHITELIST, new ArrayList<>());
    }

    public static void allowSession(String pkg) {
        if (pkg != null) sessionAllowed.add(pkg);
    }

    public static boolean isSessionAllowed(String pkg) {
        return pkg != null && sessionAllowed.contains(pkg);
    }

    /** 是否处于 5 分钟冷却内（刚拦截过同一包）。 */
    public static boolean inCooldown(String pkg) {
        Long at = lastInterceptAt.get(pkg);
        return at != null && System.currentTimeMillis() - at < COOLDOWN_MS;
    }

    public static void markIntercepted(String pkg) {
        if (pkg != null) lastInterceptAt.put(pkg, System.currentTimeMillis());
    }

    /** 记录一条拦截事件（时间、包名、风险分、来源/选择），只保留最近 10 条。 */
    public static synchronized void addRecord(Context ctx, String pkg, int score, String action) {
        String time = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
        String record = time + " | " + pkg + " | 风险分 " + score + " | " + action;
        List<String> list = readList(ctx, KEY_RECENT);
        list.add(0, record);
        while (list.size() > 10) list.remove(list.size() - 1);
        saveList(ctx, KEY_RECENT, list);
    }

    public static synchronized List<String> recentRecords(Context ctx) {
        return readList(ctx, KEY_RECENT);
    }

    private static List<String> readList(Context ctx, String key) {
        List<String> result = new ArrayList<>();
        String raw = Prefs.get(ctx).getString(key, "");
        if (raw == null || raw.isEmpty()) return result;
        for (String item : raw.split("\n")) {
            item = item.trim();
            if (!item.isEmpty() && !result.contains(item)) result.add(item);
        }
        return result;
    }

    private static void saveList(Context ctx, String key, List<String> list) {
        Prefs.get(ctx).edit().putString(key, String.join("\n", list)).apply();
    }

    static Set<String> sessionAllowedSnapshot() {
        return new HashSet<>(sessionAllowed);
    }
}
