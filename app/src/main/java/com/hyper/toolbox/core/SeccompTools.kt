package com.hyper.toolbox.core

import java.io.File

/**
 * v55：Seccomp 组共用的脚本与状态解析。
 *
 * 先说清楚「修改 seccomp 模式」在 Android 上到底是什么，免得做出假开关：
 *
 * 1) seccomp 是**单向不可逆**的：内核只允许进程追加 BPF filter，不允许移除 / 放宽。
 *    网上流传的 `prctl(PR_SET_SECCOMP, SECCOMP_DISABLE)` 是错的，内核没有这个宏，
 *    对已经处于 filter 模式的进程传 0 只会 EINVAL。所以不存在 SELinux 那种
 *    Enforcing ⇄ Permissive 来回切的「模式开关」。
 * 2) AOSP `com_android_internal_os_Zygote.cpp` 的 `SetUpSeccompFilter()` 在
 *    `gIsSecurityEnforced == false` 时直接 return。`setenforce 0` 后**重启 zygote**，
 *    之后新 fork 的应用进程才会跳过 seccomp 安装；恢复则 `setenforce 1` + 再重启。
 *    → 只影响重启后新 fork 的进程，已有进程不变；user 版 ROM 可能不响应这条路径，
 *      所以必须回读 `/proc/<pid>/status` 的 Seccomp 值，绝不能只看命令退出码。
 * 3) 唯一一个真正可读写的 sysctl 是 `/proc/sys/kernel/seccomp/actions_logged`
 *    （控制哪些 SECCOMP_RET_* 会被记录），`actions_avail` 只读，写 `allow` 会 EINVAL。
 *    回读时内核按 actions_avail 顺序重排，所以校验要做集合比对而不是逐字符相等。
 * 4) 系统策略文件 *.policy（/system/etc/seccomp_policy 等只读分区） 编进只读 system 分区，
 *    动态分区 + AVB 下替换会被校验拦住；内核态移除 filter 只有 KernelSU 这类
 *    内核模块能做，用户态 `su` 做不到。这两条不做假按钮。
 */
object SeccompTools {

    /** Kotlin 字符串模板里用来输出裸 $ 的字符 */
    private val D = "$"

    /** 把用户输入收敛成 sysctl 能接受的「空格分隔动作名」，并剔除 allow */
    fun safeActions(raw: String): String {
        val cleaned = raw.lowercase()
            .map { if (it.isLowerCase() || it == '_' || it == ' ' || it == '\t' || it == '\n') it else ' ' }
            .joinToString("")
        val parts = cleaned.split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .filter { it != "allow" }          // 内核明确拒绝记录 allow
            .distinct()
        return parts.joinToString(" ")
    }

    fun modeText(v: String?): String = when (v?.trim()) {
        "0" -> "0 = 禁用（未安装过滤器）"
        "1" -> "1 = STRICT 严格模式（只允许 read/write/_exit/sigreturn）"
        "2" -> "2 = FILTER（BPF 过滤，Android 应用正常状态）"
        null, "" -> "读不到"
        else -> "$v = 未知模式"
    }

    /** 静态说明：为什么没有「一键切换」 */
    fun faq(): String = buildString {
        appendLine("=== 为什么 seccomp 没有 Enforcing ⇄ Permissive 那样的开关 ===")
        appendLine()
        appendLine("• seccomp 是单向不可逆的：内核只允许进程追加 BPF filter，")
        appendLine("  不允许移除或放宽。已经装上的 filter 卸不掉。")
        appendLine("• 网上流传的 prctl(PR_SET_SECCOMP, SECCOMP_DISABLE) 是错的：")
        appendLine("  内核没有 SECCOMP_DISABLE 这个宏；对 filter 模式进程传 0 只会 EINVAL。")
        appendLine("• 内核文档同理：/proc/sys/kernel/seccomp/actions_avail 只读，")
        appendLine("  actions_logged 可读写，但只控制「哪些返回值记日志」，不改过滤规则。")
        appendLine()
        appendLine("【本组能真改的两条】")
        appendLine("① ★ 修改 seccomp 日志动作：写 actions_logged，自动备份 + 回读集合校验，")
        appendLine("   可以改也可以恢复，不碰过滤规则。")
        appendLine("② ★ 关闭 / 恢复应用 seccomp：AOSP zygote 的 SetUpSeccompFilter 在")
        appendLine("   gIsSecurityEnforced=false 时直接 return。setenforce 0 后重启 zygote，")
        appendLine("   之后新 fork 的应用进程才可能跳过 seccomp 安装；setenforce 1 + 再重启恢复。")
        appendLine("   ⚠ 只影响新进程、user 版 ROM 可能完全不响应，必须跑「★ 验证应用进程 seccomp」。")
        appendLine()
        appendLine("【v56 起做实 / 仍做不进来的三条】")
        appendLine("• 替换 *.policy：G41 已做实（改前 /sdcard 备份 → dry-run → bind mount → 可回滚卡），")
        appendLine("  但仍受 AVB / SELinux 限制，改错可能无法开机、恢复需要 recovery。")
        appendLine("• 用户态移除已装 filter：只有 KernelSU 这类内核模块能在提权时摘除，")
        appendLine("  普通 su 做不到。")
        appendLine("• 给别的进程加/减 filter：需要 ptrace 或进程自己 prctl，第三方 app 不现实。")
        appendLine("• 实时改变当前进程的 Seccomp 值：本应用自己也是 zygote fork 的，改不了。")
        appendLine()
        appendLine("【安全提醒】关闭路径会同时把 SELinux 降到 Permissive，这是比 seccomp")
        appendLine("更大的安全降级；用完请执行「★ 恢复应用 seccomp」并验证回到 FILTER(2)。")
    }

    /** 纯 SDK：读本应用自己的 /proc/self/status，不需要任何权限 */
    fun selfStatus(): String = buildString {
        appendLine("=== 本应用自身 seccomp（纯 SDK，读 /proc/self/status）===")
        val f = File("/proc/self/status")
        val lines = runCatching { f.readLines() }.getOrElse {
            appendLine("✗ 读取失败：${it.message}")
            return@buildString
        }
        val pick = { key: String ->
            lines.firstOrNull { it.startsWith("$key:") }?.substringAfter(":")?.trim().orEmpty()
        }
        val sec = pick("Seccomp")
        val nnp = pick("NoNewPrivs")
        val filters = pick("Seccomp_filters")
        appendLine("PID：${android.os.Process.myPid()}  UID：${android.os.Process.myUid()}")
        appendLine("Seccomp：${modeText(sec)}")
        appendLine("Seccomp_filters：${filters.ifBlank { "（字段不存在，旧内核）" }}")
        appendLine("NoNewPrivs：${nnp.ifBlank { "（字段不存在）" }}")
        val se = runCatching { File("/sys/fs/selinux/enforce").readText().trim() }.getOrNull()
        val seText = when (se) {
            "1" -> "Enforcing"
            "0" -> "Permissive"
            null -> "读不到"
            else -> se
        }
        appendLine("SELinux：$seText")
        appendLine()
        appendLine("说明：本进程是 zygote fork 出来的，正常应为 Seccomp=2。")
        appendLine("已装上的 filter 不能卸掉；本页所有「修改」都只作用于之后新 fork 的进程或全局日志 sysctl。")
    }

    /** ★ 概览：内核 / SELinux / sysctl / 关键进程 */
    fun statusScript(): String = listOf(
        "echo '=== Seccomp 模式概览（只读）==='",
        "echo '--- 内核 ---'",
        "uname -r",
        "echo -n 'SELinux: '; getenforce 2>/dev/null || echo '(getenforce 不可用)'",
        "echo '--- /proc/sys/kernel/seccomp ---'",
        "for f in actions_avail actions_logged; do",
        "  p=/proc/sys/kernel/seccomp/${D}f",
        "  if [ -r \"${D}p\" ]; then echo \"[${D}f] ${D}(cat \"${D}p\" 2>/dev/null)\"; else echo \"[${D}f] 不可读（内核未提供或 SELinux 拦截）\"; fi",
        "done",
        "echo '--- 关键进程 ---'",
        "show() {",
        "  pid=${D}1; label=${D}2; st=/proc/${D}pid/status",
        "  if [ ! -r \"${D}st\" ]; then echo \"${D}label (pid ${D}pid): 不可读\"; return; fi",
        "  sec=${D}(awk '/^Seccomp:/ {print ${D}2; exit}' \"${D}st\")",
        "  nnp=${D}(awk '/^NoNewPrivs:/ {print ${D}2; exit}' \"${D}st\")",
        "  flt=${D}(awk '/^Seccomp_filters:/ {print ${D}2; exit}' \"${D}st\")",
        "  case \"${D}sec\" in",
        "    0) zh='0 = 禁用（未安装过滤器）';;",
        "    1) zh='1 = STRICT 严格模式';;",
        "    2) zh='2 = FILTER（BPF，Android 正常）';;",
        "    *) zh=\"${D}sec = 未知/读不到\";;",
        "  esac",
        "  echo \"${D}label (pid ${D}pid): ${D}zh | NoNewPrivs=${D}nnp | filters=${D}flt\"",
        "}",
        "for name in zygote zygote64 system_server init; do",
        "  for pid in ${D}(pidof ${D}name 2>/dev/null); do show ${D}pid ${D}name; done",
        "done",
        "show ${D}${D} '本 shell'",
        "echo '--- 本应用（若可见）---'",
        "for pid in ${D}(pidof com.hyper.toolbox.debug 2>/dev/null); do show ${D}pid '本应用'; done",
        "echo '=== 判定 ==='",
        "echo '普通应用进程应为 Seccomp=2；出现 0 说明没装 filter（可能是关闭后的新进程，也可能是内核态 root 方案主动摘除）。'",
        "echo '注意：adbd / Shizuku 派生的 shell 不经 zygote，不能拿它当应用 seccomp 的判定依据。'"
    ).joinToString("\n")

    /** ★ 验证：统计所有 Uid>=10000 的进程（zygote fork 的应用进程） */
    fun verifyScript(): String = listOf(
        "echo '=== 验证应用进程 seccomp（只看 Uid>=10000）==='",
        "echo 'zygote fork 的应用进程才作数；shell / adbd 进程不经 zygote，不参与判定。'",
        "total=0; n0=0; n1=0; n2=0; nox=0; denied=0; s0=''; s2=''",
        "for d in /proc/[0-9]*; do",
        "  pid=${D}(basename \"${D}d\"); st=${D}d/status",
        "  if [ ! -r \"${D}st\" ]; then denied=${D}((${D}denied+1)); continue; fi",
        "  uid=${D}(awk '/^Uid:/ {print ${D}2; exit}' \"${D}st\")",
        "  case \"${D}uid\" in ''|*[!0-9]*) continue;; esac",
        "  [ \"${D}uid\" -ge 10000 ] || continue",
        "  sec=${D}(awk '/^Seccomp:/ {print ${D}2; exit}' \"${D}st\")",
        "  case \"${D}sec\" in ''|*[!0-9]*) continue;; esac",
        "  total=${D}((${D}total+1))",
        "  case \"${D}sec\" in",
        "    0) n0=${D}((${D}n0+1)); [ \"${D}n0\" -le 12 ] && s0=\"${D}s0 ${D}pid\";;",
        "    1) n1=${D}((${D}n1+1));;",
        "    2) n2=${D}((${D}n2+1)); [ \"${D}n2\" -le 12 ] && s2=\"${D}s2 ${D}pid\";;",
        "    *) nox=${D}((${D}nox+1));;",
        "  esac",
        "done",
        "echo \"应用进程总数：${D}total\"",
        "echo \"Seccomp=2 FILTER（正常启用）：${D}n2\"",
        "echo \"Seccomp=0 禁用（未装 filter）：${D}n0\"",
        "echo \"Seccomp=1 STRICT：${D}n1 / 其它：${D}nox\"",
        "echo \"读取受限（hidepid / SELinux）：${D}denied 个进程\"",
        "[ -n \"${D}s2\" ] && echo \"  2 的样本 pid：${D}s2\"",
        "[ -n \"${D}s0\" ] && echo \"  0 的样本 pid：${D}s0\"",
        "echo '=== 结论 ==='",
        "if [ \"${D}total\" -eq 0 ]; then echo '⚠ 没读到任何应用进程，无法判定（不是「已关闭」）。';",
        "elif [ \"${D}n0\" -eq 0 ]; then echo '✓ 所有可见应用进程仍为 FILTER(2)：seccomp 过滤仍启用，关闭未生效。';",
        "else echo '⚠ 有应用进程为 0：新 fork 的进程未装 filter。可能已生效，也可能是内核态 root 方案摘除，请结合 SELinux 状态判断。'; fi"
    ).joinToString("\n")

    /** 查指定 pid（或 pidof 包名） */
    fun pidScript(raw: String): String {
        val target = raw.trim().replace(Regex("[^0-9a-zA-Z._-]"), "")
        return listOf(
            "echo '=== 指定进程 seccomp ==='",
            "t='${qSafe(target)}'",
            "pids=''",
            "case \"${D}t\" in",
            "  ''|*[!0-9]*) pids=${D}(pidof \"${D}t\" 2>/dev/null);;",
            "  *) pids=${D}t;;",
            "esac",
            "if [ -z \"${D}pids\" ]; then echo \"✗ 找不到进程 / PID：${D}t\"; exit 2; fi",
            "for pid in ${D}pids; do",
            "  st=/proc/${D}pid/status",
            "  if [ ! -r \"${D}st\" ]; then echo \"pid ${D}pid: 不可读\"; continue; fi",
            "  echo \"--- pid ${D}pid (${D}(awk '/^Name:/ {print ${D}2; exit}' \"${D}st\")) ---\"",
            "  grep -E '^(Uid|Seccomp|NoNewPrivs|Seccomp_filters):' \"${D}st\"",
            "done"
        ).joinToString("\n")
    }

    private fun qSafe(v: String): String = v.replace("'", "'\\''")

    /** sysctl 只读 */
    fun sysctlScript(): String = listOf(
        "echo '=== seccomp sysctl（只读）==='",
        "d=/proc/sys/kernel/seccomp",
        "if [ ! -d \"${D}d\" ]; then echo '✗ 内核未暴露 /proc/sys/kernel/seccomp/'; exit 0; fi",
        "ls -l \"${D}d\"",
        "for f in actions_avail actions_logged; do",
        "  p=${D}d/${D}f",
        "  [ -r \"${D}p\" ] && echo \"[${D}f] ${D}(cat \"${D}p\")\" || echo \"[${D}f] 不可读\"",
        "done",
        "echo '说明：actions_avail 只读；actions_logged 可写，控制哪些返回值记日志，写 allow 会 EINVAL。'"
    ).joinToString("\n")

    /** 列出系统 seccomp policy 文件（只读） */
    fun policyScript(): String = listOf(
        "echo '=== 系统 seccomp policy 文件（只读）==='",
        "found=0",
        "for d in /system/etc/seccomp_policy /vendor/etc/seccomp_policy /system_ext/etc/seccomp_policy /product/etc/seccomp_policy; do",
        "  if [ -d \"${D}d\" ]; then",
        "    echo \"--- ${D}d ---\"",
        "    ls -l \"${D}d\" 2>/dev/null | head -40",
        "    found=1",
        "  fi",
        "done",
        "echo '--- 其它位置的 *.policy ---'",
        "for f in ${D}(find /system /vendor /product -name '*.policy' -type f 2>/dev/null | head -30); do",
        "  echo \"${D}f  size=${D}(stat -c %s \"${D}f\" 2>/dev/null)  sha=${D}(sha256sum \"${D}f\" 2>/dev/null | cut -c1-16)\"",
        "done",
        "echo '说明：v56 起 G41 做实替换（备份 / dry-run / bind mount / 可回滚）；改错可能无法开机，恢复需要 recovery。'"
    ).joinToString("\n")

    /** 内核编译配置 */
    fun kernelScript(): String = listOf(
        "echo '=== 内核 seccomp 编译配置 ==='",
        "if [ -r /proc/config.gz ]; then",
        "  zcat /proc/config.gz 2>/dev/null | grep -iE 'CONFIG_SECCOMP|CONFIG_HAVE_ARCH_SECCOMP|CONFIG_SECURITY_SELINUX' || echo '(未找到相关项)'",
        "elif [ -r /boot/config-${D}(uname -r) ]; then",
        "  grep -iE 'CONFIG_SECCOMP' /boot/config-${D}(uname -r)",
        "else",
        "  echo '✗ /proc/config.gz 不可读（很多手机内核不导出），无法确认编译选项；不猜测。'",
        "fi",
        "echo '--- 内核是否支持 seccomp sysctl ---'",
        "[ -d /proc/sys/kernel/seccomp ] && echo '是' || echo '否 / 未暴露'"
    ).joinToString("\n")

    /** ★ 写 actions_logged，写前备份、写后集合比对，不一致 exit 2 交给 Root 重试 */
    fun logSetScript(value: String): String {
        val v = safeActions(value)
        return listOf(
            "echo '=== 设置 seccomp 日志动作（actions_logged）==='",
            "p=/proc/sys/kernel/seccomp/actions_logged",
            "bak=/data/local/tmp/ht_seccomp_actions_logged.bak",
            "if [ ! -r \"${D}p\" ]; then echo '✗ 节点不存在，本机内核未提供该 sysctl'; exit 2; fi",
            "old=${D}(cat \"${D}p\" 2>/dev/null)",
            "echo \"原值：${D}old\"",
            "if [ ! -f \"${D}bak\" ]; then printf '%s\\n' \"${D}old\" > \"${D}bak\" 2>/dev/null && echo \"已备份到 ${D}bak\"; fi",
            "want='${v}'",
            "echo \"目标：${D}want\"",
            "if [ -z \"${D}want\" ]; then echo '✗ 目标为空（allow 不被内核接受，已剔除）'; exit 2; fi",
            "printf '%s\\n' \"${D}want\" > \"${D}p\" 2>/dev/null || { echo '✗ 写入失败（只读节点或权限不足）'; exit 2; }",
            "new=${D}(cat \"${D}p\" 2>/dev/null)",
            "echo \"回读：${D}new\"",
            "norm() { tr ' ' '\\n' | grep -v '^${D}' | sort -u | tr '\\n' ' '; }",
            "a=${D}(printf '%s' \"${D}want\" | norm)",
            "b=${D}(printf '%s' \"${D}new\" | norm)",
            "if [ \"${D}a\" = \"${D}b\" ]; then echo '✓ 已生效（回读集合一致；内核会按 actions_avail 顺序重排，属正常）';",
            "else echo '✗ 未生效：回读与目标不一致（可能被 SELinux / 只读挂载拦截）'; exit 2; fi"
        ).joinToString("\n")
    }

    /** 恢复：优先用备份，没备份就用 actions_avail 去掉 allow */
    fun logRestoreScript(): String = listOf(
        "echo '=== 恢复 seccomp 日志动作 ==='",
        "p=/proc/sys/kernel/seccomp/actions_logged",
        "av=/proc/sys/kernel/seccomp/actions_avail",
        "bak=/data/local/tmp/ht_seccomp_actions_logged.bak",
        "if [ ! -r \"${D}p\" ]; then echo '✗ 节点不存在'; exit 2; fi",
        "if [ -f \"${D}bak\" ]; then want=${D}(cat \"${D}bak\"); echo \"用备份恢复：${D}want\";",
        "elif [ -r \"${D}av\" ]; then want=${D}(cat \"${D}av\" | tr ' ' '\\n' | grep -v '^allow${D}' | grep -v '^${D}' | tr '\\n' ' '); echo \"无备份，用 actions_avail 去掉 allow：${D}want\";",
        "else echo '✗ 既无备份也无 actions_avail，不猜测默认值'; exit 2; fi",
        "printf '%s\\n' \"${D}want\" > \"${D}p\" 2>/dev/null || { echo '✗ 写入失败'; exit 2; }",
        "new=${D}(cat \"${D}p\" 2>/dev/null)",
        "echo \"回读：${D}new\"",
            "norm() { tr ' ' '\\n' | grep -v '^${D}' | sort -u | tr '\\n' ' '; }",
        "a=${D}(printf '%s' \"${D}want\" | norm); b=${D}(printf '%s' \"${D}new\" | norm)",
        "[ \"${D}a\" = \"${D}b\" ] && echo '✓ 已恢复' || { echo '✗ 回读不一致'; exit 2; }"
    ).joinToString("\n")

    /** v56 修订：软重启统一复用 ADB 单条命令 am restart 链（不再两步 stop; start 打头） */
    private fun restartLines(): List<String> = SeccompPolicyTools.softRestartLines()

    /** ★ 关闭：setenforce 0 + 回读 + 延迟重启 zygote（只是下发，不宣称已关） */
    fun offScript(): String = (listOf(
        "echo '=== 关闭应用 seccomp（AOSP zygote 路径）==='",
        "echo '原理：SetUpSeccompFilter 在 gIsSecurityEnforced=false 时直接 return；'",
        "echo '      setenforce 0 后重启 zygote，之后新 fork 的 app 进程才跳过 seccomp 安装。'",
        "if [ \"${D}(id -u)\" != \"0\" ]; then echo '✗ 需要 Root（本条不走 Shizuku）'; exit 2; fi",
        "echo -n '原 SELinux: '; getenforce 2>/dev/null",
        "setenforce 0 2>&1 || { echo '✗ setenforce 0 失败'; exit 2; }",
        "now=${D}(getenforce 2>/dev/null)",
        "echo \"现 SELinux: ${D}now\"",
        "case \"${D}now\" in *[Pp]ermissive*) ;; *) echo '✗ setenforce 未生效（user 版 ROM 可能禁止切换）'; exit 2;; esac"
    ) + restartLines() + listOf(
        "echo '✓ 已下发（仅代表 SELinux 已切换 + 重启已排队，不代表 seccomp 已关）'",
        "echo '→ 等桌面回来后执行「★ 验证应用进程 seccomp 模式」；若仍全为 2，说明本 ROM 不响应此路径。'",
        "echo '⚠ SELinux 现为 Permissive，是比 seccomp 更大的安全降级；用完请执行「★ 恢复应用 seccomp」。'"
    )).joinToString("\n")

    /** ★ 恢复：setenforce 1 + 回读 + 延迟重启 zygote */
    fun onScript(): String = (listOf(
        "echo '=== 恢复应用 seccomp（SELinux Enforcing + 重启 zygote）==='",
        "if [ \"${D}(id -u)\" != \"0\" ]; then echo '✗ 需要 Root'; exit 2; fi",
        "echo -n '原 SELinux: '; getenforce 2>/dev/null",
        "setenforce 1 2>&1 || { echo '✗ setenforce 1 失败'; exit 2; }",
        "now=${D}(getenforce 2>/dev/null)",
        "echo \"现 SELinux: ${D}now\"",
        "case \"${D}now\" in *[Ee]nforcing*) ;; *) echo '✗ setenforce 未生效'; exit 2;; esac"
    ) + restartLines() + listOf(
        "echo '✓ 已下发；等桌面回来后执行「★ 验证应用进程 seccomp 模式」确认新进程回到 FILTER(2)。'"
    )).joinToString("\n")

    /** 仅重启 zygote（让策略 / SELinux 变更对新进程生效） */
    fun zygoteRestartScript(): String = (listOf(
        "echo '=== 软重启 zygote / framework ==='",
        "if [ \"${D}(id -u)\" != \"0\" ]; then echo '✗ 需要 Root'; exit 2; fi"
    ) + restartLines() + listOf(
        "echo '✓ 已下发（am restart 同步执行；等桌面回来再验证）'"
    )).joinToString("\n")

    /** ★ 探测本机到底有哪些可改通道（不猜、不改） */
    fun diagScript(): String = listOf(
        "echo '=== 探测本机 seccomp 可改通道（只读）==='",
        "echo -n '身份：'; id",
        "echo -n 'SELinux：'; getenforce 2>/dev/null || echo '(不可用)'",
        "echo '--- ① 日志 sysctl ---'",
        "p=/proc/sys/kernel/seccomp/actions_logged",
        "if [ ! -e \"${D}p\" ]; then echo '✗ 节点不存在：无法改日志动作';",
        "elif [ -w \"${D}p\" ]; then echo '✓ 当前身份可写 actions_logged';",
        "else echo '⚠ 节点存在但当前身份不可写（需 Root 或 SELinux 放行）'; fi",
        "echo '--- ② SELinux / zygote 联动 ---'",
        "if [ \"${D}(id -u)\" = \"0\" ]; then echo '✓ 有 Root：可尝试 setenforce + 重启 zygote';",
        "else echo '✗ 无 Root：本条路径不可用（Shizuku shell 2000 不能 setenforce）'; fi",
        "echo -n 'getenforce 可执行：'; command -v getenforce >/dev/null 2>&1 && echo 是 || echo 否",
        "echo -n 'stop/start 可执行：'; command -v stop >/dev/null 2>&1 && echo 是 || echo 否",
        "echo '--- ③ 系统 policy 是否可写 ---'",
        "for d in /system/etc/seccomp_policy /vendor/etc/seccomp_policy; do",
        "  if [ -d \"${D}d\" ]; then",
        "    if [ -w \"${D}d\" ]; then echo \"⚠ ${D}d 可写（少见）\"; else echo \"✗ ${D}d 只读，v56 G41 走 bind mount 覆盖（不动物理块），或 remount rw 兜底\"; fi",
        "  fi",
        "done",
        "echo '--- ④ 已知不可做 ---'",
        "echo '✗ 移除已装 filter：内核单向不可逆，用户态 su 做不到（只有 KernelSU 等内核模块能摘）'",
        "echo '✗ prctl(PR_SET_SECCOMP, SECCOMP_DISABLE)：内核无此宏，对 filter 模式进程只会 EINVAL'",
        "echo '=== 结论：① 日志动作 ② zygote 联动（需 Root 且必须验证）③ v56 G41 替换 policy（需 Root + dry-run）==='"
    ).joinToString("\n")
}
