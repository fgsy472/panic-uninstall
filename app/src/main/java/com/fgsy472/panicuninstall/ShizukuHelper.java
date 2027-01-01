package com.fgsy472.panicuninstall;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.ParcelFileDescriptor;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/**
 * Shizuku 集成（1.3.0，官方 API dev.rikka.shizuku:api/provider 13.1.5，MIT）。
 *
 * 授权流程：Shizuku 服务运行后，本应用通过 ShizukuProvider 收到 Binder，
 * 调用 Shizuku.requestPermission() 弹出 Shizuku 授权框；用户同意后，
 * 「紧急卸载」会出现在 Shizuku 应用的「授权应用」列表中，并可在此撤销。
 *
 * shell 执行：13.1.5 已移除公开的 Shizuku.newProcess 包装，这里通过
 * Shizuku 服务 Binder 的 IShizukuService.newProcess 以 shell（uid 2000）
 * 或 root（uid 0，Shizuku 以 root 启动时）身份执行命令，读取输出并
 * 做超时控制。命令只由本应用固定模板 + 正则校验过的包名拼成。
 *
 * Shizuku 未安装/未运行/未授权时所有方法安全返回不可用，
 * 原有 su / 系统弹窗流程不受影响。
 */
public final class ShizukuHelper {
    public static final String MANAGER_PACKAGE = "moe.shizuku.privileged.api";
    public static final int REQUEST_CODE = 1001;

    private ShizukuHelper() {}

    public static final class ExecResult {
        public final boolean ran;
        public final String output;
        ExecResult(boolean ran, String output) {
            this.ran = ran;
            this.output = output == null ? "" : output;
        }
    }

    /** Shizuku 管理器应用是否已安装。 */
    public static boolean isInstalled(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo(MANAGER_PACKAGE, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Shizuku 服务 Binder 是否存活（服务已启动）。 */
    public static boolean isRunning() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 是否已获得 Shizuku 授权。 */
    public static boolean isGranted() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Shizuku 服务身份 uid：2000=shell，0=root；不可用返回 -1。 */
    public static int uid() {
        try {
            return Shizuku.pingBinder() ? Shizuku.getUid() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 请求 Shizuku 授权（弹 Shizuku 授权框）。服务未运行时返回 false。 */
    public static boolean requestPermission() {
        try {
            if (!Shizuku.pingBinder()) return false;
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return true;
            Shizuku.requestPermission(REQUEST_CODE);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 主界面状态文案：未安装 / 未运行 / 未授权 / 已授权。 */
    public static String statusText(Context ctx) {
        if (!isInstalled(ctx)) {
            return "Shizuku：未安装（安装 Shizuku 并启动服务后，可在此授权获得 shell 权限）";
        }
        if (!isRunning()) {
            return "Shizuku：已安装但服务未运行（请打开 Shizuku，用无线调试或 root 启动服务）";
        }
        if (!isGranted()) {
            return "Shizuku：服务运行中，未授权（点下方按钮请求授权，同意后本应用会出现在 "
                    + "Shizuku 的授权应用列表中）";
        }
        int uid = uid();
        return "Shizuku：已授权（身份 " + (uid == 0 ? "root" : "shell")
                + "，uid=" + uid + "；可在 Shizuku 授权应用列表中看到「紧急卸载」）";
    }

    /**
     * 以 Shizuku 身份执行 shell 命令（后台线程调用）。
     * 读取 stdout+stderr，超时销毁进程。未授权时直接返回未运行。
     */
    public static ExecResult exec(String command, int timeoutSeconds) {
        if (!isGranted()) return new ExecResult(false, "Shizuku 未授权");
        IRemoteProcess process = null;
        try {
            IShizukuService service = IShizukuService.Stub.asInterface(Shizuku.getBinder());
            if (service == null) return new ExecResult(false, "Shizuku 服务不可用");
            process = service.newProcess(new String[]{"sh", "-c", command}, null, null);
            if (process == null) return new ExecResult(false, "Shizuku 进程创建失败");

            StringBuilder out = new StringBuilder();
            Thread stdout = readerThread(process.getInputStream(), out);
            Thread stderr = readerThread(process.getErrorStream(), out);
            stdout.start();
            stderr.start();
            try {
                ParcelFileDescriptor stdin = process.getOutputStream();
                if (stdin != null) stdin.close();
            } catch (Exception ignored) {}

            long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
            boolean finished = false;
            while (System.currentTimeMillis() < deadline) {
                if (!process.alive()) {
                    finished = true;
                    break;
                }
                Thread.sleep(100);
            }
            if (!finished) {
                try { process.destroy(); } catch (Exception ignored) {}
                stdout.join(500);
                stderr.join(500);
                return new ExecResult(false, snapshot(out) + "（超时）");
            }
            stdout.join(2000);
            stderr.join(2000);
            return new ExecResult(true, snapshot(out));
        } catch (Throwable t) {
            return new ExecResult(false, "Shizuku 执行失败：" + t.getMessage());
        }
    }

    private static Thread readerThread(ParcelFileDescriptor pfd, StringBuilder out) {
        return new Thread(() -> {
            if (pfd == null) return;
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    synchronized (out) {
                        out.append(line).append("\n");
                    }
                }
            } catch (Exception ignored) {}
        });
    }

    private static String snapshot(StringBuilder out) {
        synchronized (out) {
            return out.toString();
        }
    }
}
