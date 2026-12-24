package com.hyper.toolbox.core

import android.content.Context
import com.hyper.toolbox.HyperApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 【v26】每条能力单独指定「执行方式」，覆盖首页的全局后端策略。
 *
 * 之前只有 BackendPolicy（一把总闸）：选了「强制 Dhizuku」，全 app 436 条能力
 * 都只走那一层。而玩机工具里常见的是「动作 × 后端」矩阵——「强行停止」固定用
 * Shizuku、「暂停」固定用 Dhizuku、「隐藏」固定用设备所有者，各管各的。
 *
 * 取值（按 cap.id 存进 SharedPreferences，跨重启保留）：
 *   - 无记录 / GLOBAL  → 跟随首页全局策略（全局自动或全局强制）
 *   - AUTO              → 这条能力强制走自己的自动升级链，忽略全局强制
 *   - INSULAR           → 炼妖壶/Insular 工作资料方式：走 shell，对指定用户执行
 *   - Backend.name      → 这条能力强制只用该后端，不升级不降级
 *
 * UI 收集 overrides 这个 StateFlow，改完立刻重组；Engine 用同步 get() 读。
 */
object CapBackendPrefs {

    private const val PREF = "hyper_cap_backend"
    private const val PREFIX = "cap_"

    const val GLOBAL = "GLOBAL"
    const val AUTO = "AUTO"
    const val INSULAR = "INSULAR"

    private val prefs get() =
        HyperApplication.ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private val _overrides: MutableStateFlow<Map<String, String>> =
        MutableStateFlow(runCatching { loadAll() }.getOrDefault(emptyMap()))
    val overrides: StateFlow<Map<String, String>> = _overrides.asStateFlow()

    private fun loadAll(): Map<String, String> =
        prefs.all.entries.mapNotNull { (k, v) ->
            if (k.startsWith(PREFIX) && v is String) k.removePrefix(PREFIX) to v else null
        }.toMap()

    /** 同步读取，Engine 在 IO 线程调用 */
    fun get(capId: String): String = _overrides.value[capId] ?: GLOBAL

    fun set(capId: String, value: String) {
        val next = if (value == GLOBAL) {
            _overrides.value - capId
        } else {
            _overrides.value + (capId to value)
        }
        _overrides.value = next
        runCatching {
            prefs.edit().apply {
                if (value == GLOBAL) remove(PREFIX + capId)
                else putString(PREFIX + capId, value)
                apply()
            }
        }
        StatusCenter.requestRefresh(force = true)
    }

    fun clearAll() {
        _overrides.value = emptyMap()
        runCatching { prefs.edit().clear().apply() }
        StatusCenter.requestRefresh(force = true)
    }

    /** 人类可读的当前方式，给执行弹窗 / 能力列表显示 */
    fun label(value: String): String = when (value) {
        GLOBAL -> "跟随全局策略"
        AUTO -> "本能力自动选择（低权限优先，失败升级）"
        INSULAR -> "炼妖壶 / Insular（工作资料用户）"
        else -> runCatching { "强制 · " + BackendPolicy.shortLabel(Backend.valueOf(value)) }
            .getOrDefault("跟随全局策略")
    }

    /**
     * 一条能力在下拉里能选哪些方式。
     * 后端只列真正能跑这条能力的（用 Engine 的 canHandleForced 判定），
     * 免得选了「强制 · 通知使用权」结果弹窗说没有执行素材。
     */
    fun choices(cap: Capability): List<Pair<String, String>> = buildList {
        add(GLOBAL to label(GLOBAL))
        add(AUTO to label(AUTO))
        Engine.eligibleBackends(cap).forEach { b ->
            add(b.name to label(b.name))
        }
        add(INSULAR to label(INSULAR))
    }

    fun hasOverrides(): Boolean = _overrides.value.isNotEmpty()
    fun count(): Int = _overrides.value.size
}
