package com.hyper.toolbox.core

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess
import java.util.concurrent.TimeUnit

/**
 * Shizuku 只提供「shell 身份」这一件事：让本应用以 UID 2000 启动进程 / 调用系统服务。
 *
 * 【v11 关键修复】dev.rikka.shizuku:api:13.1.5 是用**旧版 android.jar** 编译的。
 * ShizukuRemoteProcess 继承 java.lang.Process，但只覆写了旧 API：
 *     getInputStream / getErrorStream / waitFor() / waitForTimeout(long,TimeUnit) / alive() / destroy()
 * 而 Android 15 的 java.lang.Process 是 Java 8 新版：
 *     waitFor(long,TimeUnit) / isAlive() / destroyForcibly()
 * 旧版那几个方法在新基类里只是「普通额外方法」，不是 @Override。
 *
 * 之前代码调 proc.waitFor(20, SECONDS) / proc.isAlive / proc.destroyForcibly()，
 * 全部落到**基类默认实现**。基类默认实现依赖 exitValue() 抛 IllegalThreadStateException，
 * 但 ShizukuRemoteProcess.exitValue() 是直接 binder 调远端、进程未结束时抛的是别的异常，
 * 于是 waitFor() 立刻异常 → 被 runCatching 吞成「超时」→ destroyForcibly() 把刚拉起的进程杀掉
 * → stdout/stderr 还没读就被关 → 输出为空、瞬间返回。连 `id` 都跑不完。
 *
 * 现在完全绕开 java.lang.Process 的新版默认方法，只用 ShizukuRemoteProcess 自己实现的方法，
 * 并且**任何异常都原样打到输出里**，绝不吞。
 */
object ShizukuHolder {

    data class Exec(
        val output: String,
        val finished: Boolean,
        val timedOut: Boolean,
        val exitCode: Int?,
        val diag: String,
        val fatal: String? = null
    )

    fun isRunning(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.getBinder() != null
    } catch (t: Throwable) {
        false
    }

    fun hasPermission(): Boolean = try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    fun available(): Boolean = isRunning() && hasPermission()

    fun requestPermission(requestCode: Int) {
        try {
            Shizuku.requestPermission(requestCode)
        } catch (t: Throwable) {
            // Shizuku 未启动：UI 层会给出激活引导
        }
    }

    /** 反射拿 Shizuku 13.x 里 private static 的 newProcess。签名已用 javap 核对过。 */
    @Throws(Exception::class)
    fun newProcess(cmd: String): ShizukuRemoteProcess {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        m.isAccessible = true
        return m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as ShizukuRemoteProcess
    }

    /**
     * 执行一条命令。全程只用 ShizukuRemoteProcess 自己的方法。
     * @param detach true=提交后立刻返回不等待（启动脚本用）
     */
    fun exec(cmd: String, timeoutSec: Long, detach: Boolean): Exec {
        val diag = StringBuilder()
        val sb = StringBuilder()

        fun pump(stream: java.io.InputStream?, prefix: String, name: String): Thread {
            val t = Thread {
                if (stream == null) {
                    synchronized(sb) { sb.append(prefix).appendLine("[$name 流为 null]") }
                    return@Thread
                }
                try {
                    stream.bufferedReader().forEachLine { line ->
                        synchronized(sb) { sb.append(prefix).appendLine(line) }
                    }
                } catch (t: Throwable) {
                    synchronized(sb) {
                        sb.append(prefix).appendLine("[$name 读取异常] ${t.javaClass.simpleName}: ${t.message}")
                    }
                    diag.appendLine("$name 读取异常：${t.javaClass.simpleName}: ${t.message}")
                }
            }
            t.isDaemon = true
            t.start()
            return t
        }

        val rp = try {
            diag.appendLine("Shizuku UID=${runCatching { Shizuku.getUid() }.getOrDefault(-1)} " +
                "version=${runCatching { Shizuku.getVersion() }.getOrDefault(-1)} " +
                "permission=${hasPermission()}")
            newProcess(cmd).also {
                diag.appendLine("newProcess 成功：${it.javaClass.name}")
            }
        } catch (t: Throwable) {
            val msg = "newProcess 失败：${t.javaClass.simpleName}: ${t.message}\n" +
                t.stackTraceToString().take(1800)
            diag.appendLine(msg)
            return Exec(msg, false, false, null, diag.toString(), msg)
        }

        val inStream = try {
            rp.inputStream.also { diag.appendLine("inputStream OK：${it.javaClass.name}") }
        } catch (t: Throwable) {
            diag.appendLine("inputStream 失败：${t.javaClass.simpleName}: ${t.message}")
            null
        }
        val errStream = try {
            rp.errorStream.also { diag.appendLine("errorStream OK：${it.javaClass.name}") }
        } catch (t: Throwable) {
            diag.appendLine("errorStream 失败：${t.javaClass.simpleName}: ${t.message}")
            null
        }
        val tOut = pump(inStream, "", "stdout")
        val tErr = pump(errStream, "[stderr] ", "stderr")

        if (detach) {
            diag.appendLine("后台模式：不等待退出，只排空管道")
            return Exec(
                "已在后台提交命令，不等待退出。\n\n=== 命令 ===\n$cmd\n\n" +
                    "=== 说明 ===\n命令原样交给 sh -c，没有拼接 adb shell 前缀。\n" +
                    "启动类脚本（up.sh / start.sh）请到 Shizuku 状态页核对结果。",
                false, false, null, diag.toString()
            )
        }

        // 用 ShizukuRemoteProcess 自己实现的 waitForTimeout（走 IRemoteProcess AIDL），
        // 而不是 java.lang.Process.waitFor(long, TimeUnit) 的基类默认实现。
        val finished = try {
            val m = rp.javaClass.getDeclaredMethod(
                "waitForTimeout",
                Long::class.javaPrimitiveType,
                TimeUnit::class.java
            )
            m.isAccessible = true
            (m.invoke(rp, timeoutSec, TimeUnit.SECONDS) as? Boolean ?: false)
                .also { diag.appendLine("waitForTimeout($timeoutSec s) = $it") }
        } catch (t: Throwable) {
            diag.appendLine("waitForTimeout 反射失败（${t.javaClass.simpleName}: ${t.message}），改用无参 waitFor() + 看门狗")
            // 兜底：无参 waitFor() 走远端阻塞，用 latch 做超时看门狗
            val latch = java.util.concurrent.CountDownLatch(1)
            val waiter = Thread {
                try { rp.waitFor(); latch.countDown() }
                catch (e: Throwable) { diag.appendLine("waitFor 异常：${e.javaClass.simpleName}: ${e.message}"); latch.countDown() }
            }.apply { isDaemon = true; start() }
            latch.await(timeoutSec, TimeUnit.SECONDS)
        }

        if (!finished) {
            diag.appendLine("未在 ${timeoutSec}s 内退出 → 调用 destroy()（Shizuku 原生）")
            try { rp.destroy() } catch (t: Throwable) {
                diag.appendLine("destroy 异常：${t.javaClass.simpleName}: ${t.message}")
            }
        }
        tOut.join(2500); tErr.join(2500)

        val code = if (finished) {
            try { rp.exitValue().also { diag.appendLine("exitValue = $it") } }
            catch (t: Throwable) { diag.appendLine("exitValue 异常：${t.javaClass.simpleName}: ${t.message}"); null }
        } else null

        val out = sb.toString().trim()
        return Exec(out, finished, !finished, code, diag.toString())
    }
}
