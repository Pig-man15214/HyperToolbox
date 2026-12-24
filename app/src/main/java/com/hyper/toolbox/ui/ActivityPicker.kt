package com.hyper.toolbox.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * v32「组件启动器」：选应用 → 自动读它声明的全部 Activity → 点一条直接填组件名。
 *
 * 为什么用 PackageManager 而不是 dumpsys：GET_ACTIVITIES 是公开 API，
 * 普通应用就能拿到**所有**声明的 Activity（含 exported=false、被 pm disable 的），
 * 不依赖 ROM 的 dump 格式，也不需要 Shizuku。列表里额外标出导出状态、
 * 签名权限、是否桌面入口、是否 activity-alias，启动前就能判断跳不跳得动。
 */
data class ActivityEntry(
    val cls: String,
    val exported: Boolean,
    val permission: String?,
    val enabled: Boolean,
    val aliasTarget: String?,
    val launcher: Boolean,
    val short: String = cls.substringAfterLast('.')
) {
    /** 一眼能看出的问题标签 */
    val badges: String
        get() = buildList {
            if (launcher) add("★桌面入口")
            if (!exported) add("未导出⚠")
            if (permission != null) add("需权限")
            if (!enabled) add("已禁用")
            if (aliasTarget != null) add("alias→${aliasTarget.substringAfterLast('.')}")
            if (isEmpty()) add("已导出")
        }.joinToString(" · ")
}

/**
 * v33：每个 Activity 可以有自己的 `android:icon`（图 74 里 7 个彩蛋 Activity
 * 图标各不相同就是这么来的）。用 `PackageManager.getActivityIcon(ComponentName)`
 * 取，内部走 `ActivityInfo.loadIcon()`：没声明 icon 时自动回退到应用图标。
 *
 * Bitmap 放进进程级缓存，避免滚动 / 重组时反复解码资源；加载在 IO 线程。
 */
object ActivityIconCache {
    private const val PX = 96
    private val cache = HashMap<String, Bitmap?>()

    private fun key(pkg: String, cls: String) = "$pkg/$cls"

    fun peek(pkg: String, cls: String): Bitmap? = synchronized(cache) { cache[key(pkg, cls)] }
    fun has(pkg: String, cls: String): Boolean = synchronized(cache) { cache.containsKey(key(pkg, cls)) }

    fun load(ctx: Context, pkg: String, cls: String): Bitmap? {
        val k = key(pkg, cls)
        synchronized(cache) { if (cache.containsKey(k)) return cache[k] }
        val bmp = try {
            val pm = ctx.packageManager
            val drawable = try {
                pm.getActivityIcon(ComponentName(pkg, cls))
            } catch (t: Throwable) {
                try { pm.getApplicationIcon(pkg) } catch (e: Throwable) { null }
            }
            drawable?.let {
                val b = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888)
                it.setBounds(0, 0, PX, PX)
                it.draw(Canvas(b))
                b
            }
        } catch (t: Throwable) {
            null
        }
        synchronized(cache) { cache[k] = bmp }
        return bmp
    }
}

@Composable
private fun ActivityIcon(ctx: Context, pkg: String, cls: String) {
    val k = "$pkg/$cls"
    var bmp by remember(k) { mutableStateOf(ActivityIconCache.peek(pkg, cls)) }
    var done by remember(k) { mutableStateOf(ActivityIconCache.has(pkg, cls)) }
    LaunchedEffect(k) {
        if (!done) {
            val b = withContext(Dispatchers.IO) { ActivityIconCache.load(ctx, pkg, cls) }
            bmp = b
            done = true
        }
    }
    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
        if (bmp != null) {
            Image(
                bitmap = bmp!!.asImageBitmap(),
                contentDescription = "Activity 图标",
                modifier = Modifier.size(40.dp)
            )
        } else {
            Text("▣", style = MaterialTheme.typography.titleMedium, color = Color.Gray)
        }
    }
}

object ActivityCatalog {
    fun load(ctx: Context, pkg: String): List<ActivityEntry> {
        val pm = ctx.packageManager
        val flags = PackageManager.GET_ACTIVITIES or
            PackageManager.GET_DISABLED_COMPONENTS or
            PackageManager.MATCH_DISABLED_COMPONENTS
        val pi = pm.getPackageInfo(pkg, flags)
        val acts: Array<ActivityInfo> = pi.activities ?: emptyArray()

        // 桌面入口：query MAIN/LAUNCHER，只取该包的
        val launchers = HashSet<String>()
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        runCatching {
            pm.queryIntentActivities(main, PackageManager.MATCH_DISABLED_COMPONENTS)
                .forEach { r ->
                    val ai = r.activityInfo ?: return@forEach
                    if (ai.packageName == pkg) {
                        launchers += ai.name
                        if (!ai.targetActivity.isNullOrBlank()) launchers += ai.targetActivity
                    }
                }
        }

        return acts.map { a ->
            ActivityEntry(
                cls = a.name,
                exported = a.exported,
                permission = a.permission?.takeIf { it.isNotBlank() },
                enabled = a.enabled,
                aliasTarget = a.targetActivity?.takeIf { it.isNotBlank() },
                launcher = a.name in launchers
            )
        }.sortedWith(
            compareByDescending<ActivityEntry> { it.launcher }
                .thenByDescending { it.exported }
                .thenBy { it.short }
        )
    }
}

/**
 * 可复用的选择器。放在 ExecutorDialog 的 `activity.start` 参数区上方；
 * 应用详情页点「🧩 组件启动器」也会走到同一个 ExecutorDialog，只是预带了 pkg。
 *
 * @param pkgHint 初始包名（来自 args["pkg"] 或 comp 里 "/" 前面的部分）
 * @param onComp  选中一条时回调完整 "包名/类名"
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ActivityPickerSection(
    pkgHint: String,
    onComp: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    var pkg by remember { mutableStateOf(pkgHint) }
    var showAppPicker by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<ActivityEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(true) }
    var picked by remember { mutableStateOf<String?>(null) }

    // 外部换包（例如从应用详情页带进来）时同步
    LaunchedEffect(pkgHint) {
        if (pkgHint.isNotBlank() && pkgHint != pkg) pkg = pkgHint
    }
    // 选好应用就自动读全部 Activity —— 用户要的就是这一步
    LaunchedEffect(pkg) {
        picked = null
        error = null
        if (pkg.isBlank()) {
            entries = emptyList()
            return@LaunchedEffect
        }
        entries = null
        val r = withContext(Dispatchers.IO) {
            runCatching { ActivityCatalog.load(ctx, pkg) }
        }
        r.fold(
            onSuccess = { entries = it },
            onFailure = { error = "${it::class.java.simpleName}: ${it.message}" }
        )
    }

    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "🧩 组件启动器",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起" else "展开")
                }
            }
            if (!expanded) {
                Text(
                    if (picked != null) "已选：$picked" else "点「展开」选应用与 Activity",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
                return@Column
            }

            Text(
                "选应用 → 自动列出它声明的全部 Activity（含未导出/已禁用）→ 点一条填入组件名。" +
                    "图标取 android:icon，没声明的回退应用图标；不用再手打类名。",
                style = MaterialTheme.typography.labelSmall,
                color = Color.Gray
            )
            Spacer(Modifier.height(8.dp))

            Button(
                onClick = { showAppPicker = true },
                modifier = Modifier.fillMaxWidth()
            ) { Text("📱 选择应用") }
            Spacer(Modifier.height(6.dp))
            Text(
                if (pkg.isBlank()) "还没选应用" else "当前应用：$pkg",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )

            when {
                error != null -> Text(
                    "✗ 读取失败：$error",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFD32F2F)
                )
                entries == null && pkg.isNotBlank() -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.height(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("正在读取 Activity 清单…", style = MaterialTheme.typography.bodySmall)
                }
                entries != null && pkg.isNotBlank() -> {
                    val all = entries.orEmpty()
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("搜索类名 / 状态（共 ${all.size} 个）") }
                    )
                    val list = all.filter {
                        query.isBlank() || it.cls.contains(query, true) || it.badges.contains(query, true)
                    }.take(80)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "共 ${all.size} 个${if (all.size > 80) "，显示匹配前 ${list.size} 个（用搜索缩小）" else ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.Gray
                    )
                    // 固定高度 + 自身滚动：外层 ExecutorDialog 是 verticalScroll Column，
                    // 固定高度才能安全嵌套，且不把几百个条目一次性组合出来。
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        list.forEach { e ->
                            Card(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                onClick = {
                                    val comp = "$pkg/${e.cls}"
                                    picked = e.short
                                    onComp(comp)
                                }
                            ) {
                                Row(
                                    Modifier.padding(9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ActivityIcon(ctx, pkg, e.cls)
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            e.short + if (picked == e.short) "  ✓ 已选" else "",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (picked == e.short)
                                                MaterialTheme.colorScheme.primary else Color.Unspecified
                                        )
                                        Text(
                                            e.badges,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (!e.exported || !e.enabled) Color(0xFFC78600) else Color.Gray
                                        )
                                        Text(
                                            e.cls,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = Color.Gray,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                        if (list.isEmpty()) {
                            Text(
                                "没有匹配项 / 这个包没声明任何 Activity（可能是纯服务/资源包）",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (picked != null) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "✓ 已填入：$pkg/${all.firstOrNull { it.short == picked }?.cls.orEmpty()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "⚠ 未导出 / 需签名权限 / 已禁用的 Activity，AMS 仍会拒绝外部启动。" +
                    "跳不动先跑「★ 探测组件是否可启动」。",
                style = MaterialTheme.typography.labelSmall,
                color = Color.Gray
            )
        }
    }

    if (showAppPicker) {
        AppPickerDialog(
            onPick = { pkg = it; query = "" },
            onDismiss = { showAppPicker = false }
        )
    }
}
