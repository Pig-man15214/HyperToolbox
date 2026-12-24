package com.hyper.toolbox.core

/**
 * v24 新增能力的脚本与解析。
 *
 * 设计原则（延续 v22/v23）：查不到公开依据的键一律不编；
 * 失败必须让 Engine 看得到（shell 退出码非 0），才能触发自动升级链。
 * v31 例外：直驱供电的两个键已由用户在本机实测提供并验证可写，直接做成零参数一键开关，
 * 「探测 + 让用户填」降级为高级 / 实验入口，不再是普通用户的前置步骤。
 */
object ToolboxV24 {

    /** Kotlin 字符串里的字面 $，拼 shell 变量用。v23 已验证可用 */
    private val D = "${'$'}"

    private fun has(s: String?) = !s.isNullOrBlank()
    private fun v(s: String?) = s.orEmpty().trim()

    // ================================================================ 任意 Activity 跳转

    /** 组件名规范化：允许 "pkg/.Cls" 和 "pkg/com.x.Cls" 两种写法 */
    private fun splitComp(comp: String): Pair<String, String> {
        val i = comp.indexOf('/')
        if (i <= 0) return comp to ""
        val pkg = comp.substring(0, i)
        var cls = comp.substring(i + 1)
        if (cls.startsWith('.')) cls = pkg + cls
        return pkg to cls
    }

    /** am start 的可选参数（Kotlin 侧拼好，避免 shell 变量） */
    private fun amOpts(a: Map<String, String>): String = buildString {
        if (has(a["action"])) append(" -a ").append(q(v(a["action"])))
        if (has(a["data"])) append(" -d ").append(q(v(a["data"])))
        if (has(a["user"])) append(" --user ").append(q(v(a["user"])))
        if (has(a["extras"])) {
            v(a["extras"]).split(',').map { it.trim() }.filter { it.contains('=') }.forEach {
                val k = it.substringBefore('=').trim()
                val x = it.substringAfter('=').trim()
                if (k.matches(Regex("[A-Za-z0-9_.-]+"))) {
                    append(" -e ").append(q(k)).append(' ').append(q(x))
                }
            }
        }
    }

    /** shell 判定「真的没启动起来」的关键词。am start 失败时退出码仍可能是 0，必须看文本 */
    private val FAIL_RE =
        "Error type 3|does not exist|Permission Denial|SecurityException|Unable to find|" +
            "not exported|No Activity|Activity not started|java\\.lang\\.|Error:"

    /**
     * ★ 主能力：SDK 跳不到 → Shizuku(shell) 跳 → 还不行 → root 跳。
     * Engine 的自动升级链靠 ExecResult.ok 决定，所以失败必须 exit 2。
     * root 层（id -u == 0）会额外试 cmd activity / --user 0，做和 shell 不一样的事。
     */
    fun startActivityScript(a: Map<String, String>): String {
        val comp = v(a["comp"])
        val (pkg, cls) = splitComp(comp)
        val opts = amOpts(a)
        val base = "am start -n ${q(comp)}$opts"
        return listOf(
            "echo '=== 任意 Activity 跳转（SDK → shell → root 自动升级）==='",
            "echo \"组件：$comp\"",
            "echo \"解析：包名=$pkg  类名=$cls\"",
            "echo \"当前身份 uid=${D}(id -u)\"",
            "echo",
            "o=${D}($base 2>&1)",
            "echo '--- am start 输出 ---'",
            "echo \"${D}o\"",
            "if echo \"${D}o\" | grep -qiE '$FAIL_RE'; then",
            "  echo '✗ am start 判定失败（见上）'",
            "  if [ \"${D}(id -u)\" = '0' ]; then",
            "    echo '--- root 身份额外尝试 cmd activity start-activity ---'",
            "    cmd activity start-activity --user 0 -n ${q(comp)}$opts 2>&1 | head -20",
            "    echo '--- root 身份额外尝试 am start --user 0 ---'",
            "    am start --user 0 -n ${q(comp)}$opts 2>&1 | head -20",
            "    echo '--- 仍无可启动 Activity 时会回落到系统级名单 ---'",
            "    cmd package resolve-activity --brief -n ${q(comp)} 2>&1 | head -10",
            "  fi",
            "  echo '=== 常见「无可启动 Activity」原因 ==='",
            "  echo '1) 类名写错 / 该版本 APK 里没有这个 Activity（Error type 3）'",
            "  echo '2) android:exported=false，AMS 拒绝外部调用（Permission Denial）——root 也不一定绕得过，这是框架校验不是文件权限'",
            "  echo '3) 组件声明了 android:permission，调用方没有该权限'",
            "  echo '4) 包没装在当前 user / 需要 --user 指定（多用户、工作资料、分身）'",
            "  echo '5) 厂商 ROM 直接删了这个 Activity'",
            "  echo '先跑「探测组件是否可启动」，或「列出应用全部 Activity」找真实类名。'",
            "  exit 2",
            "fi",
            "echo '✓ 已发起启动（若屏幕无变化，见上面 5 条原因）'",
            "echo '提示：想带 action/data/extras 就填对应参数；extras 仅 shell/root 层生效，格式 k=v,k2=v2。'"
        ).joinToString("\n")
    }

    /** 隐式 action 跳转，同样走 SDK → shell → root */
    fun startImplicitScript(a: Map<String, String>): String {
        val action = v(a["action"])
        return listOf(
            "echo '=== 隐式 Action 跳转 ==='",
            "echo \"action=$action\"",
            "o=${D}(am start -a ${q(action)}${amOpts(a.toMutableMap().also { it.remove("action") })} 2>&1)",
            "echo \"${D}o\"",
            "if echo \"${D}o\" | grep -qiE '$FAIL_RE'; then",
            "  echo '✗ 没有 Activity 响应该 action（无可启动 Activity）'",
            "  echo '--- resolve-activity 结果 ---'",
            "  cmd package resolve-activity --brief -a ${q(action)} 2>&1 | head -20",
            "  exit 2",
            "fi",
            "echo '✓ 已发起启动'"
        ).joinToString("\n")
    }

    /** 组件可启动性诊断：明确回答「有没有可启动的 Activity」 */
    fun probeScript(a: Map<String, String>): String {
        val comp = v(a["comp"])
        val (pkg, cls) = splitComp(comp)
        val short = cls.substringAfterLast('.')
        return listOf(
            "echo '=== 组件可启动性诊断 ==='",
            "echo \"目标：$comp\"",
            "echo \"包名：$pkg  类名：$cls\"",
            "echo",
            "echo '--- 1. 包装了吗 ---'",
            "pm list packages ${q(pkg)} 2>&1 | head -5",
            "echo '--- 2. AndroidManifest 里有没有这个 Activity（dumpsys 片段）---'",
            "dumpsys package ${q(pkg)} 2>&1 | grep -i -B 3 -A 8 ${q(short)} | head -60",
            "echo '--- 3. resolve-activity 能否解析到组件 ---'",
            "cmd package resolve-activity --brief -n ${q(comp)} 2>&1 | head -20",
            "echo '--- 4. 该包所有 Activity（前 80 行）---'",
            "dumpsys package ${q(pkg)} 2>&1 | sed -n '/Activity Resolver Table/,/Receiver Resolver Table/p' | head -80",
            "echo",
            "echo '=== 判定 ==='",
            "echo '若第 2 步搜不到类名 → 这个版本根本没有该 Activity（Error type 3）'",
            "echo '若搜到了但 resolve-activity 为空 / 报 Permission Denial → exported=false 或需要权限'",
            "echo '若包没装在当前用户 → 用 --user 指定，或先到工作资料里安装'",
            "echo '若 dumpsys 里整个 Activity Resolver Table 为空 → 该包没有可启动入口'",
            "echo 'root 能多试 --user 0 / cmd activity，但绕不过 AMS 对 exported 的校验。'"
        ).joinToString("\n")
    }

    /** 列出应用全部 Activity，输出中文清单 */
    fun listActivitiesScript(a: Map<String, String>): String {
        val pkg = v(a["pkg"])
        return listOf(
            "echo \"=== $pkg 的 Activity 名单 ===\"",
            "dumpsys package ${q(pkg)} 2>&1 | sed -n '/Activity Resolver Table/,/Receiver Resolver Table/p' | " +
                "grep -oE '[A-Za-z0-9_.]+/[A-Za-z0-9_.${D}]+' | sort -u | head -250",
            "echo '=== 结束 ==='"
        ).joinToString("\n")
    }

    fun formatActivities(raw: String): String {
        val comps = raw.lines().map { it.trim() }
            .filter { it.contains('/') && !it.startsWith("===") && !it.startsWith("echo") }
            .distinct()
        return buildString {
            appendLine("该应用共解析出 ${comps.size} 个 Activity 组件")
            appendLine()
            if (comps.isEmpty()) {
                appendLine("⚠ 没解析出任何 Activity —— 这就是「无可启动 Activity」。")
                appendLine("可能是包没装在当前用户、包名写错，或厂商把入口全删了。")
            } else {
                comps.forEachIndexed { i, c ->
                    appendLine("${i + 1}. $c")
                    appendLine("   跳转：把上面这串填进「★ 启动任意 Activity」的组件参数")
                }
                appendLine()
                appendLine("注意：能列出来 ≠ 能启动。exported=false / 需要权限的仍会被 AMS 拒绝，")
                appendLine("先用「探测组件是否可启动」确认，再启动。")
            }
            appendLine()
            appendLine("=== 原始输出 ===")
            append(raw.take(8000))
        }
    }

    // ================================================================ 权限整合控制台

    /**
     * 运行时权限名 → AppOps 的 debug op 名。
     * `cmd appops set` 走 AppOpsCommand.strOpToOp：先试 "android:xxx"，
     * 失败再试整数，最后 strDebugOpToOp 接受大写名。这里统一给大写名。
     */
    private val OP_MAP = mapOf(
        "android.permission.READ_CONTACTS" to "READ_CONTACTS",
        "android.permission.WRITE_CONTACTS" to "WRITE_CONTACTS",
        "android.permission.READ_CALENDAR" to "READ_CALENDAR",
        "android.permission.WRITE_CALENDAR" to "WRITE_CALENDAR",
        "android.permission.CAMERA" to "CAMERA",
        "android.permission.RECORD_AUDIO" to "RECORD_AUDIO",
        "android.permission.ACCESS_FINE_LOCATION" to "FINE_LOCATION",
        "android.permission.ACCESS_COARSE_LOCATION" to "COARSE_LOCATION",
        "android.permission.ACCESS_BACKGROUND_LOCATION" to "BACKGROUND_LOCATION",
        "android.permission.READ_SMS" to "READ_SMS",
        "android.permission.SEND_SMS" to "SEND_SMS",
        "android.permission.RECEIVE_SMS" to "RECEIVE_SMS",
        "android.permission.READ_CALL_LOG" to "READ_CALL_LOG",
        "android.permission.WRITE_CALL_LOG" to "WRITE_CALL_LOG",
        "android.permission.READ_PHONE_STATE" to "READ_PHONE_STATE",
        "android.permission.CALL_PHONE" to "CALL_PHONE",
        "android.permission.READ_EXTERNAL_STORAGE" to "READ_EXTERNAL_STORAGE",
        "android.permission.WRITE_EXTERNAL_STORAGE" to "WRITE_EXTERNAL_STORAGE",
        "android.permission.ACCESS_MEDIA_LOCATION" to "ACCESS_MEDIA_LOCATION",
        "android.permission.POST_NOTIFICATIONS" to "POST_NOTIFICATION",
        "android.permission.BODY_SENSORS" to "BODY_SENSORS",
        "android.permission.ACTIVITY_RECOGNITION" to "ACTIVITY_RECOGNITION",
        "android.permission.SYSTEM_ALERT_WINDOW" to "SYSTEM_ALERT_WINDOW",
        "android.permission.WRITE_SETTINGS" to "WRITE_SETTINGS",
        "android.permission.PACKAGE_USAGE_STATS" to "GET_USAGE_STATS",
        "android.permission.QUERY_ALL_PACKAGES" to "QUERY_ALL_PACKAGES",
        "android.permission.READ_CLIPBOARD" to "READ_CLIPBOARD",
        "android.permission.WRITE_CLIPBOARD" to "WRITE_CLIPBOARD"
    )

    fun appOpOf(perm: String): String = OP_MAP[perm] ?: perm.substringAfterLast('.')

    /**
     * 一条能力整合四种动作：允许 / 拒绝 / 忽略(空白信息) / 查看授权状态 / 交还默认。
     * 「忽略」是 AppOps 的 MODE_IGNORED：不抛 SecurityException，而是返回空数据，
     * 于是「不给权限就罢工」的应用也能正常运行 —— 这就是权限狗/爱玩机那三个选项的本体。
     */
    fun permConsoleScript(a: Map<String, String>): String {
        val pkg = v(a["pkg"])
        val perm = v(a["perm"])
        val op = appOpOf(perm)
        val mode = v(a["mode"])
        val head = listOf(
            "echo '=== 权限整合控制台 ==='",
            "echo \"应用：$pkg\"",
            "echo \"权限：$perm\"",
            "echo \"对应 AppOps op：$op\"",
            "echo \"动作：$mode\"",
            "echo"
        ).joinToString("\n")
        val body = when (mode) {
            "grant" -> listOf(
                "echo '--- 允许：pm grant（运行时权限）---'",
                "pm grant ${q(pkg)} ${q(perm)} 2>&1",
                "echo '--- 同时放开 AppOps（避免被 ignore 卡住）---'",
                "cmd appops set ${q(pkg)} ${q(op)} allow 2>&1",
                "echo '--- 回读运行时权限 ---'",
                "dumpsys package ${q(pkg)} 2>&1 | grep -A 40 'runtime permissions' | grep -i ${q(perm)} | head -5 || echo '(dumpsys 未列出该权限)'",
                "echo '--- 回读 AppOps ---'",
                "cmd appops get ${q(pkg)} 2>&1 | grep -i ${q(op)} | head -5 || echo '(无该 op 记录 = 默认允许)'"
            ).joinToString("\n")

            "deny" -> listOf(
                "echo '--- 拒绝：pm revoke + AppOps deny ---'",
                "pm revoke ${q(pkg)} ${q(perm)} 2>&1",
                "cmd appops set ${q(pkg)} ${q(op)} deny 2>&1",
                "echo '说明：deny 会让应用收到 SecurityException；若应用因此闪退/罢工，改用「忽略（空白信息）」。'",
                "echo '--- 回读 ---'",
                "dumpsys package ${q(pkg)} 2>&1 | grep -A 40 'runtime permissions' | grep -i ${q(perm)} | head -5 || echo '(未列出)'",
                "cmd appops get ${q(pkg)} 2>&1 | grep -i ${q(op)} | head -5 || echo '(无记录)'"
            ).joinToString("\n")

            "ignore" -> listOf(
                "echo '--- 忽略（空白信息）：AppOps MODE_IGNORED ---'",
                "cmd appops set ${q(pkg)} ${q(op)} ignore 2>&1",
                "echo '效果：应用仍能调用接口，但拿到的是空数据（空联系人列表、空剪贴板、空位置），'",
                "echo '      不会抛 SecurityException，也不会弹「不给权限就退出」——这就是「空白信息」。'",
                "echo '注意：第一次打开应用仍可能弹系统授权框，选允许/禁止都不影响 AppOps 的实际模式。'",
                "echo '      想恢复真允许，回本控制台选「允许」或「交还默认」。'",
                "echo '--- 回读 ---'",
                "cmd appops get ${q(pkg)} 2>&1 | grep -i ${q(op)} | head -5 || echo '(无记录)'"
            ).joinToString("\n")

            "default" -> listOf(
                "echo '--- 交还默认：AppOps MODE_DEFAULT ---'",
                "cmd appops set ${q(pkg)} ${q(op)} default 2>&1",
                "echo '--- 回读 ---'",
                "cmd appops get ${q(pkg)} 2>&1 | grep -i ${q(op)} | head -5 || echo '(无记录 = 已回默认)'"
            ).joinToString("\n")

            else -> listOf(
                "echo '=== 授权状态原始 ==='",
                "echo '--- 运行时权限（dumpsys package）---'",
                "dumpsys package ${q(pkg)} 2>&1 | grep -A 60 'runtime permissions' | head -70",
                "echo '--- AppOps 全部模式 ---'",
                "cmd appops get ${q(pkg)} 2>&1 | head -120",
                "echo '--- 声明的权限清单 ---'",
                "dumpsys package ${q(pkg)} 2>&1 | grep -A 60 'requested permissions' | head -70",
                "echo '=== 标记结束 ==='"
            ).joinToString("\n")
        }
        return "$head\n$body"
    }

    /** 只解析「查看授权状态」模式，其他模式原样返回（前面补一句中文对照表） */
    fun formatPermConsole(raw: String): String {
        if (!raw.contains("=== 授权状态原始 ===")) return raw
        val granted = LinkedHashMap<String, Boolean>()
        val ops = LinkedHashMap<String, String>()
        raw.lines().forEach { line ->
            val t = line.trim()
            // 形如：android.permission.CAMERA: granted=true, flags=[...]
            if (t.startsWith("android.permission.") && t.contains("granted=")) {
                val name = t.substringBefore(':').trim()
                val g = t.substringAfter("granted=").substringBefore(',').trim()
                granted[name] = g.equals("true", true)
            }
            // appops get 形如：  CAMERA: mode=ignore; time=...
            if (t.contains("mode=") && !t.startsWith("echo")) {
                val name = t.substringBefore(':').trim()
                    .substringAfterLast(' ').trim()
                val m = t.substringAfter("mode=").substringBefore(';').trim()
                if (name.isNotBlank() && name.length < 60) ops[name] = m
            }
        }
        val modeCn = mapOf(
            "allow" to "允许", "deny" to "拒绝", "ignore" to "忽略（空白信息）",
            "default" to "默认（交还系统）", "foreground" to "仅前台允许"
        )
        return buildString {
            appendLine("=== 授权状态（中文整合）===")
            appendLine()
            appendLine("运行时权限（pm grant / revoke 那一层）：${granted.size} 条")
            if (granted.isEmpty()) {
                appendLine("  （dumpsys 没解析出 granted= 行，看下面原始输出）")
            } else {
                granted.forEach { (n, g) ->
                    appendLine("  ${if (g) "✓ 已允许" else "✗ 未授予"}  ${PermissionCatalog.labelOf(n)}  [$n]")
                }
            }
            appendLine()
            appendLine("AppOps 模式（允许 / 拒绝 / 忽略 那一层）：${ops.size} 条")
            if (ops.isEmpty()) {
                appendLine("  （无显式记录 = 全部走默认，通常等价于允许）")
            } else {
                ops.forEach { (n, m) ->
                    appendLine("  ${modeCn[m] ?: m}  $n")
                }
            }
            appendLine()
            appendLine("四种动作对照：")
            appendLine("  允许 = pm grant + appops allow（真给数据）")
            appendLine("  拒绝 = pm revoke + appops deny（抛 SecurityException，应用可能罢工）")
            appendLine("  忽略 = appops ignore（返回空白信息，应用照常跑）")
            appendLine("  交还默认 = appops default（清掉自定义模式）")
            appendLine()
            appendLine("=== 原始输出（保留供核对）===")
            append(raw.take(9000))
        }
    }

    // ================================================================ 锁屏 / 休眠

    val TIMEOUT_OPTIONS = listOf(
        "15000", "30000", "60000", "120000", "300000", "600000", "1800000", "2147483647"
    )
    val TIMEOUT_LABELS = listOf(
        "15 秒", "30 秒", "1 分钟", "2 分钟", "5 分钟", "10 分钟", "30 分钟", "永不休眠"
    )

    fun timeoutLabel(ms: String): String =
        TIMEOUT_LABELS.getOrNull(TIMEOUT_OPTIONS.indexOf(ms)) ?: "${ms} ms"

    fun screenTimeoutScript(a: Map<String, String>): String {
        val ms = v(a["value"]).filter { it.isDigit() }
        return listOf(
            "echo '=== 自动锁屏 / 休眠时间 ==='",
            "echo \"写入：${timeoutLabel(ms)}（$ms ms）\"",
            "echo '--- 改之前 ---'",
            "settings get system screen_off_timeout 2>&1",
            "settings put system screen_off_timeout ${q(ms)} 2>&1",
            "echo '--- 改之后（回读）---'",
            "r=${D}(settings get system screen_off_timeout 2>&1)",
            "echo \"${D}r ms\"",
            "echo '--- 相关开关 ---'",
            "echo -n '充电时保持唤醒 stay_on_while_plugged_in = '; settings get system stay_on_while_plugged_in 2>&1",
            "echo '说明：写的是 Settings.System.screen_off_timeout，持久化到 /data/system/users/0/，重启保留。'",
            "echo '部分 ROM（尤其 OriginOS）会在设置 UI 里覆盖这个值，写完以状态栏实测为准。'"
        ).joinToString("\n")
    }

    fun screenTimeoutRead(): String = listOf(
        "echo '=== 当前锁屏 / 休眠配置 ==='",
        "r=${D}(settings get system screen_off_timeout 2>&1)",
        "echo \"screen_off_timeout = ${D}r ms\"",
        "echo -n 'stay_on_while_plugged_in = '; settings get system stay_on_while_plugged_in 2>&1",
        "echo '对照：15000=15秒 30000=30秒 60000=1分 120000=2分 300000=5分 600000=10分 1800000=30分 2147483647=永不'"
    ).joinToString("\n")

    // ================================================================ 直驱供电

    /**
     * v24 时查不到 vivo 直驱供电的公开 Settings 键，只能做成「探测 + 让用户填」。
     * v31 用户把两个真实键实测出来并验证了可写，一键开关已落地（见 directPowerToggle），
     * 这条降级为「找新键 / 核对别的 ROM」的只读工具，不再是使用前置步骤。
     */
    fun directPowerProbe(): String = listOf(
        "echo '=== 直驱供电 / 旁路充电 相关键探测 ==='",
        "echo '（不做任何写入，只列本机真实存在的键）'",
        "echo",
        "echo '--- Settings.Global ---'",
        "settings list global 2>/dev/null | grep -iE 'bypass|direct|drive|charge|power|battery|supply|current' | head -50",
        "echo '--- Settings.System ---'",
        "settings list system 2>/dev/null | grep -iE 'bypass|direct|drive|charge|power|battery|supply|current' | head -50",
        "echo '--- Settings.Secure ---'",
        "settings list secure 2>/dev/null | grep -iE 'bypass|direct|drive|charge|power|battery|supply|current' | head -50",
        "echo '--- 系统属性 ---'",
        "getprop 2>/dev/null | grep -iE 'bypass|direct|charge|power_supply|battery' | head -50",
        "echo '--- 电池服务 ---'",
        "dumpsys battery 2>&1 | head -30",
        "echo '--- 厂商充电相关服务 ---'",
        "dumpsys -l 2>/dev/null | grep -iE 'charge|battery|power|vivo|iqoo' | head -40",
        "echo",
        "echo '=== 说明（v31 更新）==='",
        "echo '本机两个实测键已内置成一键开关：'",
        "echo '  secure/settings_battery_charge_director（主）'",
        "echo '  secure/settings_battery_charge_director_game_cube（游戏魔盒）'",
        "echo '写 1 能读回 1、可持久化；条件：有线充电中、电量>20%；拔线自动关闭。'",
        "echo '所以这条现在只用于「找新键 / 核对别的 ROM」，不是使用前置步骤；'",
        "echo '真要写上面没有的键，用「写入任意直驱供电键（高级 / 实验）」。'"
    ).joinToString("\n")

    fun directPowerSet(a: Map<String, String>): String {
        val ns = v(a["ns"]).ifBlank { "global" }
        val key = v(a["key"])
        val value = v(a["value"]).ifBlank { "1" }
        return listOf(
            "echo '=== 写入指定的直驱供电键 ==='",
            "echo \"$ns / $key = $value\"",
            "echo '--- 写之前 ---'",
            "settings get $ns ${q(key)} 2>&1",
            "settings put $ns ${q(key)} ${q(value)} 2>&1",
            "echo '--- 写之后（回读）---'",
            "settings get $ns ${q(key)} 2>&1",
            "echo '--- 电池状态 ---'",
            "dumpsys battery 2>&1 | head -20",
            "echo '提示：值没变 / 没生效说明这个键不对，或需要充电中+电量>20%；'",
            "echo '      直驱供电是硬件充电路径切换，写错键最多无效，不会变砖，但别乱写 charge 相关系统属性。'"
        ).joinToString("\n")
    }

    // ================================================================ v31：真实键已落地
    /**
     * 用户在本机实测提供的两个 OriginOS 5 直驱供电键（v31）：
     *   secure/settings_battery_charge_director           → 系统 / 主开关
     *   secure/settings_battery_charge_director_game_cube → 游戏魔盒那份
     * 写 1 能读回 1、可持久化，用户验证后已还原 0。
     *
     * 这两个键是 Settings.Secure 里的**厂商私有键**，不是 AOSP 标准项；
     * 之前 v24 因为查不到公开资料选择「不编假键、只做探测+让用户填」，
     * 现在有实测依据，直接做成零参数一键开关。
     */
    const val DIRECT_MAIN = "settings_battery_charge_director"
    const val DIRECT_GAME = "settings_battery_charge_director_game_cube"
    private const val DIRECT_NS = "secure"

    private fun directIntro(): String = listOf(
        "echo '=== OriginOS 直驱供电（旁路充电）==='",
        "echo '实测键：secure/$DIRECT_MAIN = 0/1（主）'",
        "echo '        secure/$DIRECT_GAME = 0/1（游戏魔盒）'",
        "echo '写 1 可回读 1、能持久化；单次充电生效，拔线自动关。'",
        "echo '硬件生效条件：插着有线充电器 且 电量>20%。'",
        "echo"
    ).joinToString("\n")

    /**
     * 一键开关。target = main / game / all，on = 开(1) / 关(0)。
     * 【关键】每个键写完都回读，不一致就 exit 2 —— Engine 会自动升级到下一级后端，
     * 绝不把「命令返回 0 但状态没变」伪装成成功（v27 那个坑）。
     */
    fun directPowerToggle(target: String, on: Boolean): String {
        val keys = when (target) {
            "main" -> listOf(DIRECT_MAIN)
            "game" -> listOf(DIRECT_GAME)
            else -> listOf(DIRECT_MAIN, DIRECT_GAME)
        }
        val value = if (on) "1" else "0"
        return buildString {
            appendLine(directIntro())
            appendLine("echo '目标：${keys.joinToString(", ")} → $value'")
            appendLine("bad=0")
            for (k in keys) {
                appendLine("echo '--- 写 $k ---'")
                appendLine("settings put $DIRECT_NS ${q(k)} $value 2>&1")
                appendLine("r=${D}(settings get $DIRECT_NS ${q(k)} 2>&1)")
                appendLine("echo \"回读 $k = ${D}r\"")
                appendLine("if [ \"${D}r\" != '$value' ]; then echo '✗ $k 回读与目标不一致'; bad=1; fi")
            }
            appendLine("echo '--- 当前充电条件 ---'")
            appendLine("dumpsys battery 2>&1 | grep -iE 'AC powered|USB powered|Wireless powered|level|status|health' | head -10")
            appendLine("echo '--- 两个键最终状态 ---'")
            appendLine("echo \"$DIRECT_MAIN = ${D}(settings get $DIRECT_NS $DIRECT_MAIN 2>&1)\"")
            appendLine("echo \"$DIRECT_GAME = ${D}(settings get $DIRECT_NS $DIRECT_GAME 2>&1)\"")
            appendLine("if [ \"${D}bad\" = '1' ]; then")
            appendLine("  echo '✗ 写入未生效：可能没有写 Secure 表的权限，或该 ROM 不认这两个键'")
            appendLine("  echo '（回读不一致不装成功，Engine 会自动升级到 Root 重试）'")
            appendLine("  exit 2")
            appendLine("fi")
            appendLine("echo '✓ 回读一致，开关值已持久化'")
            appendLine("echo '提示：值只代表开关偏好；没插线 / 电量≤20% 时硬件不会真的切到直驱。'")
        }.trimEnd()
    }

    /** 只读：两个开关值 + 充电条件 + secure 表里全部直驱相关键 */
    fun directPowerStatus(): String = buildString {
        appendLine(directIntro())
        appendLine("echo '--- 开关值（0=关 / 1=开 / null=本机没有这个键）---'")
        appendLine("echo \"主开关    $DIRECT_MAIN = ${D}(settings get $DIRECT_NS $DIRECT_MAIN 2>&1)\"")
        appendLine("echo \"游戏魔盒  $DIRECT_GAME = ${D}(settings get $DIRECT_NS $DIRECT_GAME 2>&1)\"")
        appendLine("echo '--- 当前充电条件 ---'")
        appendLine("dumpsys battery 2>&1 | grep -iE 'AC powered|USB powered|Wireless powered|level|scale|status|health|temperature' | head -12")
        appendLine("echo '--- secure 表里全部直驱 / 旁路相关键 ---'")
        appendLine("settings list secure 2>/dev/null | grep -iE 'charge_director|direct_charge|bypass' | head -20")
        appendLine("echo '判断：开关=1 且 AC/USB powered=true 且 level>20 时，硬件才走直驱。'")
    }.trimEnd()

    /** 跳 vivo 电池健康与充电页（SDK 跳不到就 shell 显式组件，再不行 root） */
    fun directPowerUiScript(): String = listOf(
        "echo '=== 打开电池 / 直驱供电设置页 ==='",
        "try_ui() {",
        "  c=${D}1",
        "  o=${D}(am start -n ${D}c 2>&1)",
        "  echo \"--- ${D}c ---\"; echo \"${D}o\"",
        "  if echo \"${D}o\" | grep -qiE '$FAIL_RE'; then return 1; fi",
        "  echo '✓ 命中'; return 0",
        "}",
        "for c in " +
            "'com.android.settings/com.vivo.settings.VivoSubSettings' " +
            "'com.android.settings/.Settings${D}BatterySaverSettingsActivity' " +
            "'com.android.settings/com.android.settings.Settings' " +
            "'com.android.settings/.Settings'; do",
        "  if try_ui ${D}c; then echo '=== 完成 ==='; exit 0; fi",
        "done",
        "echo '--- 显式组件都失败，回退隐式 action ---'",
        "am start -a android.settings.BATTERY_SAVER_SETTINGS 2>&1",
        "am start -a android.intent.action.POWER_USAGE_SUMMARY 2>&1",
        "echo '进去后找「电池健康与充电 > 直驱供电」；需插着充电器、电量>20% 开关才可用。'"
    ).joinToString("\n")

    // ================================================================ 创建用户 / 工作用户

    fun createManagedUser(a: Map<String, String>): String {
        val name = v(a["text"]).ifBlank { "Work" }
        return listOf(
            "echo '=== 创建工作资料（托管用户）==='",
            "echo \"名称：$name\"",
            "echo '--- 创建前用户列表 ---'",
            "pm list users 2>&1",
            "echo '--- pm create-user --profileOf 0 --managed ---'",
            "pm create-user --profileOf 0 --managed ${q(name)} 2>&1",
            "echo '--- 创建后用户列表 ---'",
            "pm list users 2>&1",
            "echo",
            "echo '返回形如 Success: created user id 13；把那个 id 填进「启动指定用户」能力。'",
            "echo '注意：一台设备只能有一个工作资料；已存在会报错。'",
            "echo '装应用：pm install-existing --user <id> <包名> 或 adb install --user <id> xxx.apk'"
        ).joinToString("\n")
    }

    /** 系统多用户设置页（GUI 创建用户）；组件名各 ROM 不同，多级回退 */
    fun userSettingsUiScript(): String = listOf(
        "echo '=== 打开系统「多用户 / 添加用户」设置页 ==='",
        "try_u() {",
        "  c=${D}1",
        "  o=${D}(am start -n ${D}c 2>&1)",
        "  echo \"--- ${D}c ---\"; echo \"${D}o\"",
        "  if echo \"${D}o\" | grep -qiE '$FAIL_RE'; then return 1; fi",
        "  echo '✓ 命中'; return 0",
        "}",
        "for c in " +
            "'com.android.settings/com.android.settings.users.UserSettings' " +
            "'com.android.settings/.Settings${D}UserSettingsActivity' " +
            "'com.android.settings/com.vivo.settings.VivoSubSettings' " +
            "'com.android.settings/com.android.settings.Settings'; do",
        "  if try_u ${D}c; then echo '=== 完成 ==='; exit 0; fi",
        "done",
        "echo '--- 回退隐式 action ---'",
        "am start -a android.settings.USER_SETTINGS 2>&1",
        "echo '很多国产 ROM 把「添加用户」入口藏了甚至整页删掉；'",
        "echo '那就用本分组里的「创建工作资料 / 创建用户（shell）」直接 pm create-user。'"
    ).joinToString("\n")
}
