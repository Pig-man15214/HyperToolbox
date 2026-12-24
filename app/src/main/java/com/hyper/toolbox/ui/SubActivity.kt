package com.hyper.toolbox.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.hyper.toolbox.ui.theme.HyperTheme

/**
 * 所有非首页页面都在这个 Activity 里。
 *
 * 这是 v20 修「预测动画只有重装后第一次能触发」的核心：
 *  v17~v19 是单 Activity + 自绘缩放，必须注册 OnBackAnimationCallback 才能拿到逐帧
 *  进度；而系统一旦把动画权交给应用，就不会再自己绘制 back-to-home / cross-activity
 *  预览，且窗口侧状态注销后不一定恢复 → 重装才重置。
 *
 * 拆成双 Activity 后：
 *  - 主页 → 子页：系统标准打开转场
 *  - 子页侧滑返回：系统 **cross-activity 预测动画**，后面露出的是真的 MainActivity
 *    （和 Shizuku 的「应用管理 → 主界面」一模一样），松手 finish() 回到首页
 *  - 主页侧滑返回：系统 back-to-home 动画 → 退出应用
 *
 * 全程不注册任何 OnBackInvokedCallback / OnBackAnimationCallback / BackHandler，
 * 动画完全交还系统，因此不存在「第一次之后失效」的状态可丢。
 */
class SubActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial = runCatching {
            Page.valueOf(intent?.getStringExtra("page") ?: "CAPS")
        }.getOrDefault(Page.CAPS)

        setContent {
            HyperTheme {
                SubRoot(
                    initialPage = if (initial == Page.HOME) Page.CAPS else initial,
                    onGoHome = { finish() }
                )
            }
        }
    }
}
