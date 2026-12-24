package com.hyper.toolbox.core.backends

import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.BackendHandler
import com.hyper.toolbox.core.Capability
import com.hyper.toolbox.core.ExecResult
import com.hyper.toolbox.core.renderCommand

/** Shizuku(shell) 与 root 只差「以谁的身份启动进程」。 */
abstract class ShellLikeBackend : BackendHandler {

    abstract fun start(cmd: String): Process

    /** 能力库入口：命令模板渲染后执行 */
    override suspend fun execute(cap: Capability, args: Map<String, String>): ExecResult {
        // v40：自动升级到 Root 后，若能力提供了 rootCommand 就改跑它
        // （例：免 root 的 bu backup 只拿到空壳 → 升级成 CE+DE 完整打包），
        // 否则仍退回原命令，保持 v12 的「后端尝试记录」链路不变。
        val template = if (kind == Backend.ROOT) (cap.rootCommand ?: cap.command) else cap.command
        val cmd = template?.invoke(args)
            ?: return ExecResult(false, "这条能力没有 shell 命令模板", kind)
        val timeout = args["timeout"]?.toLongOrNull()?.coerceIn(1, 3600)
            ?: cap.defaultTimeoutSec.coerceIn(1, 3600)
        val base = runCommand(cmd, timeout, detach = false)
        // 结构化解析放在 execute 层，Shizuku 覆写 runCommand 的路径也能生效
        return cap.outputTransform?.let { t ->
            runCatching { base.copy(output = t(base.output)) }.getOrDefault(base)
        } ?: base
    }

    /**
     * 终端页直接调用；ShizukuBackend 会覆写它，走 ShizukuRemoteProcess 原生方法。
     * 命令原样交给 `sh -c`，**不会拼接 adb shell 前缀**。
     */
    open fun runCommand(
        cmd: String, timeoutSec: Long, detach: Boolean, echoCommand: Boolean = true
    ): ExecResult {
        val proc = try {
            start(cmd)
        } catch (t: Throwable) {
            return ExecResult(
                false,
                "启动进程失败：${t.javaClass.simpleName}: ${t.message}\n" +
                    t.stackTraceToString().take(1500),
                kind
            )
        }

        if (detach) {
            ShellProcess.drain(proc)
            return ExecResult(
                true,
                if (echoCommand)
                    "↗ 已在后台启动，不等待退出。\n\n=== 命令 ===\n$cmd\n\n" +
                        "命令原样交给 shell，没有拼接 adb shell 前缀。"
                else "↗ 已在后台启动，不等待退出。",
                kind,
                "后台执行，不等待退出"
            )
        }

        val r = ShellProcess.collect(proc, timeoutSec)
        val body = r.output.ifBlank { "(命令没有任何 stdout / stderr 输出)" }
        // v35：文件管理器这类「把输出结构化解析」的调用方传 echoCommand=false。
        // 否则命令回显里的 stat -c '...|...' 会被 parse 误当成一条文件记录。
        val head = if (echoCommand)
            "=== 命令 ===\n$cmd\n\n=== 输出 ===\n$body\n\n"
        else body + "\n\n"

        if (r.timedOut) {
            return ExecResult(
                false,
                head + "=== ⏱ 超时（${timeoutSec}s 未退出）===\n" +
                    "命令可能已经生效；启动类脚本建议勾「后台执行」或调大超时。\n" +
                    "这不是权限问题。",
                kind,
                "命令超时（$timeoutSec 秒未退出），可能已生效"
            )
        }

        val code = r.code
        val ok = code == 0
        return ExecResult(
            ok,
            head + "=== 结果 ===\n退出码 ${code ?: "未知"}" +
                (if (!ok) "（非 0 / 异常，请看上面的输出）" else ""),
            kind,
            if (ok) "" else "命令退出码 $code"
        )
    }
}
