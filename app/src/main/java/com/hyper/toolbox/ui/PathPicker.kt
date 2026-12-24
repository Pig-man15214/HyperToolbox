package com.hyper.toolbox.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.Engine
import com.hyper.toolbox.core.FileEntry
import com.hyper.toolbox.core.FileOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v51：能力库里所有要填路径的参数（备份应用、刷写/读取分区、文件操作…）都能开这个
 * 内置文件管理器选，不用手打 /sdcard/Download/HyperToolbox/xxx 这种长串。
 *
 * 列目录与「文件」页共用同一套 FileOps：应用自身(java.io.File) → 读不到自动 Shizuku → Root，
 * 所以 /、/system、/data/user/0 都能进，且不会把「读不到」假装成空目录。
 *
 * mode：
 *  - "file"：点文件即回填（目录只用于导航）
 *  - "dir" ：只选目录（底栏「✓ 选择当前目录」）
 *  - "path"：两者皆可
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PathPickerDialog(
    initial: String,
    mode: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val start = initial.trim().ifBlank { "/sdcard" }
    var cur by remember {
        mutableStateOf(
            if (mode == "dir") FileOps.normalize(start)
            else runCatching {
                if (java.io.File(start).isDirectory) FileOps.normalize(start)
                else FileOps.parent(start)
            }.getOrDefault("/sdcard")
        )
    }
    var pathInput by remember { mutableStateOf(cur) }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    var ident by remember { mutableStateOf("应用自身") }
    var busy by remember { mutableStateOf(false) }

    suspend fun load(p: String) {
        busy = true
        var l = withContext(Dispatchers.IO) { FileOps.listLocal(p) }
        var used = "应用自身"
        if (l.denied) {
            val cmd = FileOps.listCmd(p)
            var r = withContext(Dispatchers.IO) {
                Engine.raw(cmd, Backend.SHIZUKU, 25, echoCommand = false)
            }
            used = "Shizuku"
            var pl = FileOps.parse(r.output, p)
            if (!r.ok || FileOps.needsRoot(r.output)) {
                val rr = withContext(Dispatchers.IO) {
                    Engine.raw(cmd, Backend.ROOT, 25, echoCommand = false)
                }
                if (rr.ok) {
                    pl = FileOps.parse(rr.output, p)
                    used = "Root"
                }
            }
            l = pl
        }
        entries = l.entries
        errors = l.errors
        ident = used
        busy = false
    }

    fun go(p: String) {
        val n = FileOps.normalize(p)
        cur = n
        pathInput = n
    }

    LaunchedEffect(cur) { load(cur) }

    Dialog(onDismissRequest = onDismiss) {
        Card(Modifier.fillMaxWidth().padding(8.dp)) {
            Column(Modifier.padding(12.dp).height(520.dp)) {
                Text(
                    when (mode) {
                        "file" -> "📂 选文件（点文件名即选）"
                        "dir" -> "📂 选目录（点文件夹进入，底栏选当前目录）"
                        else -> "📂 选路径（文件可点选，目录可进入 / 选当前目录）"
                    },
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    cur, style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace, maxLines = 1
                )
                Text(
                    "当前身份：$ident（应用自身读不到会自动升级 Shizuku / Root）",
                    style = MaterialTheme.typography.labelSmall,
                    color = androidx.compose.ui.graphics.Color.Gray
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = pathInput,
                        onValueChange = { pathInput = it },
                        singleLine = true,
                        label = { Text("路径") },
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(6.dp))
                    Button(onClick = { go(pathInput) }) { Text("前往") }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FileOps.BOOKMARKS.forEach { b ->
                        AssistChip(onClick = { go(b.path) }, label = { Text(b.label) })
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { go(FileOps.parent(cur)) }) { Text("↑ 上一级") }
                    Button(onClick = { scope.launch { load(cur) } }) { Text("刷新") }
                    if (busy) CircularProgressIndicator()
                }
                Spacer(Modifier.height(6.dp))
                errors.takeIf { it.isNotEmpty() }?.let { es ->
                    Text(
                        es.joinToString("\n"),
                        style = MaterialTheme.typography.labelSmall,
                        color = androidx.compose.ui.graphics.Color(0xFFC78600),
                        maxLines = 2
                    )
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    items(entries, key = { it.path }, contentType = { "path" }) { e ->
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            onClick = {
                                if (e.isDir) go(e.path)
                                else if (mode != "dir") onPick(e.path)
                            }
                        ) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    when {
                                        e.isLink -> "🔗"
                                        e.isDir -> "📁"
                                        e.name.endsWith(".apk", true) -> "📦"
                                        else -> "📄"
                                    },
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    e.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f)
                                )
                                if (!e.isDir && mode == "dir") {
                                    Text(
                                        "文件", style = MaterialTheme.typography.labelSmall,
                                        color = androidx.compose.ui.graphics.Color.Gray
                                    )
                                }
                            }
                        }
                    }
                    if (entries.isEmpty() && !busy) {
                        item {
                            Text(
                                "空目录 / 当前身份读不到内容；点上面书签或切路径",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (mode != "file") {
                        Button(onClick = { onPick(FileOps.normalize(cur)) }) {
                            Text("✓ 选择当前目录")
                        }
                    }
                    TextButton(onClick = onDismiss) { Text("取消") }
                }
            }
        }
    }
}
