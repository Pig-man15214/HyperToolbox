package com.hyper.toolbox.core

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import com.hyper.toolbox.HyperApplication

/**
 * 全局强制屏幕方向 —— 悬浮窗方案，不用无障碍、不用 adb、不用 root。
 *
 * 原理（WMS 找方向的过程）：
 *   系统从上往下遍历可见窗口，只要遇到一个「非 Activity 窗口」且它的
 *   LayoutParams.screenOrientation 不是 UNSPECIFIED / BEHIND，就**直接结束遍历**，
 *   拿这个方向当全屏方向，后面所有 Activity 的 screenOrientation 请求都不再看。
 *
 * 所以这里加一个 0×0、透明、不可触、不可聚焦、但 z-order 很高的
 * TYPE_APPLICATION_OVERLAY 窗口，把它的 screenOrientation 设成目标方向，
 * 就能连「声明了 portrait 的桌面 / 锁屏 / 系统设置」一起掰过去。
 * 这和只写 Settings.System.USER_ROTATION 完全不同：后者优先级低于 Activity
 * 的 setRequestedOrientation() / Manifest screenOrientation，桌面锁竖屏时纹丝不动。
 *
 * 权限：SYSTEM_ALERT_WINDOW（「显示在其他应用上层」），用户在设置里点一下即可，
 * 不需要 adb pm grant，也不需要 root。
 */
object RotationOverlay {

    private val ctx get() = HyperApplication.ctx

    @Volatile
    private var view: View? = null

    @Volatile
    private var currentMode: String = "off"

    @Volatile
    private var windowType: Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    /** mode → (ActivityInfo 常量, 中文名) */
    private val MODES: Map<String, Pair<Int, String>> = linkedMapOf(
        "portrait" to (ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to "竖屏"),
        "landscape" to (ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to "横屏"),
        "reverse_portrait" to (ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT to "反向竖屏"),
        "reverse_landscape" to (ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE to "反向横屏"),
        "sensor_portrait" to (ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT to "传感器竖屏（两个竖向）"),
        "sensor_landscape" to (ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE to "传感器横屏（两个横向）"),
        "full_sensor" to (ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR to "强制自动旋转（全部四向）"),
        "full_user" to (ActivityInfo.SCREEN_ORIENTATION_FULL_USER to "跟随用户（尊重旋转锁定）"),
        "user_portrait" to (ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT to "用户竖屏"),
        "user_landscape" to (ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE to "用户横屏"),
        "locked" to (ActivityInfo.SCREEN_ORIENTATION_LOCKED to "锁定当前方向")
    )

    val modeOptions: List<String> = MODES.keys.toList() + "off"
    val modeLabels: List<String> = MODES.values.map { it.second } + "取消强制（恢复正常）"

    fun labelOf(mode: String): String = MODES[mode]?.second ?: if (mode == "off") "取消强制" else mode

    fun describe(): String = buildString {
        appendLine("悬浮窗强制方向：${if (currentMode == "off") "未启用" else labelOf(currentMode)}")
        appendLine("窗口类型：${typeName(windowType)}")
        appendLine("悬浮窗权限：${if (canDraw()) "已授予" else "未授予（请点「打开悬浮窗授权页」）"}")
        append("说明：不需要无障碍 / adb / root；进程退出或点「取消强制」后窗口移除，恢复系统默认方向决策。")
    }

    fun canDraw(): Boolean = try {
        Settings.canDrawOverlays(ctx)
    } catch (t: Throwable) {
        false
    }

    fun openPermissionPage(): String = try {
        val i = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${ctx.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        "✓ 已打开「显示在其他应用上层」授权页，打开开关后回来执行任意「强制方向」能力即可"
    } catch (t: Throwable) {
        "✗ 打不开悬浮窗授权页：${t.message}\n请从系统设置 → 应用 → 满血工具箱 → 显示在其他应用上层 手动开启。"
    }

    /** mode=off 时移除窗口；其余 addView / updateViewLayout */
    fun apply(mode: String): String {
        if (mode == "off" || mode == "cancel" || mode == "none") return stop()
        val spec = MODES[mode]
            ?: return "✗ 未知方向：$mode\n可用：${MODES.keys.joinToString()} / off"

        if (!canDraw()) {
            // 兜底：部分 ROM 上 TYPE_TOAST 仍能带 screenOrientation；
            // Android 8+ 多数会直接 BadTokenException，如实报出来，不假装成功。
            return tryToastFallback(spec, mode)
        }

        return try {
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val existing = view
            val lp = makeParams(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, spec.first)
            if (existing != null && existing.isAttachedToWindow) {
                wm.updateViewLayout(existing, lp)
            } else {
                val v = View(ctx)
                wm.addView(v, lp)
                view = v
            }
            windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            currentMode = mode
            "✓ 已强制「${spec.second}」（悬浮窗，无需无障碍 / adb / root）\n" +
                "高优先级 0×0 透明窗口的 screenOrientation 会覆盖所有 Activity 的方向请求，" +
                "包括声明了 portrait 的桌面与系统界面。\n" +
                "点「取消强制」或杀掉本应用进程即可恢复。"
        } catch (t: Throwable) {
            "✗ 添加悬浮窗失败：${t.javaClass.simpleName}: ${t.message}\n" +
                "若报 BadToken / permission denied，请确认「显示在其他应用上层」已开启；" +
                "Android 16+ 大屏设备（≥600dp）默认 ignoreOrientationRequest，可能不生效。"
        }
    }

    fun stop(): String {
        val v = view
        if (v == null) return "当前没有强制方向（已是系统默认）"
        return try {
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            if (v.isAttachedToWindow) wm.removeViewImmediate(v)
            view = null
            currentMode = "off"
            "✓ 已移除强制方向悬浮窗，恢复系统默认旋转决策（包括自动旋转开关与各应用自身方向）"
        } catch (t: Throwable) {
            view = null
            currentMode = "off"
            "✓ 已清理状态（移除窗口时报错：${t.message}），方向通常随窗口销毁自动恢复"
        }
    }

    private fun tryToastFallback(spec: Pair<Int, String>, mode: String): String {
        return try {
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            @Suppress("DEPRECATION")
            val type = WindowManager.LayoutParams.TYPE_TOAST
            val lp = makeParams(type, spec.first)
            val v = View(ctx)
            wm.addView(v, lp)
            view = v
            windowType = type
            currentMode = mode
            "✓ 已用 TYPE_TOAST 兜底强制「${spec.second}」（未申请悬浮窗权限）\n" +
                "注意：Android 8+ 多数 ROM 会拒绝 TYPE_TOAST，若界面没变化请去开悬浮窗权限后重试。"
        } catch (t: Throwable) {
            "✗ 没有「显示在其他应用上层」权限，TYPE_TOAST 兜底也失败：" +
                "${t.javaClass.simpleName}: ${t.message}\n" +
                "请执行「打开悬浮窗授权页」，打开开关后回来重试。这一步只需要点一下，不需要 adb / root。"
        }
    }

    private fun makeParams(type: Int, orientation: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            0, 0, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSPARENT
        ).apply {
            screenOrientation = orientation
            alpha = 0f
            // 别让系统给 0×0 窗口加动画 / 状态栏偏移
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

    private fun typeName(t: Int): String = when (t) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY -> "TYPE_APPLICATION_OVERLAY（标准悬浮窗）"
        WindowManager.LayoutParams.TYPE_TOAST -> "TYPE_TOAST（无权限兜底，常被 ROM 拒绝）"
        else -> "type=$t"
    }
}
