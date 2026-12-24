package com.hyper.toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.Engine
import com.hyper.toolbox.core.ExecResult
import com.hyper.toolbox.core.QuickCmd
import com.hyper.toolbox.core.QuickCmdStore
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 超时档位：启动类脚本常见「干完活不退出」，默认 20 秒太短 → v48 起默认 1 分钟 */
private val TIMEOUTS = listOf(5L, 20L, 60L, 180L, 600L)
private val TIMEOUT_LABELS = listOf("5 秒", "20 秒", "1 分钟", "3 分钟", "10 分钟")

private const val HINT = "选择身份、填命令、点「执行」，原始 stdout / stderr 会显示在下面的输出卡片里。"

@Composable
fun TerminalScreen() {
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    val pageScroll = rememberScrollState()
    val outScroll = rememberScrollState()

    var copied by remember { mutableStateOf(false) }
    var cmd by remember { mutableStateOf("pm list packages -3") }
    var backend by remember { mutableStateOf(Backend.SHIZUKU) }
    var out by remember { mutableStateOf(HINT) }
    var running by remember { mutableStateOf(false) }
    var lastRun by remember { mutableStateOf("") }
    var lastResult by remember { mutableStateOf<ExecResult?>(null) }
    var timeoutIdx by remember { mutableStateOf(2) }
    var detach by remember { mutableStateOf(false) }

    // 快捷命令：可添加 / 编辑 / 删除 / 恢复默认，配置跨重启保留
    val quick by QuickCmdStore.items.collectAsState()
    var showEditor by remember { mutableStateOf(false) }
    var editId by remember { mutableStateOf<String?>(null) }
    var editLabel by remember { mutableStateOf("") }
    var editCmd by remember { mutableStateOf("") }
    var showClearConfirm by remember { mutableStateOf(false) }

    // 默认只读：点「编辑」才出现删除/改名/拖拽，避免误碰误删
    var editing by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<QuickCmd?>(null) }
    var draggingId by remember { mutableStateOf<String?>(null) }
    val rowPx = with(LocalDensity.current) { 52.dp.toPx() }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(pageScroll)
            .padding(12.dp)
    ) {
        Text("自由命令终端", style = MaterialTheme.typography.titleMedium)
        Text(
            "Shizuku 由 adb 激活时为 UID 2000 shell，由 root 激活时为 UID 0(root)；Root 按钮固定 UID 0，实际身份以 `id` 输出为准。",
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            "命令直接交给 shell 执行，不会拼接 `adb shell` 前缀（无线调试本机启动不需要，加了反而会失败）。",
            style = MaterialTheme.typography.labelSmall,
            color = Color.Gray
        )
        val policy by com.hyper.toolbox.core.BackendPolicy.forced.collectAsState()
        Text(
            "首页全局策略：${if (policy == null) "自动选择" else "强制 " + com.hyper.toolbox.core.BackendPolicy.shortLabel(policy)}" +
                "；本页的 Shizuku / Root 按钮属于临时指定，以你在这里选的为准。",
            style = MaterialTheme.typography.labelSmall,
            color = Color.Gray
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Backend.SHIZUKU, Backend.ROOT).forEach { b ->
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = { backend = b },
                    colors = if (backend == b) androidx.compose.material3.ButtonDefaults.buttonColors()
                    else androidx.compose.material3.ButtonDefaults.filledTonalButtonColors()
                ) { Text(if (b == Backend.SHIZUKU) "Shizuku / shell" else "Root") }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = cmd,
            onValueChange = { cmd = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            label = { Text("shell 命令") }
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("超时：", style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = { timeoutIdx = (timeoutIdx + 1) % TIMEOUTS.size }) {
                Text(TIMEOUT_LABELS[timeoutIdx], fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.weight(1f))
            Text("后台执行", style = MaterialTheme.typography.labelMedium)
            Switch(checked = detach, onCheckedChange = { detach = it })
        }
        Text(
            if (detach) "↗ 后台执行：提交命令后立刻返回，不等待退出。适合 up.sh / start.sh / 常驻服务。"
            else "启动类脚本长时间不退出时，请勾「后台执行」或把超时调大；超时 ≠ 权限不足。",
            style = MaterialTheme.typography.labelSmall,
            color = Color.Gray
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                enabled = !running,
                onClick = {
                    running = true
                    lastResult = null
                    copied = false
                    out = if (detach) "正在提交到后台…" else "执行中…（超时 ${TIMEOUT_LABELS[timeoutIdx]}）"
                    scope.launch {
                        val r = Engine.raw(
                            cmd, backend,
                            timeoutSec = TIMEOUTS[timeoutIdx],
                            detach = detach
                        )
                        out = "=== ${r.backend?.name ?: "无可用身份"} ===\n${r.output}"
                        lastResult = r
                        lastRun = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                        running = false
                    }
                }
            ) { Text(if (running) "执行中…" else "执行") }
            Spacer(Modifier.size(8.dp))
            TextButton(onClick = {
                out = HINT
                copied = false
                lastRun = ""
                lastResult = null
            }) { Text("清空输出") }
            if (running) {
                Spacer(Modifier.size(8.dp))
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }

        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("命令输出", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.size(8.dp))
                    val r = lastResult
                    when {
                        running -> Text("● 执行中", style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFC78600))
                        r?.note?.startsWith("后台执行") == true ->
                            Text("↗ 后台已启动 $lastRun", style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF3B82F6))
                        r?.note?.startsWith("命令超时") == true ->
                            Text("⏱ 超时（可能已生效）$lastRun", style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFC78600))
                        r?.ok == true -> Text("✓ 完成于 $lastRun",
                            style = MaterialTheme.typography.labelSmall, color = Color(0xFF2E9E5B))
                        r != null -> Text("✗ 退出码非 0 $lastRun",
                            style = MaterialTheme.typography.labelSmall, color = Color(0xFFD32F2F))
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        clip.setText(AnnotatedString(out))
                        copied = true
                    }) { Text(if (copied) "✓ 已复制" else "复制全部输出") }
                }
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .verticalScroll(outScroll)
                ) {
                    SelectionContainer {
                        Text(out, fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text("长按文本可局部选择；点「复制全部输出」一次性复制完整结果。",
                    style = MaterialTheme.typography.labelSmall, color = Color.Gray)
            }
        }

        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (editing) "编辑快捷命令（${quick.size} 条）" else "快捷命令（${quick.size} 条）",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        editing = !editing
                        draggingId = null
                    }) {
                        Text(if (editing) "完成" else "编辑")
                    }
                }
                Text(
                    if (editing)
                        "按住左侧 ☰ 上下拖动调整顺序；✎ 改名 / 改命令；✕ 删除（会二次确认）。点命令文字仍是填进输入框。"
                    else
                        "点命令填进输入框。要改名 / 删除 / 排序，先点右上角「编辑」。配置保存在本地，重启后仍保留。",
                    style = MaterialTheme.typography.labelSmall, color = Color.Gray
                )
                Spacer(Modifier.height(6.dp))

                quick.forEach { q ->
                    key(q.id) {
                        // 拖拽累计位移：跨过一行的整数倍就真正换位，key(q.id) 保证换位后手势不中断
                        var accum by remember(q.id) { mutableFloatStateOf(0f) }
                        Row(
                            Modifier.fillMaxWidth().height(52.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (editing) {
                                Box(
                                    Modifier
                                        .size(40.dp)
                                        .pointerInput(q.id) {
                                            detectDragGestures(
                                                onDragStart = { accum = 0f; draggingId = q.id },
                                                onDrag = { change, d ->
                                                    change.consume()
                                                    accum += d.y
                                                    val steps = (accum / rowPx).toInt()
                                                    if (steps != 0) {
                                                        QuickCmdStore.moveBy(q.id, steps)
                                                        accum -= steps * rowPx
                                                    }
                                                },
                                                onDragEnd = { draggingId = null; accum = 0f },
                                                onDragCancel = { draggingId = null; accum = 0f }
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "☰",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (draggingId == q.id)
                                            MaterialTheme.colorScheme.primary else Color.Gray
                                    )
                                }
                            }
                            TextButton(
                                onClick = { cmd = q.cmd },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    q.label.ifBlank { q.cmd },
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (editing) {
                                TextButton(onClick = {
                                    editId = q.id
                                    editLabel = q.label
                                    editCmd = q.cmd
                                    showEditor = true
                                }) { Text("✎") }
                                TextButton(onClick = { deleteTarget = q }) {
                                    Text("✕", color = Color(0xFFD32F2F))
                                }
                            }
                        }
                    }
                }

                if (editing) {
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = {
                                editId = null
                                editLabel = ""
                                editCmd = cmd
                                showEditor = true
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("+ 添加") }
                        TextButton(onClick = { QuickCmdStore.reset() }) { Text("恢复默认") }
                        TextButton(onClick = { showClearConfirm = true }) { Text("全清") }
                    }
                }
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = {
                    cmd = "id"
                    backend = Backend.SHIZUKU
                    detach = false
                    timeoutIdx = 2
                }) { Text("🩺 Shizuku 自检（跑 id，附完整诊断）", color = Color(0xFF3B82F6)) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    // ── 添加 / 编辑对话框 ──
    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text(if (editId == null) "添加快捷命令" else "编辑快捷命令") },
            text = {
                Column {
                    OutlinedTextField(
                        value = editLabel,
                        onValueChange = { editLabel = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("显示名称（留空则用命令本身）") }
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editCmd,
                        onValueChange = { editCmd = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp),
                        minLines = 3,
                        label = { Text("shell 命令，可多行") },
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace
                        )
                    )
                    Text(
                        "默认把输入框里当前这条命令带进来，改完直接存。",
                        style = MaterialTheme.typography.labelSmall, color = Color.Gray
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = editId
                    if (editCmd.isBlank()) {
                        showEditor = false
                    } else {
                        if (id == null) QuickCmdStore.add(editLabel, editCmd)
                        else QuickCmdStore.update(id, editLabel, editCmd)
                        showEditor = false
                    }
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showEditor = false }) { Text("取消") }
            }
        )
    }

    // ── 单条删除：二次确认，防止误碰 ──
    deleteTarget?.let { t ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除这条快捷命令？") },
            text = {
                Text(
                    "「${t.label.ifBlank { t.cmd }}」\n\n命令：${t.cmd}\n\n删除后可用「恢复默认」找回初始 6 条，自定义条目则无法恢复。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    QuickCmdStore.remove(t.id)
                    deleteTarget = null
                }) { Text("删除", color = Color(0xFFD32F2F)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("清空全部快捷命令？") },
            text = { Text("会删掉你自定义的全部条目，可用「恢复默认」找回初始 6 条。") },
            confirmButton = {
                TextButton(onClick = {
                    QuickCmdStore.clear()
                    showClearConfirm = false
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            }
        )
    }
}
