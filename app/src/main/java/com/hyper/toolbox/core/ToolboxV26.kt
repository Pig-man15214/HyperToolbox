package com.hyper.toolbox.core

/**
 * 【v26】「动作 × 后端」矩阵用的统一动作脚本。
 *
 * 之前「隐藏应用」被拆成两条能力：app.hide(pm hide，Shizuku→Root) 和
 * dpm.hide_app(setApplicationHidden，Dhizuku)，用户没法在一个动作里挑执行方式。
 * v26 把动作收拢成一条能力，由 CapBackendPrefs 决定走哪个后端；
 * 同一条能力同时带 sdkAction(dpm.*) 和 command(pm *)，所以 DO / Dhizuku /
 * Shizuku / Root 四层都能跑，Engine 的 canHandleForced 也都能认。
 */
object ToolboxV26 {

    private val D = "${'$'}"
    /** 单引号转义，避免与同包顶层 q() 混淆 */
    private fun sq(s: String?): String =
        "'" + (s ?: "").replace("'", "'\\''") + "'"
    private fun v(s: String?): String = s.orEmpty().trim()

    /**
     * 生成 shell 里的 U 变量：
     *   留空        → 不指定 --user（当前用户）
     *   "auto"      → 从 pm list users 里找非 0 的第一个用户，即工作资料 / 分身 / 多用户
     *   纯数字      → 直接用这个 ID
     */
    private fun userSetup(a: Map<String, String>): String {
        val u = v(a["user"])
        return when {
            u.isBlank() -> "U=''"
            u.equals("auto", true) -> listOf(
                "echo '--- 探测工作资料 / 分身用户 ---'",
                "pm list users 2>&1",
                "U=${D}(pm list users 2>/dev/null | grep -oE 'UserInfo\\{[0-9]+' | " +
                    "grep -oE '[0-9]+' | grep -v '^0${D}' | head -1)",
                "if [ -z \"${D}U\" ]; then",
                "  echo '✗ 没找到非 0 用户。炼妖壶/Insular 需先创建工作资料；'",
                "  echo '  可用「多用户与工作资料」分组里的「创建工作资料」或系统设置里的添加用户。'",
                "  exit 2",
                "fi",
                "echo \"✓ 工作资料用户 ID = ${D}U（炼妖壶 / Insular / 分身常用 10 / 150）\""
            ).joinToString("\n")
            u.all { it.isDigit() } -> "U=${sq(u)}; echo \"指定用户 ID = ${D}U\""
            else -> "U=''; echo '⚠ 用户 ID 只能填数字或 auto，已忽略，按当前用户执行'"
        }
    }

    /**
     * 有些 pm 子命令在不同 Android 版本上对 `--user` 的支持不一致，
     * 所以带用户时先试 --user，输出里出现错误关键词就回退默认用户，并如实打印。
     */
    private fun execWithUser(withUser: String, plain: String): String = listOf(
        "if [ -n \"${D}U\" ]; then",
        "  echo '--- 指定用户执行 ---'",
        "  o=${D}($withUser 2>&1)",
        "  echo \"${D}o\"",
        "  if echo \"${D}o\" | grep -qiE 'Error|Unknown option|usage:|not found|invalid|Bad |Exception|does not support'; then",
        "    echo '--- 此版本不支持 --user，回退当前用户（工作资料路径可能不生效）---'",
        "    $plain 2>&1",
        "  fi",
        "else",
        "  echo '--- 当前用户执行 ---'",
        "  $plain 2>&1",
        "fi"
    ).joinToString("\n")

    private fun script(
        a: Map<String, String>,
        title: String,
        withUser: (String) -> String,
        plain: (String) -> String,
        after: String = ""
    ): String {
        val pkg = sq(v(a["pkg"]))
        return listOf(
            "echo '=== $title ==='",
            "echo \"目标应用：$pkg\"",
            userSetup(a),
            execWithUser(withUser(pkg), plain(pkg)),
            if (after.isBlank()) "" else after,
            "echo '=== 完成 ==='"
        ).filter { it.isNotBlank() }.joinToString("\n")
    }

    fun forceStop(a: Map<String, String>) = script(
        a, "强行停止应用",
        withUser = { "am force-stop --user ${D}U $it" },
        plain = { "am force-stop $it" },
        after = "echo '等价于设置里的「强行停止」；会杀掉该包所有进程与服务。' && " +
            "dumpsys activity processes 2>/dev/null | grep -i ${sq(v(a["pkg"]))} | head -5 || true"
    )

    fun disable(a: Map<String, String>): String {
        val enable = v(a["on"]) == "false"
        val verb = if (enable) "enable" else "disable-user"
        return script(
            a, if (enable) "启用应用" else "停用 / 禁用应用（整包）",
            withUser = { "pm $verb --user ${D}U $it" },
            plain = { "pm $verb $it" },
            after = "echo '--- 当前禁用状态 ---' && pm list packages -d 2>&1 | grep -i ${sq(v(a["pkg"]))} || echo '(未在禁用列表)'"
        )
    }

    fun hide(a: Map<String, String>): String {
        val verb = if (v(a["on"]) == "false") "unhide" else "hide"
        return script(
            a, if (verb == "hide") "隐藏应用" else "取消隐藏应用",
            withUser = { "pm $verb --user ${D}U $it" },
            plain = { "pm $verb $it" },
            after = "echo '说明：on=true 隐藏、false 取消隐藏。' && " +
                "echo 'DO / Dhizuku 方式走的是 setApplicationHidden，作用对象是 admin 所在用户；' && " +
                "echo 'Shizuku / Root 方式走 pm hide --user，可指定工作资料用户。'"
        )
    }

    fun suspend(a: Map<String, String>): String {
        val verb = if (v(a["on"]) == "false") "unsuspend" else "suspend"
        val pkg = sq(v(a["pkg"]))
        // 【v27】回读校验：pm unsuspend 常常「返回 0 但状态没变」——
        // AOSP 的 suspendParamsMap 按 suspendingPackage 归属，shell 只清得掉 shell 自己那条，
        // 清不掉 DPM/DO 来源的挂起（桌面弹「已被工作政策禁用」就是后者）。
        // 以前脚本照样报「执行成功」，是假成功。这里回读失败就 exit 3，让 Engine 继续升级并如实报错。
        val verify = if (verb == "unsuspend") listOf(
            "echo '--- 回读校验（防止「命令成功但状态没变」）---'",
            "s=${D}(dumpsys package $pkg 2>/dev/null | grep -oiE 'suspended=(true|false)' | head -1)",
            "echo \"dumpsys 里的 suspended 字段：${D}{s:-（未找到该字段，可能 ROM 格式不同）}\"",
            "if echo \"${D}s\" | grep -qi 'true'; then",
            "  echo '✗ 状态仍是 suspended=true：pm unsuspend 没起作用。'",
            "  echo '  挂起按 suspendingPackage 归属，shell 的 pm unsuspend 只清得掉 shell 自己那一层；'",
            "  echo '  DPM/DO 来源的挂起（桌面弹「已被工作政策禁用」）必须用与设置者相同的 admin 调 setPackagesSuspended(false)。'",
            "  echo '  请在执行弹窗把「执行方式」改成「设备所有者」或「Dhizuku（共享 DO）」后重试。'",
            "  exit 3",
            "elif echo \"${D}s\" | grep -qi 'false'; then",
            "  echo '✓ 回读 suspended=false，状态已变'",
            "else",
            "  echo '⚠ 没能从 dumpsys 读出 suspended 字段，无法自动确认（有些 ROM 只写 suspendParams）。'",
            "  echo '  先跑「识别冻结状态与来源」看清楚，再点桌面图标核对；不把这种情况当成成功。'",
            "  exit 3",
            "fi"
        ).joinToString("\n") else "echo '说明：on=true 暂停、false 解挂；DO / Dhizuku 走 setPackagesSuspended。'"
        return script(
            a, if (verb == "suspend") "暂停 / 挂起应用" else "解除暂停应用",
            withUser = { "pm $verb --user ${D}U $it" },
            plain = { "pm $verb $it" },
            after = verify
        )
    }

    /** 【v27】像 OwnDroid 那样把「这个包现在到底被谁、以什么方式冻住」读出来 */
    fun freezeState(a: Map<String, String>): String {
        val pkgRaw = v(a["pkg"])
        val pkg = sq(pkgRaw)
        return listOf(
            "echo '=== 冻结状态与来源识别 ==='",
            "echo \"目标：$pkg\"",
            "echo '--- 所有用户 ---'; pm list users 2>&1",
            "echo '--- dumpsys 关键字段 ---'",
            "dumpsys package $pkg 2>&1 | grep -iE " +
                "'User [0-9]+:|hidden=|suspended=|enabled=|suspendParams|suspendingPackage|" +
                "SuspendParams|activeAdmin|quarantined' | head -60",
            "echo '--- package-restrictions.xml（需 root，单引号包住避免多层转义）---'",
            "su -c 'for f in /data/system/users/*/package-restrictions.xml; do " +
                "grep -h -oE \"<pkg name=\\\"$pkgRaw\\\"[^>]*>\" \"${D}f\" 2>/dev/null; done' " +
                "2>/dev/null | head -10 || echo '(无 root 或读不到，已跳过)'",
            "echo '--- 怎么读 ---'",
            "echo '• 桌面弹「已被工作政策禁用」= DPM setPackagesSuspended 来源（DO / PO / Dhizuku / Island）。'",
            "echo '• 图标灰掉、点开提示「应用已被暂停」= shell/pm suspend 来源。'",
            "echo '• 图标从桌面消失 = pm disable-user 或 setApplicationHidden，别用 unsuspend 去解。'",
            "echo '• AOSP suspendParamsMap 按 suspendingPackage 归属：不同来源的挂起要由同一来源解除。'",
            "echo '• 因此解除 DPM 来源的挂起，必须走「设备所有者 / Dhizuku」并核对 admin 组件，而不是 pm unsuspend。'",
            "echo '=== 完成 ==='"
        ).joinToString("\n")
    }

    /** 【v27】root 兜底：直接改系统状态文件。DANGER，必须备份 + 提示重启 */
    fun unfreezeRoot(a: Map<String, String>): String {
        val pkgRaw = v(a["pkg"]).replace("'", "")
        // su -c 整体用单引号，内部 sed 表达式用双引号 + \" 转义；
        // $f 由 su 那边的 sh 展开（外层单引号不展开），避免多层引号地狱。
        val suBody = "for f in /data/system/users/*/package-restrictions.xml; do " +
            "[ -f \"${D}f\" ] || continue; " +
            "echo \"--- ${D}f ---\"; " +
            "cp \"${D}f\" \"${D}f.hyperbak\" 2>/dev/null && echo \"✓ 已备份 .hyperbak\"; " +
            "sed -i \"/name=\\\"$pkgRaw\\\"/ { " +
            "s/suspended=\\\"true\\\"/suspended=\\\"false\\\"/g; " +
            "s/hidden=\\\"true\\\"/hidden=\\\"false\\\"/g; " +
            "s/enabled=\\\"2\\\"/enabled=\\\"1\\\"/g; " +
            "s/enabled=\\\"3\\\"/enabled=\\\"1\\\"/g; }\" \"${D}f\"; done; " +
            "echo \"--- 改完回读 ---\"; " +
            "for f in /data/system/users/*/package-restrictions.xml; do " +
            "grep -h -oE \"<pkg name=\\\"$pkgRaw\\\"[^>]*>\" \"${D}f\" 2>/dev/null; done"
        return listOf(
            "echo '=== root 强制解冻（直接改 package-restrictions.xml）==='",
            "echo '⚠ 这是最后手段：会改系统状态文件，改完必须重启或软重启框架才生效。'",
            "echo '⚠ 先自动备份成 .hyperbak，误操作可改回。'",
            "su -c '$suBody' 2>&1",
            "echo '=== 完成：请重启手机，或执行「软重启框架（killall system_server）」==='",
            "echo '注意：直接改 PMS 状态文件有风险，跨 Android 版本字段名可能不同；优先用 DO / Dhizuku 正常解除。'"
        ).joinToString("\n")
    }

    /** v56：ADB 标准软重启 stop; start（不再 killall system_server / am restart） */
    /** v56 修订：与 G41 共用 ADB 单条命令 am restart 软重启链（不再两步 stop; start 打头） */
    fun softReboot(): String = SeccompPolicyTools.softRestartLines().joinToString("\n")

    /** 状态查询：把某个应用在各用户下的可见/挂起状态列出来 */
    fun status(a: Map<String, String>): String {
        val pkg = sq(v(a["pkg"]))
        return listOf(
            "echo '=== 应用动作状态 ==='",
            "echo \"目标：$pkg\"",
            "echo '--- 所有用户 ---'; pm list users 2>&1",
            "echo '--- 禁用列表 ---'; pm list packages -d 2>&1 | grep -i $pkg || echo '(未禁用)'",
            "echo '--- 隐藏状态（dumpsys）---'",
            "dumpsys package $pkg 2>&1 | grep -iE 'hidden|suspended|enabled|User 0|User [0-9]+' | head -30",
            "echo '--- appops / 后台限制 ---'; cmd appops get ${sq(v(a["pkg"]))} 2>&1 | head -20",
            "echo '=== 完成 ==='"
        ).joinToString("\n")
    }

    /** 给执行结果加一条「本次用了哪种方式」的说明，由 Engine 在覆盖生效时附加 */
    fun modeNote(value: String): String = when (value) {
        CapBackendPrefs.GLOBAL -> ""
        CapBackendPrefs.AUTO -> "本能力覆盖：忽略全局强制，走自己的自动升级链。"
        CapBackendPrefs.INSULAR -> "本能力覆盖：炼妖壶 / Insular 方式，命令对检测到的工作资料用户执行（user=auto）。"
        else -> "本能力覆盖：强制使用「${CapBackendPrefs.label(value)}」，不升级不降级。"
    }
}
