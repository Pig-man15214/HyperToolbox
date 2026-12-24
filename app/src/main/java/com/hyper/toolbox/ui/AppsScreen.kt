package com.hyper.toolbox.ui

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import com.hyper.toolbox.core.Capability
import com.hyper.toolbox.core.CapabilityRegistry
import com.hyper.toolbox.core.FileNav
import com.hyper.toolbox.core.NavBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class AppItem(val pkg: String, val label: String, val system: Boolean)

/** 切 tab 会销毁重组页面，进程级缓存一份，回来直接出列表，不再重复 535 次 loadLabel */
private object AppListCache {
    @Volatile
    var items: List<AppItem>? = null
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen() {
    val ctx = LocalContext.current

    // 【v30】535 个 loadLabel(pm) 以前是在 remember{} 里同步跑的 —— 也就是
    // **组合阶段、主线程、每次进这个页面都跑 535 次 PackageManager binder**。
    // 这是「应用页 21fps、能力库 41fps」的主要差距来源。现在挪到 IO 线程，
    // 结果进 state，只加载一次；切 tab 回来因为 remember 保留也不会重跑。
    var apps by remember { mutableStateOf(AppListCache.items ?: emptyList()) }
    var loading by remember { mutableStateOf(AppListCache.items == null) }
    LaunchedEffect(Unit) {
        val cached = AppListCache.items
        if (cached != null) {
            apps = cached
            loading = false
            return@LaunchedEffect
        }
        val list = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
                .map { ai: ApplicationInfo ->
                    AppItem(
                        pkg = ai.packageName,
                        label = runCatching { ai.loadLabel(pm).toString() }
                            .getOrDefault(ai.packageName),
                        system = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    )
                }
                .sortedBy { it.label.lowercase() }
        }
        AppListCache.items = list
        apps = list
        loading = false
    }

    var query by remember { mutableStateOf("") }
    var actionPkg by remember { mutableStateOf<String?>(null) }
    // v32：第二项改成完整初始参数 map，方便「组件启动器」顺手清空 comp 默认值
    var toRun by remember { mutableStateOf<Pair<Capability, Map<String, String>>?>(null) }
    var permPkg by remember { mutableStateOf<String?>(null) }
    var capQuery by remember { mutableStateOf("") }

    // derivedStateOf：只有 query / apps 变了才扫 535 条，滚动、按钮转圈都不重算
    val filtered by remember {
        derivedStateOf {
            val q = query.trim()
            if (q.isBlank()) apps
            else apps.filter { it.pkg.contains(q, true) || it.label.contains(q, true) }
        }
    }

    // 【v30】根 Column 给 fillMaxSize，LazyColumn 给 weight(1f)：
    // 有界高度是懒加载生效的前提。以前 Column 是 wrap_content、LazyColumn 没 weight，
    // 在部分 Compose/ROM 组合下会被按无限高度测量 → 一次性组合全部 535 个 Card。
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("已安装应用（${apps.size}）", style = MaterialTheme.typography.titleMedium)
        Text(
            "点应用可直接对它执行「需要包名」的能力；QUERY_ALL_PACKAGES 已声明，但 Play 政策会审核该权限。",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("搜索应用") }
        )
        Spacer(Modifier.height(8.dp))

        if (loading) {
            Column(
                Modifier.fillMaxWidth().weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(8.dp))
                Text("正在后台读取应用名…", style = MaterialTheme.typography.bodySmall)
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth()
            ) {
                items(filtered, key = { it.pkg }, contentType = { "app" }) { app ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        onClick = { actionPkg = app.pkg }
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(app.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                app.pkg + if (app.system) "  · 系统应用" else "",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }
    }

    actionPkg?.let { pkg ->
        Dialog(onDismissRequest = { actionPkg = null; capQuery = "" }) {
            Card(Modifier.fillMaxWidth().padding(8.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("对 $pkg 执行", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "包名已自动带入，不用手填；授权/撤销权限时可点「🔐 选择权限」看完整清单。",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { permPkg = pkg; actionPkg = null },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("🔐 查看这个应用有哪些权限（可授予 / 撤销哪些）") }

                    // 【v32】用户要的 4 类应用详情入口，置顶，不用在 500+ 条能力里翻
                    Spacer(Modifier.height(8.dp))
                    Text("应用详情", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    val openCap: (String, Boolean) -> Unit = { id, clearComp ->
                        val cap = CapabilityRegistry.all.firstOrNull { it.id == id }
                        if (cap != null) {
                            val initial = mutableMapOf("pkg" to pkg)
                            if (clearComp) initial["comp"] = ""
                            actionPkg = null
                            toRun = cap to initial
                        }
                    }
                    val quick = listOf(
                        "🧩 组件启动器" to "activity.start",
                        "📦 APK 信息" to "app.apk_info",
                        "🔑 签名指纹" to "app.cert",
                        "🔖 快捷方式/小组件" to "app.shortcut_widget",
                        "💥 崩溃日志" to "app.crash",
                        "📂 两个数据目录" to "app.data_dirs"
                    )
                    quick.chunked(2).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            row.forEach { (label, id) ->
                                Button(
                                    onClick = { openCap(id, id == "activity.start") },
                                    modifier = Modifier.weight(1f).height(44.dp)
                                ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    Button(
                        onClick = {
                            FileNav.pendingPath = "/data/user/0/$pkg"
                            actionPkg = null
                            NavBus.go("FILES")
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("🗂 在文件管理器打开这个应用的数据目录") }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "组件启动器里点「📱 选择应用」会自动列出这个应用声明的全部 Activity（带各自图标），点一条直接填组件名。",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.Gray
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = capQuery, onValueChange = { capQuery = it },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text("搜索能力，如「权限」「冻结」「卸载」") }
                    )
                    Spacer(Modifier.height(6.dp))
                    // forPackage() 会扫全表 522 条，缓存住别每次重组都扫
                    val caps = remember(capQuery) {
                        val q = capQuery.trim()
                        val all = CapabilityRegistry.forPackage()
                        if (q.isBlank()) all
                        else all.filter {
                            it.title.contains(q, true) || it.group.contains(q, true) ||
                                it.id.contains(q, true)
                        }
                    }
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(caps, key = { it.id }, contentType = { "cap" }) { cap ->
                            TextButton(
                                onClick = {
                                    actionPkg = null
                                    toRun = cap to mapOf("pkg" to pkg)
                                }
                            ) {
                                Text("${cap.title}  ·  ${cap.group}")
                            }
                        }
                    }
                    TextButton(onClick = { actionPkg = null; capQuery = "" }) { Text("取消") }
                }
            }
        }
    }

    permPkg?.let { pkg ->
        CapabilityRegistry.all.firstOrNull { it.id == "perm.inspect" }?.let { cap ->
            ExecutorDialog(
                cap = cap,
                initialArgs = mapOf("pkg" to pkg),
                onDismiss = { permPkg = null }
            )
        }
    }

    toRun?.let { (cap, initial) ->
        ExecutorDialog(
            cap = cap,
            initialArgs = initial,
            onDismiss = { toRun = null }
        )
    }
}
