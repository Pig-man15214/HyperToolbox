package com.hyper.toolbox.core

import android.app.AppOpsManager
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v32 新增：WiFi 已保存密码、使用情况、耗电排行、APK 信息与签名、
 * 快捷方式 / 小组件、崩溃日志，以及给「组件启动器」用的 Activity 清单。
 *
 * 原则照旧：拿不到的权限如实报，命令失败用 exit 2 让 Engine 自动升级，
 * 不编造厂商私有键，不把「返回 0 但没数据」伪装成成功。
 */
object AppExtras {

    /** Kotlin 字符串里的字面 $，用来拼 shell 的 $(...) / $var */
    private val D = "${'$'}"
    /** 命令参数位置：单引号包住，防注入 */
    private fun esc(s: String) = q(s)
    /** grep / awk / sed 表达式内部：只能用裸字符，不能带引号，先过滤掉引号与元字符 */
    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9_.:-]"), "_")

    // ================================================================ 1. WiFi 密码

    /**
     * AOSP 把已保存网络放在 WifiConfigStore.xml：
     *   Android 11+  /data/misc/apexdata/com.android.wifi/WifiConfigStore.xml
     *   Android 10-  /data/misc/wifi/WifiConfigStore.xml
     * 目录 0700 / 文件 0600，shell(2000) 读不到，需 root（或 UID 1000 且 SELinux 放行）。
     * 所以能力链是 SHELL = Shizuku → Root：读不到就 exit 2 自动升级。
     */
    fun wifiPasswordsScript(): String = buildString {
        appendLine("echo '=== 已保存 WiFi 密码（读系统 WifiConfigStore 配置文件）==='")
        appendLine("echo 'A11+: /data/misc/apexdata/com.android.wifi/WifiConfigStore.xml'")
        appendLine("echo 'A10-: /data/misc/wifi/WifiConfigStore.xml'")
        appendLine("echo '当前身份 uid=${D}(id -u)'")
        appendLine("echo")
        appendLine("files='/data/misc/apexdata/com.android.wifi/WifiConfigStore.xml /data/misc/wifi/WifiConfigStore.xml /data/misc/wifi/WifiConfigStore.xml.bak /data/misc/wifi/WifiConfigStoreSoftAp.xml'")
        appendLine("found=0")
        appendLine("for f in ${D}files; do")
        appendLine("  if [ -r \"${D}f\" ]; then")
        appendLine("    echo \"--- ${D}f ---\"")
        appendLine("    grep -iE 'name=\"(ConfigKey|SSID|PreSharedKey|WEPKeys|WEPKey|SharedKey|WapiPsk|WapiAs|Passpoint|Enterprise|SaE|OWE)\"|Passpoint|PreSharedKey' \"${D}f\" 2>/dev/null | head -160")
        appendLine("    echo \"(文件字节数: ${D}(stat -c %s \"${D}f\" 2>/dev/null))\"")
        appendLine("    found=1")
        appendLine("  fi")
        appendLine("done")
        appendLine("echo '--- WifiConfigStore 加密存储检测 ---'")
        appendLine("for f in ${D}files; do [ -f \"${D}f\" ] && echo \"存在: ${D}f 大小 ${D}(stat -c %s \"${D}f\" 2>/dev/null)\"; done")
        appendLine("grep -rl 'EncryptedData\\|encrypted' /data/misc/apexdata/com.android.wifi/ /data/misc/wifi/ 2>/dev/null | head -5")
        appendLine("echo '--- dumpsys wifi 里的配置摘要（通常不含明文密码，仅核对 SSID）---'")
        appendLine("dumpsys wifi 2>/dev/null | grep -iE 'WifiConfiguration|SSID:|ConfigKey|networkId' | head -40")
        appendLine("if [ \"${D}found\" = '0' ]; then")
        appendLine("  echo '✗ 当前身份读不到配置文件（/data/misc 是 0700，shell 进不去）'")
        appendLine("  echo '若你现在是 Shizuku(2000)，Engine 会自动升级到 Root 重试。'")
        appendLine("  echo '没有 root 的退路：WiFi 设置 → 已连接网络 → 分享 → 二维码，扫码文本里带密码。'")
        appendLine("  exit 2")
        appendLine("fi")
        appendLine("echo '⚠ 密码属敏感信息，复制出去前想清楚贴到哪。'")
        appendLine("echo '提示：企业 WPA2-EAP / WPA3-SAE 的凭据可能存为证书或加密 blob，上面不一定有明文。'")
    }.trimEnd()

    // ================================================================ 2. 使用情况

    /** SDK：UsageStatsManager 读最近 N 天前台时长，需要用户授予「使用情况访问」 */
    fun usageText(ctx: Context, days: Int): String {
        val pm = ctx.packageManager
        return try {
            val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val granted = if (Build.VERSION.SDK_INT >= 29) {
                ops.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
            }
            if (granted != AppOpsManager.MODE_ALLOWED) {
                return "✗ 未授予「使用情况访问」（PACKAGE_USAGE_STATS / AppOps GET_USAGE_STATS）。\n" +
                    "去「能力库 → 搜索 使用情况访问」打开系统授权页，或跑下面的 shell 版（不需要授权）。\n" +
                    "这是用户授权项，adb / root 都不能替你点开，别绕。"
            }
            val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val end = System.currentTimeMillis()
            val begin = end - days.coerceIn(1, 30) * 86_400_000L
            val raw: List<UsageStats> = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, begin, end)
                .orEmpty()
            if (raw.isEmpty()) return "查询返回空：这段时间内没有记录，或 ROM 关闭了 UsageStats。"

            // 同一包名会有多个按天分桶，聚合前台时长、取最近一次使用
            val agg = LinkedHashMap<String, Pair<Long, Long>>()
            for (u in raw) {
                val cur = agg[u.packageName]
                val fg = u.totalTimeInForeground
                val last = u.lastTimeUsed
                agg[u.packageName] = Pair(
                    (cur?.first ?: 0L) + fg,
                    maxOf(cur?.second ?: 0L, last)
                )
            }
            val ranked = agg.entries
                .filter { it.value.first > 0 }
                .sortedByDescending { it.value.first }
                .take(60)
            val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
            buildString {
                appendLine("=== 应用使用情况（最近 $days 天，按前台时长排行）===")
                appendLine("统计区间：${fmt.format(Date(begin))} ~ ${fmt.format(Date(end))}")
                appendLine("共 ${agg.size} 个应用有记录，下面显示前 ${ranked.size} 个")
                appendLine()
                ranked.forEachIndexed { i, e ->
                    val label = runCatching {
                        pm.getApplicationLabel(pm.getApplicationInfo(e.key, 0)).toString()
                    }.getOrDefault("(已卸载 / 系统)")
                    appendLine(
                        "%2d. %s".format(i + 1, fmtDuration(e.value.first)) +
                            "  ${label}\n    ${e.key}  最近使用 ${fmt.format(Date(e.value.second))}"
                    )
                }
                appendLine()
                appendLine("说明：totalTimeInForeground 是系统记账值，Android 12+ 分桶口径可能偏小；")
                appendLine("「多窗口 / 画中画 / 常驻服务」不一定计入。要事件级明细用 shell 版。")
            }.trimEnd()
        } catch (t: Throwable) {
            "✗ 读取失败：${t::class.java.name}: ${t.message}\n${t.stackTraceToString().take(1500)}"
        }
    }

    private fun fmtDuration(ms: Long): String {
        val total = ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return when {
            h > 0 -> "${h}时${m}分"
            m > 0 -> "${m}分${s}秒"
            else -> "${s}秒"
        }
    }

    /** shell 版：dumpsys usagestats 不需要「使用情况访问」授权 */
    fun usageShellScript(): String = buildString {
        appendLine("echo '=== 使用情况（dumpsys usagestats，shell 可读、无需用户授权）==='")
        appendLine("echo '--- 按应用聚合的 UsageStats 字段 ---'")
        appendLine("dumpsys usagestats 2>&1 | grep -iE 'package=|totalTimeInForeground|lastTimeUsed|lastTimeVisible|firstTimeStamp|UsageStats|timeRange' | head -160")
        appendLine("echo '--- 最近事件日志（启动 / 切后台 / 屏幕）---'")
        appendLine("dumpsys usagestats 2>&1 | grep -iE 'MOVE_TO_FOREGROUND|MOVE_TO_BACKGROUND|ACTIVITY_RESUMED|ACTIVITY_PAUSED|SCREEN_INTERACTIVE|time=' | tail -80")
        appendLine("echo '--- 原始前 100 行（ROM 改格式时用它核对）---'")
        appendLine("dumpsys usagestats 2>&1 | head -100")
    }.trimEnd()

    fun usageEventsScript(): String = buildString {
        appendLine("echo '=== 最近使用事件（dumpsys usagestats 事件段）==='")
        appendLine("dumpsys usagestats 2>&1 | sed -n '/Event Log/,${D}p' | head -160")
        appendLine("echo '--- 备选：--checkin 机器可读格式 ---'")
        appendLine("dumpsys usagestats --checkin 2>&1 | head -60")
        appendLine("echo '提示：不同 Android 版本 dump 格式差异很大，解析不出来就看原始输出。'")
    }.trimEnd()

    // ================================================================ 3. 耗电排行

    /** 输出带 marker 的三段，交给 formatBatteryRank 把 UID 翻成包名 */
    fun batteryRankScript(): String = buildString {
        appendLine("echo '=== 应用耗电排行（dumpsys batterystats）==='")
        appendLine("echo '注意：统计自上次充满 / 上次 --reset 起累计，刚拔线时数值可能很小。'")
        appendLine("echo")
        appendLine("echo '===RANK==='")
        appendLine("dumpsys batterystats 2>&1 | grep -iE 'Estimated power use|Capacity:|Computed drain|actual drain|^ *Uid |^ *Screen:|^ *Idle:|^ *Cell:|^ *Wifi:|^ *Bluetooth:|^ *Phone:' | head -200")
        appendLine("echo '===UIDMAP==='")
        appendLine("cmd package list packages -U 2>&1 | head -600")
        appendLine("echo '===RAW==='")
        appendLine("dumpsys batterystats 2>&1 | sed -n '/Estimated power use/,/^${D}/p' | head -120")
        appendLine("echo '===END==='")
    }.trimEnd()

    /** 把 `Uid u0a123: 45.2` 里的 appId 换算成 uid，再从 UIDMAP 找包名 */
    fun formatBatteryRank(raw: String): String {
        val rankBlock = raw.substringAfter("===RANK===").substringBefore("===UIDMAP===")
        val mapBlock = raw.substringAfter("===UIDMAP===").substringBefore("===RAW===")
        val rawBlock = raw.substringAfter("===RAW===").substringBefore("===END===")

        val uidToPkg = HashMap<String, String>()
        mapBlock.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") && it.contains("uid:") }
            .forEach { line ->
                val p = line.substringAfter("package:").substringBefore(" ").trim()
                val u = line.substringAfter("uid:").substringBefore(" ").trim()
                if (p.isNotBlank() && u.all { it.isDigit() }) uidToPkg[u] = p
            }

        data class Row(val name: String, val pkg: String?, val mah: Double, val line: String)
        val rows = mutableListOf<Row>()
        for (line in rankBlock.lineSequence()) {
            val t = line.trim()
            if (!t.startsWith("Uid ")) continue
            // 形如: Uid u0a123: 45.2 ( cpu=...)   或  Uid 10123: 45.2
            val head = t.removePrefix("Uid ").substringBefore(":").trim()
            val rest = t.substringAfter(":").trim()
            val mah = Regex("^[0-9.+-]+").find(rest)?.value?.toDoubleOrNull() ?: continue
            val uid = when {
                head.all { it.isDigit() } -> head
                head.matches(Regex("u0a[0-9]+")) -> (10000 + head.removePrefix("u0a").toInt()).toString()
                head.matches(Regex("u[0-9]+a[0-9]+")) -> {
                    val user = head.substringAfter("u").substringBefore("a").toIntOrNull() ?: 0
                    val app = head.substringAfter("a").toIntOrNull() ?: 0
                    (user * 100000 + 10000 + app).toString()
                }
                else -> head
            }
            rows += Row(head, uidToPkg[uid], mah, t)
        }
        val sorted = rows.sortedByDescending { it.mah }

        return buildString {
            appendLine("=== 应用耗电排行（已把 UID 翻成包名）===")
            if (sorted.isEmpty()) {
                appendLine("没解析到 Uid 行：可能统计尚未累计，或 ROM 改了 batterystats 打印格式。")
                appendLine("下面保留原始输出供核对。")
            } else {
                appendLine("共 ${sorted.size} 个 UID 有耗电记录，按 mAh 降序：")
                appendLine()
                sorted.forEachIndexed { i, r ->
                    appendLine("%2d. %8.2f mAh  %s".format(i + 1, r.mah, r.pkg ?: r.name))
                    if (r.pkg == null) appendLine("      （UID ${r.name} 没在 package list -U 里找到，可能是系统 UID 或已卸载）")
                    else appendLine("      ${r.line}")
                }
                appendLine()
            }
            appendLine("--- 设备级汇总 / 原始段 ---")
            appendLine(rankBlock.lineSequence().filter { !it.trim().startsWith("Uid ") }
                .joinToString("\n").take(1500))
            if (rawBlock.isNotBlank()) {
                appendLine()
                appendLine("--- Estimated power use 原始段 ---")
                appendLine(rawBlock.trim().take(2000))
            }
            appendLine()
            appendLine("说明：这是 BatteryStats 的估算值（基于 CPU/唤醒/网络时长模型），不是硬件实测电流；")
            appendLine("系统「电池」页用的也是这套数据。想清零重新累计，跑「重置耗电统计」。")
        }.trimEnd()
    }

    // ================================================================ 4. APK 信息 / 签名

    fun apkInfoScript(pkg: String): String {
        val p = esc(pkg)
        val raw = safe(pkg)
        return buildString {
            appendLine("echo '=== APK 信息：$p ==='")
            appendLine("echo '--- APK 路径 ---'")
            appendLine("pm path $p 2>&1")
            appendLine("echo '--- 版本 / 安装时间 / SDK / 签名段 ---'")
            appendLine("dumpsys package $p 2>&1 | grep -iE 'versionName|versionCode|firstInstallTime|lastUpdateTime|targetSdk|minSdk|compileSdk|codePath|dataDir|Signatures:|signingInfo|apkSigningCertificate|PackageSignatures|flags=|pkgFlags|userId=|appId=|isSystem|Hidden|installerPackageName' | head -80")
            appendLine("echo '--- 声明的组件数量 ---'")
            appendLine("dumpsys package $p 2>&1 | grep -cE '^[0-9a-f]{8} $raw/' ")
            appendLine("echo '--- APK 文件属性（shell 通常可读 /data/app）---'")
            appendLine("f=${D}(pm path $p 2>/dev/null | head -n 1 | cut -d: -f2)")
            appendLine("if [ -n \"${D}f\" ] && [ -r \"${D}f\" ]; then")
            appendLine("  echo \"路径: ${D}f\"")
            appendLine("  echo \"大小: ${D}(stat -c %s \"${D}f\" 2>/dev/null) 字节\"")
            appendLine("  echo \"mtime: ${D}(stat -c %y \"${D}f\" 2>/dev/null)\"")
            appendLine("  echo \"SHA256: ${D}(sha256sum \"${D}f\" 2>/dev/null | cut -d' ' -f1)\"")
            appendLine("  echo \"MD5:    ${D}(md5sum \"${D}f\" 2>/dev/null | cut -d' ' -f1)\"")
            appendLine("else")
            appendLine("  echo 'APK 文件读不到（该 ROM 限制了 /data/app，用 Root 重试或看下面签名证书）'")
            appendLine("fi")
            appendLine("echo '--- 安装来源 / 权限数量 ---'")
            appendLine("dumpsys package $p 2>&1 | grep -iE 'installerPackageName|requested permissions:|runtime permissions:|granted=' | head -60")
            appendLine("echo '提示：签名「证书指纹」请点「APK 签名证书指纹（SDK）」，那个用公开 API 算，最准。'")
        }.trimEnd()
    }

    /** SDK：GET_SIGNING_CERTIFICATES 算 MD5 / SHA-1 / SHA-256 与证书主体、有效期 */
    fun certText(ctx: Context, pkg: String): String = try {
        val pi = ctx.packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        val si = pi.signingInfo
        if (si == null) {
            "✗ 该 ROM 没返回 signingInfo（应该不会，minSdk 29 起都支持）。\n可用 shell 版看 dumpsys 的签名段。"
        } else {
            val signers = si.apkContentsSigners
            val history: Array<android.content.pm.Signature> = runCatching {
                si.signingCertificateHistory
            }.getOrDefault(emptyArray())
            buildString {
                appendLine("=== APK 签名证书：$pkg ===")
                appendLine("versionName=${pi.versionName}  versionCode=${if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else -1}")
                appendLine("当前签名者数量=${signers.size}  多签名=${si.hasMultipleSigners()}  证书轮换历史=${history.size}")
                appendLine()
                signers.forEachIndexed { i, s ->
                    appendLine("--- 签名者 #${i + 1} ---")
                    appendLine(describeCert(s))
                }
                if (history.isNotEmpty()) {
                    appendLine("--- 签名证书轮换历史（旧证书）---")
                    history.forEachIndexed { i, s -> appendLine("旧 #${i + 1}: " + describeCert(s).lineSequence().first()) }
                }
                appendLine()
                appendLine("说明：SHA-256 就是 apksigner / 应用详情页里比对用的指纹；")
                appendLine("两个 APK 指纹一致 = 同签名，可直接覆盖安装。debug 包通常是「CN=Android Debug,O=Android,C=US」。")
            }.trimEnd()
        }
    } catch (t: Throwable) {
        "✗ 读取失败：${t::class.java.name}: ${t.message}\n${t.stackTraceToString().take(1200)}"
    }

    private fun describeCert(sig: android.content.pm.Signature): String {
        val bytes = sig.toByteArray()
        val md = { alg: String ->
            MessageDigest.getInstance(alg).digest(bytes)
                .joinToString(":") { "%02X".format(it) }
        }
        return buildString {
            appendLine("MD5:      ${md("MD5")}")
            appendLine("SHA-1:    ${md("SHA-1")}")
            appendLine("SHA-256:  ${md("SHA-256")}")
            try {
                val cf = CertificateFactory.getInstance("X.509")
                val c = cf.generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate
                appendLine("Subject:  ${c.subjectX500Principal.name}")
                appendLine("Issuer:   ${c.issuerX500Principal.name}")
                appendLine("Serial:   ${c.serialNumber.toString(16).uppercase()}")
                appendLine("有效期:   ${c.notBefore} ~ ${c.notAfter}")
                appendLine("算法:     ${c.sigAlgName} / ${c.publicKey.algorithm}")
            } catch (t: Throwable) {
                appendLine("X509 解析失败：${t.message}")
            }
        }.trimEnd()
    }

    // ================================================================ 5. 快捷方式 / 小组件

    fun shortcutsScript(pkg: String): String {
        val raw = safe(pkg)
        return buildString {
            appendLine("echo '=== 应用的快捷方式（dumpsys shortcut）==='")
            appendLine("echo \"包名：$raw\"")
            appendLine("echo '--- 该包注册的 shortcuts（静态 / 动态 / 固定到桌面）---'")
            appendLine("dumpsys shortcut 2>&1 | awk -v p='$raw' '/Package: /{on=index(${D}0,p)>0} on' | head -140")
            appendLine("echo '--- 如果上面为空，看全部 shortcut 概览 ---'")
            appendLine("dumpsys shortcut 2>&1 | grep -iE 'Package:|ShortcutInfo|id=|flags=|pinned|dynamic|manifest|shortLabel|intent=' | head -120")
            appendLine("echo '--- 桌面已固定快捷方式（部分 ROM 走 launcher DB，shell 读不到时会空）---'")
            appendLine("dumpsys shortcut 2>&1 | grep -iE 'pinned|PinItemRequest|launcher' | head -40")
            appendLine("echo '说明：ShortcutManager 只允许应用读自己的 pinned shortcuts；这里走 shell dumpsys，能看全部。'")
        }.trimEnd()
    }

    fun widgetsScript(pkg: String): String {
        val raw = safe(pkg)
        return buildString {
            appendLine("echo '=== 应用的小组件（dumpsys appwidget）==='")
            appendLine("echo \"包名：$raw\"")
            appendLine("echo '--- 已放置的 widget / provider / host ---'")
            appendLine("dumpsys appwidget 2>&1 | grep -iE '$raw|AppWidgetProviderInfo|provider=|widgetId|hostId|packageName|configure=|label=' | head -160")
            appendLine("echo '--- 全部 provider 概览（找该包声明了哪些 widget）---'")
            appendLine("dumpsys appwidget 2>&1 | sed -n '/Providers:/,/Hosts:/p' | head -160")
            appendLine("echo '说明：这里列的是「系统里注册/已放置」的组件；Manifest 里声明但从未被加载的 provider 可能不出现。'")
        }.trimEnd()
    }

    fun shortcutWidgetScript(pkg: String): String = buildString {
        appendLine("echo '=== 快捷方式 + 小组件（一键看两样）==='")
        appendLine("echo \"包名：${safe(pkg)}\"")
        appendLine("echo")
        appendLine(shortcutsScript(pkg))
        appendLine("echo")
        appendLine(widgetsScript(pkg))
    }.trimEnd()

    // ================================================================ 6. 崩溃 / 日志

    fun crashLogScript(pkg: String, save: Boolean = false): String {
        val raw = safe(pkg)
        val fileName = raw.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val body = buildString {
            appendLine("echo '=== 崩溃 / ANR 日志抓取：$raw ==='")
            appendLine("echo '--- logcat crash 缓冲区 ---'")
            appendLine("logcat -d -b crash -t 400 2>&1 | grep -iE '$raw|FATAL|AndroidRuntime|Process:|Caused by|ANR|Force finishing' | head -120")
            appendLine("echo '--- DropBox 里的 Java 崩溃 / native 崩溃（按包过滤）---'")
            appendLine("dumpsys dropbox --print data_app_crash 2>&1 | grep -B3 -A45 '$raw' | head -200")
            appendLine("echo '--- DropBox ANR ---'")
            appendLine("dumpsys dropbox --print data_app_anr 2>&1 | grep -B3 -A30 '$raw' | head -120")
            appendLine("echo '--- 最近全量 logcat 里与该包相关的行 ---'")
            appendLine("logcat -d -t 1200 2>&1 | grep -iE '$raw|FATAL EXCEPTION|ANR in |Force finishing activity|ActivityManager: Crash' | tail -100")
            appendLine("echo '--- /data/anr 目录（root 才可读，仅列文件名）---'")
            appendLine("ls -l /data/anr 2>&1 | head -20")
            appendLine("echo '提示：logcat -b crash 只保留最近的崩溃环形缓冲；重启后清空。'")
            appendLine("echo '      想长期留存就跑「导出崩溃日志到 Download」，或装了 root 后看 /data/anr/。'")
        }.trimEnd()
        if (!save) return body
        return buildString {
            appendLine("mkdir -p /sdcard/Download")
            appendLine("out=/sdcard/Download/crash_${fileName}_${D}(date +%Y%m%d_%H%M%S).log")
            appendLine("{")
            body.lineSequence().forEach { appendLine(it) }
            appendLine("} 2>&1 | tee \"${D}out\"")
            appendLine("echo \"✓ 已保存到 ${D}out\"")
        }.trimEnd()
    }

    fun crashAllScript(): String = buildString {
        appendLine("echo '=== 全局崩溃 / ANR 总览 ==='")
        appendLine("echo '--- logcat crash 缓冲区 ---'")
        appendLine("logcat -d -b crash -t 300 2>&1 | tail -160")
        appendLine("echo '--- DropBox 最近条目 ---'")
        appendLine("dumpsys dropbox 2>&1 | head -60")
        appendLine("echo '--- data_app_crash 最近一段 ---'")
        appendLine("dumpsys dropbox --print data_app_crash 2>&1 | tail -120")
        appendLine("echo '--- 系统 ANR 记录 ---'")
        appendLine("dumpsys activity processes 2>&1 | grep -iE 'ANR|crash|not responding|lastPss' | head -40")
    }.trimEnd()

    fun anrScript(): String = buildString {
        appendLine("echo '=== ANR 抓取 ==='")
        appendLine("echo '--- DropBox ANR 标签 ---'")
        appendLine("dumpsys dropbox --print data_app_anr 2>&1 | tail -160")
        appendLine("dumpsys dropbox --print system_app_anr 2>&1 | tail -80")
        appendLine("echo '--- /data/anr 文件列表 ---'")
        appendLine("ls -lt /data/anr 2>&1 | head -30")
        appendLine("echo '--- traces.txt 末尾（root 才可读）---'")
        appendLine("for f in /data/anr/*; do [ -r \"${D}f\" ] && { echo \"### ${D}f\"; tail -80 \"${D}f\"; }; done 2>/dev/null | head -200")
        appendLine("echo '提示：Android 10+ 每次 ANR 生成独立文件（anr_yyyy-mm-dd...），shell 通常读不到。'")
    }.trimEnd()
}
