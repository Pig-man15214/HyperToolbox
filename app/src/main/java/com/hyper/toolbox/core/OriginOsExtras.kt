package com.hyper.toolbox.core

import com.hyper.toolbox.HyperApplication

/**
 * v23：两件事都来自用户给的实锤截图，不再靠猜。
 *
 * ① 幻·实验室「原生设置」执行结果写着
 *      Starting: Intent { cmp=com.android.settings/com.vivo.settings.VivoSubSettings }
 *    之后出现的是 AOSP 原生设置首页（网络和互联网 / 已连接的设备 / 提示音和振动…）。
 *    而 `ACTION_SETTINGS` 在 OriginOS 5 上被 vivo 劫持到 VivoSettings 定制首页。
 *    所以要显式 `am start -n`，并做多级回退。
 *
 * ② 爱玩机工具箱「应用暗码查寻」能列出 56 个暗码（COTA 5656/5858、
 *    VivoSecretCodeReceiver 2288/2828136/34834/46739…）。原理是扫描所有注册了
 *    `android.provider.Telephony.SECRET_CODE` + `android_secret_code://<host>` 的 receiver，
 *    host 就是暗码。`dumpsys package r` 会把 Receiver Resolver Table 打出来。
 */
object OriginOsExtras {

    private val D = "${'$'}"

    /** 幻·实验室实锤的组件：vivo 放在 com.android.settings 包里、能显示 AOSP 原生首页的入口 */
    const val VIVO_AOSP_COMPONENT = "com.android.settings/com.vivo.settings.VivoSubSettings"

    private val AOSP_COMPONENTS = listOf(
        VIVO_AOSP_COMPONENT,
        "com.android.settings/com.android.settings.homepage.SettingsHomepageActivity",
        "com.android.settings/com.android.settings.Settings",
        "com.android.settings/.Settings"
    )

    /**
     * 逐级显式启动，命中即停。
     * `am start` 在 Activity 不存在 / 未导出时**退出码仍可能为 0**，所以必须看输出文本，
     * 不能靠 `&&`。
     */
    fun openAospScript(explicit: String? = null): String {
        val list = if (explicit.isNullOrBlank()) AOSP_COMPONENTS
        else listOf(explicit.trim()) + AOSP_COMPONENTS.filter { it != explicit.trim() }
        val quoted = list.joinToString(" ") { q(it) }
        return listOf(
            "echo '=== 打开 AOSP 原生设置（显式组件，绕过厂商 ACTION_SETTINGS 劫持）==='",
            "echo '幻·实验室实锤组件：$VIVO_AOSP_COMPONENT'",
            "echo",
            "try_one() {",
            "  c=${D}1",
            "  o=${D}(am start -n ${D}c 2>&1)",
            "  echo \"--- 尝试 ${D}c ---\"",
            "  echo \"${D}o\"",
            "  if echo \"${D}o\" | grep -qiE 'Error|does not exist|Permission Denial|Unable|not found|No Activity'; then",
            "    echo '  ✗ 该组件不可用，试下一个'",
            "    return 1",
            "  fi",
            "  echo \"✓ 命中：${D}c\"",
            "  echo '现在看到的应是 AOSP 原生分类（网络和互联网 / 已连接的设备 / 提示音和振动…）'",
            "  return 0",
            "}",
            "for c in $quoted; do",
            "  if try_one ${D}c; then echo '=== 完成 ==='; exit 0; fi",
            "done",
            "echo '=== 所有显式组件都失败，回退 ACTION_SETTINGS（会落到厂商定制设置首页）==='",
            "am start -a android.settings.SETTINGS 2>&1",
            "echo '若这台 ROM 彻底移除了原生 Activity，请跑「探测本机原生设置组件」看还有哪些入口。'"
        ).joinToString("\n")
    }

    /** 显式组件 + 任意 action，跳 AOSP 原生子页而不被 vivo 接管 */
    fun aospPageScript(action: String, component: String): String = listOf(
        "echo '=== 用显式组件跳 AOSP 原生子页 ==='",
        "echo \"component=$component\"",
        "echo \"action=$action\"",
        "am start -n ${q(component)} -a ${q(action)} 2>&1",
        "echo '--- 若报 Permission Denial，改试不带 -n 的隐式 action ---'",
        "am start -a ${q(action)} 2>&1"
    ).joinToString("\n")

    /** 列出 com.android.settings 里所有可能的首页组件，供用户自己挑 */
    fun probeScript(): String = listOf(
        "echo '=== com.android.settings 的 Activity（含被隐藏的原生入口）==='",
        "dumpsys package com.android.settings 2>&1 | " +
            "sed -n '/Activity Resolver Table/,/Receiver Resolver Table/p' | " +
            "grep -oE '[A-Za-z0-9_.]+/[A-Za-z0-9_.${D}]+' | sort -u | " +
            "grep -iE 'Settings|SubSettings|Homepage|Vivo' | head -120",
        "echo",
        "echo '=== 重点找这几个 ==='",
        "dumpsys package com.android.settings 2>&1 | " +
            "grep -iE 'VivoSubSettings|SettingsHomepageActivity|/\\.Settings|VivoSettings' | head -60",
        "echo",
        "echo '=== 对照：ACTION_SETTINGS 当前解析到谁 ==='",
        "cmd package resolve-activity --brief -a android.settings.SETTINGS 2>&1 | head -10",
        "echo '（这行通常就是被厂商劫持后的定制首页）'"
    ).joinToString("\n")

    // ---------------------------------------------------------------- 拨号暗码

    /** 扫描命令：优先 dumpsys package r（只 dump receivers，小得多），失败再全量 */
    fun scanScript(): String = listOf(
        "echo '=== 扫描 SECRET_CODE 接收器 ==='",
        "OUT=${D}(dumpsys package r 2>/dev/null)",
        "if [ -z \"${D}OUT\" ]; then echo '(dumpsys package r 无输出，改用全量 dumpsys package)'; OUT=${D}(dumpsys package 2>/dev/null); fi",
        "echo \"${D}OUT\" | grep -i -B 14 -A 10 'android_secret_code' | head -1600",
        "echo '=== 原始片段结束（下方为结构化解析）==='"
    ).joinToString("\n")

    fun rawScript(): String = listOf(
        "echo '=== Receiver Resolver Table 原始片段 ==='",
        "OUT=${D}(dumpsys package r 2>/dev/null)",
        "if [ -z \"${D}OUT\" ]; then OUT=${D}(dumpsys package 2>/dev/null); fi",
        "echo \"${D}OUT\" | grep -i -B 20 -A 14 'android_secret_code' | head -2000"
    ).joinToString("\n")

    /** 查某个包注册了哪些暗码 */
    fun packageScript(pkg: String): String = listOf(
        "echo '=== $pkg 的 SECRET_CODE 接收器 ==='",
        "dumpsys package ${q(pkg)} 2>&1 | grep -i -B 12 -A 10 'android_secret_code' | head -400",
        "echo '=== 该包全部 Receiver ==='",
        "dumpsys package ${q(pkg)} 2>&1 | grep -iE 'SecretCode|Receiver Resolver' | head -60"
    ).joinToString("\n")

    /** 拨号盘填入 *#*#<code>#*#*（secret code 形式） */
    fun dialScript(code: String): String = listOf(
        "echo '=== 打开拨号盘并填入暗码 ==='",
        "echo '完整串：*#*#$code#*#*'",
        "am start -a android.intent.action.DIAL -d ${q("tel:*#*#$code#*#*")} 2>&1",
        "echo '若拨号盘没自动触发，可改用「直接发送 SECRET_CODE 广播」能力。'"
    ).joinToString("\n")

    /** 直接发广播，绕过拨号盘解析 */
    fun broadcastScript(code: String): String = listOf(
        "echo '=== 直接发送 SECRET_CODE 广播 ==='",
        "echo \"暗码：$code   uri=android_secret_code://$code\"",
        "am broadcast -a android.provider.Telephony.SECRET_CODE -d ${q("android_secret_code://$code")} 2>&1",
        "echo '（等价于在拨号盘输完 *#*#$code#*#* 后系统发的那条广播；部分 ROM 需要 receiver 所在应用至少被手动打开过一次）'"
    ).joinToString("\n")

    fun mmiScript(code: String): String = listOf(
        "echo '=== 拨 MMI / USSD 形式（*#code#，不是 *#*# 包裹）==='",
        "echo '完整串：*#$code#'",
        "am start -a android.intent.action.DIAL -d ${q("tel:*#$code#")} 2>&1",
        "echo '注意：这类码走的是 MMI/USSD，不是 SECRET_CODE 广播，两个机制不同。'"
    ).joinToString("\n")

    /** 把 dumpsys 原始文本解析成「暗码 → 应用 → 接收器」中文清单（不用正则，避免引号/模板歧义） */
    fun format(raw: String): String {
        data class Hit(val code: String, val pkg: String, val comp: String)
        val hits = LinkedHashMap<String, Hit>()
        var comp = ""
        var compPkg = ""
        var lastSecret = -999

        fun record(c: String) {
            if (c.isNotBlank() && c.any { it.isDigit() }) {
                hits.putIfAbsent("$c|$compPkg/$comp", Hit(c, compPkg, comp))
            }
        }

        raw.lines().forEachIndexed { i, line ->
            val t = line.trim()
            // 组件行形如：8dd4f5a com.vivo.cota/.receiver.SecretCodeReceiver filter 3d2b1c0
            if (t.contains(" filter")) {
                t.split(' ').firstOrNull { tok ->
                    tok.contains('/') && !tok.startsWith("android_secret_code")
                }?.let { tok ->
                    val slash = tok.indexOf('/')
                    if (slash > 0) {
                        compPkg = tok.substring(0, slash)
                        comp = tok.substring(slash + 1)
                    }
                }
            }
            if (line.contains("android_secret_code", true)) {
                lastSecret = i
                val idx = line.lowercase().indexOf("android_secret_code")
                val rest = line.substring(idx + "android_secret_code".length)
                    .trimStart(':', '/', '"', ' ')
                record(rest.takeWhile { it.isDigit() || it == '*' || it == '#' || it == '.' || it == '_' })
            }
            // Android 12+ 也可能打印 Authority: "android_secret_code:5656"
            if (i - lastSecret <= 14) {
                if (t.startsWith("Host:")) {
                    record(t.removePrefix("Host:").trim().trim('"', ' '))
                }
                if (t.startsWith("Authority:") && t.contains("android_secret_code", true)) {
                    val after = t.substringAfter("android_secret_code")
                        .trimStart(':', '/', '"', ' ')
                    record(after.takeWhile { it.isDigit() || it == '*' || it == '#' })
                }
            }
        }

        val pm = runCatching { HyperApplication.ctx.packageManager }.getOrNull()
        fun appLabel(pkg: String): String {
            if (pkg.isBlank()) return "（未识别）"
            val p = pm ?: return pkg
            return runCatching {
                p.getApplicationInfo(pkg, 0).loadLabel(p).toString()
            }.getOrDefault(pkg)
        }

        val sb = StringBuilder()
        sb.appendLine("本机发现 ${hits.size} 个拨号暗码（来自 SECRET_CODE 接收器）")
        sb.appendLine()
        if (hits.isEmpty()) {
            sb.appendLine("没从 dumpsys 里解析出 host。可能是这台 ROM 的 dumpsys 格式不同，")
            sb.appendLine("请看下面保留的原始片段，手动找 Host 后面的数字 / android_secret_code 后面的数字。")
            sb.appendLine("另外「内置常见 / vivo 暗码速查」里列了常见的那些。")
        } else {
            hits.values.sortedBy { it.code.toIntOrNull() ?: Int.MAX_VALUE }
                .forEachIndexed { idx, h ->
                    sb.appendLine("${idx + 1}. 暗码 ${h.code}  →  拨号盘输入 *#*#${h.code}#*#*")
                    sb.appendLine("   应用：${appLabel(h.pkg)}  (${h.pkg.ifBlank { "?" }})")
                    sb.appendLine("   接收器：${h.comp.ifBlank { "?" }}")
                }
            sb.appendLine()
            sb.appendLine("执行方式：能力「打开拨号盘填入暗码」或「直接发送 SECRET_CODE 广播」。")
            sb.appendLine("*#*#<code>#*#* 会被拨号盘转成 android_secret_code://<code> 广播；")
            sb.appendLine("*#<code># 走的是 MMI/USSD，另一套机制，别混用。")
        }
        sb.appendLine()
        sb.appendLine("⚠ 暗码可能直接改网络模式、刷新率、工程配置，别乱拨；不确定用途先看接收器类名。")
        sb.appendLine()
        sb.appendLine("=== 原始 dumpsys 片段（保留供核对）===")
        sb.appendLine(raw.take(6000))
        return sb.toString()
    }

    /** 内置常见暗码：来自用户给的幻·实验室首页 / 爱玩机工具箱「应用暗码查寻」截图 */
    fun knownText(): String = buildString {
        appendLine("常见 / vivo 暗码速查（来自幻·实验室首页与爱玩机工具箱「应用暗码查寻」，未逐条实机验证）")
        appendLine()
        listOf(
            "225" to "版本测试（幻·实验室写作 *#225#，MMI 形式）",
            "2288" to "5G 开关 / 设置网络模式和开启 5G（*#*#2288#*#*）",
            "86583" to "关闭视频彩铃（*#*#86583#*#*）",
            "4244" to "高刷策略：固定 120 / 关闭 UltraMotion（*#*#4244#*#*）",
            "0000" to "com.android.phone/.DeviceInfoReceiver",
            "5656" to "COTA · com.vivo.cota/.receiver.SecretCodeReceiver",
            "5858" to "COTA · com.vivo.cota/.receiver.SecretCodeReceiver",
            "2828136" to "com.android.phone/.VivoSecretCodeReceiver",
            "34834" to "com.android.phone/.VivoSecretCodeReceiver",
            "46739" to "com.android.phone/.VivoSecretCodeReceiver",
            "4636" to "AOSP 手机信息 / 使用情况统计（原生测试页）",
            "06" to "IMEI（*#06#，MMI 形式）"
        ).forEachIndexed { i, (c, d) ->
            appendLine("${i + 1}. $c")
            appendLine("   $d")
            appendLine("   *#*#$c#*#*   /   *#$c#")
        }
        appendLine()
        appendLine("完整清单请用「扫描本机拨号暗码」——爱玩机工具箱那页显示「发现暗码：56 个」，")
        appendLine("就是遍历所有包的 SECRET_CODE receiver 得来的，这台机器上具体有哪些以扫描结果为准。")
        appendLine()
        appendLine("⚠ 这些码可能直接改网络模式、刷新率或工程配置，不确认用途别拨。")
    }
}
