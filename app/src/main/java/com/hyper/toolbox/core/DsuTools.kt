package com.hyper.toolbox.core

/**
 * v61 · G46「DSU 侧载 GSI」
 *
 * 参照 DSU Sideloader 的两条真实路径，不自己造 API：
 *  - ADB / shell(2000) 常规系统路线：把镜像 URI + KEY_SYSTEM_SIZE + KEY_USERDATA_SIZE
 *    交给 com.android.dynsystem/.VerificationActivity（AOSP「Install GSIs using DSU and the command line」）。
 *    系统安装器会弹确认框，装完给常驻通知，主系统分区与 userdata 不动。
 *  - Root 直接装：gsi_tool install --gsi-size=... --userdata-size=... [--wipe] < raw.img
 *    （AOSP platform/system/gsid）。不经过系统确认框，但仍是系统自己的 DSU 服务。
 *
 * 用户空间大小：默认 2GB（DSU Sideloader 默认值），可 2~64GB 整数调整；
 * 平台通常把上限限制为 /data 可用空间的 40%，脚本按 df 实算并校验，超了 exit 2。
 * 已装实例改大小必须 --wipe 重装，不会静默生效，dsu.resize 默认 dry-run。
 *
 * 纪律（承接 v38 起「不装成功」）：
 *  - 安装类只报 ISSUED_NOT_VERIFIED，绝不宣称 DSU 已就绪；有没有通知、能不能启动要自己看。
 *  - 读不到的字段写「无法判定」，不把「没读到」说成「没有」。
 *  - gsi_tool 参数格式先 --help 探测，认不出就停，不瞎猜老版位置参数。
 *  - 压缩镜像（gz/xz）要解压成 raw 才能喂 gsi_tool；设备端没有 xz 就明确让 PC 先解压。
 *  - 不下载镜像、不改签名校验、不刷任何物理分区、不碰 /metadata 之外的系统状态。
 */
object DsuTools {

    /** Kotlin raw string 里 ${D}x 输出 shell 的 $x，避免被当成字符串插值 */
    private val D = "$"

    fun safePath(v: String): String =
        v.filter { it != '\'' && it != '\n' && it != '\r' && it != ';' &&
            it != '`' && it != '$' && it != '|' && it != '&' }.take(240)

    fun safeNum(v: String): String = v.filter { it.isDigit() }.take(4)

    private fun p(v: String): String = q(safePath(v))

    private fun gbOf(v: String): String = safeNum(v).takeIf { it.isNotEmpty() } ?: "8"

    /** 公共前置：路径、镜像原始大小、userdata 字节数、40% 可用空间校验 */
    private fun common(img: String, gb: String): String {
        val g = gbOf(gb)
        return """
echo "=== DSU 安装前置检查（只读 + 计算，不写盘）==="
f=${p(img)}
gb=$g
echo "镜像: ${D}f"
echo "用户空间: ${D}gb GB"
[ -f "${D}f" ] || { echo "✗ 镜像文件不存在：${D}f（用内置文件管理器重选）"; exit 2; }

magic=${D}(dd if="${D}f" bs=1 count=6 2>/dev/null | od -An -tx1 2>/dev/null | tr -d ' \n')
echo "镜像头 6 字节: ${D}{magic:-无法判定}"
case "${D}magic" in
  1f8b*)
    if command -v gzip >/dev/null 2>&1; then
      sys=${D}(gzip -dc "${D}f" 2>/dev/null | wc -c)
      echo "格式: gzip，解压后 ${D}sys 字节（KEY_SYSTEM_SIZE 用这个值）"
    else
      echo "✗ gzip 不可用，无法算解压后大小；先跑「★ 解压 GSI 为 raw」"; exit 2
    fi
    ;;
  fd377a585a00*)
    echo "✗ xz 压缩镜像：gsi_tool 只吃 raw；先跑「★ 解压 GSI 为 raw」"
    echo "  设备端没有 xz 时请在 PC 上 unxz 后再 push，脚本不猜解压后大小"
    exit 2
    ;;
  *)
    sys=${D}(stat -c %s "${D}f" 2>/dev/null)
    echo "格式: raw / 未识别，按文件实际大小 ${D}sys 字节"
    ;;
esac
[ -n "${D}sys" ] && [ "${D}sys" -gt 1048576 ] 2>/dev/null || { echo "✗ 系统镜像大小无法判定或过小（${D}sys）"; exit 2; }

avail=${D}(df -k /data 2>/dev/null | tail -1 | tr -s ' ' | cut -d' ' -f4)
[ -n "${D}avail" ] || { echo "✗ 读不到 /data 可用空间，无法校验上限"; exit 2; }
limit_kb=${D}((${D}avail * 40 / 100))
ud_kb=${D}((${D}gb * 1024 * 1024))
ud=${D}((${D}gb * 1024 * 1024 * 1024))
echo "/data 可用: ${D}avail KB；平台常见 40% 上限约 ${D}limit_kb KB；本次 userdata ${D}ud_kb KB (${D}ud 字节)"
[ "${D}gb" -ge 2 ] && [ "${D}gb" -le 64 ] || { echo "✗ 用户空间须为 2~64 的整数 GB（当前 ${D}gb）"; exit 2; }
[ "${D}ud_kb" -le "${D}limit_kb" ] || { echo "✗ userdata 超过可用空间 40% 上限，调小 GB 或先腾空间"; exit 2; }
need_kb=${D}((${D}sys / 1024 + ${D}ud_kb))
[ "${D}need_kb" -le "${D}avail" ] || { echo "✗ 预计需要 ${D}need_kb KB，可用仅 ${D}avail KB"; exit 2; }
echo "PRECHECK=PASS（还没写任何东西）"
""".trimIndent()
    }

    /** ADB / shell 常规路线：交给系统 VerificationActivity */
    private fun adbBody(): String = """
echo "--- ADB / Shizuku 常规系统路线 ---"
if ! pm path com.android.dynsystem >/dev/null 2>&1; then
  echo "✗ 本机没有 com.android.dynsystem（ROM 未启用 DSU），不要用 root 硬装"; exit 2
fi
out=${D}(am start-activity \
  -n com.android.dynsystem/com.android.dynsystem.VerificationActivity \
  -a android.os.image.action.START_INSTALL \
  -d "file://${D}f" \
  --el KEY_SYSTEM_SIZE "${D}sys" \
  --el KEY_USERDATA_SIZE "${D}ud" 2>&1)
rc=${D}?
echo "${D}out"
echo "AM_EXIT=${D}rc"
[ "${D}rc" -eq 0 ] || { echo "✗ am start-activity 失败"; exit 2; }
printf '%s\n' "${D}out" | grep -Eq 'Error|Exception|Security|not found|Unknown|denied' && {
  echo "✗ 系统安装器拒绝了这次 Intent（常见于 GSI 签名不被信任 / 未解锁 BL / ROM 阉割 DSU）"; exit 2; }
echo "DSU_ADB=ISSUED_NOT_VERIFIED"
echo "→ 接下来去【系统弹窗点确认】，再看通知栏 DSU 进度；装完通知里点 Restart 才进 GSI。"
echo "→ 本条只报「已下发」，不报「已装好」。跑「★ DSU 状态」回读 /metadata/gsi。"
""".trimIndent()

    /** Root 路线：gsi_tool 直接装（stdin 读 raw 镜像） */
    private fun rootBody(wipe: String): String {
        val wipeArg = if (wipe == "true") " --wipe" else ""
        return """
echo "--- Root 直接装：gsi_tool ---"
command -v gsi_tool >/dev/null 2>&1 || { echo "✗ 本机没有 gsi_tool（ROM 未带 gsid），无法直接装"; exit 2; }
case "${D}magic" in
  1f8b*|fd377a585a00*) echo "✗ gsi_tool 只吃 raw 镜像，先跑「★ 解压 GSI 为 raw」"; exit 2 ;;
esac
ghelp=${D}(gsi_tool --help 2>&1 || gsi_tool help 2>&1 || true)
echo "--- gsi_tool --help ---"
echo "${D}ghelp"
printf '%s\n' "${D}ghelp" | grep -q -- '--gsi-size' || {
  echo "✗ 本机 gsi_tool 参数格式未识别，按上面 --help 手工执行，不瞎猜老版位置参数"; exit 2; }
echo "--- gsi_tool install（可能要十几分钟，别关弹窗）---"
gsi_tool install --gsi-size=${D}sys --userdata-size=${D}ud${wipeArg} < "${D}f" 2>&1
rc=${D}?
echo "GSI_TOOL_EXIT=${D}rc"
[ "${D}rc" -eq 0 ] || { echo "✗ gsi_tool install 失败（原样输出见上）"; exit 2; }
echo "DSU_ROOT=ISSUED_NOT_VERIFIED"
echo "→ 回读「★ DSU 状态」确认 /metadata/gsi/install_status；通知栏 Discard / 重启可回原系统。"
""".trimIndent()
    }

    /** 镜像探测：只读，不装成功、不猜压缩后大小 */
    fun imageProbeScript(img: String): String = """
echo "=== DSU 镜像探测（只读）==="
f=${p(img)}
[ -f "${D}f" ] || { echo "✗ 文件不存在：${D}f"; exit 2; }
echo "路径: ${D}f"
echo "大小: ${D}(stat -c %s "${D}f" 2>/dev/null) 字节"
echo "mtime: ${D}(stat -c %y "${D}f" 2>/dev/null || echo 无法判定)"
magic=${D}(dd if="${D}f" bs=1 count=6 2>/dev/null | od -An -tx1 2>/dev/null | tr -d ' \n')
echo "头 6 字节: ${D}{magic:-无法判定}"
case "${D}magic" in
  1f8b*) echo "DSU_IMAGE=GZIP（ADB 路线可直接喂；Root/gsi_tool 需先解压成 raw）" ;;
  fd377a585a00*) echo "DSU_IMAGE=XZ（设备端常缺 xz，PC 先 unxz；gsi_tool 需 raw）" ;;
  3aff26ed*) echo "DSU_IMAGE=ANDROID_SPARSE（需 simg2img 转 raw，PC 侧做）" ;;
  *) echo "DSU_IMAGE=RAW_OR_UNKNOWN（按实际字节数当 KEY_SYSTEM_SIZE）" ;;
esac
echo "压缩工具: gzip=${D}(command -v gzip || echo 无) xz=${D}(command -v xz || echo 无) simg2img=${D}(command -v simg2img || echo 无)"
echo "PROBE=READ_ONLY_NO_INSTALL"
""".trimIndent()

    /** 解压为 raw，回读大小；设备端没 xz 就明确让 PC 处理 */
    fun prepareScript(img: String): String = """
echo "=== 解压 GSI 为 raw（写 /sdcard/Download，不动系统分区）==="
f=${p(img)}
[ -f "${D}f" ] || { echo "✗ 源镜像不存在：${D}f"; exit 2; }
magic=${D}(dd if="${D}f" bs=1 count=6 2>/dev/null | od -An -tx1 2>/dev/null | tr -d ' \n')
base=${D}(basename "${D}f" | sed 's/\.\(gz\|xz\)${D}//; s/\.img${D}//')
out="/sdcard/Download/${D}{base}.raw"
case "${D}magic" in
  1f8b*)
    command -v gzip >/dev/null 2>&1 || { echo "✗ gzip 不可用"; exit 2; }
    gzip -dc "${D}f" > "${D}out" || { echo "✗ 解压失败（空间够吗）"; rm -f "${D}out"; exit 2; }
    ;;
  fd377a585a00*)
    if command -v xz >/dev/null 2>&1; then
      xz -dc "${D}f" > "${D}out" || { echo "✗ 解压失败"; rm -f "${D}out"; exit 2; }
    else
      echo "✗ 设备端没有 xz：请在 PC 上 unxz 出 raw 再 push 到 /sdcard/Download/，然后重选文件"
      echo "  本条不假装解压成功，也不猜解压后大小"; exit 2
    fi
    ;;
  *)
    echo "源镜像不是 gz/xz，直接当 raw 用（不复制、不改写）"
    out="${D}f"
    ;;
esac
[ -f "${D}out" ] || { echo "✗ 解压后文件不存在"; exit 2; }
sz=${D}(stat -c %s "${D}out" 2>/dev/null)
echo "RAW_PATH=${D}out"
echo "KEY_SYSTEM_SIZE=${D}sz"
[ "${D}sz" -gt 1048576 ] 2>/dev/null || { echo "✗ raw 镜像过小或大小无法判定"; exit 2; }
echo "PREPARE=VERIFIED_RAW_READY"
echo "→ 把「GSI 镜像路径」改成上面 RAW_PATH，再跑安装。"
""".trimIndent()

    fun checkScript(): String = """
echo "=== DSU 环境预检（只读）==="
echo "Android: ${D}(getprop ro.build.version.release) / SDK ${D}(getprop ro.build.version.sdk) / ${D}(getprop ro.build.version.security_patch)"
echo "机型: ${D}(getprop ro.product.model) / ${D}(getprop ro.product.device) / ${D}(getprop ro.board.platform)"
echo "内核: ${D}(uname -r)"
echo "BL 锁: ro.boot.flash.locked=${D}(getprop ro.boot.flash.locked || echo 无法判定)"
echo "动态分区: ${D}(getprop ro.boot.dynamic_partitions || echo 无法判定)"
echo "dynsystem: ${D}(pm path com.android.dynsystem 2>/dev/null || echo 未安装)"
echo "gsid 进程: ${D}(pidof gsid 2>/dev/null || echo 未运行)"
echo "gsi_tool: ${D}(command -v gsi_tool || echo 不存在)"
echo "SELinux: ${D}(getenforce 2>/dev/null || echo 无法判定)"
echo "开发者 DSU 开关: dynamic_system=${D}(settings get global dynamic_system 2>/dev/null || echo 无法判定)"
echo "--- /data 空间 ---"
df -k /data 2>/dev/null || echo "df 无法判定"
echo "--- /metadata/gsi ---"
ls -la /metadata/gsi 2>/dev/null || echo "读不到（正常，需 root 或未安装过 DSU）"
echo "--- /data/gsi ---"
ls -la /data/gsi 2>/dev/null || echo "读不到或尚无 GSI 镜像"
echo "DSU_CHECK=READ_ONLY_NO_WRITE"
echo "提示：Android 10+ 才有 DSU；部分 ROM 阉割 dynsystem/gsid，装不了就是装不了，别硬来。"
""".trimIndent()

    /** 用户空间大小：算 40% 上限、转成字节、生成两种参数；纯计算不写 */
    fun userdataScript(gb: String): String {
        val g = gbOf(gb)
        return """
echo "=== DSU 用户空间大小换算（只读计算）==="
gb=$g
echo "请求: ${D}gb GB（DSU Sideloader 默认 2GB，XDA 上大 GSI 常建议 ≥10GB）"
[ "${D}gb" -ge 2 ] && [ "${D}gb" -le 64 ] || { echo "✗ 须为 2~64 的整数 GB"; exit 2; }
avail=${D}(df -k /data 2>/dev/null | tail -1 | tr -s ' ' | cut -d' ' -f4)
[ -n "${D}avail" ] || { echo "✗ 读不到 /data 可用空间"; exit 2; }
limit_kb=${D}((${D}avail * 40 / 100))
ud_kb=${D}((${D}gb * 1024 * 1024))
ud=${D}((${D}gb * 1024 * 1024 * 1024))
echo "/data 可用 ${D}avail KB；平台常见 40% 上限 ≈ ${D}limit_kb KB"
echo "KEY_USERDATA_SIZE=${D}ud"
echo "--el KEY_USERDATA_SIZE ${D}ud"
echo "gsi_tool install --userdata-size=${D}ud ..."
[ "${D}ud_kb" -le "${D}limit_kb" ] || { echo "✗ 超过上限，调小 GB；实际能否分配以 gsi_tool 返回为准"; exit 2; }
echo "USERDATA=WITHIN_COMMON_LIMIT"
echo "注意：已装实例改大小不会原地生效，要带 --wipe 重装（见「★ 调整已装 DSU 的用户空间」）。"
""".trimIndent()
    }

    fun adbInstallScript(img: String, gb: String): String =
        common(img, gb) + "\n" + adbBody()

    fun rootInstallScript(img: String, gb: String, wipe: String): String =
        common(img, gb) + "\n" + rootBody(wipe)

    /** 一键：有 root 就直接装，否则走 ADB 常规系统路线 */
    fun oneClickScript(img: String, gb: String, wipe: String): String {
        val head = """
echo "=== 自动选路 ==="
uid=${D}(id -u)
if [ "${D}uid" = "0" ] || su -c 'id -u' 2>/dev/null | grep -q '^0'; then
  echo "DSU_MODE=ROOT_GSITOOL（检测到 root，走直接装）"
""".trimIndent()
        val mid = """
else
  echo "DSU_MODE=ADB_SYSTEM_INSTALLER（无 root，走系统常规路线）"
""".trimIndent()
        return common(img, gb) + "\n" + head + "\n" + rootBody(wipe) + "\n" +
            mid + "\n" + adbBody() + "\nfi\n"
    }

    /** 已装实例改 userdata：默认 dry-run，apply=true 才带 --wipe 重装并回读 */
    fun resizeScript(img: String, gb: String, apply: String): String {
        val head = """
echo "=== 调整已装 DSU 的用户空间（= 带 --wipe 重装）==="
echo "⚠ 会清空这个 DSU 实例的 userdata；主系统 /data 不受影响"
echo "APPLY=$apply"
""".trimIndent()
        return if (apply == "true") {
            head + "\n" + common(img, gb) + "\n" + rootBody("true") +
                "\necho \"RESIZE=ISSUED_NOT_VERIFIED（带 --wipe 重装，回读见上）\"\n"
        } else {
            head + """
echo "RESIZE=DRYRUN_NO_WRITE"
echo "○ 只打印，未执行。把「真正执行」改 true 才会带 --wipe 重装。"
echo "→ GSI 镜像路径选同一份 raw 文件，用户空间填新 GB 值。"
""".trimIndent()
        }
    }

    fun statusScript(): String = """
echo "=== DSU 状态回读（只读）==="
echo "--- gsi_tool status ---"
if command -v gsi_tool >/dev/null 2>&1; then gsi_tool status 2>&1 || echo "(status 返回非 0，原样输出)"; else echo "gsi_tool 不存在"; fi
echo "--- /metadata/gsi/install_status ---"
cat /metadata/gsi/install_status 2>/dev/null || echo "读不到或尚未安装（Shizuku 常无权读 /metadata）"
echo "--- /metadata/gsi 目录 ---"
ls -la /metadata/gsi 2>/dev/null || echo "读不到"
echo "--- /data/gsi 镜像 ---"
ls -la /data/gsi 2>/dev/null || echo "读不到或尚未安装"
echo "--- gsid / dynsystem ---"
echo "gsid pid=${D}(pidof gsid 2>/dev/null || echo 未运行)"
echo "dynsystem=${D}(pm path com.android.dynsystem 2>/dev/null || echo 未安装)"
echo "DSU_STATUS=READ_ONLY"
echo "判定：install_status=ok 且通知栏有「动态系统」才算就绪；读不到一律「无法判定」。"
""".trimIndent()

    private fun stickyScript(action: String, label: String): String = """
echo "=== DSU $label（gsi_tool $action）==="
command -v gsi_tool >/dev/null 2>&1 || { echo "✗ 没有 gsi_tool"; exit 2; }
out=${D}(gsi_tool $action 2>&1)
rc=${D}?
echo "${D}out"
echo "GSI_TOOL_EXIT=${D}rc"
[ "${D}rc" -eq 0 ] || { echo "✗ gsi_tool $action 失败，不宣称已生效"; exit 2; }
echo "--- 回读 /metadata/gsi/install_status ---"
cat /metadata/gsi/install_status 2>/dev/null || echo "读不到（无法判定，不装成功）"
echo "DSU_ACTION=$action=ISSUED_READ_BACK_ABOVE"
""".trimIndent()

    fun enableScript(): String = stickyScript("enable", "设为 sticky（多次重启仍进 GSI）")
    fun oneshotScript(): String = stickyScript("enable -s", "单次启动（one-shot，重启一次回原系统）")
    fun disableScript(): String = stickyScript("disable", "禁用（下次启动回原系统，镜像保留）")

    fun discardScript(): String = """
echo "=== 丢弃 DSU（gsi_tool wipe，DANGER）==="
echo "⚠ 会删除 GSI 镜像与这个 DSU 实例的 userdata；主系统 / 主 userdata 不动"
command -v gsi_tool >/dev/null 2>&1 || { echo "✗ 没有 gsi_tool"; exit 2; }
out=${D}(gsi_tool wipe 2>&1)
rc=${D}?
echo "${D}out"
echo "GSI_TOOL_EXIT=${D}rc"
[ "${D}rc" -eq 0 ] || { echo "✗ wipe 失败"; exit 2; }
echo "--- 回读 ---"
ls -la /metadata/gsi 2>/dev/null || echo "（/metadata/gsi 已不存在 = 已清）"
cat /metadata/gsi/install_status 2>/dev/null || echo "install_status 读不到（正常，已清）"
echo "DSU_DISCARD=ISSUED_READ_BACK_ABOVE"
echo "重启一次即可确认回到原系统；通知栏 Discard 按钮效果等同。"
""".trimIndent()

    /** 生成 PC 侧 adb 命令文本（不执行，给完全没有 Shizuku 的情况） */
    fun adbScriptText(gb: String): String {
        val g = gbOf(gb)
        val ud = g.toLong() * 1024L * 1024L * 1024L
        return """
echo "=== PC 侧 adb 命令（本条只在屏幕上打印，不在设备上执行）==="
echo "1) 准备 raw 并 gzip："
echo "   simg2img system.img system.raw   # sparse 才需要"
echo "   gzip -c system.raw > system.raw.gz"
echo "   adb push system.raw.gz /storage/emulated/0/Download/"
echo "2) 拿解压后大小："
echo "   SZ=${D}(du -b system.raw | cut -f1)"
echo "3) 启动系统安装器（用户空间 $g GB = $ud 字节）："
echo "   adb shell am start-activity -n com.android.dynsystem/com.android.dynsystem.VerificationActivity -a android.os.image.action.START_INSTALL -d file:///storage/emulated/0/Download/system.raw.gz --el KEY_SYSTEM_SIZE ${D}SZ --el KEY_USERDATA_SIZE $ud"
echo "4) 通知栏确认 → 装完点 Restart；冷重启回原系统，Discard 清理。"
echo "ADB_SCRIPT=TEXT_ONLY_NO_EXEC"
""".trimIndent()
    }

    fun logScript(): String = """
echo "=== DSU / gsid 日志（只读）==="
echo "--- logcat -d -t 300 ---"
logcat -d -t 300 -s gsid:* DynamicSystemService:* dynsystem:* 2>/dev/null || echo "logcat 读取失败（无法判定）"
echo "--- dmesg 中的 gsi ---"
dmesg 2>/dev/null | grep -i -E 'gsi|dynamic.?system|lp_metadata' || echo "dmesg 无匹配或被 dmesg_restrict 挡（无法判定）"
echo "DSU_LOG=READ_ONLY"
""".trimIndent()

    fun faqScript(): String = """
echo "=== DSU 侧载 GSI · 能做什么 / 做不到什么 ==="
echo "【两条路】"
echo "  ADB / Shizuku shell(2000)：am start-activity 把镜像 URI + KEY_SYSTEM_SIZE +"
echo "  KEY_USERDATA_SIZE 交给 com.android.dynsystem/.VerificationActivity → 系统确认框 → 通知栏进度。"
echo "  这就是 DSU Sideloader 的 ADB / Shizuku 模式，也是 AOSP 官方命令行流程。"
echo "  Root：gsi_tool install --gsi-size --userdata-size [--wipe] < raw.img，"
echo "  直接调系统 gsid 服务，不弹确认框、不经过 VerificationActivity。"
echo "【用户空间】默认 2GB；2~64GB 整数可调；平台常按 /data 可用空间 40% 封顶，"
echo "  脚本用 df 实算。大 GSI（ColorOS / 带 GMS）常要 ≥10GB，不然开机崩。"
echo "  已装实例改大小必须 --wipe 重装，不会原地变大。"
echo "【镜像】gz 可直接喂系统安装器；gsi_tool 只吃 raw。xz 设备端多半没有解压器，"
echo "  在 PC 上 unxz 再 push；sparse 要先 simg2img。KEY_SYSTEM_SIZE 必须是解压后字节数。"
echo "【前提】Android 10+；com.android.dynsystem / gsid 存在；/data 有足够空间；"
echo "  多数 ROM 要求 GSI 由 Google/OEM 签名或未锁 BL，第三方 GSI 可能被 VerificationActivity 拒。"
echo "  你这台已刷 Lineage GSI + 做过 Bootloader unlock，条件比普通山寨机好，但 ROM 阉割 DSU 就没辙。"
echo "【安全】DSU 不写 system/vendor、不动主 userdata；冷重启回原系统；"
echo "  discard/wipe 清 GSI 镜像。sticky 会多次重启都进 GSI，忘了关会以为变砖，用 disable 退。"
echo "【边界】本工具不下载镜像、不破解签名校验、不刷物理分区、不改 AVB；"
echo "  安装类只报 ISSUED_NOT_VERIFIED，装没装好看通知栏 + /metadata/gsi/install_status。"
echo "DSU_FAQ=READ_ONLY"
""".trimIndent()
}
