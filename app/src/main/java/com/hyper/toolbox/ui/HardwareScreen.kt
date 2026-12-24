package com.hyper.toolbox.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaRecorder
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.DisplayMetrics
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sin

/**
 * v39：硬件自检（图 84 第一条）。
 * 传感器、屏幕坏点、触摸轨迹、振动、音频、指纹、NFC、电池、屏幕参数。
 * 全部公开 SDK，不需要 Shizuku / Root；麦克风要运行时 RECORD_AUDIO（dangerous，会弹系统框），
 * 指纹要 Manifest 声明 USE_BIOMETRIC（normal，安装即授予，不显示在运行时权限页）。
 */
@Composable
fun HardwareScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf("点上面的项目开始检测，结果会显示在这里。") }
    var showPixels by remember { mutableStateOf(false) }
    var showTouch by remember { mutableStateOf(false) }
    var sensorText by remember { mutableStateOf("未开始") }
    var listening by remember { mutableStateOf(false) }
    var micLevel by remember { mutableStateOf("未测") }

    val micPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            micLevel = "✗ 未授权 RECORD_AUDIO（正常会弹系统授权框；若没弹，去 设置→应用权限→麦克风）"
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            micLevel = withContext(Dispatchers.IO) { micProbe(ctx) }
        }
    }

    // v42：已授权就别再走 launcher（部分 ROM 的 ActivityResult 回调会丢），直接测。
    // 用 Context.checkSelfPermission + 全限定常量，零新增 import。
    fun startMic() {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            scope.launch { micLevel = withContext(Dispatchers.IO) { micProbe(ctx) } }
        } else {
            micPerm.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val sm = remember { ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager }
    DisposableEffect(listening, sm) {
        if (!listening || sm == null) return@DisposableEffect onDispose { }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent?) {
                e ?: return
                val v = e.values?.take(3)?.joinToString("  ") { "%.2f".format(it) } ?: ""
                sensorText = "${e.sensor?.name ?: "?"}：$v"
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        val ok = runCatching {
            sm.getSensorList(Sensor.TYPE_ALL).firstOrNull()?.let {
                sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI)
                true
            } ?: false
        }.getOrDefault(false)
        if (ok) sensorText = "监听中（显示第一个传感器的实时读数）"
        onDispose { runCatching { sm.unregisterListener(listener) } }
    }

    fun set(s: String) { result = s }

    Column(Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState())) {
        Text("🔧 硬件自检", style = MaterialTheme.typography.titleMedium)
        Text(
            "全部走公开 SDK，不需要 Shizuku / Root。坏点与触摸是独立全屏测试页。",
            style = MaterialTheme.typography.labelSmall, color = Color.Gray
        )
        Spacer(Modifier.height(10.dp))

        // ---- 传感器 ----
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("📡 传感器", style = MaterialTheme.typography.titleSmall)
                Text(sensorText, style = MaterialTheme.typography.bodySmall,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = {
                        listening = !listening
                        if (!listening) sensorText = "已停止"
                    }) { Text(if (listening) "停止实时读数" else "实时读数") }
                    Button(onClick = { set(sensorList(ctx, sm)) }) { Text("列出全部") }
                }
            }
        }
        Spacer(Modifier.height(8.dp))

        // ---- 屏幕 ----
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("🖥 屏幕", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { showPixels = true }) { Text("坏点（纯色轮播）") }
                    Button(onClick = { showTouch = true }) { Text("触摸轨迹") }
                }
                TextButton(onClick = { set(displayInfo(ctx)) }) { Text("屏幕参数 / 刷新率 / 密度") }
            }
        }
        Spacer(Modifier.height(8.dp))

        // ---- 振动 / 音频 ----
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("🔊 振动 / 音频", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { set(vibrate(ctx)) }) { Text("振动 300ms") }
                    Button(onClick = {
                        scope.launch { set(withContext(Dispatchers.IO) { beep() }) }
                    }) { Text("扬声器 440Hz") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { startMic() }) { Text("麦克风振幅") }
                    TextButton(onClick = { set(audioDevices(ctx)) }) { Text("音频设备") }
                }
                Text("麦克风：$micLevel", style = MaterialTheme.typography.labelSmall)
            }
        }
        Spacer(Modifier.height(8.dp))

        // ---- 指纹 / NFC / 电池 ----
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("🔐 指纹 / NFC / 电池", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { set(biometric(ctx)) }) { Text("指纹状态") }
                    Button(onClick = { set(nfc(ctx)) }) { Text("NFC 状态") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { set(battery(ctx)) }) { Text("电池") }
                    TextButton(onClick = {
                        ctx.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                    }) { Text("安全设置") }
                    TextButton(onClick = {
                        ctx.startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
                    }) { Text("NFC 设置") }
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("结果", style = MaterialTheme.typography.titleSmall)
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(result, style = MaterialTheme.typography.bodySmall,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (showPixels) PixelTestDialog(onDismiss = { showPixels = false })
    if (showTouch) TouchTestDialog(onDismiss = { showTouch = false })
}

private fun sensorList(ctx: Context, sm: SensorManager?): String {
    if (sm == null) return "✗ 拿不到 SensorManager"
    val list = sm.getSensorList(Sensor.TYPE_ALL)
    if (list.isEmpty()) return "✗ 本机没报告任何传感器"
    val names = mapOf(
        Sensor.TYPE_ACCELEROMETER to "加速度", Sensor.TYPE_GYROSCOPE to "陀螺仪",
        Sensor.TYPE_MAGNETIC_FIELD to "指南针", Sensor.TYPE_LIGHT to "光线",
        Sensor.TYPE_PROXIMITY to "距离", Sensor.TYPE_PRESSURE to "气压",
        Sensor.TYPE_STEP_COUNTER to "计步", Sensor.TYPE_HEART_RATE to "心率"
    )
    return buildString {
        appendLine("=== 传感器清单（${list.size} 个）===")
        list.groupBy { it.type }.toSortedMap().forEach { (t, ss) ->
            appendLine("${names[t] ?: "类型 $t"}  ×${ss.size}  例：${ss.first().name} / ${ss.first().vendor}")
        }
        appendLine()
        appendLine("缺失的常见传感器：")
        listOf("加速度" to Sensor.TYPE_ACCELEROMETER, "陀螺仪" to Sensor.TYPE_GYROSCOPE,
            "指南针" to Sensor.TYPE_MAGNETIC_FIELD, "光线" to Sensor.TYPE_LIGHT,
            "距离" to Sensor.TYPE_PROXIMITY).forEach { (n, t) ->
            if (list.none { it.type == t }) appendLine("  ✗ $n")
        }
    }.trimEnd()
}

private fun displayInfo(ctx: Context): String {
    val dm: DisplayMetrics = ctx.resources.displayMetrics
    val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
    val refresh = if (Build.VERSION.SDK_INT >= 30) {
        runCatching { ctx.display?.supportedModes?.map { "%.1f".format(it.refreshRate) }?.distinct()?.joinToString(" / ") }
            .getOrDefault("?")
    } else "（需 Android 11+）"
    return buildString {
        appendLine("=== 屏幕参数 ===")
        appendLine("分辨率：${dm.widthPixels} × ${dm.heightPixels} px")
        appendLine("密度：${dm.densityDpi} dpi  (density=${dm.density})")
        appendLine("当前刷新率：${if (Build.VERSION.SDK_INT >= 30) "%.1f".format(ctx.display?.refreshRate ?: 0f) else "?"} Hz")
        appendLine("支持档位：$refresh Hz")
        appendLine("HDR：${if (Build.VERSION.SDK_INT >= 26) runCatching { ctx.display?.isHdr?.toString() }.getOrDefault("?") else "?"}")
        appendLine("window：$wm")
    }.trimEnd()
}

private fun vibrate(ctx: Context): String = runCatching {
    val v: Vibrator = if (Build.VERSION.SDK_INT >= 31) {
        (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    } else {
        @Suppress("DEPRECATION") ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }
    if (!v.hasVibrator()) return "✗ 设备没有振动器"
    if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(300, VibrationEffect.DEFAULT_AMPLITUDE))
    else { @Suppress("DEPRECATION") v.vibrate(300) }
    "✓ 已触发 300ms 振动（没感觉就检查勿扰 / 振动强度 / 马达）\n有振幅控制：${if (Build.VERSION.SDK_INT >= 26) v.hasAmplitudeControl() else false}"
}.getOrElse { "✗ 振动失败：${it.message}（检查 VIBRATE 权限）" }

private fun beep(): String = runCatching {
    val rate = 44100
    val n = rate / 2
    val buf = ShortArray(n) { i -> (sin(2.0 * Math.PI * 440.0 * i / rate) * 12000).toInt().toShort() }
    val at = AudioTrack(
        AudioManager.STREAM_MUSIC, rate, AudioFormat.CHANNEL_OUT_MONO,
        AudioFormat.ENCODING_PCM_16BIT, n * 2, AudioTrack.MODE_STATIC
    )
    at.write(buf, 0, n)
    at.play()
    Thread.sleep(600)
    at.release()
    "✓ 已播放 440Hz 正弦 0.5 秒（STREAM_MUSIC，注意媒体音量）"
}.getOrElse { "✗ 播放失败：${it.message}" }

private fun audioDevices(ctx: Context): String = runCatching {
    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    val ins = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
    buildString {
        appendLine("=== 音频设备 ===")
        appendLine("输出（${outs.size}）："); outs.forEach { appendLine("  ${it.productName}  type=${it.type}") }
        appendLine("输入（${ins.size}）："); ins.forEach { appendLine("  ${it.productName}  type=${it.type}") }
        appendLine("模式=${am.mode} 铃声=${am.ringerMode} 音乐音量=${am.getStreamVolume(AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}")
    }.trimEnd()
}.getOrElse { "✗ 读取失败：${it.message}" }

private fun micProbe(ctx: Context): String = runCatching {
    val f = java.io.File(ctx.cacheDir, "mic_probe.3gp")
    val r = MediaRecorder()
    r.setAudioSource(MediaRecorder.AudioSource.MIC)
    r.setOutputFormat(MediaRecorder.OutputFormat.THREE_GPP)
    r.setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB)
    r.setOutputFile(f.absolutePath)
    r.prepare(); r.start()
    val peaks = mutableListOf<Int>()
    repeat(10) { Thread.sleep(200); peaks.add(r.maxAmplitude) }
    r.stop(); r.release()
    f.delete()
    "✓ 麦克风振幅采样（2 秒）：峰值 ${peaks.maxOrNull() ?: 0} / 序列 ${peaks.joinToString(",")}\n" +
        "对着麦克风说话时峰值应明显上升；恒为 0 说明被静音或占用。"
}.getOrElse { "✗ 麦克风探测失败：${it.message}（可能被别的应用占用）" }

private fun biometric(ctx: Context): String = runCatching {
    if (Build.VERSION.SDK_INT < 29) return "✗ 需要 Android 10+"
    val bm = ctx.getSystemService("biometric") as? android.hardware.biometrics.BiometricManager
        ?: return "✗ 本机没有 BiometricManager"
    val code = bm.canAuthenticate()
    val label = when (code) {
        android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS -> "✓ 可用且已录入"
        android.hardware.biometrics.BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "✗ 没有指纹/生物识别硬件"
        android.hardware.biometrics.BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> "✗ 硬件暂不可用"
        android.hardware.biometrics.BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "⚠ 有硬件但没录入"
        android.hardware.biometrics.BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> "⚠ 需要安全更新"
        else -> "code=$code"
    }
    "=== 指纹 / 生物识别 ===\n$label\n" +
        "注：这里只查硬件与录入状态，不弹 BiometricPrompt（避免误触锁屏）。" +
        "想实际验证请去「安全设置 → 指纹」或用系统解锁。"
}.getOrElse { e ->
    val hasHw = runCatching {
        ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_FINGERPRINT)
    }.getOrDefault(false)
    "✗ 查询失败：${e.message}\n" +
        "硬件特性：${if (hasHw) "有指纹硬件" else "未声明指纹硬件（或 ROM 隐藏）"}\n" +
        "本页走 SDK，需 Manifest 声明 USE_BIOMETRIC（normal 级，安装即自动授予，" +
        "不会出现在「应用权限」那种运行时列表里，所以那页看着『给够了』不代表已声明）。\n" +
        "免权限读法：能力库「指纹状态 / dumpsys fingerprint」。"
}

private fun nfc(ctx: Context): String = runCatching {
    val a = NfcAdapter.getDefaultAdapter(ctx)
    if (a == null) "✗ 本机没有 NFC 适配器"
    else "=== NFC ===\n已启用：${a.isEnabled}\n" +
        "NfcAdapter 存在但 isEnabled=false 时请去 NFC 设置打开；" +
        "读卡 / HCE 需要应用自己声明，本页只做状态自检。"
}.getOrElse { "✗ 查询失败：${it.message}" }

private fun battery(ctx: Context): String = runCatching {
    val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    val health = runCatching {
        val st = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        st?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1
    }.getOrDefault(-1)
    val healthLabel = mapOf(
        BatteryManager.BATTERY_HEALTH_GOOD to "良好", BatteryManager.BATTERY_HEALTH_OVERHEAT to "过热",
        BatteryManager.BATTERY_HEALTH_DEAD to "失效", BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE to "过压",
        BatteryManager.BATTERY_HEALTH_COLD to "过冷", BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE to "未知故障"
    )[health] ?: "未知($health)"
    // AOSP 约定：属性不支持时 getIntProperty / getLongProperty 返回 Int.MIN_VALUE /
    // Long.MIN_VALUE 当哨兵；部分 ROM 返回 0。v41 及之前直接把哨兵当真实数值打印，
    // 于是出现 -2147483648 µA / -9223372036854775808 nWh 这种「负电量」。
    // 注意：电流本身为负=放电是正常的，不能一刀切把所有负数判成无效。
    val cur = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
    val energy = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)
    val curText = if (cur == Int.MIN_VALUE || cur == 0) "本机未提供（内核无 current_avg）"
    else "$cur µA"
    val energyText = if (energy == Long.MIN_VALUE || energy <= 0L) "本机未提供（内核无 energy_counter）"
    else "$energy nWh（≈ %.2f Wh）".format(energy / 1_000_000_000.0)
    buildString {
        appendLine("=== 电池 ===")
        appendLine("电量：$pct%")
        appendLine("健康：$healthLabel")
        appendLine("充电中：${bm.isCharging}")
        appendLine("平均电流：$curText")
        appendLine("剩余能量：$energyText")
        appendLine("注：电流为负＝放电属正常；Int/Long.MIN_VALUE 与 0 是「驱动没数据」的哨兵，不是真的负数。")
        appendLine("提示：循环次数 / 设计容量厂商私有键，能力库「电池健康」条目里有 dumpsys 版本。")
    }.trimEnd()
}.getOrElse { "✗ 读取失败：${it.message}" }

/** 纯色全屏轮播：看亮点 / 暗点 / 色偏，点一下下一色，双指或返回退出 */
@Composable
private fun PixelTestDialog(onDismiss: () -> Unit) {
    val colors = listOf(
        Color.Red to "红", Color.Green to "绿", Color.Blue to "蓝",
        Color.White to "白", Color.Black to "黑", Color(0xFF808080) to "灰",
        Color.Cyan to "青", Color.Magenta to "品红", Color.Yellow to "黄"
    )
    var idx by remember { mutableStateOf(0) }
    var auto by remember { mutableStateOf(true) }
    LaunchedEffect(auto, idx) {
        if (auto) { delay(2500); idx = (idx + 1) % colors.size }
    }
    Dialog(onDismissRequest = onDismiss) {
        Box(
            Modifier.fillMaxSize().background(colors[idx].first)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { idx = (idx + 1) % colors.size },
                        onDoubleTap = { onDismiss() }
                    )
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "${colors[idx].second}  ${idx + 1}/${colors.size}",
                    color = if (idx == 3 || idx == 8) Color.Black else Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "点一下换色 · 双击退出 · 看有无亮点/暗点/色偏",
                    color = if (idx == 3 || idx == 8) Color.Black else Color.White,
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(Modifier.height(16.dp))
                Row {
                    TextButton(onClick = { auto = !auto }) {
                        Text(if (auto) "暂停自动" else "继续自动",
                            color = if (idx == 3 || idx == 8) Color.Black else Color.White)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("退出", color = if (idx == 3 || idx == 8) Color.Black else Color.White)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** 触摸轨迹：画手指路径，断触用新线段，检查边缘/断线 */
@Composable
private fun TouchTestDialog(onDismiss: () -> Unit) {
    val points = remember { mutableStateListOf<Offset>() }
    val breaks = remember { mutableStateListOf<Int>() }
    Dialog(onDismissRequest = onDismiss) {
        Box(
            Modifier.fillMaxSize().background(Color(0xFF101010))
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { breaks.add(points.size) },
                        onDrag = { change, _ -> points.add(change.position) }
                    )
                }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                var start = 0
                val ends = breaks + points.size
                ends.forEach { end ->
                    for (i in start until end - 1) {
                        drawLine(Color(0xFF00E5FF), points[i], points[i + 1], strokeWidth = 6f)
                    }
                    start = end
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("触摸轨迹 · 点数 ${points.size} · 线段 ${breaks.size}",
                    color = Color.White, style = MaterialTheme.typography.bodyMedium)
                Text("在整屏慢慢划，检查断线 / 边缘失灵 / 漂移", color = Color.Gray,
                    style = MaterialTheme.typography.labelSmall)
                Row {
                    TextButton(onClick = { points.clear(); breaks.clear() }) { Text("清空", color = Color.White) }
                    TextButton(onClick = onDismiss) { Text("退出", color = Color.White) }
                }
            }
        }
    }
}
