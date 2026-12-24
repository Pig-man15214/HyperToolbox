package com.hyper.toolbox.core

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.hyper.toolbox.HyperApplication
import com.hyper.toolbox.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * v39：能力库的「常用/最近/筛选/选项」状态。
 *
 * 图 83 说 575 条靠搜索还是慢，于是把收藏固定到顶部 + 一栏最近用过；
 * 图 85 那种 owndroid「选项」页里的「显示危险功能」也做成真开关（关了直接隐藏 DANGER 条目，
 * 不是灰掉）。全部写进 SharedPreferences，跨重启保留。
 */
object CapPrefs {

    const val MAX_FAV = 10
    const val MAX_RECENT = 10

    private const val PREF = "hyper_caps_prefs"
    private const val K_FAV = "favs"
    private const val K_RECENT = "recent"
    private const val K_DANGER = "show_danger"
    private const val K_SHORTCUT = "shortcuts"

    private val prefs get() =
        HyperApplication.ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    enum class Filter(val label: String) {
        ALL("全部"),
        EXECUTABLE("当前可执行"),
        NEED_ROOT("需要 Root"),
        DANGER("危险")
    }

    private fun loadSet(k: String): Set<String> =
        runCatching { prefs.getString(k, "").orEmpty().split('|').filter { it.isNotBlank() }.toSet() }
            .getOrDefault(emptySet())

    private fun loadList(k: String): List<String> =
        runCatching { prefs.getString(k, "").orEmpty().split('|').filter { it.isNotBlank() } }
            .getOrDefault(emptyList())

    private val _favs = MutableStateFlow(loadSet(K_FAV))
    val favs: StateFlow<Set<String>> = _favs.asStateFlow()

    private val _recent = MutableStateFlow(loadList(K_RECENT))
    val recent: StateFlow<List<String>> = _recent.asStateFlow()

    private val _showDanger = MutableStateFlow(prefs.getBoolean(K_DANGER, true))
    val showDanger: StateFlow<Boolean> = _showDanger.asStateFlow()

    private val _shortcuts = MutableStateFlow(prefs.getBoolean(K_SHORTCUT, false))
    val shortcuts: StateFlow<Boolean> = _shortcuts.asStateFlow()

    /** 过滤条不持久化：每次进能力库都回到「全部」，免得上次的选择把列表藏没了 */
    private val _filter = MutableStateFlow(Filter.ALL)
    val filter: StateFlow<Filter> = _filter.asStateFlow()

    fun setFilter(f: Filter) { _filter.value = f }

    fun toggleFav(id: String) {
        val s = _favs.value.toMutableSet()
        if (!s.add(id)) s.remove(id)
        // 最多 10 条，超了丢最早加进来的（LinkedHashSet 保序）
        val ordered = LinkedHashSet<String>()
        _favs.value.forEach { if (it != id && s.contains(it)) ordered.add(it) }
        if (s.contains(id)) ordered.add(id)
        while (ordered.size > MAX_FAV) ordered.remove(ordered.first())
        _favs.value = ordered
        prefs.edit().putString(K_FAV, ordered.joinToString("|")).apply()
    }

    fun pushRecent(id: String) {
        val l = (_recent.value.filter { it != id } + id).takeLast(MAX_RECENT)
        _recent.value = l
        prefs.edit().putString(K_RECENT, l.joinToString("|")).apply()
    }

    fun clearFavs() {
        _favs.value = emptySet()
        prefs.edit().remove(K_FAV).apply()
    }

    fun clearRecent() {
        _recent.value = emptyList()
        prefs.edit().remove(K_RECENT).apply()
    }

    fun setShowDanger(v: Boolean) {
        _showDanger.value = v
        prefs.edit().putBoolean(K_DANGER, v).apply()
    }

    fun setShortcuts(v: Boolean) {
        _shortcuts.value = v
        prefs.edit().putBoolean(K_SHORTCUT, v).apply()
        applyShortcuts(v)
    }

    /** 启动/设置变化时重放一次，防止系统重启后动态快捷方式丢失 */
    fun replayShortcuts() = applyShortcuts(_shortcuts.value)

    /**
     * 真实的桌面动态快捷方式（owndroid「快捷方式」那个开关）。
     * 指向 exported 的 MainActivity 并带 open_page，不碰 SubActivity 的 exported=false，
     * 也不影响 v20 的双 Activity 预测返回。
     */
    private fun applyShortcuts(on: Boolean) {
        val ctx = HyperApplication.ctx
        runCatching {
            if (!on) {
                ShortcutManagerCompat.removeAllDynamicShortcuts(ctx)
                return
            }
            val defs = listOf(
                Triple("ht_files", "文件管理器", PageRef.FILES),
                Triple("ht_hw", "硬件自检", PageRef.HW),
                Triple("ht_notif", "通知历史", PageRef.NOTIF_HISTORY),
                Triple("ht_vpn", "本地 VPN", PageRef.VPN)
            )
            val icons = listOf(
                android.R.drawable.ic_menu_manage,
                android.R.drawable.ic_menu_compass,
                android.R.drawable.ic_dialog_info,
                android.R.drawable.ic_menu_view
            )
            val list = defs.mapIndexed { i, (id, label, page) ->
                val it = Intent(ctx, MainActivity::class.java)
                    .setAction(Intent.ACTION_MAIN)
                    .putExtra("open_page", page.name)
                ShortcutInfoCompat.Builder(ctx, id)
                    .setShortLabel(label)
                    .setLongLabel("满血工具箱 · $label")
                    .setIcon(IconCompat.createWithResource(ctx, icons[i]))
                    .setIntent(it)
                    .build()
            }
            ShortcutManagerCompat.addDynamicShortcuts(ctx, list)
        }
    }

    /** 不直接依赖 ui 包的 Page 枚举，避免 core → ui 反向依赖 */
    private enum class PageRef { FILES, HW, NOTIF_HISTORY, VPN }

    /**
     * 统一的可视性判定：选项开关 + 过滤条 + 搜索词。
     * 「当前可执行」用最近一次身份快照判断，能一键滤掉「点了也没用」的项。
     */
    fun visible(cap: Capability, status: Map<Backend, Boolean>): Boolean {
        if (!_showDanger.value && cap.risk == Risk.DANGER) return false
        return when (_filter.value) {
            Filter.ALL -> true
            Filter.EXECUTABLE -> cap.backends.any { status[it] == true }
            Filter.NEED_ROOT -> cap.minIdentity == Identity.ROOT ||
                cap.backends.all { it == Backend.ROOT }
            Filter.DANGER -> cap.risk == Risk.DANGER || cap.risk == Risk.HIGH
        }
    }

    fun filterLabel(): String = _filter.value.label
}
