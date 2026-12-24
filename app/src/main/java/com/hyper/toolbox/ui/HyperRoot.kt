package com.hyper.toolbox.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyper.toolbox.core.NavBus
import com.hyper.toolbox.core.SceneKeepAlive

enum class Page(val label: String, val icon: String) {
    HOME("首页", "⌂"),
    CAPS("能力库", "⚙"),
    APPS("应用", "▦"),
    TERM("终端", "❯"),
    SETUP("激活", "✦"),
    /** 文件 / VPN / 硬件 / 通知历史 都只从首页快捷入口、能力库、应用详情进，不占底部导航 */
    FILES("文件", "▤"),
    VPN("VPN", "◈"),
    HW("硬件自检", "🔧"),
    NOTIF_HISTORY("通知历史", "🔔"),
    SCENE("曲线 / 监视器", "📈"),
    ENV("Root 环境检测", "🔍"),
    SECPOL("Seccomp 策略", "🛡"),
    /** v61：山寨机验机页，只从首页快捷入口 + 能力库 sz.open_ui 进 */
    SZ("山寨机验机", "👁"),
    /** v64：内核调校页，只从首页快捷入口 + 能力库 tune.open_ui 进 */
    TUNE("内核调校", "🎛")
}

/**
 * 底部导航：主页和子页共用一份，保证视觉与选中态一致。
 *
 * v34：FILES 从底栏移除（6 项在手机上太挤）。文件管理器仍在 Page 枚举里，
 * 由首页快捷入口、能力库 `file.open_ui`、应用详情「在文件管理器打开」三处进入：
 *  - 首页 → MainActivity.startActivity(SubActivity, page=FILES)
 *  - 能力库 / 应用详情 → NavBus.go("FILES") 在 SubActivity 内部切页
 * 进到 FILES 页时这 5 项都不选中，用顶部「←」或系统侧滑回主界面。
 */
@Composable
private fun MainNav(selected: Page, onSelect: (Page) -> Unit) {
    NavigationBar {
        Page.entries.filter {
            it != Page.VPN && it != Page.FILES && it != Page.HW &&
                it != Page.NOTIF_HISTORY && it != Page.SCENE && it != Page.ENV &&
                it != Page.SECPOL && it != Page.SZ && it != Page.TUNE
        }.forEach { p ->
            NavigationBarItem(
                selected = selected == p,
                onClick = { onSelect(p) },
                icon = { Text(p.icon, style = MaterialTheme.typography.titleLarge) },
                label = { Text(p.label, style = MaterialTheme.typography.labelSmall) }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolboxTopBar(
    sub: Boolean,
    onGoHome: () -> Unit,
    onSettings: (() -> Unit)? = null
) {
    TopAppBar(
        title = { AutoSizeTitleText("满血工具箱 · Android 15") },
        // M3 的 navigationIcon 是非空 @Composable () -> Unit，不能传 null；
        // 首页就渲染空内容（等价于默认值），子页才画返回箭头。
        navigationIcon = {
            if (sub) {
                IconButton(onClick = onGoHome) {
                    Text("←", style = MaterialTheme.typography.titleLarge)
                }
            }
        },
        actions = {
            // v46：首页右上角 ⚙，收纳「显示危险功能 / 桌面快捷方式 / 主页元素显隐」。
            // 子页面不传 onSettings，保持干净。
            if (onSettings != null) {
                IconButton(onClick = onSettings) {
                    Text("⚙", style = MaterialTheme.typography.titleMedium)
                }
            }
            Text(
                "by 自己搓的",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(end = 12.dp)
            )
        }
    )
}

/**
 * v47：只给 TopAppBar 标题做自动缩放。
 *
 * 「满血工具箱 · Android 15」在窄屏 + 右上角 ⚙ / by 文字挤压时，会把末尾的
 * 「15」折到第二行。这里用 TextMeasurer 量「不换行时的自然宽度」，按实际可用
 * 宽度逐档缩小字号，强制单行；不动标题文字、不动 TopAppBar 其它部分。
 * 比 onTextLayout 回调稳定：不会在组合里反复触发重组，也不会被 ellipsis 误判。
 */
@Composable
private fun AutoSizeTitleText(text: String) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val base = MaterialTheme.typography.titleLarge
        val availPx = constraints.maxWidth
        val fontSize = remember(text, availPx, base) {
            var sizeSp = base.fontSize.value
            var guard = 0
            while (guard < 24 && sizeSp > 12f) {
                val w = measurer.measure(
                    text = AnnotatedString(text),
                    style = base.copy(fontSize = sizeSp.sp),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                ).size.width
                if (w <= availPx) break
                sizeSp *= 0.94f
                guard++
            }
            sizeSp.sp
        }
        Text(
            text = text,
            style = base.copy(fontSize = fontSize),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 主界面 Activity 的根。这里**不做任何返回拦截** —— 侧滑时系统自己画
 * back-to-home 预览，松手退出应用。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeRoot(onOpen: (Page) -> Unit) {
    val ctx = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    // v43：ADB 守护用 am start 把 App 拉回前台，或系统绑定服务重连时，在这里续上曲线采样。
    LaunchedEffect(Unit) { SceneKeepAlive.resumeIfNeeded(ctx) }
    Scaffold(
        topBar = { ToolboxTopBar(sub = false, onGoHome = {}, onSettings = { showSettings = true }) },
        bottomBar = {
            MainNav(selected = Page.HOME) { p ->
                if (p != Page.HOME) onOpen(p)
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            HomeScreen(onNavigate = onOpen)
        }
    }
    if (showSettings) {
        HomeSettingsDialog(onDismiss = { showSettings = false })
    }
}

/**
 * 子页面 Activity 的根。同样**不注册任何返回回调**：系统做 cross-activity
 * 预测动画，露出后面的 MainActivity，松手直接 finish() 回首页。
 *
 * NavBus 只在这里收集（能力库里的「打开本地 VPN 防火墙页 ⭐」等内部跳转），
 * MainActivity 不收集，避免同一次事件被两个 Activity 同时处理。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubRoot(initialPage: Page, onGoHome: () -> Unit) {
    var page by remember { mutableStateOf(initialPage) }

    LaunchedEffect(Unit) {
        NavBus.events.collect { p ->
            if (p == "HOME") onGoHome()
            else page = runCatching { Page.valueOf(p) }.getOrDefault(page)
        }
    }

    Scaffold(
        topBar = { ToolboxTopBar(sub = true, onGoHome = onGoHome) },
        bottomBar = {
            MainNav(selected = page) { p ->
                if (p == Page.HOME) onGoHome() else page = p
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (page) {
                Page.CAPS -> CapabilitiesScreen()
                Page.APPS -> AppsScreen()
                Page.TERM -> TerminalScreen()
                Page.SETUP -> SetupScreen()
                Page.FILES -> FileManagerScreen()
                Page.VPN -> VpnScreen(onBack = onGoHome)
                Page.HW -> HardwareScreen()
                Page.NOTIF_HISTORY -> NotifHistoryScreen()
                Page.SCENE -> SceneScreen()
                Page.ENV -> RootCheckScreen()
                Page.SECPOL -> SeccompPolicyScreen()
                Page.SZ -> ShanZhaiScreen()
                Page.TUNE -> DeviceTuneScreen()
                Page.HOME -> CapabilitiesScreen()
            }
        }
    }
}
