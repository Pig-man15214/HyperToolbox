package com.hyper.toolbox.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hyper.toolbox.core.CapabilityRegistry
import com.hyper.toolbox.core.CurveService
import com.hyper.toolbox.core.Engine
import com.hyper.toolbox.core.MonitorOverlayService
import com.hyper.toolbox.core.SceneKeepAlive
import com.hyper.toolbox.core.SceneSources
import com.hyper.toolbox.core.SceneStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * v43：Scene 风格三合一页。
 *  - 曲线：充电 / 耗电两种模式，功率 / 电量 / 温度三张图，采样在前台服务里
 *  - 监视器：图 105 那六个悬浮窗的开关
 *  - 后台应用：读 ActivityManager 进程表 + dumpsys recents
 */
@Composable
fun SceneScreen() {
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("📈 曲线", "🖥 监视器", "📋 后台应用").forEachIndexed { i, t ->
                Button(
                    onClick = { tab = i },
                    modifier = Modifier.weight(1f),
                    colors = if (tab == i) ButtonDefaults.buttonColors()
                    else ButtonDefaults.outlinedButtonColors()
                ) { Text(t, style = MaterialTheme.typography.labelSmall) }
            }
        }
        Spacer(Modifier.height(10.dp))
        when (tab) {
            0 -> CurvePane()
            1 -> MonitorPane()
            else -> BackgroundPane()
        }
    }
}

@Composable
private fun CurvePane() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(SceneStore.isActive(ctx)) }
    var mode by remember { mutableStateOf(SceneStore.mode(ctx)) }
    var keepOn by remember { mutableStateOf(true) }
    var dimOn by remember { mutableStateOf(SceneStore.dimOn(ctx)) }
    var noDimAgain by remember { mutableStateOf(SceneStore.noDimAgain(ctx)) }
    var tick by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { SceneStore.loadLog(ctx) }
    LaunchedEffect(Unit) {
        while (true) { delay(1000); tick++; running = SceneStore.isActive(ctx); dimOn = SceneStore.dimOn(ctx) }
    }
    // 保持亮屏：只在充电模式 + 记录中 + 用户没切省电熄屏时挂 FLAG_KEEP_SCREEN_ON
    val act = ctx.findActivity()
    DisposableEffect(running, keepOn, dimOn, mode) {
        val f = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (running && mode == "charge" && keepOn && !dimOn) act?.window?.addFlags(f)
        else act?.window?.clearFlags(f)
        onDispose { act?.window?.clearFlags(f) }
    }

    fun svc(action: String) {
        val i = Intent(ctx, CurveService::class.java).setAction(action)
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }.onFailure { status = "启动服务失败：${it.message}" }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("充电 / 耗电曲线", style = MaterialTheme.typography.titleMedium)
        Text("每秒采样：电量、电流、电压、温度、CPU/GPU/RAM。功率 = |电流| × 电压。",
            style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = { mode = "charge" }, enabled = !running,
                modifier = Modifier.weight(1f)) { Text(if (mode == "charge") "✓ 充电" else "充电") }
            Button(onClick = { mode = "discharge" }, enabled = !running,
                modifier = Modifier.weight(1f)) { Text(if (mode == "discharge") "✓ 耗电" else "耗电") }
        }
        Spacer(Modifier.height(6.dp))

        if (!running) {
            Button(onClick = {
                SceneStore.begin(ctx, mode)
                svc(CurveService.ACTION_START)
                running = true
                status = "已开始 $mode 记录"
                if (mode == "discharge") scope.launch {
                    val r = SceneKeepAlive.enable(ctx)
                    status = "已开始耗电记录 · 保活链结果：$r"
                } else status = "已开始充电记录（前台采样，不启用后台保活）"
            }, modifier = Modifier.fillMaxWidth()) { Text("▶ 开始绘制曲线") }
        } else {
            Button(onClick = {
                svc(CurveService.ACTION_STOP)
                running = false; dimOn = false; noDimAgain = false
                status = "已停止记录（保活撤销结果与采样数据见下方）"
            }, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                Text("■ 停止记录")
            }
        }

        if (running && mode == "charge") {
            Spacer(Modifier.height(8.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("屏幕策略", style = MaterialTheme.typography.titleSmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("保持亮屏（Scene 默认）", modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall)
                        Switch(checked = keepOn && !dimOn, onCheckedChange = {
                            keepOn = it
                            if (it) { svc(CurveService.ACTION_EXIT_DIM); dimOn = false }
                        })
                    }
                    Text("省电熄屏：临时把自动休眠改 5 秒、亮度调 0，采样靠 PARTIAL_WAKE_LOCK 继续。" +
                        "屏幕耗电不计入充电速度，也顺带防 OLED 烧屏。需「修改系统设置」权限。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
                        Button(onClick = {
                            svc(CurveService.ACTION_ENTER_DIM); dimOn = true; keepOn = false
                            status = "已进入省电熄屏；下拉通知可点「退出省电熄屏」"
                        }, enabled = !dimOn && !noDimAgain, modifier = Modifier.weight(1f)) {
                            Text("🌙 省电熄屏", style = MaterialTheme.typography.labelSmall)
                        }
                        Button(onClick = {
                            svc(CurveService.ACTION_EXIT_DIM); dimOn = false; keepOn = true
                            status = "已退出省电熄屏"
                        }, enabled = dimOn, modifier = Modifier.weight(1f)) {
                            Text("☀ 退出", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (dimOn) {
                        Button(onClick = {
                            SceneStore.setNoDimAgain(ctx); noDimAgain = true
                            svc(CurveService.ACTION_EXIT_DIM); dimOn = false; keepOn = true
                            status = "本次记录不再自动进入省电熄屏"
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text("本次记录不再进入省电熄屏", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))) {
            Column(Modifier.padding(12.dp)) {
                Text("使用过程", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                SelectionContainer { Text(SceneStore.summary(), style = MaterialTheme.typography.bodySmall) }
            }
        }

        Spacer(Modifier.height(10.dp))
        val s = SceneStore.samples
        Chart("功率 / 时间", "W", s.map { it.watt }, Color(0xFF2196F3L.toInt()))
        Spacer(Modifier.height(8.dp))
        Chart("电量 / 时间", "%", s.map { it.pct.toFloat() }, Color(0xFF4CAF50L.toInt()))
        Spacer(Modifier.height(8.dp))
        Chart("温度 / 时间", "℃", s.map { it.tempC }, Color(0xFFFF9800L.toInt()))

        Spacer(Modifier.height(10.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("保活 / 恢复日志", style = MaterialTheme.typography.titleSmall)
                Text("当前方式：${SceneStore.keepMode(ctx)}", style = MaterialTheme.typography.bodySmall)
                SelectionContainer {
                    Text(SceneStore.keepLog.ifBlank { "（未开始耗电记录）" },
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (status.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(status, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun Chart(title: String, unit: String, pts: List<Float>, color: Color) {
    val grid = Color.Gray.copy(alpha = 0.28f)
    val data = if (pts.size > 600) pts.filterIndexed { i, _ -> i % (pts.size / 600 + 1) == 0 } else pts
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp)) {
            Text("$title（$unit）", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Canvas(Modifier.fillMaxWidth().height(140.dp)) {
                val w = size.width; val h = size.height
                for (i in 0..4) drawLine(grid, Offset(0f, h * i.toFloat() / 4f), Offset(w, h * i.toFloat() / 4f))
                for (i in 0..5) drawLine(grid, Offset(w * i.toFloat() / 5f, 0f), Offset(w * i.toFloat() / 5f, h))
                if (data.size >= 2) {
                    val mn = data.minOrNull() ?: 0f; val mx = data.maxOrNull() ?: 0f
                    val range = (mx - mn).coerceAtLeast(0.0001f)
                    val path = Path()
                    data.forEachIndexed { i, v ->
                        val x = w * i.toFloat() / (data.size - 1).toFloat()
                        val y = h - (v - mn) / range * h
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color, style = Stroke(width = 3.dp.toPx()))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("0", style = MaterialTheme.typography.labelSmall)
                Text(if (data.isEmpty()) "暂无采样" else
                    "%.1f ~ %.1f".format(data.minOrNull() ?: 0f, data.maxOrNull() ?: 0f) + " $unit",
                    style = MaterialTheme.typography.labelSmall)
                Text("${data.size} 点", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun MonitorPane() {
    val ctx = LocalContext.current
    var sel by remember {
        mutableStateOf(ctx.getSharedPreferences("scene_monitor_v43", Context.MODE_PRIVATE)
            .getStringSet("active", emptySet())?.toSet() ?: emptySet())
    }
    val canDraw = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx)
    var srcNote by remember { mutableStateOf(SceneSources.shizukuNote) }
    LaunchedEffect(Unit) {
        while (true) { delay(1500); srcNote = SceneSources.shizukuNote }
    }
    val colors = listOf(
        0xFFFF9800L.toInt(), 0xFF4CAF50L.toInt(), 0xFF26C6DAL.toInt(),
        0xFF78909CL.toInt(), 0xFFFFC107L.toInt(), 0xFFF44336L.toInt()
    )

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("使用监视器", style = MaterialTheme.typography.titleMedium)
        Text("选择要显示的监视器悬浮窗。单击展开 / 折叠，双击关闭，拖动换位。",
            style = MaterialTheme.typography.bodySmall)
        if (!canDraw) {
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }, modifier = Modifier.fillMaxWidth()) { Text("去开启「显示在其他应用上层」权限") }
            Text("没有这个权限悬浮窗画不出来；能力库里那些纯文本读数仍可用。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(8.dp))
        MonitorOverlayService.KINDS.forEachIndexed { i, k ->
            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(colors[i])),
                        modifier = Modifier.size(38.dp)) {}
                    Spacer(Modifier.size(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(MonitorOverlayService.LABELS[k] ?: k,
                            style = MaterialTheme.typography.titleSmall)
                        Text(MonitorOverlayService.HINTS[k] ?: "",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = k in sel, enabled = canDraw, onCheckedChange = { on ->
                        val i2 = Intent(ctx, MonitorOverlayService::class.java)
                            .setAction(MonitorOverlayService.ACTION_TOGGLE)
                            .putExtra(MonitorOverlayService.EXTRA_KIND, k)
                            .putExtra(MonitorOverlayService.EXTRA_ON, on)
                        runCatching { ctx.startService(i2) }
                        sel = if (on) sel + k else sel - k
                    })
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = {
            ctx.startService(Intent(ctx, MonitorOverlayService::class.java)
                .setAction(MonitorOverlayService.ACTION_CLOSE_ALL))
            sel = emptySet()
        }, modifier = Modifier.fillMaxWidth()) { Text("关闭全部悬浮窗") }
        Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text("CPU / GPU 数据来源", style = MaterialTheme.typography.titleSmall)
                Text(srcNote, style = MaterialTheme.typography.bodySmall)
                Text("本地 /proc/stat 与 sysfs 节点优先；被 SELinux 挡掉时自动用 Shizuku(shell 2000) " +
                    "每 3 秒读一次并缓存，悬浮窗只读缓存，不阻塞界面。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (MonitorOverlayService.lastError.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(MonitorOverlayService.lastError, color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun BackgroundPane() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("点下面按钮读取") }
    var busy by remember { mutableStateOf(false) }

    suspend fun read(id: String) {
        busy = true
        val cap = CapabilityRegistry.all.firstOrNull { it.id == id }
        text = if (cap == null) "能力表里没有 $id"
        else withContext(Dispatchers.IO) {
            val r = Engine.run(cap, emptyMap())
            (if (r.ok) "✓ " else "✗ ") + r.output + "\n\n后端：${r.backend}"
        }
        busy = false
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("读取后台应用", style = MaterialTheme.typography.titleMedium)
        Text("ActivityManager 进程表能拿到本应用可见的进程；完整列表要走 dumpsys，" +
            "Android 10+ 对 /proc 有 hidepid，应用自身读不到别的进程。",
            style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = { scope.launch { read("scene.bg_apps") } }, enabled = !busy,
                modifier = Modifier.weight(1f)) { Text("后台应用（dumpsys）") }
            Button(onClick = { scope.launch { read("scene.proc_top") } }, enabled = !busy,
                modifier = Modifier.weight(1f)) { Text("进程 CPU 排行") }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = { scope.launch { read("scene.thermal_nodes") } }, enabled = !busy,
                modifier = Modifier.weight(1f)) { Text("温度传感器") }
            Button(onClick = { scope.launch { read("scene.current_nodes") } }, enabled = !busy,
                modifier = Modifier.weight(1f)) { Text("电流节点") }
        }
        Spacer(Modifier.height(10.dp))
        Card(Modifier.fillMaxWidth()) {
            SelectionContainer {
                Text(if (busy) "读取中…" else text, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp))
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}
