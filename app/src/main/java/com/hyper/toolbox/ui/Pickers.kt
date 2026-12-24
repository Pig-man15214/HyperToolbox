package com.hyper.toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.hyper.toolbox.core.AppEntry
import com.hyper.toolbox.core.PermEntry
import com.hyper.toolbox.core.PermissionCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 从已安装应用里点选，替代手打包名 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AppPickerDialog(onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { PermissionCatalog.installedApps(ctx) }
    }
    val list = (apps ?: emptyList()).filter {
        it.pkg.contains(query, true) || it.label.contains(query, true)
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(Modifier.fillMaxWidth().padding(8.dp).heightIn(max = 560.dp)) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("选择应用", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("取消") }
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("搜索名称 / 包名${apps?.let { "（共 ${it.size} 个）" } ?: ""}") }
                )
                Spacer(Modifier.height(8.dp))
                if (apps == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.padding(8.dp))
                        Text("正在读取应用列表…", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                        items(list, key = { it.pkg }) { a ->
                            Card(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                onClick = { onPick(a.pkg); onDismiss() }
                            ) {
                                Column(Modifier.padding(10.dp)) {
                                    Text(a.label, style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        a.pkg + if (a.system) "  · 系统应用" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.Gray
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 从「目标应用声明了哪些权限」里点选。
 * 解决「我怎么知道可以添加或撤销哪些权限」：直接把清单、授予状态、保护级别摆出来。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PermPickerDialog(pkg: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var perms by remember { mutableStateOf<List<PermEntry>?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(pkg) {
        perms = withContext(Dispatchers.IO) { PermissionCatalog.permissionsOf(ctx, pkg) }
    }
    val all = perms ?: emptyList()
    val list = all.filter {
        it.name.contains(query, true) || it.label.contains(query, true) || it.protection.contains(query, true)
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(Modifier.fillMaxWidth().padding(8.dp).heightIn(max = 560.dp)) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("选择权限", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("取消") }
                }
                Text(
                    if (pkg.isBlank()) "⚠ 还没选应用，先点上面的「选择应用」" else "目标应用：$pkg",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (pkg.isBlank()) Color(0xFFD32F2F) else Color.Gray
                )
                Text(
                    "✓=已授予 ✗=未授予；「运行时」才能用 pm grant/revoke；未声明的权限 grant 会失败。",
                    style = MaterialTheme.typography.labelSmall, color = Color.Gray
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("搜索权限 / 中文名 / 保护级别") }
                )
                Spacer(Modifier.height(8.dp))
                if (perms == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.padding(8.dp))
                        Text("正在读取权限清单…", style = MaterialTheme.typography.bodySmall)
                    }
                } else if (all.isEmpty()) {
                    Text("读不到该应用的权限清单（包名不存在或 PackageManager 拒绝）。也能手填权限名。",
                        style = MaterialTheme.typography.bodySmall, color = Color(0xFFD32F2F))
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                        item {
                            Text("已声明 ${all.count { it.declared }} 条 / 另附 ${all.count { !it.declared }} 条常见权限",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary)
                        }
                        items(list, key = { it.name + it.declared }) { p ->
                            Card(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                onClick = { onPick(p.name); onDismiss() }
                            ) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (p.granted) "✓" else "✗",
                                        color = if (p.granted) Color(0xFF2E9E5B) else Color.Gray,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Spacer(Modifier.padding(4.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(p.label, style = MaterialTheme.typography.bodyMedium)
                                        Text(p.name, style = MaterialTheme.typography.labelSmall,
                                            color = Color.Gray)
                                        Text(
                                            "${p.protection} · ${if (p.granted) "已授予" else "未授予"}" +
                                                if (!p.declared) " · ⚠ 该应用未声明" else "",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (!p.declared) Color(0xFFC78600) else Color.Gray
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
