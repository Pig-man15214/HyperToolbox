package com.hyper.toolbox.core

import android.content.Context
import com.hyper.toolbox.HyperApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 深色模式：默认跟随系统（原来就是这个行为，保持不变） */
enum class DarkMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色")
}

/**
 * 外观设置。用 StateFlow 是为了在首页点开关后立刻重组 HyperTheme，
 * 不用重启 Activity；同时写进 SharedPreferences 跨重启保留。
 */
object ThemePrefs {

    private const val PREF = "hyper_theme"
    private val prefs get() =
        HyperApplication.ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun bool(k: String, d: Boolean) =
        runCatching { prefs.getBoolean(k, d) }.getOrDefault(d)

    private fun str(k: String, d: String) =
        runCatching { prefs.getString(k, d) ?: d }.getOrDefault(d)

    /** Material You 动态取色：Android 12(API 31)+ 从系统壁纸/主题取色 */
    private val _dynamicColor = MutableStateFlow(bool("dynamic_color", true))
    val dynamicColor: StateFlow<Boolean> = _dynamicColor.asStateFlow()

    private val _darkMode = MutableStateFlow(
        runCatching { DarkMode.valueOf(str("dark_mode", DarkMode.SYSTEM.name)) }
            .getOrDefault(DarkMode.SYSTEM)
    )
    val darkMode: StateFlow<DarkMode> = _darkMode.asStateFlow()

    fun setDynamicColor(v: Boolean) {
        _dynamicColor.value = v
        runCatching { prefs.edit().putBoolean("dynamic_color", v).apply() }
    }

    fun setDarkMode(v: DarkMode) {
        _darkMode.value = v
        runCatching { prefs.edit().putString("dark_mode", v.name).apply() }
    }
}
