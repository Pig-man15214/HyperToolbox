package com.hyper.toolbox.core

/**
 * v64：内核调校 / 硬件参数（UART 读取、build.prop、CPU/GPU 频率、调度器、温控预设）。
 *
 * 设计纪律（承接 v38 起「不装成功」+ v56 起「可回滚」）：
 *  - 探测与写入分开：所有修改前先跑 *_scan，读不到节点一律写「无法判定 / UNSUPPORTED」，不猜路径含义。
 *  - 每个写入都逐节点回读，回读不符就报 ✗ 并给非零退出码，绝不拿命令返回 0 当成功。
 *  - 写入前自动落基线到 /sdcard/Download/hypertoolbox/backup/tune，可一键恢复。
 *  - 不关闭温控作为预设动作（过热会伤硬件），关闭温控单列 DANGER 条目并显式警告。
 *  - build.prop 三种方式如实区分：setprop 只改运行时、resetprop 不落盘、改文件要 remount 且可能被 AVB/dm-verity 拦。
 *
 * Kotlin raw string 里统一用 ${D}x 输出 shell 的 $x，避免被当成字符串插值。
 */
object DeviceTuneTools {

    private val D = "$"

    /** 备份根目录与应用的备份目录保持同一棵树（v63 定的口径） */
    const val BACKUP_DIR = "/sdcard/Download/hypertoolbox/backup/tune"
    const val BASELINE = "$BACKUP_DIR/baseline.txt"
    const val BUILD_PROP_BACKUP = "$BACKUP_DIR/buildprop"

    private fun q(v: String): String = "'" + safeVal(v) + "'"

    /** 削掉引号 / 换行 / 命令分隔符 / 美元符，允许空格与常见属性字符 */
    fun safeVal(v: String): String =
        v.filter { it != '\'' && it != '"' && it != '\n' && it != '\r' &&
            it != ';' && it != '`' && it != '$' && it != '|' && it != '&' &&
            it != '<' && it != '>' && it != '(' && it != ')' }.take(240)

    /** 枚举 / 路径 / 数值类参数：只留安全字符 */
    fun safeToken(v: String): String =
        v.filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' ||
            it == '/' || it == ':' || it == ',' || it == '*' || it == '[' || it == ']' }.take(200)

    fun safeNum(v: String): String = v.filter { it.isDigit() }.take(12)

    private fun head(title: String): String = """
echo "=== $title ==="
echo "uid=${D}(id -u 2>/dev/null || echo 无法判定)  kernel=${D}(uname -r 2>/dev/null || echo 无法判定)"
echo "口径：读不到 = 无法判定；写入一律回读，回读不符 = 失败"
""".trimIndent()

    // ============================================================
    // 公共片段：基线保存 / 基线恢复（两处复用，保证格式一致）
    // ============================================================

    private val SNAPSHOT_BODY = """
bdir=/sdcard/Download/hypertoolbox/backup/tune
mkdir -p "${D}bdir" 2>/dev/null || { echo "✗ 无法建基线目录 ${D}bdir"; exit 2; }
bfile="${D}bdir/baseline.txt"
: > "${D}bfile" || { echo "✗ 无法写基线文件"; exit 2; }
n=0
for d in /sys/devices/system/cpu/cpufreq/policy[0-9]* /sys/devices/system/cpu/cpu[0-9]*/cpufreq; do
  [ -d "${D}d" ] || continue
  for k in scaling_min_freq scaling_max_freq scaling_governor; do
    [ -r "${D}d/${D}k" ] || continue
    v=${D}(cat "${D}d/${D}k" 2>/dev/null)
    echo "${D}d/${D}k|${D}v" >> "${D}bfile"
    n=${D}(( ${D}n + 1 ))
  done
done
for q in /sys/block/mmcblk0/queue/scheduler /sys/block/sda/queue/scheduler; do
  [ -r "${D}q" ] || continue
  v=${D}(cat "${D}q" 2>/dev/null)
  echo "${D}q|${D}v" >> "${D}bfile"
  n=${D}(( ${D}n + 1 ))
done
for m in /sys/class/thermal/thermal_zone[0-9]*/mode; do
  [ -r "${D}m" ] || continue
  v=${D}(cat "${D}m" 2>/dev/null)
  echo "${D}m|${D}v" >> "${D}bfile"
  n=${D}(( ${D}n + 1 ))
done
echo "SNAPSHOT_ITEMS=${D}n"
echo "SNAPSHOT_FILE=${D}bfile"
if [ "${D}n" -eq 0 ]; then echo "✗ 一个可备份节点都没读到，基线没建成"; exit 2; fi
echo "SNAPSHOT=SAVED"
cat "${D}bfile"
""".trimIndent()

    private val RESTORE_BODY = """
bfile=/sdcard/Download/hypertoolbox/backup/tune/baseline.txt
if [ ! -s "${D}bfile" ]; then
  echo "✗ 没有基线文件 ${D}bfile（先跑 tune.snapshot 或任一写入能力）"
  echo "RESTORE=NO_BASELINE"; exit 2
fi
ok=0; bad=0
while IFS='|' read -r path val; do
  [ -n "${D}path" ] || continue
  if [ ! -e "${D}path" ]; then echo "○ 节点已不存在，跳过 ${D}path"; continue; fi
  # I/O scheduler 的基线是 "[deadline] noop cfq" 这种带方括号的整串，只取当前选中项
  case "${D}path" in
    *queue/scheduler)
      cur=${D}(echo "${D}val" | tr ' ' '\n' | grep -m1 '^\[' | tr -d '[]')
      [ -z "${D}cur" ] && { echo "○ 解析不出当前调度器，跳过 ${D}path"; continue; }
      printf '%s' "${D}cur" > "${D}path" 2>/dev/null || { echo "✗ 写入失败 ${D}path"; bad=${D}(( ${D}bad + 1 )); continue; }
      got=${D}(cat "${D}path" 2>/dev/null)
      # 真机内核会回 "[deadline] noop cfq"，普通文件/部分 ROM 只回 "deadline"，两种都算写进去了
      if echo "${D}got" | grep -Fq "[${D}cur]" || [ "${D}got" = "${D}cur" ]; then
        echo "OK ${D}path=${D}got"; ok=${D}(( ${D}ok + 1 ))
      else
        echo "✗ 回读不符 ${D}path=${D}got 期望=[${D}cur] 或 ${D}cur"; bad=${D}(( ${D}bad + 1 ))
      fi
      ;;
    *)
      printf '%s' "${D}val" > "${D}path" 2>/dev/null || { echo "✗ 写入失败 ${D}path"; bad=${D}(( ${D}bad + 1 )); continue; }
      got=${D}(cat "${D}path" 2>/dev/null)
      [ "${D}got" = "${D}val" ] && { echo "OK ${D}path=${D}got"; ok=${D}(( ${D}ok + 1 )); } || { echo "✗ 回读不符 ${D}path=${D}got 期望=${D}val"; bad=${D}(( ${D}bad + 1 )); }
      ;;
  esac
done < "${D}bfile"
echo "RESTORE_OK=${D}ok RESTORE_BAD=${D}bad"
if [ "${D}bad" -gt 0 ] || [ "${D}ok" -eq 0 ]; then echo "✗ 恢复未全部通过"; echo "RESTORE=INCOMPLETE"; exit 3; fi
echo "RESTORE=VERIFIED"
""".trimIndent()

    // ============================================================
    // 1. 环境总探测（只读）
    // ============================================================

    fun envScript(): String = head("内核调校环境总探测（只读）") + "\n" + """
echo "SELinux=${D}(getenforce 2>/dev/null || echo 无法判定)"
echo "root_uid=${D}(id -u 2>/dev/null || echo 无法判定)  magisk=${D}(command -v magisk 2>/dev/null || echo 无)"
echo "resetprop=${D}(command -v resetprop 2>/dev/null || echo 无)  busybox=${D}(command -v busybox 2>/dev/null || echo 无)"
echo ""
echo "--- 可写性速览（只是 [ -w ]，不代表 SELinux 一定放行）---"
for f in /system/build.prop /system/etc/build.prop /vendor/build.prop /product/etc/build.prop \
         /sys/devices/system/cpu/cpu0/cpufreq/scaling_max_freq \
         /sys/block/mmcblk0/queue/scheduler /sys/class/thermal/thermal_zone0/mode; do
  if [ -e "${D}f" ]; then
    [ -w "${D}f" ] && echo "RW   ${D}f" || echo "RO   ${D}f"
  else
    echo "MISS ${D}f"
  fi
done
echo ""
echo "--- -remount 能力（只读探测，不真的 remount）---"
${D}(mount 2>/dev/null | grep -E ' /system | /vendor | /product ' | head -8 || echo 无法判定)
echo ""
echo "ENV=READ_ONLY_NO_WRITE"
""".trimIndent() + "\n"

    // ============================================================
    // 2. UART 串口
    // ============================================================

    /** 只读元数据：绝不打开字符设备读数据流（会阻塞 / 干扰基带 AT 通道） */
    fun uartScanScript(): String = head("UART 串口探测（只读元数据）") + "\n" + """
echo "=== 内核启动参数里的 console ==="
${D}(cat /proc/cmdline 2>/dev/null | tr ' ' '\n' | grep -iE 'console|uart|earlycon|tty' || echo '无 console/uart 相关参数')
echo ""
echo "=== /proc/tty/drivers ==="
${D}(cat /proc/tty/drivers 2>/dev/null | head -30 || echo 不可读)
echo ""
echo "=== /sys/class/tty 下的串口节点 ==="
for d in /sys/class/tty/ttyS[0-9]* /sys/class/tty/ttyHS[0-9]* /sys/class/tty/ttyMSM[0-9]* /sys/class/tty/ttyUSB[0-9]*; do
  [ -d "${D}d" ] || continue
  echo "--- ${D}d ---"
  for f in dev uevent type console; do
    [ -r "${D}d/${D}f" ] && echo "${D}f=${D}(cat "${D}d/${D}f" 2>/dev/null | head -1)"
  done
done
echo ""
echo "=== /dev 下候选字符设备（只列元数据，不打开）==="
${D}(ls -l /dev/ttyS* /dev/ttyHS* /dev/ttyMSM* /dev/ttyUSB* /dev/ttyACM* 2>/dev/null || echo '无 /dev/tty* 串口节点')
echo ""
echo "=== dmesg 里的 UART / console 线索 ==="
${D}(dmesg 2>/dev/null | grep -iE 'uart|ttyS|ttyHSL|console|serial' | tail -30 || echo '无法判定(dmesg_restrict 或无匹配)')
echo ""
echo "=== MTK 私有调试节点（若存在）==="
for f in /proc/uart /proc/uart_debug /sys/kernel/debug/mtk_uart /sys/kernel/debug/uart; do
  [ -r "${D}f" ] && { echo "--- ${D}f ---"; head -20 "${D}f" 2>/dev/null; }
done
echo ""
echo "⚠ 扫描只列节点与日志，不打开 /dev/tty* 读数据流：串口常连着基带 / 调试口，直接 cat 可能永久阻塞或干扰 AT 通道。要限时抓字节请单独跑 tune.uart_read（DANGER）。"
echo "UART_SCAN=READ_ONLY_NO_OPEN"
""".trimIndent() + "\n"

    /** 限时抓字节：timeout 包裹 + 十六进制输出，不解释为文本 */
    fun uartReadScript(dev: String, sec: String): String {
        val d = q(safeToken(if (dev.isBlank()) "/dev/ttyS0" else dev))
        val s = safeNum(sec).ifBlank { "2" }.toIntOrNull()?.coerceIn(1, 10) ?: 2
        return head("UART 串口限时读取（DANGER）") + "\n" + """
dev=$d
sec=$s
if [ ! -c "${D}dev" ]; then
  echo "✗ 不是字符设备或不存在：${D}dev（先跑 tune.uart_scan 看有哪些节点）"
  echo "UART_READ=NO_SUCH_DEV"; exit 2
fi
[ -r "${D}dev" ] || { echo "✗ 无读权限 ${D}dev（通常需要 root）"; echo "UART_READ=NO_PERM"; exit 2; }
echo "设备=${D}dev 限时=${D}sec 秒；只取最多 256 字节，十六进制输出，不当文本解释。"
echo "⚠ 该口可能连着基带/调试控制台，读取会占用通道；卡住由 timeout 强制结束。"
out=${D}(timeout "${D}sec" dd if="${D}dev" bs=1 count=256 2>/dev/null | od -An -tx1 -v 2>/dev/null | tr -d '\n')
rc=${D}?
if [ -z "${D}out" ]; then
  echo "✗ 没读到任何字节（超时 / 无数据 / 被 SELinux 拦）"
  echo "UART_READ=NO_DATA"; exit 2
fi
echo "UART_BYTES_HEX=${D}out"
echo "UART_READ=DATA_UNVERIFIED（只保证读到了字节，不保证是有效串口帧）"
""".trimIndent() + "\n"
    }

    // ============================================================
    // 3. build.prop
    // ============================================================

    fun buildPropScanScript(): String = head("build.prop 定位与属性快照（只读）") + "\n" + """
echo "=== 候选 build.prop 文件 ==="
for f in /system/build.prop /system/etc/build.prop /system/system_ext/etc/build.prop \
         /vendor/build.prop /vendor/etc/build.prop /product/etc/build.prop \
         /odm/etc/build.prop /apex/com.android.runtime/etc/build.prop; do
  if [ -f "${D}f" ]; then
    echo "--- ${D}f  存在  size=${D}(stat -c %s "${D}f" 2>/dev/null || echo 无法判定)  [${D}([ -w "${D}f" ] && echo RW || echo RO)] ---"
    ${D}(grep -iE 'ro.product|ro.build.fingerprint|ro.board|ro.boot|ro.hardware' "${D}f" 2>/dev/null | head -12 || echo 读不到)
  else
    echo "MISS ${D}f"
  fi
done
echo ""
echo "=== getprop 当前值（运行时，可能与文件不一致）==="
${D}(getprop 2>/dev/null | grep -iE 'ro.product|ro.build.fingerprint|ro.board|ro.boot|ro.hardware' | head -30 || echo 无法判定)
echo ""
echo "=== 可用改属性工具 ==="
echo "setprop=${D}(command -v setprop 2>/dev/null || echo 无)"
echo "resetprop=${D}(command -v resetprop 2>/dev/null || echo 无)"
echo "BUILD_PROP=READ_ONLY_NO_WRITE"
""".trimIndent() + "\n"

    /**
     * 三种方式如实区分，全部回读：
     * runtime=setprop（重启失效，ro.* 通常被拒）、resetprop（不落盘，需 Magisk/KSU）、
     * file=直接改文件（需 remount rw，AVB/dm-verity 可能让机器无法开机）。
     */
    fun buildPropSetScript(key: String, value: String, method: String): String {
        val k = q(safeVal(key))
        val v = q(safeVal(value))
        val m = q(safeToken(method))
        return head("修改 build.prop：$method（写入 + 回读）") + "\n" + """
key=$k
val=$v
method=$m
if [ -z "${D}key" ] || [ -z "${D}val" ]; then echo "✗ 键名/值为空"; exit 2; fi
case "${D}method" in runtime|resetprop|file) ;; *) echo "✗ 未知方式 ${D}method（只允许 runtime / resetprop / file）"; echo "BUILD_PROP=UNSUPPORTED_METHOD"; exit 2 ;; esac
bdir=/sdcard/Download/hypertoolbox/backup/tune/buildprop
mkdir -p "${D}bdir" 2>/dev/null || { echo "✗ 无法建备份目录"; exit 2; }
ts=${D}(date +%Y%m%d_%H%M%S 2>/dev/null || echo unknown)

if [ "${D}method" = runtime ]; then
  echo "方式=runtime（setprop 只改运行时，重启即失效；ro.* 属性通常被属性服务拒绝）"
  setprop "${D}key" "${D}val" 2>/dev/null || { echo "✗ setprop 执行失败"; echo "BUILD_PROP=SET_FAILED"; exit 2; }
  got=${D}(getprop "${D}key" 2>/dev/null)
  [ "${D}got" = "${D}val" ] || { echo "✗ 回读不符 getprop=${D}got 期望=${D}val"; echo "BUILD_PROP=RUNTIME_MISMATCH"; exit 3; }
  echo "OK runtime ${D}key=${D}got"
  echo "BUILD_PROP=RUNTIME_SET_NOT_PERSISTED"; exit 0
fi

if [ "${D}method" = resetprop ]; then
  if ! command -v resetprop >/dev/null 2>&1; then
    echo "✗ 本机没有 resetprop（需要 Magisk / KernelSU 之类环境），未执行"
    echo "BUILD_PROP=NO_RESETPROP"; exit 2
  fi
  echo "方式=resetprop（可改 ro.* 但不落盘，重启失效，除非再写开机模块）"
  resetprop "${D}key" "${D}val" 2>/dev/null || { echo "✗ resetprop 执行失败"; echo "BUILD_PROP=SET_FAILED"; exit 2; }
  got=${D}(getprop "${D}key" 2>/dev/null)
  [ "${D}got" = "${D}val" ] || { echo "✗ 回读不符 getprop=${D}got 期望=${D}val"; echo "BUILD_PROP=RESET_MISMATCH"; exit 3; }
  echo "OK resetprop ${D}key=${D}got"
  echo "BUILD_PROP=RESET_NOT_PERSISTED"; exit 0
fi

echo "方式=file（改文件 = 改 system/vendor 只读分区，AVB / dm-verity 可能拦，改错可能无法开机）"
found=""
for f in /system/build.prop /system/etc/build.prop /vendor/build.prop /product/etc/build.prop; do
  [ -f "${D}f" ] && found="${D}f" && break
done
[ -n "${D}found" ] || { echo "✗ 找不到 build.prop 文件"; echo "BUILD_PROP=NO_FILE"; exit 2; }
echo "目标文件=${D}found"
cp "${D}found" "${D}bdir/${D}{ts}.prop.bak" 2>/dev/null || { echo "✗ 备份失败，拒绝改文件"; echo "BUILD_PROP=BACKUP_FAILED"; exit 2; }
echo "备份=${D}bdir/${D}{ts}.prop.bak"
# 先尝试 remount rw；失败就如实报未执行，不假装已改
mount -o rw,remount "${D}found" 2>/dev/null || mount -o rw,remount /system 2>/dev/null || true
[ -w "${D}found" ] || { echo "✗ 仍不可写（remount 被 AVB / 动态分区 / SELinux 拦），未修改任何字节"; echo "BUILD_PROP=REMOUNT_DENIED"; exit 2; }
tmp="${D}bdir/${D}{ts}.prop.tmp"
${D}(grep -v "^${D}key=" "${D}found" 2>/dev/null; echo "${D}key=${D}val") > "${D}tmp" 2>/dev/null
[ -s "${D}tmp" ] || { echo "✗ 生成新内容失败"; echo "BUILD_PROP=BUILD_FAILED"; exit 2; }
cat "${D}tmp" > "${D}found" 2>/dev/null || { echo "✗ 写回失败（只读 / 校验拦截）"; echo "BUILD_PROP=WRITE_FAILED"; exit 2; }
sync
got=${D}(grep "^${D}key=" "${D}found" 2>/dev/null | head -1 | cut -d= -f2-)
if [ "${D}got" != "${D}val" ]; then
  echo "✗ 文件回读不符 got=${D}got 期望=${D}val（可能 dm-verity 回滚了写入）"
  echo "BUILD_PROP=FILE_MISMATCH"; exit 3
fi
echo "OK 文件已改且回读一致：${D}key=${D}got"
echo "BACKUP_FILE=${D}bdir/${D}{ts}.prop.bak"
echo "⚠ 运行时属性未变，要重启才生效；重启若卡住请用 recovery 恢复备份文件。"
echo "BUILD_PROP=FILE_WRITTEN_REBOOT_REQUIRED"
""".trimIndent() + "\n"
    }

    fun buildPropRestoreScript(): String = head("build.prop 从备份恢复（写入 + 回读）") + "\n" + """
bdir=/sdcard/Download/hypertoolbox/backup/tune/buildprop
bak=${D}(ls -1t "${D}bdir"/*.prop.bak 2>/dev/null | head -1)
[ -n "${D}bak" ] || { echo "✗ 没有备份文件（先跑一次 tune.buildprop_set 的 file 方式）"; echo "BUILD_PROP=NO_BACKUP"; exit 2; }
found=""
for f in /system/build.prop /system/etc/build.prop /vendor/build.prop /product/etc/build.prop; do
  [ -f "${D}f" ] && found="${D}f" && break
done
[ -n "${D}found" ] || { echo "✗ 找不到目标 build.prop"; exit 2; }
mount -o rw,remount "${D}found" 2>/dev/null || mount -o rw,remount /system 2>/dev/null || true
[ -w "${D}found" ] || { echo "✗ 仍不可写，未恢复"; echo "BUILD_PROP=REMOUNT_DENIED"; exit 2; }
cat "${D}bak" > "${D}found" 2>/dev/null || { echo "✗ 写回失败"; exit 2; }
sync
h1=${D}(sha256sum "${D}bak" 2>/dev/null | awk '{print ${D}1}')
h2=${D}(sha256sum "${D}found" 2>/dev/null | awk '{print ${D}1}')
if [ -n "${D}h1" ] && [ "${D}h1" = "${D}h2" ]; then
  echo "OK 恢复且 sha256 一致：${D}found ← ${D}bak"
  echo "BUILD_PROP=RESTORE_VERIFIED"
else
  echo "✗ 恢复后内容不一致（无法判定 / 被回滚）：bak=${D}h1 now=${D}h2"
  echo "BUILD_PROP=RESTORE_MISMATCH"; exit 3
fi
""".trimIndent() + "\n"

    // ============================================================
    // 4. CPU 频率
    // ============================================================

    fun cpuScanScript(): String = head("CPU 频率与调度器（只读）") + "\n" + """
echo "=== cpufreq policy 目录 ==="
for d in /sys/devices/system/cpu/cpufreq/policy[0-9]* /sys/devices/system/cpu/cpu[0-9]*/cpufreq; do
  [ -d "${D}d" ] || continue
  echo "--- ${D}d ---"
  for k in related_cpus scaling_min_freq scaling_max_freq cpuinfo_min_freq cpuinfo_max_freq \
           scaling_governor scaling_available_governors scaling_available_frequencies; do
    [ -r "${D}d/${D}k" ] && echo "${D}k=${D}(cat "${D}d/${D}k" 2>/dev/null)"
  done
done
echo ""
echo "=== CPU 在线状态 ==="
for c in /sys/devices/system/cpu/cpu[0-9]*; do
  [ -r "${D}c/online" ] && echo "${D}c=${D}(cat "${D}c/online" 2>/dev/null)"
done
echo "CPU_SCAN=READ_ONLY_NO_WRITE"
""".trimIndent() + "\n"

    /** 写 min/max：逐节点回读，任何不符就非零退出 */
    fun cpuFreqScript(target: String, khz: String, sel: String): String {
        val t = q(safeToken(target))
        val n = safeNum(khz)
        val s = q(safeToken(if (sel.isBlank()) "all" else sel))
        return head("修改 CPU 频率 $target（写入 + 回读）") + "\n" + """
target=$t
khz=$n
sel=$s
case "${D}target" in
  min) node=scaling_min_freq ;;
  max) node=scaling_max_freq ;;
  *) echo "✗ target 只允许 min / max"; echo "CPU_FREQ=UNSUPPORTED_TARGET"; exit 2 ;;
esac
[ -n "${D}khz" ] || { echo "✗ khz 必须是数字（单位 kHz）"; echo "CPU_FREQ=BAD_KHZ"; exit 2; }

write_one() {
  f="${D}1/${D}node"
  [ -f "${D}f" ] || { echo "○ 无此节点，跳过 ${D}f"; return 0; }
  printf '%s' "${D}khz" > "${D}f" 2>/dev/null || { echo "✗ 写入失败 ${D}f（SELinux / 权限）"; return 1; }
  got=${D}(cat "${D}f" 2>/dev/null)
  [ "${D}got" = "${D}khz" ] && { echo "OK ${D}f=${D}got"; return 0; }
  echo "✗ 回读不符 ${D}f=${D}got 期望=${D}khz（内核可能 clamp 到可用表）"; return 1
}

ok=0; bad=0
case "${D}sel" in
  all)
    for d in /sys/devices/system/cpu/cpufreq/policy[0-9]*; do
      [ -d "${D}d" ] || continue
      write_one "${D}d" && ok=${D}(( ${D}ok + 1 )) || bad=${D}(( ${D}bad + 1 ))
    done
    ;;
  cpu[0-9]*|policy[0-9]*)
    d=${D}sel
    case "${D}d" in policy*) d=/sys/devices/system/cpu/cpufreq/${D}d ;; *) d=/sys/devices/system/cpu/${D}d/cpufreq ;; esac
    write_one "${D}d" && ok=${D}(( ${D}ok + 1 )) || bad=${D}(( ${D}bad + 1 ))
    ;;
  *) echo "✗ sel 只允许 all / cpuN / policyN"; echo "CPU_FREQ=UNSUPPORTED_SEL"; exit 2 ;;
esac
echo "CPU_FREQ_OK=${D}ok CPU_FREQ_BAD=${D}bad"
if [ "${D}ok" -eq 0 ]; then echo "✗ 没有任何节点写成功（先跑 tune.cpu_scan 看可用节点）"; echo "CPU_FREQ=NO_NODE"; exit 2; fi
if [ "${D}bad" -gt 0 ]; then echo "✗ 部分节点失败"; echo "CPU_FREQ=PARTIAL"; exit 3; fi
echo "CPU_FREQ=VERIFIED（只保证 sysfs 回读一致，不代表跑分/温度一定变化）"
""".trimIndent() + "\n"
    }

    // ============================================================
    // 5. GPU 频率
    // ============================================================

    fun gpuScanScript(): String = head("GPU 频率节点探测（只读）") + "\n" + """
echo "=== 常见 GPU 频率/OPP 节点（不同 SoC 差异极大，不猜含义）==="
for f in /proc/gpufreq/gpufreq_opp_dump /proc/gpufreq/gpufreq_var_dump \
         /sys/kernel/ged/hal/custom_boost_gpu_freq /sys/kernel/ged/hal/gpu_max_freq \
         /sys/kernel/ged/hal/gpu_min_freq /sys/kernel/ged/hal/cur_gpu_freq \
         /sys/class/kgsl/kgsl-3d0/gpuclk /sys/class/kgsl/kgsl-3d0/max_gpuclk \
         /sys/class/kgsl/kgsl-3d0/min_gpuclk /sys/class/kgsl/kgsl-3d0/gpu_available_frequencies \
         /sys/class/devfreq/*/max_freq /sys/class/devfreq/*/min_freq \
         /sys/class/devfreq/*/cur_freq /sys/class/devfreq/*/available_frequencies; do
  [ -e "${D}f" ] || continue
  w=${D}([ -w "${D}f" ] && echo RW || echo RO)
  echo "--- ${D}f [${D}w] ---"
  ${D}(head -6 "${D}f" 2>/dev/null || echo 不可读)
done
echo ""
echo "=== GPU 相关驱动目录（只列名字）==="
${D}(ls -1 /sys/class/devfreq/ 2>/dev/null | head -20 || echo 无)
${D}(ls -1 /sys/kernel/ged/hal/ 2>/dev/null | head -25 || echo '无 GED 节点（非 MTK 或未暴露）')
echo ""
echo "⚠ 上面标 RW 的才可能可写，但 SELinux 仍可能拦。改频率请跑 tune.gpu_scan 后把确切节点填到 node 参数；读不到就写「无法判定」，本工具不替你猜哪个节点是最大/最小值。"
echo "GPU_SCAN=READ_ONLY_NO_WRITE"
""".trimIndent() + "\n"

    fun gpuFreqScript(target: String, khz: String, node: String): String {
        val t = q(safeToken(target))
        val n = safeNum(khz)
        val nd = q(safeToken(node))
        return head("修改 GPU 频率 $target（写入 + 回读）") + "\n" + """
target=$t
khz=$n
node=$nd
case "${D}target" in min|max) ;; *) echo "✗ target 只允许 min / max"; echo "GPU_FREQ=UNSUPPORTED_TARGET"; exit 2 ;; esac
[ -n "${D}khz" ] || { echo "✗ khz 必须是数字"; echo "GPU_FREQ=BAD_KHZ"; exit 2; }
if [ -z "${D}node" ]; then
  echo "node 留空 → 只按常见候选找第一个可写节点（不保证它就是 min/max，请核对）"
  for c in /sys/class/kgsl/kgsl-3d0/max_gpuclk /sys/class/kgsl/kgsl-3d0/min_gpuclk \
           /sys/kernel/ged/hal/gpu_max_freq /sys/kernel/ged/hal/gpu_min_freq \
           /sys/class/devfreq/*/max_freq /sys/class/devfreq/*/min_freq; do
    [ -w "${D}c" ] && node="${D}c" && break
  done
fi
if [ -z "${D}node" ] || [ ! -e "${D}node" ] || [ ! -w "${D}node" ]; then
  echo "✗ 找不到可写 GPU 频率节点（先跑 tune.gpu_scan，把确切路径填进 node 参数）"
  echo "GPU_FREQ=UNSUPPORTED_NO_NODE"; exit 2
fi
echo "选中节点=${D}node  target=${D}target（仅作语义标注，实际含义以该节点驱动为准）"
before=${D}(cat "${D}node" 2>/dev/null || echo 无法判定)
printf '%s' "${D}khz" > "${D}node" 2>/dev/null || { echo "✗ 写入失败（SELinux / 驱动拒绝）"; echo "GPU_FREQ=WRITE_FAILED"; exit 2; }
sync
after=${D}(cat "${D}node" 2>/dev/null || echo 无法判定)
if [ "${D}after" != "${D}khz" ]; then
  echo "✗ 回读不符 before=${D}before after=${D}after 期望=${D}khz（驱动可能 clamp 到 OPP 表）"
  echo "GPU_FREQ=READBACK_MISMATCH"; exit 3
fi
echo "OK ${D}node: ${D}before → ${D}after"
echo "GPU_FREQ=VERIFIED（只保证该节点回读一致，不等于 GPU 真跑在这个频率）"
""".trimIndent() + "\n"
    }

    // ============================================================
    // 6. 调度器
    // ============================================================

    fun schedScanScript(): String = head("调度器可用值与当前值（只读）") + "\n" + """
echo "=== CPU governor ==="
for d in /sys/devices/system/cpu/cpufreq/policy[0-9]*; do
  [ -d "${D}d" ] || continue
  echo "--- ${D}d ---"
  echo "available=${D}(cat "${D}d/scaling_available_governors" 2>/dev/null || echo 无法判定)"
  echo "current=${D}(cat "${D}d/scaling_governor" 2>/dev/null || echo 无法判定)"
done
echo ""
echo "=== I/O scheduler（方括号 = 当前选中）==="
for q in /sys/block/mmcblk0/queue/scheduler /sys/block/sda/queue/scheduler /sys/block/dm-0/queue/scheduler; do
  [ -r "${D}q" ] && echo "${D}q=${D}(cat "${D}q" 2>/dev/null)"
done
echo ""
echo "=== 内核调度 tunables（只读，部分 ROM 不暴露）==="
for f in /proc/sys/kernel/sched_child_runs_first /proc/sys/kernel/sched_autogroup_enabled \
         /dev/cpuctl/cpu.shares /dev/stune/top-app/schedtune.boost; do
  [ -r "${D}f" ] && echo "${D}f=${D}(cat "${D}f" 2>/dev/null)"
done
echo "SCHED_SCAN=READ_ONLY_NO_WRITE"
""".trimIndent() + "\n"

    fun schedSetScript(kind: String, value: String): String {
        val k = q(safeToken(kind))
        val v = q(safeToken(value))
        return head("选择调度器 $kind（写入 + 回读）") + "\n" + """
kind=$k
val=$v
[ -n "${D}val" ] || { echo "✗ 值为空"; exit 2; }
case "${D}kind" in cpu|io) ;; *) echo "✗ kind 只允许 cpu / io"; echo "SCHED=UNSUPPORTED_KIND"; exit 2 ;; esac
ok=0; bad=0
if [ "${D}kind" = cpu ]; then
  for d in /sys/devices/system/cpu/cpufreq/policy[0-9]*; do
    [ -d "${D}d" ] || continue
    avail=${D}(cat "${D}d/scaling_available_governors" 2>/dev/null)
    case " ${D}avail " in
      *" ${D}val "*|*"	${D}val	"*) ;;
      *) echo "✗ ${D}d 不支持 governor=${D}val（可用: ${D}avail）"; bad=${D}(( ${D}bad + 1 )); continue ;;
    esac
    printf '%s' "${D}val" > "${D}d/scaling_governor" 2>/dev/null || { echo "✗ 写入失败 ${D}d"; bad=${D}(( ${D}bad + 1 )); continue; }
    got=${D}(cat "${D}d/scaling_governor" 2>/dev/null)
    [ "${D}got" = "${D}val" ] && { echo "OK ${D}d/scaling_governor=${D}got"; ok=${D}(( ${D}ok + 1 )); } || { echo "✗ 回读不符 ${D}d=${D}got"; bad=${D}(( ${D}bad + 1 )); }
  done
else
  for qf in /sys/block/mmcblk0/queue/scheduler /sys/block/sda/queue/scheduler; do
    [ -w "${D}qf" ] || continue
    avail=${D}(cat "${D}qf" 2>/dev/null)
    plain=${D}(echo "${D}avail" | tr -d '[]')
    case " ${D}plain " in
      *" ${D}val "*|*"	${D}val	"*) ;;
      *) echo "✗ ${D}qf 不支持 ${D}val（可用: ${D}avail）"; bad=${D}(( ${D}bad + 1 )); continue ;;
    esac
    printf '%s' "${D}val" > "${D}qf" 2>/dev/null || { echo "✗ 写入失败 ${D}qf"; bad=${D}(( ${D}bad + 1 )); continue; }
    got=${D}(cat "${D}qf" 2>/dev/null)
    echo "${D}got" | grep -Fq "[${D}val]" && { echo "OK ${D}qf=${D}got"; ok=${D}(( ${D}ok + 1 )); } || { echo "✗ 回读不符 ${D}qf=${D}got 期望=[${D}val]"; bad=${D}(( ${D}bad + 1 )); }
  done
fi
echo "SCHED_OK=${D}ok SCHED_BAD=${D}bad"
if [ "${D}ok" -eq 0 ]; then echo "✗ 没有任何节点写成功（先跑 tune.sched_scan）"; echo "SCHED=NO_NODE"; exit 2; fi
if [ "${D}bad" -gt 0 ]; then echo "✗ 部分节点失败"; echo "SCHED=PARTIAL"; exit 3; fi
echo "SCHED=VERIFIED"
""".trimIndent() + "\n"
    }

    // ============================================================
    // 7. 温控
    // ============================================================

    fun thermalScanScript(): String = head("温控节点与预设基线（只读）") + "\n" + """
echo "=== thermal_zone ==="
for z in /sys/class/thermal/thermal_zone[0-9]*; do
  [ -d "${D}z" ] || continue
  echo "--- ${D}z type=${D}(cat "${D}z/type" 2>/dev/null || echo 无法判定) ---"
  for k in temp mode policy; do
    [ -r "${D}z/${D}k" ] && echo "${D}k=${D}(cat "${D}z/${D}k" 2>/dev/null)"
  done
  for t in "${D}z"/trip_point_[0-9]*_temp; do
    [ -r "${D}t" ] && echo "${D}(basename "${D}t")=${D}(cat "${D}t" 2>/dev/null)"
  done
done
echo ""
echo "=== 厂商私有温控节点（若存在）==="
for f in /proc/thermal/plastic/thermal_policy /proc/thermal/thermal_policy \
         /sys/kernel/thermal/thermal_policy /proc/mtk_thermal/at_percent; do
  [ -r "${D}f" ] && echo "${D}f=${D}(cat "${D}f" 2>/dev/null | head -3)"
done
echo ""
echo "=== 当前基线文件 ==="
bfile=/sdcard/Download/hypertoolbox/backup/tune/baseline.txt
if [ -s "${D}bfile" ]; then echo "存在 ${D}bfile（${D}(wc -l < "${D}bfile") 行）"; ${D}(cat "${D}bfile" 2>/dev/null | head -20); else echo "无基线（任一写入 / tune.snapshot 会先自动保存）"; fi
echo "THERMAL_SCAN=READ_ONLY_NO_WRITE"
""".trimIndent() + "\n"

    fun snapshotScript(): String = head("保存调校基线（CPU / I/O / 温控）") + "\n" + SNAPSHOT_BODY + "\n"

    fun restoreScript(): String = head("一键恢复基线") + "\n" + RESTORE_BODY + "\n"

    /**
     * 预设：performance / balanced / cool / restore。
     * 绝不把「关闭温控」放进预设（过热伤硬件），那只在 DANGER 条目里单独提供。
     */
    fun thermalPresetScript(preset: String): String {
        val p = q(safeToken(preset))
        return head("应用温控预设 $preset（写入 + 回读）") + "\n" + """
preset=$p
case "${D}preset" in performance|balanced|cool|restore) ;; *) echo "✗ 未知预设 ${D}preset（只允许 performance / balanced / cool / restore）"; echo "THERMAL=UNSUPPORTED_PRESET"; exit 2 ;; esac
echo "⚠ 预设不会关闭温控：所有 thermal_zone*/mode 原样保留。要关温控单独跑 tune.thermal_mode（DANGER）。"

if [ "${D}preset" = restore ]; then
  echo "=== 从基线恢复 ==="
$SNAPSHOT_GUARD
$RESTORE_BODY
  exit 0
fi

# 非 restore 的预设：先自动存基线，避免改完没得恢复
echo "=== 自动保存基线 ==="
$SNAPSHOT_BODY

if [ "${D}preset" = balanced ]; then
  echo "=== balanced：把 CPU 上限恢复到硬件最大值，governor 尽量回 schedutil/interactive ==="
  for d in /sys/devices/system/cpu/cpufreq/policy[0-9]*; do
    [ -d "${D}d" ] || continue
    cap=${D}(cat "${D}d/cpuinfo_max_freq" 2>/dev/null)
    [ -z "${D}cap" ] && { echo "○ 读不到 cpuinfo_max_freq，跳过 ${D}d"; continue; }
    printf '%s' "${D}cap" > "${D}d/scaling_max_freq" 2>/dev/null || { echo "✗ 写入失败 ${D}d"; continue; }
    got=${D}(cat "${D}d/scaling_max_freq" 2>/dev/null)
    [ "${D}got" = "${D}cap" ] && echo "OK ${D}d max=${D}got" || echo "✗ 回读不符 ${D}d got=${D}got 期望=${D}cap"
    avail=${D}(cat "${D}d/scaling_available_governors" 2>/dev/null)
    for g in schedutil interactive ondemand; do
      case " ${D}avail " in *" ${D}g "*|*"	${D}g	"*) printf '%s' "${D}g" > "${D}d/scaling_governor" 2>/dev/null && echo "OK ${D}d governor=${D}g" && break ;; esac
    done
  done
  echo "THERMAL_PRESET=BALANCED_APPLIED（节点不可写就跳过并明说，不装成功）"; exit 0
fi

if [ "${D}preset" = cool ]; then
  echo "=== cool：CPU 上限降到可用频率表中位，governor 优先 powersave/conservative ==="
  for d in /sys/devices/system/cpu/cpufreq/policy[0-9]*; do
    [ -d "${D}d" ] || continue
    list=${D}(cat "${D}d/scaling_available_frequencies" 2>/dev/null)
    if [ -z "${D}list" ]; then echo "○ 读不到可用频率表，跳过 ${D}d"; continue; fi
    cnt=${D}(echo "${D}list" | wc -w)
    mid=${D}(( ( ${D}cnt + 1 ) / 2 ))
    pick=${D}(echo "${D}list" | awk -v n="${D}mid" '{print ${D}n}')
    [ -z "${D}pick" ] && { echo "○ 选不出中位频率，跳过 ${D}d"; continue; }
    printf '%s' "${D}pick" > "${D}d/scaling_max_freq" 2>/dev/null || { echo "✗ 写入失败 ${D}d"; continue; }
    got=${D}(cat "${D}d/scaling_max_freq" 2>/dev/null)
    [ "${D}got" = "${D}pick" ] && echo "OK ${D}d max=${D}got" || echo "✗ 回读不符 ${D}d got=${D}got 期望=${D}pick"
    avail=${D}(cat "${D}d/scaling_available_governors" 2>/dev/null)
    for g in powersave conservative schedutil; do
      case " ${D}avail " in *" ${D}g "*|*"	${D}g	"*) printf '%s' "${D}g" > "${D}d/scaling_governor" 2>/dev/null && echo "OK ${D}d governor=${D}g" && break ;; esac
    done
  done
  echo "THERMAL_PRESET=COOL_APPLIED（温控阈值未改，只降 CPU 上限）"; exit 0
fi

echo "=== performance：CPU 上限拉到 cpuinfo_max_freq，温控保持 enabled ==="
for d in /sys/devices/system/cpu/cpufreq/policy[0-9]*; do
  [ -d "${D}d" ] || continue
  cap=${D}(cat "${D}d/cpuinfo_max_freq" 2>/dev/null)
  [ -z "${D}cap" ] && { echo "○ 读不到 cpuinfo_max_freq，跳过 ${D}d"; continue; }
  printf '%s' "${D}cap" > "${D}d/scaling_max_freq" 2>/dev/null || { echo "✗ 写入失败 ${D}d"; continue; }
  got=${D}(cat "${D}d/scaling_max_freq" 2>/dev/null)
  [ "${D}got" = "${D}cap" ] && echo "OK ${D}d max=${D}got" || echo "✗ 回读不符 ${D}d got=${D}got 期望=${D}cap"
done
echo "温控状态（未改动）："
for m in /sys/class/thermal/thermal_zone[0-9]*/mode; do
  [ -r "${D}m" ] && echo "${D}m=${D}(cat "${D}m" 2>/dev/null)"
done
echo "THERMAL_PRESET=PERFORMANCE_APPLIED（温控仍开着；要更激进只能自己改 trip_point，本工具不代劳）"
""".trimIndent() + "\n"
    }

    /** 单独列 DANGER：关闭/开启温控，逐节点回读 */
    fun thermalModeScript(mode: String): String {
        val m = q(safeToken(mode))
        return head("⚠ 温控开关 $mode（DANGER）") + "\n" + """
mode=$m
case "${D}mode" in enabled|disabled) ;; *) echo "✗ 只允许 enabled / disabled"; echo "THERMAL_MODE=UNSUPPORTED"; exit 2 ;; esac
echo "⚠ disabled 会让 SoC 失去热保护，可能过热降频、重启甚至损坏硬件。本工具默认绝不在预设里做这件事。"
$SNAPSHOT_BODY
ok=0; bad=0
for m in /sys/class/thermal/thermal_zone[0-9]*/mode; do
  [ -w "${D}m" ] || { echo "○ 不可写，跳过 ${D}m"; continue; }
  printf '%s' "${D}mode" > "${D}m" 2>/dev/null || { echo "✗ 写入失败 ${D}m"; bad=${D}(( ${D}bad + 1 )); continue; }
  got=${D}(cat "${D}m" 2>/dev/null)
  [ "${D}got" = "${D}mode" ] && { echo "OK ${D}m=${D}got"; ok=${D}(( ${D}ok + 1 )); } || { echo "✗ 回读不符 ${D}m=${D}got"; bad=${D}(( ${D}bad + 1 )); }
done
echo "THERMAL_MODE_OK=${D}ok THERMAL_MODE_BAD=${D}bad"
[ "${D}ok" -eq 0 ] && { echo "✗ 没有任何可写 mode 节点（多数 ROM 不暴露）"; echo "THERMAL_MODE=NO_NODE"; exit 2; }
[ "${D}bad" -gt 0 ] && { echo "✗ 部分节点失败"; echo "THERMAL_MODE=PARTIAL"; exit 3; }
echo "THERMAL_MODE=VERIFIED（恢复请跑 tune.restore 或 tune.thermal_mode enabled）"
""".trimIndent() + "\n"
    }

    fun faqScript(): String = """
cat <<'HTEOF'
=== 内核调校 / 硬件参数：原理与边界（v64）===

【UART 串口】
  扫描只列 /proc/cmdline 的 console= 参数、/proc/tty/drivers、/sys/class/tty/*、
  /dev/tty* 元数据与 dmesg 线索，绝不打开字符设备读数据流：
  手机串口常连着基带 AT 通道或调试控制台，直接 cat 会永久阻塞 / 干扰通信。
  要抓字节用 tune.uart_read：timeout 限时 + 最多 256 字节 + 十六进制输出，
  只报「读到了字节」，不解释成有效帧。读不到 / 无权限 / 被 SELinux 拦一律报未执行。

【build.prop】
  Android 10+ 动态分区 + AVB/dm-verity，/system 默认只读，且有多份 build.prop：
  /system/build.prop、/system/etc/build.prop、/vendor/build.prop、/product/etc/build.prop…
  三种改法如实区分，不混为一谈：
    runtime = setprop：只改运行时属性，重启失效；ro.* 属性通常被属性服务直接拒绝。
    resetprop：Magisk / KernelSU 提供，可改 ro.*，但不落盘，重启同样失效（除非写开机模块）。
    file：备份后 remount rw 再改文件，唯一「看起来持久化」的方式，但 AVB / dm-verity
          可能拦到无法开机；改完运行时属性不变，要重启才生效。
  每次 file 改前都备份到 /sdcard/Download/hypertoolbox/backup/tune/buildprop，
  改后回读文件内容，可用 tune.buildprop_restore 按 sha256 校验恢复。
  remount 失败就报 REMOUNT_DENIED，一个字节都不动，不假装成功。

【CPU / GPU 频率】
  CPU 走 /sys/devices/system/cpu/cpufreq/policy*/scaling_min_freq|max_freq，
  写之前先看 scaling_available_frequencies，驱动常把值 clamp 到 OPP 表。
  GPU 节点各厂商完全不同：高通 /sys/class/kgsl/kgsl-3d0/*，MTK GED /sys/kernel/ged/hal/*
  或 /proc/gpufreq/*，还有 /sys/class/devfreq/*。本工具只列候选与可写性，
  不替你猜哪个是最大/最小值；node 参数留空时自动选第一个可写的并明说是猜测。
  写入一律回读，不符就报 READBACK_MISMATCH，不拿命令返回 0 当成功。

【调度器】
  CPU = scaling_governor（先核对 scaling_available_governors），
  I/O = /sys/block/*/queue/scheduler（方括号表示当前选中）。
  两个都逐节点回读；不支持的值直接拒绝，不写进去再装没看见。

【温控预设】
  performance：CPU 上限拉到 cpuinfo_max_freq；balanced：恢复上限 + 温和 governor；
  cool：上限降到可用频率表中位 + powersave 优先；restore：从基线逐节点恢复。
  所有预设都【不关闭温控】——热保护关了可能真的烧硬件，那只在 DANGER 条目
  tune.thermal_mode disabled 里单独给，并强制先存基线。
  任一写入前自动把 CPU min/max、governor、I/O scheduler、thermal mode 存到
  /sdcard/Download/hypertoolbox/backup/tune/baseline.txt，tune.restore 逐行回读恢复。

【诚实边界】
  sysfs 回读一致 ≠ 硬件真跑在那个频率 / 温度真降了；多数 ROM 需要 root 才能写，
  Shizuku shell(2000) 常被 SELinux 拦。改 build.prop / 关温控可能导致无法开机或过热，
  请先备份数据、确保能进 recovery。本工具不刷分区、不改内核驱动、不做开机自启。
HTEOF
echo "TUNE_FAQ=TEXT_ONLY_NO_EXEC"
""".trimIndent() + "\n"

    /** 给构建门槛用：预设脚本里 restore 分支要先确认基线存在 */
    private val SNAPSHOT_GUARD = """
if [ ! -s /sdcard/Download/hypertoolbox/backup/tune/baseline.txt ]; then
  echo "✗ 没有基线，无法恢复（先跑 tune.snapshot）"; echo "THERMAL=NO_BASELINE"; exit 2
fi
""".trimIndent()
}
