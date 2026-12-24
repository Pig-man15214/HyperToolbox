package com.hyper.toolbox.core.backends

import com.hyper.toolbox.core.Backend
import java.io.File

object RootBackend : ShellLikeBackend() {
    override val kind: Backend = Backend.ROOT

    private var cached = false
    private var cachedAt = 0L

    override fun available(): Boolean {
        val now = System.currentTimeMillis()
        if (now - cachedAt < 10_000) return cached
        cachedAt = now
        cached = try {
            val hasSu = listOf(
                "/system/bin/su", "/system/xbin/su", "/sbin/su",
                "/su/bin/su", "/magisk/.core/bin/su", "/data/adb/ksu/bin/su"
            ).any { File(it).exists() }
            if (!hasSu) false else {
                val r = ShellProcess.collect(
                    Runtime.getRuntime().exec(arrayOf("su", "-c", "id -u")), 5
                )
                r.code == 0 && r.output.trim() == "0"
            }
        } catch (t: Throwable) {
            false
        }
        return cached
    }

    override fun start(cmd: String): Process =
        Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
}
