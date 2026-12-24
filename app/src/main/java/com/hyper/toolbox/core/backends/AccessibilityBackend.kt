package com.hyper.toolbox.core.backends

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.os.Bundle
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import com.hyper.toolbox.HyperApplication
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.BackendHandler
import com.hyper.toolbox.core.Capability
import com.hyper.toolbox.core.ExecResult
import com.hyper.toolbox.receivers.HyperAccessibilityService

/** 无障碍代表「用户」与界面交互，而不是绕过沙箱去调别的应用内部函数。 */
object AccessibilityBackend : BackendHandler {

    override val kind: Backend = Backend.ACCESSIBILITY
    private val ctx get() = HyperApplication.ctx

    override fun available(): Boolean = try {
        val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo.serviceInfo.packageName == ctx.packageName }
    } catch (t: Throwable) {
        false
    }

    override suspend fun execute(cap: Capability, args: Map<String, String>): ExecResult {
        val svc = HyperAccessibilityService.instance
            ?: return ExecResult(false, "无障碍服务尚未连接到本进程，请确认已在设置中启用并等待数秒", kind)
        val a = cap.sdkAction ?: return ExecResult(false, "无无障碍动作", kind)
        return try {
            when (a) {
                "a11y.global" -> {
                    val code = when (args["action"]) {
                        "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                        "back" -> AccessibilityService.GLOBAL_ACTION_BACK
                        "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
                        "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                        "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                        "lock_screen" -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
                        "power_dialog" -> AccessibilityService.GLOBAL_ACTION_POWER_DIALOG
                        "take_screenshot" -> AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT
                        else -> AccessibilityService.GLOBAL_ACTION_BACK
                    }
                    val r = svc.performGlobalAction(code)
                    ok("全局动作 ${args["action"]} 执行结果：$r")
                }
                "a11y.tap" -> gesture(svc, args, tap = true)
                "a11y.longpress" -> gesture(svc, args + ("duration" to "600"), tap = true)
                "a11y.swipe" -> gesture(svc, args, tap = false)
                "a11y.click_text" -> {
                    val target = args["text"].orEmpty()
                    val node = findNode(svc.rootInActiveWindow) {
                        it.text?.toString() == target || it.contentDescription?.toString() == target
                    }
                    if (node == null) ExecResult(false, "当前界面未找到文本为「$target」的节点", kind)
                    else {
                        val r = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        ok("点击节点 ${node.className}：$r")
                    }
                }
                "a11y.input_text" -> {
                    val node = findNode(svc.rootInActiveWindow) { it.isFocused && it.isEditable }
                    if (node == null) ExecResult(false, "当前没有获得焦点且可编辑的输入框", kind)
                    else {
                        val b = Bundle().apply {
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, args["text"].orEmpty())
                        }
                        val r = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
                        ok("输入文本：$r")
                    }
                }
                "a11y.dump" -> {
                    val sb = StringBuilder()
                    dump(svc.rootInActiveWindow, 0, sb)
                    ok("当前界面节点树：\n$sb")
                }
                else -> ExecResult(false, "未实现的无障碍动作：$a", kind)
            }
        } catch (t: Throwable) {
            ExecResult(false, t.stackTraceToString(), kind)
        }
    }

    private fun gesture(svc: HyperAccessibilityService, args: Map<String, String>, tap: Boolean): ExecResult {
        val x1 = args["x1"]?.toFloatOrNull() ?: return ExecResult(false, "缺少 x1", kind)
        val y1 = args["y1"]?.toFloatOrNull() ?: return ExecResult(false, "缺少 y1", kind)
        val dur = args["duration"]?.toLongOrNull() ?: 120L
        val path = Path().apply {
            moveTo(x1, y1)
            if (tap) lineTo(x1, y1) else lineTo(
                args["x2"]?.toFloatOrNull() ?: x1,
                args["y2"]?.toFloatOrNull() ?: y1
            )
        }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, dur))
            .build()
        val r = svc.dispatchGesture(g, null, null)
        return ExecResult(r, "手势派发结果：$r（系统会在下一帧执行）", kind)
    }

    private fun findNode(root: AccessibilityNodeInfo?, pred: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (root == null) return null
        if (pred(root)) return root
        for (i in 0 until root.childCount) {
            val hit = findNode(root.getChild(i), pred)
            if (hit != null) return hit
        }
        return null
    }

    private fun dump(n: AccessibilityNodeInfo?, depth: Int, sb: StringBuilder) {
        if (n == null || depth > 12) return
        sb.append("  ".repeat(depth))
            .append(n.className).append(" id=").append(n.viewIdResourceName)
            .append(" text=").append(n.text).append(" desc=").append(n.contentDescription)
            .append(" click=").append(n.isClickable).append(" editable=").append(n.isEditable)
            .appendLine()
        for (i in 0 until n.childCount) dump(n.getChild(i), depth + 1, sb)
    }

    private fun ok(msg: String) = ExecResult(true, "✓ $msg", kind)
}
