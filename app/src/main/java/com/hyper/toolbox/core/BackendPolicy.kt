package com.hyper.toolbox.core

import android.content.Context
import com.hyper.toolbox.HyperApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 「执行后端策略」——主界面可强制只用某一层身份，默认自动。
 *
 * 自动 = 能力声明的低权限优先，失败后依次升级到更高一级；
 * 强制 = 只走指定后端，不降级也不升级，失败就如实报错。
 * 选择写进 SharedPreferences，跨重启保留。
 */
object BackendPolicy {

    private const val PREF = "hyper_backend_policy"
    private const val KEY = "forced_backend"

    private val prefs get() =
        HyperApplication.ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** null = 自动 */
    val entries: List<Pair<Backend?, String>> = listOf(
        null to "自动选择（低权限优先，失败自动升级）",
        Backend.SDK to "强制 · 普通 SDK",
        Backend.SETTINGS to "强制 · 修改系统设置",
        Backend.ACCESSIBILITY to "强制 · 无障碍",
        Backend.NOTIF to "强制 · 通知使用权",
        Backend.ADMIN to "强制 · 设备管理员",
        Backend.DO to "强制 · 设备所有者（本应用 DO/PO）",
        Backend.DHIZUKU to "强制 · Dhizuku（共享 DO）",
        Backend.SHIZUKU to "强制 · Shizuku / shell",
        Backend.ROOT to "强制 · Root"
    )

    private fun load(): Backend? = runCatching {
        val n = prefs.getString(KEY, null) ?: return null
        Backend.entries.firstOrNull { it.name == n }
    }.getOrDefault(null)

    private val _forced = MutableStateFlow<Backend?>(runCatching { load() }.getOrDefault(null))
    val forced: StateFlow<Backend?> = _forced.asStateFlow()

    /** 同步读取，执行器在 IO 线程调用 */
    fun current(): Backend? = _forced.value

    fun set(b: Backend?) {
        _forced.value = b
        runCatching {
            prefs.edit().apply {
                if (b == null) remove(KEY) else putString(KEY, b.name)
                apply()
            }
        }
        // 首页的「可执行条数」要按新策略重算
        StatusCenter.requestRefresh(force = true)
    }

    fun label(b: Backend?): String = entries.firstOrNull { it.first == b }?.second
        ?: "自动选择"

    fun shortLabel(b: Backend?): String = when (b) {
        null -> "自动"
        Backend.SDK -> "SDK"
        Backend.SETTINGS -> "SETTINGS"
        Backend.ACCESSIBILITY -> "无障碍"
        Backend.NOTIF -> "通知使用权"
        Backend.ADMIN -> "设备管理员"
        Backend.DO -> "设备所有者"
        Backend.DHIZUKU -> "Dhizuku"
        Backend.SHIZUKU -> "Shizuku"
        Backend.ROOT -> "Root"
    }
}
