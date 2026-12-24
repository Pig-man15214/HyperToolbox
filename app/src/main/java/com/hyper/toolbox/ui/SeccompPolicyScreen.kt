package com.hyper.toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.Engine
import com.hyper.toolbox.core.SeccompPolicyTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v56：Seccomp 策略编辑页（图 115 四条规范）。
 * 单一 LazyColumn 统一滚动轴（v54 修过的坑：不可滚根 Column + weight 会吃掉列表）。
 * 不占底部导航，入口只在首页快捷入口与能力库 scpol.open_ui。
 */
@Composable
fun SeccompPolicyScreen() {
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<SeccompPolicyTools.PolicyRow>>(emptyList()) }
    var backups by remember { mutableStateOf<List<SeccompPolicyTools.BackupRow>>(emptyList()) }
    var mountInfo by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var cand by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var out by remember { mutableStateOf("") }
    var showOut by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var showConfirm by remember { mutableStateOf(false) }
    var dryOk by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf("") }

    suspend fun exec(script: String, rootFirst: Boolean): String {
        val order = if (rootFirst) listOf(Backend.ROOT, Backend.SHIZUKU)
        else listOf(Backend.SHIZUKU, Backend.ROOT)
        var last = ""
        for (b in order) {
            val r = withContext(Dispatchers.IO) {
                Engine.raw(script, b, 90, echoCommand = false)
            }
            last = r.output
            if (last.isNotBlank() && !last.contains("当前不可用")) return last
        }
        return "✗ Shizuku / Root 都不可用或都没跑通\n$last"
    }

    suspend fun refresh() {
        val a = exec(SeccompPolicyTools.listScript(), false)
        rows = SeccompPolicyTools.parseList(a)
        val b = exec(SeccompPolicyTools.statusScript(), false)
        backups = SeccompPolicyTools.parseBackups(b)
        mountInfo = SeccompPolicyTools.parseMount(b)
        if (target.isBlank()) target = rows.firstOrNull { it.risk == "推荐" }?.path.orEmpty()
    }

    fun run(block: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            out = block()
            refresh()
            busy = false
            showOut = true
        }
    }

    LaunchedEffect(Unit) { refresh() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Column {
                Text("Seccomp 策略编辑", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(6.dp))
                Text(
                    "改前备份到 /sdcard → dry-run（结构 + 子进程真实加载）→ 写入 → 软重启。" +
                        "按你意见 zygote 不再硬禁，所有 policy 都可选。",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "⚠ 这项改错可能导致无法开机，恢复需要 recovery。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFD32F2F)
                )
                if (toast.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(toast, style = MaterialTheme.typography.bodySmall,
                        color = if (toast.startsWith("✓")) Color(0xFF2E7D32) else Color(0xFFD32F2F))
                }
                if (busy) {
                    Spacer(Modifier.height(6.dp))
                    CircularProgressIndicator()
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("🛡 可回滚（常驻）", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text("当前覆盖：$mountInfo", style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(6.dp))
                    if (backups.isEmpty()) {
                        Text("尚无 /sdcard 备份。执行「备份」或「应用」时会自动备份。",
                            style = MaterialTheme.typography.bodySmall)
                    } else {
                        val b = backups.last()
                        Text("备份：${b.bak}", style = MaterialTheme.typography.labelSmall)
                        Text("原目标：${b.target}", style = MaterialTheme.typography.labelSmall)
                        Text("时间：${b.time}  sha=${b.sha.take(12)}…",
                            style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(6.dp))
                        Button(
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF2E7D32), contentColor = Color.White),
                            onClick = {
                                run {
                                    exec(SeccompPolicyTools.restoreScript(b.bak), true)
                                }
                            }
                        ) { Text("♻ 一键恢复 + 软重启（stop; start）") }
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("① 选目标 policy（${rows.size} 个）", style = MaterialTheme.typography.titleSmall)
                    Text("已选：$target", style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(6.dp))
                    rows.forEach { r ->
                        TextButton(
                            enabled = !busy,
                            onClick = { target = r.path },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text("${if (r.path == target) "● " else "○ "}${r.name}  ${r.risk}",
                                    style = MaterialTheme.typography.bodySmall)
                                Text("${r.path}  size=${r.size}  sha=${r.sha}  ${r.writable}",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    if (rows.isEmpty()) Text("没读到 *.policy（Shizuku / Root 可能不可用，点下面刷新）",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("② 候选 policy + dry-run", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = cand,
                        onValueChange = { cand = it; dryOk = false },
                        label = { Text("候选 .policy 文件路径") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    TextButton(enabled = !busy, onClick = { showPicker = true }) {
                        Text("📂 用内置文件管理器选…")
                    }
                    Button(
                        enabled = !busy && cand.isNotBlank(),
                        onClick = {
                            run {
                                val o = exec(SeccompPolicyTools.dryRunScript(cand), false)
                                dryOk = o.contains("DRYRUN=FULL_PASS")
                                toast = when {
                                    dryOk -> "✓ dry-run 完整通过，可以应用"
                                    o.contains("STRUCT_ONLY") -> "⚠ 只做了结构校验（非 arm64 / 无 base64），不允许写入"
                                    else -> "✗ dry-run 失败，写入会被拒绝"
                                }
                                o
                            }
                        }
                    ) { Text("① Dry-run（结构 + 真实加载）") }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (dryOk) "✓ 已 FULL_PASS：允许写入 /system"
                        else "⚠ 未跑或未完整通过，apply 脚本会拒绝写入",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (dryOk) Color(0xFF2E7D32) else Color(0xFFD32F2F)
                    )
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("③ 操作", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    Button(enabled = !busy && target.isNotBlank(),
                        onClick = { run { exec(SeccompPolicyTools.backupScript(target), false) } },
                        modifier = Modifier.fillMaxWidth()) { Text("备份当前目标到 /sdcard") }
                    Spacer(Modifier.height(4.dp))
                    Button(
                        enabled = !busy && target.isNotBlank() && cand.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFD32F2F), contentColor = Color.White),
                        onClick = {
                            if (!dryOk) {
                                toast = "✗ 请先跑 dry-run 并拿到 FULL_PASS"
                                out = "未执行：dry-run 未完整通过。\n这项改错可能导致无法开机，恢复需要 recovery。"
                                showOut = true
                            } else showConfirm = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("② 应用到 /system（DANGER）") }
                    Spacer(Modifier.height(4.dp))
                    Button(enabled = !busy,
                        onClick = { run { exec(SeccompPolicyTools.softRebootScript(), true) } },
                        modifier = Modifier.fillMaxWidth()) { Text("③ 软重启（ADB 单条 am restart）") }
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled = !busy, onClick = {
                            scope.launch { refresh(); toast = "✓ 已刷新" }
                        }) { Text("刷新") }
                        TextButton(onClick = { showOut = true }) { Text("查看上次输出") }
                    }
                }
            }
        }

        item {
            Text(
                "边界：*.policy 是编译好的 BPF 字节码，不是文本；写入优先 bind mount（不动物理块、重启自动消失），" +
                    "失败才 remount rw（可能被 AVB 拦，改错可能无法开机）。真实加载 dry-run 只支持 arm64，" +
                    "helper 随脚本 base64 释放，不依赖 NDK。dry-run 只验证「能装上且没杀掉测试程序」，" +
                    "不等于 zygote 一定能正常起所有应用。软重启用 ADB 单条 am restart，回读 zygote pid 没换就补 ctl.restart zygote。",
                style = MaterialTheme.typography.labelSmall,
                color = Color.Gray
            )
        }
    }

    if (showPicker) {
        PathPickerDialog(
            initial = cand.ifBlank { "/sdcard" },
            mode = "file",
            onPick = { cand = it; dryOk = false; showPicker = false },
            onDismiss = { showPicker = false }
        )
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("⚠ 写入 /system 的 seccomp policy") },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    Text("这项改错可能导致无法开机，恢复需要 recovery。")
                    Spacer(Modifier.height(6.dp))
                    Text("目标：$target", style = MaterialTheme.typography.labelSmall)
                    Text("候选：$cand", style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(6.dp))
                    Text("改前已自动备份到 /sdcard，页面常驻「可回滚」卡片可一键恢复 + 软重启。")
                    Text("按你意见 zygote 不再硬禁；若你选的是 zygote / init / system_server 策略，改错整机起不来。")
                    Text("写入后还需点【软重启】让 zygote 重读；bind 模式重启后自动消失，是天然可回滚。")
                    Text("仅在你自己的测试设备上使用。", color = Color(0xFFD32F2F))
                }
            },
            confirmButton = {
                Button(onClick = {
                    showConfirm = false
                    run { exec(SeccompPolicyTools.applyScript(target, cand), true) }
                }) { Text("我确认，写入") }
            },
            dismissButton = { TextButton(onClick = { showConfirm = false }) { Text("取消") } }
        )
    }

    if (showOut) {
        AlertDialog(
            onDismissRequest = { showOut = false },
            title = { Text("执行输出") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer { Text(out) }
                }
            },
            confirmButton = { TextButton(onClick = { showOut = false }) { Text("关闭") } }
        )
    }
}
