package com.fgsy472.panicuninstall;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 病毒防护风险扫描（1.4.0，参考游龙安全护盾的扫描/黑名单/风险评估思路，
 * 本项目自有实现，未复制其代码与特征库）。
 *
 * 对已安装第三方应用按可查的风险信号评分：设备管理员激活、无障碍服务、
 * 悬浮窗、安装未知应用、隐藏图标、危险权限组合、侧载来源、近期安装等。
 * 评分只是启发式提示，不等于判定病毒；处置仍走白名单+人工确认流程。
 */
public final class RiskScanner {

    public static final class RiskApp {
        public final String pkg;
        public final String label;
        public final int score;
        public final List<String> signals;
        public final List<String> permissions;

        RiskApp(String pkg, String label, int score,
                List<String> signals, List<String> permissions) {
            this.pkg = pkg;
            this.label = label;
            this.score = score;
            this.signals = signals;
            this.permissions = permissions;
        }

        public String level() {
            if (score >= 60) return "高风险";
            if (score >= 35) return "中风险";
            if (score >= 15) return "低风险";
            return "正常";
        }
    }

    public static final class ScanResult {
        public int scanned;
        public int high;
        public int medium;
        public int low;
        public final List<RiskApp> risks = new ArrayList<>();
    }

    private static final String[] DANGEROUS_PERMS = {
            "android.permission.READ_SMS",
            "android.permission.SEND_SMS",
            "android.permission.RECEIVE_SMS",
            "android.permission.READ_CALL_LOG",
            "android.permission.READ_CONTACTS",
            "android.permission.RECORD_AUDIO",
            "android.permission.CAMERA",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.READ_PHONE_STATE",
            "android.permission.CALL_PHONE",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.MANAGE_EXTERNAL_STORAGE",
    };

    private RiskScanner() {}

    /** 全量扫描第三方应用（耗时，须在后台线程调用）。 */
    public static ScanResult scanAll(Context ctx) {
        Context app = ctx.getApplicationContext();
        PackageManager pm = app.getPackageManager();
        ScanResult result = new ScanResult();
        List<PackageInfo> packages;
        try {
            packages = pm.getInstalledPackages(
                    PackageManager.GET_PERMISSIONS | PackageManager.GET_SERVICES);
        } catch (Exception e) {
            return result;
        }
        for (PackageInfo pi : packages) {
            if (pi.applicationInfo == null) continue;
            int flags = pi.applicationInfo.flags;
            if ((flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    || (flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) continue;
            if (app.getPackageName().equals(pi.packageName)) continue;
            result.scanned++;
            RiskApp risk = evaluate(app, pi);
            if (risk.score >= 60) result.high++;
            else if (risk.score >= 35) result.medium++;
            else if (risk.score >= 15) result.low++;
            if (risk.score >= 15) result.risks.add(risk);
        }
        Collections.sort(result.risks, (a, b) -> Integer.compare(b.score, a.score));
        return result;
    }

    /** 评估单个应用（新安装实时检查也用它）。 */
    public static RiskApp evaluatePackage(Context ctx, String pkg) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(pkg,
                    PackageManager.GET_PERMISSIONS | PackageManager.GET_SERVICES);
            return evaluate(ctx.getApplicationContext(), pi);
        } catch (Exception e) {
            return new RiskApp(pkg, pkg, 0, new ArrayList<>(), new ArrayList<>());
        }
    }

    private static RiskApp evaluate(Context ctx, PackageInfo pi) {
        PackageManager pm = ctx.getPackageManager();
        String pkg = pi.packageName;
        ApplicationInfo ai = pi.applicationInfo;
        String label = Whitelist.appLabel(ctx, pkg);
        List<String> signals = new ArrayList<>();
        List<String> permissions = new ArrayList<>();
        int score = 0;

        Set<String> requested = new HashSet<>();
        if (pi.requestedPermissions != null) {
            Collections.addAll(requested, pi.requestedPermissions);
            Collections.addAll(permissions, pi.requestedPermissions);
        }

        // 设备管理员已激活：典型防卸载信号
        if (Uninstaller.hasActiveDeviceAdmin(ctx, pkg)) {
            score += 35;
            signals.add("已激活设备管理员（可阻止卸载） +35");
        }

        // 无障碍服务：声明即高危能力，已启用更甚
        boolean declaresA11y = false;
        if (pi.services != null) {
            for (ServiceInfo si : pi.services) {
                if ("android.permission.BIND_ACCESSIBILITY_SERVICE".equals(si.permission)) {
                    declaresA11y = true;
                    break;
                }
            }
        }
        if (declaresA11y) {
            score += 25;
            signals.add("声明无障碍服务（可监控/操控界面） +25");
            if (isAccessibilityEnabledFor(ctx, pkg)) {
                score += 15;
                signals.add("无障碍服务当前已启用 +15");
            }
        }

        // 悬浮窗
        if (requested.contains("android.permission.SYSTEM_ALERT_WINDOW")) {
            score += 12;
            signals.add("申请悬浮窗权限 +12");
            if (appOpAllowed(ctx, AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, ai.uid, pkg)) {
                score += 10;
                signals.add("悬浮窗权限已授予 +10");
            }
        }

        // 安装未知应用
        if (requested.contains("android.permission.REQUEST_INSTALL_PACKAGES")) {
            score += 12;
            signals.add("申请安装未知应用权限 +12");
            if (appOpAllowed(ctx, "android:request_install_packages", ai.uid, pkg)) {
                score += 10;
                signals.add("安装未知应用权限已授予 +10");
            }
        }

        // 隐藏图标：无启动入口
        Intent launch = pm.getLaunchIntentForPackage(pkg);
        if (launch == null) {
            score += 20;
            signals.add("无桌面启动入口（可能隐藏图标） +20");
        }

        // 危险权限组合
        int dangerous = 0;
        for (String perm : DANGEROUS_PERMS) {
            if (requested.contains(perm)) dangerous++;
        }
        if (dangerous > 0) {
            int add = Math.min(dangerous * 4, 20);
            score += add;
            signals.add("申请 " + dangerous + " 项危险权限（短信/通话/录音/定位等） +" + add);
        }

        if (requested.contains("android.permission.QUERY_ALL_PACKAGES")) {
            score += 6;
            signals.add("申请读取全部应用列表 +6");
        }
        if (requested.contains("android.permission.RECEIVE_BOOT_COMPLETED")) {
            score += 4;
            signals.add("开机自启 +4");
        }
        if ((ai.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            score += 10;
            signals.add("可调试包（debuggable） +10");
        }
        if (!ai.enabled) {
            signals.add("当前已被禁用/冻结（不计分）");
        }

        // 安装来源：非应用商店侧载
        String installer = installerOf(ctx, pkg);
        if (installer == null || installer.isEmpty()) {
            score += 8;
            signals.add("安装来源未知（可能侧载） +8");
        } else if (!"com.android.vending".equals(installer)
                && !installer.contains("appmarket")
                && !installer.contains("market")
                && !installer.contains("store")) {
            score += 5;
            signals.add("非应用商店安装（来源：" + installer + "） +5");
        }

        // 近期安装
        long ageDays = (System.currentTimeMillis() - pi.firstInstallTime) / 86400000L;
        if (ageDays < 7) {
            score += 8;
            signals.add("最近 7 天内安装 +8");
        } else if (ageDays < 30) {
            score += 4;
            signals.add("最近 30 天内安装 +4");
        }

        if (score > 100) score = 100;
        return new RiskApp(pkg, label, score, signals, permissions);
    }

    private static boolean isAccessibilityEnabledFor(Context ctx, String pkg) {
        try {
            String enabled = Settings.Secure.getString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return enabled != null && enabled.contains(pkg + "/");
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean appOpAllowed(Context ctx, String op, int uid, String pkg) {
        try {
            AppOpsManager aom = ctx.getSystemService(AppOpsManager.class);
            if (aom == null) return false;
            int mode = aom.checkOpNoThrow(op, uid, pkg);
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    private static String installerOf(Context ctx, String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            if (Build.VERSION.SDK_INT >= 30) {
                InstallSourceInfo info = pm.getInstallSourceInfo(pkg);
                return info != null ? info.getInitiatingPackageName() : null;
            }
            return pm.getInstallerPackageName(pkg);
        } catch (Exception e) {
            return null;
        }
    }

    /** ADB 状态（参考 ADB 防护思路：只检测提醒，不擅自关闭，避免把用户挡在门外）。 */
    public static String adbStatusText(Context ctx) {
        try {
            int adb = Settings.Global.getInt(ctx.getContentResolver(),
                    Settings.Global.ADB_ENABLED, 0);
            int wifi = Settings.Global.getInt(ctx.getContentResolver(),
                    "adb_wifi_enabled", 0);
            if (wifi == 1) {
                return "无线调试已开启（风险：局域网内可能被连接，用完请到开发者选项关闭）";
            }
            if (adb == 1) {
                return "USB 调试已开启（用完建议关闭）";
            }
            return "USB/无线调试均已关闭";
        } catch (Exception e) {
            return "ADB 状态未知";
        }
    }

    public static boolean isWirelessAdbOn(Context ctx) {
        try {
            return Settings.Global.getInt(ctx.getContentResolver(), "adb_wifi_enabled", 0) == 1;
        } catch (Exception e) {
            return false;
        }
    }

    static int myUid() {
        return Process.myUid();
    }
}
