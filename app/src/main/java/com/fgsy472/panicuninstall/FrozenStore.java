package com.fgsy472.panicuninstall;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/** 已冻结应用列表：保存在 SharedPreferences，主界面可查看并解冻。 */
public final class FrozenStore {
    private static final String KEY_FROZEN = "frozen_packages";

    private FrozenStore() {}

    public static synchronized List<String> list(Context ctx) {
        List<String> result = new ArrayList<>();
        String raw = Prefs.get(ctx).getString(KEY_FROZEN, "");
        if (raw == null || raw.isEmpty()) return result;
        for (String pkg : raw.split("\n")) {
            pkg = pkg.trim();
            if (!pkg.isEmpty() && !result.contains(pkg)) result.add(pkg);
        }
        return result;
    }

    public static synchronized void add(Context ctx, String pkg) {
        List<String> list = list(ctx);
        if (!list.contains(pkg)) {
            list.add(pkg);
            save(ctx, list);
        }
    }

    public static synchronized void remove(Context ctx, String pkg) {
        List<String> list = list(ctx);
        if (list.remove(pkg)) save(ctx, list);
    }

    private static void save(Context ctx, List<String> list) {
        SharedPreferences.Editor editor = Prefs.get(ctx).edit();
        editor.putString(KEY_FROZEN, String.join("\n", list));
        editor.apply();
    }
}
