package com.hyper.toolbox.core

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.InflaterInputStream

/**
 * v40：应用备份 —— 图 89 那条通道做实，半残占位全部去掉。
 *
 * 查证后的准确结论（不装万能）：
 *  - 设备端对应的是 **`/system/bin/bu`**（adb backup 的本地实现，走 BackupManagerService）。
 *    它只接受 shell(2000)/root uid，所以 **Shizuku 能直接调，不需要 root**，
 *    语法 `bu backup -f FILE -apk -obb -noshared PKG`。这就是图里说的「系统备份服务」通道。
 *  - **vivo 互传跨厂商那条做不进来**：它是 `/system/priv-app` 平台签名应用，在 OPPO/小米上
 *    由「对方系统」的 `com.mov.action.backupmanager.impl` 读数据再经私有协议交给它。
 *    单机第三方既没有平台签名、也没有「对方系统」可替它读，调不动 —— 不再留跳界面的假入口。
 *  - ⚠ Android 12+ 起 targetSdk≥31 的应用数据被排除在 adb backup 外（除非 debuggable），
 *    `allowBackup=false` 也拒；现代生产应用常只得到 1KB 空壳。
 *    **v40 关键**：预检 + 回读判定，空壳/失败 `exit 2` → v12 自动升级链切到 Root
 *    跑 `rootDataScript`（CE+DE 完整打包），一条能力把图里的两条路串起来，不装成功。
 *
 * 参考：Android 12 行为变更 adb-backup-restrictions；`bu -h` 参数；
 * .ab 格式 = `ANDROID BACKUP` 头 4 行 + DEFLATE TAR（可选用 abe.jar 在 PC 上解）。
 */
object BackupTools {

    private const val D = "$"
    const val DIR = "/sdcard/Download/HyperToolbox/backup"

    private fun stamp() = "backup-${D}(date +%Y%m%d-%H%M%S)"

    /**
     * ① 免 root 系统通道：`bu backup`（BackupManagerService）。
     * 先做可备份性预检，明确拿不到就 exit 2 → v12 自动升级链切 Root 跑 CE+DE 打包；
     * 生成后检查 magic + 大小，1KB 空壳同样 exit 2，绝不装成功。
     */
    fun buBackupScript(
        pkg: String, all: Boolean = false, includeShared: Boolean = false, waitSec: Int = 180
    ): String {
        val p = q(pkg)
        val target = if (all) "-all -nosystem" else p
        val shared = if (includeShared) "-shared" else "-noshared"
        val name = if (all) "all-${D}(date +%Y%m%d-%H%M%S).ab" else "${pkg}-${D}(date +%Y%m%d-%H%M%S).ab"
        val w = waitSec.coerceIn(30, 600)
        return buildString {
            appendLine("echo '=== ① 免 root 系统备份通道（BackupManagerService / bu）==='")
            appendLine("echo \"身份：uid=${D}(id -u)（bu 只接受 shell 2000 / root，Shizuku 正好满足）\"")
            appendLine("command -v bu >/dev/null 2>&1 || { echo '✗ 本机没有 /system/bin/bu（ROM 精简了备份框架）→ 自动升级 Root'; exit 2; }")
            if (!all) {
                appendLine("echo '--- 目标应用可备份性预检 ---'")
                appendLine("info=${D}(dumpsys package $p 2>/dev/null)")
                appendLine("echo \"${D}info\" | grep -iE 'targetSdk=|versionName=|flags=' | head -6")
                appendLine("fl=${D}(echo \"${D}info\" | grep -m1 -i 'flags=' || echo '')")
                appendLine("tsdk=${D}(echo \"${D}info\" | grep -oE 'targetSdk=[0-9]+' | head -1 | cut -d= -f2)")
                appendLine("sysSdk=${D}(getprop ro.build.version.sdk)")
                appendLine("echo \"判定：targetSdk=${D}tsdk  系统SDK=${D}sysSdk  flags=${D}fl\"")
                // 只在 flags 行真实存在、且明确不含 ALLOW_BACKUP 时才快速判死，避免误杀
                appendLine("if [ -n \"${D}fl\" ] && ! echo \"${D}fl\" | grep -qi 'ALLOW_BACKUP'; then")
                appendLine("  echo '✗ 目标未声明 allowBackup=true，系统备份通道拿不到数据 → 自动升级 Root'; exit 2; fi")
                appendLine("if [ \"${D}sysSdk\" -ge 31 ] && [ \"${D}tsdk\" -ge 31 ] 2>/dev/null && ! echo \"${D}fl\" | grep -qi 'DEBUGGABLE'; then")
                appendLine("  echo '⚠ Android 12+ / targetSdk≥31 且非 debuggable：数据大概率被排除，仍试一次（空壳会自动升级）。'; fi")
            }
            appendLine("mkdir -p $DIR || { echo '✗ 建不了备份目录 → 自动升级 Root'; exit 2; }")
            appendLine("OUT=$DIR/$name")
            appendLine("echo \"输出：${D}OUT\"")
            appendLine("echo '⚠ 设备会弹出系统「备份我的数据」确认框，请手动点确认；脚本最多等 $w 秒。'")
            appendLine("if timeout $w bu backup -f \"${D}OUT\" -apk -obb $shared $target 2>&1; then :; else")
            appendLine("  echo '✗ bu backup 失败 / 超时 / 被取消（没点确认框？）→ 自动升级 Root'; ls -l \"${D}OUT\" 2>&1; exit 2; fi")
            appendLine("if [ ! -f \"${D}OUT\" ]; then echo '✗ 没生成文件 → 自动升级 Root'; exit 2; fi")
            appendLine("sz=${D}(stat -c '%s' \"${D}OUT\" 2>/dev/null || echo 0)")
            appendLine("magic=${D}(head -c 14 \"${D}OUT\" 2>/dev/null)")
            appendLine("echo '--- 备份头（4 行）---'; head -4 \"${D}OUT\" 2>/dev/null | cat -v")
            appendLine("echo \"大小：${D}sz bytes  magic：${D}magic\"")
            appendLine("if [ \"${D}magic\" != 'ANDROID BACKUP' ]; then echo '✗ 文件头不是 ANDROID BACKUP，备份无效 → 自动升级 Root'; exit 2; fi")
            appendLine("if [ \"${D}sz\" -lt 2048 ]; then")
            appendLine("  echo '✗ 只有空壳（<2KB）：目标应用数据被系统排除（targetSdk≥31 / allowBackup=false / 无 transport）。'")
            appendLine("  echo '  这不是权限不足，Root 身份跑 bu 也不会更多；→ 自动升级 Root 改走 CE+DE 完整打包。'")
            appendLine("  exit 2; fi")
            appendLine("echo '✓ 系统备份通道成功，文件已生成且不是空壳'")
            appendLine("echo '--- 校验和 ---'; sha256sum \"${D}OUT\" 2>&1")
            appendLine("echo '--- 目录 ---'; ls -lh $DIR 2>&1 | head -20")
        }.trimEnd()
    }

    fun buRestoreScript(file: String): String {
        val f = q(file)
        return buildString {
            appendLine("echo '=== bu restore（系统备份还原）==='; echo '文件：$file'")
            appendLine("command -v bu >/dev/null 2>&1 || { echo '✗ 本机没有 bu'; exit 2; }")
            appendLine("[ -f $f ] || { echo '✗ 文件不存在'; exit 2; }")
            appendLine("head -c 14 $f | grep -q 'ANDROID BACKUP' || { echo '✗ 不是 .ab 备份文件'; exit 2; }")
            appendLine("echo '⚠ 会弹系统「还原我的数据」确认框；还原会覆盖目标应用现有数据。'")
            appendLine("if timeout 600 bu restore $f 2>&1; then echo '✓ 系统还原流程已完成'; ")
            appendLine("else echo '✗ 还原失败 / 被取消 / 加密备份需要密码'; exit 2; fi")
        }.trimEnd()
    }

    /** ② 自动升级后的 Root 完整备份：CE + DE + 外部私有数据 + APK + SHA256SUMS */
    fun rootDataScript(pkg: String): String {
        val p = q(pkg)
        val out = "$DIR/${pkg}-full-${D}(date +%Y%m%d-%H%M%S)"
        return buildString {
            appendLine("echo '=== ② 自动升级：Root 完整备份（APK + CE + DE + 外部数据）==='")
            appendLine("echo '（上一步免 root 系统备份通道拿不到数据，已按 v12 链升级到 Root）'; echo '包名：$pkg'")
            appendLine("su -c 'id -u' 2>/dev/null | grep -q '^0$' || { echo '✗ 没拿到 root uid 0'; exit 2; }")
            appendLine("mkdir -p $DIR || { echo '✗ 建不了备份目录'; exit 2; }")
            appendLine("OUT=$out; mkdir -p \"${D}OUT\"")
            appendLine("echo \"目录：${D}OUT\"")
            appendLine("pm path $p 2>/dev/null | sed 's/^package://' | while read -r apk; do")
            appendLine("  cp \"${D}apk\" \"${D}OUT/\" 2>&1 && echo \"  APK: ${D}apk\"")
            appendLine("done")
            appendLine("for pair in 'ce:/data/user/0/$p' 'de:/data/user_de/0/$p' 'ext:/sdcard/Android/data/$p' 'obb:/sdcard/Android/obb/$p'; do")
            appendLine("  tag=${D}{pair%%:*}; d=${D}{pair#*:}")
            appendLine("  if [ -d \"${D}d\" ]; then")
            appendLine("    if su -c \"tar -czf - '${D}d' 2>/dev/null\" > \"${D}OUT/${D}{tag}.tar.gz\" 2>/dev/null; then")
            appendLine("      echo \"  ✓ ${D}{tag}: ${D}d  (${D}(du -h \"${D}OUT/${D}{tag}.tar.gz\" | cut -f1))\"")
            appendLine("    else echo \"  ✗ ${D}{tag} 打包失败\"; fi")
            appendLine("  else echo \"  — ${D}{tag}: 不存在 / 当前身份不可见\"; fi")
            appendLine("done")
            appendLine("cd \"${D}OUT\" && sha256sum * 2>/dev/null > SHA256SUMS.txt")
            appendLine("echo '--- 产物 ---'; ls -lh \"${D}OUT\" 2>&1")
            appendLine("echo '--- SHA256SUMS ---'; cat \"${D}OUT/SHA256SUMS.txt\" 2>&1")
            appendLine("if [ ! -s \"${D}OUT/ce.tar.gz\" ] && [ ! -s \"${D}OUT/de.tar.gz\" ]; then")
            appendLine("  echo '✗ CE 和 DE 都没拿到，备份不完整（可能应用未安装 / 用户不是 0）'; exit 2; fi")
            appendLine("echo '✓ 完整备份完成'")
            appendLine("echo '⚠ 内含账号、数据库、令牌与密钥材料，别外传；恢复必须同机同签名，跨版本可能让应用崩溃。'")
        }.trimEnd()
    }

    fun rootRestoreScript(pkg: String, dir: String): String {
        val p = q(pkg); val d = q(dir)
        return buildString {
            appendLine("echo '=== root 恢复应用数据（危险）==='; echo '包名：$pkg'; echo '目录：$dir'")
            appendLine("su -c 'id -u' 2>/dev/null | grep -q '^0$' || { echo '✗ 没拿到 root'; exit 2; }")
            appendLine("[ -d $d ] || { echo '✗ 备份目录不存在'; exit 2; }")
            appendLine("[ -f $d/ce.tar.gz ] || [ -f $d/de.tar.gz ] || { echo '✗ 没有 CE/DE 归档'; exit 2; }")
            appendLine("echo '⚠ 会先强停应用，再覆盖 /data/user/0 与 /data/user_de/0。'")
            appendLine("am force-stop $p 2>&1")
            appendLine("for pair in 'ce:/data/user/0' 'de:/data/user_de/0' 'ext:/sdcard/Android/data' 'obb:/sdcard/Android/obb'; do")
            appendLine("  tag=${D}{pair%%:*}; base=${D}{pair#*:}")
            appendLine("  if [ -f $d/${D}{tag}.tar.gz ]; then")
            appendLine("    su -c \"tar -xzf '$d/${D}{tag}.tar.gz' -C / 2>&1\" || echo \"  ✗ ${D}{tag} 解压失败\"")
            appendLine("    su -c \"chown -R ${D}(stat -c '%u:%g' ${D}base/$p 2>/dev/null || echo '10000:10000') ${D}base/$p\" 2>/dev/null || true")
            appendLine("    echo \"  ✓ ${D}{tag}: ${D}base/$p\"")
            appendLine("  fi")
            appendLine("done")
            appendLine("echo '--- 回读 ---'; ls -ld /data/user/0/$p /data/user_de/0/$p 2>&1")
            appendLine("echo '✓ 恢复流程结束；建议重启一次再打开应用。'")
            appendLine("echo '⚠ 若应用是 targetSdk≥31 且用了 keystore / 设备绑定密钥，登录态仍可能失效。'")
        }.trimEnd()
    }

    fun listScript(): String =
        "echo '=== 已有备份 ==='; echo '目录：$DIR'; mkdir -p $DIR 2>/dev/null; " +
            "ls -lh $DIR 2>&1 | head -40; echo '--- 各目录 ---'; " +
            "find $DIR -maxdepth 2 -type f \\( -name '*.ab' -o -name '*.tar.gz' -o -name 'SHA256SUMS.txt' \\) 2>/dev/null | head -60"

    // ============================================================ .ab 解析（纯 Java，免 root） ============================================================

    data class AbHeader(val version: String, val compressed: Boolean, val encryption: String)

    private fun headerAndPos(f: File): Pair<AbHeader, Long>? = runCatching {
        RandomAccessFile(f, "r").use { raf ->
            val lines = mutableListOf<String>()
            val sb = StringBuilder()
            while (lines.size < 4) {
                val b = raf.read()
                if (b < 0) break
                if (b == 10) { lines.add(sb.toString()); sb.setLength(0) } else sb.append(b.toChar())
            }
            if (lines.size < 4 || lines[0].trim() != "ANDROID BACKUP") {
                null
            } else {
                AbHeader(lines[1].trim(), lines[2].trim() == "1", lines[3].trim()) to raf.filePointer
            }
        }
    }.getOrNull()

    private fun payload(f: File, h: AbHeader, pos: Long): InputStream? {
        val raw = FileInputStream(f)
        raw.skip(pos)
        return if (h.compressed) InflaterInputStream(raw) else raw
    }

    private fun tarEntries(s: InputStream, limit: Int = 400): List<Pair<String, Long>> {
        val out = ArrayList<Pair<String, Long>>()
        val head = ByteArray(512)
        var zeros = 0
        while (out.size < limit) {
            var n = 0
            while (n < 512) { val r = s.read(head, n, 512 - n); if (r < 0) return out; n += r }
            if (head.all { it == 0.toByte() }) { zeros++; if (zeros >= 2) return out } else zeros = 0
            val name = String(head, 0, 100, Charsets.UTF_8).trimEnd('\u0000', ' ').trim()
            if (name.isEmpty()) continue
            val sizeStr = String(head, 124, 12, Charsets.UTF_8).trim('\u0000', ' ').trim()
            val size = runCatching { java.lang.Long.parseLong(sizeStr, 8) }.getOrDefault(0L)
            out.add(name to size)
            val skip = ((size + 511) / 512) * 512
            var left = skip
            val buf = ByteArray(8192)
            while (left > 0) {
                val r = s.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (r < 0) return out
                left -= r
            }
        }
        return out
    }

    /** 读 .ab 头 + 列出 tar 条目（不落盘、不联网、不需要 root） */
    fun abInspect(path: String, list: Boolean = true): String {
        val f = File(path)
        if (!f.isFile) return "✗ 文件不存在：$path"
        val hp = headerAndPos(f) ?: return "✗ 不是有效的 .ab（文件头应为 ANDROID BACKUP）\n" +
            "前 64 字节：${runCatching { String(FileInputStream(f).readBytes().take(64).toByteArray(), Charsets.ISO_8859_1) }.getOrDefault("?")}"
        val (h, pos) = hp
        return buildString {
            appendLine("=== Android Backup (.ab) 解析 ===")
            appendLine("文件：${f.absolutePath}")
            appendLine("大小：${f.length()} bytes")
            appendLine("格式版本：${h.version}   压缩：${if (h.compressed) "DEFLATE" else "无"}   加密：${h.encryption}")
            appendLine("payload 起始偏移：$pos")
            if (h.encryption != "none") {
                appendLine("✗ 这是加密备份（${h.encryption}），需要密码 + PBKDF2/AES 才能解，本工具只解析文件头。")
                appendLine("  PC 上可用 Android Backup Extractor：`java -jar abe.jar unpack x.ab x.tar 密码`。")
                return@buildString
            }
            if (f.length() < 2048) {
                appendLine("⚠ 文件很小，很可能是 1KB 空壳：目标应用数据被系统排除（targetSdk≥31 / allowBackup=false）。")
            }
            if (list) {
                val entries = runCatching { payload(f, h, pos)?.use { tarEntries(it) } }.getOrNull()
                if (entries == null) {
                    appendLine("✗ payload 解压失败（文件损坏、或压缩标记与实际不符）。")
                } else {
                    appendLine("--- tar 条目（${entries.size} 条，最多 400）---")
                    entries.forEach { (n, sz) -> appendLine("  ${"%,d".format(sz).padStart(12)}  $n") }
                    if (entries.isEmpty()) appendLine("  （空 —— 这个 .ab 没有含任何应用数据）")
                    appendLine("提示：可用「从 .ab 导出指定文件」把某个条目另存到 Download；")
                    appendLine("PC 上完整解包：`java -jar abe.jar unpack x.ab x.tar`。")
                }
            }
        }.trimEnd()
    }

    /** 从 .ab 里导出一个 tar 条目到指定路径 */
    fun abExtract(path: String, entry: String, outPath: String): String {
        val f = File(path)
        val hp = headerAndPos(f) ?: return "✗ 不是有效的 .ab：$path"
        val (h, pos) = hp
        if (h.encryption != "none") return "✗ 加密备份需要密码，本工具不能解：${h.encryption}"
        val s = payload(f, h, pos) ?: return "✗ 打不开 payload"
        return runCatching {
            var result = "✗ 没找到条目：$entry"
            s.use { input ->
                val head = ByteArray(512)
                val buf = ByteArray(8192)
                loop@ while (true) {
                    var n = 0
                    while (n < 512) {
                        val r = input.read(head, n, 512 - n)
                        if (r < 0) break@loop
                        n += r
                    }
                    val name = String(head, 0, 100, Charsets.UTF_8).trimEnd('\u0000', ' ').trim()
                    val sz = runCatching {
                        java.lang.Long.parseLong(
                            String(head, 124, 12, Charsets.UTF_8).trim('\u0000', ' ').trim(), 8
                        )
                    }.getOrDefault(0L)
                    val skip = ((sz + 511) / 512) * 512
                    if (name == entry || name.removePrefix("./") == entry) {
                        val out = File(outPath)
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { fo ->
                            var left = sz
                            while (left > 0) {
                                val r = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                                if (r < 0) break
                                fo.write(buf, 0, r); left -= r
                            }
                        }
                        result = "✓ 已导出 $name（$sz bytes）→ ${out.absolutePath}"
                        break@loop
                    }
                    var left = skip
                    while (left > 0) {
                        val r = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (r < 0) break@loop
                        left -= r
                    }
                }
            }
            result
        }.getOrElse { "✗ 解析失败：${it.message}" }
    }
}
