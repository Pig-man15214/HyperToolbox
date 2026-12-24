package com.hyper.toolbox.core

import com.hyper.toolbox.core.backends.DhizukuBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 身份状态的唯一来源。
 *
 * 之前首页 / 激活页每次重组都直接调 Engine.status() 和 availableCount()，
 * 后者会「234 条能力 × 7 个后端」逐个 available()，每个 available() 又是一次
 * 系统服务 IPC（Dhizuku 还带反射 + binder 包装），全压在主线程 → 界面掉帧。
 *
 * 现在：探测只在 IO 线程做一次，结果缓存成 StateFlow，UI 只读快照。
 * 刷新按钮或进入页面时显式 requestRefresh()；不再有 2.5 秒无脑轮询。
 */
data class StatusSnapshot(
    val status: Map<Backend, Boolean> = emptyMap(),
    val availableCount: Int = 0,
    /** null = 自动升级；非 null = 首页强制的那一层 */
    val forcedBackend: Backend? = null,
    val dhizukuNote: String = "",
    val dhizukuClientNote: String = "",
    val refreshing: Boolean = false,
    val updatedAt: Long = 0L
)

object StatusCenter {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(StatusSnapshot())
    val state: StateFlow<StatusSnapshot> = _state.asStateFlow()

    /** 防抖：正在刷新时不重复排队 */
    fun requestRefresh(force: Boolean = false) {
        if (_state.value.refreshing && !force) return
        scope.launch { refresh() }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        _state.value = _state.value.copy(refreshing = true)
        try {
            // 每个后端只探测一次，之后全部用这张布尔表算
            val s = Engine.computeStatus()          // 这一步会更新各后端的描述文本
            val forced = BackendPolicy.current()
            val n = Engine.computeAvailableCount(s, forced)
            DhizukuClient.refreshStatus()           // 真实 IPC 只在 IO 线程做一次
            _state.value = StatusSnapshot(
                status = s,
                availableCount = n,
                forcedBackend = forced,
                dhizukuNote = DhizukuBackend.describe(),
                dhizukuClientNote = DhizukuClient.statusCached(),
                refreshing = false,
                updatedAt = System.currentTimeMillis()
            )
        } catch (t: Throwable) {
            _state.value = _state.value.copy(refreshing = false)
        }
    }
}
