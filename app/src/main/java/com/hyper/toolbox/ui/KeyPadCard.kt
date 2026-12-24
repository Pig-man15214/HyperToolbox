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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.hyper.toolbox.core.CapabilityRegistry
import com.hyper.toolbox.core.Engine
import com.hyper.toolbox.core.ExecResult
import com.hyper.toolbox.core.KeyAction
import com.hyper.toolbox.core.KeyPad
import kotlinx.coroutines.launch

/**
 * v39：按键模拟收起来了。
 * 默认只放 5 个常用（图 83 第三条的「5 个常用 + 更多（弹窗）」方案），
 * 其余 34 个进独立弹窗并带搜索；没动 v20 的双 Activity 导航架构，预测返回不受影响。
 * 执行仍走 Engine 的 key.* 能力，全局策略 / 单能力覆盖 / 自动升级链全都生效。
 */
@Composable
fun KeyPadCard(onCustomCode: () -> Unit = {}) {
    var showMore by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ExecResult?>(null) }
    var last by remember { mutableStateOf<KeyAction?>(null) }
    var copied by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    LaunchedEffect(result) { copied = false }

    fun run(a: KeyAction) {
        running = a.id
        last = a
        result = null
        scope.launch {
            val cap = CapabilityRegistry.all.firstOrNull { it.id == "key.${a.id}" }
            result = cap?.let { Engine.run(it, emptyMap()) }
                ?: ExecResult(false, "找不到能力 key.${a.id}")
            running = null
        }
    }

    // 【v30】每个按钮独立 composable + key(id)：点一个不重画整片
    val grid = remember { KeyPad.primary.chunked(3) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("⌨ 按键模拟", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "只留 5 个常用；其余 ${KeyPad.extra.size} 个在「更多按键」弹窗里。点一下直接注入，走 Shizuku / shell，失败自动升级 Root。",
                style = MaterialTheme.typography.labelSmall,
                color = Color.Gray
            )
            Spacer(Modifier.height(10.dp))

            grid.forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    row.forEach { a ->
                        key(a.id) {
                            KeyPadButton(
                                action = a,
                                busy = running == a.id,
                                enabled = running == null,
                                onClick = { run(a) },
                                modifier = Modifier.weight(1f).height(46.dp)
                            )
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
                Spacer(Modifier.height(8.dp))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showMore = true }) {
                    Text("▾ 更多按键（${KeyPad.all.size} 个）")
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onCustomCode) { Text("自定义 KeyEvent 码") }
            }

            last?.let { a ->
                if (a.note.isNotBlank()) {
                    Text(
                        "${a.label}：${a.note}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.Gray
                    )
                }
            }

            result?.let { r ->
                Spacer(Modifier.height(8.dp))
                val state = when {
                    r.ok -> "✓ 由 ${r.backend?.name ?: "?"} 执行"
                    r.backend == null -> "✗ 没有可用身份（先开 Shizuku）"
                    else -> "✗ 执行失败（见原始输出，不一定与权限有关）"
                }
                Text(
                    state,
                    color = if (r.ok) Color(0xFF2E9E5B) else Color(0xFFD32F2F),
                    style = MaterialTheme.typography.bodyMedium
                )
                if (r.output.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("原始输出", style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = {
                            clip.setText(AnnotatedString(r.output))
                            copied = true
                        }) { Text(if (copied) "✓ 已复制" else "复制全部结果") }
                    }
                    SelectionContainer {
                        Text(
                            r.output.take(4000),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }

    if (showMore) {
        KeyPadMoreDialog(
            running = running,
            onRun = { run(it); showMore = false },
            onDismiss = { showMore = false }
        )
    }
}

/** 全部按键的独立弹窗：带搜索，两列，点完直接执行并关闭 */
@Composable
private fun KeyPadMoreDialog(
    running: String?,
    onRun: (KeyAction) -> Unit,
    onDismiss: () -> Unit
) {
    var q by remember { mutableStateOf("") }
    val shown = remember(q) {
        KeyPad.all.filter {
            q.isBlank() || it.label.contains(q, true) || it.id.contains(q, true) ||
                it.command.contains(q, true)
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        Card(Modifier.fillMaxWidth().heightIn(max = 560.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text("⌨ 全部按键（${KeyPad.all.size}）", style = MaterialTheme.typography.titleMedium)
                Text("点一个立即注入并关闭；带 ⚠ 的会改变屏幕 / 通话状态。",
                    style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = q, onValueChange = { q = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), label = { Text("搜索按键 / 命令") }
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(shown.chunked(2), key = { row -> row.joinToString { it.id } }) { row ->
                        Row(Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { a ->
                                key(a.id) {
                                    KeyPadButton(
                                        action = a,
                                        busy = running == a.id,
                                        enabled = running == null,
                                        onClick = { onRun(a) },
                                        modifier = Modifier.weight(1f).height(46.dp)
                                    )
                                }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        }
    }
}

@Composable
private fun KeyPadButton(
    action: KeyAction,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(onClick = onClick, enabled = enabled, modifier = modifier) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        } else {
            Text(
                "${action.icon} ${action.label}${if (action.caution) " ⚠" else ""}",
                style = MaterialTheme.typography.labelMedium, maxLines = 1
            )
        }
    }
}
