package com.hyper.toolbox.core

import androidx.compose.runtime.mutableStateOf

/**
 * v20 起这里只是「预测式返回」的诊断展示数据，不参与任何返回处理。
 *
 * 历史教训（v17→v19）：为了在单 Activity 里自绘缩放动画，先后用过
 * PredictiveBackHandler、AndroidX OnBackPressedCallback 的四方法覆写、
 * 平台 OnBackAnimationCallback。后两者一旦注册，系统就把动画权交给应用，
 * 不再自己绘制 back-to-home / cross-activity 预览；而且系统窗口侧会记住
 * 「这个窗口注册过动画回调」，注销后不一定恢复 —— 这正是「重装的第一次能
 * 触发、之后再也不触发、清数据没用」的原因。
 *
 * v20 改成双 Activity：动画 100% 由系统画，应用不注册任何动画回调，
 * 也不消费逐帧事件。下面这些计数预期恒为 0，是**正常**的，不是失效。
 */
object BackGesture {

    /** 自定义动画回调是否注册。恒 false 才是正确状态 */
    val animationCallbackRegistered = mutableStateOf(false)

    /** 当前架构说明，诊断卡片直接显示 */
    val architecture = mutableStateOf("双 Activity · 系统原生跨页动画")

    val started = mutableStateOf(0)
    val progressed = mutableStateOf(0)
    val cancelled = mutableStateOf(0)
    val invoked = mutableStateOf(0)

    fun resetCounters() {
        started.value = 0
        progressed.value = 0
        cancelled.value = 0
        invoked.value = 0
    }
}
