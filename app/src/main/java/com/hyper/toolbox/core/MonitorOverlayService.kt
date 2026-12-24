package com.hyper.toolbox.core

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * v43：图 105 那六个监视器悬浮窗（负载 / 进程 / 线程 / 迷你 / 帧率 / 温度）。
 *
 * 用原生 View 而不是 ComposeView：Service 里没有 LifecycleOwner，硬塞反而容易出现
 * 「视图不刷新 / 内存泄漏」这类半残。单击展开折叠，双击关闭，拖动换位。
 * 读不到的节点显示「未提供 / 需 Shizuku」，不编数值。
 */
class MonitorOverlayService : Service() {

    private data class Win(
        val kind: String,
        val root: LinearLayout,
        val body: TextView,
        val lp: WindowManager.LayoutParams,
        var expanded: Boolean = true,
        var lastTap: Long = 0L
    )

    private val wins = mutableMapOf<String, Win>()
    private val handler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var frames = 0
    private var fpsT = 0L
    private var fps = 0f
    @Volatile private var procText = "需要 Shizuku / Root：Android 10+ 对 /proc 有 hidepid"
    private var tick = 0
    private var fpsLoopOn = false
    /** 所有可能阻塞的读取（Shizuku binder / top / 文件节点）都丢到这里，主线程只读缓存 */
    private val bgThread = HandlerThread("MonitorBg").apply { start() }
    private val bgHandler by lazy { Handler(bgThread.looper) }

    companion object {
        const val ACTION_TOGGLE = "com.hyper.toolbox.monitor.TOGGLE"
        const val ACTION_CLOSE_ALL = "com.hyper.toolbox.monitor.CLOSE_ALL"
        const val EXTRA_KIND = "kind"
        const val EXTRA_ON = "on"

        val KINDS = listOf("load", "proc", "thread", "mini", "fps", "temp")
        val LABELS = mapOf(
            "load" to "负载监视器",
            "proc" to "进程监视器",
            "thread" to "线程监视器",
            "mini" to "迷你监视器",
            "fps" to "帧率记录器",
            "temp" to "温度监视器"
        )
        val HINTS = mapOf(
            "load" to "显示 CPU、GPU、RAM 和电池状态",
            "proc" to "显示运行中的进程，按 CPU 占用排序（需 Shizuku）",
            "thread" to "监测当前应用消耗 CPU 资源最多的线程",
            "mini" to "显示 CPU、GPU 负载和电池温度",
            "fps" to "显示用于分析游戏帧率的实时 FPS",
            "temp" to "显示各个温度传感器的数值"
        )

        @Volatile var activeKinds: Set<String> = emptySet()
        @Volatile var lastError: String = ""
    }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            lastError = "✗ 没有「显示在其他应用上层」权限，悬浮窗无法绘制；请去设置里开启"
            return
        }
        // v44：不再无条件注册 Choreographer —— Service 没有 Window/Display 时它在部分 ROM 会抛异常，
        // 而且「负载监视器」根本不需要它。只在真正打开帧率记录器时才启动。
        SceneSources.startAutoRefresh()
    }

    private fun ensureFpsLoop() {
        if (fpsLoopOn) return
        fpsLoopOn = true
        runCatching { Choreographer.getInstance().postFrameCallback(frameCb) }
            .onFailure {
                fpsLoopOn = false
                lastError = "✗ 实时 FPS 回调启动失败：${it.javaClass.simpleName}: ${it.message?.take(90)}" +
                    "（其余监视器不受影响）"
            }
    }

    private fun stopFpsLoop() { fpsLoopOn = false; frames = 0; fpsT = 0L }

    private val frameCb = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!fpsLoopOn || !wins.containsKey("fps")) return
            frames++
            val now = System.currentTimeMillis()
            if (fpsT == 0L) fpsT = now
            if (now - fpsT >= 1000) {
                fps = frames.toFloat() * 1000f / (now - fpsT).toFloat()
                frames = 0; fpsT = now
            }
            runCatching { Choreographer.getInstance().postFrameCallback(this) }
                .onFailure { lastError = "帧率回调中断：${it.message?.take(90)}"; stopFpsLoop() }
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            tick++
            if (tick % 3 == 0 && wins.containsKey("proc")) {
                bgHandler.post {
                    procText = runCatching { SceneSources.topProcesses() }
                        .getOrElse { "读取失败：${it.javaClass.simpleName}: ${it.message?.take(90)}" }
                }
            }
            // v44：单个窗口渲染异常不再拖垮整个 Service / 应用
            wins.values.forEach { w ->
                runCatching { w.body.text = if (w.expanded) textFor(w.kind) else "…（点一下展开）" }
                    .onFailure {
                        lastError = "✗ ${LABELS[w.kind]} 渲染异常：${it.javaClass.simpleName}: " +
                            "${it.message?.take(90)}（已跳过该窗口本帧）"
                    }
            }
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runCatching { handleStart(intent) }.onFailure {
            lastError = "✗ 处理启动指令失败：${it.javaClass.simpleName}: ${it.message?.take(120)}"
        }
        if (wins.isEmpty()) { stopSelf(); return START_NOT_STICKY }
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        return START_STICKY
    }

    private fun handleStart(intent: Intent?) {
        when (intent?.action) {
            ACTION_CLOSE_ALL -> { closeAll(); stopSelf(); return }
            ACTION_TOGGLE -> {
                val k = intent.getStringExtra(EXTRA_KIND).orEmpty()
                val on = intent.getBooleanExtra(EXTRA_ON, true)
                if (k in KINDS) {
                    if (on) add(k) else remove(k)
                }
            }
        }
    }

    /** v44：整个创建链路兜底 —— 任何 View/WindowManager 异常都不许把 Service 带崩 */
    private fun add(kind: String) {
        runCatching { addUnsafe(kind) }.onFailure {
            lastError = "✗ ${LABELS[kind] ?: kind} 创建失败：${it.javaClass.simpleName}: " +
                "${it.message?.take(120)}（其余监视器不受影响）"
        }
    }

    private fun addUnsafe(kind: String) {
        if (wins.containsKey(kind)) return
        SceneSources.needRefresh = true
        SceneSources.startAutoRefresh()
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            lastError = "✗ 没有悬浮窗权限，无法添加 ${LABELS[kind]}"
            return
        }
        val idx = KINDS.indexOf(kind).coerceAtLeast(0)
        val bg = GradientDrawable().apply {
            setColor(Color.argb(205, 28, 32, 38)); cornerRadius = 18f
            setStroke(1, Color.argb(120, 160, 200, 160))
        }
        val title = TextView(this).apply {
            text = LABELS[kind]
            setTextColor(Color.argb(255, 230, 240, 230))
            textSize = 13f
            setPadding(14, 8, 14, 2)
        }
        val hint = TextView(this).apply {
            text = HINTS[kind]
            setTextColor(Color.argb(170, 190, 200, 190))
            textSize = 9f
            setPadding(14, 0, 14, 4)
        }
        val body = TextView(this).apply {
            text = "采集中…"
            setTextColor(Color.argb(255, 200, 235, 200))
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(14, 4, 14, 12)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg
            addView(title); addView(hint); addView(body)
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 16; y = 90 + idx * 175
        }
        val win = Win(kind, root, body, lp)
        runCatching { attachTouch(win) }
            .onFailure { lastError = "✗ 触摸绑定失败：${it.message}" }
        runCatching { wm?.addView(root, lp) }
            .onFailure {
                lastError = "✗ addView 失败：${it.javaClass.simpleName}: ${it.message?.take(120)}"
                return
            }
        wins[kind] = win
        if (kind == "fps") ensureFpsLoop()
        refreshActive()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouch(w: Win) {
        var downX = 0f; var downY = 0f; var originX = 0; var originY = 0; var moved = false
        w.root.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    originX = w.lp.x; originY = w.lp.y; moved = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (kotlin.math.abs(dx) > 8 || kotlin.math.abs(dy) > 8) moved = true
                    if (moved) {
                        w.lp.x = originX + dx.toInt()
                        w.lp.y = originY + dy.toInt()
                        runCatching { wm?.updateViewLayout(w.root, w.lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        val now = System.currentTimeMillis()
                        if (now - w.lastTap < 320) remove(w.kind)   // 双击关闭
                        else { w.expanded = !w.expanded; w.lastTap = now }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun remove(kind: String) {
        val w = wins.remove(kind) ?: return
        runCatching { wm?.removeView(w.root) }
            .onFailure { lastError = "✗ removeView 失败：${it.message?.take(90)}" }
        if (kind == "fps" || !wins.containsKey("fps")) stopFpsLoop()
        if (wins.isEmpty()) SceneSources.needRefresh = SceneStore.isActive(this)
        refreshActive()
    }

    private fun closeAll() {
        wins.values.forEach { runCatching { wm?.removeView(it.root) } }
        wins.clear()
        stopFpsLoop()
        SceneSources.needRefresh = SceneStore.isActive(this)
        refreshActive()
    }

    private fun refreshActive() {
        activeKinds = wins.keys.toSet()
        val p = getSharedPreferences("scene_monitor_v43", Context.MODE_PRIVATE)
        p.edit().putStringSet("active", activeKinds).apply()
    }

    private fun batteryLine(): String = runCatching { batteryLineUnsafe() }
        .getOrElse { "电池状态读取失败：${it.javaClass.simpleName}: ${it.message?.take(80)}" }

    private fun batteryLineUnsafe(): String {
        val st = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val lvl = st?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = st?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (lvl >= 0) lvl * 100 / scale else -1
        val t10 = st?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val t = if (t10 == Int.MIN_VALUE) "未提供" else "%.1f℃".format(t10.toFloat() / 10f)
        val mv = st?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val plug = st?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        return "电量 ${if (pct >= 0) "$pct%" else "未提供"}  温度 $t  " +
            "电压 ${if (mv > 0) "%.3fV".format(mv.toFloat() / 1000f) else "未提供"}  " +
            "${if (plug != 0) "充电中" else "未充电"}"
    }

    /**
     * v44 崩溃根因：原来写 "%.1f$suffix".format(v)，suffix 默认是 "%"，
     * 拼出 "%.1f%" —— 结尾那个裸 % 被 String.format 当成转换符起点，
     * 抛 UnknownFormatConversionException: Conversion = '%'。
     * 只有 RAM 能读到正数时会走到这行（CPU/GPU 为 -1 时走「未提供」不崩），
     * 所以「负载监视器一开就崩、迷你/温度却正常」完全对得上。
     * 现在后缀改成字符串拼接，不进 format。
     */
    private fun f(v: Float, suffix: String = "%"): String =
        if (v < 0) "未提供" else "%.1f".format(v) + suffix

    private fun textFor(kind: String): String = runCatching { textForUnsafe(kind) }
        .getOrElse { "读取失败：${it.javaClass.simpleName}: ${it.message?.take(90)}" }

    private fun textForUnsafe(kind: String): String = when (kind) {
        "load" -> "CPU ${f(SceneSources.cpu())}\nGPU ${f(SceneSources.gpu())}\n" +
            "RAM ${f(SceneSources.ramPct(this))}\n${batteryLine()}"
        "proc" -> procText
        "thread" -> {
            val l = SceneSources.threads()
            if (l.isEmpty()) "读不到 /proc/self/task（本 ROM 限制）"
            else l.joinToString("\n") { "${it.first.padEnd(16).take(16)} ${it.second} ticks" }
        }
        "mini" -> "CPU ${f(SceneSources.cpu())}  GPU ${f(SceneSources.gpu())}\n${batteryLine()}"
        "fps" -> "实时 FPS：${"%.1f".format(fps)}\n" +
            "（Choreographer 帧回调统计，当前应用与系统合成帧）\n" +
            "提示：把悬浮窗留在游戏上层，切出去看数值"
        "temp" -> {
            val (l, invalid) = SceneSources.thermal()
            val head = l.take(12).joinToString("\n") {
                "${it.first.padEnd(20).take(20)} ${"%.1f".format(it.second)}℃"
            }
            val more = if (l.size > 12) "\n… 另有 ${l.size - 12} 个传感器" else ""
            val bad = if (invalid > 0) "\n（$invalid 个探头未连接，已隐藏 -273℃ 无效值）" else ""
            if (l.isEmpty()) "未读到有效温度（部分 ROM 需要 Shizuku / Root）$bad"
            else head + more + bad
        }
        else -> ""
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        stopFpsLoop()
        closeAll()
        bgThread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
