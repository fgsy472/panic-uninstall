package com.fgsy472.panicuninstall;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Telephony;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 白名单：以下应用永不自动拦截、永不卸载、永不冻结。
 * 自身、系统应用、桌面启动器、设置、SystemUI、默认电话/短信等关键应用，
 * 以及用户在白名单管理页/拦截页手动加入的第三方应用（1.6.0）。
 */
public final class Whitelist {
    private static final Set<String> HARDCODED = new HashSet<>();
    static {
        HARDCODED.add("com.android.systemui");
        HARDCODED.add("com.android.settings");
        HARDCODED.add("com.android.phone");
        HARDCODED.add("com.android.server.telecom");
        HARDCODED.add("com.android.dialer");
        HARDCODED.add("com.google.android.dialer");
        HARDCODED.add("com.android.mms");
        HARDCODED.add("com.android.messaging");
        HARDCODED.add("com.google.android.apps.messaging");
        HARDCODED.add("com.android.packageinstaller");
        HARDCODED.add("com.google.android.packageinstaller");
        HARDCODED.add("com.android.permissioncontroller");
        HARDCODED.add("com.google.android.permissioncontroller");
    }

    private Whitelist() {}

    /** 返回保护原因；返回 null 表示不在白名单、可卸载。 */
    public static String protectedReason(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return "未记录到前台应用";
        if (pkg.equals(ctx.getPackageName())) return "这是本应用自身";
        if (InterceptStore.isWhitelisted(ctx, pkg)) return "用户白名单";
        if (HARDCODED.contains(pkg)) return "关键系统应用（白名单）";

        PackageManager pm = ctx.getPackageManager();
        try {
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            if ((info.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    || (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) {
                return "系统应用（白名单）";
            }
        } catch (PackageManager.NameNotFoundException e) {
            return "应用不存在或已卸载";
        }

        if (isLauncher(ctx, pkg)) return "桌面启动器（白名单）";

        String smsPkg = Telephony.Sms.getDefaultSmsPackage(ctx);
        if (pkg.equals(smsPkg)) return "默认短信应用（白名单）";

        return null;
    }

    public static boolean isProtected(Context ctx, String pkg) {
        return protectedReason(ctx, pkg) != null;
    }

    /** 是否第三方应用：非系统应用、非预装更新应用，且确实存在。 */
    public static boolean isThirdParty(Context ctx, String pkg) {
        if (pkg == null || pkg.equals(ctx.getPackageName())) return false;
        try {
            ApplicationInfo info = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            return (info.flags & ApplicationInfo.FLAG_SYSTEM) == 0
                    && (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static boolean isLauncher(Context ctx, String pkg) {
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_HOME);
            List<ResolveInfo> list = ctx.getPackageManager()
                    .queryIntentActivities(intent, PackageManager.MATCH_ALL);
            for (ResolveInfo ri : list) {
                if (ri.activityInfo != null && pkg.equals(ri.activityInfo.packageName)) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    public static String appLabel(Context ctx, String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            return label != null ? label.toString() : pkg;
        } catch (Exception e) {
            return pkg;
        }
    }
}
