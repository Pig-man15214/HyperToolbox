package com.hyper.toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.DeviceTuneTools
import com.hyper.toolbox.core.Engine
import com.hyper.toolbox.core.NavBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v64：内核调校页。
 *
 * 单一 LazyColumn（v54 的坑：不可滚根 Column + weight 会吃掉列表）。
 * 探测与预设按钮的结果直接显示在顶部「执行结果」卡，点完自动滚回去，不用自己翻。
 * 精细参数（khz / key / node / governor）不在这里造轮子，跳能力库 tune.* 执行弹窗。
 * 底栏仍 5 项，入口只在首页快捷入口与能力库 tune.open_ui。
 */
@Composable
fun DeviceTuneScreen() {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var busy by remember { mutableStateOf(false) }
    var label by remember { mutableStateOf("尚未执行") }
    var out by remember { mutableStateOf("") }

    suspend fun run(name: String, script: String, timeout: Long, preferRoot: Boolean = false) {
        busy = true
        label = "$name（执行中…）"
        out = "执行中…"
        val order = if (preferRoot) listOf(Backend.ROOT, Backend.SHIZUKU)
        else listOf(Backend.SHIZUKU, Backend.ROOT)
        var used: Backend? = null
        for (b in order) {
            val r = withContext(Dispatchers.IO) {
                Engine.raw(script, b, timeout, echoCommand = false)
            }
            out = (if (r.ok) "✓ " else "✗ ") + r.output
            if (r.ok) {
                used = b
                break
            }
            // 后端起来了、是脚本自己判失败：不要换身份再跑一遍写操作
            if (!r.output.contains("当前不可用")) {
                used = b
                break
            }
        }
        label = name + (used?.let { "（通道：$it）" } ?: "")
        if (used == null) out = "✗ 两个通道都不可用：请先在「激活」页开启 Shizuku 或 Root"
        busy = false
        // 结果卡固定在第 2 项，滚回去让用户立刻看到
        listState.animateScrollToItem(1)
    }

    fun fire(name: String, script: String, timeout: Long = 60, preferRoot: Boolean = false) {
        scope.launch { run(name, script, timeout, preferRoot) }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("内核调校 / 硬件参数", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "UART 串口、build.prop、CPU/GPU 最值频率、CPU/I/O 调度器、温控预设。" +
                            "所有写入逐节点回读，改前自动存基线到 Download/hypertoolbox/backup/tune；" +
                            "预设不关温控，关温控单列 DANGER。读不到节点一律写「无法判定」，不猜路径含义。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { fire("环境总探测", DeviceTuneTools.envScript(), 40) },
                            enabled = !busy, modifier = Modifier.weight(1f)
                        ) { Text("🔍 环境总探测", style = MaterialTheme.typography.labelSmall) }
                        Button(
                            onClick = { NavBus.goCaps("内核调校 / 硬件参数") },
                            enabled = true, modifier = Modifier.weight(1f)
                        ) { Text("⚙ 能力库完整参数", style = MaterialTheme.typography.labelSmall) }
                    }
                    Spacer(Modifier.height(6.dp))
                    if (busy) CircularProgressIndicator()
                }
            }
        }

        item {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFF5F5F5))
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text("执行结果 · $label", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    if (out.isBlank()) {
                        Text("点下面任意探测 / 预设按钮，结果直接显示在这里（会自动滚回本卡）。",
                            style = MaterialTheme.typography.bodySmall)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { out = ""; label = "尚未执行" }) {
                                Text("清除结果", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = 420.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            SelectionContainer {
                                Text(out, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("① UART 串口", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "只列 console= 参数、/proc/tty/drivers、/sys/class/tty、/dev 候选与 dmesg 线索。" +
                            "绝不直接 cat 字符设备：手机串口常连基带 AT 通道，读数据流会阻塞或干扰通信。" +
                            "要限时抓字节去能力库 tune.uart_read（DANGER）。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { fire("UART 串口探测", DeviceTuneTools.uartScanScript(), 40) },
                        enabled = !busy, modifier = Modifier.fillMaxWidth()
                    ) { Text("🔌 扫描 UART 串口（只读）") }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("② build.prop", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "多份 build.prop 逐一定位 + getprop 快照。三种改法在能力库 tune.buildprop_set：" +
                            "setprop 只改运行时、resetprop 不落盘、改文件要 remount 且可能被 AVB 拦到无法开机。" +
                            "改前自动备份，改后回读，可用 tune.buildprop_restore 恢复。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { fire("build.prop 定位", DeviceTuneTools.buildPropScanScript(), 40) },
                            enabled = !busy, modifier = Modifier.weight(1f)
                        ) { Text("📄 定位与快照", style = MaterialTheme.typography.labelSmall) }
                        Button(
                            onClick = { NavBus.goCaps("tune.buildprop_set") },
                            enabled = true, modifier = Modifier.weight(1f)
                        ) { Text("✎ 去改属性", style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("③ CPU / GPU 最值频率", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "CPU 看 policy*/ 的 min/max、可用频率表；GPU 各厂商节点完全不同，" +
                            "本工具只列候选与可写性，不替你猜哪个是最大/最小值。" +
                            "修改要填真实 kHz 与确切节点，在能力库 tune.cpu_freq / tune.gpu_freq。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { fire("CPU 频率探测", DeviceTuneTools.cpuScanScript(), 40) },
                            enabled = !busy, modifier = Modifier.weight(1f)
                        ) { Text("🧠 CPU 扫描", style = MaterialTheme.typography.labelSmall) }
                        Button(
                            onClick = { fire("GPU 节点探测", DeviceTuneTools.gpuScanScript(), 40) },
                            enabled = !busy, modifier = Modifier.weight(1f)
                        ) { Text("🎮 GPU 扫描", style = MaterialTheme.typography.labelSmall) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { NavBus.goCaps("tune.cpu_freq") },
                            enabled = true, modifier = Modifier.weight(1f)
                        ) { Text("改 CPU 频率", style = MaterialTheme.typography.labelSmall) }
                        Button(
                            onClick = { NavBus.goCaps("tune.gpu_freq") },
                            enabled = true, modifier = Modifier.weight(1f)
                        ) { Text("改 GPU 频率", style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("④ 调度器", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "CPU governor 与 I/O scheduler 的可用表 / 当前值。选择前先看表里有哪些，" +
                            "不支持的值直接拒绝；写入逐节点回读。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { fire("调度器探测", DeviceTuneTools.schedScanScript(), 40) },
                            enabled = !busy, modifier = Modifier.weight(1f)
                        ) { Text("🔀 可用值扫描", style = MaterialTheme.typography.labelSmall) }
                        Button(
                            onClick = { NavBus.goCaps("tune.sched_set") },
                            enabled = true, modifier = Modifier.weight(1f)
                        ) { Text("选择调度器", style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("⑤ 温控预设", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "performance 拉满 CPU 上限 / balanced 恢复 / cool 降中位 + powersave / restore 回基线。" +
                            "四个预设都不关温控（过热会伤硬件）；非 restore 预设自动先存基线。" +
                            "关温控只在能力库 tune.thermal_mode（DANGER）里单独给。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { fire("温控节点探测", DeviceTuneTools.thermalScanScript(), 40) },
                            enabled = !busy, modifier = Modifier.weight(1f)
                        ) { Text("🌡 温控扫描", style = MaterialTheme.typography.labelSmall) }
                        Button(
                            onClick = { fire("保存基线", DeviceTuneTools.snapshotScript(), 60, true) },
                            enabled = !busy, modifier = Modifier.weight(1f)
                        ) { Text("💾 保存基线", style = MaterialTheme.typography.labelSmall) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { fire("预设·性能", DeviceTuneTools.thermalPresetScript("performance"), 120, true) },
                            enabled = !busy, modifier = Modifier.weight(1f)
                        ) { Text("🔥 性能", style = MaterialTheme.typography.labelSmall) }
                        Button(
                            onClick = { fire("预设·均衡", DeviceTuneTools.thermalPresetScript("balanced"), 120, true) },
                            enabled = !busy, modifier = Modifier.weight(1f)
                        ) { Text("⚖ 均衡", style = MaterialTheme.typography.labelSmall) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { fire("预设·清凉", DeviceTuneTools.thermalPresetScript("cool"), 120, true) },
                            enabled = !busy, modifier = Modifier.weight(1f)
                        ) { Text("❄ 清凉", style = MaterialTheme.typography.labelSmall) }
                        Button(
                            onClick = { fire("一键恢复基线", DeviceTuneTools.restoreScript(), 90, true) },
                            enabled = !busy, modifier = Modifier.weight(1f)
                        ) { Text("↩ 一键恢复", style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        }

        item {
            Text(
                "边界：sysfs 回读一致 ≠ 硬件真跑在那个频率；Shizuku shell(2000) 常被 SELinux 拦，多数写入需要 Root。" +
                    "改 build.prop / 关温控可能变砖或过热，请先备份数据、确保能进 recovery。" +
                    "本工具不刷分区、不改内核驱动、不做开机自启。完整说明在能力库 tune.faq。",
                style = MaterialTheme.typography.labelSmall,
                color = Color.Gray
            )
        }
    }
}
