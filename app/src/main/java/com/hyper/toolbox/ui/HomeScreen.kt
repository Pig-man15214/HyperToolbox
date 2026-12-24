package com.hyper.toolbox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.content.Intent
import android.os.Build
import com.hyper.toolbox.core.BackGesture
import com.hyper.toolbox.core.CapPrefs
import com.hyper.toolbox.core.Capability
import com.hyper.toolbox.core.HomePrefs
import com.hyper.toolbox.core.Risk
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.BackendPolicy
import com.hyper.toolbox.core.CapabilityRegistry
import com.hyper.toolbox.core.Engine
import com.hyper.toolbox.core.Identity
import com.hyper.toolbox.core.SceneKeepAlive
import com.hyper.toolbox.core.SceneStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.hyper.toolbox.core.StatusCenter
import com.hyper.toolbox.core.DarkMode
import com.hyper.toolbox.core.ThemePrefs
import com.hyper.toolbox.ui.theme.supportsDynamicColor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun homeOn(cfg: Map<String, Boolean>, b: HomePrefs.Block): Boolean =
    cfg[b.key] ?: b.defaultOn

private fun backendOf(i: Identity): Backend = when (i) {
    Identity.SDK -> Backend.SDK
    Identity.SETTINGS -> Backend.SETTINGS
    Identity.ACCESSIBILITY -> Backend.ACCESSIBILITY
    Identity.NOTIF -> Backend.NOTIF
    Identity.ADMIN -> Backend.ADMIN
    Identity.DHIZUKU -> Backend.DHIZUKU
    Identity.SHIZUKU -> Backend.SHIZUKU
    Identity.ROOT -> Backend.ROOT
}

@Composable
fun HomeScreen(onNavigate: (Page) -> Unit) {
    val snap by StatusCenter.state.collectAsState()
    val forced by BackendPolicy.forced.collectAsState()
    val dynamicColor by ThemePrefs.dynamicColor.collectAsState()
    val darkMode by ThemePrefs.darkMode.collectAsState()
    val status = snap.status
    var showPolicy by remember { mutableStateOf(false) }
    // v50：能力盘点里「哪条跑不了」的自查弹窗
    var showUnavailable by remember { mutableStateOf(false) }

    // v46：右上角 ⚙ 设置控制首页各卡片显隐；身份梯子可折叠
    val cfg by HomePrefs.visible.collectAsState()
    val identityExpandedPref by HomePrefs.identityExpanded.collectAsState()
    var identityOpen by remember(identityExpandedPref) { mutableStateOf(identityExpandedPref) }

    // v46：收藏 / 最近使用直接放首页，平铺预览，点「打开」进独立 Activity
    val favs by CapPrefs.favs.collectAsState()
    val recent by CapPrefs.recent.collectAsState()
    val showDanger by CapPrefs.showDanger.collectAsState()
    var favSelected by remember { mutableStateOf<Capability?>(null) }
    val actCtx = LocalContext.current
    val allById = remember { CapabilityRegistry.all.associateBy { it.id } }
    // v50：只读状态布尔表算差额明细，零 IPC（慢的是 available() 的探测，不在这里）
    val unavailable = remember(snap, forced) {
        Engine.computeUnavailable(snap.status, forced)
    }

    LaunchedEffect(Unit) { StatusCenter.requestRefresh() }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        if (homeOn(cfg, HomePrefs.Block.OVERVIEW)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("能力盘点", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "已登记 ${CapabilityRegistry.all.size} 条控制面，分 ${CapabilityRegistry.groups.size} 组",
                    style = MaterialTheme.typography.headlineSmall
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (forced == null)
                        "当前身份组合下可执行 ${snap.availableCount} 条"
                    else
                        "强制「${BackendPolicy.shortLabel(forced)}」下可执行 ${snap.availableCount} 条",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                if (unavailable.isNotEmpty()) {
                    TextButton(onClick = { showUnavailable = true }) {
                        Text(
                            "其中 ${unavailable.size} 条当前身份跑不了 · 点这看是哪条",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFC78600)
                        )
                    }
                }
                if (snap.updatedAt > 0L) {
                    val t = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(snap.updatedAt))
                    Text("状态更新于 $t", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "默认低权限优先；某一级执行失败会自动升级到下一级，直到成功。",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        }

        // v50：把「616 条里只能执行 615 条」的差额变成可自查的明细，
        // 顺带说清 8/8 与 DO 后端不是同一套计数，免得每次都靠猜。
        if (showUnavailable) {
            AlertDialog(
                onDismissRequest = { showUnavailable = false },
                title = { Text("当前跑不了的 ${unavailable.size} 条") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            "「已激活 8/8」是身份梯子的 8 级；「设备所有者(DO)」是从 Dhizuku " +
                                "拆出来的第 9 个后端，要求本应用自己被设为设备所有者 / 资料所有者，" +
                                "不计入梯子，也不会被 Root 顶替——每条能力只按自己声明的后端列表判定。",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(8.dp))
                        if (unavailable.isEmpty()) {
                            Text("✓ 当前全部可执行", color = Color(0xFF2E7D32))
                        } else unavailable.forEach { (cap, why) ->
                            Text("• ${cap.title}", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "  ${cap.id} · ${cap.group}",
                                style = MaterialTheme.typography.labelSmall, color = Color.Gray
                            )
                            Text("  原因：$why", style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showUnavailable = false }) { Text("关闭") }
                }
            )
        }

        if (homeOn(cfg, HomePrefs.Block.FAV_RECENT)) {
        // ---- v46：收藏 / 最近使用直接放首页（平铺，不折叠）+ 独立 Activity 入口 ----
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "⭐ 收藏 / 🕒 最近使用",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        actCtx.startActivity(Intent(actCtx, FavoritesActivity::class.java))
                    }) { Text("打开 →") }
                }
                val previewFav = remember(favs, showDanger) {
                    favs.mapNotNull { allById[it] }
                        .filter { showDanger || it.risk != Risk.DANGER }.take(3)
                }
                val previewRecent = remember(recent, showDanger) {
                    recent.asReversed().mapNotNull { allById[it] }
                        .filter { showDanger || it.risk != Risk.DANGER }.take(3)
                }
                if (previewFav.isEmpty() && previewRecent.isEmpty()) {
                    Text(
                        "还没有收藏或执行记录。去「能力库」点条目右边的 ☆，或点「打开」看完整说明。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )
                }
                previewFav.forEach { cap -> HomeCapLine("★", cap) { favSelected = cap } }
                previewRecent.forEach { cap -> HomeCapLine("🕒", cap) { favSelected = cap } }
                Spacer(Modifier.height(6.dp))
                Text(
                    "收藏 ${favs.size}/${CapPrefs.MAX_FAV} · 最近 ${recent.size}/${CapPrefs.MAX_RECENT}" +
                        " · 完整列表在独立页面，不占能力库",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
            }
        }
        favSelected?.let { cap ->
            ExecutorDialog(cap = cap, initialArgs = emptyMap(), onDismiss = { favSelected = null })
        }
        }

        if (homeOn(cfg, HomePrefs.Block.POLICY)) {
        // ── 强制后端策略 ──
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("执行后端策略", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (forced == null)
                        "当前：自动选择（失败逐级升级）"
                    else
                        "当前：强制「${BackendPolicy.shortLabel(forced)}」（不降级、不升级，失败直接报错）",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (forced == null) MaterialTheme.colorScheme.primary else Color(0xFFC78600)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "选择会写入本地配置，跨重启保留。终端页有自己的 Shizuku / Root 按钮，属于本页临时指定，不受这里影响。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
                Spacer(Modifier.height(4.dp))
                val capOverrides by com.hyper.toolbox.core.CapBackendPrefs.overrides.collectAsState()
                Text(
                    "这是全 app 总闸。每条能力还能在「能力库 → 点开执行弹窗 → 执行方式」里单独指定" +
                        "（设备所有者 / Dhizuku / Shizuku / Root / 炼妖壶·Insular），优先级高于这里。" +
                        if (capOverrides.isNotEmpty()) "当前已有 ${capOverrides.size} 条能力单独设置过。" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = { showPolicy = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("更改后端策略")
                }
            }
        }

        }

        if (homeOn(cfg, HomePrefs.Block.APPEARANCE)) {
        // ── 外观：Material You 动态取色 + 深色模式 ──
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("外观", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Material 3 会从系统壁纸 / 主题色生成整套配色；开关一改，本页立刻换色，配置跨重启保留。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
                Spacer(Modifier.height(10.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("跟随系统主题色（Material You）", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (!supportsDynamicColor) "当前系统低于 Android 12，不支持动态取色"
                            else if (dynamicColor) "已开启：primary / surface / 按钮都取自系统"
                            else "已关闭：使用工具箱自带的蓝色配色",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (dynamicColor && supportsDynamicColor)
                                MaterialTheme.colorScheme.primary else Color.Gray
                        )
                    }
                    Spacer(Modifier.size(8.dp))
                    Switch(
                        checked = dynamicColor && supportsDynamicColor,
                        onCheckedChange = { ThemePrefs.setDynamicColor(it) },
                        enabled = supportsDynamicColor
                    )
                }

                Spacer(Modifier.height(10.dp))
                Text("深色模式", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DarkMode.entries.forEach { m ->
                        val selected = darkMode == m
                        if (selected) {
                            Button(
                                onClick = { ThemePrefs.setDarkMode(m) },
                                modifier = Modifier.weight(1f).height(38.dp)
                            ) {
                                Text("● ${m.label}", style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1)
                            }
                        } else {
                            TextButton(
                                onClick = { ThemePrefs.setDarkMode(m) },
                                modifier = Modifier.weight(1f).height(38.dp)
                            ) {
                                Text(m.label, style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1)
                            }
                        }
                    }
                }
                Text(
                    "默认「跟随系统」，也就是之前那套自动切深色的行为；手动选浅色/深色会覆盖它。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )

                Spacer(Modifier.height(10.dp))
                Text("当前配色预览", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val cs = MaterialTheme.colorScheme
                    listOf(
                        "主色" to cs.primary,
                        "次色" to cs.secondary,
                        "强调" to cs.tertiary,
                        "表面" to cs.surface
                    ).forEach { (name, c) ->
                        Column(
                            Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .background(c, RoundedCornerShape(8.dp))
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(name, style = MaterialTheme.typography.labelSmall,
                                color = Color.Gray)
                        }
                    }
                }
            }
        }

        }

        if (homeOn(cfg, HomePrefs.Block.PREDICTIVE)) {
        // ── 预测式返回：v20 已把动画完全交还系统 ──
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("预测式返回", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "API ${Build.VERSION.SDK_INT} · ${BackGesture.architecture.value}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "自定义动画回调：${if (BackGesture.animationCallbackRegistered.value) "⚠ 已注册" else "○ 无（正确）"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (BackGesture.animationCallbackRegistered.value)
                        Color(0xFFD32F2F) else Color(0xFF2E9E5B)
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "v20 起子页面是独立 Activity，动画由系统绘制，应用不再注册任何 " +
                        "OnBackAnimationCallback / BackHandler。进「能力库」或「VPN」后从左 / 右边缘侧滑，" +
                        "应看到主界面从后面露出（和 Shizuku 的跨页动画一致），松手回首页；" +
                        "在首页侧滑则是系统的返回桌面预览。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "逐帧事件现在由系统内部处理，不发给应用，所以下面的计数恒为 0 —— 这是正常的，不是失效。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
                Text(
                    "started ${BackGesture.started.value} · progressed ${BackGesture.progressed.value} · " +
                        "cancelled ${BackGesture.cancelled.value} · invoked ${BackGesture.invoked.value}  ",
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        }

        if (homeOn(cfg, HomePrefs.Block.IDENTITY)) {
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "身份梯子（越往下能力越强，风险越高）",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.size(8.dp))
            Button(
                onClick = { StatusCenter.requestRefresh() },
                enabled = !snap.refreshing,
                modifier = Modifier.height(42.dp)
            ) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = "刷新身份状态",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.size(6.dp))
                Text(if (snap.refreshing) "刷新中" else "刷新", maxLines = 1)
            }
        }
        Spacer(Modifier.height(8.dp))
        val okCount = Identity.entries.count { status[backendOf(it)] == true }
        if (!identityOpen) {
            Button(onClick = { identityOpen = true }, modifier = Modifier.fillMaxWidth()) {
                Text("已激活 $okCount/${Identity.entries.size} 级身份 · 点开展开梯子")
            }
        } else {
            TextButton(onClick = { identityOpen = false }, modifier = Modifier.fillMaxWidth()) {
                Text("▲ 收起身份梯子")
            }
        Identity.entries.forEach { id ->
            val ok = status[backendOf(id)] == true
            Card(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            ) {
                Row(
                    Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (ok) "●" else "○",
                        color = if (ok) Color(0xFF2E9E5B) else Color.Gray,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.size(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(id.label, style = MaterialTheme.typography.bodyLarge)
                        Text(id.hint, style = MaterialTheme.typography.bodySmall)
                        if (id == Identity.DHIZUKU && snap.dhizukuNote.isNotBlank()) {
                            Text(snap.dhizukuNote, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (forced == backendOf(id)) {
                        Text("★ 强制", style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFC78600))
                        Spacer(Modifier.size(6.dp))
                    }
                    Text("L${id.level}", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        }
        }

        if (homeOn(cfg, HomePrefs.Block.RESCUE)) {
        // ---- v45：用户控制自救（常显，保证自动解除失败时仍有手动入口）----
        val ucCtx = com.hyper.toolbox.HyperApplication.ctx
        var ucNote by remember { mutableStateOf(SceneStore.ucNote(ucCtx)) }
        var ucBusy by remember { mutableStateOf(false) }
        var ucResult by remember { mutableStateOf("") }
        LaunchedEffect(Unit) {
            // Application 的自检延迟 1.2s，这里轮询把结果刷出来
            while (true) { delay(1600); ucNote = SceneStore.ucNote(ucCtx) }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text("🛡 用户控制自救", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Text(
                    "耗电曲线会用 DO 把本应用禁控保活；若上次崩溃没撤销，" +
                        "设置里会强停不了 / 清不了数据 / 卸载不了。打开 App 会自动解除，失败可用下面按钮。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (ucNote.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(ucNote, style = MaterialTheme.typography.bodySmall,
                        color = if (ucNote.startsWith("⚠")) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        ucBusy = true
                        CoroutineScope(Dispatchers.IO).launch {
                            val out = runCatching { SceneKeepAlive.unlockSelf(ucCtx) }
                                .fold(
                                    onSuccess = { r -> (if (r.ok) "✓ " else "✗ ") + r.output },
                                    onFailure = { "✗ ${it.javaClass.simpleName}: ${it.message}" }
                                )
                            withContext(Dispatchers.Main) {
                                ucResult = out
                                ucNote = SceneStore.ucNote(ucCtx)
                                ucBusy = false
                            }
                        }
                    },
                    enabled = !ucBusy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (ucBusy) "正在解除…" else "★ 一键解除本应用用户控制（保留其它包）") }
            }
        }
        if (ucResult.isNotBlank()) {
            AlertDialog(
                onDismissRequest = { ucResult = "" },
                title = { Text("解除结果") },
                text = { Text(ucResult) },
                confirmButton = { TextButton(onClick = { ucResult = "" }) { Text("关闭") } }
            )
        }

        }

        if (homeOn(cfg, HomePrefs.Block.SHORTCUTS)) {
        Spacer(Modifier.height(16.dp))
        Text("快捷入口", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onNavigate(Page.CAPS) }, modifier = Modifier.weight(1f)) { Text("能力库") }
            Button(onClick = { onNavigate(Page.APPS) }, modifier = Modifier.weight(1f)) { Text("应用") }
            Button(onClick = { onNavigate(Page.TERM) }, modifier = Modifier.weight(1f)) { Text("终端") }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onNavigate(Page.CAPS) }, modifier = Modifier.fillMaxWidth()) {
            Text("⌨ 按键模拟（返回 / 主页 / 多任务 / 锁屏 / 音量 / 截屏…）")
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onNavigate(Page.FILES) }, modifier = Modifier.fillMaxWidth()) {
            Text("📂 文件管理器（Shizuku / Root 浏览 /data/data）")
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onNavigate(Page.VPN) }, modifier = Modifier.fillMaxWidth()) {
            Text("◈ 本地 VPN 防火墙（域名黑名单 / 按应用断网）")
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onNavigate(Page.HW) }, modifier = Modifier.fillMaxWidth()) {
            Text("🔧 硬件自检（传感器 / 坏点 / 触摸 / 振动 / 指纹 / NFC）")
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onNavigate(Page.NOTIF_HISTORY) }, modifier = Modifier.fillMaxWidth()) {
            Text("🔔 通知历史（按应用筛选 / 搜索 / 复制）")
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onNavigate(Page.SCENE) }, modifier = Modifier.fillMaxWidth()) {
            Text("📈 充电 / 耗电曲线 · 六个监视器 · 后台应用")
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onNavigate(Page.ENV) }, modifier = Modifier.fillMaxWidth()) {
            Text("🔍 Root 环境检测（200 项 · 常驻 / 临时痕迹）")
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onNavigate(Page.SECPOL) }, modifier = Modifier.fillMaxWidth()) {
            Text("🛡 Seccomp 策略编辑（备份 / dry-run / 可回滚）")
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onNavigate(Page.SZ) }, modifier = Modifier.fillMaxWidth()) {
            Text("👁 山寨机真实配置读取（白眼式 · 三列交叉）")
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onNavigate(Page.TUNE) }, modifier = Modifier.fillMaxWidth()) {
            Text("🎛 内核调校（UART / build.prop / CPU·GPU 频率 / 调度器 / 温控）")
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onNavigate(Page.SETUP) }, modifier = Modifier.fillMaxWidth()) {
            Text("去「激活引导」开启更高身份")
        }
        }

        if (homeOn(cfg, HomePrefs.Block.FOOTNOTE)) {
        Spacer(Modifier.height(12.dp))
        Text(
            "提示：这是能力盘点工具，不是攻击工具。Shizuku 授权 = 交出 ADB shell；" +
                "Dhizuku 授权 = 交出整机管理权。只给可信来源、只在你自己的设备上用。",
            style = MaterialTheme.typography.bodySmall
        )
        }

    }

    if (showPolicy) {
        AlertDialog(
            onDismissRequest = { showPolicy = false },
            title = { Text("执行后端策略") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        "自动模式下，执行器按能力声明的低权限→高权限顺序逐个尝试；" +
                            "某一级失败（含权限不足、抛异常、退出码非 0）就自动升级到下一级。\n" +
                            "强制模式只走选中的那一层，失败不降级也不升级。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    BackendPolicy.entries.forEach { (b, label) ->
                        val selected = forced == b
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    BackendPolicy.set(b)
                                    showPolicy = false
                                }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (selected) "●" else "○",
                                color = if (selected) Color(0xFF2E9E5B) else Color.Gray,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(Modifier.size(10.dp))
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPolicy = false }) { Text("关闭") }
            },
            dismissButton = {
                TextButton(onClick = {
                    BackendPolicy.set(null)
                    showPolicy = false
                }) { Text("恢复自动（推荐）") }
            }
        )
    }
}

/** 首页收藏 / 最近预览里的单行：平铺、可点、不折叠 */
@Composable
private fun HomeCapLine(prefix: String, cap: Capability, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(prefix, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.size(8.dp))
        Column(Modifier.weight(1f)) {
            Text(cap.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            Text(cap.group, style = MaterialTheme.typography.labelSmall,
                color = Color.Gray, maxLines = 1)
        }
        Text(cap.risk.label, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
    }
}
