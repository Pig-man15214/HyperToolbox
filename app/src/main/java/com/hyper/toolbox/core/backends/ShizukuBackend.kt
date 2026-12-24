package com.hyper.toolbox.core.backends

import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.ExecResult
import com.hyper.toolbox.core.ShizukuHolder

object ShizukuBackend : ShellLikeBackend() {
    override val kind: Backend = Backend.SHIZUKU
    override fun available(): Boolean = ShizukuHolder.available()
    override fun start(cmd: String): Process = ShizukuHolder.newProcess(cmd)

    /**
     * 【v11】必须覆写。
     * 基类 runCommand 用的是 java.lang.Process 的新版默认方法（waitFor(long,unit) 等），
     * 而 ShizukuRemoteProcess 是拿旧 android.jar 编的、没覆写那些方法 → 会瞬间抛异常、
     * 进程刚启动就被 destroyForcibly 杀掉 → 表现为「有权限但命令根本没执行、无输出」。
     * 这里改走 ShizukuHolder.exec()，全程只用 ShizukuRemoteProcess 自己的方法。
     */
    override fun runCommand(
        cmd: String, timeoutSec: Long, detach: Boolean, echoCommand: Boolean
    ): ExecResult {
        val r = ShizukuHolder.exec(cmd, timeoutSec, detach)

        if (r.fatal != null) {
            return ExecResult(false,
                "✗ Shizuku 进程创建失败\n\n${r.fatal}\n\n=== 诊断 ===\n${r.diag}", kind)
        }

        val body = r.output.ifBlank { "(命令没有任何 stdout / stderr 输出)" }
        // v35：echoCommand=false 时只给真实 stdout，不带命令回显与诊断段，
        // 供文件管理器做结构化解析；终端页默认仍保留完整回显方便排查。
        val head = if (echoCommand)
            "=== 命令 ===\n$cmd\n\n=== 输出 ===\n$body\n\n" +
                "=== Shizuku 诊断（异常不再吞）===\n${r.diag}\n\n"
        else body + "\n"
        val diag = if (echoCommand) "=== Shizuku 诊断（异常不再吞）===\n${r.diag}" else ""

        if (detach) {
            return ExecResult(true, head + diag, kind, "后台执行，不等待退出")
        }
        if (r.timedOut) {
            return ExecResult(false,
                head + "=== ⏱ 超时（${timeoutSec}s 未退出）===\n" +
                    "命令可能已经生效，不是权限问题。\n\n" + diag,
                kind, "命令超时（$timeoutSec 秒未退出），可能已生效")
        }

        val ok = r.exitCode == 0
        return ExecResult(
            ok,
            head + "=== 结果 ===\n退出码 ${r.exitCode ?: "未知"}" +
                (if (!ok) "（非 0 / 异常，请看输出与诊断）" else "") + "\n\n" + diag,
            kind,
            if (ok) "" else "命令退出码 ${r.exitCode}"
        )
    }
}
