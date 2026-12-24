package com.hyper.toolbox.core

import android.os.Build
import android.os.Environment
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32

/**
 * v33 轻量文件管理器：脚本生成 + 输出解析；v35 补「应用自身」低权限档。
 *
 * 三档身份，按用户要求默认用最低的：
 *  - LOCAL：java.io.File + MANAGE_EXTERNAL_STORAGE，**不需要 shell**，只管 /sdcard 之类
 *  - SHIZUKU / ROOT：把 `stat / head / cp / mv / rm / du` 交给设备 shell，才能进
 *    `/data/user/0/<pkg>`（0700，MANAGE_EXTERNAL_STORAGE 也读不到）
 *
 * 为什么不用 `ls -la` 解析：各 ROM 的 ls 时间列有 2/3 段、ACL 的 `+`、SELinux 的 `.`，
 * 名字带空格就错位。改用 `stat -c '%F|%A|%U|%G|%s|%y|%n'`，格式固定且 %n 放最后，
 * split(limit=7) 后文件名里的空格/竖线都不会丢。toybox / busybox 都支持 -c。
 *
 * v35 关键修复：ShellLikeBackend 默认会在输出开头拼「=== 命令 ===\n<命令文本>」，
 * 而 listCmd 里那行 `stat -c '...|...|...' "$f" 2>/dev/null || echo "UNKNOWN|||||0||$f"`
 * 恰好含 7 个以上 `|` → 被 parse 当成合法条目，造出一个名叫
 * `null || echo "UNKNOWN|||||0||$f"`、权限 `%A`、属主 `%U:%G` 的假文件。
 * 现在两道保险：① 文件管理器调 Engine.raw(echoCommand=false) 不带回显；
 * ② listCmd 用 __FM_BLOCK_BEGIN__ / __FM_BLOCK_END__ 把数据段包起来，parse 只认块内行。
 */
object FileNav {
    /** 从应用详情页「在文件管理器打开」传进来的初始路径，读一次即清空 */
    @Volatile
    var pendingPath: String? = null
}

data class FileEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val isLink: Boolean,
    val kind: String,
    val perms: String,
    val owner: String,
    val group: String,
    val size: Long,
    val time: String,
    val raw: String
)

data class FileListing(
    val entries: List<FileEntry>,
    val total: Int,
    val truncated: Boolean,
    val errors: List<String>,
    /** v51：应用自身读不到（权限 / ROM 拒绝），调用方应自动升级到 Shizuku / Root */
    val denied: Boolean = false
)

/**
 * v36：权限九宫格用的位模型（参考 MT 管理器「权限」弹窗）。
 * owner/group/other 各 0~7；suid=4000、sgid=2000、sticky=1000。
 */
data class PermBits(
    val owner: Int = 6,
    val group: Int = 4,
    val other: Int = 4,
    val suid: Boolean = false,
    val sgid: Boolean = false,
    val sticky: Boolean = false
) {
    /** 3 位（无特殊位）或 4 位（含特殊位），如 644 / 4755 / 1777 */
    fun octal(): String {
        val special = (if (suid) 4 else 0) + (if (sgid) 2 else 0) + (if (sticky) 1 else 0)
        val base = "$owner$group$other"
        return if (special == 0) base else "$special$base"
    }

    /** 参考图里 `rw-r--r--` 那种 9 字符串；特殊位不替换成 s/t，单独在勾选框体现 */
    fun rwx(): String {
        fun tri(v: Int) = (if (v and 4 != 0) "r" else "-") +
            (if (v and 2 != 0) "w" else "-") +
            (if (v and 1 != 0) "x" else "-")
        return tri(owner) + tri(group) + tri(other)
    }

    fun symbolic(): String {
        fun tri(v: Int, execSpecial: Char, noExecSpecial: Char, hasSpecial: Boolean): String {
            val r = if (v and 4 != 0) 'r' else '-'
            val w = if (v and 2 != 0) 'w' else '-'
            val x = when {
                !hasSpecial -> if (v and 1 != 0) 'x' else '-'
                v and 1 != 0 -> execSpecial
                else -> noExecSpecial
            }
            return "$r$w$x"
        }
        return "-" + tri(owner, 's', 'S', suid) + tri(group, 's', 'S', sgid) +
            tri(other, 't', 'T', sticky)
    }

    companion object {
        /** 从 stat %A（`-rw-r--r--` / `drwxr-sr-x` / `drwxrwxrwt`）解析 */
        fun fromSymbol(p: String): PermBits {
            val s = if (p.length >= 10) p.takeLast(9) else p.padEnd(9, '-').takeLast(9)
            fun bits(a: Char, b: Char, c: Char): Int =
                (if (a == 'r') 4 else 0) + (if (b == 'w') 2 else 0) +
                    (if (c == 'x' || c == 's' || c == 't') 1 else 0)
            return PermBits(
                owner = bits(s[0], s[1], s[2]),
                group = bits(s[3], s[4], s[5]),
                other = bits(s[6], s[7], s[8]),
                suid = s[2] == 's' || s[2] == 'S',
                sgid = s[5] == 's' || s[5] == 'S',
                sticky = s[8] == 't' || s[8] == 'T'
            )
        }

        /** 从 3 位或 4 位八进制字符串解析；非法返回 null */
        fun fromOctal(text: String): PermBits? {
            val t = text.trim().filter { it.isDigit() }
            if (t.length !in 3..4 || t.any { it > '7' }) return null
            val (special, o, g, x) = if (t.length == 4)
                listOf(t[0].digitToInt(), t[1].digitToInt(), t[2].digitToInt(), t[3].digitToInt())
            else listOf(0, t[0].digitToInt(), t[1].digitToInt(), t[2].digitToInt())
            return PermBits(
                owner = o, group = g, other = x,
                suid = special and 4 != 0,
                sgid = special and 2 != 0,
                sticky = special and 1 != 0
            )
        }
    }
}

object FileOps {

    private val D = "${'$'}"

    data class Bookmark(val label: String, val path: String)

    val BOOKMARKS = listOf(
        // v51：根目录放前两个。以前排第 8，横向书签条一屏看不到，容易被当成「没有入口」。
        Bookmark("根目录 /", "/"),
        Bookmark("内部存储", "/sdcard"),
        Bookmark("Download", "/sdcard/Download"),
        Bookmark("DCIM", "/sdcard/DCIM"),
        Bookmark("Android/data", "/sdcard/Android/data"),
        Bookmark("Android/obb", "/sdcard/Android/obb"),
        Bookmark("应用私有数据", "/data/user/0"),
        Bookmark("data/local/tmp", "/data/local/tmp"),
        Bookmark("system", "/system"),
        Bookmark("vendor", "/vendor")
    )

    /** 目录黑名单：拒绝整盘删除这种手滑 */
    private val DANGEROUS = setOf(
        "/", "/sdcard", "/storage", "/data", "/data/user", "/data/user/0",
        "/system", "/vendor", "/proc", "/dev", "/sys", "/mnt", "/apex"
    )

    fun normalize(raw: String): String {
        val t = raw.trim().replace(Regex("/{2,}"), "/")
        if (t.isBlank()) return "/sdcard"
        return if (t == "/") "/" else t.trimEnd('/').ifEmpty { "/" }
    }

    fun parent(raw: String): String {
        val p = normalize(raw)
        if (p == "/") return "/"
        val i = p.lastIndexOf('/')
        return if (i <= 0) "/" else p.substring(0, i)
    }

    fun child(raw: String, name: String): String {
        val p = normalize(raw)
        return if (p == "/") "/$name" else "$p/$name"
    }

    fun isDangerous(raw: String): Boolean = DANGEROUS.contains(normalize(raw))

    /** 路径在命令里一律单引号包住，用户输入不会变成第二条命令 */
    private fun pp(raw: String) = q(normalize(raw))

    // ================================================================ 列目录

    fun listCmd(raw: String): String {
        val p = pp(raw)
        return buildString {
            appendLine("p=$p")
            appendLine("if [ ! -d \"${D}p\" ]; then echo '__FM_NOT_DIR__'; echo \"目标不存在或不是目录：${D}p\"; exit 3; fi")
            appendLine("n=0")
            appendLine("echo '__FM_BLOCK_BEGIN__'")
            appendLine("for f in \"${D}p\"/* \"${D}p\"/.[!.]* \"${D}p\"/..?*; do")
            appendLine("  [ -e \"${D}f\" ] || [ -L \"${D}f\" ] || continue")
            appendLine("  stat -c '%F|%A|%U|%G|%s|%y|%n' \"${D}f\" 2>/dev/null || echo \"UNKNOWN|||||0||${D}f\"")
            appendLine("  n=${D}((${D}n+1))")
            appendLine("  [ \"${D}n\" -ge 300 ] && break")
            appendLine("done 2>/dev/null")
            appendLine("echo '__FM_BLOCK_END__'")
            appendLine("echo \"__FM_COUNT__=${D}n\"")
            appendLine("echo '__FM_END__'")
        }.trimEnd()
    }

    /** 只取 __FM_BLOCK_BEGIN__ ~ __FM_BLOCK_END__ 之间的真实数据行 */
    private fun blockLines(rawText: String): List<String> {
        val out = mutableListOf<String>()
        var inside = false
        for (line in rawText.lineSequence()) {
            val t = line.trimEnd()
            when {
                t == "__FM_BLOCK_BEGIN__" -> inside = true
                t == "__FM_BLOCK_END__" -> inside = false
                inside -> out += t
            }
        }
        return out
    }

    /**
     * 严格块内解析。命令回显（即使 echoCommand 忘了关）、脚本自身输出、结果段落
     * 一律落在块外被忽略，不会再冒出「null || echo ...」那种假文件，也不会刷
     * 一屏「无法解析」。
     */
    fun parse(rawText: String, currentPath: String): FileListing {
        val entries = mutableListOf<FileEntry>()
        val errors = mutableListOf<String>()
        var count = 0
        for (line in rawText.lineSequence()) {
            val t = line.trimEnd()
            if (t.startsWith("__FM_COUNT__=")) {
                count = t.removePrefix("__FM_COUNT__=").toIntOrNull() ?: 0
            }
        }
        // 块外若有真实错误（不是回显里的模板文字），单独收一条
        if (rawText.contains("__FM_NOT_DIR__") && !rawText.contains("echo '__FM_NOT_DIR__'")) {
            errors += "目标不存在或不是目录"
        }

        for (t in blockLines(rawText)) {
            if (t.isBlank()) continue
            val parts = t.split('|', limit = 7)
            if (parts.size < 7) {
                errors += "无法解析：$t"
            } else {
                val fullName = parts[6]
                val name = fullName.substringAfterLast('/')
                if (name == "." || name == "..") continue
                val kind = parts[0]
                val isLink = kind.contains("link", true) || parts[1].startsWith('l')
                val isDir = kind.contains("directory", true) || parts[1].startsWith('d')
                entries += FileEntry(
                    name = name,
                    path = child(currentPath, name),
                    isDir = isDir,
                    isLink = isLink,
                    kind = kind,
                    perms = parts[1],
                    owner = parts[2],
                    group = parts[3],
                    size = parts[4].toLongOrNull() ?: 0L,
                    time = parts[5].take(19),
                    raw = t
                )
            }
        }
        val sorted = entries.sortedWith(
            compareByDescending<FileEntry> { it.isDir }.thenBy { it.name.lowercase() }
        )
        return FileListing(sorted, count, count >= 300, errors)
    }

    fun needsRoot(raw: String): Boolean =
        raw.contains("Permission denied") || raw.contains("Not permitted") ||
            raw.contains("Operation not permitted") ||
            (raw.contains("__FM_NOT_DIR__") && !raw.contains("echo '__FM_NOT_DIR__'"))

    /** 能力库版：把结构化输出翻成中文清单（transform 只拿得到原始字符串） */
    fun formatListing(rawText: String): String {
        val l = parse(rawText, "")
        val raw = blockLines(rawText).ifEmpty {
            // 没走块标记（例如旧脚本）就退回：去掉明显的回显标题行
            rawText.lineSequence().filter {
                !it.startsWith("=== 命令 ===") && !it.startsWith("=== 输出 ===") &&
                    !it.startsWith("=== 结果 ===") && !it.startsWith("=== Shizuku 诊断")
            }.toList()
        }
        return buildString {
            appendLine("=== 目录清单 ===")
            appendLine("共 ${l.total} 项${if (l.truncated) "（只列前 300 项）" else ""}")
            appendLine()
            l.entries.forEach { e ->
                appendLine(
                    "${if (e.isDir) "📁" else if (e.isLink) "🔗" else "📄"} " +
                        "${e.name}  ${if (e.isDir) "目录" else humanSize(e.size)}  " +
                        "${e.perms}  ${e.owner}:${e.group}  ${e.time}"
                )
            }
            if (l.entries.isEmpty()) appendLine("（空 / 读不到 / 不是目录，看下面的原始输出）")
            if (l.errors.isNotEmpty()) {
                appendLine()
                appendLine("--- 读取异常 ---")
                l.errors.take(10).forEach { appendLine(it) }
            }
            appendLine()
            appendLine("--- 原始 stat 输出 ---")
            appendLine(raw.take(3000).joinToString("\n"))
        }.trimEnd()
    }

    // ================================================================ 应用自身（低权限）

    /** Android 11+ 的「所有文件访问权限」；低于 30 用旧 READ/WRITE 就够 */
    fun hasAllFilesAccess(): Boolean = runCatching {
        Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
    }.getOrDefault(false)

    /** 该路径是否落在应用自身能读的外部存储里；其余目录必须切 shell */
    fun localReadableHint(path: String): String {
        val p = normalize(path)
        return when {
            p == "/" -> "根目录本身可列；/data、/system 等子目录按权限自动升级身份"
            p.startsWith("/sdcard") || p.startsWith("/storage/emulated") ||
                p.startsWith("/data/local/tmp") -> "应用自身可读范围"
            else -> "该层读不到时会自动升级 Shizuku / Root（/data/user/0 等 0700 私有目录）"
        }
    }

    /**
     * 纯 java.io.File 列目录，不碰任何 shell / Shizuku。
     * 权限与属主拿不到精确值，用 File 的 canRead/canWrite/canExecute 近似，
     * 并在 owner/group 上标「app 视角」，避免伪装成 shell stat 的结果。
     */
    fun listLocal(raw: String): FileListing {
        val p = normalize(raw)
        val dir = File(p)
        if (!dir.exists()) return FileListing(emptyList(), 0, false,
            listOf("不存在：$p"))
        if (!dir.isDirectory) return FileListing(emptyList(), 0, false,
            listOf("不是目录：$p"))
        // v51：不要拿 canRead() 当硬门槛。部分 ROM（尤其 Android 14+ / OriginOS）对
        // rootfs 的 `access(R_OK)` 或 File.listFiles() 会返回 false/null，但 opendir 其实能列，
        // MT 管理器就是直接列、不做这个前置判断，所以它能进根目录而我们以前空白。
        // 顺序：listFiles() → java.nio DirectoryStream 兜底 → 真的都不行才标 denied（调用方自动升级）。
        val files: Array<File> = (try {
            dir.listFiles()
        } catch (t: Throwable) {
            null
        } ?: try {
            val names = mutableListOf<String>()
            java.nio.file.Files.newDirectoryStream(dir.toPath()).use { ds ->
                ds.forEach { p -> names.add(p.fileName.toString()) }
            }
            names.map { File(dir, it) }.toTypedArray()
        } catch (t: Throwable) {
            null
        }) ?: return FileListing(emptyList(), 0, false,
            listOf("应用自身读不到（listFiles / opendir 均被拒）→ 自动升级 Shizuku / Root"),
            denied = true)

        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val entries = files.take(300).map { f ->
            val link = try {
                java.nio.file.Files.isSymbolicLink(f.toPath())
            } catch (t: Throwable) {
                false
            }
            val perm = (if (f.isDirectory) "d" else if (link) "l" else "-") +
                (if (f.canRead()) "r" else "-") + (if (f.canWrite()) "w" else "-") +
                (if (f.canExecute()) "x" else "-") + "------"
            FileEntry(
                name = f.name,
                path = child(p, f.name),
                isDir = f.isDirectory,
                isLink = link,
                kind = if (f.isDirectory) "directory" else if (link) "symbolic link" else "regular file",
                perms = perm,
                owner = "app",
                group = "app",
                size = if (f.isFile) f.length() else 0L,
                time = fmt.format(Date(f.lastModified())),
                raw = f.absolutePath
            )
        }
        val sorted = entries.sortedWith(
            compareByDescending<FileEntry> { it.isDir }.thenBy { it.name.lowercase() }
        )
        return FileListing(sorted, files.size, files.size > 300,
            if (!hasAllFilesAccess())
                listOf("未开启「所有文件访问权限」，列表可能不全（媒体文件之外的项会被分区存储挡住）")
            else emptyList())
    }

    /** 能力库 `file.list_local` 用：把应用自身视角的 FileListing 翻成中文清单 */
    fun formatLocalListing(l: FileListing, path: String): String = buildString {
        appendLine("=== 应用自身视角列目录（无 shell）===")
        appendLine("路径：$path")
        appendLine("权限：${if (hasAllFilesAccess()) "已开启「所有文件访问权限」" else "未开启「所有文件访问权限」（列表可能不全）"}")
        appendLine("共 ${l.total} 项${if (l.truncated) "（只列前 300 项）" else ""}")
        appendLine()
        l.entries.forEach { e ->
            appendLine(
                "${if (e.isDir) "📁" else if (e.isLink) "🔗" else "📄"} " +
                    "${e.name}  ${if (e.isDir) "目录" else humanSize(e.size)}  " +
                    "${e.perms}  ${e.time}"
            )
        }
        if (l.entries.isEmpty()) appendLine("（空 / 读不到 / 不是目录）")
        if (l.errors.isNotEmpty()) {
            appendLine()
            appendLine("--- 读取异常 ---")
            l.errors.take(10).forEach { appendLine(it) }
        }
        appendLine()
        appendLine("注：java.io.File 拿不到 POSIX 属主 / 组 / 精确 mode（上面显示 app 视角近似值）。")
        appendLine("要看完整 stat，或读 /data/user/0/<pkg> 这类 0700 目录，请用「列出目录（中文清单）」走 Shizuku / Root。")
    }.trimEnd()

    fun humanSize(n: Long): String = when {
        n >= (1L shl 30) -> "%.1f GB".format(n / 1073741824.0)
        n >= (1L shl 20) -> "%.1f MB".format(n / 1048576.0)
        n >= (1L shl 10) -> "%.1f KB".format(n / 1024.0)
        else -> "$n B"
    }

    // ================================================================ 单文件操作

    fun statCmd(raw: String) = "stat ${pp(raw)} 2>&1; echo '--- 权限八进制 ---'; stat -c '%a  %U:%G  %s bytes  %n' ${pp(raw)} 2>&1"

    // v35：内置预览按用户要求整体去掉（文件页改成「用其他应用打开」，
    // 能力库那条 file.text 也删了），这里不再生成 head -c 脚本。

    /**
     * v37：按 DS4.1 Flash 建议重排——MD5 / SHA-1 / SHA-256 / CRC32 为「常用」放前面，
     * SHA-224/384/512 作为「扩展」保留（多给不亏，ROM 缺的会跳过）。
     * 所有 sum 工具本身都是流式读，几百 MB 不会一次进内存。
     */
    fun hashCmd(raw: String): String {
        val p = pp(raw)
        return buildString {
            appendLine("echo '=== 多算法哈希（流式，不整文件读进内存）==='; echo '文件：${normalize(raw)}'")
            appendLine("stat -c '大小：%s bytes (%n)' $p 2>&1")
            appendLine("echo '--- 常用 ---'")
            appendLine("for c in md5sum sha1sum sha256sum; do")
            appendLine("  if command -v \"${D}c\" >/dev/null 2>&1; then echo \"[${D}c]\"; \"${D}c\" $p 2>&1")
            appendLine("  else echo \"[${D}c] 本机不支持，跳过\"; fi")
            appendLine("done")
            appendLine("echo '[CRC32/cksum]（校验和，非密码学）'; cksum $p 2>&1")
            appendLine("echo '--- 扩展 ---'")
            appendLine("for c in sha224sum sha384sum sha512sum; do")
            appendLine("  if command -v \"${D}c\" >/dev/null 2>&1; then echo \"[${D}c]\"; \"${D}c\" $p 2>&1")
            appendLine("  else echo \"[${D}c] 本机不支持，跳过\"; fi")
            appendLine("done")
            appendLine("echo '提示：大文件算完可能要几十秒；命令不存在会跳过而不是报错。'")
        }.trimEnd()
    }

    /**
     * v37：可复用的「两个路径内容是否一致」校验片段（DS 建议：复制后校验 / 移动前校验 /
     * 比较两个文件共用一套）。普通文件比 size + SHA-256；目录则各自生成
     * 「相对路径 → sha256」清单再 diff（纯 POSIX，不依赖 sort -z / xargs -0）。
     * 返回码：0 一致 / 2 不一致或工具缺失（调用方据此决定保不保留源）。
     */
    private fun shellVerifyBlock(): String = buildString {
        appendLine("verify_pair() {")
        appendLine("  if [ -f \"${D}S\" ] && [ -f \"${D}DST\" ]; then")
        appendLine("    a=${D}(stat -c '%s' \"${D}S\" 2>/dev/null); b=${D}(stat -c '%s' \"${D}DST\" 2>/dev/null)")
        appendLine("    echo \"大小：源 ${D}a / 目标 ${D}b\"")
        appendLine("    [ \"${D}a\" = \"${D}b\" ] || { echo '✗ 大小不一致'; return 2; }")
        appendLine("    ha=${D}(sha256sum \"${D}S\" 2>/dev/null | cut -d' ' -f1)")
        appendLine("    hb=${D}(sha256sum \"${D}DST\" 2>/dev/null | cut -d' ' -f1)")
        appendLine("    if [ -z \"${D}ha\" ] || [ -z \"${D}hb\" ]; then echo '✗ 无法计算 SHA-256（工具缺失 / 读不到）'; return 2; fi")
        appendLine("    echo \"SHA-256 源：${D}ha\"; echo \"SHA-256 目标：${D}hb\"")
        appendLine("    [ \"${D}ha\" = \"${D}hb\" ] || { echo '✗ SHA-256 不一致'; return 2; }")
        appendLine("    echo '✓ 大小 + SHA-256 均一致'")
        appendLine("  else")
        appendLine("    echo '目录模式：逐文件生成「相对路径 → SHA-256」清单再比对（文件名含换行会略过）'")
        appendLine("    TA=${D}(mktemp 2>/dev/null) || TA=/data/local/tmp/.ht_va_${D}${D}")
        appendLine("    TB=${D}(mktemp 2>/dev/null) || TB=/data/local/tmp/.ht_vb_${D}${D}")
        appendLine("    (cd \"${D}S\" && find . -type f | sort | while IFS= read -r f; do sha256sum \"${D}f\"; done) > \"${D}TA\" 2>/dev/null")
        appendLine("    (cd \"${D}DST\" && find . -type f | sort | while IFS= read -r f; do sha256sum \"${D}f\"; done) > \"${D}TB\" 2>/dev/null")
        appendLine("    na=${D}(wc -l < \"${D}TA\"); nb=${D}(wc -l < \"${D}TB\")")
        appendLine("    echo \"文件数：源 ${D}na / 目标 ${D}nb\"")
        appendLine("    [ \"${D}na\" = \"${D}nb\" ] || { echo '✗ 文件数不一致'; rm -f \"${D}TA\" \"${D}TB\"; return 2; }")
        appendLine("    if cmp -s \"${D}TA\" \"${D}TB\"; then echo '✓ 逐文件清单完全一致'"
         + "; else echo '✗ 逐文件清单不一致'; rm -f \"${D}TA\" \"${D}TB\"; return 2; fi")
        appendLine("    rm -f \"${D}TA\" \"${D}TB\"")
        appendLine("  fi")
        appendLine("  return 0")
        appendLine("}")
    }

    /** v37：比较两个文件/目录是否相同（可复用动作之一） */
    fun compareCmd(a: String, b: String): String = buildString {
        appendLine("echo '=== 比较两个文件 / 目录 ==='")
        appendLine("S=${pp(a)}; DST=${pp(b)}")
        appendLine("echo \"A：${normalize(a)}\"; echo \"B：${normalize(b)}\"")
        appendLine("if [ ! -e \"${D}S\" ] || [ ! -e \"${D}DST\" ]; then echo '✗ 其中一个路径不存在'; exit 2; fi")
        appendLine("echo '--- A ---'; ls -ldZ \"${D}S\" 2>/dev/null || ls -ld \"${D}S\" 2>&1")
        appendLine("echo '--- B ---'; ls -ldZ \"${D}DST\" 2>/dev/null || ls -ld \"${D}DST\" 2>&1")
        append(shellVerifyBlock())
        appendLine("echo '--- 校验 ---'; verify_pair || { echo '✗ 结论：两个文件内容不同'; exit 2; }")
        appendLine("echo '✓ 结论：内容完全一致（size + SHA-256）'")
    }.trimEnd()

    /** v37：复制后自动校验（可复用动作之二） */
    fun copyVerifyCmd(src: String, dst: String): String = buildString {
        appendLine("echo '=== 复制并校验（cp -a → size + SHA-256）==='")
        appendLine("S=${pp(src)}; DST=${pp(dst)}")
        appendLine("echo \"源：${normalize(src)}\"; echo \"目标：${normalize(dst)}\"")
        appendLine("[ -e \"${D}S\" ] || { echo '✗ 源不存在'; exit 2; }")
        appendLine("mkdir -p \"${D}(dirname \"${D}DST\")\" 2>/dev/null || true")
        appendLine("[ ! -e \"${D}DST\" ] || { echo '✗ 目标已存在，为避免覆盖请手动清理或换个名字'; exit 2; }")
        appendLine("cp -a \"${D}S\" \"${D}DST\" 2>&1 || cp -r \"${D}S\" \"${D}DST\" 2>&1 || { echo '✗ 复制失败'; exit 2; }")
        append(shellVerifyBlock())
        appendLine("echo '--- 复制后校验 ---'; verify_pair || { echo '✗ 校验不通过：副本可能不完整，请核对'; exit 2; }")
        appendLine("echo '✓ 复制并校验通过'")
        appendLine("echo '⚠ cp 跨分区不保证 SELinux 上下文 / xattr 一致，必要时用 restorecon。'")
    }.trimEnd()

    /** 用期望 SHA-256 校验文件，不一致 exit 2 */
    fun hashVerifyCmd(raw: String, expect: String): String {
        val hex = expect.trim().filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.lowercase()
        val p = pp(raw)
        return buildString {
            appendLine("echo '=== SHA-256 校验 ==='; echo '文件：${normalize(raw)}'")
            appendLine("echo '期望：$hex'")
            if (hex.length != 64) {
                appendLine("echo '✗ 期望值不是 64 位十六进制，没执行计算'; exit 2")
            } else {
                appendLine("a=${D}(sha256sum $p 2>/dev/null | cut -d' ' -f1)")
                appendLine("echo \"实际：${D}a\"")
                appendLine("if [ -z \"${D}a\" ]; then echo '✗ 读不到文件 / 不支持 sha256sum'; exit 2; fi")
                appendLine("if [ \"${D}a\" = '$hex' ]; then echo '✓ 一致'; else echo '✗ 不一致'; exit 2; fi")
            }
        }.trimEnd()
    }

    fun duCmd(raw: String) = "echo '=== 占用 ==='; du -sh ${pp(raw)} 2>&1; echo '--- 子项占用 ---'; du -sh ${pp(raw)}/* 2>/dev/null | head -40"

    fun findCmd(raw: String, keyword: String): String {
        val kw = q(keyword)
        return "echo '=== 在 ${normalize(raw)} 下查找 $kw（最多 2 层 / 120 条）==='; " +
            "find ${pp(raw)} -maxdepth 2 -iname '*'${kw}'*' 2>/dev/null | head -120"
    }

    fun mkdirCmd(raw: String): String {
        val p = pp(raw)
        return "mkdir -p $p 2>&1 && echo '✓ 已创建：${normalize(raw)}' || { echo '✗ 创建失败'; exit 2; }"
    }

    fun touchCmd(raw: String): String {
        val p = pp(raw)
        return "touch $p 2>&1 && echo '✓ 已创建：${normalize(raw)}' || { echo '✗ 创建失败'; exit 2; }"
    }

    fun copyCmd(src: String, dst: String): String {
        val s = pp(src); val d = pp(dst)
        val parent = q(normalize(dst).substringBeforeLast('/', "/"))
        return "mkdir -p $parent 2>/dev/null || true; " +
            "cp -r $s $d 2>&1 && echo '✓ 已复制到 ${normalize(dst)}' || { echo '✗ 复制失败（只读分区 / 权限不足 / 目标已存在）'; exit 2; }"
    }

    fun moveCmd(src: String, dst: String): String {
        val s = pp(src); val d = pp(dst)
        return "mv $s $d 2>&1 && echo '✓ 已移动 / 重命名到 ${normalize(dst)}' || { echo '✗ 失败（跨分区 mv 可能不支持，可改用复制+删除）'; exit 2; }"
    }

    /**
     * v37：按 DS4.1 Flash 建议改成「mv 优先 → 失败才回退复制」。
     * 同分区 mv 是 rename(2)：原子、瞬时，SELinux 标签 / 属主 / xattr / 符号链接 / mtime
     * 全部跟着 inode 走，不会像 cp+rm 那样慢一个数量级又丢属性。
     *
     * 补一个 Android 特有坑（DS 没提）：toybox `mv` 跨分区**可能自己内部 copy+delete
     * 且照样返回 0**。所以不能只看退出码，必须回读「源是否还在 + 目标是否存在」来判定
     * 到底走没走原子 rename；否则会把非原子复制误当成成功、跳过后面的校验。
     *
     * 回退链：cp -a（保属性，失败退 cp -r）→ 大小 + SHA-256 校验 → 一致才删源。
     * 任一步失败都保留原文件，绝不出现「移动到一半两边都没有」。
     */
    fun moveToCmd(src: String, dst: String): String = buildString {
        appendLine("echo '=== 移动到（mv 原子优先 → 跨分区回退复制 + 校验）==='")
        appendLine("S=${pp(src)}; DST=${pp(dst)}")
        appendLine("echo \"源：${normalize(src)}\"; echo \"目标：${normalize(dst)}\"")
        appendLine("[ -e \"${D}S\" ] || { echo '✗ 源不存在，没动任何东西'; exit 2; }")
        appendLine("mkdir -p \"${D}(dirname \"${D}DST\")\" 2>/dev/null || true")
        appendLine("[ ! -e \"${D}DST\" ] || { echo '✗ 目标已存在，为避免覆盖请手动清理或换个名字'; exit 2; }")
        appendLine("")
        appendLine("# ① 先试 mv：同分区几乎必然是 rename(2)，原子且属性全保留")
        appendLine("if mv \"${D}S\" \"${D}DST\" 2>&1; then")
        appendLine("  if [ ! -e \"${D}S\" ] && [ -e \"${D}DST\" ]; then")
        appendLine("    echo '✓ mv 成功（同分区 rename：原子、瞬时）'")
        appendLine("    echo '   SELinux 标签 / 属主 / xattr / 符号链接 / mtime 全部保留'")
        appendLine("    echo '--- 回读 ls -ldZ ---'")
        appendLine("    ls -ldZ \"${D}DST\" 2>/dev/null || stat -c '%A %a %U:%G %s bytes %n' \"${D}DST\" 2>&1")
        appendLine("    exit 0")
        appendLine("  fi")
        appendLine("  echo '⚠ mv 返回 0 但源仍在 / 目标不在：疑似非原子回退，继续校验'")
        appendLine("fi")
        appendLine("")
        appendLine("# ② 到这里 mv 没走原子路径；源若已被搬走就不敢再动，避免两边都没有")
        appendLine("[ -e \"${D}S\" ] || { echo '✗ mv 后源已消失却无法确认目标，停止（不制造两边都没有）'; exit 2; }")
        appendLine("[ ! -e \"${D}DST\" ] || { echo '✗ mv 留下了半份目标，为避免覆盖请手动清理后重试'; exit 2; }")
        appendLine("echo '--- 跨分区回退：cp -a（保属性）→ 校验 → 删源 ---'")
        appendLine("cp -a \"${D}S\" \"${D}DST\" 2>&1 || cp -r \"${D}S\" \"${D}DST\" 2>&1 || { echo '✗ 复制失败，原文件未动'; exit 2; }")
        appendLine("[ -e \"${D}DST\" ] || { echo '✗ 复制后目标不存在，原文件未动'; exit 2; }")
        append(shellVerifyBlock())
        appendLine("echo '--- 校验 ---'; verify_pair || { echo '✗ 校验不通过：原文件未动，副本可能不完整'; exit 2; }")
        appendLine("rm -rf \"${D}S\" 2>&1 || { echo '✗ 校验通过但删原失败：现在两份都在，请手动处理'; exit 3; }")
        appendLine("echo '✓ 跨分区移动完成（复制 + 大小/SHA-256 校验通过 → 删源）'")
        appendLine("echo '⚠ 跨分区 cp 无法保证 SELinux 上下文 / xattr 与源一致，必要时用「查看 SELinux 标签」/ restorecon。'")
        appendLine("echo '--- 回读 ls -ldZ ---'")
        appendLine("ls -ldZ \"${D}DST\" 2>/dev/null || stat -c '%A %a %U:%G %s bytes %n' \"${D}DST\" 2>&1")
    }.trimEnd()

    fun deleteCmd(raw: String): String {
        val p = pp(raw)
        return "echo '删除：${normalize(raw)}'; rm -rf $p 2>&1 && echo '✓ 已删除' || { echo '✗ 删除失败（只读 / 权限不足）'; exit 2; }"
    }

    /**
     * v38：修用户抓到的假成功 —— `/sdcard` 上 `chmod 666` 返回 0、stat 仍是 660，
     * v37 只是「把实际结果打印出来」，结果头却还是「✓ 执行成功」，照样误导。
     *
     * 现在 **以回读值判定成败**：把期望与实际都补成 4 位字符串（纯字符串补零，
     * 避免 printf %d 把 `0755` 当八进制解析），不相等就 `exit 2`，Engine 才会标 ✗。
     * 并诊断是不是 FUSE/sdcardfs 模拟存储（这类 FS 不保存 mode 位，切 Root 也没用）。
     */
    fun chmodCmd(raw: String, mode: String): String {
        val mRaw = mode.filter { it.isDigit() }.take(4).ifBlank { "644" }
        val m = q(mRaw)
        val p = pp(raw)
        return buildString {
            appendLine("echo '=== chmod $mRaw（执行后回读实际 mode 才判定）==='")
            appendLine("echo '目标：${normalize(raw)}'")
            appendLine("echo '特殊位：4=设置UID 2=设置GID 1=粘滞（如 4755 / 1777）；符号链接会改到目标文件'")
            appendLine("echo '⚠ 只改权限位（ugo mode），不改 SELinux 上下文；改错可能导致应用读不到自己的数据。'")
            appendLine("P=$p")
            appendLine("before=${D}(stat -c '%a' \"${D}P\" 2>/dev/null); echo \"改前 mode：${D}before\"")
            appendLine("chmod $m \"${D}P\" 2>&1 || { echo '✗ chmod 命令失败（需要文件所有者或 root；只读分区也会失败）'; exit 2; }")
            appendLine("after=${D}(stat -c '%a' \"${D}P\" 2>/dev/null)")
            appendLine("echo \"改后 mode：${D}after\"")
            appendLine("echo '--- 回读 ls -ldZ（含 SELinux 标签）---'")
            appendLine("ls -ldZ \"${D}P\" 2>/dev/null || stat -c '%A %a %U:%G %s bytes %n' \"${D}P\" 2>&1")
            appendLine("echo '--- stat 复核 ---'; stat -c '%A  %a  %U:%G  %s bytes  %n' \"${D}P\" 2>&1")
            appendLine("if [ -z \"${D}after\" ]; then echo '✗ 读不到改后 mode，无法确认是否生效'; exit 2; fi")
            // 纯字符串补零到 4 位：printf '%d' 会把 0755 当八进制，不能用
            appendLine("norm_mode() { v=\"${D}1\"; while [ \"${D}{#v}\" -lt 4 ]; do v=\"0${D}v\"; done; echo \"${D}v\"; }")
            appendLine("want=${D}(norm_mode ${m}); got=${D}(norm_mode \"${D}after\")")
            appendLine("echo \"判定：期望 ${D}want / 实际 ${D}got\"")
            appendLine("if [ \"${D}want\" = \"${D}got\" ]; then")
            appendLine("  echo \"✓ 回读确认：实际 mode=${D}got 与期望一致，修改真的生效了\"")
            appendLine("  exit 0")
            appendLine("fi")
            appendLine("echo \"✗ 修改未生效：chmod 返回 0，但 mode 仍是 ${D}got（期望 ${D}want）\"")
            appendLine("echo '--- 诊断 ---'")
            appendLine("echo \"当前身份：uid=${D}(id -u)  ${D}(id -un 2>/dev/null)\"")
            appendLine("echo \"文件系统类型：${D}(stat -f -c '%T' \"${D}P\" 2>/dev/null || echo '（本 ROM stat 不支持 -f）')\"")
            appendLine("echo '--- 挂载信息 ---'")
            appendLine("mount 2>/dev/null | grep -E ' /sdcard | /storage/emulated | /mnt/user/0/emulated | /data ' | head -6 || true")
            appendLine("echo '--- SELinux ---'; ls -ldZ \"${D}P\" 2>/dev/null || true; getenforce 2>/dev/null || true")
            appendLine("case \"${D}P\" in")
            appendLine("  /sdcard*|/storage/emulated*|/mnt/user/0/emulated*|/mnt/sdcard*)")
            appendLine("    echo '结论：这是 FUSE / sdcardfs 模拟外部存储，内核不保存 POSIX mode 位。'")
            appendLine("    echo '      chmod 返回 0 只是用户态文件系统收下了请求，实际 mode 由挂载选项固定（常见 660/664/770）。'")
            appendLine("    echo '      ⚠ 不是权限不足，切 Root 也不会变；这是该存储的设计，不是命令写错。'")
            appendLine("    ;;")
            appendLine("  *)")
            appendLine("    echo '结论：可能不是文件所有者 / 只读分区 / SELinux 策略拦截；已自动升级 Root 重试。'")
            appendLine("    echo '      若 Root 下仍不一致，就是这个文件系统不保存 mode 位。'")
            appendLine("    ;;")
            appendLine("esac")
            appendLine("exit 2")
        }.trimEnd()
    }

    /** v38：常用 UID / GID 预设，UI 弹窗和能力库共用 */
    data class IdPreset(val name: String, val id: Int)

    val COMMON_UIDS = listOf(
        IdPreset("root", 0), IdPreset("system", 1000), IdPreset("shell", 2000),
        IdPreset("media", 1013), IdPreset("media_rw", 1023),
        IdPreset("external_storage", 1077), IdPreset("nobody", 9999)
    )
    val COMMON_GIDS = listOf(
        IdPreset("root", 0), IdPreset("system", 1000), IdPreset("shell", 2000),
        IdPreset("sdcard_rw", 1015), IdPreset("media_rw", 1023),
        IdPreset("external_storage", 1077), IdPreset("media", 1013)
    )

    /**
     * v38：改所有者 / 用户组。和 chmod 一样 **回读 `%u %g` 判定**，
     * 不被 `chown` 返回 0 骗过去（/sdcard 是 FUSE 模拟存储，uid/gid 固定，chown 常静默无效）。
     * uid/gid 为空或 -1 表示保持原值；recursive 给目录用。
     */
    fun chownCmd(raw: String, uid: String, gid: String, recursive: Boolean = false): String {
        fun clean(s: String) = s.trim().let { t ->
            if (t.isEmpty() || t == "-1") "" else t.filter { it.isDigit() }
        }
        val u = clean(uid); val g = clean(gid)
        val spec = when {
            u.isNotEmpty() && g.isNotEmpty() -> "$u:$g"
            u.isNotEmpty() -> u
            g.isNotEmpty() -> ":$g"
            else -> ""
        }
        val p = pp(raw)
        val r = if (recursive) "-R " else ""
        return buildString {
            appendLine("echo '=== 更改所有者 / 用户组 ==='; echo '目标：${normalize(raw)}'")
            appendLine("echo '期望：UID=${u.ifBlank { "保持" }}  GID=${g.ifBlank { "保持" }}${if (recursive) "  （递归 -R）" else ""}'")
            if (spec.isEmpty()) {
                appendLine("echo '✗ 没填 UID 也没填 GID，没有要改的东西'; exit 2")
                return@buildString
            }
            appendLine("echo \"当前身份：uid=${D}(id -u)\"; echo '⚠ chown 一般需要 root；FUSE/sdcardfs 模拟存储即使 root 也不生效。'")
            appendLine("P=$p")
            appendLine("stat -c '改前：uid=%u(%U) gid=%g(%G)' \"${D}P\" 2>&1")
            appendLine("if ! chown ${r}'$spec' \"${D}P\" 2>&1; then")
            appendLine("  echo '   （chown uid:gid 写法失败，退回分两次 chown / chgrp 重试）'")
            if (u.isNotEmpty()) appendLine("  chown ${r}'$u' \"${D}P\" 2>&1 || { echo '✗ chown 失败'; exit 2; }")
            if (g.isNotEmpty()) appendLine("  chgrp ${r}'$g' \"${D}P\" 2>&1 || { echo '✗ chgrp 失败'; exit 2; }")
            appendLine("fi")
            appendLine("stat -c '改后：uid=%u(%U) gid=%g(%G) mode=%a %n' \"${D}P\" 2>&1")
            appendLine("echo '--- 回读 ls -ldZ ---'; ls -ldZ \"${D}P\" 2>/dev/null || true")
            appendLine("cu=${D}(stat -c '%u' \"${D}P\" 2>/dev/null); cg=${D}(stat -c '%g' \"${D}P\" 2>/dev/null)")
            appendLine("bad=0")
            if (u.isNotEmpty()) {
                appendLine("if [ \"${D}cu\" != '$u' ]; then echo \"✗ 所有者 UID 未生效：期望 ${u}，实际 ${D}cu\"; bad=1; fi")
            }
            if (g.isNotEmpty()) {
                appendLine("if [ \"${D}cg\" != '$g' ]; then echo \"✗ 用户组 GID 未生效：期望 ${g}，实际 ${D}cg\"; bad=1; fi")
            }
            appendLine("if [ \"${D}bad\" != 0 ]; then")
            appendLine("  echo '--- 诊断 ---'; echo \"文件系统类型：${D}(stat -f -c '%T' \"${D}P\" 2>/dev/null || echo '（不支持 -f）')\"")
            appendLine("  echo \"身份：uid=${D}(id -u)\"; getenforce 2>/dev/null || true")
            appendLine("  case \"${D}P\" in")
            appendLine("    /sdcard*|/storage/emulated*|/mnt/user/0/emulated*)")
            appendLine("      echo '结论：FUSE / sdcardfs 模拟外部存储，uid/gid 由挂载选项固定，chown 返回 0 也不改。'")
            appendLine("      echo '      ⚠ 切 Root 同样无效，不是权限不足。' ;;")
            appendLine("    *) echo '结论：可能需要 root / 只读分区 / SELinux 拦截；已自动升级 Root 重试。' ;;")
            appendLine("  esac")
            appendLine("  exit 2")
            appendLine("fi")
            appendLine("echo \"✓ 回读确认：UID=${D}cu GID=${D}cg 与期望一致，修改真的生效了\"")
        }.trimEnd()
    }

    fun chgrpCmd(raw: String, gid: String, recursive: Boolean = false) =
        chownCmd(raw, "", gid, recursive)

    /** v38：列出本机可用 UID / GID，含应用 uid 与当前身份 */
    fun idsCmd(raw: String = ""): String {
        val p = if (raw.isBlank()) null else pp(raw)
        return buildString {
            appendLine("echo '=== 本机 UID / GID 速查 ==='")
            appendLine("echo '--- 常用内置 UID ---'")
            COMMON_UIDS.forEach { appendLine("echo '  ${it.name} - ${it.id}'") }
            appendLine("echo '--- 常用内置 GID ---'")
            COMMON_GIDS.forEach { appendLine("echo '  ${it.name} - ${it.id}'") }
            appendLine("echo '--- 应用 UID（pm list packages -U，前 200 条）---'")
            appendLine("pm list packages -U 2>/dev/null | head -200 || echo '（pm 不支持 -U）'")
            appendLine("echo '--- 当前身份 ---'; id 2>&1")
            if (p != null) {
                appendLine("echo '--- 目标路径 ---'; stat -c 'uid=%u(%U) gid=%g(%G) mode=%a %n' $p 2>&1")
            }
            appendLine("echo '⚠ /sdcard 是 FUSE/sdcardfs 模拟存储，uid/gid 由挂载选项固定，chown 通常返回 0 也不生效。'")
        }.trimEnd()
    }

    /**
     * v38：改修改时间。参照 MT 的「修改时间」弹窗。
     * `touch -c` 不创建文件；指定时间用 `touch -t`（本地时间，与 `stat %y` 同一时区）；
     * 「当前时间」用 epoch 差值 ±3 秒判定。都要回读，不拿 exit 0 当成功。
     */
    fun touchTimeCmd(raw: String, time: String, now: Boolean = false): String {
        val digits = time.filter { it.isDigit() }
        val t = if (digits.length >= 14) digits.take(12) + "." + digits.substring(12, 14) else ""
        val disp = if (digits.length >= 14)
            "${digits.substring(0, 4)}-${digits.substring(4, 6)}-${digits.substring(6, 8)} " +
                "${digits.substring(8, 10)}:${digits.substring(10, 12)}:${digits.substring(12, 14)}"
        else ""
        val p = pp(raw)
        return buildString {
            appendLine("echo '=== 更改修改时间 ==='; echo '目标：${normalize(raw)}'")
            appendLine("echo '⚠ touch -c 不创建文件；符号链接默认改到目标文件；只读/FUSE 可能不保存 mtime。'")
            appendLine("P=$p")
            appendLine("stat -c '改前：%y  (%n)' \"${D}P\" 2>&1")
            if (now) {
                appendLine("e=${D}(date +%s 2>/dev/null)")
                appendLine("touch -c \"${D}P\" 2>&1 || { echo '✗ touch 失败'; exit 2; }")
                appendLine("stat -c '改后：%y' \"${D}P\" 2>&1")
                appendLine("g=${D}(stat -c '%Y' \"${D}P\" 2>/dev/null)")
                appendLine("if [ -z \"${D}e\" ] || [ -z \"${D}g\" ]; then echo '✗ 读不到时间，无法确认'; exit 2; fi")
                appendLine("d=${D}(( ${D}e - ${D}g ))")
                appendLine("echo \"判定：当前 epoch=${D}e / 文件 mtime=${D}g / 差 ${D}d 秒\"")
                appendLine("if [ \"${D}d\" -ge -2 ] && [ \"${D}d\" -le 3 ]; then")
                appendLine("  echo '✓ 回读确认：mtime 已更新为当前时间'")
                appendLine("else echo \"✗ 修改时间未生效（差 ${D}d 秒）\"; exit 2; fi")
            } else if (t.isNotEmpty()) {
                appendLine("echo '期望：${disp}'")
                appendLine("touch -c -t '${t}' \"${D}P\" 2>&1 || { echo '✗ touch 失败（时间格式 / 只读分区）'; exit 2; }")
                appendLine("after=${D}(stat -c '%y' \"${D}P\" 2>/dev/null)")
                appendLine("echo \"改后：${D}after\"")
                appendLine("got=${D}(printf '%s' \"${D}after\" | cut -c1-19)")
                appendLine("echo \"回读：${D}got\"")
                appendLine("if [ \"${D}got\" = '${disp}' ]; then echo '✓ 回读确认：mtime 与期望一致'")
                appendLine("else")
                appendLine("  echo \"✗ 修改时间未生效：期望 ${disp}，实际 ${D}got\"")
                appendLine("  echo '--- 诊断 ---'; echo \"文件系统：${D}(stat -f -c '%T' \"${D}P\" 2>/dev/null || echo '（不支持 -f）')\"")
                appendLine("  echo \"身份：uid=${D}(id -u)\"; echo '可能：不是文件所有者 / 只读分区 / ROM 的 FUSE 时间戳由服务端生成。'")
                appendLine("  exit 2")
                appendLine("fi")
            } else {
                appendLine("echo '✗ 时间格式不对，需要 yyyy-MM-dd HH:mm:ss（或 yyyyMMddHHmmss）'; exit 2")
            }
        }.trimEnd()
    }

    /** v38：结构化属性，UI 的属性弹窗直接解析，不再靠人眼看 stat 文本 */
    fun attrCmd(raw: String): String {
        val p = pp(raw)
        return buildString {
            appendLine("echo __HT_ATTR_BEGIN__")
            appendLine("P=$p")
            appendLine("stat -c 'NAME|%n' \"${D}P\" 2>/dev/null")
            appendLine("stat -c 'TYPE|%F' \"${D}P\" 2>/dev/null")
            appendLine("stat -c 'PERMS|%A' \"${D}P\" 2>/dev/null")
            appendLine("stat -c 'MODE|%a' \"${D}P\" 2>/dev/null")
            appendLine("stat -c 'UID|%u' \"${D}P\" 2>/dev/null")
            appendLine("stat -c 'OWNER|%U' \"${D}P\" 2>/dev/null")
            appendLine("stat -c 'GID|%g' \"${D}P\" 2>/dev/null")
            appendLine("stat -c 'GROUP|%G' \"${D}P\" 2>/dev/null")
            appendLine("stat -c 'SIZE|%s' \"${D}P\" 2>/dev/null")
            appendLine("stat -c 'MTIME|%y' \"${D}P\" 2>/dev/null")
            appendLine("printf 'SELINUX|%s\\n' \"${D}(ls -ldZ \"${D}P\" 2>/dev/null)\"")
            appendLine("echo __HT_ATTR_END__")
        }.trimEnd()
    }

    /** 只认块内 `KEY|VALUE` 行，避免命令回显混入（v35 那个「滚木」假文件就是这么来的） */
    fun parseAttr(output: String): Map<String, String> {
        val lines = output.lineSequence().toList()
        val a = lines.indexOfFirst { it.trim() == "__HT_ATTR_BEGIN__" }
        val b = lines.indexOfLast { it.trim() == "__HT_ATTR_END__" }
        if (a < 0 || b <= a) return emptyMap()
        return lines.subList(a + 1, b).mapNotNull { l ->
            val i = l.indexOf('|')
            if (i <= 0) null else l.substring(0, i).trim() to l.substring(i + 1)
        }.toMap()
    }

    /** v37：查看 SELinux 标签 /  enforcing 状态 */
    fun selinuxLabelCmd(raw: String): String {
        val p = pp(raw)
        return buildString {
            appendLine("echo '=== SELinux 上下文 ==='; echo '路径：${normalize(raw)}'")
            appendLine("echo '--- ls -ldZ ---'; ls -ldZ $p 2>/dev/null || echo '（本 ROM ls 不支持 -Z 或路径不存在）'")
            appendLine("echo '--- getenforce ---'; getenforce 2>/dev/null || echo '（getenforce 不可用）'")
            appendLine("echo '--- stat ---'; stat -c '%A %a %U:%G %s bytes %n' $p 2>&1")
            appendLine("echo '⚠ chmod 改不了下面的 u:object_r:*:s0 标签；同分区 mv / rename 会保留它，跨分区 cp 不会。'")
        }.trimEnd()
    }

    /** 改 SELinux 上下文（root / 需要 policy 允许），DANGER */
    fun chconCmd(raw: String, ctx: String): String {
        val c = q(ctx.trim().filter { it.isLetterOrDigit() || it == '_' || it == ':' || it == '-' || it == '.' })
        return "echo '=== chcon（危险）==='; echo '目标：${normalize(raw)}'; echo '上下文：$c'; " +
            "chcon $c ${pp(raw)} 2>&1 && { echo '✓ 已改'; ls -ldZ ${pp(raw)} 2>&1; } " +
            "|| { echo '✗ 失败（需要 root 且 SELinux policy 允许；enforcing 下常被拒）'; exit 2; }"
    }

    /** 按 sepolicy 恢复默认上下文（root），DANGER */
    fun restoreconCmd(raw: String): String =
        "echo '=== restorecon -R（危险）==='; echo '目标：${normalize(raw)}'; " +
            "restorecon -R ${pp(raw)} 2>&1 && { echo '✓ 已恢复默认上下文'; ls -ldZ ${pp(raw)} 2>&1; } " +
            "|| { echo '✗ 失败（需要 root；部分 ROM 没有 restorecon）'; exit 2; }"

    // ================================================================ 应用数据目录（能力库用）

    /** 一键看「内部 + 外部」两个数据目录；读不到就明说，不装成功 */
    fun appDataDirsScript(pkg: String): String {
        val p = q(pkg)
        return buildString {
            appendLine("echo '=== 应用两个数据目录：$pkg ==='")
            appendLine("echo '① 内部私有：/data/user/0/$pkg （/data/data/$pkg 是它的软链）'")
            appendLine("echo '② 外部私有：/sdcard/Android/data/$pkg （另有 obb 在 /sdcard/Android/obb/$pkg）'")
            appendLine("echo '当前身份 uid=${D}(id -u)'")
            appendLine("echo")
            appendLine("for d in /data/user/0/$p /sdcard/Android/data/$p /sdcard/Android/obb/$p; do")
            appendLine("  echo \"--- ${D}d ---\"")
            appendLine("  if [ -e \"${D}d\" ]; then")
            appendLine("    ls -la \"${D}d\" 2>&1 | head -40")
            appendLine("    echo \"占用: ${D}(du -sh \"${D}d\" 2>/dev/null | cut -f1)\"")
            appendLine("    echo \"顶层项数: ${D}(ls -A \"${D}d\" 2>/dev/null | wc -l)\"")
            appendLine("  else")
            appendLine("    echo '（不存在，或当前身份不可见；/data 需 root）'")
            appendLine("  fi")
            appendLine("  echo")
            appendLine("done")
            appendLine("echo '提示：内部目录 0700，Shizuku(2000) 读不到属正常。'")
            appendLine("echo '想真正看进去：在「执行方式」里强制 Root，或跑下面「内部数据目录（自动升 Root）」。'")
            appendLine("echo '⚠ 里面有账号 / 数据库 / 密钥，复制出去前想清楚贴到哪。'")
        }.trimEnd()
    }

    /** 内部目录：读不到就 exit 2，让 Engine 自动升级到 Root */
    fun appDataInternalScript(pkg: String): String {
        val d = q("/data/user/0/$pkg")
        return buildString {
            appendLine("echo '=== 内部私有数据目录：/data/user/0/$pkg ==='")
            appendLine("echo \"当前身份 uid=${D}(id -u)\"")
            appendLine("o=${D}(ls -la $d 2>&1)")
            appendLine("echo \"${D}o\"")
            appendLine("if echo \"${D}o\" | grep -qiE 'Permission denied|Not permitted|No such file|opendir failed'; then")
            appendLine("  echo '✗ 当前身份读不到 /data/user/0（目录 0700）'")
            appendLine("  echo '（退出码 2 → Engine 自动升级到 Root 重试）'")
            appendLine("  exit 2")
            appendLine("fi")
            appendLine("echo '--- 占用 / 顶层数量 ---'")
            appendLine("du -sh $d 2>/dev/null | cut -f1")
            appendLine("ls -A $d 2>/dev/null | wc -l")
            appendLine("echo '--- 常见子目录 ---'")
            appendLine("for s in shared_prefs databases files cache code_cache no_backup; do")
            appendLine("  x=$d/\$s")
            appendLine("  [ -e \"${D}x\" ] && echo \"  \$s: ${D}(du -sh \"${D}x\" 2>/dev/null | cut -f1)\"")
            appendLine("done")
        }.trimEnd()
    }

    fun appDataExternalScript(pkg: String): String {
        val base = "/sdcard/Android"
        return buildString {
            appendLine("echo '=== 外部私有数据目录：$pkg ==='")
            appendLine("for d in $base/data/${q(pkg)} $base/obb/${q(pkg)}; do")
            appendLine("  echo \"--- ${D}d ---\"")
            appendLine("  if [ -e \"${D}d\" ]; then")
            appendLine("    ls -la \"${D}d\" 2>&1 | head -50")
            appendLine("    echo \"占用: ${D}(du -sh \"${D}d\" 2>/dev/null | cut -f1)\"")
            appendLine("  else")
            appendLine("    echo '（不存在 / 当前身份不可见；Android 11+ 对 Android/data 有访问限制）'")
            appendLine("  fi")
            appendLine("done")
            appendLine("echo '提示：Android 11+ 普通应用连自己都读不了别的包 Android/data，shell/root 可以。'")
        }.trimEnd()
    }

    /** 把 /data 私有文件复制到公共目录，好交给其他应用（FileProvider 只能分享本进程可读的文件） */
    fun copyToPublicCmd(src: String, dst: String): String {
        val parent = q(dst.substringBeforeLast('/'))
        val s = q(src)
        val d = q(dst)
        return "mkdir -p $parent 2>&1 || { echo '✗ 无法创建公共目录'; exit 2; }; " +
            "cp $s $d 2>&1 && echo '✓ 已复制副本：$dst' || { echo '✗ 复制失败'; exit 2; }"
    }

    // ================================================================ 应用自身档：纯 File API

    private fun localOk(msg: String) = "✓ $msg\n（应用自身档：java.io.File，未调用任何 shell / Shizuku / Root）"

    fun localStat(raw: String): String {
        val f = File(normalize(raw))
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        return buildString {
            appendLine("=== 属性（应用自身视角）===")
            appendLine("路径：${f.absolutePath}")
            appendLine("存在：${f.exists()}    类型：${if (f.isDirectory) "目录" else if (f.isFile) "文件" else "其他"}")
            appendLine("大小：${if (f.isFile) "${f.length()} bytes (${humanSize(f.length())})" else "—"}")
            appendLine("可读：${f.canRead()}  可写：${f.canWrite()}  可执行：${f.canExecute()}")
            appendLine("隐藏：${f.isHidden}    最后修改：${fmt.format(Date(f.lastModified()))}")
            appendLine("绝对路径：${f.absolutePath}")
            appendLine("父目录：${f.parent ?: "—"}")
            appendLine()
            appendLine("注：File API 拿不到 POSIX 属主 / 组 / 精确 mode，要看完整 stat 请切 Shizuku / Root。")
        }.trimEnd()
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** v37：常用 4 项（MD5 / SHA-1 / SHA-256 / CRC32）+ 扩展 3 项，一次流式读全算完 */
    val HASH_ALGOS = listOf("MD5", "SHA-1", "SHA-256", "SHA-224", "SHA-384", "SHA-512")

    /**
     * v37 核心可复用动作：**一次 64 KiB 流式读取**喂给全部算法 + CRC32。
     * 「算哈希」「复制后校验」「移动前校验」「比较两个文件」四个场景共用这一套，
     * 几百 MB 的文件也不会被整份读进内存，更不会被读 7 遍。
     */
    private fun allDigests(f: File): Map<String, String> {
        val mds = HASH_ALGOS.mapNotNull { a ->
            runCatching { a to MessageDigest.getInstance(a) }.getOrNull()
        }
        val crc = CRC32()
        f.inputStream().use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                mds.forEach { (_, md) -> md.update(buf, 0, n) }
                crc.update(buf, 0, n)
            }
        }
        return mds.associate { (name, md) -> name to hex(md.digest()) } +
            ("CRC32" to "%08x".format(crc.value))
    }

    /** 目录：相对路径 → SHA-256 清单（与 shell 侧的 find+sort+sha256sum 对齐） */
    private fun treeDigests(root: File): Map<String, String> = buildMap {
        root.walkTopDown().filter { it.isFile }.sortedBy { it.absolutePath }.forEach { f ->
            val rel = f.absolutePath.removePrefix(root.absolutePath).trimStart('/')
            runCatching { put(rel, allDigests(f)["SHA-256"].orEmpty()) }
        }
    }

    /** 可复用的「两边内容是否一致」判定，返回 (一致, 报告) */
    fun localVerifyPair(a: File, b: File): Pair<Boolean, String> = runCatching {
        if (!a.exists() || !b.exists()) return@runCatching false to "✗ 其中一个路径不存在"
        if (a.isFile && b.isFile) {
            val da = allDigests(a); val db = allDigests(b)
            val names = listOf("MD5", "SHA-1", "SHA-256", "SHA-224", "SHA-384", "SHA-512", "CRC32")
            val lines = names.map { n ->
                val x = da[n].orEmpty(); val y = db[n].orEmpty()
                "${n.padEnd(8)} ${if (x == y) "✓" else "✗"}  A=$x  B=$y"
            }
            val same = a.length() == b.length() && lines.all { it.contains("✓") }
            val report = buildString {
                appendLine("大小：A ${a.length()} / B ${b.length()} ${if (a.length() == b.length()) "✓" else "✗"}")
                lines.forEach { appendLine(it) }
                appendLine(if (same) "✓ 内容完全一致（size + 全部摘要）" else "✗ 内容不同")
            }.trimEnd()
            same to report
        } else if (a.isDirectory && b.isDirectory) {
            val ma = treeDigests(a); val mb = treeDigests(b)
            val same = ma == mb
            val report = buildString {
                appendLine("文件数：A ${ma.size} / B ${mb.size} ${if (ma.size == mb.size) "✓" else "✗"}")
                val keys = (ma.keys + mb.keys).sorted()
                var diff = 0
                keys.forEach { k ->
                    if (ma[k] != mb[k]) { diff++; if (diff <= 8) appendLine("  ✗ $k") }
                }
                if (diff > 8) appendLine("  … 另有 ${diff - 8} 处不同")
                appendLine(if (same) "✓ 逐文件 SHA-256 清单完全一致" else "✗ 共 $diff 处不同")
            }.trimEnd()
            same to report
        } else false to "✗ 一个是文件一个是目录，类型不同"
    }.getOrElse { false to "✗ 校验失败：${it.javaClass.simpleName}: ${it.message}" }

    fun localHash(raw: String): String {
        val f = File(normalize(raw))
        if (!f.isFile) return "✗ 不是普通文件，没法算哈希：${f.absolutePath}"
        return runCatching {
            val d = allDigests(f)
            buildString {
                appendLine("=== 多算法哈希（应用自身档，一次 64 KiB 流式读取）===")
                appendLine("文件：${f.absolutePath}")
                appendLine("大小：${f.length()} bytes (${humanSize(f.length())})")
                appendLine()
                appendLine("— 常用 —")
                listOf("MD5", "SHA-1", "SHA-256").forEach { n ->
                    appendLine("${n.padEnd(8)}：${d[n] ?: "本机不支持"}")
                }
                appendLine("CRC32   ：${d["CRC32"]}（校验和，非密码学）")
                appendLine("— 扩展 —")
                listOf("SHA-224", "SHA-384", "SHA-512").forEach { n ->
                    appendLine("${n.padEnd(8)}：${d[n] ?: "本机不支持"}")
                }
                appendLine()
                appendLine("几百 MB 也不会整份进内存；同一套摘要同时供「复制后校验 / 移动前校验 / 比较两个文件」复用。")
            }.trimEnd()
        }.getOrElse { "✗ 计算失败：${it.javaClass.simpleName}: ${it.message}" }
    }

    /** v37：比较两个文件 / 目录是否相同（可复用动作之三） */
    fun localCompare(aRaw: String, bRaw: String): String {
        val a = File(normalize(aRaw)); val b = File(normalize(bRaw))
        val (same, report) = localVerifyPair(a, b)
        return buildString {
            appendLine("=== 比较两个文件 / 目录（应用自身档）===")
            appendLine("A：${a.absolutePath}")
            appendLine("B：${b.absolutePath}")
            appendLine()
            appendLine(report)
            appendLine()
            appendLine(if (same) "✓ 结论：内容完全一致" else "✗ 结论：内容不同或无法比较")
        }.trimEnd()
    }

    /** v37：复制并校验（应用自身档，与 shell 侧 copyVerifyCmd 同语义） */
    fun localCopyVerify(srcRaw: String, dstRaw: String): String {
        val s = File(normalize(srcRaw)); val d = File(normalize(dstRaw))
        if (!s.exists()) return "✗ 源不存在：${s.absolutePath}"
        if (d.exists()) return "✗ 目标已存在，为避免覆盖请手动清理或换个名字"
        return runCatching {
            copyRec(s, d)
            if (!d.exists()) return@runCatching "✗ 复制后目标不存在"
            val (same, report) = localVerifyPair(s, d)
            buildString {
                appendLine("=== 复制并校验（应用自身档）===")
                appendLine("源：${s.absolutePath}"); appendLine("副本：${d.absolutePath}")
                appendLine(); appendLine(report)
                appendLine()
                appendLine(if (same) "✓ 复制并校验通过" else "✗ 校验不通过：副本可能不完整，请核对")
            }.trimEnd()
        }.getOrElse { "✗ 复制失败：${it.javaClass.simpleName}: ${it.message}" }
    }

    /** 应用自身档按期望 SHA-256 校验 */
    fun localHashVerify(raw: String, expect: String): String {
        val f = File(normalize(raw))
        if (!f.isFile) return "✗ 不是普通文件：${f.absolutePath}"
        val hexExp = expect.trim().lowercase().filter {
            it.isDigit() || it in 'a'..'f'
        }
        if (hexExp.length != 64) return "✗ 期望值不是 64 位十六进制，没执行计算：$expect"
        return runCatching {
            // v37：复用同一套流式摘要，不再单独写一遍历
            val actual = allDigests(f)["SHA-256"].orEmpty()
            buildString {
                appendLine("=== SHA-256 校验（应用自身档）===")
                appendLine("文件：${f.absolutePath}")
                appendLine("期望：$hexExp")
                appendLine("实际：$actual")
                appendLine(if (actual == hexExp) "✓ 一致" else "✗ 不一致")
            }.trimEnd()
        }.getOrElse { "✗ 校验失败：${it.javaClass.simpleName}: ${it.message}" }
    }

    private fun dirSize(f: File): Long = when {
        f.isFile -> f.length()
        f.isDirectory -> f.listFiles()?.sumOf { dirSize(it) } ?: 0L
        else -> 0L
    }

    fun localDu(raw: String): String {
        val f = File(normalize(raw))
        return buildString {
            appendLine("=== 占用（应用自身档递归统计）===")
            appendLine("${humanSize(dirSize(f))}  ${f.absolutePath}")
            if (f.isDirectory) {
                appendLine()
                appendLine("--- 直接子项 ---")
                f.listFiles()?.sortedByDescending { dirSize(it) }?.take(40)?.forEach {
                    appendLine("  ${humanSize(dirSize(it)).padEnd(10)} ${it.name}")
                }
            }
        }.trimEnd()
    }

    fun localFind(raw: String, keyword: String): String {
        val f = File(normalize(raw))
        val out = mutableListOf<String>()
        if (f.isDirectory) {
            try {
                f.walkTopDown().maxDepth(2).take(120).forEach {
                    if (it.name.contains(keyword, true)) out += it.absolutePath
                }
            } catch (t: Throwable) {
                return "✗ 查找失败：${t.javaClass.simpleName}: ${t.message}"
            }
        }
        return buildString {
            appendLine("=== 查找「$keyword」于 ${f.absolutePath}（最多 2 层 / 120 条）===")
            if (out.isEmpty()) appendLine("（没有匹配项）") else out.forEach { appendLine(it) }
        }.trimEnd()
    }

    fun localMkdir(raw: String): String {
        val f = File(normalize(raw))
        return if (runCatching { f.mkdirs() || f.isDirectory }.getOrDefault(false))
            localOk("已创建：${f.absolutePath}")
        else "✗ 创建失败：${f.absolutePath}（只读 / 无权限，试试切 Shizuku / Root）"
    }

    private fun copyRec(src: File, dst: File) {
        if (src.isDirectory) {
            dst.mkdirs()
            src.listFiles()?.forEach { copyRec(it, File(dst, it.name)) }
        } else {
            // v36 修复：目标父目录不存在时 outputStream 会直接抛 FileNotFoundException
            dst.parentFile?.mkdirs()
            src.inputStream().use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
        }
    }

    fun localCopy(src: String, dst: String): String {
        val s = File(normalize(src)); val d = File(normalize(dst))
        return runCatching {
            copyRec(s, d)
            localOk("已复制到 ${d.absolutePath}")
        }.getOrElse { "✗ 复制失败：${it.javaClass.simpleName}: ${it.message}" }
    }

    fun localMove(src: String, dst: String): String {
        val s = File(normalize(src)); val d = File(normalize(dst))
        if (s.renameTo(d)) return localOk("已移动 / 重命名到 ${d.absolutePath}")
        // 跨分区 renameTo 会失败，退化为复制 + 删除
        return runCatching {
            copyRec(s, d)
            s.deleteRecursively()
            localOk("renameTo 不支持（可能跨分区），已改用复制 + 删除：${d.absolutePath}")
        }.getOrElse { "✗ 移动失败：${it.javaClass.simpleName}: ${it.message}" }
    }

    /**
     * v37：同样按 DS 建议「mv 优先 → 跨分区再回退」。
     * Java `File.renameTo()` 同分区走 rename(2)，原子且属性全保留；跨分区返回 false，
     * 这时才走 复制 → size + 全部摘要校验 → 删原。校验不通过绝不删源。
     */
    fun localMoveTo(src: String, dst: String): String {
        val s = File(normalize(src)); val d = File(normalize(dst))
        if (!s.exists()) return "✗ 源不存在：${s.absolutePath}"
        if (isDangerous(src)) return "✗ 系统关键目录，拒绝移动：${s.absolutePath}"
        if (s.absolutePath == d.absolutePath) return "✗ 源和目标相同，无需移动"
        if (d.exists()) return "✗ 目标已存在，为避免覆盖请手动清理或换个名字：${d.absolutePath}"

        // 关键：renameTo 不会自动建父目录；不先建好就会白白掉进回退分支，
        // 丢掉原子 rename 的全部好处（v37 反射实测抓到过这个坑）
        d.parentFile?.mkdirs()

        // ① 原子 rename 优先
        if (runCatching { s.renameTo(d) }.getOrDefault(false)) {
            return localOk("已移动到 ${d.absolutePath}\n" +
                "（同分区 rename：原子、瞬时，SELinux 标签 / 属主 / xattr / mtime 全部保留）")
        }

        // ② 跨分区回退：复制 → 校验 → 删原
        return runCatching {
            copyRec(s, d)
            if (!d.exists()) return@runCatching "✗ 复制后目标不存在，原文件未动：${d.absolutePath}"
            val (same, report) = localVerifyPair(s, d)
            if (!same) return@runCatching buildString {
                appendLine("✗ 校验不通过：原文件未动，副本可能不完整")
                appendLine(report)
                appendLine("  源：${s.absolutePath}")
                appendLine("  副本：${d.absolutePath}")
            }.trimEnd()
            if (!s.deleteRecursively())
                return@runCatching "✗ 校验通过但删原失败：现在两份都在，请手动处理\n" +
                    "  源：${s.absolutePath}\n  副本：${d.absolutePath}"
            buildString {
                appendLine("✓ 跨分区移动完成（复制 + 校验通过 → 删原）：${d.absolutePath}")
                appendLine()
                appendLine(report)
                appendLine()
                appendLine("⚠ 跨分区复制不保证 SELinux 上下文 / xattr 与源一致。")
                appendLine("（应用自身档：java.io.File，未调用任何 shell / Shizuku / Root）")
            }.trimEnd()
        }.getOrElse { "✗ 移动失败：${it.javaClass.simpleName}: ${it.message}" }
    }

    fun localDelete(raw: String): String {
        val f = File(normalize(raw))
        if (isDangerous(raw)) return "✗ 系统关键目录，拒绝删除"
        return if (runCatching { f.deleteRecursively() }.getOrDefault(false))
            localOk("已删除：${f.absolutePath}")
        else "✗ 删除失败：${f.absolutePath}（只读 / 无权限）"
    }

    /**
     * v38：同样回读判定。File API 没有精确 chmod，只能近似设所有者 r/w/x；
     * 设完看 canRead/canWrite/canExecute 是否真的等于期望，不等就报 ✗，
     * 不让 perform 显示「✓ 执行成功」。
     */
    fun localChmod(raw: String, mode: String): String {
        val digits = mode.filter { it.isDigit() }.takeLast(4).padStart(3, '0')
        val bits = PermBits.fromOctal(digits) ?: PermBits.fromOctal("644")!!
        val f = File(normalize(raw))
        val wantR = bits.owner and 4 != 0
        val wantW = bits.owner and 2 != 0
        val wantX = bits.owner and 1 != 0
        val okR = f.setReadable(wantR, true)
        val okW = f.setWritable(wantW, true)
        val okX = f.setExecutable(wantX, true)
        val gotR = f.canRead(); val gotW = f.canWrite(); val gotX = f.canExecute()
        val matched = okR && okW && okX && gotR == wantR && gotW == wantW && gotX == wantX
        val full = !bits.suid && !bits.sgid && !bits.sticky &&
            bits.group == bits.owner && bits.other == bits.owner
        return buildString {
            appendLine("=== chmod（应用自身档近似，执行后回读才判定）===")
            appendLine("目标：${f.absolutePath}")
            appendLine("请求：${digits}（${bits.rwx()} / ${bits.octal()}）")
            appendLine("setReadable=$okR  setWritable=$okW  setExecutable=$okX")
            appendLine("期望：r=$wantR w=$wantW x=$wantX    回读：r=$gotR w=$gotW x=$gotX")
            appendLine()
            appendLine("注：File API 只能近似设所有者 r/w/x，改不了 group/others、")
            appendLine("SUID/SGID/粘滞位、属主与 SELinux 上下文。")
            appendLine()
            appendLine("⚠ chmod 不是万能钥匙：只改 ugo mode 位，改不了")
            appendLine("  u:object_r:app_data_file:s0 这类 SELinux 标签；")
            appendLine("  Android 上标签往往比 mode 更要紧，改错可能导致应用读不到自己的数据。")
            appendLine()
            if (!matched) {
                appendLine("✗ 修改未生效：回读结果与期望不一致（文件系统可能不保存 mode 位，或不是文件所有者）。")
            } else if (!full) {
                appendLine("✗ 只改到了所有者位，你选的组/其它/特殊位这一档做不全：")
                appendLine("  精确改成 ${bits.octal()} 请在页面顶部切到 Shizuku 或 Root 再试一次。")
            } else {
                appendLine("✓ 回读确认：所有者 r/w/x 与期望一致。")
                appendLine("  （要精确到组/其它位与特殊位，仍需 Shizuku / Root。）")
            }
        }.trimEnd()
    }

    /** v38：改修改时间，应用自身档用 File.setLastModified，回读 lastModified 判定 */
    fun localSetTime(raw: String, millis: Long): String {
        val f = File(normalize(raw))
        if (!f.exists()) return "✗ 文件不存在：${f.absolutePath}"
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val before = f.lastModified()
        val ok = f.setLastModified(millis)
        val after = f.lastModified()
        val diff = kotlin.math.abs(after - millis)
        return buildString {
            appendLine("=== 更改修改时间（应用自身档，File.setLastModified）===")
            appendLine("目标：${f.absolutePath}")
            appendLine("改前：${fmt.format(Date(before))}")
            appendLine("期望：${fmt.format(Date(millis))}")
            appendLine("setLastModified=$ok")
            appendLine("回读：${fmt.format(Date(after))}  偏差 ${diff}ms")
            if (ok && diff <= 2000) {
                appendLine("✓ 回读确认：mtime 与期望一致（2 秒内，容忍文件系统精度）")
            } else {
                appendLine("✗ 修改时间未生效：偏差 ${diff}ms，或 setLastModified 返回 false。")
            }
            appendLine("（应用自身档：java.io.File，未调用任何 shell / Shizuku / Root）")
        }.trimEnd()
    }

    /** 应用自身档没有 chown / chgrp 的 File API，明确拒绝，不装成功 */
    fun localChown(): String =
        "✗ 「应用自身」档没有 chown / chgrp 的 File API，请点页面顶部切到 Shizuku 或 Root 再改。\n" +
            "（Android 上 chown 一般也需要 root；/sdcard 是 FUSE 模拟存储，即使 root 也可能不生效，\n" +
            " 命令会回读实际 uid/gid 判定，不会拿返回 0 当成功。）"
}
