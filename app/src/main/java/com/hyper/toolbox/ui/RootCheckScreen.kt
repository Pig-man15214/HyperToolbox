package com.hyper.toolbox.ui

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.Engine
import com.hyper.toolbox.core.RootCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v53：Root 环境检测页（口径修正）。
 * 默认只走 Shizuku shell(2000)，**绝不升级 Root** —— 用 root 检测有没有 root 是循环论证。
 * 手动「Root 视角复核」仅用于核对隐藏 / 挂载状态，不作为判定依据。
 * 顶部「⚡ 临时 root 会话」是轻量状态灯（5 个点 / 30s 刷新），回答重启后会话还在不在。
 * 205 项只读启发式；不占底部导航（底栏仍 5 项），入口只在首页快捷入口与能力库 `env.open_ui`。
 */
@Composable
fun RootCheckScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var rows by remember { mutableStateOf<List<RootCheck.Row>>(emptyList()) }
    var running by remember { mutableStateOf(false) }
    var channel by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("ALL") }
    var cat by remember { mutableStateOf("全部") }
    var toast by remember { mutableStateOf("") }
    var showReport by remember { mutableStateOf(false) }
    var session by remember { mutableStateOf("") }
    var elevatedMode by remember { mutableStateOf(false) }

    /** 会话状态灯：只读 5 个点，不跑 205 项、不升 Root */
    suspend fun refreshSession() {
        val r = Engine.raw(
            RootCheck.sessionScript(), Backend.SHIZUKU,
            timeoutSec = 20, echoCommand = false
        )
        session = RootCheck.sessionFromRaw(r.output)
    }

    /** v53：默认只走 Shizuku shell(2000)，绝不升 Root；Root 视角复核必须手动点 */
    fun scan(elevated: Boolean = false) {
        if (running) return
        running = true
        err = ""
        toast = ""
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val sdkMap = RootCheck.sdkRaws(ctx)
                val script = RootCheck.buildScript()
                var used = ""
                var out = ""
                val b = if (elevated) Backend.ROOT else Backend.SHIZUKU
                val r = Engine.raw(script, b, timeoutSec = 120, echoCommand = false)
                if (r.ok && r.output.contains("__RC_DONE__")) {
                    used = if (elevated) "Root（手动复核）" else "Shizuku shell 2000（不升 Root）"
                    out = r.output
                } else {
                    out = r.output
                }
                val shellMap = RootCheck.parse(out)
                val combined = RootCheck.all.map { d ->
                    when {
                        d.sdk -> {
                            val raw = sdkMap[d.id].orEmpty()
                            RootCheck.Row(d, raw, RootCheck.verdict(d, raw))
                        }
                        // 没跑通：绝不能把「没跑」显示成「未命中」
                        used.isBlank() -> RootCheck.Row(
                            d,
                            if (elevated) "（未执行：Root 视角复核未跑通）" else "（未执行：Shizuku 不可用）",
                            RootCheck.State.UNKNOWN
                        )
                        else -> {
                            val raw = shellMap[d.id].orEmpty()
                            RootCheck.Row(d, raw, RootCheck.verdict(d, raw))
                        }
                    }
                }
                Triple(combined, used, if (used.isBlank()) out.take(300) else "")
            }
            rows = result.first
            elevatedMode = elevated && result.second.isNotBlank()
            channel = result.second.ifBlank {
                if (elevated) "Root 视角复核未跑通" else "仅 SDK 层（Shizuku 不可用）"
            }
            err = result.third
            running = false
        }
    }

    LaunchedEffect(Unit) {
        delay(250)
        scan()
        while (true) {
            refreshSession()
            delay(30_000L)
        }
    }

    val shown = remember(rows, filter, cat) {
        rows.filter { r ->
            val f = when (filter) {
                "HIT" -> r.state == RootCheck.State.HIT
                "PERM" -> r.def.kind == RootCheck.Kind.PERM
                "TEMP" -> r.def.kind == RootCheck.Kind.TEMP
                "UNKNOWN" -> r.state == RootCheck.State.UNKNOWN
                else -> true
            }
            f && (cat == "全部" || r.def.cat == cat)
        }
    }
    val grouped = remember(shown) { shown.groupBy { it.def.cat } }
    val reportText = remember(rows, elevatedMode) {
        if (rows.isEmpty()) "" else RootCheck.report(rows) +
            (if (elevatedMode) "\n⚠ 本次为 Root 视角复核，命中项不作为「发现 root」依据。\n" else "")
    }

    // v54：整页统一滚动容器。v53 是「不可滚的根 Column + weight(1f) 的 LazyColumn」，
    // 扫描结果出来后汇总卡 / 会话卡变长，把剩余高度吃光 → 列表被压成 0 且整页不能翻。
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item(key = "env_title") {
            Column(Modifier.fillMaxWidth()) {
                Text("🔍 Root 环境检测", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                Text(
                    "${RootCheck.all.size} 项只读检查 · 默认只走 Shizuku shell(2000)，不升 Root。" +
                        "本页回答「当前身份能看到哪些痕迹」，不是「设备有没有 root」。",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(8.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { scan() }, enabled = !running) { Text(if (running) "扫描中…" else "重新扫描") }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { scan(elevated = true) }, enabled = !running) { Text("Root 视角复核") }
                    if (running) CircularProgressIndicator(modifier = Modifier.height(24.dp))
                }
                Text("通道：$channel", style = MaterialTheme.typography.bodySmall)
                if (elevatedMode) {
                    Text("⚠ 手动复核仅用于核对隐藏 / 挂载状态，不是「发现 root」判定",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
                if (err.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text("⚠ 脚本未跑通（不升级 Root，不把「没跑」当「未命中」）：$err",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        item(key = "env_summary") {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(8.dp))
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            if (rows.isEmpty()) "尚未扫描"
                            else RootCheck.summary(rows, elevatedMode).trim(),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
        item(key = "env_session") {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(8.dp))
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("⚡ 临时 root 会话", style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f))
                            TextButton(onClick = { scope.launch { refreshSession() } }) { Text("刷新") }
                        }
                        Text(session.ifBlank { "探测中…" }, style = MaterialTheme.typography.bodySmall)
                        Text("只看 5 个轻量点、每 30 秒自动刷新；不跑 205 项、不升 Root。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item(key = "env_filters") {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ALL" to "全部", "HIT" to "仅命中", "PERM" to "常驻", "TEMP" to "临时", "UNKNOWN" to "受限")
                        .forEach { (k, label) ->
                            FilterChip(selected = filter == k, onClick = { filter = k }, label = { Text(label) })
                        }
                }
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = cat == "全部", onClick = { cat = "全部" }, label = { Text("全部分类") })
                    RootCheck.categories.forEach { c ->
                        FilterChip(selected = cat == c, onClick = { cat = c }, label = { Text(c) })
                    }
                }
            }
        }
        item(key = "env_actions") {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("显示 ${shown.size} / ${rows.size} 项", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.width(12.dp))
                    TextButton(onClick = {
                        if (reportText.isBlank()) toast = "还没有报告"
                        else { clipboard.setText(AnnotatedString(reportText)); toast = "报告已复制" }
                    }) { Text("复制报告") }
                    TextButton(onClick = {
                        if (reportText.isBlank()) { toast = "还没有报告"; return@TextButton }
                        toast = runCatching {
                            val dir = File("/sdcard/Download/HyperToolbox")
                            dir.mkdirs()
                            val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault()).format(Date())
                            val f = File(dir, "RootCheck-$ts.txt")
                            f.writeText(reportText)
                            "已导出 ${f.absolutePath}"
                        }.getOrDefault("导出失败（检查「所有文件访问权限」）")
                    }) { Text("导出到 Download") }
                    TextButton(onClick = { showReport = true }) { Text("完整报告") }
                }
                if (toast.isNotBlank()) {
                    Text(toast, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        grouped.forEach { (c, part) ->
            item(contentType = "header") {
                Text(
                    "$c  ·  命中 ${part.count { it.state == RootCheck.State.HIT }}/${part.size}",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
            items(part, key = { it.def.id }, contentType = { "row" }) { r ->
                val (mark, tint) = when (r.state) {
                    RootCheck.State.HIT -> "✓" to MaterialTheme.colorScheme.error
                    RootCheck.State.MISS -> "○" to MaterialTheme.colorScheme.onSurfaceVariant
                    RootCheck.State.UNKNOWN -> "⚠" to MaterialTheme.colorScheme.tertiary
                    RootCheck.State.INFO -> "ℹ" to MaterialTheme.colorScheme.primary
                }
                Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(mark, color = tint, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.width(6.dp))
                        Text(r.def.title, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f))
                        Text(r.def.kind.label, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val raw = r.raw.replace('\n', ' ').trim()
                    if (raw.isNotBlank()) {
                        Text("⇢ ${raw.take(160)}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 18.dp))
                    }
                    if (r.def.hint.isNotBlank()) {
                        Text("${r.def.hint}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(start = 18.dp))
                    }
                }
            }
        }
    }

    if (showReport) {
        AlertDialog(
            onDismissRequest = { showReport = false },
            title = { Text("完整检测报告") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer { Text(reportText, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(reportText))
                    Toast.makeText(ctx, "报告已复制", Toast.LENGTH_SHORT).show()
                }) { Text("复制全部") }
            },
            dismissButton = { TextButton(onClick = { showReport = false }) { Text("关闭") } }
        )
    }
}
