package com.hyper.toolbox.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.hyper.toolbox.receivers.HyperNotificationListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v39：按应用筛选的通知历史。
 * 数据来自 NotificationListenerService 的 200 条内存环形缓冲（不写文件、不上传）。
 * 能读到验证码和聊天预览，全部只在本机展示。
 */
@Composable
fun NotifHistoryScreen() {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    var tick by remember { mutableStateOf(0) }
    var pkg by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    var labels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    // 页面在前台时每 3 秒读一次内存缓冲；不轮询系统服务，开销可忽略
    LaunchedEffect(Unit) {
        while (true) { delay(3000); tick++ }
    }
    LaunchedEffect(tick) {
        if (labels.isEmpty()) {
            val pkgs = withContext(Dispatchers.IO) {
                HyperNotificationListener.appNames
            }
            if (pkgs.isNotEmpty()) {
                labels = withContext(Dispatchers.IO) {
                    val pm = ctx.packageManager
                    pkgs.associateWith { p ->
                        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }
                            .getOrDefault(p)
                    }
                }
            }
        }
    }

    val all = remember(tick) { HyperNotificationListener.history }
    val apps = remember(tick) { labels }
    val shown = remember(tick, pkg, query) {
        all.filter { r ->
            (pkg.isBlank() || r.pkg == pkg) &&
                (query.isBlank() || r.title.contains(query, true) ||
                    r.body.contains(query, true) || r.pkg.contains(query, true))
        }
    }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("🔔 通知历史", style = MaterialTheme.typography.titleMedium)
        Text(
            "来源：通知使用权 · 本地内存环形缓冲 ${all.size}/200 条 · 重启清空 · 不写文件不上传",
            style = MaterialTheme.typography.labelSmall, color = Color.Gray
        )
        Text(
            "⚠ 能读到验证码和聊天预览，只在你自己的设备上使用。",
            style = MaterialTheme.typography.labelSmall, color = Color(0xFFC78600)
        )
        Spacer(Modifier.height(8.dp))

        OutlinedTextField(
            value = query, onValueChange = { query = it },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text("搜索标题 / 正文 / 包名") }
        )
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AssistChip(onClick = { pkg = "" }, label = { Text("全部 ${all.size}") })
            apps.keys.sortedBy { apps[it] ?: it }.forEach { p ->
                AssistChip(
                    onClick = { pkg = if (pkg == p) "" else p },
                    label = { Text("${apps[p] ?: p} ${all.count { it.pkg == p }}") }
                )
            }
            if (apps.isEmpty()) Text("（暂无记录）", style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = {
                val text = shown.joinToString("\n") { r ->
                    "${fmt.format(Date(r.time))}  ${r.kind}  ${apps[r.pkg] ?: r.pkg} (${r.pkg})\n" +
                        "  ${r.title} | ${r.body}"
                }
                clip.setText(AnnotatedString(if (text.isBlank()) "（无记录）" else text))
                copied = true
            }) { Text(if (copied) "✓ 已复制" else "复制筛选结果") }
            TextButton(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }) { Text("授权") }
            TextButton(onClick = { HyperNotificationListener.clear(); tick++ }) { Text("清空") }
        }
        Spacer(Modifier.height(8.dp))

        Text("筛选后 ${shown.size} 条", style = MaterialTheme.typography.labelSmall)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(shown, key = { "${it.time}-${it.key}-${it.kind}" }) { r ->
                Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Column(Modifier.padding(10.dp)) {
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                "${fmt.format(Date(r.time))}  ${r.kind}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (r.kind == "POST") Color(0xFF2E7D32) else Color.Gray
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                apps[r.pkg] ?: r.pkg,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        SelectionContainer {
                            Column {
                                if (r.title.isNotBlank()) Text(r.title, style = MaterialTheme.typography.bodyMedium)
                                if (r.body.isNotBlank()) Text(r.body, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Text(
                            r.pkg + "  id=" + r.id + "  key=" + r.key,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace, color = Color.Gray,
                            modifier = Modifier.heightIn(max = 32.dp)
                        )
                    }
                }
            }
        }
    }
}
