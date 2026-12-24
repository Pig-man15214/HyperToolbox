package com.hyper.toolbox.core

import com.hyper.toolbox.core.backends.AccessibilityBackend
import com.hyper.toolbox.core.backends.AdminBackend
import com.hyper.toolbox.core.backends.DhizukuBackend
import com.hyper.toolbox.core.backends.NotifBackend
import com.hyper.toolbox.core.backends.RootBackend
import com.hyper.toolbox.core.backends.SdkBackend
import com.hyper.toolbox.core.backends.SettingsBackend
import com.hyper.toolbox.core.backends.ShizukuBackend
import com.hyper.toolbox.core.backends.SelfOwnerBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface BackendHandler {
    val kind: Backend
    fun available(): Boolean

    /** 后端能否处理这条能力，决定降级链的走向 */
    fun canHandle(cap: Capability): Boolean = when (kind) {
        Backend.SDK -> cap.sdkAction != null
        Backend.SETTINGS -> cap.secureKey != null
        Backend.ACCESSIBILITY -> cap.sdkAction?.startsWith("a11y.") == true
        Backend.NOTIF -> cap.sdkAction?.startsWith("notif.") == true
        Backend.ADMIN -> cap.sdkAction?.startsWith("admin.") == true
        Backend.DHIZUKU, Backend.DO -> cap.sdkAction?.startsWith("dpm.") == true
        Backend.SHIZUKU, Backend.ROOT -> cap.command != null
    }

    suspend fun execute(cap: Capability, args: Map<String, String>): ExecResult
}

object Engine {

    private val handlers: List<BackendHandler> = listOf(
        SdkBackend,          // 能用公开 API 就绝不用高权限
        SettingsBackend,
        AccessibilityBackend,
        NotifBackend,
        AdminBackend,
        DhizukuBackend,
        SelfOwnerBackend,   // v26：本应用自己的 DO/PO，与 Dhizuku 共享身份分开
        ShizukuBackend,
        RootBackend
    )

    /** 最近一次探测结果，供同步读取；真正的探测只发生在 computeStatus() */
    @Volatile
    private var snapshot: Map<Backend, Boolean> = emptyMap()

    @Volatile
    private var cachedCount = 0

    /** IO 线程调用：每个后端恰好探测一次 */
    fun computeStatus(): Map<Backend, Boolean> =
        handlers.associate { it.kind to runCatching { it.available() }.getOrDefault(false) }
            .also { snapshot = it }

    /**
     * 强制模式下「这个后端到底能不能跑这条能力」。
     * 比 canHandle 更严一点：SDK 只认它真正分发的 sdk./intent. 前缀，
     * 免得强制 SDK 时把 dpm./a11y. 之类的动作误判成可跑。
     * shell 类放宽到「有命令模板就能跑」，这样强制 Shizuku 才真的覆盖大部分能力。
     */
    private fun canHandleForced(h: BackendHandler, cap: Capability): Boolean = when (h.kind) {
        Backend.SDK -> cap.sdkAction?.let {
            it.startsWith("sdk.") || it.startsWith("intent.") || it.startsWith("vpn.")
        } == true
        Backend.SETTINGS -> cap.secureKey != null
        Backend.ACCESSIBILITY -> cap.sdkAction?.startsWith("a11y.") == true
        Backend.NOTIF -> cap.sdkAction?.startsWith("notif.") == true
        Backend.ADMIN -> cap.sdkAction?.startsWith("admin.") == true
        Backend.DHIZUKU, Backend.DO -> cap.sdkAction?.startsWith("dpm.") == true
        Backend.SHIZUKU, Backend.ROOT -> cap.command != null
    }

    /**
     * 【v26】这条能力真正能选的后端，供执行弹窗的「执行方式」下拉过滤。
     * 用 canHandleForced 判定，免得选了没有执行素材的层再报错。
     */
    fun eligibleBackends(cap: Capability): List<Backend> =
        handlers.filter { canHandleForced(it, cap) }.map { it.kind }

    /** 用现成的布尔表算，绝不再逐个 available() */
    fun computeAvailableCount(s: Map<Backend, Boolean>, forced: Backend? = BackendPolicy.current()): Int =
        CapabilityRegistry.all.count { cap ->
            if (forced == null) {
                cap.backends.any { b ->
                    s[b] == true && handlers.firstOrNull { it.kind == b }?.canHandle(cap) == true
                }
            } else {
                val h = handlers.firstOrNull { it.kind == forced } ?: return@count false
                s[forced] == true && canHandleForced(h, cap)
            }
        }.also { cachedCount = it }

    /**
     * 【v50】诊断：列出当前身份组合下跑不了的能力 + 具体原因。
     * 只读快照布尔表，零 IPC，可在组合里同步调用（StatusCenter 的慢是 available() 的 IPC，不是这里）。
     * 首页「616 条里只能执行 615 条，哪条不行」点开自查，不用再靠猜。
     */
    fun computeUnavailable(
        s: Map<Backend, Boolean>, forced: Backend? = BackendPolicy.current()
    ): List<Pair<Capability, String>> {
        val hf = forced?.let { f -> handlers.firstOrNull { it.kind == f } }
        return CapabilityRegistry.all.mapNotNull { cap ->
            val ok = if (forced == null) {
                cap.backends.any { b ->
                    s[b] == true && handlers.firstOrNull { it.kind == b }?.canHandle(cap) == true
                }
            } else {
                hf != null && s[forced] == true && canHandleForced(hf, cap)
            }
            if (ok) return@mapNotNull null
            val reason = if (forced != null) {
                val label = bTag(forced)
                if (s[forced] != true) "当前强制「$label」，而该身份未激活"
                else "当前强制「$label」，但这条能力没有该后端所需的执行素材"
            } else {
                val need = cap.backends.joinToString(" / ") { bTag(it) }
                val down = cap.backends.filter { s[it] != true }
                    .joinToString(" / ") { bTag(it) }
                if (down.isNotEmpty()) "声明的后端：$need；其中未激活：$down"
                else "声明的后端 $need 虽已激活，但都没有这条的执行素材（请检查能力定义）"
            }
            cap to reason
        }
    }

    /** 诊断文案用的中文短名。不用 BackendPolicy.shortLabel，避免触发它的 StateFlow 类初始化 */
    private fun bTag(b: Backend?): String = when (b) {
        null -> "自动"
        Backend.SDK -> "SDK"
        Backend.SETTINGS -> "SETTINGS"
        Backend.ACCESSIBILITY -> "无障碍"
        Backend.NOTIF -> "通知使用权"
        Backend.ADMIN -> "设备管理员"
        Backend.DO -> "设备所有者"
        Backend.DHIZUKU -> "Dhizuku"
        Backend.SHIZUKU -> "Shizuku"
        Backend.ROOT -> "Root"
    }

    /** 同步读取缓存（O(1)，不做 IPC）。UI 请用 StatusCenter.state */
    fun status(): Map<Backend, Boolean> = snapshot
    fun availableCount(): Int = cachedCount

    fun bestIdentity(): Identity? {
        val s = snapshot
        return listOf(
            Identity.ROOT to Backend.ROOT,
            Identity.SHIZUKU to Backend.SHIZUKU,
            Identity.DHIZUKU to Backend.DHIZUKU,
            Identity.ADMIN to Backend.ADMIN,
            Identity.NOTIF to Backend.NOTIF,
            Identity.ACCESSIBILITY to Backend.ACCESSIBILITY,
            Identity.SETTINGS to Backend.SETTINGS,
            Identity.SDK to Backend.SDK
        ).firstOrNull { s[it.second] == true }?.first
    }

    /** 读缓存布尔表；尚未探测过时才做一次实时判断 */
    private fun isUp(h: BackendHandler): Boolean {
        val s = snapshot
        return if (s.isEmpty()) runCatching { h.available() }.getOrDefault(false)
        else s[h.kind] == true
    }

    private fun bLabel(b: Backend?) = BackendPolicy.shortLabel(b)

    /**
     * 【v12】自动模式：按能力声明的低权限→高权限顺序，**逐个尝试，失败就升级到下一级**，
     * 直到成功或全部失败。之前是「取第一个可用的，失败直接返回」——
     * 三个动画速度那条就是这么撞死在 SETTINGS 上的：明明 Shizuku 能写 Global 表，
     * 却因为 SETTINGS 被判可用而不再往下试。
     *
     * 强制模式：只走主界面指定的那一个后端，不升级也不降级，失败如实报错。
     */
    suspend fun run(cap: Capability, rawArgs: Map<String, String>): ExecResult =
        withContext(Dispatchers.IO) {
            var args = cap.params.associate { it.key to it.default } + rawArgs

            // 【v26】优先级：每条能力的覆盖 > 首页全局策略 > 自动升级链
            val override = CapBackendPrefs.get(cap.id)
            val forced: Backend? = when {
                override == CapBackendPrefs.AUTO -> null
                override == CapBackendPrefs.INSULAR -> {
                    // 炼妖壶/Insular：走 shell，但自动把命令指向工作资料用户
                    args = args + ("user" to (args["user"].orEmpty().ifBlank { "auto" }))
                    Backend.SHIZUKU
                }
                override == CapBackendPrefs.GLOBAL -> BackendPolicy.current()
                else -> runCatching { Backend.valueOf(override) }.getOrNull()
                    ?: return@withContext fail(cap, args, "这条能力存了未知的执行方式：$override，请在执行弹窗里重选。")
            }
            val modeText = when (override) {
                CapBackendPrefs.GLOBAL -> "跟随全局"
                else -> CapBackendPrefs.label(override)
            }

            val candidates: List<BackendHandler>
            if (forced != null) {
                val h = handlers.firstOrNull { it.kind == forced }
                    ?: return@withContext fail(cap, args, "未知的强制后端：$forced")
                if (!canHandleForced(h, cap)) {
                    return@withContext fail(
                        cap, args,
                        "当前强制后端「${bLabel(forced)}」无法执行「${cap.title}」\n" +
                            "原因：这条能力没有该后端需要的执行素材" +
                            when (forced) {
                                Backend.SHIZUKU, Backend.ROOT -> "（shell 命令模板）"
                                Backend.SETTINGS -> "（settings key）"
                                else -> "（对应 sdkAction）"
                            } + "。\n请回首页把策略改回「自动选择」。"
                    )
                }
                if (!isUp(h)) {
                    return@withContext fail(
                        cap, args,
                        "强制后端「${bLabel(forced)}」当前未激活 / 未授权。\n" +
                            "强制模式不降级，请到「激活引导」开启该身份，或回首页改回自动。"
                    )
                }
                candidates = listOf(h)
            } else {
                candidates = cap.backends
                    .mapNotNull { b -> handlers.firstOrNull { it.kind == b } }
                    .filter { h -> h.canHandle(cap) && isUp(h) }
                if (candidates.isEmpty()) {
                    return@withContext fail(cap, args,
                        "当前没有任何可用身份可以执行「${cap.title}」。\n" +
                            "最低需要：${cap.minIdentity.label}\n${cap.minIdentity.hint}\n" +
                            "请到「激活引导」页开启对应身份后重试。")
                }
            }

            val attempts = mutableListOf<Pair<Backend, ExecResult>>()
            var winner: Pair<Backend, ExecResult>? = null
            for (h in candidates) {
                val r = try {
                    h.execute(cap, args)
                } catch (t: Throwable) {
                    ExecResult(false, t.stackTraceToString().take(2000), h.kind)
                }
                attempts += h.kind to r
                if (r.ok) {
                    winner = h.kind to r
                    break
                }
            }

            val trace = buildString {
                appendLine("=== 后端尝试记录（${attempts.size} 次，执行方式：$modeText / ${if (forced == null) "自动升级" else "强制 ${bLabel(forced)}"}）===")
                attempts.forEachIndexed { i, (b, r) ->
                    appendLine("${i + 1}. [${bLabel(b)}] ${if (r.ok) "✓ 成功" else "✗ 失败"}")
                    if (!r.ok) {
                        r.output.lineSequence().take(6).forEach { line -> appendLine("     $line") }
                        if (r.output.lineSequence().count() > 6) appendLine("     …（完整输出见下）")
                    }
                }
            }

            val w = winner
            val result = if (w != null) {
                val chain = attempts.joinToString(" → ") { (b, r) ->
                    "${bLabel(b)}${if (r.ok) "✓" else "✗"}"
                }
                val header = if (attempts.size > 1)
                    "自动升级：$chain\n（前 ${attempts.size - 1} 级失败，已由 ${bLabel(w.first)} 完成）\n\n"
                else "由 ${bLabel(w.first)} 执行\n\n"
                val failedDetail = attempts.filter { !it.second.ok }.joinToString("\n\n") { (b, r) ->
                    "--- [${bLabel(b)}] 失败输出 ---\n${r.output.take(1200)}"
                }
                val modeNote = ToolboxV26.modeNote(override)
                w.second.copy(
                    output = (if (modeNote.isBlank()) "" else modeNote + "\n") +
                        header + w.second.output +
                        (if (failedDetail.isBlank()) "" else "\n\n$failedDetail") + "\n\n" + trace,
                    note = cap.note
                )
            } else {
                val all = attempts.joinToString("\n\n") { (b, r) ->
                    "=== [${bLabel(b)}] ===\n${r.output.take(2000)}"
                }
                val modeNote = ToolboxV26.modeNote(override)
                ExecResult(
                    false,
                    (if (modeNote.isBlank()) "" else modeNote + "\n") +
                        (if (forced != null) "强制后端「${bLabel(forced)}」执行失败（不降级）。\n\n"
                         else "所有 ${attempts.size} 个可用后端都失败了。\n\n") +
                        all + "\n\n" + trace,
                    attempts.lastOrNull()?.first,
                    cap.note
                )
            }
            ResultLogger.log(cap, args, result)
            result
        }

    private fun fail(cap: Capability, args: Map<String, String>, msg: String): ExecResult {
        val r = ExecResult(false, msg, null, cap.note)
        ResultLogger.log(cap, args, r)
        return r
    }

    /**
     * 终端页：直接把一行命令交给指定后端。
     * 终端有自己的 Shizuku / Root 显式按钮，属于「本页临时强制」，
     * 不受首页全局策略覆盖，避免两个选择器互相打架。
     */
    suspend fun raw(
        cmd: String,
        backend: Backend,
        timeoutSec: Long = 20,
        detach: Boolean = false,
        /** false = 输出只含真实 stdout/stderr，不带「=== 命令 ===」回显（结构化解析用） */
        echoCommand: Boolean = true
    ): ExecResult = withContext(Dispatchers.IO) {
        val h = handlers.firstOrNull { it.kind == backend }
            ?: return@withContext ExecResult(false, "未知后端", null)
        if (!isUp(h)) {
            return@withContext ExecResult(
                false,
                "${backend.name} 当前不可用（状态来自上次刷新，可在首页/激活页点刷新）",
                backend
            )
        }
        val shell = h as? com.hyper.toolbox.core.backends.ShellLikeBackend
            ?: return@withContext ExecResult(false, "该后端不支持自由命令", backend)
        try {
            shell.runCommand(cmd, timeoutSec, detach, echoCommand)
        } catch (t: Throwable) {
            ExecResult(false, t.stackTraceToString().take(2000), backend)
        }
    }
}
