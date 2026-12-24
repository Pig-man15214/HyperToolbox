package com.hyper.toolbox.core

import android.content.Context
import com.hyper.toolbox.HyperApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** 终端页的一条快捷命令：label 只用于显示，cmd 才是点一下填进输入框的内容 */
data class QuickCmd(val id: String, val label: String, val cmd: String)

/**
 * 快捷命令不再写死在代码里。用 SharedPreferences 存一份 JSON 数组，
 * 支持添加 / 编辑 / 删除 / 排序 / 恢复默认，跨重启保留。
 */
object QuickCmdStore {

    private const val PREF = "hyper_quick_cmds"
    private const val KEY = "items"

    private val prefs get() =
        HyperApplication.ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    val defaults: List<QuickCmd> = listOf(
        QuickCmd("q1", "id", "id"),
        QuickCmd("q2", "pm list packages -3", "pm list packages -3"),
        QuickCmd("q3", "getprop ro.build.version.sdk", "getprop ro.build.version.sdk"),
        QuickCmd("q4", "dumpsys -l", "dumpsys -l"),
        QuickCmd("q5", "cmd -l", "cmd -l"),
        QuickCmd("q6", "settings get global airplane_mode_on", "settings get global airplane_mode_on")
    )

    private fun encode(list: List<QuickCmd>): String = JSONArray().apply {
        list.forEach {
            put(JSONObject().put("id", it.id).put("label", it.label).put("cmd", it.cmd))
        }
    }.toString()

    private fun decode(raw: String?): List<QuickCmd> {
        if (raw.isNullOrBlank()) return defaults
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").ifBlank { "c$i" }
                val label = o.optString("label")
                val cmd = o.optString("cmd")
                if (label.isBlank() && cmd.isBlank()) null else QuickCmd(id, label, cmd)
            }
        }.getOrDefault(defaults)
    }

    private val _items = MutableStateFlow(decode(runCatching { prefs.getString(KEY, null) }.getOrDefault(null)))
    val items: StateFlow<List<QuickCmd>> = _items.asStateFlow()

    private fun commit(list: List<QuickCmd>) {
        _items.value = list
        runCatching { prefs.edit().putString(KEY, encode(list)).apply() }
    }

    fun add(label: String, cmd: String) {
        val l = label.trim().ifBlank { cmd.trim().take(40) }
        val c = cmd.trim()
        if (c.isBlank()) return
        commit(_items.value + QuickCmd("c_${System.currentTimeMillis()}", l, c))
    }

    fun update(id: String, label: String, cmd: String) {
        val c = cmd.trim()
        if (c.isBlank()) return
        commit(_items.value.map {
            if (it.id == id) it.copy(label = label.trim().ifBlank { c.take(40) }, cmd = c) else it
        })
    }

    fun remove(id: String) = commit(_items.value.filter { it.id != id })

    fun move(id: String, up: Boolean) = moveBy(id, if (up) -1 else 1)

    /** 拖拽排序：把 id 往正/负方向挪 |delta| 格，越界自动夹住 */
    fun moveBy(id: String, delta: Int) {
        if (delta == 0) return
        val list = _items.value.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        val j = (i + delta).coerceIn(0, list.size - 1)
        if (j == i) return
        val item = list.removeAt(i)
        list.add(j, item)
        commit(list)
    }

    fun reset() = commit(defaults)

    fun clear() = commit(emptyList())
}
