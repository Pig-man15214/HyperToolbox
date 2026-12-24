package com.hyper.toolbox.core

import android.os.UserManager
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * 设备所有者的「用户限制」（UserManager.DISALLOW_*）。
 *
 * 这是「整个系统层面的禁用」，和 setUninstallBlocked(pkg) 那种单应用策略完全不同：
 *   DISALLOW_UNINSTALL_APPS  → 全局禁止卸载任何应用
 *   DISALLOW_INSTALL_APPS    → 全局禁止安装（连 DO 自己也一起禁，务必留后路）
 *   DISALLOW_INSTALL_UNKNOWN_SOURCES → 禁止未知来源安装
 *   DISALLOW_APPS_CONTROL    → 禁止用户在设置里强停 / 清数据 / 禁用应用
 *
 * 常量不硬编码：运行时从设备上的 android.os.UserManager 反射枚举所有 DISALLOW_*，
 * 这样不同 Android 版本 / 厂商新增的限制自动可见，也不会因为写错字符串而静默失败。
 */
object UserRestrictions {

    /** key → 中文名；没覆盖到的用常量名兜底 */
    private val LABELS: Map<String, String> = mapOf(
        "no_uninstall_apps" to "全局禁止卸载应用 ⭐",
        "no_install_apps" to "全局禁止安装应用 ⚠",
        "no_install_unknown_sources" to "禁止未知来源安装",
        "no_install_unknown_sources_globally" to "全局禁止未知来源（含所有用户）",
        "no_install_unknown_sources_including_registered_app_stores" to "禁止未知来源（含已注册商店）",
        "no_control_apps" to "禁止用户控制应用（强停/清数据/禁用）⭐",
        "no_app_uninstall" to "禁止卸载应用（旧键）",
        "no_config_wifi" to "禁止配置 Wi-Fi",
        "no_config_bluetooth" to "禁止配置蓝牙",
        "no_config_mobile_networks" to "禁止配置移动网络",
        "no_config_tethering" to "禁止配置热点",
        "no_config_vpn" to "禁止配置 VPN",
        "no_config_location" to "禁止配置定位",
        "no_config_credentials" to "禁止配置凭据",
        "no_config_date_time" to "禁止修改日期时间",
        "no_config_screen_timeout" to "禁止修改休眠时间",
        "no_config_brightness" to "禁止修改亮度",
        "no_config_cell_broadcasts" to "禁止配置小区广播",
        "no_airplane_mode" to "禁止飞行模式",
        "no_data_roaming" to "禁止数据漫游",
        "no_adjust_volume" to "禁止调节音量",
        "no_bluetooth" to "禁用蓝牙",
        "no_bluetooth_sharing" to "禁用蓝牙共享",
        "no_share_location" to "禁止共享位置",
        "no_camera" to "禁用相机",
        "no_microphone" to "禁用麦克风",
        "no_record_audio" to "禁止录音",
        "no_screen_capture" to "禁止截屏",
        "no_sms" to "禁止短信",
        "no_outgoing_calls" to "禁止拨出电话",
        "no_usb_file_transfer" to "禁止 USB 文件传输",
        "no_debugging_features" to "禁止调试功能",
        "no_safe_boot" to "禁止安全模式启动",
        "no_factory_reset" to "禁止恢复出厂设置",
        "no_add_user" to "禁止添加用户",
        "no_remove_user" to "禁止删除用户",
        "no_user_switch" to "禁止切换用户",
        "no_modify_accounts" to "禁止增删账号",
        "no_set_user_icon" to "禁止修改用户头像",
        "no_set_wallpaper" to "禁止修改壁纸",
        "no_wallpaper" to "禁止壁纸",
        "no_create_windows" to "禁止悬浮窗 / Toast 类窗口",
        "no_fun" to "禁止娱乐（AOSP 真的有这条）",
        "no_grant_admin" to "禁止授予设备管理员",
        "no_mount_physical_media" to "禁止挂载外部存储",
        "no_printing" to "禁止打印",
        "no_system_error_dialogs" to "禁止系统错误弹窗",
        "no_content_capture" to "禁止内容捕获",
        "no_content_suggestions" to "禁止内容建议",
        "no_cross_profile_copy_paste" to "禁止跨资料复制粘贴",
        "no_share_into_managed_profile" to "禁止分享进工作资料",
        "no_unified_password" to "禁止统一密码",
        "no_near_field_communication_radio" to "禁用 NFC",
        "no_task_continuity" to "禁止跨设备任务续接",
        "no_microphone_toggle" to "禁止麦克风物理开关",
        "no_autofill" to "禁止自动填充",
        "no_change_wallpaper" to "禁止更换壁纸",
        "no_ambient_display" to "禁止息屏显示",
        "no_remove_managed_profile" to "禁止删除工作资料"
    )

    private val COMMON: List<String> = listOf(
        "no_uninstall_apps", "no_install_apps", "no_install_unknown_sources",
        "no_install_unknown_sources_globally", "no_control_apps",
        "no_config_wifi", "no_config_bluetooth", "no_config_vpn", "no_config_location",
        "no_usb_file_transfer", "no_debugging_features", "no_factory_reset",
        "no_safe_boot", "no_screen_capture", "no_camera", "no_microphone",
        "no_create_windows", "no_add_user", "no_modify_accounts", "no_airplane_mode",
        "no_data_roaming", "no_adjust_volume", "no_bluetooth", "no_sms",
        "no_outgoing_calls", "no_share_location", "no_set_wallpaper", "no_fun"
    )

    data class Item(val constName: String, val key: String, val label: String)

    /** 设备上实际存在的全部 DISALLOW_* 常量（反射，失败则退回常用静态表） */
    val all: List<Item> by lazy {
        val found = mutableMapOf<String, String>() // key -> constName
        runCatching {
            HiddenApiBypass.setHiddenApiExemptions("Landroid/os/UserManager;")
            UserManager::class.java.declaredFields.forEach { f ->
                if (f.type == String::class.java && f.name.startsWith("DISALLOW_")) {
                    runCatching {
                        f.isAccessible = true
                        val key = f.get(null) as? String
                        if (!key.isNullOrBlank() && key.startsWith("no_")) found[key] = f.name
                    }
                }
            }
        }
        if (found.isEmpty()) {
            COMMON.forEach { k -> found[k] = k }
        }
        found.entries
            .map { (k, n) -> Item(n, k, LABELS[k] ?: n.removePrefix("DISALLOW_").replace('_', ' ')) }
            .sortedWith(compareByDescending<Item> { COMMON.contains(it.key) }.thenBy { it.label })
    }

    val keys: List<String> get() = all.map { it.key }
    val labels: List<String> get() = all.map { it.label }

    fun labelOf(key: String): String = LABELS[key] ?: key

    /** 常用限制的中文标签（给能力表里的固定按钮用） */
    fun commonLabel(key: String): String = LABELS[key] ?: key

    /** 把用户填的 key 或常量名都归一成系统 key */
    fun normalize(raw: String): String {
        val s = raw.trim()
        if (s.isBlank()) return ""
        if (s.startsWith("DISALLOW_")) {
            return all.firstOrNull { it.constName.equals(s, true) }?.key
                ?: s.removePrefix("DISALLOW_").lowercase()
        }
        return s
    }
}
