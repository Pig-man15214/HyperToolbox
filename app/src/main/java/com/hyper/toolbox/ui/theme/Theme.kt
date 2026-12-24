package com.hyper.toolbox.ui.theme

import android.content.res.Configuration
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.hyper.toolbox.core.DarkMode
import com.hyper.toolbox.core.ThemePrefs

/** 关闭动态取色时的默认配色（也就是 v15 之前那一套蓝） */
private val Light = lightColorScheme(
    primary = Color(0xFF3B5BDB),
    onPrimary = Color.White,
    secondary = Color(0xFF5F6368),
    surface = Color(0xFFF7F8FC),
    background = Color(0xFFF7F8FC)
)

private val Dark = darkColorScheme(
    primary = Color(0xFF9DB4FF),
    onPrimary = Color(0xFF10204A),
    secondary = Color(0xFFB0B6C3),
    surface = Color(0xFF14161C),
    background = Color(0xFF101218)
)

/** Material You 动态取色只在 Android 12(API 31)+ 可用 */
val supportsDynamicColor: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@Composable
fun HyperTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dynamic by ThemePrefs.dynamicColor.collectAsState()
    val mode by ThemePrefs.darkMode.collectAsState()

    // 原来就是「跟随系统」，现在只是把 SYSTEM 显式做成默认项，另外给浅色/深色两个可选项
    val systemDark = (LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    val dark = when (mode) {
        DarkMode.SYSTEM -> systemDark
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }

    // 某些 ROM 早期版本虽然 >= 31，但取色资源不全；取不到就老实回落到默认配色
    val scheme = if (dynamic && supportsDynamicColor) {
        runCatching {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }.getOrDefault(if (dark) Dark else Light)
    } else {
        if (dark) Dark else Light
    }

    MaterialTheme(
        colorScheme = scheme,
        typography = Typography(),
        content = content
    )
}
