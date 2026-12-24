package com.hyper.toolbox.core

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 子页面 Activity 内部的跳页总线（能力库的「打开本地 VPN 防火墙页 ⭐」等）。
 *
 * v20 起只有 SubActivity 收集：MainActivity 不收集，避免同一次事件被两个
 * Activity 同时处理。发 "HOME" 时 SubActivity 直接 finish()，由系统画
 * cross-activity 预测返回动画露回主界面。
 */
object NavBus {

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val events: SharedFlow<String> = _events.asSharedFlow()

    fun go(page: String) {
        _events.tryEmit(page)
    }

    /**
     * v63：从验机页等子页跳到能力库时预填搜索词。
     * 带自增 token，连点同一个入口也能重新触发 LaunchedEffect。
     */
    private val _capsQuery = MutableStateFlow(0 to "")
    val capsQuery: StateFlow<Pair<Int, String>> = _capsQuery.asStateFlow()

    fun goCaps(query: String) {
        val t = _capsQuery.value.first + 1
        _capsQuery.value = t to query
        go("CAPS")
    }
}
