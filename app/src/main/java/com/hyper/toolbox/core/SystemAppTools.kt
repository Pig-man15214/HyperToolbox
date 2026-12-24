package com.hyper.toolbox.core

/**
 * G42「系统应用 / priv-app」脚本（v61 起只保留这一组）。
 *
 * 设计原则（承接 v38 起「回读判定，不装成功」）：
 *  - 所有可写能力只报「已下发」，是否生效一律以独立的 verify 回读为准；
 *  - 写 /system 前先备份到 /sdcard，失败即停，不做半成品改动；
 *  - 动态分区 + AVB 下物理写入可能破校验，主链明确标注风险与无 BL 解锁的后果。
 *
 * v61：FLAG_SECURE / 宣传片录屏那四组（原 G43~G46）按用户要求整块删除，
 *      三个专用源文件与首页/执行弹窗入口一并清掉。现 G43~G45 是山寨机验机组。
 */
object SystemAppTools {

    /** Kotlin 字符串模板里用来输出裸 $ 的字符 */
    private val D = "$"

    /** 包名收敛：只允许字母数字下划线点，杜绝命令注入 */
    fun safePkg(raw: String): String =
        raw.trim().filter { it.isLetterOrDigit() || it == '_' || it == '.' }.take(120)

    /** 路径参数一律单引号转义 */
    fun safePath(raw: String): String = q(raw.trim().take(400))

    fun safeNum(raw: String): String = raw.trim().filter { it.isDigit() }.take(6)

    fun targetDir(pkg: String, priv: Boolean): String {
        val n = safePkg(pkg).replace('.', '_')
        return if (priv) "/system/priv-app/$n" else "/system/app/$n"
    }
    private fun body_env(): String = """
echo "=== /system 挂载与可写性（只读探测） ==="
mount | grep -E ' on /system | on /system_ext | on /product ' | head -20 || echo '(未找到 /system 挂载项)'
echo "=== 动态分区 / AVB / 验证状态 ==="
for k in ro.boot.dynamic_partitions ro.boot.vbmeta.avb_version ro.boot.verifiedbootstate ro.boot.flash.locked ro.build.type ro.product.system.type; do
  echo "${D}k = ${D}(getprop ${D}k 2>/dev/null)"
done
echo "=== 系统应用目录 ==="
for d in /system/app /system/priv-app /system_ext/app /system_ext/priv-app /product/app /product/priv-app; do
  if [ -d "${D}d" ]; then echo "${D}d : ${D}(ls -1 "${D}d" 2>/dev/null | wc -l) 项"; else echo "${D}d : 不存在"; fi
done
echo "=== privapp-permissions 白名单 ==="
ls -1 /system/etc/permissions/privapp-permissions* /vendor/etc/permissions/privapp-permissions* /product/etc/permissions/privapp-permissions* 2>/dev/null || echo '(本机没有可见的白名单文件)'
echo "=== 结论 ==="
echo "本条只读，不写 /system。若 /system 为 ro 且 vbmeta.avb_version 非空，物理写入可能被校验拒绝甚至无法开机。"
echo "ENV=READ_ONLY"""".trimIndent()

    private fun body_list(): String = """
echo "=== pm list packages -s -f ==="
pm list packages -s -f 2>/dev/null | head -120
echo "=== priv-app 目录内容 ==="
for d in /system/priv-app /system_ext/priv-app /product/priv-app; do
  [ -d "${D}d" ] || continue
  echo "--- ${D}d ---"
  ls -1 "${D}d" 2>/dev/null | head -80
done
echo "=== 已更新系统应用（data 里有新版本） ==="
pm list packages -s -f 2>/dev/null | grep '/data/app' | head -40 || echo '(无)'""".trimIndent()

    private fun body_flags(): String = """
echo "=== pm path ==="
pm path "${D}p" 2>/dev/null || { echo "✗ 找不到 ${D}p"; exit 2; }
echo "=== dumpsys package 标志 ==="
dumpsys package "${D}p" 2>/dev/null | grep -E 'flags=|privateFlags=|pkgFlags=|versionCode=|firstInstallTime|codePath=' | head -25
echo "=== 判定 ==="
pp=${D}(pm path "${D}p" 2>/dev/null | head -1 | cut -d: -f2-)
case "${D}pp" in
  /system/*|/system_ext/*|/product/*|/vendor/*|/apex/*) echo "✓ ${D}p 已是系统分区应用：${D}pp" ;;
  *) echo "○ ${D}p 当前是用户应用（/data/app）：${D}pp" ;;
esac""".trimIndent()

    private fun body_plan(): String = """
echo "=== 迁移计划 · Dry-run（只打印，不写任何东西）==="
p_ok=${D}(printf '%s' "${D}p" | grep -E '^[A-Za-z0-9_.]+${D}')
[ -z "${D}p_ok" ] && { echo "✗ 包名含非法字符，拒绝执行"; exit 2; }
pp=${D}(pm path "${D}p" 2>/dev/null | head -1 | cut -d: -f2-)
[ -z "${D}pp" ] && { echo "✗ 找不到 ${D}p 的 APK，先确认已安装"; exit 2; }
case "${D}pp" in /system/*|/system_ext/*|/product/*) echo "✓ 已是系统应用，无需转换：${D}pp"; echo "DRYRUN=NOOP"; exit 0;; esac
name=${D}(printf '%s' "${D}p" | tr '.' '_')
echo "源 APK      ：${D}pp"
echo "目标目录    ：${D}target"
echo "备份位置    ：/sdcard/Download/HyperToolbox/sysapp-backups/${D}{name}_<时间>.apk"
echo "标记文件    ：${D}target/.ht_sysapp_marker（回滚时凭它才删目录）"
echo "将要执行的动作："
echo "  1. 备份源 APK 到 /sdcard"
echo "  2. /system 为 ro 时 mount -o remount,rw /system（失败即停，不继续）"
echo "  3. mkdir -p ${D}target；cp APK 进去；chmod 0755 目录 / 0644 APK；chown 0:0；restorecon"
echo "  4. 写 .ht_sysapp_marker"
echo "  5. pm uninstall -k --user 0 ${D}p（保数据，避免与 /system 副本重复）"
echo "  6. 提示重启 / am restart 让 PackageManager 重扫"
echo ""
echo "⚠ 风险（先看清再执行 sysapp.convert）："
echo "  • 动态分区 + AVB 下写物理块可能破校验导致无法开机；本机无 BL 解锁时改错只能 recovery / 线刷。"
echo "  • 卸载用户副本后到重扫完成前，应用会暂时消失；出问题用 sysapp.rollback 从备份装回。"
echo "  • priv-app 若声明了 privileged 权限，必须在 privapp-permissions XML 里白名单声明，"
echo "    否则系统可能拒授权甚至不开机。本工具只给建议，不自动写白名单。"
echo "  • priv-app 不等于平台签名：CAPTURE_SECURE_OUTPUT 这类 signature 权限仍拿不到（signature 权限，priv-app 拿不到）。"
echo "DRYRUN=NO_WRITE"""".trimIndent()

    private fun body_convert(): String = """
set -u
p_ok=${D}(printf '%s' "${D}p" | grep -E '^[A-Za-z0-9_.]+${D}')
[ -z "${D}p_ok" ] && { echo "✗ 包名含非法字符，拒绝执行"; exit 2; }
pp=${D}(pm path "${D}p" 2>/dev/null | head -1 | cut -d: -f2-)
[ -z "${D}pp" ] && { echo "✗ 找不到 ${D}p 的 APK"; exit 2; }
case "${D}pp" in /system/*|/system_ext/*|/product/*) echo "✓ 已是系统应用，无需转换：${D}pp"; exit 0;; esac
name=${D}(printf '%s' "${D}p" | tr '.' '_')
bakdir=/sdcard/Download/HyperToolbox/sysapp-backups
mkdir -p "${D}bakdir" || { echo "✗ 备份目录建不了，停止"; exit 2; }
bak="${D}bakdir/${D}{name}_${D}(date +%s).apk"
cp "${D}pp" "${D}bak" 2>&1 || { echo "✗ 备份失败，停止（不做任何系统改动）"; exit 2; }
echo "✓ 备份：${D}bak"
mnt=${D}(mount | grep -E ' on /system ' | head -1)
case "${D}mnt" in
  *'(rw,'*|*',rw,'*|*' rw,'*) echo "○ /system 已是 rw" ;;
  *)
    echo "○ /system 为 ro，尝试 remount rw"
    mount -o remount,rw /system 2>&1 || { echo "✗ remount rw 失败（动态分区 / AVB 拦截），停止，未改动系统"; exit 2; }
    ;;
esac
mkdir -p "${D}target" 2>&1 || { echo "✗ 目标目录建不了，停止"; exit 2; }
cp "${D}pp" "${D}target/${D}name.apk" 2>&1 || { echo "✗ 复制 APK 失败，停止"; exit 2; }
chmod 0755 "${D}target"; chmod 0644 "${D}target/${D}name.apk"
chown 0:0 "${D}target" "${D}target/${D}name.apk" 2>/dev/null
if command -v restorecon >/dev/null 2>&1; then restorecon -R "${D}target" 2>/dev/null; fi
printf '%s\n' "${D}p" > "${D}target/.ht_sysapp_marker"
echo "✓ 已写入：${D}target/${D}name.apk"
echo "=== 回读（写入层）==="
cmp -s "${D}pp" "${D}target/${D}name.apk" && echo "✓ 字节一致" || { echo "✗ 回读不一致，停止，不卸载用户副本"; exit 3; }
if [ "${D}uninst" = "1" ]; then
  echo "○ 卸载用户副本（保数据）：pm uninstall -k --user 0 ${D}p"
  pm uninstall -k --user 0 "${D}p" 2>&1 || echo "⚠ 卸载命令返回非 0，继续（以重启后回读为准）"
else
  echo "○ 保留用户副本：可能与 /system 副本重复，重启后请自行核对"
fi
echo ""
echo "⚠ CONVERT=ISSUED_NOT_VERIFIED —— 只完成写入层回读，PackageManager 需重启才会重扫 /system。"
echo "   现在不做「已变成系统应用」断言。请重启或执行 sysapp.soft_reboot，再跑 sysapp.verify。"
echo "   若应用消失或开不了机：sysapp.rollback 从 ${D}bak 装回，或 recovery 里恢复。"
echo "   提示：本机若无 BL 解锁，物理写入的后果不能用 fastboot 补救，务必留好备份。"""".trimIndent()

    private fun body_bind(): String = """
set -u
[ -f "${D}t" ] || { echo "✗ 目标文件不存在。bind 只能覆盖已存在的系统 APK，不能凭空新增路径"; exit 2; }
case "${D}t" in /system/*|/system_ext/*|/product/*) ;; *) echo "✗ 目标不在系统分区，拒绝"; exit 2;; esac
pp=${D}(pm path "${D}p" 2>/dev/null | head -1 | cut -d: -f2-)
[ -z "${D}pp" ] && { echo "✗ 找不到 ${D}p 的 APK"; exit 2; }
stage=/data/local/tmp/ht_sysapp_bind
mkdir -p "${D}stage" || { echo "✗ 暂存目录建不了"; exit 2; }
cp "${D}pp" "${D}stage/replace.apk" 2>&1 || { echo "✗ 暂存复制失败"; exit 2; }
chmod 0644 "${D}stage/replace.apk"
bakdir=/sdcard/Download/HyperToolbox/sysapp-backups
mkdir -p "${D}bakdir"; cp "${D}t" "${D}bakdir/bind_orig_${D}(date +%s).apk" 2>/dev/null || echo "⚠ 原文件备份失败，继续执行但请留意"
mount -o bind "${D}stage/replace.apk" "${D}t" 2>&1 || { echo "✗ bind 失败，停止"; exit 2; }
cmp -s "${D}t" "${D}stage/replace.apk" && echo "✓ 已覆盖（bind mount，重启自动失效，不动物理块）" || { echo "✗ 回读不一致，请手动 umount ${D}t"; exit 3; }
echo "撤销：umount ${D}t  （或重启）"
echo "BIND=TEMPORARY"""".trimIndent()

    private fun body_verify(): String = """
echo "=== 回读校验（重启 / am restart 之后再跑）==="
pp=${D}(pm path "${D}p" 2>/dev/null | head -1 | cut -d: -f2-)
if [ -z "${D}pp" ]; then echo "✗ pm path 无输出：包当前不可见。若刚 convert 完请先重启；仍不可见请跑 sysapp.rollback"; exit 2; fi
echo "pm path = ${D}pp"
case "${D}pp" in
  /system/*|/system_ext/*|/product/*|/vendor/*|/apex/*)
    echo "✓ 已是系统分区应用"
    dumpsys package "${D}p" 2>/dev/null | grep -E 'flags=|privateFlags=|pkgFlags=' | head -8
    echo "VERIFY=SYSTEM_APP" ;;
  *)
    echo "✗ 仍是用户应用（/data/app）。转换未生效，别把『命令返回 0』当成功。"
    echo "   可能原因：remount 被拦、PackageManager 未重扫、卸载用户副本后又装回了 data。"
    echo "VERIFY=STILL_USER_APP"; exit 2 ;;
esac""".trimIndent()

    private fun body_rollback(): String = """
set -u
name=${D}(printf '%s' "${D}p" | tr '.' '_')
bak=${D}(ls -t /sdcard/Download/HyperToolbox/sysapp-backups/${D}{name}_*.apk 2>/dev/null | head -1)
[ -z "${D}bak" ] && { echo "✗ 找不到 ${D}name 的备份 APK，无法自动回滚"; exit 2; }
echo "○ 备份：${D}bak"
for d in /system/priv-app/${D}name /system/app/${D}name; do
  if [ -f "${D}d/.ht_sysapp_marker" ]; then
    echo "○ 删除本次创建的目录：${D}d"
    rm -rf "${D}d" 2>&1 || echo "⚠ 删除失败（/system 可能已回 ro），请重启后手动处理"
  fi
done
echo "○ 重新安装用户副本"
pm install -r -t "${D}bak" 2>&1 || { echo "✗ 安装失败，请用文件管理器手动安装 ${D}bak"; exit 2; }
pp=${D}(pm path "${D}p" 2>/dev/null | head -1 | cut -d: -f2-)
echo "pm path = ${D}pp"
[ -n "${D}pp" ] && echo "✓ 回滚完成（ROLLBACK=REINSTALLED）" || { echo "✗ 安装后仍查不到，ROLLBACK=UNVERIFIED"; exit 2; }""".trimIndent()

    private fun body_privperm(): String = """
echo "=== 现有 privapp-permissions 白名单（只读）==="
for f in /system/etc/permissions/privapp-permissions* /vendor/etc/permissions/privapp-permissions* /product/etc/permissions/privapp-permissions*; do
  [ -f "${D}f" ] || continue
  echo "--- ${D}f ---"; head -40 "${D}f"
done
echo "=== 格式参考（本工具不自动写）==="
echo "<permissions><privapp-permissions package=${D}p>"
echo "  <permission name=android.permission.示例特权/>"
echo "</privapp-permissions></permissions>"
echo "⚠ 写错会导致系统拒授权甚至无法开机；需要哪条特权请用 dumpsys package ${D}p 看 declared permissions 后自行判断。"
echo "⚠ 即使白名单放行，signature 级权限仍要求平台签名，priv-app 拿不到。"""".trimIndent()

    private fun body_sysapp_faq(): String = """
cat <<'HTEOF'
=== 把应用设为系统应用：能做什么、做不到什么 ===
• 常见目标目录：/system/app（普通系统应用）与 /system/priv-app（特权系统应用）。
  Android 8.1+ 对 priv-app 增加 privapp-permissions 白名单：声明了 privileged 权限
  却没在 XML 里放行，系统可能拒授权甚至无法开机。
• Android 10+ 动态分区 + AVB：/system 只读且带校验，remount rw 写物理块可能破校验。
  本机（vivo y300i / OriginOS 5）无 BL 解锁，改错只能 recovery / 线刷，请先备份。
  sysapp.bind 用 bind mount 覆盖已存在文件，不动物理块、重启自动失效，风险低一档。
• 必须处理 /data/app 里的用户副本：同一个包两处存在会冲突，convert 默认
  pm uninstall -k --user 0 保数据卸载，再用 /system 副本顶上。这一步做完到
  PackageManager 重扫前，应用会暂时消失。
• 【关键】priv-app ≠ 平台签名。CAPTURE_SECURE_OUTPUT / CAPTURE_VIDEO_OUTPUT 这类
  signature 权限要求签名与平台证书一致；单纯塞进 priv-app 或写白名单都拿不到。
• 本组所有可写能力都只报「已下发」；是否真变成系统应用一律以重启后的
  sysapp.verify 回读为准，绝不把命令返回 0 当成功。
HTEOF""".trimIndent()

    fun envScript(): String = body_env()

    fun listScript(): String = body_list()

    fun flagsScript(pkg: String): String =
        "p=" + q(safePkg(pkg)) + "\n" + body_flags()

    fun planScript(pkg: String, priv: Boolean): String =
        "p=" + q(safePkg(pkg)) + "\n" +
        "target=" + q(targetDir(pkg, priv)) + "\n" + body_plan()

    fun convertScript(pkg: String, priv: Boolean, uninstallUser: Boolean): String =
        "p=" + q(safePkg(pkg)) + "\n" +
        "target=" + q(targetDir(pkg, priv)) + "\n" +
        "uninst=" + (if (uninstallUser) "1" else "0") + "\n" + body_convert()

    fun bindScript(pkg: String, target: String): String =
        "p=" + q(safePkg(pkg)) + "\n" +
        "t=" + safePath(target) + "\n" + body_bind()

    fun verifyScript(pkg: String): String =
        "p=" + q(safePkg(pkg)) + "\n" + body_verify()

    fun rollbackScript(pkg: String): String =
        "p=" + q(safePkg(pkg)) + "\n" + body_rollback()

    fun privPermScript(pkg: String): String =
        "p=" + q(safePkg(pkg)) + "\n" + body_privperm()

    fun sysappFaqScript(): String = body_sysapp_faq()

}
