package com.hyper.toolbox.core

/**
 * v56：Seccomp policy 编辑的安全护栏（用户图 115 的四条规范）。
 *
 * 1) 按用户意见，zygote 不再硬禁：所有 *.policy 都可选，但 zygote / init /
 *    system_server 会在确认弹窗里额外警示「改错整机起不来」。
 * 2) 改前自动备份到 /sdcard/Download/HyperToolbox/seccomp-backups，
 *    页面常驻「可回滚」卡片，一键恢复 + 软重启。
 * 3) 写入前先 dry-run：结构校验 + 内置静态 aarch64 ELF 在子进程里真正
 *    prctl(PR_SET_SECCOMP, FILTER) 安装 filter 并 exec /system/bin/true，
 *    只有 FULL_PASS 才允许写 /system。helper 由 keystone 汇编生成、随脚本 base64 释放，
 *    不需要 NDK / libc；非 arm64 或没有 base64 时如实标 STRUCT_ONLY，不装万能。
 * 4) 确认弹窗写明「这项改错可能导致无法开机，恢复需要 recovery」。
 *
 * 写入优先 mount -o bind 单文件覆盖（不动物理块、不破 AVB、重启自动消失），
 * 失败才尝试 remount rw + cp（危险，标 DANGER）；两种都回读 sha256 校验。
 * 软重启按用户意见改成 ADB 单条命令 am restart 优先（不再两步 stop; start 打头），
 * 输出文本判定 + 回读 zygote pid，没换补 ctl.restart zygote，最后才 stop; start。
 */
object SeccompPolicyTools {

    /** Kotlin 字符串模板里用来输出裸 $ 的字符 */
    private val D = "$"

    /** 372 字节的静态 aarch64 ELF（base64），用于真实加载 dry-run */
    private const val HELPER_B64 = "f0VMRgIBAQAAAAAAAAAAAAIAtwABAAAAeABAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAAAAEAAOAABAAAAAAAAAAEAAAAHAAAAAAAAAAAAAAAAAEAAAAAAAAAAQAAAAAAAdAEAAAAAAACUQQAAAAAAAAAQAAAAAAAA4QtA+WAMgJICAIDSCAeA0gEAANQfAADxqwYAVPMDAKrJBgAQ4AMTquEDCaoCAIjS6AeA0gEAANQfIADxiwUAVPQDAKrgAxOqKAeA0gEAANSVCkCS1QQAtZX+Q9O/AiDxaAQAVAoAiNIqAQqLVQEAeUkFAPnABIDSIQCA0gIAgNIDAIDSBACA0ugUgNIBAADUHwAA8csCAFTAAoDSQQCA0uIDCqoDAIDSBACA0ugUgNIBAADUHwAA8aEBAFThD0D5S0EAkWEBAPl/BQD54AMBquEDC6riAx+qqBuA0gEAANTgD4DSqAuA0gEAANQgAIDSqAuA0gEAANQfIAPV"

    const val BACKUP_DIR = "/sdcard/Download/HyperToolbox/seccomp-backups"
    const val OK_MARK = "/data/local/tmp/ht_sc_dryrun.ok"
    const val BEGIN = "__HT_SCPOL_BEGIN__"
    const val END = "__HT_SCPOL_END__"

    private fun q(v: String): String = "'" + v.replace("'", "'\\''") + "'"

    data class PolicyRow(val path: String, val size: String, val sha: String,
                         val writable: String, val risk: String) {
        val name: String get() = path.substringAfterLast('/')
    }
    data class BackupRow(val bak: String, val target: String, val sha: String, val time: String)

    /** 只取块内行，避免命令回显 / ROM 多余输出污染解析（v35 滚木教训） */
    private fun block(raw: String): List<String> {
        val out = mutableListOf<String>()
        var inside = false
        for (l in raw.lineSequence()) {
            if (l.trim() == END) break
            if (inside) out.add(l)
            if (l.trim() == BEGIN) inside = true
        }
        return out
    }

    fun parseList(raw: String): List<PolicyRow> = block(raw).mapNotNull {
        val p = it.split('|')
        if (p.size < 5 || p[0] != "F") return@mapNotNull null
        val n = p[1].substringAfterLast('/').lowercase()
        val risk = when {
            n.contains("zygote") || n.contains("system_server") || n.startsWith("init") -> "⚠ 高危（整机）"
            n.contains("untrusted_app") -> "推荐"
            n.contains("isolated") || n.contains("app_zygote") -> "注意"
            else -> "一般"
        }
        PolicyRow(p[1], p[2], p[3], p[4], risk)
    }

    fun parseBackups(raw: String): List<BackupRow> = block(raw).mapNotNull {
        val p = it.split('|')
        if (p.size < 5 || p[0] != "R") return@mapNotNull null
        BackupRow(p[1], p[2], p[3], p[4])
    }

    fun parseMount(raw: String): String = block(raw)
        .firstOrNull { it.startsWith("M|") }?.removePrefix("M|").orEmpty()
        .ifBlank { "（当前没有 seccomp_policy 的 bind 覆盖）" }

    fun dryRunVerdict(raw: String): String = when {
        raw.contains("DRYRUN=FULL_PASS") -> "FULL_PASS"
        raw.contains("DRYRUN=STRUCT_ONLY") -> "STRUCT_ONLY"
        raw.contains("DRYRUN=FAIL") -> "FAIL"
        else -> "UNKNOWN"
    }

    /**
     * v56 修订（用户意见）：ADB 本来就有单条命令 am restart 直接软重启
     * （重启 system_server / framework），不再用两步 stop; start 打头 ——
     * 那会先把整个 framework 停掉，start 失败就起不来，确实奇葩。
     * 每级都按输出文本判定（失败时退出码照样可能是 0），并回读 zygote pid：
     * 没换就补 setprop ctl.restart zygote，仍未换直接报 ✗，最后才 stop; start。
     * 只报「已下发」，生效一律交给 sc.verify / 可回滚状态页去验。
     */
    fun softRestartLines(): List<String> = listOf(
        "echo '=== 软重启（ADB 单条命令 am restart 优先）==='",
        "zp=${D}(pidof zygote zygote64 2>/dev/null)",
        "echo \"重启前 zygote pid: ${D}{zp:-读不到}\"",
        "mode=none",
        "out=${D}(am restart 2>&1); rc=${D}?",
        "echo \"am restart 输出: ${D}{out:-(空)} (rc=${D}rc)\"",
        "case \"${D}out\" in",
        "  *'unknown command'*|*'Error'*|*'Permission Denial'*|*'not allowed'*) echo '→ am restart 不可用，走下一级' ;;",
        "  *) [ \"${D}rc\" -eq 0 ] && mode=am_restart ;;",
        "esac",
        "[ \"${D}mode\" = am_restart ] && echo '✓ am restart 已下发（单条 ADB 命令重启 system_server / framework）'",
        "if [ \"${D}mode\" = am_restart ]; then",
        "  sleep 3",
        "  zp2=${D}(pidof zygote zygote64 2>/dev/null)",
        "  echo \"重启后 zygote pid: ${D}{zp2:-读不到}\"",
        "  if [ -n \"${D}zp\" ] && [ \"${D}zp\" = \"${D}zp2\" ]; then",
        "    echo '→ zygote pid 未变，补 setprop ctl.restart zygote'",
        "    if setprop ctl.restart zygote 2>&1; then mode=ctl_restart; sleep 2; else echo '→ ctl.restart 失败'; fi",
        "    zp3=${D}(pidof zygote zygote64 2>/dev/null)",
        "    echo \"补刀后 zygote pid: ${D}{zp3:-读不到}\"",
        "    if [ -n \"${D}zp\" ] && [ \"${D}zp\" = \"${D}zp3\" ]; then echo '✗ zygote 仍未重启，不装成功'; exit 2; fi",
        "  fi",
        "fi",
        "if [ \"${D}mode\" = none ]; then",
        "  echo '→ 最后手段：stop; start（两步，会短暂黑屏）'",
        "  stop 2>&1 || echo '(stop 返回非 0，继续)'",
        "  sleep 1",
        "  start 2>&1 || echo '(start 返回非 0)'",
        "  mode=stop_start",
        "fi",
        "echo \"✓ 软重启已下发（通道=${D}mode）；命令返回 0 不等于生效\"",
        "echo '→ 等桌面回来后跑「★ 验证应用进程 seccomp」或「查看可回滚状态」确认'"
    )

    fun softRebootScript(): String = softRestartLines().joinToString("\n")

    fun listScript(): String = listOf(
        "echo '=== 系统 seccomp policy 文件（只读）==='",
        "echo '__HT_SCPOL_BEGIN__'",
        "for d in /system/etc/seccomp_policy /vendor/etc/seccomp_policy /system_ext/etc/seccomp_policy /product/etc/seccomp_policy; do",
        "  [ -d \"${D}d\" ] || continue",
        "  for f in \"${D}d\"/*.policy; do",
        "    [ -f \"${D}f\" ] || continue",
        "    s=${D}(stat -c %s \"${D}f\" 2>/dev/null)",
        "    h=${D}(sha256sum \"${D}f\" 2>/dev/null | cut -c1-16)",
        "    w=ro; [ -w \"${D}f\" ] && w=rw",
        "    echo \"F|${D}f|${D}s|${D}h|${D}w\"",
        "  done",
        "done",
        "echo '__HT_SCPOL_END__'",
        "echo '说明：*.policy 是编译好的 BPF 字节码（sock_filter[]），不是文本；改错可能无法开机。'"
    ).joinToString("\n")

    fun statusScript(): String = listOf(
        "echo '=== 可回滚状态（/sdcard 备份 + 当前覆盖）==='",
        "echo '__HT_SCPOL_BEGIN__'",
        "bd=/sdcard/Download/HyperToolbox/seccomp-backups",
        "if [ -d \"${D}bd\" ]; then",
        "  for m in \"${D}bd\"/*.meta; do",
        "    [ -f \"${D}m\" ] || continue",
        "    b=\"${D}{m%.meta}\"",
        "    [ -f \"${D}b\" ] || continue",
        "    t=${D}(head -1 \"${D}m\" 2>/dev/null)",
        "    sha=${D}(tail -1 \"${D}m\" 2>/dev/null)",
        "    tm=${D}(stat -c %y \"${D}b\" 2>/dev/null | cut -c1-19)",
        "    echo \"R|${D}b|${D}t|${D}sha|${D}tm\"",
        "  done",
        "fi",
        "echo \"M|${D}(mount 2>/dev/null | grep seccomp_policy | head -3 | tr '\\n' ';')\"",
        "echo '__HT_SCPOL_END__'"
    ).joinToString("\n")

    fun backupScript(target: String): String = listOf(
        "echo '=== 备份 policy 到 /sdcard ==='",
        "t=${q(target)}",
        "[ -f \"${D}t\" ] || { echo '✗ 目标不存在'; exit 2; }",
        "bd=/sdcard/Download/HyperToolbox/seccomp-backups",
        "mkdir -p \"${D}bd\" 2>/dev/null || { echo '✗ /sdcard 不可写（需要管理所有文件权限或 Root）'; exit 2; }",
        "ts=${D}(date +%Y%m%d_%H%M%S)",
        "bak=\"${D}bd/${D}(basename \"${D}t\").${D}ts.bak\"",
        "cp \"${D}t\" \"${D}bak\" 2>/dev/null || { echo '✗ 复制失败'; exit 2; }",
        "sha=${D}(sha256sum \"${D}bak\" | cut -d' ' -f1)",
        "printf '%s\\n%s\\n' \"${D}t\" \"${D}sha\" > \"${D}bak.meta\"",
        "echo '__HT_SCPOL_BEGIN__'",
        "echo \"B|${D}bak|${D}t|${D}ts|${D}sha\"",
        "echo '__HT_SCPOL_END__'",
        "echo \"✓ 已备份到 ${D}bak\"",
        "echo \"✓ 原文件 sha256：${D}sha\""
    ).joinToString("\n")

    fun dryRunScript(cand: String): String = listOf(
        "echo '=== Seccomp policy dry-run（不写 /system）==='",
        "c=${q(cand)}",
        "h=/data/local/tmp/ht_sc_dryrun_arm64",
        "ok=/data/local/tmp/ht_sc_dryrun.ok",
        "rm -f \"${D}ok\"",
        "[ -f \"${D}c\" ] || { echo '✗ 候选文件不存在'; exit 2; }",
        "sz=${D}(stat -c %s \"${D}c\" 2>/dev/null)",
        "echo \"候选：${D}c\"",
        "echo \"大小：${D}sz 字节\"",
        "[ \"${D}sz\" -ge 8 ] || { echo '✗ 太小，不像 BPF policy'; exit 2; }",
        "[ ${D}((sz % 8)) -eq 0 ] || { echo '✗ 不是 sock_filter[] 的 8 字节整数倍'; exit 2; }",
        "[ ${D}((sz / 8)) -le 2048 ] || { echo '✗ 指令数超过 2048'; exit 2; }",
        "code0=${D}(tail -c 8 \"${D}c\" | od -An -tu1 -v | awk '{print ${D}1; exit}')",
        "[ \"${D}code0\" = \"6\" ] || { echo \"✗ 末条指令不是 BPF_RET（code=${D}code0）\"; exit 2; }",
        "echo '✓ 结构校验通过（8 字节对齐 / 指令数 / 末条 RET）'",
        "abi=${D}(getprop ro.product.cpu.abi 2>/dev/null)",
        "case \"${D}abi\" in *arm64*|*aarch64*) ;; *) echo \"⚠ 真实加载未执行：仅支持 arm64（本机 ${D}abi）\"; echo 'DRYRUN=STRUCT_ONLY'; exit 0;; esac",
        "if command -v base64 >/dev/null 2>&1; then",
        "  printf '%s' '${HELPER_B64}' | base64 -d > \"${D}h\" 2>/dev/null || { echo '✗ helper 释放失败'; exit 2; }",
        "elif command -v toybox >/dev/null 2>&1; then",
        "  printf '%s' '${HELPER_B64}' | toybox base64 -d > \"${D}h\" 2>/dev/null || { echo '✗ helper 释放失败'; exit 2; }",
        "else",
        "  echo '⚠ 本机无 base64，真实加载未执行（仅结构校验）'",
        "  echo 'DRYRUN=STRUCT_ONLY'",
        "  exit 0",
        "fi",
        "chmod 755 \"${D}h\" || { echo '✗ helper 不可执行'; exit 2; }",
        "echo '→ 子进程安装新 filter 并 exec /system/bin/true ...'",
        "\"${D}h\" \"${D}c\" /system/bin/true",
        "rc=${D}?",
        "if [ \"${D}rc\" -eq 0 ]; then",
        "  sha=${D}(sha256sum \"${D}c\" | cut -d' ' -f1)",
        "  printf '%s\\n' \"${D}sha\" > \"${D}ok\"",
        "  echo '✓ 真实加载通过：filter 安装成功，测试程序在 filter 下正常退出'",
        "  echo \"✓ 已写通过标记（sha=${D}sha）\"",
        "  echo 'DRYRUN=FULL_PASS'",
        "else",
        "  echo \"✗ 真实加载失败（退出码 ${D}rc；SIGSYS=31 说明新 policy 杀了测试程序，EINVAL 说明装不上）\"",
        "  echo 'DRYRUN=FAIL'",
        "  echo '未改动 /system。换一个 policy 再试。'",
        "  exit 2",
        "fi"
    ).joinToString("\n")

    fun applyScript(target: String, cand: String): String = listOf(
        "echo '=== 应用 policy 到 /system（DANGER）==='",
        "t=${q(target)}",
        "c=${q(cand)}",
        "ok=/data/local/tmp/ht_sc_dryrun.ok",
        "stage=/data/local/tmp/ht_sc_apply.policy",
        "[ -f \"${D}ok\" ] || { echo '✗ 没有 dry-run 通过标记，拒绝写入（请先跑 dry-run 并 FULL_PASS）'; exit 2; }",
        "want=${D}(sha256sum \"${D}c\" | cut -d' ' -f1)",
        "[ \"${D}want\" = \"${D}(cat \"${D}ok\")\" ] || { echo '✗ 候选文件已变，与 dry-run 通过时 sha 不一致，请重新 dry-run'; exit 2; }",
        "[ -f \"${D}t\" ] || { echo '✗ 目标 policy 不存在'; exit 2; }",
        "bd=/sdcard/Download/HyperToolbox/seccomp-backups",
        "mkdir -p \"${D}bd\" 2>/dev/null",
        "ts=${D}(date +%Y%m%d_%H%M%S)",
        "bak=\"${D}bd/${D}(basename \"${D}t\").${D}ts.bak\"",
        "if cp \"${D}t\" \"${D}bak\" 2>/dev/null; then",
        "  printf '%s\\n%s\\n' \"${D}t\" \"${D}(sha256sum \"${D}bak\" | cut -d' ' -f1)\" > \"${D}bak.meta\"",
        "  echo \"✓ 改前已备份：${D}bak\"",
        "else",
        "  echo '⚠ 备份失败（仍继续，但将没有一键回滚）'",
        "fi",
        "cp \"${D}c\" \"${D}stage\" 2>/dev/null || { echo '✗ 暂存失败'; exit 2; }",
        "chmod 644 \"${D}stage\"",
        "applied=0; mode=none",
        "umount \"${D}t\" 2>/dev/null",
        "if mount -o bind \"${D}stage\" \"${D}t\" 2>/dev/null; then applied=1; mode=bind; fi",
        "if [ \"${D}applied\" -eq 0 ]; then",
        "  if mount -o rw,remount /system 2>/dev/null; then",
        "    if cp \"${D}stage\" \"${D}t\" 2>/dev/null; then applied=1; mode=rw; fi",
        "    mount -o ro,remount /system 2>/dev/null",
        "  fi",
        "fi",
        "[ \"${D}applied\" -eq 1 ] || { echo '✗ 两种写入通道都失败（动态分区 / AVB / SELinux）；/system 未改动'; exit 2; }",
        "now=${D}(sha256sum \"${D}t\" | cut -d' ' -f1)",
        "echo \"回读 sha256：${D}now\"",
        "[ \"${D}now\" = \"${D}want\" ] || { echo '✗ 回读不一致，未真正生效'; [ \"${D}mode\" = bind ] && umount \"${D}t\" 2>/dev/null; exit 2; }",
        "echo \"✓ 已生效（写入模式=${D}mode / 回读一致）\"",
        "echo '__HT_SCPOL_BEGIN__'",
        "echo \"A|${D}t|${D}mode|${D}want|${D}bak\"",
        "echo '__HT_SCPOL_END__'",
        "echo '→ 现在点【软重启】让 zygote 重读 policy；bind 模式重启后自动消失（天然可回滚）。'",
        "echo '⚠ 若写错可能导致无法开机，恢复需要 recovery —— /sdcard 备份别删'"
    ).joinToString("\n")

    fun restoreScript(bak: String): String = (listOf(
        "echo '=== 一键恢复 + 软重启 ==='",
        "b=${q(bak)}",
        "t=${D}(head -1 \"${D}b.meta\" 2>/dev/null)",
        "[ -n \"${D}t\" ] || { echo '✗ 读不到备份元数据（.meta 缺失）'; exit 2; }",
        "[ -f \"${D}b\" ] || { echo '✗ 备份文件不存在'; exit 2; }",
        "want=${D}(sha256sum \"${D}b\" | cut -d' ' -f1)",
        "stage=/data/local/tmp/ht_sc_restore.policy",
        "cp \"${D}b\" \"${D}stage\" 2>/dev/null || { echo '✗ 暂存失败'; exit 2; }",
        "umount \"${D}t\" 2>/dev/null",
        "restored=0; mode=none",
        "if mount -o bind \"${D}stage\" \"${D}t\" 2>/dev/null; then restored=1; mode=bind; fi",
        "if [ \"${D}restored\" -eq 0 ]; then",
        "  if mount -o rw,remount /system 2>/dev/null; then",
        "    if cp \"${D}stage\" \"${D}t\" 2>/dev/null; then restored=1; mode=rw; fi",
        "    mount -o ro,remount /system 2>/dev/null",
        "  fi",
        "fi",
        "[ \"${D}restored\" -eq 1 ] || { echo '✗ 恢复写入失败'; exit 2; }",
        "now=${D}(sha256sum \"${D}t\" | cut -d' ' -f1)",
        "[ \"${D}now\" = \"${D}want\" ] || { echo '✗ 回读不一致，恢复未生效'; exit 2; }",
        "echo \"✓ 已恢复原 policy（模式=${D}mode / sha 一致）\"",
        ""
    ) + softRestartLines()).joinToString("\n")
}
