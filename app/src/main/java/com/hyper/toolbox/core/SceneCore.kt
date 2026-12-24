package com.hyper.toolbox.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

/**
 * v43：Scene 风格的「充电 / 耗电曲线」采样核心。
 *
 * 设计原则（沿用 v38 的教训）：读不到就写「未提供 / 需授权」，**不把哨兵值当真值、不装成功**。
 * 采样全部在前台服务内、应用进程内完成，不依赖 root；只有当前节点读不到时才尝试 /sys 节点。
 */
data class SceneSample(
    val t: Long,            // 相对开始毫秒
    val pct: Int,           // 电量 %
    val ua: Long,           // 电流 µA（负=放电）
    val mv: Int,            // 电压 mV
    val tempC: Float,       // 电池温度 ℃
    val charging: Boolean,
    val cpu: Float,         // 0..100，读不到 = -1
    val gpu: Float,         // 0..100，读不到 = -1
    val ramPct: Float,      // 已用内存 %
    val watt: Float,        // 功率 W（放电为正）
    val wh: Float           // 本次累计能量 Wh
)

object SceneStore {
    private const val PREF = "scene_session_v43"
    private const val KEY_ACTIVE = "active"
    private const val KEY_MODE = "mode"           // charge / discharge
    private const val KEY_START = "start_ms"
    private const val KEY_NODIM = "no_dim_again"
    private const val KEY_DIM = "dim_on"
    private const val KEY_KEEP = "keep_mode"      // DO / ADB / NOTIF_A11Y / NONE
    private const val KEY_LOG = "keep_log"
    /** v45：本应用是否已被 DO 禁控。崩溃后靠它做启动自检，不依赖 onDestroy（崩溃根本不走） */
    private const val KEY_UC = "user_control_disabled"
    /** v45：曲线采样心跳，用来区分「还在正常记录」和「崩了但 active 没清」 */
    private const val KEY_BEAT = "curve_heartbeat"
    /** v45：自检 / 手动解除的结果文本，首页显示给用户 */
    private const val KEY_UC_NOTE = "uc_note"

    @Volatile var samples: List<SceneSample> = emptyList()
    @Volatile var keepLog: String = ""
    @Volatile var serviceRunning = false

    private fun p(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun isActive(c: Context) = p(c).getBoolean(KEY_ACTIVE, false)
    fun mode(c: Context) = p(c).getString(KEY_MODE, "discharge") ?: "discharge"
    fun startMs(c: Context) = p(c).getLong(KEY_START, System.currentTimeMillis())
    fun noDimAgain(c: Context) = p(c).getBoolean(KEY_NODIM, false)
    fun dimOn(c: Context) = p(c).getBoolean(KEY_DIM, false)
    fun keepMode(c: Context) = p(c).getString(KEY_KEEP, "NONE") ?: "NONE"

    fun begin(c: Context, mode: String) {
        samples = emptyList()
        p(c).edit().putBoolean(KEY_ACTIVE, true).putString(KEY_MODE, mode)
            .putLong(KEY_START, System.currentTimeMillis())
            .putBoolean(KEY_NODIM, false).putBoolean(KEY_DIM, false)
            .putString(KEY_KEEP, "NONE").putString(KEY_LOG, "").apply()
        keepLog = ""
    }

    fun end(c: Context) {
        p(c).edit().putBoolean(KEY_ACTIVE, false).putBoolean(KEY_DIM, false).apply()
        serviceRunning = false
    }

    fun setDim(c: Context, on: Boolean) = p(c).edit().putBoolean(KEY_DIM, on).apply()
    fun setNoDimAgain(c: Context) = p(c).edit().putBoolean(KEY_NODIM, true).apply()
    fun setKeep(c: Context, mode: String) = p(c).edit().putString(KEY_KEEP, mode).apply()

    // ---- v45 崩溃自救三件套 ----
    fun ucDisabled(c: Context) = p(c).getBoolean(KEY_UC, false)
    fun setUcDisabled(c: Context, on: Boolean) = p(c).edit().putBoolean(KEY_UC, on).apply()
    fun beat(c: Context) = p(c).edit().putLong(KEY_BEAT, System.currentTimeMillis()).apply()
    fun lastBeat(c: Context) = p(c).getLong(KEY_BEAT, 0L)
    fun ucNote(c: Context) = p(c).getString(KEY_UC_NOTE, "") ?: ""
    fun setUcNote(c: Context, s: String) = p(c).edit().putString(KEY_UC_NOTE, s).apply()
    fun appendLog(c: Context, line: String) {
        keepLog = (keepLog + line + "\n").takeLast(2000)
        p(c).edit().putString(KEY_LOG, keepLog).apply()
    }
    fun loadLog(c: Context) { keepLog = p(c).getString(KEY_LOG, "") ?: "" }

    fun push(s: SceneSample) {
        synchronized(this) {
            val next = samples + s
            samples = if (next.size > 3600) next.takeLast(3600) else next
        }
    }

    /** 每 10 个样本落一次盘，供守护拉起后恢复；写应用私有外部目录，免存储权限。 */
    fun persist(c: Context) {
        val dir = File(c.getExternalFilesDir(null), "scene").also { it.mkdirs() }
        val f = File(dir, "session.csv")
        val sb = StringBuilder("t,pct,ua,mv,tempC,charging,cpu,gpu,ramPct,watt,wh\n")
        samples.forEach {
            sb.append(it.t).append(',').append(it.pct).append(',').append(it.ua).append(',')
                .append(it.mv).append(',').append(it.tempC).append(',').append(it.charging)
                .append(',').append(it.cpu).append(',').append(it.gpu).append(',').append(it.ramPct)
                .append(',').append(it.watt).append(',').append(it.wh).append('\n')
        }
        runCatching { f.writeText(sb.toString()) }
    }

    fun restore(c: Context) {
        val f = File(c.getExternalFilesDir(null), "scene/session.csv")
        if (!f.exists()) return
        val out = mutableListOf<SceneSample>()
        f.readLines().drop(1).forEach { l ->
            val a = l.split(',')
            runCatching {
                out += SceneSample(a[0].toLong(), a[1].toInt(), a[2].toLong(), a[3].toInt(),
                    a[4].toFloat(), a[5].toBoolean(), a[6].toFloat(), a[7].toFloat(),
                    a[8].toFloat(), a[9].toFloat(), a[10].toFloat())
            }
        }
        if (out.isNotEmpty()) samples = out.takeLast(3600)
    }

    fun summary(): String {
        val s = samples
        if (s.isEmpty()) return "暂无采样"
        val first = s.first(); val last = s.last()
        val dur = (last.t - first.t) / 1000.0
        val avgW = if (dur > 0) (last.wh - first.wh).toDouble() * 3600.0 / dur else 0.0
        val capWh = estimateCapacityWh()
        val hours = if (avgW > 0.01 && capWh != null) capWh.toDouble() * (last.pct / 100.0) / avgW else null
        return buildString {
            appendLine("已用：${fmtDur(dur)}    采样 ${s.size} 点")
            appendLine("平均功耗：%.2f W".format(abs(avgW)))
            appendLine("功率区间：%.2f ~ %.2f W".format(s.minOf { it.watt }, s.maxOf { it.watt }))
            appendLine("本次能量：%.3f Wh".format(last.wh - first.wh))
            appendLine("电量：$first.pct% → $last.pct% (${last.pct - first.pct}%)")
            appendLine("温度：%.1f℃ → %.1f℃".format(first.tempC, last.tempC))
            appendLine("理论续航：${hours?.let { fmtDur(it * 3600.0) } ?: "本机未提供容量，无法估算"}")
            if (s.all { it.ua == 0L }) appendLine("⚠ 本机未提供电流数据，功率按电压×电流估算不可用；曲线仍可看电量/温度")
        }.trimEnd()
    }

    private fun fmtDur(sec: Double): String {
        val s = sec.toLong().coerceAtLeast(0)
        return "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)
    }

    /** 设计容量：优先 charge_full_design(µAh)×3.85V，其次 energy_counter(nWh) 按当前电量反推。 */
    fun estimateCapacityWh(): Float? {
        val uah = readFirstLong(
            "/sys/class/power_supply/battery/charge_full_design",
            "/sys/class/power_supply/battery/charge_full"
        )
        if (uah != null && uah > 0) return (uah.toFloat() / 1_000_000f) * 3.85f
        return null
    }

    private fun readFirstLong(vararg paths: String): Long? {
        for (p in paths) {
            runCatching {
                val v = File(p).readText().trim().toLongOrNull()
                if (v != null && v != 0L && abs(v) < 1_000_000_000_000L) return v
            }
        }
        return null
    }
}

/** 只读硬件节点，读不到返回 -1 / 0，由调用方显示「未提供」。 */
object SceneSources {
    private var lastCpu: Pair<Long, Long>? = null

    /** Shizuku 回退的缓存：本地节点读不到时用这两个，UI 线程只读缓存、绝不阻塞 */
    @Volatile private var shCpu = -1f
    @Volatile private var shGpu = -1f
    @Volatile private var lastRefresh = 0L
    @Volatile var shizukuNote = "尚未启用 Shizuku 回退"
    @Volatile var needRefresh = false
    private var refresher: Thread? = null

    private val GPU_NODES = listOf(
        "/sys/class/kgsl/kgsl-3d0/utilization",
        "/sys/class/gpu/gpu0/utilization",
        "/sys/devices/platform/kgsl-3d0.0/kgsl/kgsl-3d0/utilization",
        "/sys/class/misc/mali0/utilization",
        "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
        "/sys/devices/platform/mali.0/utilization"
    )

    /** 本地 /proc/stat 差值优先；读不到（部分 ROM 限制 /proc/stat）就回退 Shizuku 缓存 */
    fun cpu(): Float {
        val local = localCpu()
        return if (local >= 0f) local else shCpu
    }

    private fun localCpu(): Float {
        val line = runCatching { File("/proc/stat").readLines().firstOrNull() }.getOrNull() ?: return -1f
        val s = statPair(line) ?: return -1f
        val prev = lastCpu
        lastCpu = s
        if (prev == null) return -1f
        val dt = s.first - prev.first; val di = s.second - prev.second
        if (dt <= 0) return -1f
        return ((1f - di.toFloat() / dt.toFloat()) * 100f).coerceIn(0f, 100f)
    }

    /** 本地节点被 SELinux 挡时（Android 10+ 常见），回退 Shizuku(shell 2000) 读同一批节点 */
    fun gpu(): Float {
        val local = localGpu()
        return if (local >= 0f) local else shGpu
    }

    private fun localGpu(): Float {
        for (p in GPU_NODES) {
            val v = runCatching { File(p).readText().trim().toFloatOrNull() }.getOrNull()
            if (v != null && v in 0f..100f) return v
        }
        return -1f
    }

    private fun statPair(line: String): Pair<Long, Long>? {
        val a = line.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (a.size < 8 || a[0] != "cpu") return null
        val idle = a[4].toLongOrNull() ?: return null
        val total = a.drop(1).take(7).sumOf { it.toLongOrNull() ?: 0L }
        return total to idle
    }

    fun ramPct(c: Context): Float {
        return try {
            val am = c.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
                ?: return -1f
            val mi = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            if (mi.totalMem <= 0) return -1f
            ((mi.totalMem - mi.availMem).toFloat() / mi.totalMem.toFloat() * 100f)
        } catch (t: Throwable) { -1f }
    }

    /**
     * 温度：thermal_zone 的 temp 单位是毫摄氏度；高通驱动用 **-273000（绝对零度）**
     * 表示「探头未连接 / 读数无效」。v43 把它换算成 -273.0℃ 直接显示了，v44 过滤掉并单独计数。
     * 返回 有效列表 到 无效（未连接）个数。
     */
    fun thermal(): Pair<List<Pair<String, Float>>, Int> {
        val out = mutableListOf<Pair<String, Float>>()
        var invalid = 0
        for (i in 0..31) {
            val base = "/sys/class/thermal/thermal_zone$i"
            val v = runCatching { File("$base/temp").readText().trim().toFloatOrNull() }.getOrNull()
                ?: continue
            val name = runCatching { File("$base/type").readText().trim() }.getOrDefault("zone$i")
            val c = if (abs(v) > 1000f) v / 1000f else v
            // 手机传感器不可能低于 -50℃ 或高于 200℃；-273.0 是驱动「未连接」哨兵
            if (c < -50f || c > 200f) { invalid++; continue }
            out += name to c
        }
        return out to invalid
    }

    /** 当前应用自己的线程 CPU 占用（/proc/self/task 可读），按 utime+stime 降序。 */
    fun threads(): List<Pair<String, Long>> {
        val out = mutableListOf<Pair<String, Long>>()
        runCatching {
            File("/proc/self/task").listFiles()?.forEach { d ->
                val st = runCatching { File(d, "stat").readText() }.getOrNull() ?: return@forEach
                val close = st.lastIndexOf(')')
                val f = st.substring(close + 1).trim().split(Regex("\\s+"))
                if (f.size >= 13) {
                    val ticks = (f[11].toLongOrNull() ?: 0) + (f[12].toLongOrNull() ?: 0)
                    val name = runCatching { File(d, "comm").readText().trim() }.getOrDefault(d.name)
                    out += name to ticks
                }
            }
        }
        return out.sortedByDescending { it.second }.take(6)
    }

    /** 进程 CPU 排行：走 Shizuku 的 top，没授权就如实说读不到（/proc 在 Android 10+ 有 hidepid）。 */
    fun topProcesses(): String = runCatching {
        if (!ShizukuHolder.available()) return "需要 Shizuku / Root：Android 10+ 对 /proc 有 hidepid，应用自身读不到别的进程"
        val r = ShizukuHolder.exec("top -n 1 -q -o PID,%CPU,ARGS 2>/dev/null | head -9", 5, false)
        if (r.fatal != null) return "top 执行失败：${r.fatal?.take(200)}"
        r.output.ifBlank { "top 无输出（ROM 可能不支持 -o 排序参数）" }
    }.getOrElse { "读取失败：${it.message}" }

    /**
     * Shizuku 回退：一条命令拿两次 /proc/stat 快照（shell 里 sleep 0.35s）+ 全部 GPU 节点。
     * 只在后台线程调用，结果写进 @Volatile 缓存；UI 的 textFor() 永远不碰 binder/文件阻塞。
     */
    fun refreshViaShizuku() {
        if (!ShizukuHolder.available()) {
            shizukuNote = "Shizuku 未激活 / 未授权：CPU·GPU 只用本地节点，读不到显示「未提供」"
            shCpu = -1f; shGpu = -1f
            return
        }
        lastRefresh = System.currentTimeMillis()
        val cmd = "echo __A__; head -1 /proc/stat; sleep 0.35; " +
            "echo __B__; head -1 /proc/stat; echo __G__; " +
            "grep -H . ${GPU_NODES.joinToString(" ")} 2>/dev/null; echo __E__"
        val r = runCatching { ShizukuHolder.exec(cmd, 8, false) }
            .getOrElse {
                shizukuNote = "Shizuku 执行异常：${it.javaClass.simpleName}: ${it.message?.take(90)}"
                return
            }
        if (r.fatal != null) {
            shizukuNote = "Shizuku 执行失败：${r.fatal?.take(120)}"
            return
        }
        val lines = r.output.lines().map { it.trim() }
        val ia = lines.indexOf("__A__"); val ib = lines.indexOf("__B__")
        val ig = lines.indexOf("__G__"); val ie = lines.indexOf("__E__")
        if (ia >= 0 && ib > ia) {
            val A = statPair(lines.getOrNull(ia + 1).orEmpty())
            val B = statPair(lines.getOrNull(ib + 1).orEmpty())
            shCpu = if (A != null && B != null) {
                val dt = B.first - A.first; val di = B.second - A.second
                if (dt > 0) ((1f - di.toFloat() / dt.toFloat()) * 100f).coerceIn(0f, 100f) else -1f
            } else -1f
        }
        if (ig >= 0) {
            val end = if (ie > ig) ie else lines.size
            shGpu = lines.subList(ig + 1, end).firstNotNullOfOrNull { row ->
                val v = row.substringAfterLast(':').trim().toFloatOrNull()
                    ?: row.substringAfterLast(' ').trim().toFloatOrNull()
                v?.takeIf { it in 0f..100f }
            } ?: -1f
        }
        shizukuNote = "Shizuku 回退：CPU ${if (shCpu >= 0) "%.1f%%".format(shCpu) else "未提供"} · " +
            "GPU ${if (shGpu >= 0) "%.1f%%".format(shGpu) else "未提供"} · " +
            "本地节点优先，每 3 秒刷新"
    }

    /** 只在有监视器窗口或曲线记录时才跑，避免常驻空转耗电。daemon 线程，进程退出自动结束。 */
    @Synchronized
    fun startAutoRefresh() {
        if (refresher?.isAlive == true) return
        refresher = Thread {
            while (!Thread.currentThread().isInterrupted) {
                try {
                    if (needRefresh) refreshViaShizuku()
                } catch (t: Throwable) {
                    shizukuNote = "刷新异常：${t.javaClass.simpleName}: ${t.message?.take(90)}"
                }
                try { Thread.sleep(3000) } catch (_: InterruptedException) { break }
            }
        }.apply { isDaemon = true; name = "SceneSourceRefresh"; start() }
    }
}


/**
 * 采样前台服务。持有 PARTIAL_WAKE_LOCK：熄屏后 CPU 不睡，采样继续，
 * 但屏幕不耗电（这正是「省电熄屏」比「保持亮屏」更准的原因）。
 */
class CurveService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null
    private var tick = 0

    private val runner = object : Runnable {
        override fun run() {
            if (!SceneStore.isActive(this@CurveService)) { stopSelf(); return }
            sample()
            tick++
            if (tick % 10 == 0) SceneStore.persist(this@CurveService)
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        SceneStore.loadLog(this)
        // v44：曲线里的 CPU/GPU 列也走同一套 Shizuku 回退
        SceneSources.needRefresh = true
        SceneSources.startAutoRefresh()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CH, "曲线记录", NotificationManager.IMPORTANCE_LOW))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ENTER_DIM -> {
                applyDim(true)
                SceneStore.setDim(this, true)
                notifyNow()
                return START_STICKY
            }
            ACTION_EXIT_DIM -> {
                applyDim(false)
                SceneStore.setDim(this, false)
                SceneStore.appendLog(this, "✓ 已退出省电熄屏（屏幕设置已恢复）")
                notifyNow()
                return START_STICKY
            }
            ACTION_STOP -> { finishAll(); return START_NOT_STICKY }
        }
        startForeground(1, buildNotification(), fgType())
        SceneStore.serviceRunning = true
        if (SceneStore.samples.isEmpty()) SceneStore.restore(this)
        acquireWake()
        if (SceneStore.mode(this) == "charge" && !SceneStore.dimOn(this)) applyDim(false)
        handler.removeCallbacks(runner)
        handler.post(runner)
        return START_STICKY
    }

    private fun fgType() =
        if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0

    private fun acquireWake() {
        if (wake != null) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HyperToolbox:Curve").apply {
            setReferenceCounted(false); acquire()
        }
    }

    private fun sample() {
        val st = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val lvl = st?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = st?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (lvl >= 0 && scale > 0) lvl * 100 / scale else -1
        val mv = st?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1   // mV
        val t10 = st?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        val tempC = if (t10 == Int.MIN_VALUE) -1f else t10.toFloat() / 10f
        val plugged = st?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val status = st?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = plugged != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        // 电流：优先 BatteryManager.CURRENT_NOW(µA)，无效再读内核节点。
        var ua = runCatching { bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW).toLong() }
            .getOrDefault(0L)
        if (ua == 0L || ua == Int.MIN_VALUE.toLong()) {
            ua = listOf(
                "/sys/class/power_supply/battery/current_now",
                "/sys/class/power_supply/battery/BatteryAverageCurrent"
            ).firstNotNullOfOrNull { p ->
                runCatching { File(p).readText().trim().toLongOrNull() }.getOrNull()
            } ?: 0L
        }
        val watt = if (mv > 0 && ua != 0L) abs(ua.toFloat() * mv.toFloat() / 1_000_000_000f) else 0f
        val prevWh = SceneStore.samples.lastOrNull()?.wh ?: 0f
        val wh = prevWh + watt / 3600f
        val t = System.currentTimeMillis() - SceneStore.startMs(this)
        SceneStore.push(
            SceneSample(t, pct, ua, mv, tempC, charging,
                SceneSources.cpu(), SceneSources.gpu(), SceneSources.ramPct(this), watt, wh)
        )
        // v45：每秒一次心跳。启动自检靠它判断「曲线还活着」还是「崩了但 active 没清」
        SceneStore.beat(this)
        if (tick % 5 == 0) notifyNow()
    }

    private fun buildNotification(): Notification {
        val b = NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("曲线记录中 · ${if (SceneStore.mode(this) == "charge") "充电" else "耗电"}")
            .setContentText("采样 ${SceneStore.samples.size} 点 · 点击返回工具箱")
            .setOngoing(true)
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, com.hyper.toolbox.MainActivity::class.java)
                .putExtra("open_page", "SCENE"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        b.setContentIntent(open)
        if (SceneStore.dimOn(this)) {
            val pi = PendingIntent.getService(this, 2,
                Intent(this, CurveService::class.java).setAction(ACTION_EXIT_DIM),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(android.R.drawable.ic_menu_view, "退出省电熄屏", pi)
        }
        val stop = PendingIntent.getService(this, 3,
            Intent(this, CurveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        b.addAction(android.R.drawable.ic_media_pause, "停止记录", stop)
        return b.build()
    }

    private fun notifyNow() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(1, buildNotification()) }
    }

    /**
     * 省电熄屏：临时把自动休眠改 5 秒、亮度改 0，并**退出常亮**（由 UI 清 FLAG_KEEP_SCREEN_ON）。
     * 需要 WRITE_SETTINGS 特殊权限；没授权就如实记下来，不假装熄屏成功。
     * 退出时把两个值原样写回。
     */
    fun applyDim(on: Boolean) {
        val cr = contentResolver
        val prefs = getSharedPreferences("scene_dim_orig", Context.MODE_PRIVATE)
        if (on) {
            val to = runCatching { Settings.System.getInt(cr, Settings.System.SCREEN_OFF_TIMEOUT, 60000) }
                .getOrDefault(60000)
            val br = runCatching { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128) }
                .getOrDefault(128)
            prefs.edit().putInt("timeout", to).putInt("bright", br).apply()
            val okT = runCatching {
                Settings.System.putInt(cr, Settings.System.SCREEN_OFF_TIMEOUT, 5000); true
            }.getOrDefault(false)
            val okB = runCatching {
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, 0); true
            }.getOrDefault(false)
            SceneStore.appendLog(this,
                if (okT && okB) "✓ 省电熄屏已开（5 秒休眠 + 亮度 0），采样由 PARTIAL_WAKE_LOCK 继续"
                else "✗ 省电熄屏写入失败：需要「修改系统设置」特殊权限；屏幕可能仍常亮")
        } else {
            val to = prefs.getInt("timeout", -1)
            val br = prefs.getInt("bright", -1)
            if (to > 0) runCatching { Settings.System.putInt(cr, Settings.System.SCREEN_OFF_TIMEOUT, to) }
            if (br >= 0) runCatching { Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, br) }
            // 亮度写回后需要触发一次屏幕刷新，部分 ROM 靠 SCREEN_BRIGHTNESS_MODE 切换生效
            runCatching {
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            }
        }
    }

    private fun finishAll() {
        handler.removeCallbacks(runner)
        // 只有监视器全关了才停刷新
        if (com.hyper.toolbox.core.MonitorOverlayService.activeKinds.isEmpty()) {
            SceneSources.needRefresh = false
        }
        applyDim(false)
        runCatching { wake?.release() }; wake = null
        SceneStore.persist(this)
        SceneKeepAlive.stop(this)
        SceneStore.end(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(runner)
        runCatching { wake?.release() }
        // finishAll() 会先 end()，所以这里 active=true 只可能是「没走到正常停止」
        // （系统回收前台服务 / 进程崩溃）。尽力撤一次；真正兜底是 Application 的启动自检。
        if (SceneStore.isActive(this)) {
            SceneStore.appendLog(this, "⚠ 采样服务异常结束（非手动停止）：保活策略将在下次打开 App 时自动解除")
            runCatching { SceneKeepAlive.stop(this) }
        }
        SceneStore.serviceRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CH = "hyper_curve"
        const val ACTION_START = "com.hyper.toolbox.scene.START"
        const val ACTION_STOP = "com.hyper.toolbox.scene.STOP"
        const val ACTION_EXIT_DIM = "com.hyper.toolbox.scene.EXIT_DIM"
        const val ACTION_ENTER_DIM = "com.hyper.toolbox.scene.ENTER_DIM"
    }
}

/**
 * 保活三级链（用户点「开始耗电记录」时才启用；停止时全部撤销）。
 *  1. DO：setUserControlDisabledPackages(本包) —— 复用 G19 已有的 dpm 能力，失败如实报并降级
 *  2. ADB/Shizuku：挂一个脱离进程的 shell 守护，pidof 掉了就 am start 拉起，靠落盘 session 自动续画
 *  3. 通知使用权 / 无障碍：系统绑定服务会自动重连，在回调里 resumeIfNeeded 就地恢复采样
 */
object SceneKeepAlive {
    private const val STOP_FILE = "/data/local/tmp/hyper_curve_guard.stop"

    suspend fun enable(c: Context): String = kotlinx.coroutines.withContext(Dispatchers.IO) {
        SceneStore.appendLog(c, "— 开始耗电记录，启用保活链 —")
        // ① DO
        val cap = CapabilityRegistry.all.firstOrNull { it.id == "res.set_user_control" }
        if (cap != null) {
            val r = runCatching { Engine.run(cap, mapOf("pkg" to c.packageName)) }
                .getOrElse { ExecResult(false, it.message ?: "异常") }
            if (r.ok && !r.output.startsWith("✗")) {
                SceneStore.setKeep(c, "DO")
                // v45：落盘「本包已被禁控」，崩溃后靠它做启动自检，不再只靠 onDestroy
                SceneStore.setUcDisabled(c, true)
                SceneStore.setUcNote(c, "耗电曲线保活中：本应用已被 DO 禁控（停止时自动解除）")
                SceneStore.appendLog(c, "① DO：✓ setUserControlDisabledPackages 已设（停止时自动清空）\n${r.output.take(300)}")
                return@withContext "DO"
            }
            SceneStore.appendLog(c, "① DO：✗ 不可用，降级 → ${r.output.take(160)}")
        } else SceneStore.appendLog(c, "① DO：✗ 能力表里没有 res.set_user_control")

        // ② ADB / Shizuku 守护
        if (ShizukuHolder.available()) {
            val D = "$"
            val pkg = c.packageName
            val guard = "nohup sh -c 'F=$STOP_FILE; rm -f ${D}F; " +
                "while [ ! -f ${D}F ]; do " +
                "if ! pidof $pkg >/dev/null 2>&1; then " +
                "am start -n $pkg/.MainActivity --es resume_curve 1 >/dev/null 2>&1; fi; " +
                "sleep 5; done' >/dev/null 2>&1 & echo guard_started"
            val res = runCatching { ShizukuHolder.exec(guard, 4, true) }
            val e = res.getOrNull()
            if (res.isSuccess && e?.fatal == null) {
                SceneStore.setKeep(c, "ADB")
                SceneStore.appendLog(c, "② ADB 守护：✓ 已挂（每 5s 检查主进程，掉了 am start 拉起）\n" +
                    "恢复依据：session 落盘 CSV + SharedPreferences，App 回到前台自动续画")
                return@withContext "ADB"
            }
            SceneStore.appendLog(c, "② ADB 守护：✗ ${(e?.fatal ?: res.exceptionOrNull()?.message ?: "异常").take(160)}")
        } else SceneStore.appendLog(c, "② ADB 守护：✗ Shizuku 未激活/未授权")

        // ③ 通知使用权 / 无障碍
        val notif = runCatching {
            com.hyper.toolbox.receivers.HyperNotificationListener.active != null
        }.getOrDefault(false)
        val a11y = runCatching {
            com.hyper.toolbox.receivers.HyperAccessibilityService.instance != null
        }.getOrDefault(false)
        if (notif || a11y) {
            SceneStore.setKeep(c, "NOTIF_A11Y")
            SceneStore.appendLog(c, "③ 系统绑定服务：✓ 已启用（${if (notif) "通知使用权 " else ""}${if (a11y) "无障碍" else ""}）\n" +
                "服务由系统自动重绑，重连时检查 session 并就地恢复采样")
            return@withContext "NOTIF_A11Y"
        }
        SceneStore.setKeep(c, "NONE")
        SceneStore.appendLog(c, "③ ✗ 通知使用权 / 无障碍都未启用\n" +
            "结论：三级都不可用，只有普通前台服务；被系统杀掉后不会自动续画，建议去激活页开一个")
        "NONE"
    }

    fun stop(c: Context) {
        when (SceneStore.keepMode(c)) {
            "DO" -> CoroutineScope(Dispatchers.IO).launch {
                val cap = CapabilityRegistry.all.firstOrNull { it.id == "res.set_user_control" }
                val r = runUc(c, "res.clear_user_control")
                val ok = r.ok && !r.output.startsWith("✗")
                SceneStore.appendLog(c, if (ok)
                    "✓ 停止：DO 禁止用户控制已清空（传空列表）\n${r.output.take(200)}"
                else "⚠ 停止：清空 DO 策略失败 —— ${r.output.take(200)}")
                if (ok) {
                    SceneStore.setUcDisabled(c, false)
                    SceneStore.setKeep(c, "NONE")
                    SceneStore.setUcNote(c, "✓ 已正常解除用户控制禁控")
                } else {
                    // 标志保留 → 下次启动自检会再试一次，不会把用户永久锁住
                    SceneStore.setUcNote(c, "⚠ 停止时解除失败：${r.output.take(180)} → 打开 App 会自动重试，或首页点「一键解除」")
                }
            }
            "ADB" -> {
                if (ShizukuHolder.available()) {
                    runCatching { ShizukuHolder.exec("echo 1 > $STOP_FILE", 3, false) }
                    SceneStore.appendLog(c, "✓ 停止：已写守护退出标记（不用 pkill，避免匹配到自己）")
                } else SceneStore.appendLog(c, "⚠ 停止：Shizuku 不可用，守护可能还在；下次手动写 $STOP_FILE")
            }
            "NOTIF_A11Y" -> SceneStore.appendLog(c, "✓ 停止：系统绑定服务无需撤销，session 已置为 inactive")
            else -> SceneStore.appendLog(c, "✓ 停止：无额外保活需撤销")
        }
    }

    /** 统一走能力表跑 DPM 动作，UI / 自检 / stop 共用一套，失败也返回结构化结果 */
    private fun runUc(c: Context, capId: String): ExecResult {
        val cap = CapabilityRegistry.all.firstOrNull { it.id == capId }
            ?: return ExecResult(false, "能力表里没有 $capId")
        // Engine.run 是 suspend；这里用 runBlocking 桥接，保持普通函数签名，
        // 所有调用点本来就在 IO 线程 / 协程里，不会阻塞主线程。
        return runCatching {
            kotlinx.coroutines.runBlocking { Engine.run(cap, emptyMap<String, String>()) }
        }.getOrElse { ExecResult(false, "${it.javaClass.simpleName}: ${it.message}") }
    }

    /**
     * v45 启动自检：v43/v44 用 DO 把**本应用自己**禁控来给耗电曲线保活，
     * 但撤销只写在 finishAll()→stop() 里。一旦曲线页崩溃 / 服务被系统回收，
     * 没人清空策略 —— 用户就在设置里强停不了、清不了数据、卸载不了本应用。
     *
     * 判据不靠 onDestroy（崩溃根本不走），靠：
     *   ① 落盘标志 ucDisabled / 兼容旧版 keepMode=="DO"
     *   ② 曲线心跳：active=true 但心跳超过 45 秒没更新 = 崩了，不是还在记录
     * 正常记录中（心跳新鲜）绝不乱解，否则会把保活拆掉。
     */
    fun recoverIfStale(c: Context) {
        val flagged = SceneStore.ucDisabled(c) || SceneStore.keepMode(c) == "DO"
        if (!flagged) return
        val active = SceneStore.isActive(c)
        val fresh = System.currentTimeMillis() - SceneStore.lastBeat(c) < 45_000L
        if (active && fresh) {
            SceneStore.setUcNote(c, "耗电曲线仍在记录中，用户控制保持禁用（保活正常）")
            return
        }
        val r = runUc(c, "res.clear_user_control")
        val ok = r.ok && !r.output.startsWith("✗")
        if (ok) {
            SceneStore.setUcDisabled(c, false)
            SceneStore.setKeep(c, "NONE")
            if (active) SceneStore.end(c)
            SceneStore.setUcNote(c, "✓ 启动自检：已自动解除上次残留的「禁止用户控制」（曲线已停 / 上次异常结束）")
            SceneStore.appendLog(c, "✓ 启动自检：自动解除禁控\n${r.output.take(200)}")
        } else {
            // DO / Dhizuku 没激活等情况下撤销会失败，保留标志，首页给手动按钮
            SceneStore.setUcNote(c, "⚠ 自动解除失败：${r.output.take(180)} → 请在首页点「一键解除本应用用户控制」，" +
                "或去能力库跑「★ 恢复用户控制」（需 DO / Dhizuku 已激活）")
            SceneStore.appendLog(c, "⚠ 启动自检解除失败：${r.output.take(200)}")
        }
    }

    /** 首页手动兜底：只把本包移出禁控列表，其它包保持不动 */
    fun unlockSelf(c: Context): ExecResult {
        val r = runUc(c, "res.unlock_self")
        if (r.ok && !r.output.startsWith("✗")) {
            SceneStore.setUcDisabled(c, false)
            SceneStore.setKeep(c, "NONE")
            SceneStore.setUcNote(c, "✓ 已解除本应用的用户控制（其它包保留）\n${r.output.take(200)}")
        } else {
            SceneStore.setUcNote(c, "⚠ 解除失败：${r.output.take(200)}")
        }
        return r
    }

    /** 被守护拉起 / 系统服务重连时调用。只在前台或系统绑定服务回调里调，避开后台启动 FGS 限制。 */
    fun resumeIfNeeded(c: Context) {
        if (!SceneStore.isActive(c)) return
        if (SceneStore.serviceRunning) return
        // v45 时序保护：守护把 App 拉起时，HomeRoot 的 LaunchedEffect 会立刻调这里。
        // 若崩溃残留的心跳已经超过 45s，说明这次不是「该续画」而是「该自救」，
        // 别把半死的记录拉起来重新写心跳 —— 否则 1.2s 后的启动自检会误判为
        // 「曲线仍在记录」而跳过解除，用户就一直被禁控锁着。
        if (System.currentTimeMillis() - SceneStore.lastBeat(c) > 45_000L) {
            SceneStore.appendLog(c, "⚠ 自动恢复跳过：采样心跳已超时，判定为上次异常退出的残留，交给启动自检解除禁控")
            return
        }
        val i = Intent(c, CurveService::class.java).setAction(CurveService.ACTION_START)
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
            true
        }.getOrDefault(false)
        SceneStore.appendLog(c, if (ok) "✓ 自动恢复：主进程被拉起，曲线采样已续上（读落盘 session）"
        else "✗ 自动恢复失败：系统拒绝了后台启动前台服务，请手动打开一次 App")
        if (!ok) runCatching { SceneStore.persist(c) }
    }
}
