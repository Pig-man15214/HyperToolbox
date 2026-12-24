package com.hyper.toolbox.core

import android.content.Context
import com.hyper.toolbox.HyperApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * v46：首页右上角「⚙ 设置」里「主页自定义显示的元素」。
 *
 * 之前首页堆了 9 块卡片（能力盘点 / 后端策略 / 外观 / 预测返回诊断 / 身份梯子 /
 * 用户控制自救 / 快捷入口 / 收藏最近 / 底部提示），滚动半天。现在每块都能单独关，
 * 身份梯子还额外支持「展开 / 收起」。全部落 SharedPreferences，跨重启保留。
 */
object HomePrefs {

    private const val PREF = "hyper_home_prefs_v46"
    private const val K_IDENTITY_EXPANDED = "identity_expanded"

    /** 每项默认是否显示；诊断类 / 外观类默认收进设置，首页只留真正常用的 */
    enum class Block(val key: String, val label: String, val hint: String, val defaultOn: Boolean) {
        OVERVIEW("overview", "能力盘点 / 状态概览", "总条数、可执行数、状态更新时间", true),
        POLICY("policy", "执行后端策略", "总闸与能力级覆盖提示", true),
        FAV_RECENT("fav_recent", "⭐ 收藏 / 最近使用", "首页预览 + 独立 Activity 入口", true),
        RESCUE("rescue", "🛡 用户控制自救", "v45 崩溃自动解除结果与手动按钮", true),
        SHORTCUTS("shortcuts", "快捷入口", "能力库 / 文件 / VPN / 曲线等按钮", true),
        IDENTITY("identity", "身份梯子", "8 级身份的可用状态，可折叠", true),
        APPEARANCE("appearance", "外观（动态取色 / 深色）", "Material You 开关与配色预览", false),
        PREDICTIVE("predictive", "预测式返回诊断", "架构说明与逐帧计数", false),
        FOOTNOTE("footnote", "底部安全提示", "Shizuku / Dhizuku 授权提醒", false)
    }

    private val prefs get() =
        HyperApplication.ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private val _visible = MutableStateFlow(loadVisible())
    val visible: StateFlow<Map<String, Boolean>> = _visible.asStateFlow()

    private val _identityExpanded = MutableStateFlow(
        prefs.getBoolean(K_IDENTITY_EXPANDED, false)
    )
    val identityExpanded: StateFlow<Boolean> = _identityExpanded.asStateFlow()

    private fun loadVisible(): Map<String, Boolean> =
        Block.entries.associate { b ->
            b.key to prefs.getBoolean(b.key, b.defaultOn)
        }

    fun isOn(b: Block): Boolean = _visible.value[b.key] ?: b.defaultOn

    fun set(b: Block, on: Boolean) {
        _visible.value = _visible.value + (b.key to on)
        prefs.edit().putBoolean(b.key, on).apply()
    }

    fun setIdentityExpanded(v: Boolean) {
        _identityExpanded.value = v
        prefs.edit().putBoolean(K_IDENTITY_EXPANDED, v).apply()
    }

    /** 设置页的「恢复默认」：只重置首页显隐，不碰收藏 / 危险功能 / 快捷方式等其它偏好 */
    fun reset() {
        _visible.value = Block.entries.associate { it.key to it.defaultOn }
        _identityExpanded.value = false
        prefs.edit().clear().apply()
    }
}
