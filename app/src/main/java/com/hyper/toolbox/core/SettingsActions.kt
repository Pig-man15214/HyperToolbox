package com.hyper.toolbox.core

import android.provider.Settings

/**
 * 安卓原生设置页直达。字段名用反射到 `Settings` 上取值，取不到的（隐藏常量 / 本机 SDK 没有）
 * 会在「探测」里如实列出来，不硬编码 action 字符串，也不假装能跳。
 */
object SettingsActions {

    data class Page(val field: String, val label: String, val needsPackage: Boolean = false)

    val pages = listOf(
        Page("ACTION_SETTINGS", "设置首页"),
        Page("ACTION_WIRELESS_SETTINGS", "网络与互联网"),
        Page("ACTION_WIFI_SETTINGS", "Wi-Fi"),
        Page("ACTION_BLUETOOTH_SETTINGS", "蓝牙"),
        Page("ACTION_AIRPLANE_MODE_SETTINGS", "飞行模式"),
        Page("ACTION_APN_SETTINGS", "APN / 接入点"),
        Page("ACTION_DATA_USAGE_SETTINGS", "流量统计"),
        Page("ACTION_DATA_ROAMING_SETTINGS", "数据漫游"),
        Page("ACTION_NETWORK_OPERATOR_SETTINGS", "网络运营商"),
        Page("ACTION_VPN_SETTINGS", "VPN / 私人 DNS"),
        Page("ACTION_NFC_SETTINGS", "NFC"),
        Page("ACTION_LOCATION_SOURCE_SETTINGS", "位置信息"),
        Page("ACTION_APPLICATION_SETTINGS", "应用管理"),
        Page("ACTION_MANAGE_APPLICATIONS_SETTINGS", "全部应用"),
        Page("ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS", "所有应用（含系统）"),
        Page("ACTION_APPLICATION_DETAILS_SETTINGS", "应用详情页", needsPackage = true),
        Page("ACTION_APP_NOTIFICATION_SETTINGS", "应用通知设置", needsPackage = true),
        Page("ACTION_NOTIFICATION_SETTINGS", "通知与状态栏"),
        Page("ACTION_NOTIFICATION_LISTENER_SETTINGS", "通知使用权"),
        Page("ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS", "勿扰权限"),
        Page("ACTION_SOUND_SETTINGS", "声音与振动"),
        Page("ACTION_DISPLAY_SETTINGS", "显示"),
        Page("ACTION_SECURITY_SETTINGS", "安全"),
        Page("ACTION_PRIVACY_SETTINGS", "隐私"),
        Page("ACTION_BATTERY_SAVER_SETTINGS", "电池 / 省电"),
        Page("ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS", "电池优化白名单"),
        Page("ACTION_INTERNAL_STORAGE_SETTINGS", "内部存储"),
        Page("ACTION_MEMORY_CARD_SETTINGS", "存储卡"),
        Page("ACTION_DEVICE_INFO_SETTINGS", "关于手机"),
        Page("ACTION_APPLICATION_DEVELOPMENT_SETTINGS", "开发者选项"),
        Page("ACTION_ACCESSIBILITY_SETTINGS", "无障碍"),
        Page("ACTION_USAGE_ACCESS_SETTINGS", "使用情况访问"),
        Page("ACTION_MANAGE_WRITE_SETTINGS", "修改系统设置", needsPackage = true),
        Page("ACTION_MANAGE_OVERLAY_PERMISSION", "悬浮窗权限", needsPackage = true),
        Page("ACTION_INPUT_METHOD_SETTINGS", "输入法"),
        Page("ACTION_LOCALE_SETTINGS", "语言与地区"),
        Page("ACTION_DATE_SETTINGS", "日期与时间"),
        Page("ACTION_DREAM_SETTINGS", "屏保"),
        Page("ACTION_SYNC_SETTINGS", "账号同步"),
        Page("ACTION_SEARCH_SETTINGS", "搜索设置"),
        Page("ACTION_PRINT_SETTINGS", "打印"),
        Page("ACTION_CAST_SETTINGS", "投屏"),
        Page("ACTION_ADD_ACCOUNT", "添加账号"),
        Page("ACTION_HARD_KEYBOARD_SETTINGS", "实体键盘"),
        Page("ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS", "后台数据限制", needsPackage = true),
        Page("ACTION_MANAGE_DEFAULT_APPS_SETTINGS", "默认应用")
    )

    val fields: List<String> = pages.map { it.field }
    val labels: List<String> = pages.map { it.label }

    fun needsPackage(field: String): Boolean =
        pages.firstOrNull { it.field == field }?.needsPackage == true

    /** 反射取 action 字符串；隐藏 / 不存在的常量返回 null */
    fun resolve(field: String): String? = runCatching {
        Settings::class.java.getField(field).get(null) as? String
    }.getOrNull()

    /** 探测本机可解析哪些页，诚实列出不可用的 */
    fun probeText(): String {
        val sb = StringBuilder()
        val ok = mutableListOf<String>()
        val bad = mutableListOf<String>()
        pages.forEach { p ->
            val v = resolve(p.field)
            if (v.isNullOrBlank()) bad += "${p.field}（${p.label}）"
            else ok += "${p.label}\n    $v"
        }
        sb.appendLine("本机 SDK 可解析 ${ok.size} / ${pages.size} 个原生设置页：")
        sb.appendLine()
        ok.forEach { sb.appendLine(it) }
        if (bad.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("以下 ${bad.size} 个常量在本机 SDK 不存在或为隐藏 API，点了会报错（已如实列出）：")
            bad.forEach { sb.appendLine("· $it") }
        }
        sb.appendLine()
        sb.appendLine("注意：能否真正打开还取决于 ROM 是否实现了该 Activity；部分页需要附加包名 extra，")
        sb.appendLine("本工具对标注了「需要包名」的页会自动带上。")
        return sb.toString()
    }
}
