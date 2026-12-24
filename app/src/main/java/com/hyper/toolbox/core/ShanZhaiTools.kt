package com.hyper.toolbox.core

/**
 * v61：山寨机真实配置读取（白眼式）+ MTK 分区镜像离线取证 + 显示层恢复。
 *
 * 针对机型：MTK k68v1 / Helio P65(MT6768) 被标成 G85(MT6769Z)、
 * 64G eMMC 伪装 256G、刷了 LineageOS 18.1 a64_bvS(GSI) 后伪装仍在。
 *
 * 设计纪律（承接 v38 起「不装成功」）：
 *  - 所有探测只读；读不到字段一律写「无法判定」，不把没读到说成没有。
 *  - 三列交叉：系统宣称值 / 内核 sysfs 值 / eMMC 寄存器原值。
 *  - 真正改 CSD / EXT_CSD / preloader / LK / 内核驱动 = PC 侧 BROM 工程，
 *    本文件不提供、也不留假按钮。root 下只碰「系统显示层」。
 *  - 输出块 __SZ_BEGIN__ / __SZ_ROW__|...| / __SZ_END__ 供 ShanZhaiScreen 解析。
 *
 * 技术依据：eMMC >2GB 时 CSD 的 C_SIZE 按规范应恒为 0xFFF，真容量由
 * EXT_CSD 的 SEC_COUNT[215:212] × 512B 决定；扩容固件同时改 CSD/SEC_COUNT
 * 并让越界 LBA 环回覆盖起始区，所以只看 df / 设置里的容量必然被骗。
 */
object ShanZhaiTools {

    /** Kotlin raw string 里 ${D}x 输出 shell 的 $x，避免被当成字符串插值 */
    private val D = "$"

    fun safePkg(v: String): String =
        v.filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }.take(120)

    /** 路径进单引号前先削掉引号 / 换行 / 命令分隔符 / 美元符 */
    fun safePath(v: String): String =
        v.filter { it != '\'' && it != '\n' && it != '\r' && it != ';' &&
            it != '`' && it != '$' && it != '|' && it != '&' }.take(240)

    fun safeNum(v: String): String = v.filter { it.isDigit() }.take(12)

    private fun p(v: String): String = q(safePath(v))

    /** 统一表头：给每条只读探测脚本复用 */
    private fun head(title: String): String = """
echo "=== $title ==="
echo "口径：系统宣称 / 内核 sysfs / eMMC 寄存器 三列交叉；读不到 = 无法判定"
""".trimIndent()

    // ============================================================
    // G43 · 在线真实配置（只读为主）
    // ============================================================

    /**
     * 白眼式总览。输出 __SZ_ROW__|项目|系统宣称|内核真值|寄存器真值|结论
     * 页面据此渲染卡片；差异行结论带「疑似」字样，不写成定罪。
     */
    fun overviewScript(): String = """
echo "__SZ_BEGIN__"
echo "=== 白眼式真实配置总览（k68v1 / MT6768 系）==="
echo "sh uid=${D}(id -u)  kernel=${D}(uname -r)"
echo ""

# ---- 容量：三路取值 ----
bs=${D}(cat /sys/block/mmcblk0/queue/logical_block_size 2>/dev/null)
[ -z "${D}bs" ] && bs=512
sz=${D}(cat /sys/block/mmcblk0/size 2>/dev/null)
if [ -n "${D}sz" ]; then
  kb=${D}(( ${D}sz * ${D}bs / 1024 ))
  gb=${D}(( ${D}kb / 1024 / 1024 ))
  sysgb=${D}(df -h /data 2>/dev/null | tail -1 | awk '{print ${D}2}' 2>/dev/null)
  echo "__SZ_ROW__|存储容量(内核 /sys/block)|设置或 df 显示 ${D}{sysgb:-无法判定}|${D}{gb} GiB (size=${D}sz x ${D}bs)|eMMC 寄存器见 sz.extcsd|若宣称 256G 而此处约 58~64G → 疑似扩容 4x|"
else
  echo "__SZ_ROW__|存储容量(内核 /sys/block)|无法判定|无法判定|无法判定|读不到 /sys/block/mmcblk0/size， SELinux 或节点名不同|"
fi

# ---- eMMC 身份 ----
cid=""
for f in /sys/class/mmc_host/mmc0/mmc0:*/cid /sys/class/mmc_host/mmc0/device/cid; do
  [ -z "${D}cid" ] && cid=${D}(cat ${D}f 2>/dev/null | head -1)
done
if [ -n "${D}cid" ]; then
  echo "__SZ_ROW__|eMMC CID|厂商/型号可能被改|${D}cid|CID 寄存器原文|PNM/MID/OID 与 SET 页面宣称的颗粒型号对照|"
else
  echo "__SZ_ROW__|eMMC CID|无法判定|无法判定|无法判定|需 Shizuku/Root 读 /sys/class/mmc_host|"
fi

# ---- SoC：标 G85 实 P65 是这套 ODM 的常见套路 ----
hw=${D}(grep -iE 'Hardware|Processor' /proc/cpuinfo 2>/dev/null | head -1 | cut -d: -f2- | sed 's/^ *//')
plat=${D}(getprop ro.board.platform 2>/dev/null)
model=${D}(getprop ro.product.model 2>/dev/null)
cpu_max=${D}(cat /sys/devices/system/cpu/cpu4/cpufreq/cpuinfo_max_freq 2>/dev/null)
a75=${D}(grep -c '^processor' /proc/cpuinfo 2>/dev/null)
gpu=${D}(cat /sys/class/kgsl/kgsl-3d0/gpuclk 2>/dev/null)
[ -z "${D}gpu" ] && gpu=${D}(ls /sys/devices/platform 2>/dev/null | grep -iE 'mali|gpu' | head -3 | tr '\n' ' ')
echo "__SZ_ROW__|SoC 型号|${D}{model:-无法判定} / platform=${D}{plat:-无法判定}|/proc/cpuinfo: ${D}{hw:-无法判定}|A75 最高频=${D}{cpu_max:-无法判定} CPU 核数=${D}{a75:-无法判定} GPU 节点=${D}{gpu:-无法判定}|若宣称 G85(MT6769Z) 而 CPU/GPU 频率与 P65(MT6768) 一致 → 疑似改标|"

# ---- 运存 ----
mem=${D}(grep MemTotal /proc/meminfo 2>/dev/null | awk '{print ${D}2}')
if [ -n "${D}mem" ]; then
  memgb=${D}(( ${D}mem / 1024 / 1024 ))
  echo "__SZ_ROW__|运存|设置/关于手机宣称值自行对照|MemTotal=${D}mem kB (约 ${D}memgb GiB)|/proc/meminfo|山寨机常把 4G 写成 8G/12G，MemTotal 骗不了|"
else
  echo "__SZ_ROW__|运存|无法判定|无法判定|无法判定|/proc/meminfo 不可读|"
fi

# ---- 屏幕 ----
res=${D}(dumpsys display 2>/dev/null | grep -m1 -iE 'mBaseDisplayInfo|DisplayDeviceInfo' | head -c 220)
wm=${D}(wm size 2>/dev/null | head -2 | tr '\n' ' ')
echo "__SZ_ROW__|屏幕分辨率|设置里显示值自行对照|wm: ${D}{wm:-无法判定}|dumpsys: ${D}{res:-无法判定}|真实物理分辨率以 wm size + dumpsys 为准|"

# ---- 电池 ----
cap=${D}(cat /sys/class/power_supply/battery/charge_full 2>/dev/null)
[ -z "${D}cap" ] && cap=${D}(cat /sys/class/power_supply/battery/charge_full_design 2>/dev/null)
echo "__SZ_ROW__|电池容量|机身/页面标称 mAh 自行对照|charge_full=${D}{cap:-无法判定}|fuelgauge 节点|标 5000mAh 实测 2300mAh 是同批山寨机常见套路|"

# ---- GSI 层来源 ----
sysfp=${D}(getprop ro.build.fingerprint 2>/dev/null)
treble=${D}(getprop ro.treble.enabled 2>/dev/null)
vb=${D}(getprop ro.boot.vbmeta.digest 2>/dev/null)
echo "__SZ_ROW__|系统来源|${D}{sysfp:-无法判定}|treble=${D}{treble:-无法判定}|vbmeta=${D}{vb:-无法判定}|system=Lineage GSI 时，preloader/lk/nvram/proinfo/eMMC 固件仍是原厂 → 刷系统动不到伪装|"

echo "__SZ_END__"
echo ""
echo "=== 原始证据（下列命令的输出，供核对）==="
echo "--- /proc/partitions ---"; cat /proc/partitions 2>/dev/null | head -40 || echo '无法判定'
echo "--- dumchar_info (MTK 私有分区真值) ---"; cat /proc/dumchar_info 2>/dev/null | head -40 || echo '无法判定(4.14 内核可能已移除该节点)'
echo "--- mmc sysfs ---"; ls /sys/class/mmc_host/mmc0/mmc0:*/ 2>/dev/null | head -40 || echo '无法判定'
echo "--- dmesg mmc ---"; dmesg 2>/dev/null | grep -iE 'mmc0|mmc1|capacity|SEC_COUNT' | tail -25 || echo '无法判定(dmesg_restrict)'
echo "--- 属性快照 ---"; getprop 2>/dev/null | grep -iE 'ro.product|ro.board|ro.boot|ro.build.fingerprint|treble' | head -40 || echo '无法判定'
echo ""
echo "OVERVIEW=READ_ONLY_NO_WRITE"
""".trimIndent()

    fun emmcIdScript(): String = head("eMMC 身份寄存器（CID / CSD / SCR / OCR / 日期）") + """

base=""
for d in /sys/class/mmc_host/mmc0/mmc0:* /sys/class/mmc_host/mmc0/device; do
  [ -f "${D}d/cid" ] && base="${D}d" && break
done
if [ -z "${D}base" ]; then
  echo "✗ 未找到 mmc_host 的 cid 节点（需 Shizuku 或 Root）"; echo "ID=UNAVAILABLE"; exit 2
fi
for k in cid csd scr ocr date name fwrev hwrev manfid oemid serial type erase_size preferred_erase_size raw_rpmb_size_mult rel_sectors; do
  if [ -f "${D}base/${D}k" ]; then
    echo "[${D}k] ${D}(cat "${D}base/${D}k" 2>/dev/null | head -3 | tr '\n' ' ')"
  fi
done
echo ""
echo "=== CSD 判读 ==="
csd=${D}(cat "${D}base/csd" 2>/dev/null | tr -d ' \n')
echo "CSD 原文=${D}{csd:-无法判定}"
echo "按 JEDEC：>2GB 器件 C_SIZE 应为 0xFFF，真实容量由 EXT_CSD SEC_COUNT[215:212] 决定。"
echo "若 CSD 中段不是 fff、或 CSD 算出的容量与 SEC_COUNT 差很多 → 固件改过寄存器的线索（非定罪）。"
echo "RUN=READ_ONLY"
""".trimIndent()

    /** ★ 真实容量：CSD 线索 + EXT_CSD SEC_COUNT + /sys/block 三方比对 */
    fun capacityScript(): String = head("真实容量判定（SEC_COUNT × 512B）") + """

ext=""
for f in /sys/kernel/debug/mmc0/mmc0:*/ext_csd /sys/kernel/debug/mmc0/ext_csd \
         /sys/class/mmc_host/mmc0/mmc0:*/ext_csd; do
  [ -r "${D}f" ] && ext="${D}f" && break
done
echo "EXT_CSD 节点：${D}{ext:-未找到（需 debugfs 挂载 + Root）}"

sec=""
if [ -n "${D}ext" ]; then
  b=${D}(od -An -tu1 -j 212 -N 4 "${D}ext" 2>/dev/null | tr -s ' ' '\n' | grep -E '^[0-9]+$')
  n=${D}(echo "${D}b" | wc -w)
  if [ "${D}n" -eq 4 ]; then
    set -- ${D}b
    sec=${D}(( ${D}1 + ${D}2 * 256 + ${D}3 * 65536 + ${D}4 * 16777216 ))
    bytes=${D}(( ${D}sec * 512 ))
    gib=${D}(( ${D}bytes / 1073741824 ))
    echo "SEC_COUNT=${D}sec  →  真实用户区 ${D}bytes B （约 ${D}gib GiB）"
  else
    echo "SEC_COUNT=无法判定（od 未读出 4 字节）"
  fi
else
  echo "SEC_COUNT=无法判定（ext_csd 不可读，尝试 Root 或 PC 侧 mmc-utils）"
fi

sz=${D}(cat /sys/block/mmcblk0/size 2>/dev/null)
if [ -n "${D}sz" ]; then
  echo "/sys/block/mmcblk0/size=${D}sz 扇区（内核当前认为的容量）"
  if [ -n "${D}sec" ]; then
    if [ "${D}sz" -eq "${D}sec" ]; then
      echo "CAP=REGISTER_MATCHES_KERNEL（两处一致，未被改大）"
    else
      echo "CAP=MISMATCH 内核=${D}sz 寄存器=${D}sec → 疑似固件/驱动改过容量，差值见上"
    fi
  fi
else
  echo "KERNEL_SIZE=无法判定"
fi
echo ""
echo "=== 宣称值对照（你自己填页面/包装上写的数字）==="
echo "常见套路：64G(SEC_COUNT≈122224640) 被改写成 256G(≈488554496)，约 4 倍。"
echo "判定金标准是 LBA 回绕测试（sz.wrap_test，DANGER，默认不跑）。"
echo "CAP=READ_ONLY_NO_WRITE"
""".trimIndent()

    // ============================================================
    // v62：容量写入实测（先读可用 → 写 256MB → 再读可用 → 三列对比）
    // 纪律：只往普通文件写，绝不写 /dev/mmcblk* 裸块 —— 越界 LBA 会回绕
    // 覆盖分区表 / boot / metadata，在伪装盘上等于变砖。
    // ============================================================

    /** 公共只读事实段：df 宣称三列 + 内核 size + EXT_CSD SEC_COUNT 真值 */
    private fun capFacts(dirExpr: String): String = """
dir=$dirExpr
[ -d "${D}dir" ] || { echo "✗ 目录不存在：${D}dir"; exit 2; }
vals=${D}(df -k "${D}dir" 2>/dev/null | tail -1 | awk '{print ${D}2, ${D}3, ${D}4}')
tot=${D}(echo "${D}vals" | awk '{print ${D}1}')
used=${D}(echo "${D}vals" | awk '{print ${D}2}')
avail=${D}(echo "${D}vals" | awk '{print ${D}3}')
for v in "${D}tot" "${D}used" "${D}avail"; do
  case "${D}v" in
    ''|*[!0-9]*) echo "✗ df 解析失败（vals=${D}{vals:-空}）"; exit 2 ;;
  esac
done
bs=${D}(cat /sys/block/mmcblk0/queue/logical_block_size 2>/dev/null)
[ -z "${D}bs" ] && bs=512
sz=${D}(cat /sys/block/mmcblk0/size 2>/dev/null)
kern_kb=""
[ -n "${D}sz" ] && kern_kb=${D}(( ${D}sz * ${D}bs / 1024 ))
sec=""
for f in /sys/kernel/debug/mmc0/mmc0:*/ext_csd /sys/kernel/debug/mmc0/ext_csd \
         /sys/class/mmc_host/mmc0/mmc0:*/ext_csd; do
  if [ -r "${D}f" ]; then
    sec=${D}(od -An -tu1 -j 212 -N 4 "${D}f" 2>/dev/null | tr -s ' ' '\n' | grep -E '^[0-9]+$')
    [ -n "${D}sec" ] && break
  fi
done
reg_kb=""
secn=""
n=${D}(echo "${D}sec" | wc -w)
if [ "${D}n" -eq 4 ]; then
  set -- ${D}sec
  secn=${D}(( ${D}1 + ${D}2 * 256 + ${D}3 * 65536 + ${D}4 * 16777216 ))
  reg_kb=${D}(( ${D}secn * 512 / 1024 ))
  set --
fi
real_kb="${D}reg_kb"
[ -z "${D}real_kb" ] && real_kb="${D}kern_kb"
if [ -n "${D}reg_kb" ]; then src="EXT_CSD_SEC_COUNT"; elif [ -n "${D}kern_kb" ]; then src="KERNEL_SYS_BLOCK"; else src="UNAVAILABLE"; fi
safe=""
gap=""
if [ -n "${D}real_kb" ]; then
  safe=${D}(( ${D}real_kb - ${D}used ))
  gap=${D}(( ${D}avail - ${D}safe ))
fi
echo "CAP_CLAIMED_TOTAL_KB=${D}tot"
echo "CAP_USED_KB=${D}used"
echo "CAP_CLAIMED_AVAIL_KB=${D}avail"
echo "CAP_REAL_TOTAL_KB=${D}{real_kb:-无法判定}"
echo "CAP_REAL_SOURCE=${D}src"
echo "SAFE_HEADROOM_KB=${D}{safe:-无法判定}"
echo "CLAIMED_MINUS_SAFE_KB=${D}{gap:-无法判定}"
""".trimIndent()

    /** ★ 只读：可用空间三列对比与「按真容量还能安全写多少」 */
    fun headroomScript(dir: String): String =
        head("可用空间三列对比与安全余量（只读）") + "\n" + capFacts(p(dir)) + "\n" + """
echo ""
echo "=== 结论 ==="
echo "① df 宣称可用 ${D}avail KB；② 寄存器/内核真容量 ${D}{real_kb:-无法判定} KB（来源 ${D}src）；③ 已用 ${D}used KB"
if [ -n "${D}safe" ]; then
  echo "④ 按真容量算，剩余可安全写入约 ${D}safe KB；宣称可用比它多 ${D}gap KB"
  echo "⚠ 这 ${D}gap KB 就是虚标部分：按 df 一路写满会越界回绕，覆盖起始区（分区表 / boot / metadata），可能变砖。"
  echo "安全写入上限建议：不超过 ${D}safe KB，且始终留出 256MB 余量。"
  [ "${D}safe" -lt 0 ] && echo "⚠ 已用空间已超过寄存器真容量：分区表或 MMC 驱动可能被改过，禁止再写入"
else
  echo "④ 读不到真容量 → 安全余量无法判定；只允许写默认 256MB 一轮，禁止加大写入量。"
fi
echo "⑤ 本条只读；要验证「写进去是否真占空间」，跑 sz.write_probe（先读可用 → 写 256MB → 再读可用）。"
echo "HEADROOM=READ_ONLY_NO_WRITE"
""".trimIndent() + "\n"

    /** ★ 写入实测：写 mb MB × rounds 轮，前后读可用空间、回读 magic、删除后回读归还 */
    fun writeProbeScript(mb: String, rounds: String, dir: String): String {
        val m = safeNum(mb).toIntOrNull()?.coerceIn(16, 1024) ?: 256
        val r = safeNum(rounds).toIntOrNull()?.coerceIn(1, 64) ?: 1
        return head("容量写入实测（默认 256MB，写普通文件，不碰裸块）") + "\n" +
            capFacts(p(dir)) + "\n" + """
mb=$m
rounds=$r
need=${D}(( ${D}mb * 1024 * ${D}rounds + 262144 ))
if [ -n "${D}real_kb" ]; then
  if [ ${D}(( ${D}used + ${D}need )) -gt "${D}real_kb" ]; then
    echo "✗ 安全门拒绝：写入 ${D}(( ${D}mb * 1024 * ${D}rounds )) KB + 256MB 余量会越过寄存器真容量 ${D}real_kb KB"
    echo "越界 LBA 会回绕覆盖起始区，可能破坏分区表 / boot / metadata。请减小每轮大小或轮数。"
    echo "SAFETY=REFUSE_NEAR_PHYSICAL_END"
    exit 2
  fi
  echo "SAFETY=OK real_kb=${D}real_kb used=${D}used need=${D}need"
else
  if [ "${D}rounds" -gt 1 ] || [ "${D}mb" -gt 256 ]; then
    echo "✗ 读不到真实容量，禁止加大写入量（无法预检越界回绕）"
    echo "SAFETY=REFUSE_NO_REAL_CAP"
    exit 2
  fi
  echo "SAFETY=REAL_CAP_UNAVAILABLE_SINGLE_DEFAULT_ONLY（只跑默认 256MB 一轮）"
fi

f="${D}dir/.ht_sz_write_probe"
rm -f "${D}f" 2>/dev/null
: > "${D}f" || { echo "✗ 无法创建测试文件 ${D}f"; echo "WRITE=NO_CREATE"; exit 2; }
trap 'rm -f "${D}f" 2>/dev/null' EXIT INT TERM HUP
magic="HTSZR_${D}(date +%s)_PROBE"
i=0
while [ "${D}i" -lt "${D}rounds" ]; do
  off=${D}(( ${D}i * ${D}mb ))
  dd if=/dev/zero of="${D}f" bs=1048576 count="${D}mb" seek="${D}off" conv=notrunc 2>/dev/null || {
    echo "✗ 写入失败（第 ${D}(( ${D}i + 1 )) 轮）"; echo "WRITE=FAILED"; exit 2; }
  a=${D}(df -k "${D}dir" 2>/dev/null | tail -1 | awk '{print ${D}4}')
  echo "ROUND=${D}(( ${D}i + 1 )) AVailAfterKB=${D}{a:-无法判定}"
  i=${D}(( ${D}i + 1 ))
done
sync
total=${D}(( ${D}mb * 1048576 * ${D}rounds ))
printf '%s' "${D}magic" | dd of="${D}f" bs=1 count=64 conv=notrunc 2>/dev/null
printf '%s' "${D}magic" | dd of="${D}f" bs=1 seek=${D}(( ${D}total - 64 )) count=64 conv=notrunc 2>/dev/null
sync
fsize=${D}(stat -c %s "${D}f" 2>/dev/null)
if [ "${D}fsize" != "${D}total" ]; then
  echo "✗ 文件大小不符 stat=${D}{fsize:-空} 期望=${D}total"
  echo "WRITE=SIZE_MISMATCH"
  exit 2
fi
h=${D}(dd if="${D}f" bs=1 count=64 2>/dev/null)
t=${D}(dd if="${D}f" bs=1 skip=${D}(( ${D}total - 64 )) count=64 2>/dev/null)
head_ok=0
tail_ok=0
case "${D}h" in *"${D}magic"*) head_ok=1 ;; esac
case "${D}t" in *"${D}magic"*) tail_ok=1 ;; esac
avail2=${D}(df -k "${D}dir" 2>/dev/null | tail -1 | awk '{print ${D}4}')
delta=${D}(( ${D}avail - ${D}avail2 ))
written=${D}(( ${D}mb * 1024 * ${D}rounds ))
pct=0
[ "${D}written" -gt 0 ] && pct=${D}(( ${D}delta * 100 / ${D}written ))
rm -f "${D}f" 2>/dev/null
sync
avail3=${D}(df -k "${D}dir" 2>/dev/null | tail -1 | awk '{print ${D}4}')
restored=${D}(( ${D}avail3 - ${D}avail2 ))
echo ""
echo "=== 写入实测结果 ==="
echo "WRITE_MAGIC_HEAD=${D}head_ok  WRITE_MAGIC_TAIL=${D}tail_ok"
echo "FILE_SIZE_B=${D}fsize  WRITTEN_KB=${D}written"
echo "AVAIL_BEFORE_KB=${D}avail  AVAIL_AFTER_KB=${D}avail2  DELTA_AVAIL_KB=${D}delta  DELTA_RATIO_PCT=${D}pct"
echo "AVAIL_RESTORED_KB=${D}avail3  RESTORED_KB=${D}restored"
echo ""
echo "=== 对比分析真实容量 ==="
echo "① 宣称可用（写前 df）：${D}avail KB"
echo "② 实际写入：${D}written KB（${D}mb MB × ${D}rounds 轮）"
echo "③ 可用空间实际减少：${D}delta KB（占写入 ${D}pct%）"
echo "④ 删除后归还：${D}restored KB"
echo "⑤ 寄存器/内核真容量：${D}{real_kb:-无法判定} KB；已用 ${D}used KB；安全余量 ${D}{safe:-无法判定} KB；虚标差额 ${D}{gap:-无法判定} KB"
if [ "${D}head_ok" -ne 1 ] || [ "${D}tail_ok" -ne 1 ]; then
  echo "✗ 头尾 magic 回读不一致：写入可能没落盘 / 被吞 / 发生回绕覆盖"
  echo "VERDICT=WRITE_NOT_PERSISTED"
  exit 3
fi
if [ "${D}pct" -lt 80 ] || [ "${D}pct" -gt 120 ]; then
  echo "✗ 可用空间减少量与写入量偏差过大：宣称的可用空间记账可疑（也可能是其它进程同时在写）"
  echo "VERDICT=SPACE_ACCOUNTING_SUSPECT"
  exit 3
fi
if [ "${D}restored" -lt 0 ] || [ ${D}(( ${D}restored * 100 )) -lt ${D}(( ${D}written * 80 )) ]; then
  echo "✗ 删除测试文件后可用空间未正常归还"
  echo "VERDICT=SPACE_NOT_RESTORED"
  exit 3
fi
echo "结论：这 ${D}written KB 写进去确实减少了可用空间、头尾 magic 回读一致、删除后空间归还 → 当前这段存储记账正常。"
echo "⚠ 这不等于整盘没扩容：伪装盘在物理边界之前一切正常，只有越过真实容量才会回绕覆盖起始区；本次只写 ${D}written KB，碰不到 64G→256G 的边界。"
echo "整盘真值仍看 sz.capacity 的 SEC_COUNT × 512B；sz.headroom 给出「按真容量还能安全写多少」。"
echo "严禁按 df 的宣称可用一路写满：虚标部分（${D}{gap:-无法判定} KB）一旦写入就越界回绕，可能覆盖分区表 / boot / metadata 导致无法开机。"
echo "PROBE=WRITE_ACCOUNTED"
""".trimIndent() + "\n"
    }

    fun extcsdScript(): String = head("EXT_CSD 512B 原始 + 关键字段") + """

ext=""
for f in /sys/kernel/debug/mmc0/mmc0:*/ext_csd /sys/kernel/debug/mmc0/ext_csd \
         /sys/class/mmc_host/mmc0/mmc0:*/ext_csd; do
  [ -r "${D}f" ] && ext="${D}f" && break
done
if [ -z "${D}ext" ]; then
  echo "✗ 找不到 ext_csd（需 debugfs + Root）"; echo "EXT_CSD=UNAVAILABLE"; exit 2
fi
echo "节点=${D}ext  大小=${D}(stat -c %s "${D}ext" 2>/dev/null) B"
echo "=== 前 64 字节（hex）==="
od -An -tx1 -N 64 "${D}ext" 2>/dev/null || echo '无法判定'
echo "=== 关键字段（偏移:值:含义）==="
for spec in '212:SEC_COUNT 低字节' '213:SEC_COUNT' '214:SEC_COUNT' '215:SEC_COUNT 高字节' \
            '226:BOOT_SIZE_MULT (x128KB)' '168:RPMB_SIZE_MULT (x128KB)' \
            '196:DEVICE_TYPE' '160:PARTITION_SUPPORT' '162:RST_N_FUNCTION'; do
  off=${D}(echo "${D}spec" | cut -d: -f1)
  lbl=${D}(echo "${D}spec" | cut -d: -f2-)
  v=${D}(od -An -tu1 -j "${D}off" -N 1 "${D}ext" 2>/dev/null | tr -d ' \n')
  echo "  [${D}off] ${D}{v:-无法判定}  ${D}lbl"
done
echo "EXT_CSD=READ_ONLY"
""".trimIndent()

    fun blockScript(): String = head("块设备 / 分区表 / 初始化日志") + """

echo "--- /sys/block/mmcblk0 ---"
for k in size queue/logical_block_size queue/hw_sector_size alignment_offset removable; do
  echo "[${D}k] ${D}(cat /sys/block/mmcblk0/${D}k 2>/dev/null || echo 无法判定)"
done
echo "--- /proc/partitions ---"; cat /proc/partitions 2>/dev/null || echo '无法判定(SELinux 常挡)'
echo "--- by-name 分区链接 ---"; ls -l /dev/block/by-name/ 2>/dev/null | head -50 || echo '无法判定'
echo "--- 分区 size 求和（是否超过真实容量）---"
tot=0
for s in /sys/block/mmcblk0/mmcblk0p*/size; do
  [ -r "${D}s" ] || continue
  v=${D}(cat "${D}s" 2>/dev/null)
  [ -n "${D}v" ] && tot=${D}(( ${D}tot + ${D}v ))
done
echo "分区扇区合计=${D}tot （/sys/block/mmcblk0/size=${D}(cat /sys/block/mmcblk0/size 2>/dev/null || echo 无法判定)）"
echo "--- dmesg mmc 初始化 ---"
dmesg 2>/dev/null | grep -iE 'mmc0:|mmc1:|new .*MMC|capacity|HS200|HS400' | tail -30 || echo '无法判定(dmesg_restrict)'
echo "BLOCK=READ_ONLY"
""".trimIndent()

    /** MTK 私有 dumchar_info：老 4.14 内核可能还在，比 /proc/partitions 更接近 PMT 真值 */
    fun dumcharScript(): String = head("MTK 私有分区真值 /proc/dumchar_info") + """

if [ -r /proc/dumchar_info ]; then
  echo "=== /proc/dumchar_info 全文 ==="
  cat /proc/dumchar_info
  echo ""
  echo "=== 末端地址 + 大小（推算分区表认为的总容量）==="
  tail -n +2 /proc/dumchar_info 2>/dev/null | awk '{print ${D}1, ${D}2, ${D}3}' | tail -12
else
  echo "✗ /proc/dumchar_info 不存在（4.14 内核或该 ROM 已移除）"
  echo "  退路：PC 侧 mtkclient printgpt / read_pmt 拿 PMT，用 sz.dump_list 离线解析。"
  echo "DUMCHAR=UNAVAILABLE"
fi
echo "--- GPT / PMT 线索 ---"
ls /dev/block/by-name/ 2>/dev/null | head -60 || echo '无法判定'
which sgdisk parted 2>/dev/null || echo '无 sgdisk/parted（PC 侧解析更可靠）'
echo "DUMCHAR=READ_ONLY"
""".trimIndent()

    fun gptScript(): String = head("分区表（GPT / PMT / scatter 线索）") + """

echo "--- by-name ---"; ls -l /dev/block/by-name/ 2>/dev/null | head -80 || echo '无法判定'
echo "--- /proc/partitions ---"; cat /proc/partitions 2>/dev/null | head -60 || echo '无法判定'
echo "--- 各分区 start/size（sysfs）---"
for d in /sys/block/mmcblk0/mmcblk0p*; do
  [ -d "${D}d" ] || continue
  echo "${D}(basename "${D}d") start=${D}(cat "${D}d/start" 2>/dev/null || echo 无法判定) size=${D}(cat "${D}d/size" 2>/dev/null || echo 无法判定)"
done | head -60
echo "--- GPT 头（若 sgdisk 可用）---"
if command -v sgdisk >/dev/null 2>&1; then sgdisk -p /dev/block/mmcblk0 2>&1 | head -60
else echo 'sgdisk 不可用 → 用 PC 侧 mtkclient printgpt'; fi
echo "GPT=READ_ONLY"
""".trimIndent()

    fun propHwScript(): String = head("宣称配置 vs 硬件真值") + """

echo "=== 系统宣称（getprop / build.prop）==="
getprop 2>/dev/null | grep -iE 'ro.product.(model|name|device|board|manufacturer|brand)|ro.board.platform|ro.build.(fingerprint|version.release|display.id)|ro.soc|ro.chipname' | head -40 || echo '无法判定'
echo "=== /system/build.prop 关键行 ==="
grep -iE 'ro.product|ro.board|ro.build.fingerprint' /system/build.prop /vendor/build.prop 2>/dev/null | head -40 || echo '无法判定'
echo "=== 硬件真值 ==="
echo "[cpuinfo]"; grep -iE 'Hardware|Processor|model name' /proc/cpuinfo 2>/dev/null | head -4 || echo '无法判定'
echo "[cpu 核数与频率]"; grep -c '^processor' /proc/cpuinfo 2>/dev/null; for f in /sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq; do echo "${D}f=${D}(cat "${D}f" 2>/dev/null)"; done | head -12
echo "[meminfo]"; grep -E 'MemTotal|MemAvailable' /proc/meminfo 2>/dev/null || echo '无法判定'
echo "[gpu 节点]"; ls /sys/class/kgsl /sys/devices/platform 2>/dev/null | grep -iE 'mali|gpu|kgsl' | head -12 || echo '无法判定'
echo ""
echo "判定：宣称值不在 /sys 与 /proc 里，ROM 改 build.prop / framework 很容易；"
echo "      硬件真值只能从 /proc、sysfs、eMMC 寄存器取。差异请自行对照，不自动定罪。"
echo "PROP_HW=READ_ONLY"
""".trimIndent()

    fun ramScript(): String = head("真实运存（MemTotal / MTK reserve memory）") + """

echo "--- /proc/meminfo ---"; grep -E 'MemTotal|MemFree|MemAvailable|SwapTotal' /proc/meminfo 2>/dev/null || echo '无法判定'
echo "--- MTK reserve / mblock（内核 cmdline 或 /proc）---"
cat /proc/cmdline 2>/dev/null | tr ' ' '\n' | grep -iE 'mblock|reserve|memory|ram' | head -20 || echo '无法判定'
for f in /proc/mtk_meminfo /proc/mblock /sys/kernel/mtk_mem/mblock; do
  [ -r "${D}f" ] && { echo "[${D}f}]"; head -30 "${D}f"; }
done
echo "--- LK / atag 线索 ---"; dmesg 2>/dev/null | grep -iE 'Memory:|mblock|reserve|DRAM|LPDDR' | head -20 || echo '无法判定'
echo "RAM=READ_ONLY"
""".trimIndent()

    fun socScript(): String = head("k68v1 板级识别：P65(MT6768) 还是 G85(MT6769Z)") + """

echo "=== 宣称 ==="
echo "model=${D}(getprop ro.product.model 2>/dev/null || echo 无法判定) platform=${D}(getprop ro.board.platform 2>/dev/null || echo 无法判定)"
echo "chipname=${D}(getprop ro.chipname 2>/dev/null || echo 无法判定) hardware=${D}(getprop ro.hardware 2>/dev/null || echo 无法判定)"
echo "=== 实测 ==="
echo "[cpuinfo] ${D}(grep -iE 'Hardware|Processor' /proc/cpuinfo 2>/dev/null | head -2 | tr '\n' ' ')"
echo "[核数] ${D}(grep -c '^processor' /proc/cpuinfo 2>/dev/null)"
echo "[各簇最高频]"; for f in /sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq /sys/devices/system/cpu/cpu4/cpufreq/cpuinfo_max_freq; do echo "  ${D}f=${D}(cat "${D}f" 2>/dev/null || echo 无法判定)"; done
echo "[GPU] ${D}(ls /sys/devices/platform 2>/dev/null | grep -iE 'mali|gpu' | head -5 | tr '\n' ' ')"
echo "[MTK 私有芯片节点]"; for f in /proc/mtk_chip /sys/kernel/mtk_chip /sys/devices/platform/mtk_chip; do [ -r "${D}f" ] && { echo "  ${D}f:"; head -8 "${D}f"; }; done
cat <<'HTEOF'
=== 判读参考 ===
P65 = MT6768：2x A75@2.0GHz + 6x A55@1.7GHz，Mali-G52 MC2@820MHz
G85 = MT6769Z：同架构，A55 +100MHz、GPU +180MHz（约 1GHz）
两者封装/平台极近，山寨 ODM 把 P65 刷成 G85 标称很常见；
仅凭 getprop 无法区分，看 cpuinfo_max_freq / GPU clk / 芯片寄存器。
读不到就写「无法判定」，不靠型号名猜。
HTEOF
echo "SOC=READ_ONLY"
""".trimIndent()

    fun screenScript(): String = head("真实分辨率 / 密度 / 刷新率") + """

echo "[wm size] ${D}(wm size 2>/dev/null | tr '\n' ' ' || echo 无法判定)"
echo "[wm density] ${D}(wm density 2>/dev/null | tr '\n' ' ' || echo 无法判定)"
echo "[dumpsys display]"; dumpsys display 2>/dev/null | grep -iE 'mBaseDisplayInfo|DisplayDeviceInfo|real [0-9]+ x|fps|refreshRate' | head -18 || echo '无法判定'
echo "[sysfs panel]"; for f in /sys/class/graphics/fb0/modes /sys/class/graphics/fb0/virtual_size /sys/class/drm/card0-DSI-1/modes; do [ -r "${D}f" ] && echo "  ${D}f=${D}(head -2 "${D}f" | tr '\n' ' ')"; done
echo "SCREEN=READ_ONLY"
""".trimIndent()

    fun batteryScript(): String = head("电池标称 vs 电量计") + """

for k in charge_full charge_full_design charge_now capacity technology health voltage_now current_now; do
  echo "[${D}k] ${D}(cat /sys/class/power_supply/battery/${D}k 2>/dev/null || echo 无法判定)"
done
echo "[fuelgauge 节点]"; ls /sys/class/power_supply/ 2>/dev/null | tr '\n' ' ' || echo '无法判定'
echo "[dumpsys battery]"; dumpsys battery 2>/dev/null | head -20 || echo '无法判定'
echo "提示：同批山寨机标 5000mAh、charge_full 只有 2300mAh 量级；单位可能是 uAh，先看量纲再算。"
echo "BATTERY=READ_ONLY"
""".trimIndent()

    fun overlayScript(): String = head("可疑伪装层扫描（bind mount / overlay / init 写 sysfs）") + """

echo "=== mount 里可疑的 sysfs / overlay 覆盖 ==="
mount 2>/dev/null | grep -iE 'overlay|bind|sysfs.*ro,|/sys/block|/proc/' | head -40 || echo '未命中（不代表没有）'
echo "=== init*.rc 里 write /sys 的行 ==="
for f in /vendor/etc/init/*.rc /system/etc/init/*.rc /init*.rc; do
  [ -r "${D}f" ] && grep -Hn 'write /sys\|write /proc\|setprop ro.product\|setprop ro.build' "${D}f" 2>/dev/null
done | head -40 || echo '未命中或不可读'
echo "=== overlay APK / 可疑包 ==="
pm list packages -3 2>/dev/null | head -60 || echo '无法判定'
echo "=== resetprop / 属性篡改工具痕迹 ==="
for b in resetprop magisk ksud; do echo "[${D}b] ${D}(command -v ${D}b 2>/dev/null || echo 未找到)"; done
echo "OVERLAY=READ_ONLY  未命中 ≠ 没有伪装；伪装也可能在 eMMC 固件或内核 MMC 驱动里"
""".trimIndent()

    /** ★ 解释「刷了 Lineage 伪装还在」 */
    fun gsiLayersScript(): String = head("GSI 混刷体检：逐层标来源") + """

echo "=== 当前系统 ==="
echo "fingerprint=${D}(getprop ro.build.fingerprint 2>/dev/null || echo 无法判定)"
echo "treble=${D}(getprop ro.treble.enabled 2>/dev/null || echo 无法判定)"
echo "system_ext=${D}(getprop ro.system_ext.build.fingerprint 2>/dev/null || echo 无法判定)"
echo "vendor=${D}(getprop ro.vendor.build.fingerprint 2>/dev/null || echo 无法判定)"
echo "boot=${D}(getprop ro.boot.bootloader 2>/dev/null || echo 无法判定)  vbmeta=${D}(getprop ro.boot.vbmeta.digest 2>/dev/null || echo 无法判定)"
echo "=== 固件层（刷 GSI 动不到）==="
for d in /dev/block/by-name/preloader /dev/block/by-name/lk /dev/block/by-name/nvram /dev/block/by-name/proinfo /dev/block/by-name/seccfg /dev/block/by-name/boot /dev/block/by-name/vendor_boot /dev/block/by-name/dtbo; do
  if [ -e "${D}d" ]; then echo "  ${D}d -> ${D}(readlink -f "${D}d" 2>/dev/null || echo 无法判定)"
  else echo "  ${D}d -> 不存在(按 GPT 命名可能不同)"; fi
done
cat <<'HTEOF'
=== 为什么刷了 Lineage 伪装还在 ===
1) GSI（lineage-18.1-...-a64_bvS.img）只替换 system；vendor / boot / dtbo
   往往仍是原厂，preloader、lk、nvram、proinfo、seccfg 更是一点没动。
2) 容量伪装最常落在 eMMC 控制器固件（改 CSD/SEC_COUNT + 越界 LBA 环回），
   或原厂内核的 MMC 驱动，或 vendor 的 storage HAL / framework 显示层。
   这三层都不在 system 镜像里 → 刷 GSI 不改变它们。
3) 本机能进 MTKClient BROM 并导出分区，说明 preloader/LK 是原厂那套。
   要动这两层只能 PC 侧重刷，且写错直接变砖；本工具不碰。
4) 可安全验证：sz.capacity / sz.extcsd / sz.dumchar 读真值，
   sz.dump_* 把你导出的 proinfo/nvram/lk/boot 与线上值并排。
HTEOF
echo "GSI_LAYERS=READ_ONLY"
""".trimIndent()

    fun klogScript(): String = head("内核 / logcat 里的容量与分区告警") + """

echo "--- dmesg mmc / capacity ---"
dmesg 2>/dev/null | grep -iE 'mmc|capacity|SEC_COUNT|sector|I/O error|buffer I/O|EXT_CSD' | tail -60 || echo '无法判定(dmesg_restrict)'
echo "--- logcat 存储相关 ---"
logcat -d -t 300 2>/dev/null | grep -iE 'StorageManager|eMMC|mmcblk|free space|capacity' | tail -30 || echo '无法判定'
echo "--- /proc/last_kmsg（若有）---"
[ -r /proc/last_kmsg ] && grep -iE 'mmc|capacity' /proc/last_kmsg | tail -20 || echo '无 last_kmsg'
echo "KLOG=READ_ONLY"
""".trimIndent()

    /**
     * ★ 导出验机报告（v63）：固定目录 /sdcard/Download/hypertoolbox/report，
     * 时间戳文件名，落盘后把完整路径 + 文件名 + 报告全文回显，执行弹窗直接看得到结果。
     * 报告内含三列交叉总览（复用 overviewScript），不再只丢一个「已导出」。
     */
    fun reportScript(): String {
        val overview = overviewScript()
        return """
dir=/sdcard/Download/hypertoolbox/report
mkdir -p "${D}dir" 2>/dev/null || { echo "✗ 无法建报告目录 ${D}dir"; exit 2; }
ts=${D}(date +%Y%m%d_%H%M%S 2>/dev/null || echo unknown)
name=ht_shanzhai_${D}{ts}.txt
out="${D}dir/${D}name"
{
  echo "# 山寨机真实配置报告"
  echo "生成时间: ${D}(date 2>/dev/null || echo 无法判定)"
  echo "设备: ${D}(getprop ro.product.model 2>/dev/null || echo 无法判定) / ${D}(uname -r 2>/dev/null || echo 无法判定)"
  echo "文件: ${D}out"
  echo ""
  echo "## 三列交叉总览（宣称 / 内核 / 寄存器）"
$overview
  echo ""
  echo "## 关键只读节点"
  for f in /sys/block/mmcblk0/size /proc/meminfo /proc/cpuinfo /sys/class/power_supply/battery/charge_full; do
    echo "--- ${D}f ---"; head -6 "${D}f" 2>/dev/null || echo '(不可读)'
  done
  echo ""
  echo "## 属性快照"
  getprop 2>/dev/null | grep -iE 'ro.product|ro.board|ro.boot|ro.build.fingerprint|treble' | head -60
  echo ""
  echo "## 结论由人来判断"
  echo "本工具只给原始值；宣称值请自己从设置/包装填写，不在报告里编造。"
} > "${D}out" 2>&1
if [ -s "${D}out" ]; then
  echo "✓ 报告已落盘（路径与文件名如下，可直接去 Download/hypertoolbox/report 找）"
  echo "REPORT_DIR=${D}dir"
  echo "REPORT_NAME=${D}name"
  echo "REPORT_FILE=${D}out"
  echo "REPORT_BYTES=${D}(stat -c %s "${D}out" 2>/dev/null || echo 无法判定)"
  echo "REPORT=FILE_WRITTEN_CONTENT_UNVERIFIED"
  echo ""
  echo "===== 报告全文（与文件内容一致）====="
  cat "${D}out"
else
  echo "✗ 报告写入失败：${D}out"; exit 2
fi
""".trimIndent()
    }

    /**
     * DANGER：LBA 回绕探测。只读两个扇区（起始 + 高地址），
     * 若内容相同 → 疑似环回；IO error → 无法判定。绝不写任何扇区。
     */
    fun wrapTestScript(lba: String): String = """
lba=${q(safeNum(lba))}
sz=${D}(cat /sys/block/mmcblk0/size 2>/dev/null)
if [ -z "${D}sz" ]; then echo "✗ 读不到 /sys/block/mmcblk0/size"; exit 2; fi
# 默认在 64G 真实容量末端附近取探测点；填 488554496 可测 256G 宣称末端
hi=${D}(( ${D}lba - 2 ))
if [ "${D}hi" -ge "${D}sz" ]; then echo "✗ 内核报告容量小于探测点，无法在该偏移读"; exit 2; fi
echo "=== LBA 回绕只读探测（dd，不写任何扇区）==="
echo "探测点 LBA=${D}hi（64G eMMC 用户区末端附近）；内核 size=${D}sz"
a=${D}(dd if=/dev/block/mmcblk0 bs=512 skip=1 count=1 2>/dev/null | od -An -tx1 -N 32 | tr -d ' \n')
b=${D}(dd if=/dev/block/mmcblk0 bs=512 skip="${D}hi" count=1 2>/dev/null | od -An -tx1 -N 32 | tr -d ' \n')
if [ -z "${D}a" ] || [ -z "${D}b" ]; then
  echo "✗ 读取失败（SELinux / 越界 / 设备忙）→ 无法判定"; echo "WRAP=UNAVAILABLE"; exit 2
fi
echo "LBA1    = ${D}a"
echo "LBA${D}hi = ${D}b"
if [ "${D}a" = "${D}b" ]; then
  echo "WRAP=SAME_CONTENT  → 两个不同 LBA 返回相同内容，疑似环回（非定罪，也可能是碰巧全零）"
else
  echo "WRAP=DIFFERENT  → 该点未发现环回；不能证明全盘没扩容，换个更高 LBA 再试"
fi
echo "⚠ 本条只读。真正的写满校验请用 PC 侧工具并先备份，别在手机上跑。"
echo "WRAP_TEST=READ_ONLY"
""".trimIndent()

    fun faqScript(): String = """
cat <<'HTEOF'
=== 山寨机真实配置读取：原理与边界 ===
【白眼式思路】不读「关于手机」里的宣称值，只读三层硬证据并交叉：
  ① 系统宣称：getprop / build.prop / 设置页（最容易被改）
  ② 内核真值：/sys/block/mmcblk0/size、/proc/meminfo、/proc/cpuinfo、
     wm size、charge_full（改起来要动 framework / HAL）
  ③ eMMC 寄存器：CID / CSD / EXT_CSD（改起来要动控制器固件或内核 MMC 驱动）
  三层不一致就是线索；只改第①层，②③会直接露馅。

【64G 伪装 256G 怎么做到的】
  扩容固件改 CSD 的 C_SIZE（>2GB 器件本应恒为 0xFFF）与
  EXT_CSD 的 SEC_COUNT[215:212]（×512B = 用户区扇区数），
  并在越界 LBA 上做环回覆盖起始区。于是 df、设置、文件管理器都显示 256G，
  写到 64G 之后开始悄悄覆盖前面数据。

【为什么刷了 LineageOS 18.1 GSI 还在】
  GSI 只换 system。preloader / lk / nvram / proinfo / seccfg / eMMC 控制器固件
  / 原厂内核 MMC 驱动都没动，伪装就落在这些层里。
  你这台能进 MTKClient BROM 导出分区，恰好证明 bootrom 以下还是原厂那套。

【k68v1 / MT6768 系】
  P65(MT6768) 与 G85(MT6769Z) 同平台、仅频率差 +100/+180MHz，
  山寨 ODM 把 P65 标成 G85、4G 运存标 8G、64G 标 256G 是同一批套路。
  区分看 cpuinfo_max_freq / GPU clk / 芯片寄存器，不看型号字符串。

【本工具绝不做】
  ✗ 写 EXT_CSD / CSD / RPMB / boot 分区
  ✗ 刷 preloader / lk / seccfg / 改分区表
  ✗ 改内核 MMC 驱动、改 framework、全局清除设置
  这些要 PC 侧 BROM + mmc-utils / MTKClient，写错直接变砖。
  root 下只做「显示层恢复」（szr.*），且每项都回读校验。

【读不到怎么办】
  一律写「无法判定」，不把没读到说成没有。Shizuku 读不到就升 Root；
  debugfs 没挂 ext_csd 就走 PC 侧；dumchar_info 在 4.14 上可能已移除，
  退路是 mtkclient printgpt / read_pmt + 离线解析（sz.dump_*）。
HTEOF
echo "FAQ=READ_ONLY"
""".trimIndent()

    // ============================================================
    // G44 · 离线分区取证（把 MTKClient 导出的 .bin 用起来）
    // 纯本地文件操作，不需要 root、不碰设备块
    // ============================================================

    private fun dumpHead(title: String, dir: String): String = """
echo "=== $title ==="
d=${p(dir)}
if [ ! -d "${D}d" ]; then echo "✗ 目录不存在：${D}d"; echo "DUMP=NO_DIR"; exit 2; fi
echo "目录：${D}d"
""".trimIndent()

    /** 识别图119 那批 bin：vendor_boot_a/b、tee_a/b、proinfo、nvram、lk、boot */
    fun dumpListScript(dir: String): String = dumpHead("MTKClient 分区镜像清单", dir) + """

echo "文件 | 字节 | 识别 | sha256(前16)"
ls -1 "${D}d" 2>/dev/null | grep -iE '\.(bin|img|xz)$|vendor_boot|proinfo|nvram|tee|lk|boot' | head -60 | while read f; do
  [ -f "${D}d/${D}f" ] || continue
  s=${D}(stat -c %s "${D}d/${D}f" 2>/dev/null || echo 0)
  h=${D}(sha256sum "${D}d/${D}f" 2>/dev/null | cut -c1-16)
  case "${D}f" in
    *proinfo*) id='proinfo 产品信息(含 IMEI 线索，勿上传)' ;;
    *nvram*|*nvdata*|*nvcfg*) id='无线校准数据(勿上传/勿跨机恢复)' ;;
    *lk*|*uboot*) id='LK / bootloader 镜像' ;;
    *vendor_boot*) id='vendor_boot（含 vendor ramdisk / dtb）' ;;
    *boot_b*|*boot_a*) id='boot（内核 + ramdisk）' ;;
    *tee*|*teei*) id='TEE 可信执行环境' ;;
    *preloader*) id='preloader（BROM 之后第一级）' ;;
    *.img.xz) id='压缩系统镜像（Lineage GSI）' ;;
    *) id='未识别分区' ;;
  esac
  echo "${D}f | ${D}s | ${D}id | ${D}{h:-无}"
done
echo ""
echo "⚠ proinfo / nvram 含 IMEI 与无线校准数据，属设备唯一信息：只在本地看，别上传、别发人、别用别机的备份恢复。"
echo "DUMP_LIST=READ_ONLY"
""".trimIndent()

    /** proinfo / nvram：布局随 OEM 变化，只做可打印串提取 + 打码，不假装结构化解码 */
    fun dumpProinfoScript(file: String): String = """
f=${p(file)}
command -v strings >/dev/null 2>&1 || { echo "✗ 设备端没有 strings → 请到 PC 侧用 binwalk/strings 解析，本条不假装解出"; echo "STRINGS=UNAVAILABLE"; exit 2; }
if [ ! -r "${D}f" ]; then echo "✗ 文件不可读：${D}f"; echo "PROINFO=NO_FILE"; exit 2; fi
echo "=== proinfo 可打印串（布局随 OEM 变化，未做结构化解码）==="
echo "文件=${D}f 大小=${D}(stat -c %s "${D}f" 2>/dev/null)"
strings -n 4 "${D}f" 2>/dev/null | head -80 || od -An -tc -N 512 "${D}f" 2>/dev/null | head -30
echo "=== 关键字行（IMEI / MAC 默认打码）==="
strings -n 4 "${D}f" 2>/dev/null | grep -iE 'barcode|imei|wifi|bt|mac|sn|model|board|k68|mt67' | head -40 |
  sed -E 's/([0-9]{3})[0-9]{8,}([0-9]{3})/\1********\2/g; s/([0-9A-Fa-f]{2}:)[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){4}/\1**\2/g' || echo '未命中关键字'
echo "说明：proinfo 没有公开固定结构，字段位置因 chipset/OEM/Android 版本而异；"
echo "      未识别就写「未识别」，不编造字段含义，也不解出完整 IMEI。"
echo "PROINFO=READ_ONLY_MASKED"
""".trimIndent()

    fun dumpNvramScript(file: String): String = """
f=${p(file)}
command -v strings >/dev/null 2>&1 || { echo "✗ 设备端没有 strings → 请到 PC 侧用 binwalk/strings 解析，本条不假装解出"; echo "STRINGS=UNAVAILABLE"; exit 2; }
if [ ! -r "${D}f" ]; then echo "✗ 文件不可读：${D}f"; echo "NVRAM=NO_FILE"; exit 2; fi
echo "=== NVRAM / NVDATA 取证（只读）==="
echo "文件=${D}f 大小=${D}(stat -c %s "${D}f" 2>/dev/null)  sha256=${D}(sha256sum "${D}f" 2>/dev/null | cut -c1-32)"
echo "--- 前 256 字节 hex ---"; od -An -tx1 -N 256 "${D}f" 2>/dev/null | head -16 || echo '无法判定'
echo "--- LID / 字段名线索 ---"
strings -n 4 "${D}f" 2>/dev/null | grep -iE 'LID|NVRAM|WIFI|BT|BARCODE|IMEI|CAL|AP_CFG|k68|mt67' | head -60 || echo '未命中'
echo "⚠ NVRAM 是出厂无线校准数据，丢了 WiFi/蓝牙可能永久异常；"
echo "  本条只读、不写、不跨机恢复，也不把备份发给任何人。"
echo "NVRAM=READ_ONLY"
""".trimIndent()

    fun dumpLkScript(file: String): String = """
f=${p(file)}
command -v strings >/dev/null 2>&1 || { echo "✗ 设备端没有 strings → 请到 PC 侧用 binwalk/strings 解析，本条不假装解出"; echo "STRINGS=UNAVAILABLE"; exit 2; }
if [ ! -r "${D}f" ]; then echo "✗ 文件不可读：${D}f"; echo "LK=NO_FILE"; exit 2; fi
echo "=== LK / bootloader 镜像取证 ==="
echo "文件=${D}f 大小=${D}(stat -c %s "${D}f" 2>/dev/null)"
echo "--- 板级 / 容量 / cmdline 相关字符串 ---"
strings -n 5 "${D}f" 2>/dev/null | grep -iE 'k68v1|mt6768|mt6769|androidboot|mblock|reserve|dram|emmc|capacity|SEC_COUNT|lk|preloader|partition|pmt|scatter' | head -80 || echo '未命中'
echo "--- 若含容量改写痕迹（关键字，非定罪）---"
strings -n 5 "${D}f" 2>/dev/null | grep -iE '256|64G|fake|capacity.*set|override' | head -20 || echo '未命中'
echo "说明：LK 是二进制，这里只做 strings 级线索；要反汇编请用 PC 侧 Ghidra/IDA。"
echo "LK=READ_ONLY"
""".trimIndent()

    fun dumpBootScript(file: String): String = """
f=${p(file)}
command -v strings >/dev/null 2>&1 || { echo "✗ 设备端没有 strings → 请到 PC 侧用 binwalk/strings 解析，本条不假装解出"; echo "STRINGS=UNAVAILABLE"; exit 2; }
if [ ! -r "${D}f" ]; then echo "✗ 文件不可读：${D}f"; echo "BOOT=NO_FILE"; exit 2; fi
echo "=== boot / vendor_boot 镜像取证（strings 级，不做完整 unpack）==="
echo "文件=${D}f 大小=${D}(stat -c %s "${D}f" 2>/dev/null)  sha256=${D}(sha256sum "${D}f" 2>/dev/null | cut -c1-32)"
echo "--- 魔数 / 头 ---"; od -An -tc -N 16 "${D}f" 2>/dev/null || echo '无法判定'
echo "--- cmdline / 内核版本 / dtb 线索 ---"
strings -n 5 "${D}f" 2>/dev/null | grep -iE 'androidboot|cmdline|Linux version|4\.14|dtb|mt6768|k68v1|mblock|reserve|console=|bootopt|capacity' | head -80 || echo '未命中'
echo "--- 可用解包工具 ---"
for b in unpack_bootimg magiskboot mkbootimg cpio lz4 xz unxz; do echo "[${D}b] ${D}(command -v ${D}b 2>/dev/null || echo 未找到)"; done
echo "说明：设备端常缺 unpack_bootimg / lz4；完整解 ramdisk+dtb 请到 PC 侧做，"
echo "      本条只提取可读字符串，不把『没解出来』说成『没有』。"
echo "BOOT=READ_ONLY_STRINGS_ONLY"
""".trimIndent()

    /** 图120 的 lineage-18.1-...-a64_bvS.img.xz */
    fun dumpLineageScript(file: String): String = """
f=${p(file)}
command -v strings >/dev/null 2>&1 || { echo "✗ 设备端没有 strings → 请到 PC 侧用 binwalk/strings 解析，本条不假装解出"; echo "STRINGS=UNAVAILABLE"; exit 2; }
if [ ! -r "${D}f" ]; then echo "✗ 文件不可读：${D}f"; echo "LINEAGE=NO_FILE"; exit 2; fi
echo "=== LineageOS GSI 镜像取证（图120 那个 a64_bvS）==="
echo "文件=${D}f 大小=${D}(stat -c %s "${D}f" 2>/dev/null)"
img="${D}f"
case "${D}f" in
  *.xz)
    if command -v xz >/dev/null 2>&1 || command -v unxz >/dev/null 2>&1; then
      img=/sdcard/Download/ht_lineage_decompressed.img
      if command -v xz >/dev/null 2>&1; then
        xz -dc "${D}f" > "${D}img" 2>/dev/null || { echo "✗ xz 解压失败"; exit 2; }
      else
        unxz -c "${D}f" > "${D}img" 2>/dev/null || { echo "✗ unxz 解压失败"; exit 2; }
      fi
      echo "已解压到 ${D}img （${D}(stat -c %s "${D}img" 2>/dev/null) 字节）；用完可手动删"
    else
      echo "✗ 设备端没有 xz/unxz → 请在 PC 上先解压出 .img 再放进 Download"
      echo "LINEAGE=NEED_PC_DECOMPRESS"; exit 2
    fi ;;
esac
echo "--- 镜像类型 ---"; od -An -tx1 -N 32 "${D}img" 2>/dev/null | head -2 || echo '无法判定'
echo "--- build.prop / 版本线索（strings 级）---"
strings -n 6 "${D}img" 2>/dev/null | grep -iE 'ro.build.fingerprint|ro.product|lineage|18\.1|a64_bvS|treble|ro.build.version.release' | head -60 || echo '未命中（镜像可能是 sparse/erofs，需 PC 侧 simg2img + debugfs/erofs_unpack）'
echo "--- 可用解包工具 ---"
for b in simg2img lpunpack debugfs erofs_unpack unxz xz; do echo "[${D}b] ${D}(command -v ${D}b 2>/dev/null || echo 未找到)"; done
echo "说明：GSI 镜像里不会有这台机的容量伪装（伪装在 system 之下），"
echo "      这条只用来确认『刷进去的到底是哪一层』，配合 sz.gsi_layers 看。 "
echo "LINEAGE=READ_ONLY_STRINGS_ONLY"
""".trimIndent()

    fun dumpCompareScript(dir: String): String = dumpHead("离线镜像 vs 在线真值 并排", dir) + """

echo "=== 离线侧（MTKClient 导出的分区）==="
ls -1 "${D}d" 2>/dev/null | grep -iE 'proinfo|nvram|lk|boot|tee|preloader' | head -30 | while read f; do
  echo "  ${D}f  ${D}(stat -c %s "${D}d/${D}f" 2>/dev/null) B"
done
echo "=== 在线侧（当前设备）==="
echo "  /sys/block/mmcblk0/size = ${D}(cat /sys/block/mmcblk0/size 2>/dev/null || echo 无法判定)"
echo "  model = ${D}(getprop ro.product.model 2>/dev/null || echo 无法判定)"
echo "  platform = ${D}(getprop ro.board.platform 2>/dev/null || echo 无法判定)"
echo "  fingerprint = ${D}(getprop ro.build.fingerprint 2>/dev/null || echo 无法判定)"
echo "  MemTotal = ${D}(grep MemTotal /proc/meminfo 2>/dev/null | awk '{print ${D}2}' || echo 无法判定) kB"
echo "=== 结论模板（请自己填，不自动判定）==="
echo "  ① proinfo/lk 里的板级串 vs 在线 platform → 是否同一块板"
echo "  ② 离线 PMT 分区末端地址 vs /sys/block size → 分区表有没有按 256G 排"
echo "  ③ 离线 boot 的 cmdline 容量参数 vs 内核当前 size → 伪装在哪一层"
echo "DUMP_COMPARE=READ_ONLY"
""".trimIndent()

    // ============================================================
    // G45 · root 下「恢复真实配置」（只碰显示层，边界写死）
    // ============================================================

    fun restoreScanScript(): String = head("可恢复项预检（只读，不写任何东西）") + """

echo "=== A 类：root 下可安全尝试恢复（系统显示层）==="
echo "  [A1] /sys 或 /proc 上的 bind mount 覆盖 → umount 后回读"
mount 2>/dev/null | grep -iE '/sys/block|/proc/meminfo|/sys/class/power_supply' | head -20 || echo '  未命中 bind 覆盖（未命中 ≠ 没有）'
echo "  [A2] 被 resetprop / init 改写的 ro.product.* → 需 resetprop 且必须回读"
echo "      resetprop=${D}(command -v resetprop 2>/dev/null || echo 未找到)"
echo "  [A3] 可疑 overlay / 伪装展示 APK → 只列表，不自动卸载"
pm list packages -3 2>/dev/null | grep -iE 'fake|config|spec|deviceinfo|phoneinfo' | head -10 || echo '  未命中'
echo ""
echo "=== B 类：需要 PC 侧 BROM / MTKClient，本工具不做 ==="
echo "  [B1] EXT_CSD SEC_COUNT / CSD 写回（mmc-utils + BROM，写错变砖）"
echo "  [B2] preloader / lk / seccfg / 分区表重刷"
echo "  [B3] 内核 MMC 驱动改回（需重编 boot 并重新签名）"
echo ""
echo "=== C 类：不可逆 / 不建议 ==="
echo "  [C1] 写满校验：会覆盖用户数据，只在 PC 上、先全盘备份后做"
echo "  [C2] 把 256G 显示硬改成 64G：只改显示，不解决环回，容易误导"
echo ""
echo "RESTORE_SCAN=READ_ONLY_NO_WRITE"
""".trimIndent()

    /**
     * 显示层恢复：只做两件可回读的事。
     * ① umount 假 sysfs bind（若命中）；② 有 resetprop 时把 ro.product.model 改回
     * 从硬件读到的板级串；没有就明确跳过。任何一步失败 exit 2 报 ✗。
     */
    fun restoreDisplayScript(): String = """
echo "=== 显示层恢复（Root，逐项回读，不装成功）==="
echo "只改显示，不改 eMMC 寄存器 / 分区表 / 内核驱动；不解决 LBA 环回。"
[ "${D}(id -u)" = "0" ] || { echo "✗ 需要 Root（当前 uid=${D}(id -u)）"; exit 2; }
bad=0

# ① 假 sysfs bind 覆盖
binds=${D}(mount 2>/dev/null | grep -iE ' on /sys/block | on /sys/class/power_supply ' | head -5)
if [ -n "${D}binds" ]; then
  echo "发现可疑覆盖："; echo "${D}binds"
  echo "${D}binds" | while read l; do
    t=${D}(echo "${D}l" | awk '{print ${D}3}')
    [ -n "${D}t" ] && { umount "${D}t" 2>/dev/null && echo "  umount ${D}t ✓" || echo "  umount ${D}t ✗"; }
  done
  echo "⚠ 上面是子 shell 执行，请再跑一次 sz.restore_scan 复核（本条不替你确认）"
else
  echo "① 未命中 sysfs bind 覆盖 → 跳过（未命中 ≠ 已恢复）"
fi

# ② 属性改写（仅当 resetprop 存在且能读到硬件板级串）
rp=${D}(command -v resetprop 2>/dev/null)
if [ -z "${D}rp" ]; then
  echo "② 无 resetprop → 跳过属性改写，不假装已恢复"
else
  hw=${D}(grep -iE 'Hardware|Processor' /proc/cpuinfo 2>/dev/null | head -1 | cut -d: -f2- | sed 's/^ *//')
  if [ -z "${D}hw" ]; then echo "② /proc/cpuinfo 读不到板级串 → 跳过"; else
    echo "② 硬件板级串=${D}hw"
    echo "   ⚠ 不自动写 ro.product.model：写错会让依赖型号的应用异常。"
    echo "   如确需改，请手工执行： resetprop ro.product.model '${D}hw'  然后 getprop 回读"
  fi
fi

echo ""
echo "=== 回读 ==="
echo "  /sys/block/mmcblk0/size = ${D}(cat /sys/block/mmcblk0/size 2>/dev/null || echo 无法判定)"
echo "  ro.product.model = ${D}(getprop ro.product.model 2>/dev/null || echo 无法判定)"
echo "RESTORE_DISPLAY=ISSUED_NOT_VERIFIED  请自己跑 sz.overview / sz.restore_scan 复核"
""".trimIndent()

    fun restoreOverlayScript(): String = head("可疑 overlay / 伪装 APK（dry-run，不卸载）") + """

echo "=== 已安装的第三方包（只列，不卸载）==="
pm list packages -3 2>/dev/null | head -80 || echo '无法判定'
echo "=== vendor/product overlay 目录 ==="
ls /vendor/overlay /product/overlay /system/product/overlay 2>/dev/null | head -60 || echo '未命中或不可读'
echo "=== 结论 ==="
echo "DRYRUN=NO_UNINSTALL。本条不自动停用/卸载任何包；"
echo "真要处理请逐条确认，且注意伪装更可能在 eMMC 固件而非 APK 层。"
echo "RESTORE_OVERLAY=DRYRUN"
""".trimIndent()

    fun restoreFaqScript(): String = """
cat <<'HTEOF'
=== 「恢复真实配置」能做什么 / 做不到什么 ===
用户诉求：root 下把山寨机被改的配置恢复成真实的。先把话说死：
  ✅ 能恢复 = 系统显示层（假 build.prop / resetprop 属性 / sysfs bind 覆盖 /
     overlay 展示 APK）。这类改动可回读、可回滚、写错最多显示不对。
  ❌ 恢复不了 = eMMC 控制器固件里的 CSD / SEC_COUNT、内核 MMC 驱动、
     preloader / LK / 分区表。这些要 PC 侧 BROM + mmc-utils / MTKClient，
     写错直接变砖，且 64G 颗粒物理上永远变不成 256G。

【为什么刷 GSI 之后 256G 还在】
  system 换了，preloader/LK/eMMC 固件/驱动没换。伪装在 system 之下。
  所以「恢复」的正确目标不是把设置里的数字改成 64G（那只改显示、不解决环回），
  而是：① 用 sz.capacity / sz.extcsd 拿到真值；② 把真值写进验机报告；
  ③ 别再往超过真实容量的区域写数据（会环回覆盖前面的文件）。

【PC 侧该做什么（本工具只给指引）】
  python mtk.py printgpt             # 拿真实 PMT 分区表
  python mtk.py r proinfo proinfo.bin
  python mtk.py r nvram nvram.bin
  mmc extcsd read /dev/mmcblk0       # 读 SEC_COUNT 真值
  写满校验（H2testw / f3）只在 PC 上、先全盘备份后做，别在手机上跑。
  ⚠ 图119 那些 dump 含 IMEI 与无线校准数据：只在本地保存，别上传别发人。

【诚实边界】
  szr.restore_display 只发「已下发，未验证」，必须自己回读；
  任何一步失败 exit 2 报 ✗，不把命令返回 0 当成功。
  本组不提供写 EXT_CSD / 刷分区 / 重编内核的按钮，也不留假入口。
HTEOF
echo "RESTORE_FAQ=READ_ONLY"
""".trimIndent()
}
