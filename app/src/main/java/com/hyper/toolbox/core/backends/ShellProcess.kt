package com.hyper.toolbox.core.backends

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 统一收集 stdout / stderr，并给命令加超时。
 *
 * 【v11】不再调用 Process.waitFor(long, TimeUnit) / isAlive() / destroyForcibly()。
 * 这些是 Java 8 版 java.lang.Process 的默认实现，依赖 exitValue() 抛特定异常；
 * 对 ShizukuRemoteProcess（用旧 android.jar 编译）会立刻抛异常，导致进程刚启动就被杀。
 * 现在统一改成：无参 waitFor() 放独立线程 + CountDownLatch 看门狗 + destroy()。
 */
internal object ShellProcess {

    data class Outcome(
        val code: Int?,
        val output: String,
        val timedOut: Boolean
    )

    fun collect(proc: Process, timeoutSec: Long = 20): Outcome {
        val sb = StringBuilder()
        fun pump(stream: java.io.InputStream, prefix: String) = Thread {
            runCatching {
                stream.bufferedReader().forEachLine { line ->
                    synchronized(sb) { sb.append(prefix).appendLine(line) }
                }
            }.onFailure { t ->
                synchronized(sb) { sb.append(prefix).appendLine("[读取异常] ${t.javaClass.simpleName}: ${t.message}") }
            }
        }.apply { isDaemon = true; start() }

        val tOut = pump(proc.inputStream, "")
        val tErr = pump(proc.errorStream, "[stderr] ")

        var code: Int? = null
        var error: String? = null
        val latch = CountDownLatch(1)
        val waiter = Thread {
            try {
                code = proc.waitFor()          // 无参：真实阻塞等待，Shizuku 有覆写
            } catch (t: Throwable) {
                error = "waitFor 异常：${t.javaClass.simpleName}: ${t.message}"
            } finally {
                latch.countDown()
            }
        }.apply { isDaemon = true; start() }

        val finished = runCatching { latch.await(timeoutSec, TimeUnit.SECONDS) }.getOrDefault(false)
        if (!finished) runCatching { proc.destroy() }
        tOut.join(2000); tErr.join(2000)

        error?.let { synchronized(sb) { sb.appendLine(it) } }
        return Outcome(code, sb.toString().trim(), !finished)
    }

    /** 后台模式：不等待退出，只把两个管道排空 */
    fun drain(proc: Process) {
        listOf(proc.inputStream, proc.errorStream).forEach { s ->
            Thread {
                runCatching { s.bufferedReader().forEachLine { _ -> } }
            }.apply { isDaemon = true; start() }
        }
    }
}
