package com.fgsy472.panicuninstall;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/**
 * 设备管理员（最小策略，不申请任何管理权限）：
 * 开启后本应用不能被直接卸载，需先取消激活，降低被病毒直接卸载的风险。
 */
public class PanicDeviceAdminReceiver extends DeviceAdminReceiver {
    @Override
    public void onEnabled(Context context, Intent intent) {
        LogStore.append(context, "自保", context.getPackageName(), "设备管理员已开启");
        Toast.makeText(context, "紧急卸载自保：设备管理员已开启", Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onDisabled(Context context, Intent intent) {
        LogStore.append(context, "自保", context.getPackageName(), "设备管理员已关闭");
        Toast.makeText(context, "紧急卸载自保：设备管理员已关闭", Toast.LENGTH_SHORT).show();
    }
}
