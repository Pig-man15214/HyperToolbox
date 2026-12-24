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
import androidx.compose.foundation.lazy.items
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
import com.hyper.toolbox.core.Engine
import com.hyper.toolbox.core.NavBus
import com.hyper.toolbox.core.ShanZhaiTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v61：山寨机真实配置总览（白眼式三列交叉）。
 *
 * 单一 LazyColumn 统一滚动轴（v54 修过的坑：不可滚根 Column + weight 会吃掉列表）。
 * 不占底部导航，入口只在首页快捷入口与能力库 sz.open_ui。
 * 本页默认只读；v62 起「写入实测」是唯一例外：只往 /sdcard/Download 写普通测试文件，结束自动删，不碰裸块。
 */
@Composable
fun ShanZhaiScreen() {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var raw by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("尚未扫描") }
    var rows by remember { mutableStateOf<List<SzRow>>(emptyList()) }
    var showRaw by remember { mutableStateOf(false) }
    var probeOut by remember { mutableStateOf("") }
    var probeBusy by remember { mutableStateOf(false) }
    // v63：导出不再只给一句「已导出」——完整路径 / 文件名 / 报告全文都留在本页。
    var reportOut by remember { mutableStateOf("") }
    var reportPath by remember { mutableStateOf("") }
    var reportBusy by remember { mutableStateOf(false) }

    suspend fun exportReport() {
        reportBusy = true
        reportOut = "生成中…"
        val r = withContext(Dispatchers.IO) {
            Engine.raw(ShanZhaiTools.reportScript(), Backend.SHIZUKU, 90, echoCommand = false)
        }
        reportOut = (if (r.ok) "✓ " else "✗ ") + r.output
        val fileLine = r.output.lineSequence()
            .firstOrNull { it.startsWith("REPORT_FILE=") }
            ?.removePrefix("REPORT_FILE=")
        reportPath = fileLine.orEmpty()
        note = if (r.ok && fileLine != null) "✓ 报告已导出：$fileLine（全文见下方「报告结果」卡）"
        else "✗ 导出失败：${r.output.take(160)}"
        reportBusy = false
    }

    suspend fun scan() {
        busy = true
        note = "扫描中…"
        var last = ""
        var got = false
        for (b in listOf(Backend.SHIZUKU, Backend.ROOT)) {
            val r = withContext(Dispatchers.IO) {
                Engine.raw(ShanZhaiTools.overviewScript(), b, 120, echoCommand = false)
            }
            last = r.output
            if (r.ok && r.output.contains("__SZ_BEGIN__")) {
                raw = r.output
                val parsed = parseSz(r.output)
                rows = parsed
                val warn = parsed.count { it.verdict.contains("疑似") || it.verdict.contains("MISMATCH") }
                note = "✓ 扫描完成（通道：$b）：下方直接列出 ${parsed.size} 条三列交叉结果" +
                    (if (warn > 0) "，其中 $warn 条疑似差异已高亮；要存文件再点「导出报告」" else "；要存文件再点「导出报告」")
                got = true
                break
            }
        }
        if (!got) {
            raw = last.ifBlank { "✗ 两个通道都没能执行探测脚本" }
            rows = emptyList()
            note = "✗ 未能完成扫描：需要 Shizuku 或 Root，且脚本必须真的跑起来（不把没跑说成未命中）"
        }
        busy = false
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("山寨机真实配置读取", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "k68v1 / MT6768 系专用。不读「关于手机」的宣称值，只交叉三层硬证据：" +
                            "系统宣称 → 内核 sysfs → eMMC 寄存器。刷了 Lineage GSI 后 256G 还在，" +
                            "是因为伪装在 system 之下（preloader / LK / eMMC 固件 / 内核 MMC 驱动），" +
                            "GSI 一层都没动。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { scope.launch { scan() } }, enabled = !busy) {
                            Text(if (busy) "扫描中…" else "🔍 开始扫描真实配置")
                        }
                        Button(
                            onClick = { scope.launch { exportReport() } },
                            enabled = !busy && !reportBusy
                        ) { Text(if (reportBusy) "导出中…" else "导出报告（显示全文）") }
                    }
                    Spacer(Modifier.height(6.dp))
                    if (busy || reportBusy) CircularProgressIndicator()
                    Text(note, style = MaterialTheme.typography.labelMedium)
                    Text(
                        "v63：扫描结果直接列在下方；报告固定存到 Download/hypertoolbox/report，" +
                            "带时间戳文件名，导出后这里直接显示完整路径和全文，不用去 Download 里翻。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )
                }
            }
        }

        // v63：导出结果直接给出来，不再让用户自己去 Download 里找新增文件。
        if (reportOut.isNotBlank()) {
            item(key = "report_result") {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("报告结果（导出后直接显示）", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        if (reportPath.isNotBlank()) {
                            Text("目录：/sdcard/Download/hypertoolbox/report", style = MaterialTheme.typography.bodySmall)
                            SelectionContainer {
                                Text("完整路径：$reportPath", style = MaterialTheme.typography.bodySmall)
                            }
                            Text(
                                "文件名：${reportPath.substringAfterLast('/')}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { reportOut = ""; reportPath = "" }) { Text("清除结果") }
                        }
                        Spacer(Modifier.height(6.dp))
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = 420.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            SelectionContainer {
                                Text(reportOut, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("★ 写入实测：可用空间前后对比（v62）", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "先读 df 可用 → 写默认 256MB 数据 → 再读可用，比对减少量、头尾 magic 回读、删除后归还，并与 SEC_COUNT 真容量并列分析。" +
                            "只写一个普通测试文件、结束自动删，绝不写裸块设备；越界 LBA 会回绕覆盖分区表 / boot / metadata。逼近真容量会直接拒绝。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    probeBusy = true
                                    probeOut = "执行中…（写 256MB + 回读校验，最长 10 分钟）"
                                    val r = withContext(Dispatchers.IO) {
                                        Engine.raw(
                                            ShanZhaiTools.writeProbeScript("256", "1", "/sdcard/Download"),
                                            Backend.SHIZUKU, 600, echoCommand = false
                                        )
                                    }
                                    probeOut = (if (r.ok) "✓ " else "✗ ") + r.output
                                    probeBusy = false
                                }
                            },
                            enabled = !probeBusy
                        ) { Text(if (probeBusy) "写入中…" else "写 256MB 实测") }
                        Button(
                            onClick = {
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) {
                                        Engine.raw(
                                            ShanZhaiTools.headroomScript("/sdcard/Download"),
                                            Backend.SHIZUKU, 60, echoCommand = false
                                        )
                                    }
                                    probeOut = (if (r.ok) "✓ " else "✗ ") + r.output
                                }
                            },
                            enabled = !probeBusy
                        ) { Text("只读安全余量") }
                    }
                    if (probeOut.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = 320.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            SelectionContainer {
                                Text(probeOut, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("离线取证（图119 那批 MTKClient dump）", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "不用再去能力库自己搜：点下面按钮直接跳过去并自动筛好整组 7 条。" +
                            "sz.dump_list 出清单，sz.dump_proinfo / nvram / lk / boot / lineage 逐块解析，" +
                            "sz.dump_compare 把离线与在线并排。纯本地文件，不需要 root。\n" +
                            "⚠ proinfo / nvram 含 IMEI 与无线校准数据，只在本地看，别上传别发人。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { NavBus.goCaps("分区镜像离线取证") }) {
                            Text("📂 打开离线取证（自动筛好）")
                        }
                        Button(onClick = { NavBus.goCaps("sz.dump_list") }) {
                            Text("★ 直达镜像清单")
                        }
                    }
                }
            }
        }

        if (rows.isNotEmpty()) {
            item(key = "scan_summary") {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = Color(0xFFE8F5E9)
                    )
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "✓ 本次扫描结果：${rows.size} 条三列交叉（下方逐条展开）",
                            style = MaterialTheme.typography.titleSmall
                        )
                        val warn = rows.filter {
                            it.verdict.contains("疑似") || it.verdict.contains("MISMATCH")
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (warn.isEmpty()) "未发现标记「疑似」的差异项；原始证据可点最下方「查看原始输出」。"
                            else "疑似差异 ${warn.size} 条（已用橙色高亮）：",
                            style = MaterialTheme.typography.bodySmall
                        )
                        warn.forEach {
                            Text("• ${it.label}：${it.verdict}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        if (rows.isEmpty()) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("尚无结果", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "点上面「开始扫描」。读不到的字段一律写「无法判定」，" +
                                "不会把没读到说成没有，也不会把命令返回 0 当成功。",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        } else {
            items(rows, key = { it.label }) { r ->
                val warn = r.verdict.contains("疑似") || r.verdict.contains("MISMATCH")
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (warn) Color(0xFFFFF3E0)
                        else MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(r.label, style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        Text("宣称：${r.claim}", style = MaterialTheme.typography.bodySmall)
                        Text("内核：${r.kernel}", style = MaterialTheme.typography.bodySmall)
                        Text("寄存器/硬件：${r.reg}", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            r.verdict,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (warn) Color(0xFFB45309) else Color.Gray
                        )
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { showRaw = !showRaw }) {
                            Text(if (showRaw) "收起原始输出" else "查看原始输出 / 证据")
                        }
                    }
                    if (showRaw) {
                        Spacer(Modifier.height(8.dp))
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = 420.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            SelectionContainer {
                                Text(
                                    raw.ifBlank { "(空)" },
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                "边界：除「写入实测」外本页只读，写入实测也只写普通文件、不碰裸块。root 下的「显示层恢复」在能力库 szr.* 组，逐项回读校验；" +
                    "写 EXT_CSD / 刷 preloader / 改内核驱动一律不做，那是 PC 侧 BROM 工程，写错变砖。",
                style = MaterialTheme.typography.labelSmall,
                color = Color.Gray
            )
        }
    }
}

private data class SzRow(
    val label: String,
    val claim: String,
    val kernel: String,
    val reg: String,
    val verdict: String
)

/** 只认块内 __SZ_ROW__ 行，命令回显 / 其它输出不会混进来 */
private fun parseSz(out: String): List<SzRow> =
    out.lineSequence()
        .filter { it.startsWith("__SZ_ROW__|") }
        .map { it.removePrefix("__SZ_ROW__|").split("|") }
        .filter { it.size >= 5 }
        .map { SzRow(it[0], it[1], it[2], it[3], it.drop(4).joinToString("|")) }
        .toList()
