package com.hyper.toolbox.core

/**
 * root 分区镜像命令。全部走 `dd if=... of=/dev/block/by-name/...`，
 * 不依赖 busybox，变量用 toybox sh 语法；Kotlin 里用 D 拼出字面 `$`，避免被模板插值吃掉。
 *
 * 这些命令**直接写块设备**，刷错分区 = 变砖。能力表里全部标 DANGER 并二次确认。
 */
object PartitionScripts {

    private val D = "${'$'}"
    private const val BASE = "/sdcard/Download/HyperToolbox"

    /** 字库 / 基带 / 校准相关分区名（玩机圈「字库」= EFS / modemst / NVRAM 一类） */
    private const val ZIKU_RE =
        "^(modemst|fsg|efs|nvram|nvdata|nvcfg|protect|proinfo|persist|frp|oem|carrier|sec|devinfo|param|para|metadata|misc|modem|dsp|tz|keymaster|cmnlib|lk|boot_para|seccfg|otp)"

    /** 分区名白名单：只允许 by-name 下常见字符，杜绝路径穿越与命令注入 */
    fun safePart(v: String?): String = (v ?: "").filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }.take(64)

    /** 分区名为空时绝不能拼出 /dev/block/by-name/ 这个目录本身 */
    private fun guard(part: String): String? =
        if (part.isBlank()) "echo '✗ 分区名为空或含非法字符，拒绝执行'" else null

    fun list(): String = listOf(
        "echo '=== /dev/block/by-name 软链 ==='",
        "ls -l /dev/block/by-name/ 2>&1 | head -160",
        "echo '=== /proc/partitions ==='",
        "cat /proc/partitions 2>&1 | head -80",
        "echo '=== 逐个大小（blockdev 不可用时显示 ?）==='",
        "for p in ${D}(ls /dev/block/by-name/ 2>/dev/null); do " +
            "s=${D}(blockdev --getsize64 /dev/block/by-name/${D}p 2>/dev/null || echo '?'); " +
            "echo \"${D}p ${D}s bytes\"; done | head -100",
        "echo '=== 动态分区（super）==='",
        "lpdump 2>&1 | head -60 || true",
        "echo '=== 提醒 ==='",
        "echo 'by-name 下的名字可直接用于本组「读取 / 刷写分区」能力，不需要完整 /dev/block/... 路径。'"
    ).joinToString("\n")

    fun size(part: String): String = guard(part) ?: listOf(
        "echo '=== 目标 ==='",
        "ls -l /dev/block/by-name/$part 2>&1",
        "readlink -f /dev/block/by-name/$part 2>&1",
        "echo '=== 大小 ==='",
        "blockdev --getsize64 /dev/block/by-name/$part 2>&1 || echo '(blockdev 不可用，看 /proc/partitions)'",
        "grep -i ${q(part)} /proc/partitions 2>&1 || true"
    ).joinToString("\n")

    /** out 已由 q() 单引号转义 */
    fun read(part: String, out: String): String = guard(part) ?: listOf(
        "mkdir -p $BASE 2>/dev/null",
        "echo '=== 读取前 ==='",
        "ls -l /dev/block/by-name/$part 2>&1",
        "blockdev --getsize64 /dev/block/by-name/$part 2>/dev/null || true",
        "echo '=== dd 读取中（大分区可能要几分钟）==='",
        "dd if=/dev/block/by-name/$part of=$out bs=4M 2>&1 || echo '✗ dd 读取失败'",
        "sync",
        "echo '=== 结果 ==='",
        "ls -lh $out 2>&1",
        "sha256sum $out 2>&1 || true",
        "echo '⚠ 镜像含原始数据，含隐私请自行保管，别外传。'"
    ).joinToString("\n")

    /** img 已由 q() 转义；刷写前先备份目标分区到 BASE，失败不静默 */
    fun write(img: String, part: String): String = guard(part) ?: listOf(
        "mkdir -p $BASE 2>/dev/null",
        "echo '=== 镜像 ==='",
        "ls -lh $img 2>&1 || { echo '✗ 镜像不存在，拒绝执行'; exit 1; }",
        "sha256sum $img 2>&1 || true",
        "echo '=== 目标分区 ==='",
        "ls -l /dev/block/by-name/$part 2>&1 || { echo '✗ 分区不存在，拒绝执行'; exit 1; }",
        "blockdev --getsize64 /dev/block/by-name/$part 2>/dev/null || true",
        "echo '=== 先备份目标分区（同目录 .bak）==='",
        "dd if=/dev/block/by-name/$part of=$BASE/${part}-before-flash.img bs=4M 2>&1 || echo '(备份失败，继续刷写但风险更高)'",
        "echo '=== 开始刷写 ==='",
        "dd if=$img of=/dev/block/by-name/$part bs=4M 2>&1 || { echo '✗ dd 刷写失败'; exit 1; }",
        "sync",
        "echo '=== 完成 ==='",
        "echo '刷写结束。请核对是否能正常开机；若失败，用刚备份的 before-flash 镜像恢复。'"
    ).joinToString("\n")

    /** 备份字库：自动探测并 dd 出全部匹配分区，再打包 + 校验和 */
    fun backupZiku(): String = listOf(
        "mkdir -p $BASE 2>/dev/null",
        "OUT=$BASE/ziku-${D}(date +%Y%m%d-%H%M%S)",
        "mkdir -p ${D}OUT",
        "echo \"输出目录：${D}OUT\"",
        "echo '=== 探测字库 / 基带 / 校准分区 ==='",
        "LIST=${D}(ls /dev/block/by-name/ 2>/dev/null | grep -iE '$ZIKU_RE' || true)",
        "echo \"${D}LIST\"",
        "echo '=== 逐个 dd（大分区可能要几分钟）==='",
        "for p in ${D}LIST; do",
        "  echo \"--- ${D}p ---\"",
        "  blockdev --getsize64 /dev/block/by-name/${D}p 2>/dev/null || true",
        "  dd if=/dev/block/by-name/${D}p of=${D}OUT/${D}p.img bs=4M 2>&1 || echo \"✗ 读取失败 ${D}p\"",
        "done",
        "echo '=== 校验和 ==='",
        "sha256sum ${D}OUT/*.img > ${D}OUT/SHA256SUMS.txt 2>&1 || true",
        "cat ${D}OUT/SHA256SUMS.txt 2>&1 || true",
        "echo '=== 打包 ==='",
        "tar -czf ${D}OUT.tar.gz -C $BASE ${D}(basename ${D}OUT) 2>&1 || echo '(tar 不可用，镜像仍在目录里)'",
        "echo '=== 结果与设备信息 ==='",
        "ls -lh ${D}OUT/ 2>&1 | head -60",
        "ls -lh ${D}OUT.tar.gz 2>&1 || true",
        "getprop ro.product.model; getprop ro.bootloader; getprop ro.serialno 2>/dev/null || true",
        "echo \"⚠ 备份含 IMEI / 基带校准 / 网络锁 / 加密密钥材料，别外传；恢复务必用同一台同版本设备。\""
    ).joinToString("\n")

    /** backup 已由 q() 转义 */
    fun verify(backup: String): String = listOf(
        "echo '=== 镜像清单 ==='",
        "ls -lh $backup 2>&1 | head -60",
        "echo '=== 校验 ==='",
        "if [ -f $backup/SHA256SUMS.txt ]; then cd $backup && sha256sum -c SHA256SUMS.txt 2>&1; else echo '(没有 SHA256SUMS.txt，改用逐个 sha256sum)'; sha256sum $backup/*.img 2>&1; fi"
    ).joinToString("\n")

    /** backup 已由 q() 转义 */
    fun restoreZiku(backup: String): String = listOf(
        "echo '=== 备份目录 ==='",
        "ls -lh $backup/*.img 2>&1 | head -60 || { echo '✗ 没找到 .img，拒绝执行'; exit 1; }",
        "echo '=== 校验（不通过也只警告）==='",
        "if [ -f $backup/SHA256SUMS.txt ]; then cd $backup && sha256sum -c SHA256SUMS.txt 2>&1 || echo '⚠ 校验未通过，仍继续'; fi",
        "echo '=== 逐个恢复 ==='",
        "for f in $backup/*.img; do",
        "  p=${D}(basename ${D}f .img)",
        "  if [ -e /dev/block/by-name/${D}p ]; then",
        "    echo \"--- 写入 ${D}p ---\"",
        "    dd if=${D}f of=/dev/block/by-name/${D}p bs=4M 2>&1 || echo \"✗ 写入失败 ${D}p\"",
        "  else echo \"跳过：本设备没有 ${D}p\"; fi",
        "done",
        "sync",
        "echo '=== 完成 ==='",
        "echo '⚠ 基带数据已改写，建议立即重启并检查 IMEI / 信号；跨机型或跨版本恢复可能导致无服务。'"
    ).joinToString("\n")

    fun flashImage(img: String, part: String): String = guard(part) ?: listOf(
        "echo '=== 老式 flash_image 通道 ==='",
        "command -v flash_image 2>&1 || echo '(本机没有 flash_image，请用「刷写分区」走 dd)'",
        "flash_image $part $img 2>&1 || echo '✗ flash_image 失败'"
    ).joinToString("\n")

    fun dynamic(): String = listOf(
        "echo '=== 动态分区 / super ==='",
        "lpdump 2>&1 | head -120 || true",
        "echo '=== lpunpack 可用性 ==='",
        "command -v lpunpack 2>&1 || echo '(不可用)'",
        "echo '=== 挂载点 ==='",
        "mount 2>&1 | grep -E ' / |/system|/vendor|/product' | head -30"
    ).joinToString("\n")
}
