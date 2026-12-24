package com.hyper.toolbox.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.hyper.toolbox.core.BackendPolicy
import com.hyper.toolbox.core.CapBackendPrefs
import com.hyper.toolbox.core.CapPrefs
import com.hyper.toolbox.core.Capability
import com.hyper.toolbox.core.CapabilityRegistry
import com.hyper.toolbox.core.Engine
import com.hyper.toolbox.core.ExecResult
import com.hyper.toolbox.core.NavBus
import com.hyper.toolbox.core.Risk
import com.hyper.toolbox.core.StatusCenter
import kotlinx.coroutines.launch

@Composable
fun CapabilitiesScreen() {
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Capability?>(null) }

    // v63：验机页「打开离线取证」等入口跳过来时自动筛好，不用自己搜。
    val capJump by NavBus.capsQuery.collectAsState()
    LaunchedEffect(capJump) {
        if (capJump.second.isNotBlank()) query = capJump.second
    }

    // v46：收藏 / 最近使用移到首页预览卡 + 独立 FavoritesActivity，
    // 能力库回归「搜索 + 筛选 + 分组列表」的标准形态。
    // favs 仍要读，用来给每行画 ★ / ☆。
    val favs by CapPrefs.favs.collectAsState()
    val showDanger by CapPrefs.showDanger.collectAsState()
    val filter by CapPrefs.filter.collectAsState()
    val status by StatusCenter.state.collectAsState()

    // 「当前可执行」过滤要用最近一次身份快照，进页时刷一次（IO 线程、防抖）
    LaunchedEffect(Unit) { StatusCenter.requestRefresh() }

    val allById = remember { CapabilityRegistry.all.associateBy { it.id } }
    val total = remember { CapabilityRegistry.all.size }

    // v30 的 remember 规矩保留：只在查询 / 筛选 / 身份快照变化时扫一次，不每次重组都扫。
    val visibleIds = remember(query, showDanger, filter, status.updatedAt) {
        CapabilityRegistry.search(query)
            .filter { CapPrefs.visible(it, status.status) }
            .mapTo(LinkedHashSet()) { it.id }
    }
    val grouped = remember(visibleIds) {
        CapabilityRegistry.all.filter { it.id in visibleIds }.groupBy { it.group }
    }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("搜索能力 / 命令 / 分组（共 $total 条，当前显示 ${visibleIds.size}）") }
        )
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            CapPrefs.Filter.entries.forEach { f ->
                FilterChip(
                    selected = filter == f,
                    onClick = { CapPrefs.setFilter(f) },
                    label = { Text(f.label) }
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (query.isBlank()) {
                item(key = "keypad_card", contentType = "keypad") {
                    KeyPadCard(onCustomCode = {
                        selected = allById["ui.keyevent"]
                    })
                    Spacer(Modifier.height(8.dp))
                }
            }
            grouped.forEach { (group, caps) ->
                item(key = "header_$group", contentType = "header") {
                    Text(
                        "$group  (${caps.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                }
                items(caps, key = { it.id }, contentType = { "cap" }) { cap ->
                    CapabilityRow(cap, starred = cap.id in favs,
                        onFav = { CapPrefs.toggleFav(cap.id) }) { selected = cap }
                }
            }
            if (grouped.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    Text(
                        "✗ 没有符合条件的能力。可能：首页右上角 ⚙ 设置里关了「显示危险功能」，" +
                            "或筛选条选了「当前可执行」但对应身份还没激活。",
                        color = Color(0xFFD32F2F), style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }

    // v46：选项（显示危险功能 / 桌面快捷方式 / 主页元素显隐）统一移到
    // 首页右上角 ⚙ 设置，能力库不再有弹窗入口。

    selected?.let { cap ->
        ExecutorDialog(cap = cap, initialArgs = emptyMap(), onDismiss = { selected = null })
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun CapabilityRow(
    cap: Capability,
    starred: Boolean,
    onFav: () -> Unit,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        onClick = onClick
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(cap.title, style = MaterialTheme.typography.bodyLarge)
                Text(cap.desc, style = MaterialTheme.typography.bodySmall)
                Text(
                    "最低身份：${cap.minIdentity.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
            }
            TextButton(onClick = onFav) {
                Text(if (starred) "★" else "☆", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                cap.risk.label,
                style = MaterialTheme.typography.labelSmall,
                color = when (cap.risk) {
                    Risk.LOW -> Color(0xFF2E9E5B)
                    Risk.MEDIUM -> Color(0xFFC78600)
                    Risk.HIGH -> Color(0xFFE06000)
                    Risk.DANGER -> Color(0xFFD32F2F)
                }
            )
        }
    }
}

/**
 * 通用执行器：能力库、应用页、日志页共用。
 * 参数、二次确认、原始输出都在这里，保证「做了什么」永远可见。
 */
@Composable
fun ExecutorDialog(
    cap: Capability,
    initialArgs: Map<String, String>,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    // 在 Dialog 之外取，避免子 composition 里取不到 CompositionLocal
    val clip = LocalClipboardManager.current
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    val args = remember {
        mutableStateMapOf<String, String>().apply {
            cap.params.forEach { put(it.key, it.default) }
            putAll(initialArgs)
        }
    }
    // 文件选择器：所有带 apk 参数的能力都能直接选文件，拿到 content:// URI
    val pickApk = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    it, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            args["apk"] = it.toString()
        }
    }
    var result by remember { mutableStateOf<ExecResult?>(null) }
    var running by remember { mutableStateOf(false) }
    // v49：阻塞式录屏在执行中必须能就地停，不能让用户跑去能力库翻另一条能力
    var stopping by remember { mutableStateOf(false) }
    var stopResult by remember { mutableStateOf<ExecResult?>(null) }
    val stoppable = cap.id == "ui.screenrecord" || cap.id == "ui.screenrecord_bg"
    var confirmedDanger by remember { mutableStateOf(cap.risk != Risk.DANGER) }
    // v26：这条能力单独指定的执行方式（覆盖首页全局策略）
    val overrides by CapBackendPrefs.overrides.collectAsState()
    val globalForced by BackendPolicy.forced.collectAsState()
    val capMode = overrides[cap.id] ?: CapBackendPrefs.GLOBAL
    var showModePicker by remember { mutableStateOf(false) }
    // 参数选择器：记录「这次选出来的值要填进哪个参数」
    var appPickTarget by remember { mutableStateOf<String?>(null) }
    var permPickTarget by remember { mutableStateOf<String?>(null) }
    // v51：路径参数（备份应用 / 刷写分区 / 文件操作…）开内置文件管理器选，key → picker 模式
    var pathPickTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    // 换一条执行结果就把「已复制」提示收回去
    LaunchedEffect(result) { copied = false }

    Dialog(onDismissRequest = onDismiss) {
        Card(Modifier.fillMaxWidth().padding(8.dp)) {
            Column(
                Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(cap.title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(cap.desc, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                Text(
                    "身份：${cap.minIdentity.label} / 可用后端：${cap.backends.joinToString { it.name }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                if (cap.note.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text("⚠ ${cap.note}", style = MaterialTheme.typography.bodySmall)
                }

                // ---- v26：每条能力单独指定执行方式 ----
                Spacer(Modifier.height(10.dp))
                Text("执行方式", style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    TextButton(onClick = { showModePicker = true }) {
                        Text("⚙ ${CapBackendPrefs.label(capMode)} ▾")
                    }
                    if (capMode != CapBackendPrefs.GLOBAL) {
                        TextButton(onClick = { CapBackendPrefs.set(cap.id, CapBackendPrefs.GLOBAL) }) {
                            Text("恢复跟随全局")
                        }
                    }
                }
                Text(
                    "首页全局：${BackendPolicy.label(globalForced)}。这里的设置只作用于「${cap.title}」这一条，跨重启保留；" +
                        "下拉里只列这条能力真正能跑的后端。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )

                // 【v32】单独的活动启动器：选应用 → 自动读全部 Activity → 点一条填组件名
                if (cap.id == "activity.start" || cap.id == "activity.probe") {
                    Spacer(Modifier.height(10.dp))
                    val hint = args["pkg"].orEmpty().ifBlank {
                        args["comp"].orEmpty().substringBefore("/").trim()
                    }
                    ActivityPickerSection(
                        pkgHint = hint,
                        onComp = { comp -> args["comp"] = comp }
                    )
                }

                if (cap.params.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("参数", style = MaterialTheme.typography.titleSmall)
                    cap.params.forEach { p ->
                        val cur = args[p.key].orEmpty()
                        val labeled = p.labels.isNotEmpty()
                        val shown = if (labeled) p.labelOfValue(cur) else cur
                        OutlinedTextField(
                            value = shown,
                            onValueChange = { if (!labeled) args[p.key] = it },
                            label = { Text(p.label) },
                            supportingText = {
                                Text(
                                    when {
                                        labeled -> "点下方按钮选择：${p.labels.joinToString(" / ")}"
                                        p.options.isNotEmpty() -> "可选：${p.options.joinToString(" / ")}"
                                        else -> p.hint
                                    },
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            singleLine = true,
                            readOnly = labeled,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                        )
                        if (p.key == "apk") {
                            TextButton(onClick = { pickApk.launch(arrayOf("*/*")) }) {
                                Text("📂 选择 APK 文件（自动填 content:// URI）")
                            }
                            Text(
                                "支持 /sdcard/... 路径，或点上面用文件管理器选（会自动申请持久读取权限）。",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.Gray
                            )
                        }
                        if (p.picker == "app") {
                            TextButton(onClick = { appPickTarget = p.key }) {
                                Text("📱 选择已安装应用（自动填包名）")
                            }
                        }
                        if (p.picker == "perm") {
                            TextButton(onClick = { permPickTarget = p.key }) {
                                Text("🔐 选择权限（列出该应用可授予 / 撤销哪些）")
                            }
                            Text(
                                "会读目标应用 Manifest 里声明的全部权限，标出已授予/未授予与保护级别；" +
                                    "也能继续手填完整权限名。",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.Gray
                            )
                        }
                        // v51：file / dir / path 三种路径选择器，复用文件管理器同一套列目录
                        // （应用自身读不到自动升 Shizuku → Root），不用手打完整路径。
                        if (p.picker == "file" || p.picker == "dir" || p.picker == "path") {
                            TextButton(onClick = {
                                pathPickTarget = p.key to (p.picker ?: "path")
                            }) {
                                Text(
                                    when (p.picker) {
                                        "file" -> "📂 用内置文件管理器选文件"
                                        "dir" -> "📂 用内置文件管理器选目录"
                                        else -> "📂 用内置文件管理器选路径"
                                    }
                                )
                            }
                            if (p.picker == "dir") {
                                Text(
                                    "选中的是目录本身；输出文件类参数可在目录后自行补文件名。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.Gray
                                )
                            }
                        }
                        if (p.options.isNotEmpty()) {
                            // options 多时换行排，避免四个方向挤成一行看不清
                            Column {
                                p.options.chunked(3).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        row.forEach { opt ->
                                            val i = p.options.indexOf(opt)
                                            TextButton(onClick = { args[p.key] = opt }) {
                                                Text(p.labelOf(i))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (cap.risk == Risk.DANGER && !confirmedDanger) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "⚠ 该操作可能不可逆（擦除 / 重启 / 关闭 SELinux / 改防火墙）。仅在你自己的测试设备上使用。",
                        color = Color(0xFFD32F2F),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(onClick = { confirmedDanger = true }) { Text("我确认，显示执行按钮") }
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !running && confirmedDanger,
                        onClick = {
                            running = true
                            CapPrefs.pushRecent(cap.id)
                            scope.launch {
                                result = Engine.run(cap, args.toMap())
                                running = false
                            }
                        }
                    ) { Text(if (running) "执行中…" else "执行") }
                    TextButton(onClick = onDismiss) {
                        Text(if (running && stoppable) "关闭弹窗（录屏继续）" else "关闭")
                    }
                    if (running) CircularProgressIndicator()
                }

                // v49：录屏执行中就地把「停止」摆在弹窗里。点一下复用
                // ui.screenrecord_stop 发 SIGINT，编码器正常写完 moov atom；
                // 不去 kill -9，也不要求用户关掉弹窗再回能力库搜另一条能力。
                if (running && stoppable) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            enabled = !stopping,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFD32F2F),
                                contentColor = Color.White
                            ),
                            onClick = {
                                stopping = true
                                scope.launch {
                                    val stopCap = CapabilityRegistry.all
                                        .firstOrNull { it.id == "ui.screenrecord_stop" }
                                    val stopArgs = mapOf(
                                        "text" to args["text"].orEmpty()
                                            .ifBlank { "/sdcard/Movies/HT.mp4" }
                                    )
                                    stopResult = stopCap?.let {
                                        Engine.run(it, stopArgs)
                                    } ?: ExecResult(false, "找不到 ui.screenrecord_stop", null)
                                    stopping = false
                                }
                            }
                        ) { Text(if (stopping) "停止中…" else "■ 停止录屏") }
                        Text(
                            "录制中…想提前结束就点左边，会正常写完 mp4。",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.Gray,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                stopResult?.let { sr ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (sr.ok) "■ 已发出停止信号，编码器收尾中…（稍等结果）"
                        else "✗ 停止失败：${sr.output.lineSequence().firstOrNull().orEmpty()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (sr.ok) Color(0xFF2E7D32) else Color(0xFFD32F2F)
                    )
                }

                result?.let { r ->
                    Spacer(Modifier.height(10.dp))
                    val upgraded = r.ok && r.output.startsWith("自动升级：")
                    val stateText = when {
                        r.note.startsWith("后台执行") -> "↗ 后台已启动（不等待退出）"
                        r.note.startsWith("命令超时") -> "⏱ 命令超时（可能已生效，不等于权限不足）"
                        upgraded -> "✓ 自动升级后由 ${r.backend?.name ?: "?"} 执行成功"
                        r.ok -> "✓ 由 ${r.backend?.name ?: "无"} 执行"
                        r.backend == null -> "✗ 当前没有可用身份 / 策略不允许"
                        else -> "✗ 执行失败（见原始输出，不一定与权限有关）"
                    }
                    val stateColor = when {
                        r.note.startsWith("后台执行") -> Color(0xFF3B82F6)
                        r.note.startsWith("命令超时") -> Color(0xFFC78600)
                        upgraded -> Color(0xFFC78600)
                        r.ok -> Color(0xFF2E9E5B)
                        else -> Color(0xFFD32F2F)
                    }
                    Text(stateText, color = stateColor, style = MaterialTheme.typography.bodyMedium)
                    if (r.note.isNotBlank()) {
                        Text("提示：${r.note}", style = MaterialTheme.typography.labelSmall)
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("原始输出", style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = {
                            clip.setText(AnnotatedString(r.output))
                            copied = true
                        }) { Text(if (copied) "✓ 已复制" else "复制全部结果") }
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        SelectionContainer {
                            Text(
                                r.output,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    Text(
                        "长按文本可局部选择，点「复制全部结果」一次性复制完整输出（含通知标题 / 正文 / key）。",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.Gray
                    )
                }
            }
        }
    }

    // 与执行器平级：避免嵌套 Dialog 抢 onDismissRequest
    if (showModePicker) {
        Dialog(onDismissRequest = { showModePicker = false }) {
            Card(Modifier.fillMaxWidth().padding(8.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("为「${cap.title}」选择执行方式", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "覆盖只作用于这一条能力；「跟随全局策略」会回到首页那把总闸。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn {
                        items(CapBackendPrefs.choices(cap)) { (value, label) ->
                            TextButton(onClick = {
                                CapBackendPrefs.set(cap.id, value)
                                showModePicker = false
                            }) {
                                Text(if (value == capMode) "✓ $label" else label)
                            }
                        }
                    }
                    TextButton(onClick = { showModePicker = false }) { Text("取消") }
                }
            }
        }
    }
    appPickTarget?.let { k ->
        AppPickerDialog(
            onPick = { args[k] = it; appPickTarget = null },
            onDismiss = { appPickTarget = null }
        )
    }
    permPickTarget?.let { k ->
        PermPickerDialog(
            pkg = args["pkg"].orEmpty(),
            onPick = { args[k] = it; permPickTarget = null },
            onDismiss = { permPickTarget = null }
        )
    }
    // v51：与执行器平级，避免嵌套 Dialog 抢 onDismissRequest
    pathPickTarget?.let { (k, m) ->
        val def = cap.params.firstOrNull { it.key == k }?.default.orEmpty()
        PathPickerDialog(
            initial = args[k].orEmpty().ifBlank { def },
            mode = m,
            onPick = { args[k] = it; pathPickTarget = null },
            onDismiss = { pathPickTarget = null }
        )
    }
}
