package com.hyper.toolbox.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo

/** 供「选择应用 / 选择权限」弹窗与权限清单能力共用 */
data class AppEntry(val pkg: String, val label: String, val system: Boolean)

data class PermEntry(
    val name: String,
    val label: String,
    val granted: Boolean,
    val protection: String,
    val declared: Boolean
)

object PermissionCatalog {

    /** 常见权限中文名；未收录的原样显示权限名，不影响功能 */
    private val LABELS = mapOf(
        "android.permission.CAMERA" to "相机",
        "android.permission.RECORD_AUDIO" to "麦克风 / 录音",
        "android.permission.ACCESS_FINE_LOCATION" to "精确位置",
        "android.permission.ACCESS_COARSE_LOCATION" to "大致位置",
        "android.permission.ACCESS_BACKGROUND_LOCATION" to "后台定位",
        "android.permission.READ_CONTACTS" to "读取通讯录",
        "android.permission.WRITE_CONTACTS" to "修改通讯录",
        "android.permission.GET_ACCOUNTS" to "获取账户列表",
        "android.permission.READ_CALL_LOG" to "读取通话记录",
        "android.permission.WRITE_CALL_LOG" to "修改通话记录",
        "android.permission.CALL_PHONE" to "拨打电话",
        "android.permission.ANSWER_PHONE_CALLS" to "接听电话",
        "android.permission.READ_PHONE_STATE" to "读取手机状态 / IMEI",
        "android.permission.READ_PHONE_NUMBERS" to "读取本机号码",
        "android.permission.SEND_SMS" to "发送短信",
        "android.permission.RECEIVE_SMS" to "接收短信",
        "android.permission.READ_SMS" to "读取短信",
        "android.permission.RECEIVE_MMS" to "接收彩信",
        "android.permission.READ_EXTERNAL_STORAGE" to "读取外部存储",
        "android.permission.WRITE_EXTERNAL_STORAGE" to "写入外部存储",
        "android.permission.READ_MEDIA_IMAGES" to "读取图片",
        "android.permission.READ_MEDIA_VIDEO" to "读取视频",
        "android.permission.READ_MEDIA_AUDIO" to "读取音频",
        "android.permission.READ_MEDIA_VISUAL_USER_SELECTED" to "读取用户选中的媒体",
        "android.permission.POST_NOTIFICATIONS" to "发送通知",
        "android.permission.ACCESS_NOTIFICATION_POLICY" to "勿扰策略",
        "android.permission.BLUETOOTH_CONNECT" to "连接蓝牙设备",
        "android.permission.BLUETOOTH_SCAN" to "扫描蓝牙设备",
        "android.permission.BLUETOOTH_ADVERTISE" to "蓝牙广播",
        "android.permission.NEARBY_WIFI" to "附近 Wi-Fi 设备",
        "android.permission.ACTIVITY_RECOGNITION" to "身体活动",
        "android.permission.BODY_SENSORS" to "身体传感器",
        "android.permission.BODY_SENSORS_BACKGROUND" to "后台身体传感器",
        "android.permission.READ_CALENDAR" to "读取日历",
        "android.permission.WRITE_CALENDAR" to "修改日历",
        "android.permission.FOREGROUND_SERVICE" to "前台服务",
        "android.permission.FOREGROUND_SERVICE_CAMERA" to "前台服务·相机",
        "android.permission.FOREGROUND_SERVICE_MICROPHONE" to "前台服务·麦克风",
        "android.permission.FOREGROUND_SERVICE_LOCATION" to "前台服务·位置",
        "android.permission.FOREGROUND_SERVICE_DATA_SYNC" to "前台服务·数据同步",
        "android.permission.SYSTEM_ALERT_WINDOW" to "悬浮窗（特殊授权）",
        "android.permission.WRITE_SETTINGS" to "修改系统设置（特殊授权）",
        "android.permission.WRITE_SECURE_SETTINGS" to "写入 Secure 表（签名级）",
        "android.permission.PACKAGE_USAGE_STATS" to "使用情况访问（特殊授权）",
        "android.permission.MANAGE_EXTERNAL_STORAGE" to "所有文件访问（特殊授权）",
        "android.permission.REQUEST_INSTALL_PACKAGES" to "安装未知应用（特殊授权）",
        "android.permission.QUERY_ALL_PACKAGES" to "读取全部应用列表",
        "android.permission.READ_LOGS" to "读取系统日志（签名级）",
        "android.permission.DUMP" to "dumpsys（签名级）",
        "android.permission.INSTALL_PACKAGES" to "静默安装（签名级）",
        "android.permission.DELETE_PACKAGES" to "静默卸载（签名级）",
        "android.permission.REBOOT" to "重启（签名级）",
        "android.permission.INTERNET" to "联网",
        "android.permission.ACCESS_NETWORK_STATE" to "查看网络状态",
        "android.permission.ACCESS_WIFI_STATE" to "查看 Wi-Fi 状态",
        "android.permission.CHANGE_WIFI_STATE" to "改变 Wi-Fi 状态",
        "android.permission.VIBRATE" to "振动",
        "android.permission.WAKE_LOCK" to "唤醒锁",
        "android.permission.RECEIVE_BOOT_COMPLETED" to "开机自启",
        "android.permission.REQUEST_DELETE_PACKAGES" to "请求卸载应用",
        "android.permission.USE_SIP" to "SIP 通话",
        "android.permission.NFC" to "NFC",
        "android.permission.FLASHLIGHT" to "手电筒",
        "android.permission.MODIFY_AUDIO_SETTINGS" to "修改音频设置",
        "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE" to "通知监听服务（签名级）",
        "android.permission.BIND_ACCESSIBILITY_SERVICE" to "无障碍服务（签名级）",
        "android.permission.BIND_DEVICE_ADMIN" to "设备管理员（签名级）"
    )

    fun labelOf(name: String): String = LABELS[name] ?: name.substringAfterLast('.')

    /** 常见运行时权限：即使目标应用未声明，也列出来供对照（grant 未声明的会失败，UI 会标注） */
    val COMMON_RUNTIME = listOf(
        "android.permission.CAMERA",
        "android.permission.RECORD_AUDIO",
        "android.permission.ACCESS_FINE_LOCATION",
        "android.permission.ACCESS_COARSE_LOCATION",
        "android.permission.ACCESS_BACKGROUND_LOCATION",
        "android.permission.READ_CONTACTS",
        "android.permission.WRITE_CONTACTS",
        "android.permission.READ_CALL_LOG",
        "android.permission.WRITE_CALL_LOG",
        "android.permission.CALL_PHONE",
        "android.permission.READ_PHONE_STATE",
        "android.permission.SEND_SMS",
        "android.permission.READ_SMS",
        "android.permission.READ_MEDIA_IMAGES",
        "android.permission.READ_MEDIA_VIDEO",
        "android.permission.READ_MEDIA_AUDIO",
        "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.BLUETOOTH_CONNECT",
        "android.permission.BLUETOOTH_SCAN",
        "android.permission.BLUETOOTH_ADVERTISE",
        "android.permission.NEARBY_WIFI",
        "android.permission.ACTIVITY_RECOGNITION",
        "android.permission.BODY_SENSORS",
        "android.permission.READ_CALENDAR",
        "android.permission.WRITE_CALENDAR"
    )

    fun installedApps(ctx: Context): List<AppEntry> = runCatching {
        val pm = ctx.packageManager
        pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .map { ai: ApplicationInfo ->
                AppEntry(
                    ai.packageName,
                    runCatching { ai.loadLabel(pm).toString() }.getOrDefault(ai.packageName),
                    (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                )
            }
            .sortedBy { it.label.lowercase() }
    }.getOrDefault(emptyList())

    private fun protectionText(info: PermissionInfo?): String {
        if (info == null) return "未知"
        val base = info.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE
        val flags = info.protectionLevel and PermissionInfo.PROTECTION_MASK_FLAGS
        return when {
            base == PermissionInfo.PROTECTION_DANGEROUS -> "运行时"
            flags and PermissionInfo.PROTECTION_FLAG_APPOP != 0 -> "特殊授权(AppOps)"
            flags and PermissionInfo.PROTECTION_FLAG_PRIVILEGED != 0 -> "特权"
            base == PermissionInfo.PROTECTION_SIGNATURE -> "签名级"
            base == PermissionInfo.PROTECTION_SIGNATURE_OR_SYSTEM -> "签名/系统"
            base == PermissionInfo.PROTECTION_NORMAL -> "安装时自动"
            else -> "其他"
        }
    }

    /** 读某个应用声明的全部权限与当前授予状态；不需要 shell/DO */
    fun permissionsOf(ctx: Context, pkg: String): List<PermEntry> {
        val pm = ctx.packageManager
        val pi: PackageInfo = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (t: Throwable) {
            return emptyList()
        }
        val req = pi.requestedPermissions ?: emptyArray()
        val flags = pi.requestedPermissionsFlags
        val declared = req.mapIndexed { i, name ->
            val granted = flags?.getOrNull(i)?.let {
                it and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
            } ?: false
            val info = runCatching { pm.getPermissionInfo(name, 0) }.getOrNull()
            PermEntry(name, labelOf(name), granted, protectionText(info), true)
        }
        // 常见运行时权限里没声明的，也列出来，方便知道「还能加什么」
        val extra = COMMON_RUNTIME.filterNot { n -> declared.any { it.name == n } }.map { n ->
            val info = runCatching { pm.getPermissionInfo(n, 0) }.getOrNull()
            PermEntry(n, labelOf(n), false, protectionText(info), false)
        }
        return declared + extra
    }

    /** 给「查看权限清单」能力用的格式化文本 */
    fun inspectText(ctx: Context, pkg: String): String {
        val list = permissionsOf(ctx, pkg)
        if (list.isEmpty()) return "读不到 $pkg 的权限清单（包名不存在或 PackageManager 拒绝）。"
        val sb = StringBuilder()
        sb.appendLine("应用：$pkg")
        sb.appendLine("共 ${list.size} 条（已声明 ${list.count { it.declared }} 条）")
        sb.appendLine()
        sb.appendLine("【已声明的权限】")
        list.filter { it.declared }.forEach {
            sb.appendLine("${if (it.granted) "✓" else "✗"} ${it.name}")
            sb.appendLine("   ${it.label} · ${it.protection} · ${if (it.granted) "已授予" else "未授予"}")
        }
        sb.appendLine()
        sb.appendLine("【常见运行时权限里该应用未声明的】")
        val und = list.filter { !it.declared }
        if (und.isEmpty()) sb.appendLine("（无）")
        else und.forEach { sb.appendLine("· ${it.name}  (${it.label})") }
        sb.appendLine()
        sb.appendLine("提示：pm grant/revoke 只能作用于已声明的运行时权限；未声明的会报 " +
            "「not a runtime permission」或「not declared」。签名级权限给不了，特殊授权要去对应设置页。")
        return sb.toString()
    }
}
