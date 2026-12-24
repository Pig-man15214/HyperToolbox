package com.hyper.toolbox.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.MimeTypeMap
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.Engine
import com.hyper.toolbox.core.ExecResult
import com.hyper.toolbox.core.FileEntry
import com.hyper.toolbox.core.FileListing
import com.hyper.toolbox.core.FileNav
import com.hyper.toolbox.core.FileOps
import com.hyper.toolbox.core.PermBits
import com.hyper.toolbox.core.StatusCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun humanSize(n: Long): String = when {
    n >= (1L shl 30) -> "%.1f GB".format(n / 1073741824.0)
    n >= (1L shl 20) -> "%.1f MB".format(n / 1048576.0)
    n >= (1L shl 10) -> "%.1f KB".format(n / 1024.0)
    else -> "$n B"
}

/** v38：接受 `yyyy-MM-dd HH:mm:ss` / `yyyy-MM-dd HH:mm` / `yyyyMMddHHmmss` */
private fun parseTime(s: String): Long? {
    val d = s.filter { it.isDigit() }
    val pat = when (d.length) {
        14 -> "yyyyMMddHHmmss"
        12 -> "yyyyMMddHHmm"
        else -> return null
    }
    val f = SimpleDateFormat(pat, Locale.getDefault())
    f.isLenient = false
    return runCatching { f.parse(d)?.time }.getOrNull()
}

private fun fmtTime(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(ms))

/** v35：默认「应用自身」，不碰 shell；只有明确切档才用高身份 */
private enum class FmMode(val label: String) {
    LOCAL("应用自身"),
    SHIZUKU("Shizuku"),
    ROOT("Root");

    val backend: Backend? get() = when (this) {
        LOCAL -> null
        SHIZUKU -> Backend.SHIZUKU
        ROOT -> Backend.ROOT
    }
}

/**
 * v36：参考 MT 管理器「权限」弹窗的 Material3 版本。
 * 3×3 勾选（所有者 / 用户组 / 其它 × 读 / 写 / 执行）+ 设置UID / 设置GID / 粘滞，
 * 底下实时显示 `rw-r--r--（644）`，也可以直接填 777 / 4755，两个方向联动。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChmodDialog(
    entry: FileEntry,
    isLocal: Boolean,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit
) {
    val initial = remember(entry.path, entry.perms) { PermBits.fromSymbol(entry.perms) }
    var owner by remember { mutableStateOf(initial.owner) }
    var group by remember { mutableStateOf(initial.group) }
    var other by remember { mutableStateOf(initial.other) }
    var suid by remember { mutableStateOf(initial.suid) }
    var sgid by remember { mutableStateOf(initial.sgid) }
    var sticky by remember { mutableStateOf(initial.sticky) }
    var octalText by remember { mutableStateOf(initial.octal()) }
    var octalError by remember { mutableStateOf(false) }

    fun current() = PermBits(owner, group, other, suid, sgid, sticky)

    fun applyBits(b: PermBits) {
        owner = b.owner; group = b.group; other = b.other
        suid = b.suid; sgid = b.sgid; sticky = b.sticky
        octalText = b.octal()
        octalError = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("权限") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(entry.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                Text("当前：${entry.perms}  ·  ${entry.owner}:${entry.group}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace, color = Color.Gray)
                Spacer(Modifier.height(8.dp))

                // v37：预设优先，日常不用手敲（DS 建议）
                Text("常用预设（点一下即用）：",
                    style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("600", "644", "700", "755", "777").forEach { preset ->
                        AssistChip(
                            onClick = { applyBits(PermBits.fromOctal(preset)!!) },
                            label = { Text(preset) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))

                // 表头
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(72.dp))
                    listOf("读", "写", "执行").forEach { h ->
                        Text(h, modifier = Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(Modifier.height(4.dp))

                // 三行 × 三列
                listOf("所有者", "用户组", "其它").forEachIndexed { idx, label ->
                    val value = when (idx) { 0 -> owner; 1 -> group; else -> other }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.width(72.dp),
                            style = MaterialTheme.typography.bodyMedium)
                        listOf(4, 2, 1).forEach { bit ->
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                Checkbox(
                                    checked = value and bit != 0,
                                    onCheckedChange = {
                                        val nv = value.xor(bit)
                                        applyBits(
                                            when (idx) {
                                                0 -> current().copy(owner = nv)
                                                1 -> current().copy(group = nv)
                                                else -> current().copy(other = nv)
                                            }
                                        )
                                    }
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text("— 特殊权限 —", style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    listOf(
                        Triple("设置UID", suid, 4),
                        Triple("设置GID", sgid, 2),
                        Triple("粘滞", sticky, 1)
                    ).forEach { (label, checked, which) ->
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    applyBits(
                                        when (which) {
                                            4 -> current().copy(suid = it)
                                            2 -> current().copy(sgid = it)
                                            else -> current().copy(sticky = it)
                                        }
                                    )
                                }
                            )
                            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    "${current().rwx()}  (${current().octal()})",
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(current().symbolic(), style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace, color = Color.Gray,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = octalText,
                    onValueChange = { t ->
                        octalText = t
                        val b = PermBits.fromOctal(t)
                        octalError = b == null
                        if (b != null) {
                            owner = b.owner; group = b.group; other = b.other
                            suid = b.suid; sgid = b.sgid; sticky = b.sticky
                        }
                    },
                    singleLine = true,
                    isError = octalError,
                    label = { Text("直接填八进制：777 / 644 / 4755 / 1777") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                if (octalError) {
                    Text("只接受 3 位或 4 位、每位 0~7 的八进制",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "⚠ chmod 不是万能钥匙：只改权限位（ugo mode），改不了 SELinux 上下文" +
                        "（如 u:object_r:app_data_file:s0）。Android 上标签往往比 mode 更要紧，" +
                        "改错可能导致应用读不到自己的数据。确定后会立刻回读 ls -ldZ 显示实际结果。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFC78600)
                )
                if (isLocal) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "⚠ 当前「应用自身」档只能近似设所有者 r/w/x；" +
                            "组 / 其它 / 特殊位要切 Shizuku 或 Root 才是精确的 ${current().octal()}。",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFC78600)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !octalError,
                onClick = { onApply(PermBits.fromOctal(octalText)?.octal() ?: current().octal()) }
            ) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun AttrLine(label: String, value: String, edit: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(68.dp),
            style = MaterialTheme.typography.labelMedium, color = Color.Gray)
        Text(value, Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace)
        if (edit != null) TextButton(onClick = edit) { Text("修改") }
    }
}

/**
 * v38：结构化属性弹窗，参照 MT「属性」页 —— 权限 / 所有者 / 用户组 / 修改时间
 * 四行各带「修改」，点一下直接进对应编辑弹窗，不用回列表里翻。
 */
@Composable
private fun AttrDialog(
    entry: FileEntry,
    info: Map<String, String>,
    onDismiss: () -> Unit,
    onEditPerm: () -> Unit,
    onEditOwner: () -> Unit,
    onEditTime: () -> Unit
) {
    fun v(k: String) = info[k]?.takeIf { it.isNotBlank() } ?: "—"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("属性", maxLines = 1) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(entry.name, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                Text(entry.path, style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace, color = Color.Gray)
                Spacer(Modifier.height(10.dp))
                if (info.isEmpty()) {
                    Text("✗ 没读到结构化属性（命令失败或 ROM 的 stat 输出不同）。" +
                        "可切到 Shizuku / Root 重试，或退回「属性（原始 stat）」。",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
                AttrLine("类型", v("TYPE"))
                AttrLine("大小", humanSize(v("SIZE").toLongOrNull() ?: entry.size))
                AttrLine("权限", "${v("PERMS")}  (${v("MODE")})", onEditPerm)
                AttrLine("所有者", "${v("OWNER")} - ${v("UID")}", onEditOwner)
                AttrLine("用户组", "${v("GROUP")} - ${v("GID")}", onEditOwner)
                AttrLine("修改时间", v("MTIME"), onEditTime)
                Spacer(Modifier.height(4.dp))
                Text("SELinux：${v("SELINUX")}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace, color = Color.Gray)
                Spacer(Modifier.height(8.dp))
                Text("所有修改都会回读实际结果：命令返回 0 但没改成功会明确报 ✗，不装成功。" +
                    " /sdcard 是 FUSE/sdcardfs 模拟存储，mode、uid、gid 常被挂载选项固定，Root 也一样。",
                    style = MaterialTheme.typography.labelSmall, color = Color(0xFFC78600))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

/** v38：更改所有者 / 用户组，参照 MT 的 `u0_a0 - 10000` 下拉，做成预设 chips + 数字输入 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OwnerDialog(
    entry: FileEntry,
    onDismiss: () -> Unit,
    onApply: (uid: String, gid: String, recursive: Boolean) -> Unit
) {
    var uid by remember { mutableStateOf("") }
    var gid by remember { mutableStateOf("") }
    var recursive by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("所有者 / 用户组", maxLines = 1) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(entry.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                Text("当前：${entry.owner} : ${entry.group}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace, color = Color.Gray)
                Spacer(Modifier.height(8.dp))
                Text("常用 UID（点一下填入，留空 = 保持原值）：",
                    style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FileOps.COMMON_UIDS.forEach { p ->
                        AssistChip(onClick = { uid = p.id.toString() }, label = { Text("${p.name} - ${p.id}") })
                    }
                }
                OutlinedTextField(
                    value = uid, onValueChange = { uid = it.filter { c -> c.isDigit() || c == '-' } },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("所有者 UID") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                Spacer(Modifier.height(8.dp))
                Text("常用 GID：", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FileOps.COMMON_GIDS.forEach { p ->
                        AssistChip(onClick = { gid = p.id.toString() }, label = { Text("${p.name} - ${p.id}") })
                    }
                }
                OutlinedTextField(
                    value = gid, onValueChange = { gid = it.filter { c -> c.isDigit() || c == '-' } },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("用户组 GID") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                if (entry.isDir) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = recursive, onCheckedChange = { recursive = it })
                        Text("递归到目录内所有文件（-R）", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("⚠ chown 一般需要 root；/sdcard 是 FUSE/sdcardfs 模拟存储，uid/gid 由挂载选项固定，" +
                    "命令返回 0 也可能没改。执行后会回读 %u/%g 比对，不生效明确报 ✗。" +
                    "「应用自身」档没有 chown 的 File API，会直接拒绝。",
                    style = MaterialTheme.typography.labelSmall, color = Color(0xFFC78600))
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(uid.trim(), gid.trim(), recursive) }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** v38：修改时间，参照 MT 的「当前时间 / 取消 / 确定」三按钮 */
@Composable
private fun TimeDialog(
    entry: FileEntry,
    initial: String,
    onDismiss: () -> Unit,
    onApply: (text: String, now: Boolean) -> Unit
) {
    var text by remember { mutableStateOf(initial) }
    var nowFlag by remember { mutableStateOf(false) }
    var bad by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改时间", maxLines = 1) },
        text = {
            Column {
                Text(entry.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; nowFlag = false; bad = false },
                    singleLine = true, isError = bad,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("yyyy-MM-dd HH:mm:ss") }
                )
                if (bad) Text("时间格式不对，或不是合法日期",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(6.dp))
                Text("也接受 yyyy-MM-dd HH:mm 或 yyyyMMddHHmmss；touch -c 不会创建文件。" +
                    "执行后回读 stat %y 比对，不生效明确报 ✗。",
                    style = MaterialTheme.typography.labelSmall, color = Color.Gray)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (!nowFlag && parseTime(text) == null) { bad = true; return@TextButton }
                onApply(text, nowFlag)
            }) { Text("确定") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    text = fmtTime(System.currentTimeMillis()); nowFlag = true; bad = false
                }) { Text("当前时间") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}

/**
 * v35 轻量文件管理器。定位说清楚：**不是 MT / NP 的完整移植**。
 *
 * 身份三档（用户问「管理所有文件的权限不就可以了吗」→ 默认最低档）：
 *  - 应用自身：java.io.File + MANAGE_EXTERNAL_STORAGE，逛 /sdcard 不需要任何 shell
 *  - Shizuku / Root：进 /data/user/0/<pkg>（0700，所有文件访问权限也读不到）
 *
 * UI：结果一律进**弹出框**（不再占底部常驻输出框，列表能撑满屏幕）；
 * v35 起内置预览按钮换成「用其他应用打开」；属性 / 哈希 / 占用 / 查找也都用弹窗。
 * v36：权限改成九宫格弹窗、哈希扩到 7 种、新增「移动到」（复制→校验→删原）。
 *
 * 没做的：双窗口、压缩解压、文本编辑保存、APK 反编译、缩略图、批量多选、回收站。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileManagerScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current

    var path by remember { mutableStateOf(FileNav.pendingPath ?: "/sdcard") }
    var pathInput by remember { mutableStateOf(path) }
    var mode by remember { mutableStateOf(FmMode.LOCAL) }
    var usedMode by remember { mutableStateOf(FmMode.LOCAL) }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    var count by remember { mutableStateOf(0) }
    var truncated by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }

    var resultDialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    var selected by remember { mutableStateOf<FileEntry?>(null) }
    var inputAction by remember { mutableStateOf<String?>(null) }
    var inputValue by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<FileEntry?>(null) }
    var chmodTarget by remember { mutableStateOf<FileEntry?>(null) }
    // v38：结构化属性弹窗 + 所有者/用户组 + 修改时间
    var attrTarget by remember { mutableStateOf<Pair<FileEntry, Map<String, String>>?>(null) }
    var ownerTarget by remember { mutableStateOf<FileEntry?>(null) }
    var timeTarget by remember { mutableStateOf<FileEntry?>(null) }

    val allFiles by remember { mutableStateOf(FileOps.hasAllFilesAccess()) }

    LaunchedEffect(Unit) {
        StatusCenter.requestRefresh()
        FileNav.pendingPath?.let { p ->
            path = p
            pathInput = p
            // 从应用详情跳进来的是 /data/user/0/<pkg>，应用自身读不到 → 直接切 Shizuku
            if (!p.startsWith("/sdcard") && !p.startsWith("/storage/emulated")) {
                mode = FmMode.SHIZUKU
                hint = "已从应用详情跳到内部数据目录，自动切 Shizuku（所有文件访问权限读不到 0700 私有目录）"
            } else {
                hint = "已从应用详情跳转"
            }
            FileNav.pendingPath = null
        }
    }

    suspend fun load(p: String) {
        busy = true
        var listing: FileListing
        var used = mode
        if (mode == FmMode.LOCAL) {
            val local = withContext(Dispatchers.IO) { FileOps.listLocal(p) }
            if (local.denied) {
                // v51：应用自身列不动（根目录 /、/system 等）→ 自动 Shizuku → Root，
                // 不再把「能列」误判成「读不到」并丢给用户手动切档。MT 能进根目录
                // 就是因为列目录不做 canRead() 前置硬拦、列不动就换更高通道。
                val cmd = FileOps.listCmd(p)
                var r = Engine.raw(cmd, Backend.SHIZUKU, 60, echoCommand = false)
                used = FmMode.SHIZUKU
                if (!r.ok || FileOps.needsRoot(r.output)) {
                    val rr = Engine.raw(cmd, Backend.ROOT, 60, echoCommand = false)
                    if (rr.ok) { r = rr; used = FmMode.ROOT }
                }
                listing = FileOps.parse(r.output, p)
                hint = "应用自身读不到该目录，已自动用 ${used.label} 读取（身份栏已标注）"
            } else {
                listing = local
            }
        } else {
            val cmd = FileOps.listCmd(p)
            var r = Engine.raw(cmd, mode.backend!!, 60, echoCommand = false)
            // Shizuku 读不到 0700 目录 → 自动升 Root（沿用 v33 行为，但起点是低权限档）
            if ((!r.ok || FileOps.needsRoot(r.output)) && mode == FmMode.SHIZUKU) {
                val rr = Engine.raw(cmd, Backend.ROOT, 60, echoCommand = false)
                if (rr.ok && !FileOps.needsRoot(rr.output)) {
                    r = rr
                    used = FmMode.ROOT
                    hint = "该目录需要 root，已自动用 Root 读取"
                }
            }
            listing = FileOps.parse(r.output, p)
            if (!r.ok && listing.errors.isEmpty()) {
                listing = listing.copy(errors = listOf("命令执行失败（退出码非 0）：${
                    r.output.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty()
                }"))
            }
        }
        entries = listing.entries
        errors = listing.errors
        count = listing.total
        truncated = listing.truncated
        usedMode = used
        if (listing.entries.isEmpty() && listing.errors.isEmpty()) {
            hint = "目录为空，或当前身份看不到里面的内容"
        }
        busy = false
    }

    LaunchedEffect(path, mode) { load(path) }

    /** v38：属性弹窗的结构化数据。shell 档用带块标记的 attrCmd，LOCAL 用 File API */
    suspend fun loadAttr(e: FileEntry): Map<String, String> {
        if (mode == FmMode.LOCAL) return withContext(Dispatchers.IO) {
            val f = File(e.path)
            mapOf(
                "NAME" to e.name,
                "TYPE" to if (f.isDirectory) "目录" else if (f.isFile) "文件" else "其他",
                "PERMS" to e.perms, "MODE" to "（应用自身档不可见）",
                "UID" to "—", "OWNER" to e.owner,
                "GID" to "—", "GROUP" to e.group,
                "SIZE" to f.length().toString(),
                "MTIME" to fmtTime(f.lastModified()),
                "SELINUX" to "（应用自身档不可见，切 Shizuku / Root 可看 ls -ldZ）"
            )
        }
        val r = Engine.raw(FileOps.attrCmd(e.path), mode.backend!!, 30, echoCommand = false)
        return FileOps.parseAttr(r.output)
    }

    fun openAttr(e: FileEntry) {
        scope.launch {
            busy = true
            val info = loadAttr(e)
            attrTarget = e to info
            busy = false
        }
    }

    fun go(p: String) {
        val n = FileOps.normalize(p)
        path = n
        pathInput = n
        query = ""
        hint = ""
    }

    /**
     * 统一执行：LOCAL 走 File API，其余走 shell；结果一律进弹窗，不占页面高度。
     * v38 两处修正：
     * ① LOCAL 以前 `ExecResult(local != null, ...)` 恒为成功 —— 文本里明明写着 ✗ 也报 ✓，
     *    现在按「有没有 ✗ 行」判定（FileOps 的 local 函数失败一律以 ✗ 开头）。
     * ② 验证类操作（chmod/chown/touch）在 Shizuku 失败时自动用 Root 再跑一次，
     *    把两次输出都留着 —— 这样「切 Root 也没用」是实测结论，不是我嘴上说。
     */
    fun perform(
        label: String,
        cmd: (() -> String)? = null,
        local: (suspend () -> String)? = null,
        refresh: Boolean = false,
        retryRoot: Boolean = false
    ) {
        scope.launch {
            busy = true
            var header = if (mode == FmMode.LOCAL) "应用自身（无需 shell）" else usedMode.label
            val r: ExecResult = if (mode == FmMode.LOCAL) {
                val text = if (local != null) withContext(Dispatchers.IO) { local() }
                else "✗ 当前是「应用自身」档，这个操作需要 shell —— 请点上面切到 Shizuku 或 Root。"
                val failed = text.lineSequence().any { it.trimStart().startsWith("✗") }
                ExecResult(local != null && !failed, text, null)
            } else {
                var first = Engine.raw(cmd!!(), mode.backend!!, 90, echoCommand = false)
                if (!first.ok && retryRoot && mode == FmMode.SHIZUKU) {
                    val second = Engine.raw(cmd(), Backend.ROOT, 90, echoCommand = false)
                    val both = first.output + "\n\n=== 自动升级到 Root 重试 ===\n" + second.output +
                        "\n" + (if (second.ok) "✓ Root 下成功" else "✗ Root 下仍未生效 —— 不是权限不足，见上方诊断")
                    if (second.ok) {
                        header = "Shizuku 失败 → 自动升级 Root 成功"
                        first = second
                        first = ExecResult(true, both, null)
                    } else {
                        header = "Shizuku 失败 → Root 重试也失败"
                        first = ExecResult(false, both, null)
                    }
                }
                first
            }
            resultDialog = (if (r.ok) label else "✗ 未生效：$label") to buildString {
                appendLine("身份：$header")
                appendLine()
                append(r.output)
                appendLine()
                appendLine(if (r.ok) "✓ 执行成功（已回读确认实际结果）" else "✗ 未生效 / 执行失败（见上，已回读实际结果）")
            }.trimEnd()
            busy = false
            if (refresh) load(path)
        }
    }

    /** 用其他应用打开：/sdcard 直接 FileProvider；/data 下先复制到公共目录再分享 */
    fun openWith(e: FileEntry) {
        scope.launch {
            busy = true
            var target = e.path
            var copied = false
            val onSd = e.path.startsWith("/sdcard") || e.path.startsWith("/storage/emulated")
            if (!onSd) {
                if (mode == FmMode.LOCAL) {
                    resultDialog = "用其他应用打开" to "当前是「应用自身」档，读不到这个私有目录。\n请切到 Shizuku / Root 后再打开（会先复制一份到 Download）。"
                    busy = false
                    return@launch
                }
                val safe = e.name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "file" }
                val dst = "/sdcard/Download/HyperToolbox-open/$safe"
                val r = Engine.raw(FileOps.copyToPublicCmd(e.path, dst), mode.backend!!, 60,
                    echoCommand = false)
                if (!r.ok) {
                    resultDialog = "复制失败" to r.output + "\n\n无法把文件复制到公共目录，因此没法交给其他应用。"
                    busy = false
                    return@launch
                }
                target = dst
                copied = true
            }
            val file = File(target)
            val res = runCatching {
                val uri = FileProvider.getUriForFile(
                    ctx, "${ctx.packageName}.fileprovider", file
                )
                val ext = file.extension.lowercase()
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
                val view = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                // createChooser 时权限不一定传给最终目标，显式给所有候选授权
                val candidates = ctx.packageManager.queryIntentActivities(view, 0)
                candidates.forEach { ri ->
                    runCatching {
                        ctx.grantUriPermission(
                            ri.activityInfo.packageName, uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                }
                ctx.startActivity(Intent.createChooser(view, "用其他应用打开").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                "已交给系统选择器。\n\n文件：${file.absolutePath}\n" +
                    "类型：$mime\n" +
                    (if (copied) "⚠ 这是从私有目录复制到 Download 的副本，原件未动。\n" else "") +
                    "可处理的应用：${candidates.size} 个" +
                    (if (candidates.isEmpty()) "\n（没找到能打开这类文件的应用，部分 ROM 会直接报「无应用可用」）" else "")
            }
            resultDialog = "用其他应用打开" to res.fold(
                onSuccess = { it },
                onFailure = { "✗ 打不开：${it.javaClass.simpleName}: ${it.message}\n\n" +
                    "路径：${file.absolutePath}" }
            )
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("📂 文件管理器", style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f))
            Text(
                when (usedMode) {
                    FmMode.LOCAL -> "● 应用自身（无 shell）"
                    FmMode.SHIZUKU -> "● Shizuku (shell)"
                    FmMode.ROOT -> "● Root (uid 0)"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (usedMode == FmMode.LOCAL) Color(0xFF2E7D32) else Color(0xFFC78600)
            )
        }
        Text(
            "轻量版：浏览 / 属性 / 哈希 / 比较 / 复制并校验 / 移动（mv 优先）/ 权限预设 / SELinux 标签 / 用其他应用打开。" +
                "结果全用弹窗；没有双窗口、压缩解压、文本编辑与 APK 反编译。",
            style = MaterialTheme.typography.labelSmall,
            color = Color.Gray
        )
        Spacer(Modifier.height(8.dp))

        // 身份：默认最低档
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("身份：", style = MaterialTheme.typography.labelMedium)
            FmMode.entries.forEach { m ->
                TextButton(onClick = { mode = m; usedMode = m; hint = "" }) {
                    Text(m.label,
                        color = if (mode == m) MaterialTheme.colorScheme.primary else Color.Gray,
                        style = MaterialTheme.typography.labelMedium)
                }
            }
            Spacer(Modifier.weight(1f))
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        }
        Text(
            "默认「应用自身」：/sdcard 靠「所有文件访问权限」直接读，不需要 Shizuku。" +
                "只有 /data/user/0/<pkg> 这类 0700 私有目录才需要切 Shizuku / Root。",
            style = MaterialTheme.typography.labelSmall,
            color = Color.Gray
        )
        if (!allFiles && Build.VERSION.SDK_INT >= 30) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("⚠ 未开启「所有文件访问权限」，列表可能不全",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFC78600), modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    runCatching {
                        ctx.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:${ctx.packageName}")
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }) { Text("去授权") }
            }
        }
        Spacer(Modifier.height(6.dp))

        // 路径
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = pathInput,
                onValueChange = { pathInput = it },
                singleLine = true,
                modifier = Modifier.weight(1f),
                label = { Text("路径") }
            )
            Spacer(Modifier.width(6.dp))
            Button(onClick = { go(pathInput) }) { Text("前往") }
        }
        Spacer(Modifier.height(6.dp))

        // 书签
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FileOps.BOOKMARKS.forEach { b ->
                AssistChip(onClick = { go(b.path) }, label = { Text(b.label) })
            }
        }
        Spacer(Modifier.height(6.dp))

        // 工具行
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = { go(FileOps.parent(path)) }) { Text("↑ 上一级") }
            Button(onClick = { scope.launch { load(path) } }) { Text("刷新") }
            Button(onClick = {
                inputAction = "mkdir"; inputValue = FileOps.child(path, "新建文件夹")
            }) { Text("+ 文件夹") }
            Button(onClick = { showSearch = !showSearch }) { Text(if (showSearch) "收起" else "查找") }
        }
        if (showSearch) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    modifier = Modifier.weight(1f), label = { Text("筛名字 / 往下找 2 层") }
                )
                Spacer(Modifier.width(6.dp))
                Button(onClick = {
                    if (query.isNotBlank()) perform(
                        "查找「$query」",
                        cmd = { FileOps.findCmd(path, query) },
                        local = { FileOps.localFind(path, query) }
                    )
                }) { Text("全目录找") }
            }
        }

        if (hint.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(hint, style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFC78600), maxLines = 2)
        }
        if (truncated) {
            Text("⚠ 只列前 300 项（防超大目录卡死），用「查找」缩小。",
                style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        }
        if (errors.isNotEmpty()) {
            Text(
                "✗ ${errors.size} 条：" + errors.take(2).joinToString("；"),
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFD32F2F), maxLines = 2
            )
        }
        Spacer(Modifier.height(6.dp))

        val shown = if (query.isBlank()) entries else
            entries.filter { it.name.contains(query, true) || it.perms.contains(query, true) }

        Text(
            "$path  ·  ${shown.size}/${count} 项  ·  ${FileOps.localReadableHint(path)}",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            maxLines = 1
        )
        Spacer(Modifier.height(4.dp))

        // v35：底部常驻输出框已删除，列表 weight(1f) 终于能撑满屏幕
        Card(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(Modifier.fillMaxSize().padding(6.dp)) {
                items(shown, key = { it.path }, contentType = { "file" }) { e ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        onClick = {
                            if (e.isDir) go(e.path) else selected = e
                        }
                    ) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                when {
                                    e.isLink -> "🔗"
                                    e.isDir -> "📁"
                                    e.name.endsWith(".apk", true) -> "📦"
                                    e.name.endsWith(".zip", true) || e.name.endsWith(".tar", true) -> "🗜"
                                    else -> "📄"
                                },
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(e.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                                Text(
                                    "${if (e.isDir) "目录" else humanSize(e.size)}  ·  ${e.perms}  ·  " +
                                        "${e.owner}:${e.group}  ·  ${e.time}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.Gray,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                if (shown.isEmpty() && !busy) {
                    item {
                        Text(
                            "空目录 / 没有匹配项 / 当前身份读不到内容" +
                                if (mode == FmMode.LOCAL) "\n试试点上面切 Shizuku 或 Root" else "",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "点文件看操作：权限有 600/644/700/755/777 预设 + 九宫格；移动同分区走原子 rename，跨分区才复制并用 SHA-256 校验。",
            style = MaterialTheme.typography.labelSmall,
            color = Color.Gray
        )
    }

    // ---------------- 结果弹窗（v35：取代底部常驻输出框） ----------------
    resultDialog?.let { (title, text) ->
        AlertDialog(
            onDismissRequest = { resultDialog = null },
            title = { Text(title) },
            text = {
                SelectionContainer {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }
            },
            confirmButton = { TextButton(onClick = { resultDialog = null }) { Text("关闭") } },
            dismissButton = {
                TextButton(onClick = { clip.setText(AnnotatedString(text)) }) { Text("复制全部") }
            }
        )
    }

    // ---------------- 文件操作对话框 ----------------
    selected?.let { e ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(e.name, maxLines = 2) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(e.path, style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(4.dp))
                    Text("${if (e.isDir) "目录" else humanSize(e.size)} · ${e.perms} · ${e.owner}:${e.group}",
                        style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                    Spacer(Modifier.height(10.dp))
                    // v35：换成「用其他应用打开」；属性等结果也进弹窗
                    val actions = listOf(
                        "📤 用其他应用打开" to "open", "ℹ️ 属性（可改）" to "attr",
                        "👤 所有者 / 用户组" to "owner_ui", "🕒 修改时间" to "time_ui",
                        "🔢 修改权限" to "chmod_ui", "🔍 原始 stat" to "stat_raw",
                        "🔑 哈希（7 种）" to "hash", "⚖ 比较两个文件…" to "compare",
                        "📊 占用" to "du", "🏷 SELinux 上下文" to "selinux",
                        "📋 复制路径" to "clip", "✏️ 重命名" to "rename",
                        "📑 复制到…" to "copy", "✅ 复制并校验…" to "copy_verify",
                        "📦 移动到…" to "move", "🗑 删除" to "delete"
                    )
                    actions.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { (label, act) ->
                                Button(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        when (act) {
                                            "open" -> { openWith(e); selected = null }
                                            "clip" -> {
                                                clip.setText(AnnotatedString(e.path))
                                                resultDialog = "已复制路径" to e.path
                                                selected = null
                                            }
                                            "delete" -> { deleteTarget = e; selected = null }
                                            "chmod_ui" -> { chmodTarget = e; selected = null }
                                            "owner_ui" -> { ownerTarget = e; selected = null }
                                            "time_ui" -> { timeTarget = e; selected = null }
                                            "attr" -> { openAttr(e); selected = null }
                                            "selinux" -> {
                                                perform("SELinux 上下文：${e.name}",
                                                    cmd = { FileOps.selinuxLabelCmd(e.path) })
                                                selected = null
                                            }
                                            "stat_raw" -> {
                                                perform("原始 stat：${e.name}",
                                                    cmd = { FileOps.statCmd(e.path) },
                                                    local = { FileOps.localStat(e.path) })
                                                selected = null
                                            }
                                            "hash" -> {
                                                perform("哈希：${e.name}",
                                                    cmd = { FileOps.hashCmd(e.path) },
                                                    local = { FileOps.localHash(e.path) })
                                                selected = null
                                            }
                                            "du" -> {
                                                perform("占用：${e.name}",
                                                    cmd = { FileOps.duCmd(e.path) },
                                                    local = { FileOps.localDu(e.path) })
                                                selected = null
                                            }
                                            else -> {
                                                inputAction = act + "|" + e.path
                                                inputValue = when (act) {
                                                    "rename" -> e.name
                                                    "copy" -> FileOps.child(FileOps.parent(e.path), e.name + ".copy")
                                                    "move" -> FileOps.child("/sdcard/Download", e.name)
                                                    "copy_verify" -> FileOps.child("/sdcard/Download", e.name + ".verified")
                                                    "compare" -> ""
                                                    else -> ""
                                                }
                                                selected = null
                                            }
                                        }
                                    }
                                ) { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("关闭") } }
        )
    }

    // ---------------- 需要输入的动作 ----------------
    inputAction?.let { raw ->
        val parts = raw.split("|", limit = 2)
        val act = parts[0]
        val target = parts.getOrNull(1).orEmpty()
        val title = when (act) {
            "mkdir" -> "新建文件夹"
            "rename" -> "重命名"
            "copy" -> "复制到"
            "move" -> "移动到…"
            "copy_verify" -> "复制并校验…"
            "compare" -> "比较两个文件…"
            else -> "输入"
        }
        AlertDialog(
            onDismissRequest = { inputAction = null },
            title = { Text(title) },
            text = {
                Column {
                    if (target.isNotBlank()) Text(
                        if (act == "compare") "A：$target" else "源：$target",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace)
                    OutlinedTextField(
                        value = inputValue, onValueChange = { inputValue = it },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (act == "compare") "B：另一个文件完整路径" else "目标完整路径") }
                    )
                    if (act == "rename") {
                        Text("只填名字 = 在当前目录内重命名；跨目录请用「移动到…」。",
                            style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                    }
                    if (act == "move") {
                        Text("同分区先试 mv（rename 原子、属性全保留）；跨分区才回退 cp -a → 大小 + SHA-256 校验 → 删源。",
                            style = MaterialTheme.typography.labelSmall, color = Color(0xFF2E7D32))
                        Text("任一步失败都保留原文件，不会两边都没了。跨分区副本不保证 SELinux 标签一致。",
                            style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                    }
                    if (act == "copy_verify") {
                        Text("cp -a → 大小 + SHA-256（目录逐文件）比对 → 一致才报成功；和「移动到」共用一套校验。",
                            style = MaterialTheme.typography.labelSmall, color = Color(0xFF2E7D32))
                    }
                    if (act == "compare") {
                        Text("并排列出两边 size 与全部摘要，逐项标 ✓/✗；目录按相对路径逐文件 SHA-256 比对。",
                            style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                        Text("流式读，几百 MB 不会整份进内存。",
                            style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val v = inputValue.trim()
                    if (v.isNotBlank()) {
                        when (act) {
                            "mkdir" -> perform("新建文件夹",
                                cmd = { FileOps.mkdirCmd(v) },
                                local = { FileOps.localMkdir(v) }, refresh = true)
                            "rename" -> {
                                val dst = if (v.contains("/")) v else FileOps.child(FileOps.parent(target), v)
                                perform("重命名 / 移动",
                                    cmd = { FileOps.moveCmd(target, dst) },
                                    local = { FileOps.localMove(target, dst) }, refresh = true)
                            }
                            "copy" -> perform("复制",
                                cmd = { FileOps.copyCmd(target, v) },
                                local = { FileOps.localCopy(target, v) }, refresh = true)
                            "move" -> perform("移动到",
                                cmd = { FileOps.moveToCmd(target, v) },
                                local = { FileOps.localMoveTo(target, v) }, refresh = true)
                            "copy_verify" -> perform("复制并校验",
                                cmd = { FileOps.copyVerifyCmd(target, v) },
                                local = { FileOps.localCopyVerify(target, v) }, refresh = true)
                            "compare" -> perform("比较两个文件",
                                cmd = { FileOps.compareCmd(target, v) },
                                local = { FileOps.localCompare(target, v) })
                        }
                    }
                    inputAction = null
                }) { Text("执行") }
            },
            dismissButton = { TextButton(onClick = { inputAction = null }) { Text("取消") } }
        )
    }

    // ---------------- 删除二次确认 ----------------
    deleteTarget?.let { e ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("⚠ 确认删除") },
            text = {
                Column {
                    Text("将递归删除：", color = Color(0xFFD32F2F))
                    Text(e.path, style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (FileOps.isDangerous(e.path))
                            "✗ 这是系统关键目录，已拒绝删除。" else
                            "不可撤销，系统分区 / 只读路径会失败。",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.Gray
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !FileOps.isDangerous(e.path),
                    onClick = {
                        perform("删除 ${e.name}",
                            cmd = { FileOps.deleteCmd(e.path) },
                            local = { FileOps.localDelete(e.path) }, refresh = true)
                        deleteTarget = null
                    }
                ) { Text("确认删除", color = Color(0xFFD32F2F)) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } }
        )
    }

    // ---------------- v36：权限九宫格弹窗 ----------------
    chmodTarget?.let { e ->
        ChmodDialog(
            entry = e,
            isLocal = mode == FmMode.LOCAL,
            onDismiss = { chmodTarget = null },
            onApply = { octal ->
                chmodTarget = null
                perform("修改权限 ${e.name} → $octal",
                    cmd = { FileOps.chmodCmd(e.path, octal) },
                    local = { FileOps.localChmod(e.path, octal) },
                    refresh = true, retryRoot = true)
            }
        )
    }

    // ---------------- v38：结构化属性（四行可改） ----------------
    attrTarget?.let { (e, info) ->
        AttrDialog(
            entry = e,
            info = info,
            onDismiss = { attrTarget = null },
            onEditPerm = { attrTarget = null; chmodTarget = e },
            onEditOwner = { attrTarget = null; ownerTarget = e },
            onEditTime = { attrTarget = null; timeTarget = e }
        )
    }

    // ---------------- v38：更改所有者 / 用户组 ----------------
    ownerTarget?.let { e ->
        OwnerDialog(
            entry = e,
            onDismiss = { ownerTarget = null },
            onApply = { uid, gid, recursive ->
                ownerTarget = null
                perform("更改所有者/用户组 ${e.name}",
                    cmd = { FileOps.chownCmd(e.path, uid, gid, recursive) },
                    local = { FileOps.localChown() },
                    refresh = true, retryRoot = true)
            }
        )
    }

    // ---------------- v38：修改时间 ----------------
    timeTarget?.let { e ->
        TimeDialog(
            entry = e,
            initial = fmtTime(runCatching { File(e.path).lastModified() }.getOrDefault(System.currentTimeMillis())),
            onDismiss = { timeTarget = null },
            onApply = { text, now ->
                timeTarget = null
                val millis = if (now) System.currentTimeMillis() else parseTime(text)
                perform("修改时间 ${e.name}",
                    cmd = { FileOps.touchTimeCmd(e.path, text, now) },
                    local = {
                        if (millis == null) "✗ 时间解析失败：$text"
                        else FileOps.localSetTime(e.path, millis)
                    },
                    refresh = true, retryRoot = true)
            }
        )
    }
}
