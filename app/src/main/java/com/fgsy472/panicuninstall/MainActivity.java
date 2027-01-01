package com.fgsy472.panicuninstall;

import android.Manifest;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.admin.DevicePolicyManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import rikka.shizuku.Shizuku;

/** 主界面：权限状态、各开关、Shizuku、液态玻璃 UI、最近前台应用、日志。 */
public class MainActivity extends Activity {
    private TextView statusText;
    private TextView shizukuText;
    private Switch liquidGlassSwitch;
    private TextView foregroundText;
    private TextView logText;
    private Switch masterSwitch;
    private Switch shakeSwitch;
    private Switch confirmSwitch;
    private Switch selfProtectSwitch;
    private TextView selfProtectText;
    private LinearLayout frozenContainer;
    private TextView overviewText;
    private Switch installMonitorSwitch;
    private Button scanButton;
    private TextView scanSummaryText;
    private LinearLayout scanContainer;
    private Switch interceptSwitch;
    private Switch autoInterceptSwitch;
    private TextView interceptText;
    private Button interceptThresholdButton;
    private boolean scanning = false;
    private String frozenSignature = null;
    private final Handler refreshHandler = new Handler(Looper.getMainLooper());
    private final Runnable refreshRunnable = new Runnable() {
        @Override public void run() {
            refresh();
            refreshHandler.postDelayed(this, 3000);
        }
    };

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = () -> {
        LogStore.append(this, "Shizuku", getPackageName(), "Shizuku Binder 已接收（服务运行中）");
        runOnUiThread(this::refresh);
    };
    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> {
        LogStore.append(this, "Shizuku", getPackageName(), "Shizuku Binder 已断开（服务停止）");
        runOnUiThread(this::refresh);
    };
    private final Shizuku.OnRequestPermissionResultListener permissionResultListener =
            (requestCode, grantResult) -> {
                boolean granted = grantResult == PackageManager.PERMISSION_GRANTED;
                LogStore.append(this, "Shizuku", getPackageName(),
                        granted ? "Shizuku 授权成功，已出现在 Shizuku 授权应用列表中"
                                : "Shizuku 授权被拒绝");
                runOnUiThread(() -> {
                    Toast.makeText(this, granted
                            ? "Shizuku 授权成功，可在 Shizuku 授权应用列表中看到「紧急卸载」"
                            : "Shizuku 授权被拒绝", Toast.LENGTH_LONG).show();
                    refresh();
                });
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        if (Prefs.liquidGlassEnabled(this)) {
            Glass.applyMain(this);
        }

        statusText = findViewById(R.id.statusText);
        shizukuText = findViewById(R.id.shizukuText);
        liquidGlassSwitch = findViewById(R.id.liquidGlassSwitch);
        foregroundText = findViewById(R.id.foregroundText);
        logText = findViewById(R.id.logText);
        masterSwitch = findViewById(R.id.masterSwitch);
        shakeSwitch = findViewById(R.id.shakeSwitch);
        confirmSwitch = findViewById(R.id.confirmSwitch);
        selfProtectSwitch = findViewById(R.id.selfProtectSwitch);
        selfProtectText = findViewById(R.id.selfProtectText);
        frozenContainer = findViewById(R.id.frozenContainer);
        overviewText = findViewById(R.id.overviewText);
        installMonitorSwitch = findViewById(R.id.installMonitorSwitch);
        scanButton = findViewById(R.id.scanButton);
        scanSummaryText = findViewById(R.id.scanSummaryText);
        scanContainer = findViewById(R.id.scanContainer);
        interceptSwitch = findViewById(R.id.interceptSwitch);
        autoInterceptSwitch = findViewById(R.id.autoInterceptSwitch);
        interceptText = findViewById(R.id.interceptText);
        interceptThresholdButton = findViewById(R.id.interceptThresholdButton);
        interceptSwitch.setChecked(Prefs.interceptEnabled(this));
        interceptSwitch.setOnCheckedChangeListener((v, checked) -> {
            Prefs.get(this).edit().putBoolean(Prefs.KEY_INTERCEPT, checked).apply();
            LogStore.append(this, "拦截", getPackageName(),
                    checked ? "拦截页面已开启" : "拦截页面已关闭");
            refresh();
        });
        autoInterceptSwitch.setChecked(Prefs.autoInterceptEnabled(this));
        autoInterceptSwitch.setOnCheckedChangeListener((v, checked) -> {
            Prefs.get(this).edit().putBoolean(Prefs.KEY_AUTO_INTERCEPT, checked).apply();
            LogStore.append(this, "拦截", getPackageName(),
                    checked ? "自动拦截所有第三方应用已开启"
                            : "自动拦截已关闭，恢复为仅高风险拦截");
            refresh();
        });
        Button whitelistButton = findViewById(R.id.whitelistButton);
        whitelistButton.setOnClickListener(v ->
                startActivity(new Intent(this, WhitelistActivity.class)));
        updateThresholdButton();
        interceptThresholdButton.setOnClickListener(v -> {
            int current = Prefs.interceptThreshold(this);
            int next = current == 40 ? 60 : current == 60 ? 80 : 40;
            Prefs.get(this).edit().putInt(Prefs.KEY_INTERCEPT_THRESHOLD, next).apply();
            LogStore.append(this, "拦截", getPackageName(), "高风险阈值改为 " + next + " 分");
            updateThresholdButton();
            refresh();
        });
        Button clearWhitelistButton = findViewById(R.id.clearWhitelistButton);
        clearWhitelistButton.setOnClickListener(v -> {
            InterceptStore.clearWhitelist(this);
            LogStore.append(this, "拦截", getPackageName(), "白名单已清空");
            Toast.makeText(this, "白名单已清空", Toast.LENGTH_SHORT).show();
            refresh();
        });
        Button repairButton = findViewById(R.id.repairAccessibilityButton);
        repairButton.setOnClickListener(v -> repairAccessibility());
        String lastScan = Prefs.get(this).getString(Prefs.KEY_LAST_SCAN, null);
        if (lastScan != null) scanSummaryText.setText(lastScan);
        installMonitorSwitch.setChecked(Prefs.installMonitorEnabled(this));
        installMonitorSwitch.setOnCheckedChangeListener((v, checked) -> {
            Prefs.get(this).edit().putBoolean(Prefs.KEY_INSTALL_MONITOR, checked).apply();
            LogStore.append(this, "实时防护", getPackageName(),
                    checked ? "实时防护已开启" : "实时防护已关闭");
            refresh();
        });
        scanButton.setOnClickListener(v -> startScan());

        liquidGlassSwitch.setChecked(Prefs.liquidGlassEnabled(this));
        liquidGlassSwitch.setOnCheckedChangeListener((v, checked) -> {
            Prefs.get(this).edit().putBoolean(Prefs.KEY_LIQUID_GLASS, checked).apply();
            LogStore.append(this, "界面", getPackageName(),
                    checked ? "液态玻璃 UI 已开启" : "液态玻璃 UI 已关闭");
            recreate();
        });

        masterSwitch.setChecked(Prefs.masterEnabled(this));
        shakeSwitch.setChecked(Prefs.shakeEnabled(this));
        confirmSwitch.setChecked(Prefs.confirmEnabled(this));
        selfProtectSwitch.setChecked(Prefs.selfProtectEnabled(this));

        masterSwitch.setOnCheckedChangeListener((v, checked) -> {
            Prefs.get(this).edit().putBoolean(Prefs.KEY_MASTER, checked).apply();
            applyShakeService();
            refresh();
        });
        shakeSwitch.setOnCheckedChangeListener((v, checked) -> {
            Prefs.get(this).edit().putBoolean(Prefs.KEY_SHAKE, checked).apply();
            if (checked) requestNotificationPermission();
            applyShakeService();
            refresh();
        });
        confirmSwitch.setOnCheckedChangeListener((v, checked) ->
                Prefs.get(this).edit().putBoolean(Prefs.KEY_CONFIRM, checked).apply());

        selfProtectSwitch.setOnCheckedChangeListener((v, checked) -> {
            Prefs.get(this).edit().putBoolean(Prefs.KEY_SELF_PROTECT, checked).apply();
            applySelfProtectService();
            LogStore.append(this, "自保", getPackageName(),
                    checked ? "自保模式已开启" : "自保模式已关闭");
            refresh();
        });

        Button copyAdbButton = findViewById(R.id.copyAdbButton);
        copyAdbButton.setOnClickListener(v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("adb grant", SelfProtect.ADB_GRANT_COMMAND));
            }
            Toast.makeText(this, "已复制：用电脑连接手机执行该命令后，无障碍掉线可自动恢复",
                    Toast.LENGTH_LONG).show();
        });

        Button deviceAdminButton = findViewById(R.id.deviceAdminButton);
        deviceAdminButton.setOnClickListener(v -> {
            if (SelfProtect.isDeviceAdminActive(this)) {
                Toast.makeText(this, "设备管理员已开启；如需关闭请到系统设置→安全→设备管理应用中取消激活",
                        Toast.LENGTH_LONG).show();
                return;
            }
            try {
                Intent intent = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
                intent.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                        new ComponentName(this, PanicDeviceAdminReceiver.class));
                intent.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                        "开启后紧急卸载不能被直接卸载，降低被病毒卸载的风险。仅防卸载，不申请其他管理权限。");
                startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(this, "无法打开设备管理员设置：" + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });

        Button batteryButton = findViewById(R.id.batteryButton);
        batteryButton.setOnClickListener(v -> {
            if (SelfProtect.isIgnoringBatteryOptimizations(this)) {
                Toast.makeText(this, "已在电池优化白名单中", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                Intent intent = new Intent(
                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(this, "无法打开电池优化设置，请到系统设置中手动允许后台运行",
                        Toast.LENGTH_LONG).show();
            }
        });

        Button accessibilityButton = findViewById(R.id.accessibilityButton);
        accessibilityButton.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Exception e) {
                Toast.makeText(this, "无法打开无障碍设置，请到系统设置中手动开启", Toast.LENGTH_LONG).show();
            }
        });

        Button notificationButton = findViewById(R.id.notificationButton);
        notificationButton.setOnClickListener(v -> requestNotificationPermission());

        Button rootCheckButton = findViewById(R.id.rootCheckButton);
        rootCheckButton.setOnClickListener(v -> checkRoot());

        Button shizukuButton = findViewById(R.id.shizukuButton);
        shizukuButton.setOnClickListener(v -> {
            if (!ShizukuHelper.isInstalled(this)) {
                Toast.makeText(this, "未检测到 Shizuku，请先安装 Shizuku 并启动服务",
                        Toast.LENGTH_LONG).show();
            } else if (!ShizukuHelper.isRunning()) {
                Toast.makeText(this, "Shizuku 服务未运行，请打开 Shizuku 用无线调试或 root 启动服务",
                        Toast.LENGTH_LONG).show();
            } else if (ShizukuHelper.isGranted()) {
                Toast.makeText(this, "已获得 Shizuku 授权，可在 Shizuku 授权应用列表中看到「紧急卸载」",
                        Toast.LENGTH_LONG).show();
            } else if (ShizukuHelper.requestPermission()) {
                Toast.makeText(this, "正在请求 Shizuku 授权…", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Shizuku 授权请求失败，请确认服务运行中", Toast.LENGTH_LONG).show();
            }
            refresh();
        });

        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
            Shizuku.addBinderDeadListener(binderDeadListener);
            Shizuku.addRequestPermissionResultListener(permissionResultListener);
        } catch (Throwable ignored) {}

        Button testButton = findViewById(R.id.testButton);
        testButton.setOnClickListener(v -> Trigger.fire(this, "模拟触发"));

        Button clearLogButton = findViewById(R.id.clearLogButton);
        clearLogButton.setOnClickListener(v -> {
            LogStore.clear(this);
            refresh();
        });

        // 摇一摇/自保开关开着但服务可能被系统杀掉时，打开主界面顺手恢复
        applyShakeService();
        applySelfProtectService();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        refreshHandler.removeCallbacks(refreshRunnable);
        refreshHandler.postDelayed(refreshRunnable, 3000);
    }

    @Override
    protected void onPause() {
        refreshHandler.removeCallbacks(refreshRunnable);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener);
            Shizuku.removeBinderDeadListener(binderDeadListener);
            Shizuku.removeRequestPermissionResultListener(permissionResultListener);
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private void updateThresholdButton() {
        if (interceptThresholdButton != null) {
            interceptThresholdButton.setText(
                    "高风险阈值：" + Prefs.interceptThreshold(this) + " 分（点按切换 40/60/80）");
        }
    }

    /** 一键修复无障碍：后台跑恢复链，失败跳无障碍设置并给厂商保活指引。 */
    private void repairAccessibility() {
        Toast.makeText(this, "正在修复无障碍（设置权限→Shizuku→su）…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            SelfProtect.RecoveryResult result =
                    SelfProtect.recoverAccessibilityChain(this, "一键修复");
            runOnUiThread(() -> {
                refresh();
                if (result.recovered) {
                    Toast.makeText(this, "无障碍已修复：" + result.detail,
                            Toast.LENGTH_LONG).show();
                } else {
                    new AlertDialog.Builder(this)
                            .setTitle("自动修复失败，请手动开启")
                            .setMessage(result.detail + "\n\n请在无障碍设置中找到「紧急卸载触发服务」开启；"
                                    + "若开关已开却仍失效，先关再开一次。\n"
                                    + "厂商保活指引：允许自启动、后台运行、锁定后台任务，"
                                    + "电池策略设为不限制，并加入电池优化白名单。")
                            .setNegativeButton("知道了", null)
                            .setPositiveButton("去无障碍设置", (d, w) -> {
                                try {
                                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                                } catch (Exception e) {
                                    Toast.makeText(this, "无法打开无障碍设置，请到系统设置中手动开启",
                                            Toast.LENGTH_LONG).show();
                                }
                            })
                            .show();
                }
            });
        }).start();
    }

    private void applyShakeService() {
        try {
            if (Prefs.masterEnabled(this) && Prefs.shakeEnabled(this)) {
                ShakeService.start(this);
            } else {
                ShakeService.stop(this);
            }
        } catch (Exception e) {
            Toast.makeText(this, "摇一摇服务启动失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void applySelfProtectService() {
        try {
            if (Prefs.selfProtectEnabled(this)) {
                SelfProtectService.start(this);
            } else {
                SelfProtectService.stop(this);
            }
        } catch (Exception e) {
            Toast.makeText(this, "自保服务启动失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else {
            Toast.makeText(this, "通知权限已授予", Toast.LENGTH_SHORT).show();
        }
    }

    private void checkRoot() {
        statusText.setText("正在检测 root / shell 权限（可能弹出授权框）…");
        new Thread(() -> {
            boolean granted = Uninstaller.checkRootGranted();
            Prefs.get(this).edit()
                    .putString(Prefs.KEY_ROOT_STATE, granted ? "yes" : "no").apply();
            runOnUiThread(this::refresh);
        }).start();
    }

    private boolean isAccessibilityEnabled() {
        AccessibilityManager am = getSystemService(AccessibilityManager.class);
        if (am == null) return false;
        List<AccessibilityServiceInfo> list =
                am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
        for (AccessibilityServiceInfo info : list) {
            ServiceInfo si = info.getResolveInfo().serviceInfo;
            if (si != null && getPackageName().equals(si.packageName)
                    && PanicAccessibilityService.class.getName().equals(si.name)) {
                return true;
            }
        }
        return false;
    }

    private void refresh() {
        boolean a11ySetting = SelfProtect.isAccessibilityEnabled(this);
        boolean a11yAlive = PanicAccessibilityService.isAlive();
        boolean a11y = a11ySetting && a11yAlive;
        boolean notif = Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
        String rootState = Prefs.get(this).getString(Prefs.KEY_ROOT_STATE, "unknown");
        String rootText;
        if ("yes".equals(rootState)) {
            rootText = "root 已授权（可静默卸载）";
        } else if ("no".equals(rootState)) {
            rootText = Uninstaller.suBinaryExists()
                    ? "检测到 su 但未授权（将走系统确认弹窗）"
                    : "无 root（将走系统确认弹窗）";
        } else {
            rootText = Uninstaller.suBinaryExists()
                    ? "检测到 su，尚未验证授权（点下方按钮检测）"
                    : "未检测到 su（将走系统确认弹窗）";
        }

        refreshOverview(a11y);
        statusText.setText(
                "无障碍服务：" + SelfProtect.accessibilityStatusText(this) + "\n"
                        + "通知权限：" + (notif ? "已授予" : "未授予") + "\n"
                        + "root / shell：" + rootText + "\n"
                        + "处置通道：" + (ShizukuHelper.isGranted()
                        ? "Shizuku 优先，其次 su，最后系统弹窗"
                        : "su / 系统弹窗（授权 Shizuku 后优先用 shell）") + "\n"
                        + "总开关：" + (Prefs.masterEnabled(this) ? "启用" : "停用"));

        if (shizukuText != null) {
            shizukuText.setText(ShizukuHelper.statusText(this));
        }

        String pkg = Prefs.foregroundPkg(this);
        if (pkg == null) {
            foregroundText.setText("最近前台应用：暂无记录（开启无障碍后切换到其他应用再回来）");
        } else {
            String reason = Whitelist.protectedReason(this, pkg);
            foregroundText.setText("最近前台应用：" + Whitelist.appLabel(this, pkg)
                    + "\n包名：" + pkg
                    + (reason != null ? "\n状态：白名单（" + reason + "）" : "\n状态：可卸载"));
        }

        boolean wss = SelfProtect.hasWriteSecureSettings(this);
        selfProtectText.setText(
                "自保巡检：" + (Prefs.selfProtectEnabled(this)
                        ? (SelfProtectService.running ? "运行中" : "已开启（服务未运行，打开本页会自动拉起）")
                        : "已关闭") + "\n"
                        + "无障碍双状态：" + SelfProtect.accessibilityStatusText(this) + "\n"
                        + "恢复链：WRITE_SECURE_SETTINGS " + (wss ? "已授权" : "未授权")
                        + " → Shizuku " + (ShizukuHelper.isGranted() ? "已授权" : "未授权")
                        + " → su " + (Uninstaller.suBinaryExists() ? "存在" : "不存在")
                        + "（巡检每 10 秒，掉线自动依次尝试）\n"
                        + "设备管理员：" + (SelfProtect.isDeviceAdminActive(this)
                        ? "已开启（不能被直接卸载）" : "未开启") + "\n"
                        + "电池优化白名单：" + (SelfProtect.isIgnoringBatteryOptimizations(this)
                        ? "已加入" : "未加入（建议加入，减少掉线）") + "\n"
                        + "自身状态：" + ((SelfProtect.isSelfDisabled(this)
                        || SelfProtect.isSelfSuspended(this)) ? "被禁用/挂起！" : "正常"));

        if (interceptText != null) {
            java.util.List<String> whitelist = InterceptStore.whitelist(this);
            java.util.List<String> recent = InterceptStore.recentRecords(this);
            StringBuilder ib = new StringBuilder();
            ib.append("拦截页面：").append(Prefs.interceptEnabled(this) ? "开启" : "关闭")
                    .append("，自动拦截第三方应用：")
                    .append(Prefs.autoInterceptEnabled(this) ? "开启" : "关闭（仅高风险）")
                    .append("，高风险阈值 ").append(Prefs.interceptThreshold(this)).append(" 分\n");
            ib.append("白名单：").append(whitelist.size()).append(" 个应用");
            if (!whitelist.isEmpty()) ib.append("（").append(String.join("、", whitelist)).append("）");
            ib.append("\n最近拦截记录：");
            if (recent.isEmpty()) {
                ib.append("暂无");
            } else {
                for (String record : recent) ib.append("\n").append(record);
            }
            interceptText.setText(ib.toString());
        }
        updateThresholdButton();
        logText.setText(LogStore.readRecent(this, 30));
        refreshFrozen();
    }


    /** 防护总览：汇总各项防护状态并给出 0-100 安全分（参考护盾类应用状态卡）。 */
    private void refreshOverview(boolean a11y) {
        if (overviewText == null) return;
        int score = 0;
        StringBuilder sb = new StringBuilder();
        if (a11y) score += 20;
        sb.append(a11y ? "✓" : "✗").append(" 无障碍触发 ");
        if (Prefs.selfProtectEnabled(this) && SelfProtectService.running) score += 15;
        sb.append(Prefs.selfProtectEnabled(this) ? "✓" : "✗").append(" 自保巡检 ");
        boolean channel = ShizukuHelper.isGranted()
                || "yes".equals(Prefs.get(this).getString(Prefs.KEY_ROOT_STATE, "unknown"));
        if (channel) score += 20;
        sb.append(channel ? "✓" : "✗").append(" shell 通道(Shizuku/root) ");
        if (SelfProtect.isDeviceAdminActive(this)) score += 15;
        sb.append(SelfProtect.isDeviceAdminActive(this) ? "✓" : "✗").append(" 设备管理员 ");
        if (SelfProtect.hasWriteSecureSettings(this)) score += 10;
        sb.append(SelfProtect.hasWriteSecureSettings(this) ? "✓" : "✗").append(" 无障碍自动恢复 ");
        if (SelfProtect.isIgnoringBatteryOptimizations(this)) score += 10;
        sb.append(SelfProtect.isIgnoringBatteryOptimizations(this) ? "✓" : "✗").append(" 电池白名单 ");
        if (Prefs.installMonitorEnabled(this)) score += 10;
        sb.append(Prefs.installMonitorEnabled(this) ? "✓" : "✗").append(" 实时防护");
        String level = score >= 80 ? "防护完善" : score >= 50 ? "防护基本可用" : "防护不足，请按下方提示补齐";
        overviewText.setText("防护总览：安全分 " + score + "/100（" + level + "）\n"
                + sb + "\nADB：" + RiskScanner.adbStatusText(this));
    }

    /** 病毒防护扫描：后台线程执行，结果按风险分排序展示，可看详情/处置。 */
    private void startScan() {
        if (scanning) return;
        scanning = true;
        scanButton.setEnabled(false);
        scanButton.setText("扫描中…");
        scanSummaryText.setText("正在扫描已安装第三方应用…");
        new Thread(() -> {
            RiskScanner.ScanResult result = RiskScanner.scanAll(this);
            String summary = "扫描完成：共扫描 " + result.scanned + " 个第三方应用，高风险 "
                    + result.high + "、中风险 " + result.medium + "、低风险 " + result.low
                    + "（低风险以下不列出）。评分是启发式提示，不等于判定病毒。";
            Prefs.get(this).edit().putString(Prefs.KEY_LAST_SCAN, summary).apply();
            LogStore.append(this, "安全扫描", getPackageName(), summary);
            runOnUiThread(() -> {
                scanning = false;
                scanButton.setEnabled(true);
                scanButton.setText("重新安全扫描");
                scanSummaryText.setText(summary);
                showScanResults(result);
            });
        }).start();
    }

    private void showScanResults(RiskScanner.ScanResult result) {
        scanContainer.removeAllViews();
        float density = getResources().getDisplayMetrics().density;
        boolean glass = Prefs.liquidGlassEnabled(this);
        if (result.risks.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("未发现低风险以上应用");
            empty.setTextSize(14);
            if (glass) Glass.styleDynamic(empty, density);
            scanContainer.addView(empty);
            return;
        }
        int shown = 0;
        for (RiskScanner.RiskApp risk : result.risks) {
            if (shown++ >= 50) break;
            TextView label = new TextView(this);
            label.setText("[" + risk.level() + " " + risk.score + "分] " + risk.label
                    + "\n" + risk.pkg + "\n" + String.join("；", risk.signals));
            label.setTextSize(14);
            label.setPadding(0, 12, 0, 0);
            if (glass) Glass.styleDynamic(label, density);
            scanContainer.addView(label);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            Button detail = new Button(this);
            detail.setText("详情");
            if (glass) Glass.styleDynamic(detail, density);
            detail.setOnClickListener(v -> showRiskDetail(risk));
            row.addView(detail);
            String reason = Whitelist.protectedReason(this, risk.pkg);
            if (reason == null) {
                Button intercept = new Button(this);
                intercept.setText("拦截处置");
                if (glass) Glass.styleDynamic(intercept, density);
                intercept.setOnClickListener(v ->
                        Interceptor.launch(this, risk.pkg, "安全扫描", risk.score));
                row.addView(intercept);
            }
            if (reason == null) {
                Button dispose = new Button(this);
                dispose.setText("处置（卸载→失败冻结）");
                if (glass) Glass.styleDynamic(dispose, density);
                dispose.setOnClickListener(v -> confirmDispose(risk));
                row.addView(dispose);
            } else {
                TextView protect = new TextView(this);
                protect.setText("白名单：" + reason);
                protect.setTextSize(13);
                if (glass) Glass.styleDynamic(protect, density);
                row.addView(protect);
            }
            scanContainer.addView(row);
        }
        if (result.risks.size() > 50) {
            TextView more = new TextView(this);
            more.setText("仅显示风险最高的 50 个，共 " + result.risks.size() + " 个");
            more.setTextSize(13);
            if (glass) Glass.styleDynamic(more, density);
            scanContainer.addView(more);
        }
    }

    private void showRiskDetail(RiskScanner.RiskApp risk) {
        StringBuilder sb = new StringBuilder();
        sb.append("包名：").append(risk.pkg).append("\n风险分：").append(risk.score)
                .append("（").append(risk.level()).append("）\n\n命中信号：\n");
        for (String signal : risk.signals) sb.append("· ").append(signal).append("\n");
        sb.append("\n申请的权限（").append(risk.permissions.size()).append(" 项）：\n");
        for (String perm : risk.permissions) sb.append("· ").append(perm).append("\n");
        new AlertDialog.Builder(this)
                .setTitle(risk.label)
                .setMessage(sb.toString())
                .setPositiveButton("知道了", null)
                .show();
    }

    private void confirmDispose(RiskScanner.RiskApp risk) {
        new AlertDialog.Builder(this)
                .setTitle("处置 " + risk.label + "？")
                .setMessage("风险分 " + risk.score + "（" + risk.level() + "）。将先尝试卸载，"
                        + "卸载失败（如对方有设备管理员）自动冻结。通道优先级：Shizuku → su → 系统弹窗。")
                .setNegativeButton("取消", null)
                .setPositiveButton("开始处置", (d, w) ->
                        Uninstaller.uninstall(this, risk.pkg, "安全扫描处置", (result, detail) ->
                                runOnUiThread(() -> {
                                    Toast.makeText(this, detail, Toast.LENGTH_LONG).show();
                                    frozenSignature = null;
                                    refresh();
                                })))
                .show();
    }

    private void refreshFrozen() {
        java.util.List<String> frozen = FrozenStore.list(this);
        String signature = String.join(",", frozen);
        if (signature.equals(frozenSignature)) return;
        frozenSignature = signature;
        frozenContainer.removeAllViews();
        float density = getResources().getDisplayMetrics().density;
        boolean glass = Prefs.liquidGlassEnabled(this);
        if (frozen.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无已冻结应用");
            empty.setTextSize(14);
            if (glass) Glass.styleDynamic(empty, density);
            frozenContainer.addView(empty);
            return;
        }
        for (String pkg : frozen) {
            TextView label = new TextView(this);
            boolean disabled = Uninstaller.isDisabled(this, pkg);
            label.setText(Whitelist.appLabel(this, pkg) + "\n" + pkg
                    + (disabled ? "（已冻结）" : "（当前未禁用，可能已被解冻/卸载）"));
            label.setTextSize(14);
            label.setPadding(0, 12, 0, 0);
            if (glass) Glass.styleDynamic(label, density);
            frozenContainer.addView(label);
            Button unfreeze = new Button(this);
            if (glass) Glass.styleDynamic(unfreeze, density);
            unfreeze.setText("解冻 " + Whitelist.appLabel(this, pkg));
            unfreeze.setOnClickListener(v -> {
                unfreeze.setEnabled(false);
                Uninstaller.unfreeze(this, pkg, (result, detail) -> runOnUiThread(() -> {
                    Toast.makeText(this, detail, Toast.LENGTH_LONG).show();
                    frozenSignature = null;
                    refresh();
                }));
            });
            frozenContainer.addView(unfreeze);
        }
    }
}
