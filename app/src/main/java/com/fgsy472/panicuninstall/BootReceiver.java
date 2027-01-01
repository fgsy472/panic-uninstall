package com.fgsy472.panicuninstall;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机恢复：按开关恢复自保巡检服务与摇一摇服务。 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        try {
            if (Prefs.selfProtectEnabled(context)) {
                SelfProtectService.start(context);
            }
        } catch (Exception ignored) {
            // 部分厂商限制开机自启前台服务，失败时用户打开应用即可恢复
        }
        try {
            if (Prefs.masterEnabled(context) && Prefs.shakeEnabled(context)) {
                ShakeService.start(context);
            }
        } catch (Exception ignored) {
        }
    }
}
