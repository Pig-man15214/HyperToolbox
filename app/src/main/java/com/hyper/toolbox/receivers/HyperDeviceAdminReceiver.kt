package com.hyper.toolbox.receivers

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

class HyperDeviceAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "取消激活后，锁屏、密码策略、相机禁用等设备管理能力将全部失效。"

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
    }
}
