package com.hyper.toolbox.receivers

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * 仅在用户在系统设置里主动启用后才会连接。
 * 本服务不后台偷偷执行动作：所有操作都来自「自动化与无障碍」页面里用户点击的能力。
 */
class HyperAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: HyperAccessibilityService? = null
        @Volatile
        var lastEvent: String = ""
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        // v43 保活第三级：系统自动重绑本服务时，若耗电记录还在就就地恢复采样
        com.hyper.toolbox.core.SceneKeepAlive.resumeIfNeeded(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        lastEvent = "${event.eventType} pkg=${event.packageName} class=${event.className}"
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }
}
