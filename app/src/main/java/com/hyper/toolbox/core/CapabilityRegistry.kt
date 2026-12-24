package com.hyper.toolbox.core

/**
 * 这就是「把所有能想到的功能都做进去」的地方。
 * 每条能力 = 一份声明（需要什么身份、什么参数、执行什么命令 / SDK 动作），
 * 由 Engine 按身份降级执行。新增功能只需要在这里加一行，不用写新页面。
 *
 * 命令模板按 AOSP 常见形式给出。Android 15 / 厂商 ROM / 运营商定制会让部分命令
 * 「返回 success 但不生效」，界面会原样显示输出，请自行核对实际状态。
 */
object CapabilityRegistry {

    // ---- 后端组合（按最小权限优先排列） ----
    private val SDK = listOf(Backend.SDK)
    private val SDK_SHELL = listOf(Backend.SDK, Backend.SHIZUKU, Backend.ROOT)
    private val SHELL = listOf(Backend.SHIZUKU, Backend.ROOT)
    /** v53：环境检测类专用，绝不升级 Root（用 root 检测有没有 root 是循环论证） */
    private val SHIZUKU_ONLY = listOf(Backend.SHIZUKU)
    private val ROOT_ONLY = listOf(Backend.ROOT)
    private val SETTINGS_CHAIN = listOf(Backend.SETTINGS, Backend.SHIZUKU, Backend.ROOT)
    private val A11Y = listOf(Backend.ACCESSIBILITY)
    private val NOTIF_B = listOf(Backend.NOTIF)
    private val ADMIN = listOf(Backend.ADMIN)
    private val DPM = listOf(Backend.DHIZUKU)

    // ---- 参数快捷定义 ----
    private fun ps(
        key: String, label: String, default: String = "", hint: String = "",
        options: List<String> = emptyList(), labels: List<String> = emptyList(),
        picker: String? = null
    ) = ParamSpec(key, label, default, hint, options, labels, picker)
    /** 所有要填包名的地方都挂上「选择应用」按钮，不用再手打包名 */
    private val PKG_P = ps("pkg", "包名", "com.example.app", "可点下方按钮从已安装应用里选", picker = "app")
    private val VALUE_P = ps("value", "值", "1")
    private val ON_P = ps("on", "开关", "true", "true / false", listOf("true", "false"))
    private val KEY_P = ps("key", "键名", "")
    private val TEXT_P = ps("text", "文本", "")
    private val N_P = ps("n", "数值", "1")
    private val COMP_P = ps("comp", "组件类名", "", "完整类名，如 .MainActivity")
    /** 权限名从「目标应用声明了哪些权限」里选，并标注已授予/未授予/运行时 */
    private val PERM_P = ps(
        "perm", "权限名", "android.permission.CAMERA",
        "点下方按钮可看到该应用声明的全部权限与授予状态", picker = "perm"
    )
    private val APK_P = ps("apk", "APK 路径或 content:// URI", "")
    private val MODE_P = ps("mode", "模式", "", "可选值见说明")
    private val HOST_P = ps("host", "主机 / 域名", "")
    private val PORT_P = ps("port", "端口", "80")
    private val CODE_P = ps("code", "KeyEvent 码", "3", "3=HOME 4=BACK 187=最近任务 26=电源")
    private val STATE_P = ps("state", "状态", "disable", "enable / disable", listOf("enable", "disable"))
    private val ACTION_P = ps("action", "动作", "back", "", listOf("back", "home", "recents", "notifications", "quick_settings", "lock_screen", "power_dialog", "take_screenshot"))
    private val ADMIN_P = ps("admin", "DO 管理组件", "",
        "留空=自动探测系统里真实激活的 owner admin（推荐）；异常时填 OwnDroid/系统设置显示的组件名，格式 包名/类名")
    private val PRESET_P by lazy {
        ps("preset", "安装预设", "standard", "", OwnerInstaller.presetKeys, OwnerInstaller.presetLabels)
    }
    private val FLAGS_CUSTOM_P = ps(
        "flags_custom", "自定义 flags（覆盖预设）", "",
        "逗号分隔常量名，如 INSTALL_FROM_ADB,INSTALL_DISABLE_VERIFICATION"
    )
    private val GRANT_EXTRA_P = ps("grant_extra", "额外强授权限", "", "逗号分隔完整权限名")
    private val GRANT_STATE_P = ps(
        "grant_state", "授权状态", "grant", "",
        listOf("grant", "deny", "default"),
        listOf("强制授予", "强制拒绝", "交还用户")
    )
    private val RESTRICTION_P by lazy {
        ps("value", "限制项", "no_uninstall_apps", "从设备实际可见的全表里选",
            UserRestrictions.keys, UserRestrictions.labels)
    }
    private val SHELL_FLAGS_P = ps(
        "flags", "pm install 短参数", "-r -t -g",
        "-r 覆盖 / -t 测试包 / -g 自动授权 / -d 降级 / --install-from-adb / --disable-verification / --bypass-low-target-sdk-block"
    )
    private val SESSION_ID_P = ps("value", "sessionId", "", "用「列出安装会话」查")
    private val UID_P = ps("uid", "应用 UID", "10123", "dumpsys package <包名> 里的 userId；也可用「按包名查 UID」能力")
    private val PKGS_P = ps("pkgs", "包名列表", "com.example.app", "逗号分隔；工作资料/分身用 150:包名 形式")
    private val WIFI_ID_P = ps("value", "Wi-Fi 网络 ID", "0", "cmd netpolicy list wifi-networks 查 ID")

    /** 批量包名：单引号包住，逗号分隔，由 shell 的 tr/grep/xargs 展开；注入字符被过滤掉 */
    private fun PKGLIST(a: Map<String, String>) = q(a["pkgs"].orEmpty())
    /** 包名列表 → 逐包执行 cmd connectivity（chain3） */
    private fun chain3Batch(a: Map<String, String>, enabled: String): String =
        "echo ${PKGLIST(a)} | tr ',' '\\n' | grep -E '^[A-Za-z0-9_.:]+' | " +
            "xargs -n1 -I{} cmd connectivity set-package-networking-enabled $enabled {}"
    /** 用户安装应用列表 → 逐包执行（白名单模式用） */
    private fun chain3AllUser(enabled: String): String =
        "pm list packages -3 | cut -d: -f2 | grep -E '^[A-Za-z0-9_.]+' | " +
            "xargs -n1 -I{} cmd connectivity set-package-networking-enabled $enabled {}"

    /**
     * root 下按 UID 插/删 fw_* 链规则。
     * 用 Kotlin 拼完整命令（不出现 shell 变量），避免模板插值把 $ 吃掉；
     * 添加时先 -D 再 -I，保证重复执行不会堆出重复规则。
     */
    private fun fwUid(a: Map<String, String>, add: Boolean): String {
        val u = a["uid"].orEmpty().filter { it.isDigit() }
        if (u.isEmpty()) return "echo 'UID 为空或非数字，拒绝执行'"
        val cmds = mutableListOf<String>()
        for (bin in listOf("iptables", "ip6tables")) {
            for (c in listOf("fw_INPUT", "fw_OUTPUT", "fw_FORWARD")) {
                if (add) cmds += "$bin -D $c -m owner --uid-owner $u -j DROP 2>/dev/null"
                cmds += "$bin -${if (add) "I" else "D"} $c -m owner --uid-owner $u -j DROP"
            }
        }
        cmds += "echo '--- fw_OUTPUT 当前规则 ---'"
        cmds += "iptables -S fw_OUTPUT | grep -- '--uid-owner $u' || echo '(无)'"
        return cmds.joinToString("; ")
    }
    /** 把限制键固定成只读中文标签，一键能力不必让用户记字符串 */
    private fun fixedRestriction(key: String, label: String) = VALUE_P.copy(
        default = key, options = listOf(key), labels = listOf(label),
        hint = "系统级用户限制；开 / 关由上面的「开关」决定"
    )

    // 命令模板里避免嵌套引号，统一走这些取值函数
    private fun V(a: Map<String, String>) = p(a, "value")
    private fun PKG(a: Map<String, String>) = p(a, "pkg")
    private fun COMP(a: Map<String, String>) = p(a, "comp")
    private fun PERM(a: Map<String, String>) = p(a, "perm")
    private fun KEY(a: Map<String, String>) = p(a, "key")
    private fun TEXT(a: Map<String, String>) = p(a, "text")
    private fun N(a: Map<String, String>) = p(a, "n")
    private fun UID(a: Map<String, String>) = p(a, "uid")
    private fun APK(a: Map<String, String>) = p(a, "apk")
    /** pm install 的短参数必须裸拼，但先过白名单，杜绝命令注入 */
    private fun RFLAGS(a: Map<String, String>) = OwnerInstaller.shellFlags(a["flags"].orEmpty())
    private fun MODE(a: Map<String, String>) = p(a, "mode")
    private fun HOST(a: Map<String, String>) = p(a, "host")
    private fun PORT(a: Map<String, String>) = p(a, "port")
    private fun CODE(a: Map<String, String>) = p(a, "code")
    private fun STATE(a: Map<String, String>) = p(a, "state")
    private fun ACTION(a: Map<String, String>) = p(a, "action")
    private fun ON(a: Map<String, String>) = p(a, "on")
    private fun X1(a: Map<String, String>) = p(a, "x1")
    private fun Y1(a: Map<String, String>) = p(a, "y1")
    private fun X2(a: Map<String, String>) = p(a, "x2")
    private fun Y2(a: Map<String, String>) = p(a, "y2")
    private fun DUR(a: Map<String, String>) = p(a, "duration")

    // 裸值：用于需要不带引号的 shell 参数（文件名、数值、属性名等）
    private fun RPKG(a: Map<String, String>) = a["pkg"].orEmpty()
    private fun RV(a: Map<String, String>) = a["value"].orEmpty()
    private fun RKEY(a: Map<String, String>) = a["key"].orEmpty()
    private fun RTEXT(a: Map<String, String>) = a["text"].orEmpty()
    private fun RX1(a: Map<String, String>) = a["x1"].orEmpty()
    private fun RY1(a: Map<String, String>) = a["y1"].orEmpty()
    private fun RX2(a: Map<String, String>) = a["x2"].orEmpty()
    private fun RY2(a: Map<String, String>) = a["y2"].orEmpty()
    private fun RDUR(a: Map<String, String>) = a["duration"].orEmpty()

    private fun MutableList<Capability>.cap(
        id: String, group: String, title: String, desc: String,
        backends: List<Backend>,
        risk: Risk = Risk.LOW,
        params: List<ParamSpec> = emptyList(),
        cmd: ((Map<String, String>) -> String)? = null,
        secureKey: String? = null,
        sdk: String? = null,
        note: String = "",
        transform: ((String) -> String)? = null,
        rootCmd: ((Map<String, String>) -> String)? = null,
        timeoutSec: Long = 20,
        min: Identity = when {
            backends == SDK -> Identity.SDK
            backends.contains(Backend.SETTINGS) -> Identity.SETTINGS
            backends.contains(Backend.ACCESSIBILITY) -> Identity.ACCESSIBILITY
            backends.contains(Backend.NOTIF) -> Identity.NOTIF
            backends.contains(Backend.ADMIN) -> Identity.ADMIN
            backends.contains(Backend.DHIZUKU) -> Identity.DHIZUKU
            backends.contains(Backend.SHIZUKU) -> Identity.SHIZUKU
            else -> Identity.ROOT
        }
    ) {
        add(Capability(id, group, title, desc, backends, min, risk, params, cmd, secureKey, sdk, note, transform, rootCmd, timeoutSec))
    }

    val all: List<Capability> = buildList {

        // ==================== 1. 应用包管理 ====================
        val G1 = "应用包管理"
        cap("app.list", G1, "列出全部包（含路径）", "pm list packages -f，能看到 APK 实际位置", SHELL,
            cmd = { "pm list packages -f" })
        cap("app.list_user", G1, "列出用户安装的包", "pm list packages -3", SHELL,
            cmd = { "pm list packages -3" })
        cap("app.list_system", G1, "列出系统包", "pm list packages -s", SHELL,
            cmd = { "pm list packages -s" })
        cap("app.list_disabled", G1, "列出被禁用的包", "pm list packages -d", SHELL,
            cmd = { "pm list packages -d" })
        cap("app.info", G1, "查看包完整信息", "dumpsys package，含签名、权限、组件、版本", SHELL,
            params = listOf(PKG_P), cmd = { "dumpsys package ${PKG(it)}" })
        cap("app.path", G1, "查询 APK 路径", "pm path，提取 APK 的第一步", SHELL,
            params = listOf(PKG_P), cmd = { "pm path ${PKG(it)}" })
        cap("app.extract", G1, "提取 APK 到 Download", "把 base.apk 复制到公共目录（部分 ROM 的 shell 无权读取 /data/app）", SHELL,
            risk = Risk.MEDIUM, params = listOf(PKG_P),
            cmd = { "pm path ${PKG(it)} | head -n 1 | cut -d: -f2 | xargs -I{} cp {} /sdcard/Download/${PKG(it)}.apk && echo saved" },
            note = "若报 Permission denied，请改用 root 后端或在应用详情页手动提取。")
        cap("app.uninstall_ui", G1, "卸载应用（用户确认）", "普通应用唯一合规路径：跳系统卸载页", SDK,
            params = listOf(PKG_P), sdk = "intent.uninstall")
        cap("app.uninstall_silent", G1, "静默卸载应用", "pm uninstall --user 0，需要 shell / DO / root", SHELL,
            risk = Risk.HIGH, params = listOf(PKG_P),
            cmd = { "pm uninstall --user 0 ${PKG(it)}" })
        cap("app.uninstall_keep_data", G1, "卸载但保留数据", "pm uninstall -k（仅部分版本支持）", SHELL,
            risk = Risk.HIGH, params = listOf(PKG_P),
            cmd = { "pm uninstall -k --user 0 ${PKG(it)}" },
            note = "Android 10+ 多数 ROM 已忽略 -k。")
        cap("app.install_ui", G1, "安装 APK（用户确认）", "跳安装页，普通应用无法静默安装", SDK,
            params = listOf(APK_P), sdk = "intent.install")
        cap("app.install_silent", G1, "静默安装 APK", "pm install -r -g；签名/来源校验仍由系统执行", SHELL,
            risk = Risk.HIGH, params = listOf(APK_P),
            cmd = { "pm install -r -g ${APK(it)}" },
            note = "部分厂商 ROM 会强制弹安装界面；-g 自动授予运行时权限。")
        cap("app.install_existing", G1, "恢复已卸载的系统应用", "pm install-existing，用于恢复被 disable-user 的系统包", SHELL,
            params = listOf(PKG_P), cmd = { "pm install-existing ${PKG(it)}" })
        cap("app.force_stop", G1, "强行停止应用", "am force-stop，等价于设置里的「强制停止」", SHELL,
            risk = Risk.MEDIUM, params = listOf(PKG_P),
            cmd = { "am force-stop ${PKG(it)}" },
            note = "Android 14 起普通应用 killBackgroundProcesses 只能影响自身；shell 的 force-stop 不受此限。")
        cap("app.clear", G1, "清除应用数据", "pm clear，会删掉账号、配置与数据库", SHELL,
            risk = Risk.HIGH, params = listOf(PKG_P), cmd = { "pm clear ${PKG(it)}" })
        cap("app.disable_user", G1, "禁用应用（整包）", "pm disable-user，图标从启动器消失", SHELL,
            risk = Risk.MEDIUM, params = listOf(PKG_P), cmd = { "pm disable-user --user 0 ${PKG(it)}" })
        cap("app.enable", G1, "启用应用", "pm enable", SHELL,
            params = listOf(PKG_P), cmd = { "pm enable --user 0 ${PKG(it)}" })
        cap("app.hide", G1, "隐藏 / 取消隐藏应用", "pm hide / pm unhide，不卸载但不可见", SHELL,
            params = listOf(PKG_P, ON_P),
            cmd = { a -> val verb = if (a["on"] == "true") "hide" else "unhide"; "pm $verb ${PKG(a)}" },
            note = "命令里的 on=true 表示隐藏；已启动的用户会话可能需要额外 --user 参数。")
        cap("app.suspend", G1, "挂起 / 解挂应用", "pm suspend / unsuspend，冻结后台且图标置灰", SHELL,
            risk = Risk.MEDIUM, params = listOf(PKG_P, ON_P),
            cmd = { a -> val verb = if (a["on"] == "true") "suspend" else "unsuspend"; "pm $verb ${PKG(a)}" })
        cap("app.set_install_location", G1, "设置默认安装位置", "pm set-install-location 0=自动 1=内部 2=外部", SHELL,
            params = listOf(MODE_P.copy(default = "0", options = listOf("0", "1", "2"))),
            cmd = { "pm set-install-location ${MODE(it)}" })
        cap("app.get_install_location", G1, "查询安装位置", "pm get-install-location", SHELL,
            cmd = { "pm get-install-location" })
        cap("app.trim_caches", G1, "请求全局回收缓存", "pm trim-caches（是否生效由系统决定）", SHELL,
            params = listOf(N_P.copy(default = "10000000000")),
            cmd = { "pm trim-caches ${N(it)}" })
        cap("app.default_home", G1, "设置默认桌面", "cmd role add-role-holder ... HOME", SHELL,
            risk = Risk.HIGH, params = listOf(PKG_P),
            cmd = { "cmd role add-role-holder --user 0 android.app.role.HOME ${PKG(it)}" })
        cap("app.default_dialer", G1, "设置默认拨号", "cmd role add-role-holder ... DIALER", SHELL,
            params = listOf(PKG_P), cmd = { "cmd role add-role-holder --user 0 android.app.role.DIALER ${PKG(it)}" })
        cap("app.default_sms", G1, "设置默认短信", "cmd role add-role-holder ... SMS", SHELL,
            params = listOf(PKG_P), cmd = { "cmd role add-role-holder --user 0 android.app.role.SMS ${PKG(it)}" })
        cap("app.default_browser", G1, "设置默认浏览器", "cmd role add-role-holder ... BROWSER", SHELL,
            params = listOf(PKG_P), cmd = { "cmd role add-role-holder --user 0 android.app.role.BROWSER ${PKG(it)}" })
        cap("app.app_links", G1, "设置应用链接验证", "pm set-app-links，控制域名归属", SHELL,
            params = listOf(PKG_P, MODE_P.copy(default = "2")),
            cmd = { "pm set-app-links --package ${PKG(it)} ${MODE(it)} ${HOST(it)}" })
        cap("app.role_holders", G1, "查询当前默认应用", "cmd role holders", SHELL,
            cmd = { "cmd role holders android.app.role.HOME; cmd role holders android.app.role.DIALER; cmd role holders android.app.role.SMS" })
        cap("app.details", G1, "打开应用详情页", "跳 ACTION_APPLICATION_DETAILS_SETTINGS", SDK,
            params = listOf(PKG_P), sdk = "intent.app_details")

        // ==================== 2. 组件与权限 ====================
        val G2 = "组件与权限"
        cap("comp.disable", G2, "禁用指定组件", "pm disable-user 包/组件，关掉某个 Activity / Receiver 入口", SHELL,
            params = listOf(PKG_P, COMP_P),
            cmd = { "pm disable-user --user 0 ${PKG(it)}/${COMP(it)}" })
        cap("comp.enable", G2, "启用指定组件", "pm enable 包/组件", SHELL,
            params = listOf(PKG_P, COMP_P),
            cmd = { "pm enable --user 0 ${PKG(it)}/${COMP(it)}" })
        cap("comp.toggle_sdk", G2, "开关自身组件（公开 API）", "PackageManager.setComponentEnabledSetting，仅限本包", SDK,
            params = listOf(PKG_P.copy(default = "com.hyper.toolbox"), COMP_P, STATE_P.copy(default = "disable")),
            sdk = "sdk.component_toggle",
            note = "把包名改成其他应用会抛 SecurityException，这是沙箱在起作用。")
        cap("perm.inspect", G2, "查看这个应用有哪些权限（中文清单）",
            "列出该应用声明的全部权限、是否已授予、运行时/签名级/特殊授权；不需要 shell", SDK,
            params = listOf(PKG_P), sdk = "sdk.perm_inspect",
            note = "这是回答「我到底能授予或撤销哪些权限」的入口。清单里还附了常见运行时权限里该应用未声明的，便于对照。")
        cap("perm.grant", G2, "授予运行时权限", "pm grant，绕过用户弹窗（需 shell / DO）", SHELL,
            risk = Risk.HIGH, params = listOf(PKG_P, PERM_P),
            cmd = { "pm grant ${PKG(it)} ${PERM(it)}" },
            note = "权限名请点「🔐 选择权限」：只列目标应用声明过的，未声明的 grant 会失败。")
        cap("perm.grant_state", G2, "查看某权限授予状态", "dumpsys package 里过滤该权限的 granted 字段", SHELL,
            params = listOf(PKG_P, PERM_P),
            cmd = { "dumpsys package ${PKG(it)} 2>&1 | grep -i -A3 -B1 ${PERM(it)} | head -40" })
        cap("perm.revoke", G2, "撤销运行时权限", "pm revoke", SHELL,
            params = listOf(PKG_P, PERM_P), cmd = { "pm revoke ${PKG(it)} ${PERM(it)}" })
        cap("perm.reset", G2, "重置某应用的权限决策", "pm reset-permissions -p", SHELL,
            params = listOf(PKG_P), cmd = { "pm reset-permissions -p ${PKG(it)}" })
        cap("perm.list", G2, "列出全部权限与分组", "pm list permissions -g -d", SHELL,
            cmd = { "pm list permissions -g -d" })
        cap("perm.dump", G2, "查看某应用权限状态", "dumpsys package，输出中搜索 requested / runtime permissions", SHELL,
            params = listOf(PKG_P), cmd = { "dumpsys package ${PKG(it)}" },
            note = "输出很长，建议在终端页用 | grep 过滤。")
        cap("appops.set", G2, "修改 AppOps 模式", "cmd appops set 包 操作 allow/ignore/deny/default", SHELL,
            risk = Risk.HIGH, params = listOf(PKG_P, KEY_P.copy(default = "RUN_IN_BACKGROUND"), MODE_P.copy(default = "ignore", options = listOf("allow", "ignore", "deny", "default"))),
            cmd = { "cmd appops set ${PKG(it)} ${KEY(it)} ${MODE(it)}" })
        cap("appops.get", G2, "查看 AppOps 状态", "cmd appops get", SHELL,
            params = listOf(PKG_P), cmd = { "cmd appops get ${PKG(it)}" })
        cap("appops.reset", G2, "重置 AppOps", "cmd appops reset", SHELL,
            params = listOf(PKG_P), cmd = { "cmd appops reset ${PKG(it)}" })
        cap("appops.mock_location", G2, "允许模拟位置", "appops 放开 android:mock_location", SHELL,
            risk = Risk.HIGH, params = listOf(PKG_P),
            cmd = { "appops set ${PKG(it)} android:mock_location allow" })
        cap("perm.overlay_ui", G2, "悬浮窗授权页", "SYSTEM_ALERT_WINDOW 需用户手动开", SDK,
            params = listOf(PKG_P), sdk = "intent.overlay")
        cap("perm.write_settings_ui", G2, "修改系统设置授权页", "WRITE_SETTINGS 的 AppOps 授权入口", SDK,
            params = listOf(PKG_P), sdk = "intent.manage_write_settings")
        cap("perm.notification_settings", G2, "应用通知设置", "跳应用通知渠道设置", SDK,
            params = listOf(PKG_P), sdk = "intent.notification_settings")

        // ==================== 3. 网络与连接 ====================
        val G3 = "网络与连接"
        cap("net.wifi", G3, "开关 Wi-Fi", "svc wifi enable/disable", SHELL,
            risk = Risk.MEDIUM, params = listOf(STATE_P),
            cmd = { "svc wifi ${STATE(it)}" },
            note = "Android 10+ 普通应用 WifiManager.setWifiEnabled 已失效；shell 的 svc wifi 在部分 Android 15 ROM 也会被权限控制器拒绝。")
        cap("net.wifi_status", G3, "查询 Wi-Fi 状态", "cmd wifi status / dumpsys wifi", SHELL,
            cmd = { "cmd wifi status; dumpsys wifi | head -60" },
            note = "cmd 子命令随版本变化，输出会显示实际可用项。")
        cap("net.wifi_scan_always", G3, "始终允许 Wi-Fi 扫描", "settings put global wifi_scan_always_enabled", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "1", options = listOf("0", "1"))),
            secureKey = "global:wifi_scan_always_enabled",
            cmd = { "settings put global wifi_scan_always_enabled ${V(it)}" })
        cap("net.data", G3, "开关移动数据", "svc data enable/disable", SHELL,
            risk = Risk.MEDIUM, params = listOf(STATE_P),
            cmd = { "svc data ${STATE(it)}" },
            note = "厂商/运营商 ROM 常限制 shell 的 svc data，返回 success 不代表真的关掉了。")
        cap("net.airplane", G3, "开关飞行模式", "写 airplane_mode_on 并发广播", SETTINGS_CHAIN,
            risk = Risk.MEDIUM,
            params = listOf(VALUE_P.copy(default = "1", options = listOf("0", "1"))),
            secureKey = "global:airplane_mode_on",
            cmd = { a -> val st = if (a["value"] == "1") "true" else "false"; "settings put global airplane_mode_on ${V(a)}; am broadcast -a android.intent.action.AIRPLANE_MODE --ez state $st >/dev/null; echo done" },
            note = "Android 8+ 不少 ROM 忽略 Global 表写入，需 radio 层权限；请以状态栏实际图标为准。")
        cap("net.airplane_radios", G3, "设置飞行模式排除的无线电", "airplane_mode_radios / airplane_mode_toggleable_radios", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "cell,bluetooth,wifi,nfc,wimax")),
            secureKey = "global:airplane_mode_radios",
            cmd = { "settings put global airplane_mode_radios ${V(it)}" })
        cap("net.bluetooth", G3, "开关蓝牙", "cmd bluetooth_manager enable/disable", SHELL,
            params = listOf(STATE_P),
            cmd = { a -> val verb = if (a["state"] == "enable") "enable" else "disable"; "cmd bluetooth_manager $verb" },
            note = "Android 13+ 普通应用不能静默开关蓝牙；shell 入口名称因 ROM 而异。")
        cap("net.nfc", G3, "开关 NFC", "svc nfc enable/disable", SHELL,
            params = listOf(STATE_P), cmd = { "svc nfc ${STATE(it)}" })
        cap("net.private_dns_mode", G3, "私人 DNS 模式", "private_dns_mode: off / opportunistic / hostname", SETTINGS_CHAIN,
            params = listOf(MODE_P.copy(default = "hostname", options = listOf("off", "opportunistic", "hostname"))),
            secureKey = "global:private_dns_mode",
            cmd = { "settings put global private_dns_mode ${MODE(it)}" })
        cap("net.private_dns_host", G3, "私人 DNS 主机名", "private_dns_specifier", SETTINGS_CHAIN,
            params = listOf(HOST_P.copy(default = "dns.google")),
            secureKey = "global:private_dns_specifier",
            cmd = { "settings put global private_dns_specifier ${HOST(it)}" })
        cap("net.data_roaming", G3, "数据漫游", "settings put global data_roaming", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "0", options = listOf("0", "1"))),
            secureKey = "global:data_roaming",
            cmd = { "settings put global data_roaming ${V(it)}" })
        cap("net.mobile_data_always_on", G3, "移动数据始终活跃", "mobile_data_always_on", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "1", options = listOf("0", "1"))),
            secureKey = "global:mobile_data_always_on",
            cmd = { "settings put global mobile_data_always_on ${V(it)}" })
        cap("net.tether_probe", G3, "探测热点 / 网络共享命令", "打印当前 ROM 支持的 tethering 子命令", SHELL,
            cmd = { "cmd tethering help 2>&1; cmd connectivity help 2>&1; dumpsys connectivity tethering 2>&1 | head -40" },
            note = "热点开关的 shell 入口在 AOSP / 各厂商差异极大，先探测再在终端页按实际子命令执行。")
        cap("net.netpolicy_bg", G3, "后台流量限制总开关", "cmd netpolicy set restrict-background", SHELL,
            params = listOf(ON_P),
            cmd = { "cmd netpolicy set restrict-background ${ON(it)}" })
        cap("net.netpolicy_probe", G3, "网络策略命令探测", "cmd netpolicy help", SHELL,
            cmd = { "cmd netpolicy help 2>&1; cmd netpolicy list 2>&1" })
        cap("net.apn_query", G3, "查询 APN 配置", "content query telephony/carriers", SHELL,
            cmd = { "content query --uri content://telephony/carriers --projection _id:name:apn:mcc:mnc 2>&1 | head -40" },
            note = "写入 APN 需要 WRITE_APN_SETTINGS（签名权限），普通应用与 shell 常无权。")
        cap("net.apn_ui", G3, "打开 APN 设置", "跳系统 APN 页面", SDK, sdk = "intent.apn")
        cap("net.tether_ui", G3, "打开网络共享设置", "跳系统热点页面", SDK, sdk = "intent.tether")
        cap("net.wifi_panel", G3, "打开网络连接面板", "Settings.Panel.ACTION_INTERNET_CONNECTIVITY，公开 API 推荐做法", SDK,
            sdk = "intent.wifi_panel")
        cap("net.vpn_ui", G3, "打开 VPN 设置", "跳系统 VPN 页面", SDK, sdk = "intent.vpn")
        cap("net.data_usage_ui", G3, "打开流量统计", "跳系统流量页", SDK, sdk = "intent.data_usage")
        cap("net.status", G3, "网络连接状态", "dumpsys connectivity", SHELL,
            cmd = { "dumpsys connectivity | head -100" })
        cap("net.net_stats", G3, "流量统计原始数据", "dumpsys net_stats", SHELL,
            cmd = { "dumpsys net_stats | head -100" })
        cap("net.ping", G3, "Ping 测试", "ping -c 4", SHELL,
            params = listOf(HOST_P.copy(default = "223.5.5.5")), cmd = { "ping -c 4 ${HOST(it)}" })
        cap("net.ip_addr", G3, "查看网卡地址", "ip addr", SHELL, cmd = { "ip addr" })
        cap("net.ip_route", G3, "查看路由表", "ip route", SHELL, cmd = { "ip route" })
        cap("net.firewall_drop", G3, "iptables 阻断端口（root）", "按端口丢弃出站包，属于网络防火墙", ROOT_ONLY,
            risk = Risk.DANGER, params = listOf(PORT_P),
            cmd = { "iptables -A OUTPUT -p tcp --dport ${PORT(it)} -j DROP; iptables -S OUTPUT | tail -5" },
            note = "仅限你自己的测试设备；错误规则会断网，重启通常可恢复。")
        cap("net.firewall_flush", G3, "清空 OUTPUT 链（root）", "恢复防火墙规则", ROOT_ONLY,
            risk = Risk.DANGER, cmd = { "iptables -F OUTPUT; echo flushed" })
        cap("net.ip_forward", G3, "开启 IPv4 转发（root）", "sysctl net.ipv4.ip_forward", ROOT_ONLY,
            risk = Risk.HIGH, cmd = { "sysctl -w net.ipv4.ip_forward=1; sysctl net.ipv4.ip_forward" })

        // ==================== 4. 系统设置与显示 ====================
        val G4 = "系统设置与显示"
        cap("sys.brightness", G4, "屏幕亮度", "system:screen_brightness 0-255", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "128")),
            secureKey = "system:screen_brightness",
            cmd = { "settings put system screen_brightness ${V(it)}" })
        cap("sys.brightness_mode", G4, "自动亮度", "screen_brightness_mode 0=手动 1=自动", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "0", options = listOf("0", "1"))),
            secureKey = "system:screen_brightness_mode",
            cmd = { "settings put system screen_brightness_mode ${V(it)}" })
        cap("sys.screen_timeout", G4, "休眠时间", "screen_off_timeout（毫秒）", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "600000")),
            secureKey = "system:screen_off_timeout",
            cmd = { "settings put system screen_off_timeout ${V(it)}" })
        cap("sys.stay_on", G4, "充电时常亮", "stay_on_while_plugged_in 位掩码", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "7")),
            secureKey = "global:stay_on_while_plugged_in",
            cmd = { "settings put global stay_on_while_plugged_in ${V(it)}" })
        cap("sys.rotation", G4, "用户旋转偏好（不覆盖应用）",
            "写 user_rotation 0/1/2/3 —— 只是「偏好」，优先级低于 Activity 的 screenOrientation，桌面锁竖屏时不会生效",
            SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(
                default = "0",
                options = listOf("0", "1", "2", "3"),
                labels = listOf("竖屏", "横屏", "反向竖屏", "反向横屏")
            )),
            secureKey = "system:user_rotation",
            cmd = { "settings put system accelerometer_rotation 0; settings put system user_rotation ${V(it)}" },
            note = "这条不是真正的「强制」：WMS 会优先采信顶层 Activity 请求的方向。" +
                "要让连没有横屏的桌面 / 锁屏 / 系统设置也横过来，请用「全局强制方向（悬浮窗）」分组。")
        cap("sys.rotation_wm", G4, "锁用户旋转（wm 命令）",
            "cmd window user-rotation lock <0-3>，比写 Settings 表更可靠，但仍不覆盖应用显式方向请求", SHELL,
            params = listOf(VALUE_P.copy(
                default = "0",
                options = listOf("0", "1", "2", "3"),
                labels = listOf("竖屏", "横屏", "反向竖屏", "反向横屏")
            )),
            cmd = { "cmd window user-rotation lock ${RV(it)}" },
            note = "Android 12+ 可用；配合 cmd window fixed-to-user-rotation enabled / " +
                "set-ignore-orientation-request true 才能无视应用请求，这两条需要 shell 身份。")
        cap("sys.rotation_ignore", G4, "无视应用方向请求（wm）",
            "cmd window fixed-to-user-rotation enabled + set-ignore-orientation-request true，让 WMS 不采信应用方向", SHELL,
            risk = Risk.MEDIUM,
            cmd = { "cmd window fixed-to-user-rotation enabled; cmd window set-ignore-orientation-request true; echo done" },
            note = "这是 shell 层的全局强制；无 adb / Shizuku 时用悬浮窗方案更省事。")
        cap("sys.rotation_restore", G4, "恢复系统方向决策（wm）",
            "解冻旋转、恢复 fixed-to-user-rotation 默认、取消忽略应用方向", SHELL,
            cmd = { "cmd window user-rotation free; cmd window fixed-to-user-rotation default; " +
                "cmd window set-ignore-orientation-request false; echo done" })
        cap("sys.auto_rotate", G4, "自动旋转", "accelerometer_rotation（0 关 / 1 开）", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(
                default = "1", options = listOf("0", "1"),
                labels = listOf("关闭自动旋转", "开启自动旋转")
            )),
            secureKey = "system:accelerometer_rotation",
            cmd = { "settings put system accelerometer_rotation ${RV(it)}" })
        cap("sys.font_scale", G4, "字体缩放", "system:font_scale", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "1.0")),
            secureKey = "system:font_scale",
            cmd = { "settings put system font_scale ${V(it)}" })
        cap("sys.anim_scale", G4, "三个动画速度", "window/transition/animator duration scale，0 即关闭动画", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "0.5")),
            secureKey = "global:window_animation_scale",
            cmd = { "settings put global window_animation_scale ${V(it)}; settings put global transition_animation_scale ${V(it)}; settings put global animator_duration_scale ${V(it)}" })
        cap("sys.developer_flag", G4, "开发者选项开关位", "development_settings_enabled（不保证能真正打开开发者选项）", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "1", options = listOf("0", "1"))),
            secureKey = "global:development_settings_enabled",
            cmd = { "settings put global development_settings_enabled ${V(it)}" },
            note = "Android 15 上这个 key 常不生效，仍需在「关于手机」连点版本号。")
        cap("sys.adb_enabled", G4, "ADB 开关位", "global:adb_enabled，写入不代表 USB 调试真正打开", SETTINGS_CHAIN,
            risk = Risk.HIGH, params = listOf(VALUE_P.copy(default = "1", options = listOf("0", "1"))),
            secureKey = "global:adb_enabled",
            cmd = { "settings put global adb_enabled ${V(it)}" },
            note = "真机还需要用户确认 RSA 指纹；无线调试必须用户手动配对。")
        cap("sys.default_ime", G4, "切换默认输入法", "secure:default_input_method，需要 WRITE_SECURE_SETTINGS", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "com.android.inputmethod.latin/.LatinIME")),
            secureKey = "secure:default_input_method",
            cmd = { "settings put secure default_input_method ${V(it)}" })
        cap("sys.enabled_ime", G4, "已启用输入法列表", "secure:enabled_input_methods", SETTINGS_CHAIN,
            risk = Risk.MEDIUM, params = listOf(VALUE_P),
            secureKey = "secure:enabled_input_methods",
            cmd = { "settings put secure enabled_input_methods ${V(it)}" })
        cap("sys.a11y_services", G4, "启用无障碍服务（写表）", "secure:enabled_accessibility_services，高危设置", SETTINGS_CHAIN,
            risk = Risk.HIGH, params = listOf(VALUE_P),
            secureKey = "secure:enabled_accessibility_services",
            cmd = { "settings put secure enabled_accessibility_services ${V(it)}" },
            note = "Android 14/15 对写表启用无障碍有额外校验；高级保护模式可能直接撤销。建议走用户设置。")
        cap("sys.a11y_shortcut", G4, "无障碍快捷方式目标", "secure:accessibility_shortcut_target_service", SETTINGS_CHAIN,
            params = listOf(VALUE_P),
            secureKey = "secure:accessibility_shortcut_target_service",
            cmd = { "settings put secure accessibility_shortcut_target_service ${V(it)}" })
        cap("sys.location_mode", G4, "定位模式（旧 key）", "secure:location_mode，现代版本多已迁移到 LocationManager", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "3", options = listOf("0", "1", "2", "3"))),
            secureKey = "secure:location_mode",
            cmd = { "settings put secure location_mode ${V(it)}" },
            note = "Android 10+ 常失效；请改用 cmd location 或用户设置页。")
        cap("sys.dark_mode", G4, "深色模式", "cmd uimode night yes/no", SHELL,
            params = listOf(MODE_P.copy(default = "yes", options = listOf("yes", "no", "auto"))),
            cmd = { "cmd uimode night ${MODE(it)}" })
        cap("sys.density", G4, "修改显示密度", "wm density，改错会导致界面不可用", SHELL,
            risk = Risk.HIGH, params = listOf(VALUE_P.copy(default = "420")),
            cmd = { "wm density ${V(it)}" })
        cap("sys.size", G4, "修改分辨率", "wm size WxH", SHELL,
            risk = Risk.HIGH, params = listOf(VALUE_P.copy(default = "1080x2400")),
            cmd = { "wm size ${V(it)}" })
        cap("sys.wm_reset", G4, "恢复分辨率与密度", "wm size reset && wm density reset", SHELL,
            cmd = { "wm size reset; wm density reset" })
        cap("sys.immersive", G4, "沉浸式状态栏", "policy_control immersive.full=*", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "immersive.full=*", options = listOf("immersive.full=*", "immersive.status=*", "immersive.navigation=*", "null"))),
            secureKey = "global:policy_control",
            cmd = { "settings put global policy_control '${RV(it)}'" },
            note = "传 null 可恢复；填 immersive.full=* 隐藏状态栏与导航栏。")
        cap("sys.zen", G4, "勿扰模式", "global:zen_mode 0=关 1=重要 2=全静 3=闹钟", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "0", options = listOf("0", "1", "2", "3"))),
            secureKey = "global:zen_mode",
            cmd = { "settings put global zen_mode ${V(it)}" })
        cap("sys.heads_up", G4, "悬浮通知", "heads_up_notifications_enabled", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "1", options = listOf("0", "1"))),
            secureKey = "global:heads_up_notifications_enabled",
            cmd = { "settings put global heads_up_notifications_enabled ${V(it)}" })
        cap("sys.pointer_location", G4, "显示触摸位置", "system:pointer_location（开发者选项）", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "1", options = listOf("0", "1"))),
            secureKey = "system:pointer_location",
            cmd = { "settings put system pointer_location ${V(it)}" })
        cap("sys.refresh_rate", G4, "峰值刷新率", "system:peak_refresh_rate / min_refresh_rate", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "120")),
            secureKey = "system:peak_refresh_rate",
            cmd = { "settings put system peak_refresh_rate ${V(it)}; settings put system min_refresh_rate ${V(it)}" },
            note = "是否生效取决于面板与厂商调度策略。")
        cap("sys.volume", G4, "音量键事件", "input keyevent 24=加 25=减 164=静音", SHELL,
            params = listOf(CODE_P), cmd = { "input keyevent ${CODE(it)}" })
        cap("sys.battery_fake", G4, "伪造电量（调试）", "dumpsys battery set level，仅影响显示", SHELL,
            risk = Risk.MEDIUM, params = listOf(N_P.copy(default = "100")),
            cmd = { "dumpsys battery set level ${N(it)}" })
        cap("sys.battery_reset", G4, "恢复真实电量", "dumpsys battery reset", SHELL,
            cmd = { "dumpsys battery reset" })
        cap("sys.low_power", G4, "省电模式", "global:low_power", SETTINGS_CHAIN,
            params = listOf(VALUE_P.copy(default = "1", options = listOf("0", "1"))),
            secureKey = "global:low_power",
            cmd = { "settings put global low_power ${V(it)}" })
        cap("sys.get_setting", G4, "读取任意 settings 键", "settings get table key", SHELL,
            params = listOf(MODE_P.copy(default = "global"), KEY_P.copy(default = "airplane_mode_on")),
            cmd = { "settings get ${MODE(it)} ${KEY(it)}" })
        cap("sys.put_setting", G4, "写入任意 settings 键", "settings put table key value（通用入口）", SHELL,
            risk = Risk.HIGH,
            params = listOf(MODE_P.copy(default = "global"), KEY_P, VALUE_P),
            cmd = { "settings put ${MODE(it)} ${KEY(it)} ${V(it)}; settings get ${MODE(it)} ${KEY(it)}" })
        cap("sys.display_ui", G4, "打开显示设置", "跳系统显示页", SDK, sdk = "intent.display")
        cap("sys.location_ui", G4, "打开位置设置", "跳系统定位页", SDK, sdk = "intent.location")
        cap("sys.bluetooth_ui", G4, "打开蓝牙设置", "跳系统蓝牙页", SDK, sdk = "intent.bluetooth")
        cap("sys.nfc_ui", G4, "打开 NFC 设置", "跳系统 NFC 页", SDK, sdk = "intent.nfc")
        cap("sys.airplane_ui", G4, "打开飞行模式设置", "跳系统飞行模式页", SDK, sdk = "intent.airplane")
        cap("sys.developer_ui", G4, "打开开发者选项", "无线调试、Shizuku 激活入口", SDK, sdk = "intent.developer")

        // ==================== 5. 设备管理员（Device Admin） ====================
        val G5 = "设备管理员 Admin"
        cap("admin.lock", G5, "立即锁屏", "DevicePolicyManager.lockNow()", ADMIN, sdk = "admin.lock")
        cap("admin.camera", G5, "禁用 / 恢复相机", "setCameraDisabled", ADMIN,
            risk = Risk.HIGH, params = listOf(ON_P), sdk = "admin.camera")
        cap("admin.password", G5, "重置锁屏密码", "resetPassword（Android 8+ 通常只有 DO 能成功）", ADMIN,
            risk = Risk.DANGER, params = listOf(VALUE_P), sdk = "admin.password")
        cap("admin.pw_quality", G5, "设置密码复杂度策略", "PASSWORD_QUALITY_COMPLEX", ADMIN, sdk = "admin.pw_quality")
        cap("admin.pw_length", G5, "最小密码长度", "setPasswordMinimumLength", ADMIN,
            params = listOf(N_P.copy(default = "6")), sdk = "admin.pw_length")
        cap("admin.max_fail", G5, "失败次数后擦除", "setMaximumFailedPasswordsForWipe", ADMIN,
            risk = Risk.DANGER, params = listOf(N_P.copy(default = "10")), sdk = "admin.max_fail")
        cap("admin.keyguard", G5, "限制锁屏功能", "setKeyguardDisabledFeatures", ADMIN, sdk = "admin.keyguard")
        cap("admin.encrypt", G5, "查询存储加密状态", "getStorageEncryptionStatus", ADMIN, sdk = "admin.encrypt")
        cap("admin.wipe", G5, "擦除设备数据（危险）", "wipeData(0)，不可逆", ADMIN,
            risk = Risk.DANGER, sdk = "admin.wipe",
            note = "仅用于你自己可恢复的测试设备；界面会二次确认。")
        cap("admin.activate_ui", G5, "打开设备管理员设置", "用户需手动激活本应用", SDK, sdk = "intent.device_admin")

        // ==================== 6. Device Owner / Dhizuku 策略 ====================
        val G6 = "Device Owner / Dhizuku"
        cap("dpm.lock", G6, "DO 立即锁屏", "lockNow()", DPM, sdk = "dpm.lock")
        cap("dpm.wipe", G6, "DO 擦除数据（危险）", "wipeData(0)", DPM, risk = Risk.DANGER, sdk = "dpm.wipe")
        cap("dpm.camera", G6, "禁用相机", "setCameraDisabled", DPM, params = listOf(ON_P, ADMIN_P), sdk = "dpm.camera")
        cap("dpm.screen_capture", G6, "禁止截屏", "setScreenCaptureDisabled", DPM, params = listOf(ON_P, ADMIN_P), sdk = "dpm.screen_capture")
        cap("dpm.statusbar", G6, "禁用状态栏", "setStatusBarDisabled（部分版本已弃用）", DPM, params = listOf(ON_P, ADMIN_P), sdk = "dpm.statusbar")
        cap("dpm.hide_app", G6, "隐藏应用", "setApplicationHidden，工作资料里更常用", DPM,
            risk = Risk.HIGH, params = listOf(PKG_P, ON_P, ADMIN_P), sdk = "dpm.hide_app")
        cap("dpm.block_uninstall", G6, "禁止卸载应用", "setUninstallBlocked", DPM,
            params = listOf(PKG_P, ON_P, ADMIN_P), sdk = "dpm.block_uninstall")
        cap("dpm.suspend_app", G6, "挂起应用", "setPackagesSuspended", DPM,
            params = listOf(PKG_P, ON_P, ADMIN_P), sdk = "dpm.suspend_app")
        cap("dpm.add_restriction", G6, "添加用户限制", "addUserRestriction，如 DISALLOW_INSTALL_APPS / DISALLOW_USB_FILE_TRANSFER", DPM,
            risk = Risk.HIGH, params = listOf(VALUE_P.copy(default = "no_install_apps"), ADMIN_P),
            sdk = "dpm.add_restriction",
            note = "取值是 UserManager 的常量字符串，例如 no_install_apps、no_usb_file_transfer、no_config_wifi。")
        cap("dpm.clear_restriction", G6, "清除用户限制", "clearUserRestriction", DPM,
            params = listOf(VALUE_P.copy(default = "no_install_apps"), ADMIN_P), sdk = "dpm.clear_restriction")
        cap("dpm.global_setting", G6, "DO 写 Global 设置", "setGlobalSetting，绕过普通应用权限", DPM,
            params = listOf(KEY_P.copy(default = "adb_enabled"), VALUE_P.copy(default = "1"), ADMIN_P),
            sdk = "dpm.global_setting")
        cap("dpm.secure_setting", G6, "DO 写 Secure 设置", "setSecureSetting", DPM,
            params = listOf(KEY_P, VALUE_P, ADMIN_P), sdk = "dpm.secure_setting")
        cap("dpm.locktask", G6, "锁定任务（Kiosk）", "setLockTaskPackages", DPM,
            risk = Risk.HIGH, params = listOf(PKG_P, ADMIN_P), sdk = "dpm.locktask")
        cap("dpm.always_vpn", G6, "始终开启 VPN", "setAlwaysOnVpnPackage", DPM,
            params = listOf(PKG_P, ON_P, ADMIN_P), sdk = "dpm.always_vpn")
        cap("dpm.network_logging", G6, "网络日志", "setNetworkLoggingEnabled（企业遥测）", DPM,
            params = listOf(ON_P, ADMIN_P), sdk = "dpm.network_logging")
        cap("dpm.account_disable", G6, "禁用某类账号", "setAccountManagementDisabled", DPM,
            params = listOf(VALUE_P, ON_P, ADMIN_P), sdk = "dpm.account_disable")
        cap("dpm.auto_time", G6, "强制自动时间", "setAutoTimeRequired（已弃用）", DPM,
            params = listOf(ON_P, ADMIN_P), sdk = "dpm.auto_time")
        cap("dpm.pw_quality", G6, "密码质量策略", "setPasswordQuality COMPLEX", DPM, params = listOf(ADMIN_P), sdk = "dpm.pw_quality")
        cap("dpm.pw_length", G6, "最小密码长度", "setPasswordMinimumLength", DPM,
            params = listOf(N_P.copy(default = "6"), ADMIN_P), sdk = "dpm.pw_length")
        cap("dpm.max_fail", G6, "失败擦除次数", "setMaximumFailedPasswordsForWipe", DPM,
            params = listOf(N_P.copy(default = "10"), ADMIN_P), sdk = "dpm.max_fail")
        cap("dpm.lock_screen_info", G6, "锁屏机主信息", "setDeviceOwnerLockScreenInfo", DPM,
            params = listOf(TEXT_P.copy(default = "测试设备"), ADMIN_P), sdk = "dpm.lock_screen_info")
        cap("dpm.org_name", G6, "组织名称", "setOrganizationName", DPM,
            params = listOf(TEXT_P, ADMIN_P), sdk = "dpm.org_name")
        cap("dpm.permission_grant", G6, "强制授予权限", "setPermissionGrantState GRANTED", DPM,
            params = listOf(PKG_P, VALUE_P.copy(default = "android.permission.CAMERA"), ADMIN_P),
            sdk = "dpm.permission_grant")
        cap("dpm.app_restriction", G6, "写入应用限制", "setApplicationRestrictions", DPM,
            params = listOf(PKG_P, KEY_P, VALUE_P, ADMIN_P), sdk = "dpm.app_restriction")
        cap("dpm.permitted_ime", G6, "输入法白名单", "setPermittedInputMethods", DPM,
            params = listOf(VALUE_P, ADMIN_P), sdk = "dpm.permitted_ime")
        cap("dpm.permitted_a11y", G6, "无障碍服务白名单", "setPermittedAccessibilityServices", DPM,
            params = listOf(VALUE_P, ADMIN_P), sdk = "dpm.permitted_a11y")
        cap("dpm.mute_volume", G6, "主音量静音", "setMasterVolumeMuted", DPM,
            params = listOf(ON_P, ADMIN_P), sdk = "dpm.mute_volume")
        cap("dpm.keyguard", G6, "限制锁屏功能", "setKeyguardDisabledFeatures", DPM,
            params = listOf(ADMIN_P), sdk = "dpm.keyguard")
        cap("dpm.bt_sharing", G6, "禁用蓝牙联系人共享", "setBluetoothContactSharingDisabled", DPM,
            params = listOf(ON_P, ADMIN_P), sdk = "dpm.bt_sharing")

        // ==================== v65：主动放弃设备所有者（正式版自救出口） ====================
        // 用户点名：debug 版能用 adb 关 DO，正式版去掉 debug 后命令行可能被拒、系统设置又没有 DO 取消入口，
        // 只剩 root 删配置文件。DPM 规定 clearDeviceOwnerApp 只能由该 pkg 自己调用 —— 本应用正是 DO 时
        // 从本进程调用是合法路径。SDK 后端始终可用，即使不是 DO 也能跑出「无权」的诚实结论。
        val RELEASE_MODE_P = ps(
            "mode", "放弃范围", "auto", "auto=释放本应用持有的全部；也可指定 device_owner / profile_owner / admin",
            listOf("auto", "device_owner", "profile_owner", "admin"),
            listOf("auto（本应用持有的全部）", "仅 Device Owner", "仅 Profile Owner", "仅设备管理员")
        )
        cap("dpm.owner_status", G6, "★ 查看本应用设备身份（只读）",
            "isDeviceOwnerApp / isProfileOwnerApp / isAdminActive + 可放弃路径说明", SDK,
            sdk = "sdk.owner_status", timeoutSec = 15,
            note = "只读。先看清楚本应用到底是不是 DO 再谈放弃；若 owner 是 Dhizuku，这里会说明要去 Dhizuku 里撤销。")
        cap("dpm.owner_release", G6, "★ 主动放弃设备所有者 / 管理员（自救）",
            "clearDeviceOwnerApp / clearProfileOwner / removeActiveAdmin，逐项回读", SDK,
            risk = Risk.DANGER, params = listOf(RELEASE_MODE_P), sdk = "sdk.owner_release", timeoutSec = 30,
            note = "⚠ 放弃后 DO 策略（密码质量 / 应用隐藏 / 用户限制 / 默认安装器等）随所有权一起失效，" +
                "本工具箱 DO 类能力需重新设置 DO 才能用。只动本应用自己的身份，不碰别人应用的 owner。" +
                "正式版非 debuggable 时 adb dpm clear-device-owner 可能被拒，这条应用内路径不需要 root / adb / debug。")

        // ==================== 7. 电池与性能 ====================
        val G7 = "电池与性能"
        cap("perf.doze_whitelist", G7, "加入 Doze 白名单", "cmd deviceidle whitelist +包", SHELL,
            params = listOf(PKG_P), cmd = { "cmd deviceidle whitelist +${RPKG(it)}" })
        cap("perf.doze_unwhitelist", G7, "移出 Doze 白名单", "cmd deviceidle whitelist -包", SHELL,
            params = listOf(PKG_P), cmd = { "cmd deviceidle whitelist -${RPKG(it)}" })
        cap("perf.doze_list", G7, "查看 Doze 白名单", "cmd deviceidle whitelist", SHELL,
            cmd = { "cmd deviceidle whitelist" })
        cap("perf.doze_force", G7, "强制进入 Doze", "dumpsys deviceidle force-idle（调试用）", SHELL,
            cmd = { "dumpsys deviceidle force-idle; dumpsys deviceidle enabled" })
        cap("perf.doze_unforce", G7, "退出强制 Doze", "dumpsys deviceidle unforce", SHELL,
            cmd = { "dumpsys deviceidle unforce" })
        cap("perf.standby_bucket", G7, "设置待机分桶", "am set-standby-bucket，影响后台配额", SHELL,
            params = listOf(PKG_P, MODE_P.copy(default = "active", options = listOf("active", "working_set", "frequent", "rare", "restricted"))),
            cmd = { "am set-standby-bucket ${PKG(it)} ${MODE(it)}" })
        cap("perf.standby_query", G7, "查询待机分桶", "am get-standby-bucket", SHELL,
            params = listOf(PKG_P), cmd = { "am get-standby-bucket ${PKG(it)}" })
        cap("perf.background_restrict", G7, "限制后台运行", "cmd appops set RUN_IN_BACKGROUND ignore", SHELL,
            params = listOf(PKG_P), cmd = { "cmd appops set ${PKG(it)} RUN_IN_BACKGROUND ignore" })
        cap("perf.kill", G7, "结束应用进程", "am kill（系统可能立刻拉回）", SHELL,
            params = listOf(PKG_P), cmd = { "am kill ${PKG(it)}" })
        cap("perf.kill_all", G7, "结束全部后台进程", "am kill-all", SHELL,
            risk = Risk.HIGH, cmd = { "am kill-all" })
        cap("perf.kill_self_sdk", G7, "请求回收自身后台进程", "killBackgroundProcesses（Android 14 起仅限自身）", SDK,
            sdk = "sdk.kill_self_bg")
        cap("perf.meminfo", G7, "内存占用", "dumpsys meminfo", SHELL, cmd = { "dumpsys meminfo | head -60" })
        cap("perf.cpuinfo", G7, "CPU 占用", "dumpsys cpuinfo", SHELL, cmd = { "dumpsys cpuinfo" })
        cap("perf.battery", G7, "电池状态", "dumpsys battery", SHELL, cmd = { "dumpsys battery" })
        cap("perf.thermal", G7, "温度与散热状态", "dumpsys thermalservice", SHELL,
            cmd = { "dumpsys thermalservice 2>&1 | head -80" })
        cap("perf.gfxinfo", G7, "渲染帧统计", "dumpsys gfxinfo 包", SHELL,
            params = listOf(PKG_P), cmd = { "dumpsys gfxinfo ${PKG(it)} | head -60" })
        cap("perf.ps", G7, "进程列表", "ps -A", SHELL, cmd = { "ps -A | head -120" })
        cap("perf.battery_ui", G7, "打开电池优化设置", "跳系统电池页", SDK, sdk = "intent.battery")
        cap("perf.monitor", G7, "启动常驻监控服务", "前台服务（Android 15 需用户在前台触发）", SDK,
            sdk = "sdk.monitor",
            note = "仅演示 Android 14/15 前台服务类型声明，不做后台偷偷保活。")

        // ==================== 8. 界面与交互 ====================
        val G8 = "界面与交互"
        cap("ui.screencap", G8, "截图到公共目录", "screencap -p，比 MediaProjection 少一次用户确认", SHELL,
            params = listOf(TEXT_P.copy(default = "/sdcard/Pictures/HT.png")),
            cmd = { "screencap -p ${RTEXT(it)} && echo saved" })
        // v48：原来这条没给 timeoutSec，吃了 cap() 的默认 20 秒 —— 录屏是阻塞命令，
        // 20 秒一到就被 destroy() 砍掉，mp4 连 moov atom 都写不完，等于「只能录 20 秒」。
        // 超时只是「最大等待」，不是录制上限：screenrecord 到 --time-limit 自己会退出。
        // 这里把上限提到 3600s（ShellLikeBackend 会 coerce 到 1..3600），并回读文件大小判成功。
        cap("ui.screenrecord", G8, "★ 录屏（等待结束）", "screenrecord --time-limit；等待上限 3600 秒", SHELL,
            risk = Risk.MEDIUM,
            params = listOf(
                N_P.copy(default = "180", label = "录制时长（秒）", hint = "1~3600；AOSP 原生 screenrecord 通常最多 180 秒，部分 ROM 放宽"),
                TEXT_P.copy(default = "/sdcard/Movies/HT.mp4")
            ),
            timeoutSec = 3600,
            cmd = { a ->
                val rawN = a["n"].orEmpty().trim()
                val n = rawN.toLongOrNull()
                val out = a["text"].orEmpty().trim().ifEmpty { "/sdcard/Movies/HT.mp4" }
                if (n == null || n !in 1..3600) {
                    "echo '✗ 录制时长须是 1~3600 秒的整数；当前填的是：$rawN'; exit 2"
                } else {
                    // v49：前台等待式也写 pid/path，让「■ 停止录屏」能精准 SIGINT，
                    // 不用退回 pkill 盲杀；用 & + wait 拿到 screenrecord 自己的 pid
                    // （exec 会把后面回读逻辑替换掉，所以不直接用 exec）。
                    val pid = "/data/local/tmp/ht_screenrecord.pid"
                    val pathF = "/data/local/tmp/ht_screenrecord.path"
                    "echo '▶ 开始录制 ${n}s → ${q(out)}'; " +
                        "echo ${q(out)} > $pathF; " +
                        "screenrecord --time-limit $n ${q(out)} 2>&1 & " +
                        "srp=\$!; echo \$srp > $pid; " +
                        "echo \"（pid=\$srp；执行中可点弹窗里的「■ 停止录屏」提前收尾）\"; " +
                        "wait \$srp; rc=\$?; " +
                        "if [ -s ${q(out)} ]; then " +
                        "  if [ \$rc -eq 0 ]; then echo '✓ 录屏完成'; " +
                        "  else echo \"○ 已主动停止（退出码 \$rc），视频已正常收尾\"; fi; " +
                        "  ls -l ${q(out)}; rm -f $pid $pathF; " +
                        "else echo \"✗ 未生成有效视频文件（退出码 \$rc，可能被系统提前截断）\"; " +
                        "  rm -f $pid $pathF; exit 3; fi"
                }
            },
            note = "超时只是「最大等待时间」，不是录制上限：screenrecord 到 --time-limit 会自己退出，Engine 已把这条上限设为 3600 秒，不再 20 秒被砍。" +
                "v49 起**执行中的弹窗里直接有「■ 停止录屏」按钮**，点一下发 SIGINT 让编码器正常写完 mp4，不用再去能力库找另一条；" +
                "主动停止（退出码 130 之类）只要文件有效就算成功，不再误报失败。" +
                "AOSP 原生 screenrecord 的 --time-limit 硬上限通常是 180 秒（vivo 等 ROM 可能放宽），填超过 180 会被它自己 clamp。" +
                "命令结束会回读文件大小，没生成有效 mp4 一律判失败，不装成功。")
        cap("ui.screenrecord_bg", G8, "★ 开始录屏（后台，随时停）", "nohup 后台跑，不阻塞能力库页面", SHELL,
            risk = Risk.MEDIUM,
            params = listOf(TEXT_P.copy(default = "/sdcard/Movies/HT-long.mp4")),
            cmd = { a ->
                val out = a["text"].orEmpty().trim().ifEmpty { "/sdcard/Movies/HT-long.mp4" }
                val pid = "/data/local/tmp/ht_screenrecord.pid"
                val pathF = "/data/local/tmp/ht_screenrecord.path"
                "if pgrep screenrecord >/dev/null 2>&1; then echo '✗ 已有 screenrecord 在运行，请先停止'; exit 2; fi; " +
                    "echo ${q(out)} > $pathF; " +
                    "nohup sh -c \"exec screenrecord --time-limit 3600 ${q(out)}\" >/dev/null 2>&1 </dev/null & " +
                    "echo \$! > $pid; " +
                    "sleep 1; " +
                    "if kill -0 \$(cat $pid) 2>/dev/null; then echo \"✓ 已后台启动，pid=\$(cat $pid)\"; echo \"输出文件：${q(out)}\"; echo '结束时执行「★ 停止录屏」'; " +
                    "else echo '✗ 后台进程没活下来（部分 ROM 会回收 shell 子进程）；改用前台录屏或终端页'; exit 3; fi"
            },
            note = "nohup + 重定向全部 fd，命令立刻返回、不占着页面；pid 和输出路径记在 /data/local/tmp/ht_screenrecord.*。" +
                "停止时发 SIGINT 让编码器正常写完 moov atom（kill -9 会得到打不开的半截文件）。" +
                "AOSP 原生 --time-limit 上限通常 180 秒，ROM 放宽才能真正长录；到点自动结束也算正常。")
        cap("ui.screenrecord_stop", G8, "★ 停止录屏（SIGINT 优雅收尾）", "kill -INT，等 3 秒后回读 mp4 大小", SHELL,
            params = listOf(TEXT_P.copy(default = "/sdcard/Movies/HT-long.mp4")),
            cmd = { a ->
                val out = a["text"].orEmpty().trim().ifEmpty { "/sdcard/Movies/HT-long.mp4" }
                val pid = "/data/local/tmp/ht_screenrecord.pid"
                val pathF = "/data/local/tmp/ht_screenrecord.path"
                "echo '▶ 请求停止录屏…'; " +
                    "p=\$(cat $pid 2>/dev/null); " +
                    "if [ -n \"\$p\" ] && kill -0 \"\$p\" 2>/dev/null; then kill -2 \"\$p\"; echo \"✓ 已向 pid \$p 发 SIGINT\"; " +
                    "else echo '（pid 文件不可用或进程已退出，回退 pkill）'; pkill -2 screenrecord 2>/dev/null || true; fi; " +
                    "sleep 3; " +
                    "f=\$(cat $pathF 2>/dev/null); if [ -z \"\$f\" ]; then f=${q(out)}; fi; " +
                    "if [ -s \"\$f\" ]; then echo \"✓ 视频已生成：\$f\"; ls -l \"\$f\"; " +
                    "else echo \"✗ 没找到有效视频：\$f\"; exit 3; fi; " +
                    "rm -f $pid $pathF"
            },
            note = "优先读后台录屏记下的 pid 发 SIGINT；pid 丢了就 pkill -2 兜底。等 3 秒让编码器收尾，再按文件实际大小判定，" +
                "空文件 / 不存在一律报失败，不装成功。在终端页手动跑的 screenrecord 这条同样能停。")
        cap("ui.keyevent", G8, "发送按键", "input keyevent，3=HOME 4=BACK 187=最近任务", SHELL,
            params = listOf(CODE_P), cmd = { "input keyevent ${CODE(it)}" })
        cap("ui.tap", G8, "点击坐标", "input tap x y", SHELL,
            params = listOf(ps("x1", "X", "540"), ps("y1", "Y", "1200")),
            cmd = { "input tap ${RX1(it)} ${RY1(it)}" })
        cap("ui.swipe", G8, "滑动", "input swipe x1 y1 x2 y2 时长ms", SHELL,
            params = listOf(ps("x1", "起点 X", "540"), ps("y1", "起点 Y", "1600"),
                ps("x2", "终点 X", "540"), ps("y2", "终点 Y", "400"),
                ps("duration", "时长 ms", "300")),
            cmd = { "input swipe ${RX1(it)} ${RY1(it)} ${RX2(it)} ${RY2(it)} ${RDUR(it)}" })
        cap("ui.text", G8, "输入文本", "input text（空格需转义，中文支持有限）", SHELL,
            params = listOf(TEXT_P), cmd = { "input text ${TEXT(it)}" })
        cap("ui.ui_dump", G8, "导出界面节点 XML", "uiautomator dump，分析控件 id 与文本", SHELL,
            cmd = { "uiautomator dump /sdcard/window.xml >/dev/null 2>&1; cat /sdcard/window.xml | head -c 8000" })
        cap("ui.statusbar_expand", G8, "展开通知栏", "cmd statusbar expand-notifications", SHELL,
            cmd = { "cmd statusbar expand-notifications" })
        cap("ui.statusbar_collapse", G8, "收起通知栏", "cmd statusbar collapse", SHELL,
            cmd = { "cmd statusbar collapse" })
        cap("ui.dismiss_keyguard", G8, "解除锁屏（无密码时）", "wm dismiss-keyguard", SHELL,
            cmd = { "wm dismiss-keyguard" })
        cap("ui.split_screen", G8, "进入分屏 / 最近任务", "KEYCODE_APP_SWITCH，再手动选分屏", SHELL,
            cmd = { "input keyevent 187" })
        cap("ui.toast", G8, "弹出 Toast", "纯 SDK，无需任何权限", SDK,
            params = listOf(TEXT_P.copy(default = "满血工具箱")), sdk = "sdk.toast")
        cap("ui.vibrate", G8, "振动", "Vibrator 公开 API", SDK,
            params = listOf(ps("ms", "时长 ms", "200")), sdk = "sdk.vibrate")
        cap("ui.clipboard", G8, "写入剪贴板", "ClipboardManager（Android 13+ 后台读取受限）", SDK,
            params = listOf(TEXT_P), sdk = "sdk.clipboard")
        cap("ui.notification", G8, "发送测试通知", "需 POST_NOTIFICATIONS（Android 13+）", SDK,
            params = listOf(TEXT_P.copy(default = "来自满血工具箱")), sdk = "sdk.notification")
        cap("ui.overlay_ui", G8, "悬浮窗授权页", "SYSTEM_ALERT_WINDOW 跳设置", SDK,
            params = listOf(PKG_P), sdk = "intent.overlay")

        // ==================== 9. 自动化与无障碍 ====================
        val G9 = "自动化与无障碍"
        cap("a11y.global", G9, "全局动作", "HOME / BACK / 最近任务 / 通知栏 / 锁屏 / 截图", A11Y,
            params = listOf(ACTION_P), sdk = "a11y.global")
        cap("a11y.tap", G9, "无障碍点击", "dispatchGesture 单击", A11Y,
            params = listOf(ps("x1", "X", "540"), ps("y1", "Y", "1200"), ps("duration", "时长 ms", "80")),
            sdk = "a11y.tap")
        cap("a11y.longpress", G9, "长按", "dispatchGesture 长按", A11Y,
            params = listOf(ps("x1", "X", "540"), ps("y1", "Y", "1200")), sdk = "a11y.longpress")
        cap("a11y.swipe", G9, "无障碍滑动", "dispatchGesture 线性滑动", A11Y,
            params = listOf(ps("x1", "起点 X", "540"), ps("y1", "起点 Y", "1600"),
                ps("x2", "终点 X", "540"), ps("y2", "终点 Y", "400"),
                ps("duration", "时长 ms", "300")),
            sdk = "a11y.swipe")
        cap("a11y.click_text", G9, "按文本点击节点", "语义点击，界面改版即失效", A11Y,
            params = listOf(TEXT_P.copy(default = "确定")), sdk = "a11y.click_text")
        cap("a11y.input_text", G9, "向焦点输入框写文本", "ACTION_SET_TEXT", A11Y,
            params = listOf(TEXT_P), sdk = "a11y.input_text")
        cap("a11y.dump", G9, "查看界面节点树", "递归打印 className / id / text / 可点击性", A11Y,
            sdk = "a11y.dump")
        cap("a11y.enable_ui", G9, "打开无障碍设置", "必须由用户手动启用", SDK,
            sdk = "intent.accessibility")
        cap("a11y.notification_ui", G9, "打开通知使用权设置", "NotificationListener 需用户授权", SDK,
            sdk = "intent.notification_listener")
        cap("a11y.usage_ui", G9, "打开使用情况访问设置", "UsageStats 需用户授权", SDK,
            sdk = "intent.usage_access")

        // ==================== 10. 数据、账户与统计 ====================
        val G10 = "数据与账户"
        cap("data.usagestats", G10, "使用统计原始数据", "dumpsys usagestats（shell 可读）", SHELL,
            cmd = { "dumpsys usagestats | head -120" })
        cap("data.sms_query", G10, "查询短信 Provider", "content query content://sms（需读短信权限）", SHELL,
            risk = Risk.HIGH,
            cmd = { "content query --uri content://sms --projection _id:address:body --sort \"_id DESC\" 2>&1 | head -20" },
            note = "演示 ContentProvider 调用路径；无权限时 shell 也会被拒。仅限你自己的数据。")
        cap("data.contacts_query", G10, "查询联系人 Provider", "content query contacts", SHELL,
            risk = Risk.HIGH,
            cmd = { "content query --uri content://com.android.contacts/contacts --projection _id:display_name 2>&1 | head -20" })
        cap("data.calendar_query", G10, "查询日历事件", "content query calendar/events", SHELL,
            risk = Risk.HIGH,
            cmd = { "content query --uri content://com.android.calendar/events --projection _id:title:dtstart 2>&1 | head -20" })
        cap("data.calllog_query", G10, "查询通话记录", "content query call_log/calls", SHELL,
            risk = Risk.HIGH,
            cmd = { "content query --uri content://call_log/calls --projection _id:number:date 2>&1 | head -20" })
        cap("data.accounts", G10, "账户与同步状态", "dumpsys account", SHELL,
            cmd = { "dumpsys account | head -100" })
        cap("data.content_dump", G10, "ContentProvider 注册信息", "dumpsys content", SHELL,
            cmd = { "dumpsys content | head -100" })
        cap("data.notification_dump", G10, "通知与通知历史", "dumpsys notification --noredact", SHELL,
            risk = Risk.MEDIUM, cmd = { "dumpsys notification --noredact 2>&1 | head -120" })
        cap("data.logcat", G10, "读取 logcat 最近日志", "logcat -d -t N（普通应用 READ_LOGS 拿不到，shell 可）", SHELL,
            params = listOf(N_P.copy(default = "200")),
            cmd = { "logcat -d -t ${N(it)} 2>&1 | tail -${N(it)}" })

        // ==================== 11. 文件系统与底层 ====================
        val G11 = "文件系统与底层"
        cap("low.getprop", G11, "读取系统属性", "getprop / getprop key", SHELL,
            params = listOf(KEY_P), cmd = { "getprop ${RKEY(it)}" })
        cap("low.setprop", G11, "修改系统属性（root）", "setprop，重启失效且受 SELinux 限制", ROOT_ONLY,
            risk = Risk.HIGH, params = listOf(KEY_P, VALUE_P),
            cmd = { "setprop ${RKEY(it)} ${RV(it)}; getprop ${RKEY(it)}" })
        cap("low.selinux", G11, "SELinux 状态", "getenforce", SHELL, cmd = { "getenforce" })
        cap("low.setenforce", G11, "切换 SELinux 模式（root）", "setenforce 0/1，强烈不建议常态化", ROOT_ONLY,
            risk = Risk.DANGER, params = listOf(VALUE_P.copy(default = "1", options = listOf("0", "1"))),
            cmd = { "setenforce ${RV(it)}; getenforce" })
        cap("low.dumpsys", G11, "任意 dumpsys 服务", "dumpsys <service>，全系统调试入口", SHELL,
            params = listOf(KEY_P.copy(default = "activity")),
            cmd = { "dumpsys ${RKEY(it)} 2>&1 | head -150" })
        cap("low.dumpsys_list", G11, "列出所有可 dump 的服务", "dumpsys -l", SHELL, cmd = { "dumpsys -l" })
        cap("low.buildprop", G11, "读取 build.prop", "cat /system/build.prop", SHELL,
            cmd = { "getprop | head -120" })
        cap("low.df", G11, "磁盘占用", "df -h", SHELL, cmd = { "df -h" })
        cap("low.mount", G11, "挂载信息", "mount | grep system", SHELL, cmd = { "mount | head -60" })
        cap("low.ls_data", G11, "查看应用私有目录（root）", "ls -la /data/data/包，沙箱的直观演示", ROOT_ONLY,
            risk = Risk.HIGH, params = listOf(PKG_P),
            cmd = { "ls -la /data/data/${RPKG(it)} 2>&1 | head -40" })
        cap("low.avc", G11, "SELinux 拒绝日志（root）", "dmesg | grep avc", ROOT_ONLY,
            cmd = { "dmesg 2>&1 | grep -i avc | tail -30" })
        cap("low.iptables_list", G11, "查看 iptables 规则（root）", "iptables -L -n", ROOT_ONLY,
            cmd = { "iptables -L -n 2>&1 | head -60" })
        // v21：之前标 ROOT_ONLY 是错的。Android 的 reboot 走 `setprop sys.powerctl`，
        // AOSP property_contexts 里 shell(2000) 就有 set_prop 权限，Shizuku 直接能跑，不需要 su。
        fun rebootCmd(mode: String, prop: String) =
            "echo \"uid=$(id -u)\"; $mode 2>&1 || setprop sys.powerctl $prop"
        cap("low.reboot", G11, "重启（shell 即可）", "reboot；shell(2000) 就有权限，不必 root", SHELL,
            risk = Risk.DANGER, cmd = { rebootCmd("reboot", "reboot") },
            note = "命令一旦成功系统立刻重启，进程不会返回，输出可能为空或超时——这是正常的。")
        cap("low.reboot_recovery", G11, "重启到 Recovery", "reboot recovery", SHELL,
            risk = Risk.DANGER, cmd = { rebootCmd("reboot recovery", "reboot,recovery") })
        cap("low.reboot_bootloader", G11, "重启到 Bootloader / Fastboot", "reboot bootloader", SHELL,
            risk = Risk.DANGER, cmd = { rebootCmd("reboot bootloader", "reboot,bootloader") })
        cap("low.reboot_fastboot", G11, "重启到 userspace Fastboot", "reboot fastboot（Android 12+ 动态分区设备）", SHELL,
            risk = Risk.DANGER, cmd = { rebootCmd("reboot fastboot", "reboot,fastboot") },
            note = "旧设备或不支持 userspace fastboot 的 ROM 可能等同普通重启，或落到 bootloader。")
        cap("low.reboot_edl", G11, "重启到 EDL / 9008", "reboot edl（高通紧急下载模式，OEM 需支持）", SHELL,
            risk = Risk.DANGER, cmd = { rebootCmd("reboot edl", "reboot,edl") },
            note = "仅部分高通机型实现了 edl 重启原因；不支持时会普通重启或失败。进 9008 后只能靠电脑 QFIL 救。")
        cap("low.shutdown", G11, "关机", "reboot -p，等价 setprop sys.powerctl shutdown", SHELL,
            risk = Risk.DANGER, cmd = { rebootCmd("reboot -p", "shutdown") })
        cap("low.reboot_sideload", G11, "重启到 sideload", "reboot sideload（Recovery 刷机用）", SHELL,
            risk = Risk.DANGER, cmd = { rebootCmd("reboot sideload", "reboot,sideload") })
        cap("low.reboot_download", G11, "重启到 Download / Odin", "reboot download（三星等）", SHELL,
            risk = Risk.DANGER, cmd = { rebootCmd("reboot download", "reboot,download") })
        cap("low.reboot_probe", G11, "探测重启通道", "看当前 UID、reboot 二进制、sys.powerctl 属性是否存在", SHELL,
            cmd = { "id; echo ---; ls -l /system/bin/reboot 2>&1; echo ---; getprop sys.powerctl 2>&1; echo ---; getprop ro.boot.bootloader 2>&1" },
            note = "shell 能写 sys.powerctl 就能重启；若显示 uid=2000(shell) 而 reboot 被拒，说明 ROM 改了 property_contexts，再考虑 root。")

        // ==================== 12. 多用户与工作资料 ====================
        val G12 = "多用户与工作资料"
        cap("user.list", G12, "列出用户 / 工作资料", "pm list users", SHELL, cmd = { "pm list users" })
        cap("user.current", G12, "当前用户 ID", "am get-current-user", SHELL, cmd = { "am get-current-user" })
        cap("user.max", G12, "最大用户数", "pm get-max-users", SHELL, cmd = { "pm get-max-users" })
        cap("user.create", G12, "创建用户（shell/root）", "pm create-user", SHELL,
            risk = Risk.HIGH, params = listOf(TEXT_P.copy(default = "TestUser")),
            cmd = { "pm create-user ${TEXT(it)}" })
        cap("user.remove", G12, "删除用户", "pm remove-user id", SHELL,
            risk = Risk.DANGER, params = listOf(N_P.copy(default = "10")),
            cmd = { "pm remove-user ${N(it)}" })
        cap("user.switch", G12, "切换用户", "am switch-user id", SHELL,
            risk = Risk.HIGH, params = listOf(N_P.copy(default = "0")),
            cmd = { "am switch-user ${N(it)}" })
        cap("user.do_dump", G12, "设备策略与工作资料状态", "dumpsys device_policy", SHELL,
            cmd = { "dumpsys device_policy | head -150" })
        // ---- v24：补上「图形界面创建」与「工作资料」 ----
        cap("user.create_gui", G12, "★ 打开系统设置创建用户（GUI）",
            "跳多用户设置页；SDK 跳不到→shell 显式组件→root，多级回退", SDK_SHELL,
            sdk = "intent.user_settings",
            cmd = { ToolboxV24.userSettingsUiScript() },
            note = "很多国产 ROM 把「添加用户」入口藏了甚至整页删掉。脚本会试 " +
                "com.android.settings.users.UserSettings → Settings 内部类 UserSettingsActivity → VivoSubSettings → 隐式 ACTION_USER_SETTINGS，" +
                "并如实打印每次失败；真没有 GUI 就用下面两条 pm create-user。")
        cap("user.create_managed", G12, "★ 创建工作资料（托管用户）",
            "pm create-user --profileOf 0 --managed，附创建前后用户列表", SHELL,
            risk = Risk.HIGH,
            params = listOf(TEXT_P.copy(default = "Work", hint = "工作资料名称")),
            cmd = { ToolboxV24.createManagedUser(it) },
            note = "一台设备只能有一个工作资料；返回 Success: created user id N 后，把 N 填进「启动指定用户」。")
        cap("user.start", G12, "启动指定用户", "am start-user <id>，创建完工作资料要跑一次", SHELL,
            risk = Risk.MEDIUM, params = listOf(N_P.copy(default = "10", hint = "pm list users 里的 id")),
            cmd = { "echo '=== 启动用户 ${N(it)} ==='; am start-user ${N(it)} 2>&1; echo '--- 用户列表 ---'; pm list users 2>&1" })
        cap("user.install_existing", G12, "把已装应用复制到某用户",
            "pm install-existing --user <id> <包名>，工作资料里装微信常用", SHELL,
            risk = Risk.MEDIUM,
            params = listOf(N_P.copy(default = "10", hint = "目标用户 id"), PKG_P),
            cmd = { "pm install-existing --user ${N(it)} ${PKG(it)} 2>&1; echo '--- 该用户已装 ---'; pm list packages --user ${N(it)} 2>&1 | head -40" })
        cap("user.list_packages", G12, "列出某用户已装应用", "pm list packages --user <id>", SHELL,
            params = listOf(N_P.copy(default = "0")),
            cmd = { "pm list packages --user ${N(it)} 2>&1 | head -120" })

        // ==================== 13. 身份与诊断 ====================
        val G13 = "身份与诊断"
        cap("diag.whoami", G13, "我是谁（shell 身份）", "id；adb 激活的 Shizuku 为 uid=2000(shell)，root 激活的 Shizuku 为 uid=0(root)，以实际输出为准", SHELL,
            cmd = { "id; echo ---; getprop ro.build.version.release" })
        cap("diag.root_whoami", G13, "我是谁（root 身份）", "uid=0(root)", ROOT_ONLY, cmd = { "id" })
        cap("diag.sdk_version", G13, "系统版本信息", "getprop ro.build.version.*", SHELL,
            cmd = { "getprop ro.build.version.sdk; getprop ro.build.version.release; getprop ro.build.version.security_patch; getprop ro.product.model" })
        cap("diag.verified_boot", G13, "验证启动状态", "ro.boot.verifiedbootstate", SHELL,
            cmd = { "getprop ro.boot.verifiedbootstate; getprop ro.crypto.state; getprop ro.boot.flash.locked" })
        cap("diag.hiddenapi", G13, "解除本进程 hiddenapi 限制", "HiddenApiBypass.addHiddenApiExemptions，仅影响本进程", SDK,
            risk = Risk.MEDIUM, sdk = "sdk.hiddenapi",
            note = "这只是开发调试用，不等于获得系统权限；调用隐藏接口仍需对应 UID / 权限。")
        cap("diag.play", G13, "Play 服务与完整性线索", "dumpsys package com.android.vending", SHELL,
            cmd = { "dumpsys package com.android.vending 2>&1 | head -40" })
        cap("diag.package_verifier", G13, "安装校验开关", "settings get global package_verifier_enable", SHELL,
            cmd = { "settings get global package_verifier_enable; settings get global verifier_verify_adb_installs" })
        cap("diag.wireless_debug_ui", G13, "无线调试入口", "跳开发者选项，手动配对 Shizuku", SDK,
            sdk = "intent.wireless_debug")
        cap("diag.device_admin_dump", G13, "已激活的设备管理员", "dumpsys device_policy | grep admin", SHELL,
            cmd = { "dumpsys device_policy 2>&1 | grep -i -E 'admin|owner' | head -40" })
        cap("diag.shizuku_probe", G13, "探测可用 shell 子命令", "列出 pm/am/cmd/settings/svc 的帮助入口", SHELL,
            cmd = { "pm help 2>&1 | head -20; echo ===; cmd -l 2>&1 | head -40; echo ===; svc help 2>&1 | head -20" })

        // ==================== 14. 应用 API · WiFi / 网络 ====================
        // 这一组就是「应用 API 其实能做很多事」的答案：读取类完全可用、
        // 连接/开关走一次系统确认、静默开关如实报被拒。
        val G14 = "应用 API · WiFi / 网络"
        val SSID_P = ps("ssid", "SSID", "", "要连接 / 建议的网络名")
        val PASS_P = ps("pass", "密码", "", "留空视为开放网络")
        val WPA3_P = ps("wpa3", "是否 WPA3", "false", "true / false", listOf("true", "false"))
        val MS_P = ps("ms", "毫秒", "60000")

        cap("api.wifi_state", G14, "读取 WiFi 状态", "WifiManager.isWifiEnabled / getWifiState，纯读取", SDK,
            sdk = "sdk.wifi_state")
        cap("api.wifi_scan", G14, "发起 WiFi 扫描", "WifiManager.startScan()，需要定位开启 + 定位权限或 NEARBY_WIFI", SDK,
            sdk = "sdk.wifi_scan",
            note = "Android 9+ 有节流：前台约每 2 分钟 4 次。定位没开时返回 false 或结果为空。")
        cap("api.wifi_scan_results", G14, "读取 WiFi 扫描结果", "getScanResults()：SSID / BSSID / dBm / 频段 / 加密能力", SDK,
            sdk = "sdk.wifi_scan_results",
            note = "这就是玩机 App 里那个带 dBm 的 WiFi 列表；图里的 -56 dBm 就是这么来的。")
        cap("api.wifi_info", G14, "当前连接信息", "getConnectionInfo()：SSID / BSSID / RSSI / 速率 / IP", SDK,
            sdk = "sdk.wifi_info")
        cap("api.wifi_dhcp", G14, "读取 DHCP 信息", "getDhcpInfo()：IP / 网关 / 掩码 / DNS / 租期", SDK,
            sdk = "sdk.wifi_dhcp")
        cap("api.wifi_configured", G14, "已保存网络列表", "getConfiguredNetworks()，Android 10+ 第三方固定返回空", SDK,
            sdk = "sdk.wifi_configured",
            note = "隐私限制，不是权限不够；DO/PO/系统应用/运营商应用才可见。")
        cap("api.wifi_panel", G14, "WiFi 控制面板", "Settings.Panel.ACTION_WIFI 浮层，点一下即切换，不必跳完整设置", SDK,
            sdk = "intent.wifi_panel_only")
        cap("api.wifi_panel_internet", G14, "网络连接面板", "Settings.Panel.ACTION_INTERNET_CONNECTIVITY", SDK,
            sdk = "intent.wifi_panel")
        cap("api.nfc_panel", G14, "NFC 面板", "Settings.Panel.ACTION_NFC", SDK, sdk = "intent.nfc_panel")
        cap("api.volume_panel", G14, "音量面板", "Settings.Panel.ACTION_VOLUME", SDK, sdk = "intent.volume_panel")
        cap("api.wifi_connect", G14, "连接 WiFi（应用 API）", "WifiNetworkSpecifier + requestNetwork，弹一次系统确认框", SDK,
            risk = Risk.MEDIUM, params = listOf(SSID_P, PASS_P, WPA3_P), sdk = "sdk.wifi_connect",
            note = "Android 10+ 替代 addNetwork()/enableNetwork() 的合规路径；不能强制切换当前连接。")
        cap("api.wifi_disconnect", G14, "断开 WifiNetworkSpecifier 连接", "unregisterNetworkCallback + 清除进程绑定", SDK,
            sdk = "sdk.wifi_disconnect_spec")
        cap("api.wifi_suggest", G14, "添加网络建议", "addNetworkSuggestions()，由系统在合适时自动连", SDK,
            params = listOf(SSID_P, PASS_P), sdk = "sdk.wifi_suggest_add",
            note = "只是建议，用户可在 WiFi 设置里移除；不是立即连接。")
        cap("api.wifi_suggest_clear", G14, "清空网络建议", "removeNetworkSuggestions(emptyList())", SDK,
            sdk = "sdk.wifi_suggest_clear")
        cap("api.wifi_set_enabled", G14, "静默开关 WiFi（如实报拒绝）", "setWifiEnabled()，targetSdk 35 下会被系统拒绝", SDK,
            risk = Risk.MEDIUM, params = listOf(ON_P), sdk = "sdk.wifi_set_enabled",
            note = "返回 false 时会给出 4 条替代路径；绝不伪装成功。")
        cap("api.wifi_legacy_disconnect", G14, "强制断开当前 WiFi（如实报拒绝）", "disconnect()，Android 10+ 第三方返回 false", SDK,
            sdk = "sdk.wifi_legacy_disconnect")
        cap("api.net_active", G14, "当前默认网络", "getActiveNetwork + capabilities + linkProperties + allNetworks", SDK,
            sdk = "sdk.net_active")
        cap("api.net_caps", G14, "网络能力判定", "WIFI / CELLULAR / VPN / VALIDATED", SDK, sdk = "sdk.net_caps")
        cap("api.net_log_start", G14, "启动网络日志监听", "registerDefaultNetworkCallback，记录上线/掉线/能力/链路变化", SDK,
            sdk = "sdk.net_log_start",
            note = "「读取网络日志 [应用API] BroadcastReceiver」的现代等价；CONNECTIVITY_ACTION 在 Android 7+ 已不能静态注册，动态 NetworkCallback 仍可用。")
        cap("api.net_log_dump", G14, "读取网络日志", "输出本进程记录的 200 条网络事件", SDK, sdk = "sdk.net_log_dump")
        cap("api.net_log_stop", G14, "停止网络日志监听", "unregisterNetworkCallback", SDK, sdk = "sdk.net_log_stop")
        cap("api.net_log_clear", G14, "清空网络日志", "清空内存缓冲区", SDK, sdk = "sdk.net_log_clear")
        cap("api.net_bind_none", G14, "清除本进程网络绑定", "bindProcessToNetwork(null)，只影响本应用", SDK,
            sdk = "sdk.net_bind_none",
            note = "这是「断自己」不是「断设备」；整机断网仍需面板 / DO / Shizuku。")

        // ==================== 15. 应用 API · 定位 / 蓝牙 ====================
        val G15 = "应用 API · 定位 / 蓝牙"
        cap("api.location_state", G15, "读取定位状态", "LocationManager.isLocationEnabled + provider + LOCATION_MODE 读值", SDK,
            sdk = "sdk.location_state")
        cap("api.location_providers", G15, "定位提供者列表", "getAllProviders / getProviders(true)", SDK,
            sdk = "sdk.location_providers")
        cap("api.location_resolution", G15, "开启定位（系统弹窗，一次确认）",
            "GMS LocationSettingsRequest → ResolvableApiException.resolution，点「开启」定位与精度同时生效", SDK,
            risk = Risk.MEDIUM, params = listOf(ps("ble", "同时要求 BLE 扫描", "true", "true / false", listOf("true", "false"))),
            sdk = "sdk.location_resolution",
            note = "就是「开启定位」按钮弹出的「位置信息精确度」对话框；点一下就开，不是让用户进设置里手动翻。无 GMS 时自动降级到位置设置页。")
        cap("api.location_settings", G15, "打开位置设置（降级路径）", "ACTION_LOCATION_SOURCE_SETTINGS", SDK,
            sdk = "sdk.location_settings")
        cap("api.bt_state", G15, "读取蓝牙状态", "BluetoothManager.adapter.state / name / scanMode", SDK,
            sdk = "sdk.bt_state")
        cap("api.bt_bonded", G15, "已配对蓝牙设备", "getBondedDevices()，需 BLUETOOTH_CONNECT", SDK,
            sdk = "sdk.bt_bonded")
        cap("api.bt_enable_ui", G15, "开启蓝牙（系统确认框）", "ACTION_REQUEST_ENABLE，点一下即生效", SDK,
            sdk = "sdk.bt_enable_ui",
            note = "Android 13+ 的正确路径；直接调 enable() 已被禁。")
        cap("api.bt_discovery", G15, "蓝牙设备扫描", "startDiscovery()，需 BLUETOOTH_SCAN + 定位开启", SDK,
            sdk = "sdk.bt_discovery")
        cap("api.bt_enable_legacy", G15, "静默开蓝牙（如实报拒绝）", "BluetoothAdapter.enable()，targetSdk≥33 返回 false", SDK,
            sdk = "sdk.bt_enable_legacy")
        cap("api.bt_disable_legacy", G15, "静默关蓝牙（如实报拒绝）", "BluetoothAdapter.disable()，同上", SDK,
            sdk = "sdk.bt_disable_legacy")

        // ==================== 16. 通知监听 ====================
        val G16 = "通知监听"
        val NKEY_P = ps("key", "通知 key", "", "从「读取活跃通知」里复制")
        val NID_P = ps("id", "通知 id", "-1")
        val NTAG_P = ps("tag", "通知 tag", "", "可留空")
        val NPKG_P = ps("pkg", "包名", "", "目标应用包名")

        cap("notif.settings", G16, "打开通知使用权设置页", "ACTION_NOTIFICATION_LISTENER_SETTINGS（Android 13+ 侧载应用可能被限制跳转）", SDK,
            sdk = "intent.notification_listener")
        cap("notif.list", G16, "读取活跃通知", "getActiveNotifications()：包名 / 标题 / 正文 / key / 时间 / 是否可清除", NOTIF_B,
            risk = Risk.HIGH, sdk = "notif.list",
            note = "能读到验证码与聊天预览，只在你自己的设备上使用。")
        cap("notif.recent", G16, "通知事件历史", "onNotificationPosted / Removed / 渠道变更，本地内存环形缓冲 200 条", NOTIF_B,
            risk = Risk.HIGH, sdk = "notif.recent")
        cap("notif.clear_log", G16, "清空通知事件日志", "清空本地缓冲", NOTIF_B, sdk = "notif.clear_log")
        cap("notif.cancel", G16, "取消指定通知", "cancelNotification(pkg, tag, id)", NOTIF_B,
            risk = Risk.HIGH, params = listOf(NPKG_P, NID_P, NTAG_P), sdk = "notif.cancel")
        cap("notif.cancel_key", G16, "按 key 取消通知", "cancelNotification(key)", NOTIF_B,
            risk = Risk.HIGH, params = listOf(NKEY_P), sdk = "notif.cancel_key")
        cap("notif.cancel_pkg", G16, "取消某应用全部通知", "遍历活跃通知按包名批量 cancel", NOTIF_B,
            risk = Risk.HIGH, params = listOf(NPKG_P), sdk = "notif.cancel_pkg")
        cap("notif.cancel_all", G16, "清除所有可清除通知", "cancelAllNotifications()，ongoing 不受影响", NOTIF_B,
            risk = Risk.DANGER, sdk = "notif.cancel_all")
        cap("notif.snooze", G16, "隐藏 / 延后通知", "snoozeNotification(key, ms)，Android 8+", NOTIF_B,
            risk = Risk.HIGH, params = listOf(NKEY_P, MS_P), sdk = "notif.snooze")
        cap("notif.ranking", G16, "通知排行与过滤", "getCurrentRanking() + RankingMap", NOTIF_B, sdk = "notif.ranking")
        cap("notif.filter", G16, "勿扰 / 监听提示状态", "getCurrentInterruptionFilter + getCurrentListenerHints", NOTIF_B,
            sdk = "notif.filter")
        cap("notif.hints", G16, "抑制通知声与振动", "requestListenerHints(HINT_HOST_DISABLE_NOTIFICATION_EFFECTS)", NOTIF_B,
            risk = Risk.MEDIUM, params = listOf(ON_P), sdk = "notif.hints")
        cap("notif.rebind", G16, "重新绑定监听服务", "requestRebind()，权限被关又打开时用", NOTIF_B,
            sdk = "notif.rebind")

        // ==================== 17. 全局强制方向（悬浮窗，不用无障碍） ====================
        // 图里那个 Rotation 应用的「强制竖屏 / 强制横屏 / 强制反向竖屏 / 强制反向横屏 /
        // 强制自动旋转」全部在这里：0×0 透明高优先级窗口带 screenOrientation，
        // WMS 遍历窗口栈时遇到它就直接定方向，连声明 portrait 的桌面也会横过来。
        val G17 = "全局强制方向（悬浮窗）"
        cap("rot.permission", G17, "打开悬浮窗授权页",
            "ACTION_MANAGE_OVERLAY_PERMISSION，只需在设置里点一下开关，不需要 adb / root / 无障碍", SDK,
            sdk = "sdk.rot_permission")
        cap("rot.status", G17, "查看当前强制状态",
            "显示当前方向、窗口类型、悬浮窗权限是否授予", SDK, sdk = "sdk.rot_status")
        cap("rot.portrait", G17, "强制竖屏", "覆盖所有应用方向请求，桌面 / 锁屏也竖屏", SDK,
            risk = Risk.MEDIUM, sdk = "sdk.rot@portrait")
        cap("rot.landscape", G17, "强制横屏", "覆盖所有应用方向请求，连没有横屏的桌面也横过来", SDK,
            risk = Risk.MEDIUM, sdk = "sdk.rot@landscape")
        cap("rot.reverse_portrait", G17, "强制反向竖屏", "180° 竖屏，覆盖所有应用方向请求", SDK,
            risk = Risk.MEDIUM, sdk = "sdk.rot@reverse_portrait")
        cap("rot.reverse_landscape", G17, "强制反向横屏", "反向 90°，覆盖所有应用方向请求", SDK,
            risk = Risk.MEDIUM, sdk = "sdk.rot@reverse_landscape")
        cap("rot.sensor_portrait", G17, "强制传感器竖屏", "随传感器在竖屏 / 反向竖屏之间切换", SDK,
            risk = Risk.MEDIUM, sdk = "sdk.rot@sensor_portrait")
        cap("rot.sensor_landscape", G17, "强制传感器横屏", "随传感器在横屏 / 反向横屏之间切换", SDK,
            risk = Risk.MEDIUM, sdk = "sdk.rot@sensor_landscape")
        cap("rot.full_sensor", G17, "强制自动旋转（四向）", "忽略旋转锁定，四个方向全跟随传感器", SDK,
            risk = Risk.MEDIUM, sdk = "sdk.rot@full_sensor")
        cap("rot.full_user", G17, "跟随用户旋转", "四向传感器，但尊重系统旋转锁定", SDK,
            risk = Risk.MEDIUM, sdk = "sdk.rot@full_user")
        cap("rot.user_portrait", G17, "用户竖屏", "用户偏好竖屏（含反向，取决于锁定设置）", SDK,
            risk = Risk.MEDIUM, sdk = "sdk.rot@user_portrait")
        cap("rot.user_landscape", G17, "用户横屏", "用户偏好横屏（含反向，取决于锁定设置）", SDK,
            risk = Risk.MEDIUM, sdk = "sdk.rot@user_landscape")
        cap("rot.locked", G17, "锁定当前方向", "保持此刻方向不再变化", SDK,
            risk = Risk.MEDIUM, sdk = "sdk.rot@locked")
        cap("rot.cancel", G17, "取消强制（恢复正常）", "移除悬浮窗，恢复系统默认方向决策", SDK,
            sdk = "sdk.rot@off")
        cap("rot.any", G17, "选择方向（全部选项）",
            "一个入口里用中文选全部分向，适合不想记能力名的时候", SDK,
            risk = Risk.MEDIUM,
            params = listOf(ParamSpec(
                "mode", "方向", "landscape", "",
                RotationOverlay.modeOptions, RotationOverlay.modeLabels
            )),
            sdk = "sdk.rot_force",
            note = "底层是 0×0 透明 TYPE_APPLICATION_OVERLAY 窗口的 LayoutParams.screenOrientation；" +
                "不需要无障碍、adb、root，只需要「显示在其他应用上层」。" +
                "Android 16+ 大屏设备（≥600dp）默认 ignoreOrientationRequest，可能不生效。")

        // ==================== 18. DO 安装应用（Install with Options） ====================
        // 用户点名：InstallerX 那种带全套 flags 的安装 + DO 自动赋予权限。
        // 身份边界写进每条 note：Dhizuku 共享只代理 DPM，不改变 PackageInstaller 的调用者 UID；
        // 本应用自己是 DO 时 commit 真静默，否则老实告诉用户去用 Shizuku 的 pm install。
        val G18 = "DO 安装应用（Install with Options）"
        val OWN_NOTE = "flags 值运行时从 PackageManager 反射读取，不硬编码数值；写进 SessionParams.installFlags 后" +
            "系统仍可能按调用者身份 / ROM 策略忽略一部分。\n" +
            "⚠ 身份：本应用自身是 DO/PO 时 Session.commit() 按官方 API 无需确认；" +
            "Dhizuku 共享只把 DPM 调用代理给 DO，PackageInstaller 的调用者还是本应用，仍可能弹确认。" +
            "要真静默请用本组的「shell 版 pm install」或把本应用设为 DO。"
        cap("own.install", G18, "DO 会话安装 APK（全套 Options）",
            "createSession → openWrite → commit，带 Install with Options 全套 flags + 安装后 DO 强制授权", DPM,
            risk = Risk.HIGH,
            params = listOf(APK_P, PRESET_P, FLAGS_CUSTOM_P, GRANT_EXTRA_P, ADMIN_P),
            sdk = "dpm.install_session", note = OWN_NOTE)
        cap("own.install_full", G18, "一键：全量 flags 安装",
            "预设=full：含 ADB 来源 / 禁验证 / 降级 / 绕低 targetSdk / 自动授权 / 全用户", DPM,
            risk = Risk.HIGH,
            params = listOf(APK_P, PRESET_P.copy(default = "full"), GRANT_EXTRA_P, ADMIN_P),
            sdk = "dpm.install_session", note = OWN_NOTE)
        cap("own.install_adb", G18, "一键：模仿 adb install",
            "预设=adb：INSTALL_FROM_ADB + DISABLE_VERIFICATION + ALLOW_DOWNGRADE + BYPASS_LOW_TARGET_SDK_BLOCK", DPM,
            risk = Risk.HIGH,
            params = listOf(APK_P, PRESET_P.copy(default = "adb"), GRANT_EXTRA_P, ADMIN_P),
            sdk = "dpm.install_session", note = OWN_NOTE)
        cap("own.install_dry", G18, "仅校验不安装（DRY_RUN）",
            "自定义 flag = INSTALL_DRY_RUN，验证 APK 能否被系统接受", DPM,
            params = listOf(APK_P, FLAGS_CUSTOM_P.copy(default = "INSTALL_DRY_RUN"), ADMIN_P),
            sdk = "dpm.install_session", note = OWN_NOTE)
        cap("own.install_shell", G18, "shell 版 pm install（真静默）",
            "UID 2000 shell 天然无需确认，flags 最全；Dhizuku 共享模式推荐走这条", SHELL,
            risk = Risk.HIGH, params = listOf(APK_P, SHELL_FLAGS_P),
            cmd = { "pm install ${RFLAGS(it)} ${APK(it)}" },
            note = "这就是「DO 安装」在共享模式下最可靠的实现：安装来源被记为 shell，Play Protect 前置扫描整段跳过。" +
                "flags 走白名单，杜绝命令注入。")
        cap("own.install_shell_adb", G18, "shell 版：adb 来源 + 禁验证",
            "pm install --install-from-adb --disable-verification -r -t -g -d", SHELL,
            risk = Risk.HIGH, params = listOf(APK_P),
            cmd = { "pm install -r -t -g -d --install-from-adb --disable-verification --bypass-low-target-sdk-block ${APK(it)}" })
        cap("own.install_session_shell", G18, "shell 建会话（create/write/commit）",
            "pm install-create → install-write → install-commit，等价于 AOSP 会话安装但以 shell 身份提交", SHELL,
            risk = Risk.HIGH, params = listOf(APK_P, SHELL_FLAGS_P),
            cmd = {
                "sid=\$(pm install-create ${RFLAGS(it)} | grep -oE '[0-9]+' | head -1); " +
                    "echo sessionId=\$sid; sz=\$(stat -c %s ${APK(it)} 2>/dev/null || echo 0); " +
                    "pm install-write -S \$sz \$sid base.apk ${APK(it)}; " +
                    "pm install-commit \$sid; echo done"
            },
            note = "支持后面接 split：重复 install-write 换名字即可；本条只写单个 base.apk。")
        cap("own.install_multi", G18, "批量安装多个 APK",
            "逗号分隔路径，逐个 pm install（各自独立，适合 XAPK 拆出来的多个独立包）", SHELL,
            risk = Risk.HIGH, params = listOf(APK_P.copy(label = "APK 路径列表（逗号分隔）"), SHELL_FLAGS_P),
            cmd = {
                "echo ${APK(it)} | tr ',' '\\n' | while IFS= read -r f; do " +
                    "[ -n \"\$f\" ] && pm install ${RFLAGS(it)} \"\$f\"; done; echo done"
            })
        cap("own.install_probe", G18, "探测本机全部 INSTALL_* flags",
            "反射列出设备上每个安装标志位的真实数值与中文说明，含全量组合值", SDK,
            sdk = "sdk.install_probe")
        cap("own.install_grant_all", G18, "DO 自动赋予权限（全部）",
            "解析 APK / 已安装包的 requestedPermissions，逐条 setPermissionGrantState → 用户在设置里无法撤销", DPM,
            risk = Risk.HIGH, params = listOf(PKG_P, APK_P, GRANT_EXTRA_P, ADMIN_P),
            sdk = "dpm.install_grant_all",
            note = "这是「自动赋予权限」的核心：INSTALL_GRANT_RUNTIME_PERMISSIONS 只是安装时授予，DO 策略授予是不可撤销的。" +
                "特殊权限（无障碍 / 通知使用权 / 悬浮窗 / 所有文件访问）DO 也授不了，仍需手动开。")
        cap("own.install_grant_one", G18, "DO 单项权限状态",
            "setPermissionGrantState：强制授予 / 强制拒绝 / 交还用户", DPM,
            params = listOf(PKG_P, PERM_P, GRANT_STATE_P, ADMIN_P),
            sdk = "dpm.install_grant_state")
        cap("own.install_grant_deny", G18, "DO 强制拒绝某权限",
            "GRANT_STATE_DENIED，用户也无法在设置里打开", DPM,
            params = listOf(PKG_P, PERM_P, GRANT_STATE_P.copy(default = "deny"), ADMIN_P),
            sdk = "dpm.install_grant_state")
        cap("own.install_grant_release", G18, "DO 交还权限控制权",
            "GRANT_STATE_DEFAULT，把决定权还给用户（不会撤销已授予状态）", DPM,
            params = listOf(PKG_P, PERM_P, GRANT_STATE_P.copy(default = "default"), ADMIN_P),
            sdk = "dpm.install_grant_state")
        cap("own.install_query_grant", G18, "查询权限强制状态",
            "getPermissionGrantState：0 默认 / 1 强制授予 / 2 强制拒绝", DPM,
            params = listOf(PKG_P, PERM_P.copy(default = "android.permission.CAMERA"), ADMIN_P),
            sdk = "dpm.install_query_grant")
        cap("own.install_existing", G18, "恢复已卸载的系统应用",
            "DevicePolicyManager.installExistingPackage（DO 版，比 pm install-existing 更贴近企业语义）", DPM,
            params = listOf(PKG_P, ADMIN_P), sdk = "dpm.install_existing")
        cap("own.install_set_default", G18, "设为本设备默认安装器",
            "addPersistentPreferredActivity(ACTION_INSTALL_PACKAGE)，InstallerX Revived 的 Dhizuku 做法", DPM,
            risk = Risk.HIGH, params = listOf(PKG_P, ADMIN_P), sdk = "dpm.install_set_default",
            note = "所有安装请求先过指定安装器，由它带 flags 提交——这正是 Dhizuku 共享模式下不做 session 静默时的替代路线。")
        cap("own.install_clear_default", G18, "清除默认安装器",
            "clearPackagePersistentPreferredActivities，撤销上一条", DPM,
            params = listOf(PKG_P, ADMIN_P), sdk = "dpm.install_clear_default")
        cap("own.install_sessions", G18, "列出安装会话",
            "PackageInstaller.mySessions，看有没有挂起等你确认的 commit", SDK, sdk = "sdk.install_sessions")
        cap("own.install_details", G18, "查看会话详情", "getSessionInfo：进度 / 包名 / staged / installer", SDK,
            params = listOf(SESSION_ID_P), sdk = "sdk.install_details")
        cap("own.install_abandon", G18, "放弃安装会话", "abandonSession，清理卡住的会话", SDK,
            risk = Risk.MEDIUM, params = listOf(SESSION_ID_P), sdk = "sdk.install_abandon")

        // ==================== 19. DO 用户限制（系统级全局策略） ====================
        // 用户点名：DO 不只是「禁止卸载某个应用」，还能一条 addUserRestriction 禁掉整个系统的
        // 卸载 / 安装能力。这里把 UserManager 的全部 DISALLOW_* 反射出来，常用的做成中文一键开关。
        val G19 = "DO 用户限制（全局策略）"
        cap("res.query", G19, "查询当前已启用的限制", "getUserRestrictions(admin) 回读，列出所有 true 的键", DPM,
            sdk = "dpm.restriction_query")
        cap("res.list", G19, "列出本机全部限制项", "反射 android.os.UserManager 的所有 DISALLOW_*，不同版本自动适配", SDK,
            sdk = "sdk.restriction_list")
        cap("res.any_add", G19, "添加任意用户限制（全表中文选）",
            "addUserRestriction，从设备实际可见的全表里选，不用记字符串", DPM,
            risk = Risk.HIGH, params = listOf(RESTRICTION_P, ADMIN_P), sdk = "dpm.restriction_add")
        cap("res.any_clear", G19, "清除任意用户限制（全表中文选）", "clearUserRestriction", DPM,
            params = listOf(RESTRICTION_P.copy(default = "no_install_apps"), ADMIN_P),
            sdk = "dpm.restriction_clear")
        cap("res.batch", G19, "批量添加限制", "逗号分隔多个键，逐条执行并如实列结果", DPM,
            risk = Risk.HIGH,
            params = listOf(VALUE_P.copy(default = "no_install_unknown_sources,no_control_apps",
                hint = "逗号分隔，可填 no_ 开头的键或 DISALLOW_ 常量名"), ADMIN_P),
            sdk = "dpm.restriction_batch")
        cap("res.reset_all", G19, "清除全部用户限制（危险）",
            "把当前所有 true 的限制一次性清空，用来从误操作里恢复", DPM,
            risk = Risk.DANGER, params = listOf(ADMIN_P), sdk = "dpm.restriction_reset",
            note = "如果误加了 no_install_apps 把自己锁死，这条（或 Shizuku 侧清 restriction）是退路之一。")
        cap("res.set_user_control", G19, "禁用用户对指定包的控制",
            "setUserControlDisabledPackages：这些包不能被强停 / 清数据 / 卸载 / 禁用，比全局限制更精细", DPM,
            risk = Risk.HIGH, params = listOf(PKG_P.copy(label = "包名列表（逗号分隔）"), ADMIN_P),
            sdk = "dpm.set_user_control_disabled",
            note = "⚠ 撤销请用下面「★ 恢复用户控制」。v43/v44 耗电曲线曾用这条把**本应用自己**禁控保活，" +
                "崩溃后 stop() 没机会跑就会卡住：设置里强停不了、清数据不了、卸载不了。")
        cap("res.clear_user_control", G19, "★ 恢复用户控制（清空全部禁止列表）",
            "setUserControlDisabledPackages([]) 一键解除所有包；带回读，列表仍非空会报 ✗ 不装成功", DPM,
            risk = Risk.LOW, params = listOf(ADMIN_P), sdk = "dpm.clear_user_control_disabled",
            note = "崩溃自救主入口：装 v45 打开 App 会自动跑这条；没自动成功就手动跑它，" +
                "或用下面「★ 解除本应用用户控制」。需 DO / Dhizuku 已激活。")
        cap("res.unlock_self", G19, "★ 解除本应用用户控制（崩溃自救）",
            "只把本包从禁控列表里移除，其它包保持不动；回读确认不在列表才算成功", DPM,
            risk = Risk.LOW, params = listOf(ADMIN_P), sdk = "dpm.unlock_self_user_control",
            note = "首页「🛡 用户控制自救」卡片的一键按钮就是跑这条。")
        cap("res.enable_user_control", G19, "恢复指定包的用户控制",
            "从禁控列表里移除指定包（可填本应用包名），保留其它包；带回读", DPM,
            risk = Risk.LOW, params = listOf(PKG_P, ADMIN_P), sdk = "dpm.enable_user_control")
        cap("res.get_user_control", G19, "查询被禁用用户控制的包", "getUserControlDisabledPackages", DPM,
            params = listOf(ADMIN_P), sdk = "dpm.get_user_control_disabled",
            note = "配合「★ 恢复用户控制」使用：先查列表，再决定清空全部还是只解某个包。")

        // 常用限制：一条一个中文开关，ON=true 添加 / ON=false 清除
        fun res(id: String, key: String, label: String, desc: String, risk: Risk = Risk.HIGH) =
            cap(id, G19, label, desc, DPM, risk = risk,
                params = listOf(ON_P, fixedRestriction(key, label), ADMIN_P),
                sdk = "dpm.restriction_toggle")

        res("res.no_uninstall_apps", "no_uninstall_apps", "全局禁止卸载所有应用 ⭐",
            "DISALLOW_UNINSTALL_APPS：所有用户、所有应用都不能卸载，和单应用 setUninstallBlocked(pkg) 完全不是一个量级")
        res("res.no_install_apps", "no_install_apps", "全局禁止安装应用 ⚠",
            "DISALLOW_INSTALL_APPS：连 DO 自己安装应用也一起禁，务必先记住清除方法", Risk.DANGER)
        res("res.no_install_unknown_sources", "no_install_unknown_sources", "禁止未知来源安装",
            "DISALLOW_INSTALL_UNKNOWN_SOURCES：禁用「未知来源」开关，不拦 adb 与可信商店")
        res("res.no_install_unknown_sources_globally", "no_install_unknown_sources_globally",
            "全局禁止未知来源（所有用户）", "DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY：设备级版本")
        res("res.no_install_stores", "no_install_unknown_sources_including_registered_app_stores",
            "禁止未知来源（含已注册商店）", "连持 INSTALL_PACKAGES_AS_REGISTERED_APP_STORE 的商店也一起挡")
        res("res.no_control_apps", "no_control_apps", "禁止用户控制应用 ⭐",
            "DISALLOW_APPS_CONTROL：用户无法在设置里强停 / 清数据 / 禁用应用")
        res("res.no_config_wifi", "no_config_wifi", "禁止配置 Wi-Fi", "DISALLOW_CONFIG_WIFI")
        res("res.no_config_bluetooth", "no_config_bluetooth", "禁止配置蓝牙", "DISALLOW_CONFIG_BLUETOOTH")
        res("res.no_config_vpn", "no_config_vpn", "禁止配置 VPN", "DISALLOW_CONFIG_VPN")
        res("res.no_config_location", "no_config_location", "禁止配置定位", "DISALLOW_CONFIG_LOCATION")
        res("res.no_config_tethering", "no_config_tethering", "禁止配置热点", "DISALLOW_CONFIG_TETHERING")
        res("res.no_config_mobile", "no_config_mobile_networks", "禁止配置移动网络", "DISALLOW_CONFIG_MOBILE_NETWORKS")
        res("res.no_usb", "no_usb_file_transfer", "禁止 USB 文件传输", "DISALLOW_USB_FILE_TRANSFER")
        res("res.no_debugging", "no_debugging_features", "禁止调试功能", "DISALLOW_DEBUGGING_FEATURES")
        res("res.no_factory_reset", "no_factory_reset", "禁止恢复出厂设置", "DISALLOW_FACTORY_RESET", Risk.DANGER)
        res("res.no_safe_boot", "no_safe_boot", "禁止安全模式启动", "DISALLOW_SAFE_BOOT")
        res("res.no_screen_capture", "no_screen_capture", "禁止截屏（用户限制版）", "DISALLOW_SCREEN_CAPTURE")
        res("res.no_camera", "no_camera", "禁用相机（用户限制版）", "DISALLOW_CAMERA")
        res("res.no_microphone", "no_microphone", "禁用麦克风", "DISALLOW_MICROPHONE")
        res("res.no_create_windows", "no_create_windows", "禁止悬浮窗类窗口", "DISALLOW_CREATE_WINDOWS")
        res("res.no_add_user", "no_add_user", "禁止添加用户", "DISALLOW_ADD_USER")
        res("res.no_remove_user", "no_remove_user", "禁止删除用户", "DISALLOW_REMOVE_USER")
        res("res.no_modify_accounts", "no_modify_accounts", "禁止增删账号", "DISALLOW_MODIFY_ACCOUNTS")
        res("res.no_airplane_mode", "no_airplane_mode", "禁止飞行模式", "DISALLOW_AIRPLANE_MODE")
        res("res.no_data_roaming", "no_data_roaming", "禁止数据漫游", "DISALLOW_DATA_ROAMING")
        res("res.no_adjust_volume", "no_adjust_volume", "禁止调节音量", "DISALLOW_ADJUST_VOLUME")
        res("res.no_sms", "no_sms", "禁止短信", "DISALLOW_SMS")
        res("res.no_outgoing_calls", "no_outgoing_calls", "禁止拨出电话", "DISALLOW_OUTGOING_CALLS")
        res("res.no_share_location", "no_share_location", "禁止共享位置", "DISALLOW_SHARE_LOCATION")
        res("res.no_wallpaper", "no_set_wallpaper", "禁止修改壁纸", "DISALLOW_SET_WALLPAPER")
        res("res.no_bluetooth", "no_bluetooth", "禁用蓝牙", "DISALLOW_BLUETOOTH")
        res("res.no_printing", "no_printing", "禁止打印", "DISALLOW_PRINTING")
        res("res.no_nfc", "no_near_field_communication_radio", "禁用 NFC", "DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO")
        res("res.no_fun", "no_fun", "禁止娱乐 😅", "AOSP 真的有 DISALLOW_FUN 这条，纯属凑齐全表")

        // ==================== 20. 按应用断网 · 防火墙 ====================
        val G20 = "按应用断网 · 防火墙"
        val CHAIN3_NOTE = "Android 15+ 的平台机制：shell(2000) 通过 binder 让 ConnectivityService/netd 把" +
            "该包的 deny bit 写进 FIREWALL_CHAIN_OEM_DENY_3 对应的内核 eBPF owner map。" +
            "写 map 的是 netd 不是本应用，所以不需要 CAP_NET_ADMIN / root / VPN。" +
            "规则存在内核里，Shizuku 停掉仍生效；但重启会被系统清空，需重新执行。"

        cap("fw.chain3_help", G20, "探测本 ROM 是否支持 chain3", "打印 cmd connectivity help 与 chain3 相关行", SHELL,
            cmd = { "cmd connectivity help 2>&1 | grep -iE -A2 -B2 'chain|package-networking|networking' | head -80; echo '--- 版本 ---'; getprop ro.build.version.release; getprop ro.build.version.sdk" },
            note = "Android 14 及部分砍过该子命令的 ROM 上，chain3 命令不存在。先看这条再决定要不要用下面那些。")
        cap("fw.chain3_on", G20, "开启防火墙总链 ⭐", "cmd connectivity set-chain3-enabled true；不开总链则所有按包规则不生效", SHELL,
            risk = Risk.MEDIUM, cmd = { "cmd connectivity set-chain3-enabled true 2>&1; echo '--- 回读 ---'; dumpsys connectivity | grep -iE 'chain3|oem_deny|FIREWALL_CHAIN_OEM_DENY_3' | head -30" },
            note = CHAIN3_NOTE)
        cap("fw.chain3_off", G20, "关闭防火墙总链", "set-chain3-enabled false，解除所有 chain3 规则（保留名单但不再执行）", SHELL,
            risk = Risk.MEDIUM, cmd = { "cmd connectivity set-chain3-enabled false 2>&1; echo '--- 回读 ---'; dumpsys connectivity | grep -iE 'chain3|oem_deny' | head -30" },
            note = "误操作退路：关掉总链即全部恢复联网。")
        cap("fw.block_pkg", G20, "禁止单个应用联网 ⭐", "set-package-networking-enabled false <包名>，前台也断、WiFi 与蜂窝一起断", SHELL,
            risk = Risk.MEDIUM, params = listOf(PKG_P),
            cmd = { "cmd connectivity set-package-networking-enabled false ${PKG(it)} 2>&1" },
            note = CHAIN3_NOTE + " 粒度是整包开/关，不分端口、域名、WiFi/数据。共享同一 UID 的应用会连坐。")
        cap("fw.unblock_pkg", G20, "恢复单个应用联网", "set-package-networking-enabled true <包名>", SHELL,
            params = listOf(PKG_P), cmd = { "cmd connectivity set-package-networking-enabled true ${PKG(it)} 2>&1" },
            note = CHAIN3_NOTE)
        cap("fw.block_onekey", G20, "一键开链 + 断指定应用", "开总链并立刻断掉一个包，最常用的组合", SHELL,
            risk = Risk.MEDIUM, params = listOf(PKG_P),
            cmd = { "cmd connectivity set-chain3-enabled true 2>&1; cmd connectivity set-package-networking-enabled false ${PKG(it)} 2>&1; echo done" },
            note = CHAIN3_NOTE + " 系统应用（如 com.bbk.updater）也能断，前台打开会直接显示「未连接网络」。")
        cap("fw.block_batch", G20, "批量禁止多个应用联网", "逗号分隔包名，逐条下发；非法字符会被 grep 过滤", SHELL,
            risk = Risk.HIGH, params = listOf(PKGS_P), cmd = { chain3Batch(it, "false") },
            note = CHAIN3_NOTE)
        cap("fw.unblock_batch", G20, "批量恢复多个应用联网", "逗号分隔包名，逐条下发 true", SHELL,
            params = listOf(PKGS_P), cmd = { chain3Batch(it, "true") })
        cap("fw.block_all_user", G20, "禁止全部用户应用联网", "pm list packages -3 逐包断；白名单模式第一步", SHELL,
            risk = Risk.HIGH,
            cmd = { "cmd connectivity set-chain3-enabled true 2>&1; ${chain3AllUser("false")}; echo done" },
            note = "只影响三方应用，系统应用不动。执行后本应用自身也可能被断（若它是用户安装），请先把本包名加回白名单。")
        cap("fw.unblock_all_user", G20, "恢复全部用户应用联网", "pm list packages -3 逐包放行", SHELL,
            cmd = { "${chain3AllUser("true")}; echo done" },
            note = "误操作退路之一；若仍不通，用「关闭防火墙总链」。")
        cap("fw.whitelist_mode", G20, "白名单模式（只放行指定包）", "先断全部三方应用，再单独放行指定包", SHELL,
            risk = Risk.DANGER, params = listOf(PKG_P),
            cmd = { "cmd connectivity set-chain3-enabled true 2>&1; ${chain3AllUser("false")}; cmd connectivity set-package-networking-enabled true ${PKG(it)} 2>&1; echo done" },
            note = "危险：会把除指定包外的所有三方应用断网。建议把本应用包名一并放行，否则能力库后续执行可能受影响。")
        cap("fw.chain3_dump", G20, "查看 chain3 当前状态", "dumpsys connectivity 里筛防火墙链与包规则", SHELL,
            cmd = { "dumpsys connectivity 2>&1 | grep -iE 'chain3|oem_deny|networking|FIREWALL_CHAIN' | head -100; echo '--- netpolicy ---'; dumpsys netpolicy 2>&1 | grep -iE 'Firewall rule|restrict-background|chain' | head -60" },
            note = "命令只写不回读状态，用这条核对是否真的生效；不同 ROM 的 dumpsys 字段名差异很大。")

        // —— UID / netpolicy（免 root，但只管后台 + 计费网络）——
        cap("fw.uid_list", G20, "列出全部包与 UID", "cmd package list packages -U", SHELL,
            cmd = { "cmd package list packages -U 2>&1 | head -200" },
            note = "netpolicy 与 root iptables 都按 UID 工作，先查这个表。")
        cap("fw.pkg_uid", G20, "按包名查 UID", "dumpsys package 提取 userId", SHELL,
            params = listOf(PKG_P),
            cmd = { "dumpsys package ${PKG(it)} 2>&1 | grep -m1 -i 'userId=' ; cmd package list packages -U 2>&1 | grep -F ${PKG(it)}" },
            note = "UID 在卸载重装后可能变化；共享 UID 的多个包会拿到同一个值。")
        cap("fw.np_blacklist_add", G20, "netpolicy 加入后台拒网名单", "add restrict-background-blacklist <UID>", SHELL,
            params = listOf(UID_P), cmd = { "cmd netpolicy add restrict-background-blacklist ${UID(it)} 2>&1; cmd netpolicy list restrict-background-blacklist 2>&1" },
            note = "⚠ 不是彻底断网：只在后台 + 按流量计费网络下拒绝，应用进前台或连不计费 WiFi 仍可上网。彻底断网请用上面的 chain3。")
        cap("fw.np_blacklist_del", G20, "netpolicy 移出后台拒网名单", "remove restrict-background-blacklist <UID>", SHELL,
            params = listOf(UID_P), cmd = { "cmd netpolicy remove restrict-background-blacklist ${UID(it)} 2>&1; cmd netpolicy list restrict-background-blacklist 2>&1" })
        cap("fw.np_whitelist_add", G20, "netpolicy 加入后台放行名单", "add restrict-background-whitelist <UID>", SHELL,
            params = listOf(UID_P), cmd = { "cmd netpolicy add restrict-background-whitelist ${UID(it)} 2>&1; cmd netpolicy list restrict-background-whitelist 2>&1" })
        cap("fw.np_whitelist_del", G20, "netpolicy 移出后台放行名单", "remove restrict-background-whitelist <UID>", SHELL,
            params = listOf(UID_P), cmd = { "cmd netpolicy remove restrict-background-whitelist ${UID(it)} 2>&1; cmd netpolicy list restrict-background-whitelist 2>&1" })
        cap("fw.np_idle_add", G20, "netpolicy 临时应用闲置白名单", "add app-idle-whitelist <UID>", SHELL,
            params = listOf(UID_P), cmd = { "cmd netpolicy add app-idle-whitelist ${UID(it)} 2>&1" },
            note = "临时豁免 Doze / App Standby 的联网限制，不是永久授权。")
        cap("fw.np_get", G20, "查询后台限制总开关", "cmd netpolicy get restrict-background", SHELL,
            cmd = { "cmd netpolicy get restrict-background 2>&1; cmd netpolicy list restrict-background-whitelist 2>&1; cmd netpolicy list restrict-background-blacklist 2>&1" })
        cap("fw.np_metered", G20, "把 Wi-Fi 标记为按流量计费", "set metered-network <ID> <true|false>", SHELL,
            params = listOf(WIFI_ID_P, ON_P),
            cmd = { "cmd netpolicy list wifi-networks 2>&1 | head -30; echo '--- 设置 ---'; cmd netpolicy set metered-network ${V(it)} ${ON(it)} 2>&1" },
            note = "配合 restrict-background 才能拦住 WiFi 下的后台流量；先跑 list wifi-networks 拿网络 ID。")
        cap("fw.np_dump", G20, "完整网络策略报告", "dumpsys netpolicy，含 UID 权限、白名单、防火墙规则变更日志", SHELL,
            cmd = { "dumpsys netpolicy 2>&1 | head -180" })
        cap("fw.np_watch", G20, "监听某 UID 的策略变化", "cmd netpolicy start-watching <UID>（常驻命令）", SHELL,
            risk = Risk.MEDIUM, params = listOf(UID_P),
            cmd = { "cmd netpolicy start-watching ${UID(it)} 2>&1" },
            note = "这条会持续输出不退出。建议终端页勾「后台执行」或把超时调大；能力库里跑会等到超时，属正常现象。")

        // —— root：直接手插 fw_* 链（Android 15 上部分链已改走 eBPF，规则可能不出现在 iptables -S）——
        cap("fw.ipt_block_uid", G20, "按 UID 断网（root / IPv4+IPv6）", "fw_INPUT/fw_OUTPUT/fw_FORWARD 三条链插 DROP", ROOT_ONLY,
            risk = Risk.HIGH, params = listOf(UID_P), cmd = { fwUid(it, true) },
            note = "需要 CAP_NET_ADMIN，shell(2000) 做不到，走 root。共享 UID 连坐；重复执行会先删再插，不堆重复规则。")
        cap("fw.ipt_unblock_uid", G20, "按 UID 恢复联网（root）", "删除上面插入的六条规则", ROOT_ONLY,
            params = listOf(UID_P), cmd = { fwUid(it, false) },
            note = "只删本工具插入的那六条完全一致的规则，不动系统自己的规则。")
        cap("fw.ipt_list", G20, "查看 fw_* 链规则（root）", "iptables / ip6tables -S 三条框架链与子链", ROOT_ONLY,
            cmd = { "for c in fw_INPUT fw_OUTPUT fw_FORWARD fw_standby fw_powersave fw_dozable fw_restricted; do echo \"=== \$c ===\"; iptables -S \$c 2>&1 | head -30; done; echo '=== IPv6 ==='; ip6tables -S fw_OUTPUT 2>&1 | head -30" },
            note = "Android 9+ 起部分子链改由 eBPF owner map 承载，iptables -S 可能看不到，但不代表没生效。")
        cap("fw.ipt_flush_own", G20, "清空本工具插入的全部 UID 规则（root）", "扫描 fw_* 链里带 --uid-owner 且目标 DROP 的规则并删除", ROOT_ONLY,
            risk = Risk.DANGER,
            cmd = { "for c in fw_INPUT fw_OUTPUT fw_FORWARD; do iptables -S \$c 2>&1 | grep -- '--uid-owner' | grep 'DROP' | sed 's/^-A /-D /' | while read r; do iptables \$r 2>/dev/null; done; done; ip6tables -S fw_OUTPUT 2>&1 | grep -- '--uid-owner' | grep 'DROP' | sed 's/^-A /-D /' | while read r; do ip6tables \$r 2>/dev/null; done; echo flushed" },
            note = "⚠ 会删掉所有按 UID 的 DROP 规则，包括别的工具加的。只在测试机上用；重启通常也会恢复。")

        // ==================== 21. 本地 VPN · 域名过滤 ====================
        val G21 = "本地 VPN · 域名过滤"
        val VPN_NOTE = "免 root、免 Shizuku，只要一次 VpnService 授权确认；会占掉设备唯一的 VPN 槽，" +
            "与真实 VPN / AdGuard 二选一。DNS 模式只拦域名解析，硬编码 IP 直连与 DoT/DoH 会绕过；" +
            "黑洞模式把圈选应用的流量全部导进 tun 且不转发，是彻底的断网。"

        cap("vpn.open_page", G21, "打开本地 VPN 防火墙页 ⭐",
            "模式选择、域名黑名单编辑、启动/停止、拦截日志都在这个页面", SDK,
            sdk = "vpn.open_page", note = VPN_NOTE)
        cap("vpn.start", G21, "启动本地 VPN（已有授权时）",
            "若已授权直接启动；未授权会提示去 VPN 页点系统确认弹窗（能力库收不到 Activity result）", SDK,
            sdk = "vpn.start", note = VPN_NOTE)
        cap("vpn.stop", G21, "停止本地 VPN", "发送停止指令，关闭 tun 接口", SDK, sdk = "vpn.stop")
        cap("vpn.status", G21, "查看 VPN 状态与拦截计数", "运行中 / 模式 / 累计拦截或丢弃包数", SDK,
            sdk = "vpn.status")
        cap("vpn.log", G21, "查看 VPN 运行日志", "最近 120 条拦截与启动记录，只留内存", SDK,
            sdk = "vpn.log")
        cap("vpn.settings", G21, "打开系统 VPN 设置", "跳 VPN / 私人 DNS 设置页", SDK,
            sdk = "intent.vpn_settings")
        cap("vpn.blacklist_show", G21, "查看当前域名黑名单", "列出解析后的全部规则与条数", SDK,
            sdk = "vpn.blacklist_show")
        cap("vpn.blacklist_add", G21, "添加域名到黑名单", "追加一条，写 example.com 会连子域一起拦", SDK,
            params = listOf(TEXT_P.copy(label = "域名", default = "example.com")),
            sdk = "vpn.blacklist_add")
        cap("vpn.blacklist_del", G21, "从黑名单移除域名", "按精确匹配删除一行", SDK,
            params = listOf(TEXT_P.copy(label = "域名")), sdk = "vpn.blacklist_del")
        cap("vpn.blacklist_preset", G21, "恢复预设广告域名清单", "覆盖为内置的广告/统计域名", SDK,
            sdk = "vpn.blacklist_preset")
        cap("vpn.dns_probe", G21, "探测 VPN 与 DNS 状态", "dumpsys connectivity / ip rule / 路由表", SHELL,
            cmd = { "dumpsys connectivity 2>&1 | grep -iE 'VPN|dns|private' | head -60; echo '--- ip rule ---'; ip rule 2>&1; echo '--- private dns ---'; settings get global private_dns_mode 2>&1; settings get global private_dns_specifier 2>&1" })
        cap("vpn.private_dns_get", G21, "查询私人 DNS 模式", "global:private_dns_mode / specifier", SHELL,
            cmd = { "settings get global private_dns_mode; settings get global private_dns_specifier" },
            note = "若返回 hostname 表示系统在做 DoT，DNS 查询会绕过本工具的 tun，需先关掉。")
        cap("vpn.private_dns_off", G21, "关闭私人 DNS（DoT）", "settings put global private_dns_mode off", SHELL,
            risk = Risk.MEDIUM,
            cmd = { "settings put global private_dns_mode off 2>&1; settings get global private_dns_mode" },
            note = "让系统把 DNS 查询交给本地 VPN 的伪造 DNS 服务器；部分 ROM 会重置这个值。")
        cap("vpn.private_dns_auto", G21, "私人 DNS 改回自动", "opportunistic，恢复系统默认", SHELL,
            cmd = { "settings put global private_dns_mode opportunistic 2>&1; settings get global private_dns_mode" })

        // ==================== 22. 设备名称与状态栏秒数 ====================
        val G22 = "设备名称与状态栏"
        val NAME_P = ps("text", "设备名称", "My Android",
            "影响「关于手机」、蓝牙/Wi-Fi Direct/热点对外可见名；部分 ROM 读的是 ro.product.model，改不动")
        cap("sys.device_name_get", G22, "读取当前设备名称", "global:device_name / secure:bluetooth_name / system:device_name / net.hostname", SHELL,
            cmd = { "echo 'global:device_name ='; settings get global device_name 2>&1; " +
                "echo 'secure:bluetooth_name ='; settings get secure bluetooth_name 2>&1; " +
                "echo 'system:device_name ='; settings get system device_name 2>&1; " +
                "echo 'net.hostname ='; getprop net.hostname 2>&1; " +
                "echo 'ro.product.model ='; getprop ro.product.model 2>&1" })
        cap("sys.device_name_set", G22, "修改设备名称", "写 global:device_name，并尽量同步蓝牙名 / system 表，然后回读", SHELL,
            params = listOf(NAME_P),
            cmd = { "echo '=== 写入 ==='; settings put global device_name ${TEXT(it)} 2>&1; " +
                "settings put secure bluetooth_name ${TEXT(it)} 2>&1 || true; " +
                "settings put system device_name ${TEXT(it)} 2>&1 || true; " +
                "echo '=== 回读 ==='; settings get global device_name 2>&1; " +
                "settings get secure bluetooth_name 2>&1; echo '=== 蓝牙适配器名 ==='; " +
                "dumpsys bluetooth_manager 2>&1 | grep -i -m3 'name' || true" },
            note = "shell 自带 WRITE_SECURE_SETTINGS，能写 global/secure 表。改名后蓝牙/Wi-Fi Direct 一般要重开才刷新；部分 ROM 有私有键，回读没变就是 ROM 不认。")
        cap("sys.device_name_sdk", G22, "用公开 API 读设备名", "Settings.Global.getString(DEVICE_NAME)，无需任何权限", SDK,
            sdk = "sdk.device_name_get")
        cap("sys.device_name_bluetooth", G22, "只改蓝牙可见名", "settings put secure bluetooth_name", SHELL,
            params = listOf(NAME_P),
            cmd = { "settings put secure bluetooth_name ${TEXT(it)} 2>&1; settings get secure bluetooth_name 2>&1" })

        // v22：之前的注释和做法是错的，纠正如下。
        // AOSP 从 Android 11 起，SystemUI 的 Clock.java 里就有
        //   public static final String CLOCK_SECONDS = "clock_seconds";
        // 它通过 TunerService 注册 ContentObserver 监听 Settings.Secure 的这个键，
        // 值一变化就 onTuningChanged → updateShowSeconds()，状态栏立即刷新。
        // 厂商删掉的只是「系统界面调节工具 / System UI Tuner」的 UI 入口，功能代码还在 ——
        // 所以 `settings put secure clock_seconds 1` 免 root、免「修改系统设置」开关就能生效。
        //
        // 两个必须注意的点（也是 v21 失败的原因）：
        //  1) ContentObserver 只在「值发生变化」时触发。若之前已经是 1，再 put 1 不刷新；
        //     必须先写 0 再写 1。vivo 官方社区里 Sam Helper 的「手动关闭再重新开启」就是这一步。
        //  2) 不要 `am force-stop com.android.systemui`：vivo 守护会立刻拉起并可能丢状态。
        //     防重启失效用的是 killall，不是 force-stop（且只在确实需要时才做）。
        val CLOCK_KEY = "clock_seconds"
        val CLOCK_NS = listOf("secure", "system")
        fun clockRead(): String = "echo '=== clock_seconds 当前值（哪张表有值就说明本机读哪张）==='; " +
            listOf("secure", "system", "global").joinToString("; ") { ns ->
                "echo -n '$ns/$CLOCK_KEY = '; settings get $ns $CLOCK_KEY 2>&1"
            } +
            "; echo '=== SystemUI 与调谐器入口 ==='; pm path com.android.systemui 2>&1; " +
            "pm dump com.android.systemui 2>&1 | grep -i -m5 'tuner.TunerActivity' || echo '(TunerActivity 未在 dump 中出现)'; " +
            "echo '=== 说明 ==='; echo 'AOSP Clock.java 监听 Settings.Secure 的 clock_seconds；'; " +
            "echo '厂商只是隐藏了 System UI Tuner 入口，功能代码通常仍在。'"
        /** 写值：可选「先写相反值再写目标值」，强制触发 ContentObserver */
        fun clockWrite(v: String, toggle: Boolean): String {
            val opposite = if (v == "1") "0" else "1"
            val head = "echo '=== clock_seconds（$CLOCK_KEY）==='; " +
                "echo '切换前：'; " +
                CLOCK_NS.joinToString("; ") { ns -> "echo -n '$ns = '; settings get $ns $CLOCK_KEY 2>&1" } + "; "
            val pre = if (toggle)
                "echo '--- 步骤1：先写 $opposite 触发一次变化 ---'; " +
                    CLOCK_NS.joinToString("; ") { ns -> "settings put $ns $CLOCK_KEY $opposite 2>&1" } +
                    "; sleep 1; "
            else ""
            val set = "echo '--- 步骤2：写目标值 $v ---'; " +
                CLOCK_NS.joinToString("; ") { ns -> "settings put $ns $CLOCK_KEY $v 2>&1" } + "; "
            val tail = "echo '=== 回读 ==='; " +
                CLOCK_NS.joinToString("; ") { ns -> "echo -n '$ns = '; settings get $ns $CLOCK_KEY 2>&1" } +
                "; echo '=== 结果判定 ==='; " +
                "echo 'Clock.java 通过 TunerService 的 ContentObserver 监听该键，值变化会立即刷新状态栏，不需要 force-stop SystemUI。'; " +
                "echo '看状态栏 2~3 秒；若仍无秒数，先跑「探测秒数键」，再试「防重启失效：killall SystemUI」。'; " +
                "echo '若全部无效，说明这台 ROM 真的改写了 Clock 逻辑 —— 把幻·实验室/蓝河工具箱的 APK 给我反编译确认。'"
            return head + pre + set + tail
        }
        fun clockReset(): String =
            CLOCK_NS.joinToString("; ") { ns -> "settings delete $ns $CLOCK_KEY 2>&1 || true" } +
                "; echo '=== 已删除 clock_seconds，回读 ==='; " +
                CLOCK_NS.joinToString("; ") { ns -> "echo -n '$ns = '; settings get $ns $CLOCK_KEY 2>&1" } +
                "; echo '删除本身也是一次值变化，状态栏会恢复默认（只显示时分）。'"
        cap("sys.clock_seconds_on", G22, "状态栏时钟显示秒数（免 root）",
            "写 secure/system 的 clock_seconds，先 0 后 1 强制刷新 TunerService", SHELL,
            risk = Risk.LOW, cmd = { clockWrite("1", toggle = true) },
            note = "AOSP 原生就支持：SystemUI 的 Clock.java 监听 Settings.Secure 的 clock_seconds，" +
                "厂商只是隐藏了「系统界面调节工具」的入口，功能代码还在。shell 直接写 secure 表即可，" +
                "不需要 root、不需要「修改系统设置」开关。关键是**先写 0 再写 1** —— 值不变的话 ContentObserver 不会触发刷新。")
        cap("sys.clock_seconds_off", G22, "状态栏时钟隐藏秒数", "clock_seconds 写 0（值变化即生效）", SHELL,
            risk = Risk.LOW, cmd = { clockWrite("0", toggle = false) })
        cap("sys.clock_seconds_toggle", G22, "切换刷新显秒（先关后开）",
            "0 → sleep 1 → 1，等价于 Sam Helper 里「手动关闭再重新开启」", SHELL,
            risk = Risk.LOW, cmd = { clockWrite("1", toggle = true) },
            note = "状态栏已经开了但不刷新、或重启后失效时用这条。vivo 官方社区教的就是这一步。")
        cap("sys.clock_seconds_get", G22, "探测本 ROM 的 clock_seconds", "读 secure/system/global 三张表 + SystemUI 调谐器入口", SHELL,
            cmd = { clockRead() },
            note = "哪张表返回了具体值，就说明本机读哪张；三张全 null 只是没写过，不代表不支持。")
        cap("sys.clock_seconds_reset", G22, "删除 clock_seconds（恢复默认）", "settings delete secure/system 的 clock_seconds", SHELL,
            risk = Risk.LOW, cmd = { clockReset() })
        cap("sys.clock_seconds_killall", G22, "防重启失效：killall SystemUI",
            "killall com.android.systemui（不是 am force-stop），让 SystemUI 重读设置", SHELL,
            risk = Risk.MEDIUM,
            cmd = { "echo '=== 重新写入并 killall SystemUI ==='; " +
                CLOCK_NS.joinToString("; ") { ns -> "settings put $ns $CLOCK_KEY 0 2>&1" } +
                "; sleep 1; " +
                CLOCK_NS.joinToString("; ") { ns -> "settings put $ns $CLOCK_KEY 1 2>&1" } +
                "; killall com.android.systemui 2>&1 || echo '(killall 不可用或权限不足，可改用「重启设备」)'; " +
                "echo '状态栏会消失 1~3 秒后恢复；开机后仍想保持显秒，重跑一次本能力即可。'" },
            note = "教程里防「重启失效」用的是 killall，不是 am force-stop。vivo 守护会立刻拉起 SystemUI；" +
                "若 killall 后状态栏没回来，锁屏再解锁或重启设备。")
        cap("sys.clock_seconds_one", G22, "只写指定的一个秒数键", "自己指定 namespace / key / value，用于已查到 ROM 私有键的情况", SHELL,
            params = listOf(
                ps("ns", "namespace", "secure", "", listOf("secure", "system", "global")),
                ps("key", "键名", "clock_seconds"),
                ps("value", "值", "1", "", listOf("0", "1"))
            ),
            cmd = { "settings put ${p(it, "ns")} ${KEY(it)} ${V(it)} 2>&1; " +
                "settings get ${p(it, "ns")} ${KEY(it)} 2>&1; " +
                "echo '（不 force-stop SystemUI；TunerService 的 ContentObserver 会自己刷新）'" })

        // ---- System UI Tuner：厂商藏起来的那个入口，以及它管得着的其他键 ----
        cap("sys.tuner_open", G22, "打开系统界面调节工具（System UI Tuner）",
            "pm enable + am start com.android.systemui/.tuner.TunerActivity", SHELL,
            cmd = { "pm enable com.android.systemui/.tuner.TunerActivity 2>&1; " +
                "am start -n com.android.systemui/.tuner.TunerActivity 2>&1" },
            note = "这就是爱玩机工具箱「系统界面调节工具」按钮干的事。OriginOS 5 起 vivo 把里面的「时间」选项删了，" +
                "所以直接用上面「状态栏时钟显示秒数」写 clock_seconds；若报 Activity 不存在，说明 ROM 彻底移除了该入口。")
        cap("sys.tuner_icon_blacklist", G22, "隐藏 / 恢复状态栏图标",
            "Settings.Secure 的 icon_blacklist（SystemUI Tuner 原生键），逗号分隔图标名", SHELL,
            risk = Risk.MEDIUM,
            params = listOf(TEXT_P.copy(default = "wifi,bluetooth", hint = "常见：wifi / bluetooth / mobile / alarm / clock / battery / volume")),
            cmd = { "settings put secure icon_blacklist ${TEXT(it)} 2>&1; " +
                "echo '=== 回读 ==='; settings get secure icon_blacklist 2>&1; " +
                "echo '（清空即可恢复：把参数留空再执行一次）'" },
            note = "StatusBarIconController 读的就是这个键，也是很多玩机工具「隐藏状态栏图标」的底层。留空恢复全部。")
        cap("sys.tuner_demo_allowed", G22, "允许 / 关闭 Demo Mode（演示模式）",
            "Settings.Global 的 sysui_demo_allowed，配合 am broadcast 用", SHELL,
            risk = Risk.MEDIUM,
            params = listOf(ON_P.copy(default = "true", hint = "true=允许 / false=关闭")),
            cmd = { "settings put global sysui_demo_allowed ${ON(it)} 2>&1; " +
                "echo '=== 回读 ==='; settings get global sysui_demo_allowed 2>&1; " +
                "echo '进入：am broadcast -a com.android.systemui.demo -e command enter'; " +
                "echo '退出：am broadcast -a com.android.systemui.demo -e command exit'" },
            note = "Demo Mode 只是模拟状态栏（截图用），不是显秒；厂商 ROM 可能不响应这些广播。")

        // ==================== 23. 设置直达 ====================
        // v23：原来叫「安卓原生设置直达」是名不副实 —— ACTION_SETTINGS 在 OriginOS 5 上
        // 被 vivo 解析到 VivoSettings 定制首页（大标题「设置」+ 账号卡片 + 飞行模式/WLAN…）。
        // 幻·实验室「原生设置」用的是显式组件 com.android.settings/com.vivo.settings.VivoSubSettings，
        // 出来的才是 AOSP 原生分类（网络和互联网 / 已连接的设备 / 提示音和振动…）。
        val G23 = "设置直达（含 AOSP 原生）"
        val PAGE_P = ps("page", "设置页", "ACTION_SETTINGS", "从列表里选，反射读 Settings.ACTION_* 常量",
            SettingsActions.fields, SettingsActions.labels)
        cap("settings.native_home", G23, "打开厂商设置首页（ACTION_SETTINGS）",
            "隐式 ACTION_SETTINGS；OriginOS 5 上会落到 vivo 定制设置，**不是** AOSP 原生", SDK,
            sdk = "intent.settings_home",
            note = "要 AOSP 原生首页请用下面「打开 AOSP 原生设置」。厂商把 ACTION_SETTINGS 的默认响应者改成了自己的首页。")
        cap("settings.aosp_home", G23, "★ 打开 AOSP 原生设置（幻·实验室同款）",
            "显式 am start -n com.android.settings/com.vivo.settings.VivoSubSettings，多级回退", SHELL,
            cmd = { OriginOsExtras.openAospScript() },
            note = "用户截图实锤：幻·实验室执行结果写着 `Starting: Intent { cmp=com.android.settings/com.vivo.settings.VivoSubSettings }`，" +
                "之后出现的是 AOSP 原生分类页。隐式 ACTION_SETTINGS 被 vivo 劫持到 VivoSettings，所以必须用显式组件。" +
                "脚本会逐级试 VivoSubSettings → SettingsHomepageActivity → .Settings，命中即停，并打印每次尝试的输出。")
        cap("settings.aosp_component", G23, "自定义组件打开原生设置",
            "自己填 包名/类名，默认就是 VivoSubSettings；适合别的 ROM 换入口", SHELL,
            params = listOf(ps("comp", "组件（包名/类名）", OriginOsExtras.VIVO_AOSP_COMPONENT,
                "先用「探测本机原生设置组件」查出真实组件名")),
            cmd = { OriginOsExtras.openAospScript(it["comp"]) },
            note = "留空走自动多级回退；填了就优先试你给的这个。am start 失败时退出码仍可能是 0，脚本靠输出文本判定。")
        cap("settings.aosp_page", G23, "用显式组件跳 AOSP 原生子页",
            "am start -n <组件> -a <action>，避免子页也被 vivo 接管", SHELL,
            params = listOf(
                ps("action", "Action 字符串", "android.settings.WIFI_SETTINGS",
                    "完整 action；可先跑「探测本机可用的设置页」复制"),
                ps("comp", "组件（包名/类名）", OriginOsExtras.VIVO_AOSP_COMPONENT)
            ),
            cmd = { OriginOsExtras.aospPageScript(it["action"].orEmpty(), it["comp"].orEmpty()) })
        cap("settings.aosp_probe", G23, "探测本机原生设置组件",
            "列出 com.android.settings 里所有 Settings/SubSettings/Vivo* Activity，并看 ACTION_SETTINGS 解析到谁", SHELL,
            cmd = { OriginOsExtras.probeScript() },
            note = "用来找这台 ROM 真正的原生入口；同时会显示 ACTION_SETTINGS 被劫持到了哪个组件。")
        cap("settings.native_page", G23, "直达任意原生设置子页", "反射 Settings.ACTION_*，45 个页面可选（中文标签）", SDK,
            params = listOf(PAGE_P, PKG_P.copy(default = "", hint = "仅标注「需要包名」的页要填，可点下面按钮选应用")),
            sdk = "intent.settings_page",
            note = "标注了「需要包名」的页会自动带上当前包名（可用「选择应用」改）。部分厂商 ROM 隐藏了某些 Activity，打不开会如实报错。")
        cap("settings.native_probe", G23, "探测本机可用的设置页", "列出反射得到的所有 ACTION_* 字符串，标出本机 SDK 没有的", SDK,
            sdk = "sdk.settings_probe")
        cap("settings.native_component", G23, "直接启动 Settings 主 Activity（兼容备用）",
            "走同一套多级组件回退，不再硬写 .Settings", SHELL,
            cmd = { OriginOsExtras.openAospScript("com.android.settings/.Settings") },
            note = "旧版只试 com.android.settings/.Settings，在 OriginOS 上多半失败；现在会继续试 VivoSubSettings 等。")
        cap("settings.native_page_shell", G23, "用 action 字符串强制跳设置页", "am start -a <action>，可跳 SDK 里反射不到的隐藏页", SHELL,
            params = listOf(ps("action", "Action 字符串", "android.settings.SETTINGS",
                "完整 action，如 android.settings.DEVICE_INFO_SETTINGS；可先跑「探测本机可用的设置页」复制")),
            cmd = { "am start -a ${p(it, "action")} 2>&1" })
        cap("settings.native_settings_provider", G23, "读取 Settings Provider 全部表", "settings list global / secure / system（shell）", SHELL,
            cmd = { "echo '=== global ==='; settings list global 2>&1 | head -80; " +
                "echo '=== secure ==='; settings list secure 2>&1 | head -80; " +
                "echo '=== system ==='; settings list system 2>&1 | head -80" })

        // ==================== 24. 分区镜像（root）====================
        val G24 = "分区镜像（root）"
        val PART_P = ps("part", "分区名", "boot",
            "填 /dev/block/by-name/ 下的名字，如 boot / vbmeta / persist / modem；先跑「列出全部分区」")
        // v51：所有要填路径的能力，执行弹窗里直接开内置文件管理器选，不用手打长路径。
        // 选择器跟随文件管理器同一套列目录逻辑（应用自身 → Shizuku → Root 自动升级）。
        val IMG_P = ps("img", "镜像文件绝对路径", "/sdcard/Download/HyperToolbox/boot.img",
            "设备上的真实路径，content:// URI 需先转成 /storage/emulated/0/... 形式；可点下方按钮选", picker = "file")
        val OUT_P = ps("out", "输出镜像路径", "/sdcard/Download/HyperToolbox/part.img",
            "可点下方按钮选「当前目录」再补文件名", picker = "path")
        val BACKUP_P = ps("backup", "备份目录路径", "/sdcard/Download/HyperToolbox/ziku-20261108-000000",
            "可点下方按钮直接选目录", picker = "dir")
        val TIMEOUT_P = ps("timeout", "超时（秒）", "600", "大分区 dd 可能要几分钟；上限 3600")
        cap("part.list", G24, "列出全部分区与大小", "/dev/block/by-name 软链 + /proc/partitions + 动态分区信息", ROOT_ONLY,
            cmd = { PartitionScripts.list() })
        cap("part.size", G24, "查询单个分区大小", "blockdev --getsize64 + /proc/partitions", ROOT_ONLY,
            params = listOf(PART_P), cmd = { PartitionScripts.size(PartitionScripts.safePart(it["part"])) })
        cap("part.read", G24, "读取分区到镜像文件", "dd if=/dev/block/by-name/<part> of=<out> bs=4M", ROOT_ONLY,
            risk = Risk.HIGH, params = listOf(PART_P, OUT_P, TIMEOUT_P),
            cmd = { PartitionScripts.read(PartitionScripts.safePart(it["part"]), q(it["out"])) },
            note = "读的是原始块设备，镜像可能很大；输出路径要落在 /sdcard/Download 这类可写目录。")
        cap("part.write", G24, "刷写镜像到分区", "dd if=<img> of=/dev/block/by-name/<part>，刷写前自动备份原分区", ROOT_ONLY,
            risk = Risk.DANGER, params = listOf(PART_P, IMG_P, TIMEOUT_P),
            cmd = { PartitionScripts.write(q(it["img"]), PartitionScripts.safePart(it["part"])) },
            note = "⚠ 刷错分区 = 变砖。务必确认分区名与镜像匹配（动态分区设备上 boot/vendor_boot/vbmeta 尤其危险）。" +
                "刷写前会把原分区 dd 到 /sdcard/Download/HyperToolbox/<part>-before-flash.img，出事可用「刷写分区」把它写回去。")
        cap("part.flash_image", G24, "老式 flash_image 通道", "flash_image <part> <img>，老设备/老 Recovery 用", ROOT_ONLY,
            risk = Risk.DANGER, params = listOf(PART_P, IMG_P),
            cmd = { PartitionScripts.flashImage(q(it["img"]), PartitionScripts.safePart(it["part"])) })
        cap("part.verify", G24, "校验镜像 / 备份", "sha256sum -c SHA256SUMS.txt", ROOT_ONLY,
            params = listOf(BACKUP_P), cmd = { PartitionScripts.verify(q(it["backup"])) })
        cap("part.dynamic", G24, "查看动态分区（super）", "lpdump + lpunpack 可用性 + 挂载点", ROOT_ONLY,
            cmd = { PartitionScripts.dynamic() })
        cap("part.ziku_list", G24, "列出字库 / 基带相关分区", "按 modemst/fsg/efs/nvram/persist 等关键字过滤 by-name", ROOT_ONLY,
            cmd = { "echo '=== 字库 / 校准相关分区 ==='; ls /dev/block/by-name/ 2>&1 | grep -iE '^(modemst|fsg|efs|nvram|nvdata|nvcfg|protect|proinfo|persist|frp|oem|carrier|sec|devinfo|param|para|metadata|misc|modem|dsp|tz|keymaster|cmnlib|lk|boot_para|seccfg|otp)' || echo '(没匹配到)'; echo '=== 提醒 ==='; echo '字库 = EFS / modemst / NVRAM 一类含 IMEI、基带校准、网络锁的分区。'" })
        cap("part.backup_ziku", G24, "备份字库（一键 dd + 打包）",
            "自动探测全部字库/基带/校准分区，逐个 dd 到 Download，生成 SHA256SUMS 与 tar.gz", ROOT_ONLY,
            risk = Risk.MEDIUM, params = listOf(TIMEOUT_P),
            cmd = { PartitionScripts.backupZiku() },
            note = "⚠ 备份含 IMEI、基带校准、网络锁与密钥材料，绝对别外传。恢复必须用同一台、同一系统版本；" +
                "换机/跨大版本写回去可能无服务甚至变砖。分区多时 dd 要几分钟，别只看 20 秒超时。")
        cap("part.restore_ziku", G24, "恢复字库备份", "把备份目录里的 .img 逐个写回同名 by-name 分区", ROOT_ONLY,
            risk = Risk.DANGER, params = listOf(BACKUP_P, TIMEOUT_P),
            cmd = { PartitionScripts.restoreZiku(q(it["backup"])) },
            note = "⚠ 极度危险：会覆盖 EFS / modemst / NVRAM。仅在同一台设备、同一固件版本、确有备份校验通过时执行。" +
                "本设备不存在的分区会自动跳过。写完建议重启并核对 IMEI / 信号。")

        // ==================== 25. 拨号暗码 ====================
        // 爱玩机工具箱「应用暗码查寻：发现暗码 56 个」的原理：
        // 遍历所有包里注册 android.provider.Telephony.SECRET_CODE +
        // android_secret_code://<host> 的 receiver，host 就是暗码。
        // `dumpsys package r` 会把 Receiver Resolver Table 打出来，shell(2000) 即可，不需要 root。
        val G25 = "拨号暗码"
        val CODE_P = ps("code", "暗码数字", "2288",
            "只填中间数字，如 2288 → *#*#2288#*#*；别带星号井号")
        val SCAN_TIMEOUT_P = ps("timeout", "超时（秒）", "60", "dumpsys 输出可能较大")
        cap("code.scan", G25, "★ 扫描本机全部拨号暗码（中文清单）",
            "dumpsys package r 找所有 SECRET_CODE 接收器，解析出 暗码 / 应用名 / 接收器 / 完整拨号串", SHELL,
            params = listOf(SCAN_TIMEOUT_P),
            cmd = { OriginOsExtras.scanScript() },
            transform = OriginOsExtras::format,
            note = "对应爱玩机工具箱「应用暗码查寻」那一页。输出里每个暗码都给出 *#*#<code>#*#* 与对应组件，" +
                "末尾保留原始 dumpsys 片段供核对。若解析为 0 条，看原始片段或跑「原始 dumpsys 片段」。")
        cap("code.scan_raw", G25, "原始 dumpsys 片段（暗码）", "不做解析，直接看 Receiver Resolver Table 原始文本", SHELL,
            params = listOf(SCAN_TIMEOUT_P),
            cmd = { OriginOsExtras.rawScript() },
            note = "ROM 改了 dumpsys 打印格式时用它；重点找 `Host: \"xxxx\"` 和 `android_secret_code://xxxx`。")
        cap("code.known", G25, "内置常见 / vivo 暗码速查",
            "幻·实验室首页 + 爱玩机工具箱暗码查询里出现的那些，带中文用途说明", SDK,
            sdk = "sdk.secret_known",
            note = "这些是从你给的截图里抄下来的，未逐条实机验证；完整清单以「扫描本机拨号暗码」为准。")
        cap("code.dial", G25, "打开拨号盘填入暗码", "ACTION_DIAL + tel:*#*#<code>#*#*（不会自动拨出）", SDK,
            params = listOf(CODE_P), sdk = "intent.secret_dial",
            note = "只把串填进拨号盘，最后一个字符输完系统才发 SECRET_CODE 广播。要跳过拨号盘用下一条。")
        cap("code.broadcast", G25, "直接发送 SECRET_CODE 广播",
            "am broadcast -a android.provider.Telephony.SECRET_CODE -d android_secret_code://<code>", SHELL,
            risk = Risk.MEDIUM, params = listOf(CODE_P),
            cmd = { OriginOsExtras.broadcastScript(it["code"].orEmpty().filter { it.isDigit() || it == '*' || it == '#' }) },
            note = "等价于拨号盘输完 *#*#<code>#*#* 后系统发的那条广播，绕过拨号盘解析。部分 ROM 要求接收器所在应用至少被手动打开过一次。")
        cap("code.mmi", G25, "拨 MMI / USSD 形式（*#code#）",
            "ACTION_DIAL + tel:*#<code>#；和 *#*# 包裹的 SECRET_CODE 是两套机制", SDK,
            params = listOf(CODE_P), sdk = "intent.secret_mmi",
            note = "幻·实验室「版本测试 *#225#」「IMEI *#06#」属于这一类，不会走 SECRET_CODE 广播。")
        cap("code.package", G25, "查某个应用注册了哪些暗码",
            "dumpsys package <包名> 里过滤 android_secret_code", SHELL,
            params = listOf(PKG_P.copy(default = "com.android.phone")),
            cmd = { OriginOsExtras.packageScript(it["pkg"].orEmpty()) },
            note = "适合定点排查，比如 com.android.phone / com.vivo.cota。包名可点「选择应用」。")

        // ==================== 26. 任意 Activity 跳转 ====================
        // 用户：「都做了跳转原生设置，为什么不再加上随便跳转 activity 呢，sdk 跳不到就用 shell 跳，
        //       shell 不行就用 root，还有可能无可启动 activity。」
        // 实现：cap.backends = SDK_SHELL（SDK → SHIZUKU → ROOT），Engine 的自动升级链天然满足。
        // 关键是：SDK 的 launch() 在 Activity 不存在时抛异常返回 false；shell 层脚本必须用
        // grep 判定失败并 exit 2，否则 am start 退出码 0 会让引擎误以为成功、不再升到 root。
        val G26 = "任意 Activity 跳转"
        val COMP_FULL_P = ps("comp", "组件（包名/类名）", OriginOsExtras.VIVO_AOSP_COMPONENT,
            "如 com.android.settings/com.vivo.settings.VivoSubSettings；也支持 pkg/.Cls 简写")
        val ACT_A_P = ps("action", "Action（可选）", "", "如 android.settings.WIFI_SETTINGS；留空只按组件跳")
        val DATA_P = ps("data", "Data URI（可选）", "", "如 package:com.example.app / content://…")
        val USER_P = ps("user", "用户 ID（可选）", "", "多用户/工作资料时填，留空=当前用户")
        val EXTRAS_P = ps("extras", "字符串 extras（可选）", "", "格式 k=v,k2=v2；仅 shell/root 层生效")
        cap("activity.start", G26, "★ 启动任意 Activity（SDK→shell→root）",
            "填组件名直接跳；SDK 失败自动升 Shizuku，再失败升 root，失败原因全打印", SDK_SHELL,
            risk = Risk.MEDIUM,
            params = listOf(COMP_FULL_P, ACT_A_P, DATA_P, USER_P, EXTRAS_P),
            sdk = "intent.start_component",
            cmd = { ToolboxV24.startActivityScript(it) },
            note = "「无可启动 Activity」的 5 种原因：类名错/版本里没有(Error type 3)、exported=false" +
                "(Permission Denial，root 也不一定绕得过，这是 AMS 框架校验)、组件要签名权限、包没装在当前 user、" +
                "厂商删了该 Activity。root 层会额外试 cmd activity start-activity 与 --user 0，并打印 resolve-activity 结果。" +
                "脚本靠输出文本判定失败（am start 失败时退出码仍可能是 0），失败即 exit 2 触发升级。")
        cap("activity.implicit", G26, "用 Action 隐式启动（SDK→shell→root）",
            "只给 action，由系统解析；没有响应者时如实报「无可启动 Activity」", SDK_SHELL,
            params = listOf(ACT_A_P.copy(default = "android.settings.SETTINGS"), DATA_P, USER_P, EXTRAS_P),
            sdk = "intent.start_implicit",
            cmd = { ToolboxV24.startImplicitScript(it) })
        cap("activity.probe", G26, "★ 探测组件是否可启动（无可启动 Activity 诊断）",
            "查包是否安装、Manifest 里有没有该类、resolve-activity 结果、全部 Activity 清单", SHELL,
            params = listOf(COMP_FULL_P),
            cmd = { ToolboxV24.probeScript(it) },
            note = "跳不动先跑这条。它会明确告诉你是「类不存在」「exported=false」「要权限」「用户不对」还是「整包没入口」。")
        cap("activity.list", G26, "列出应用全部 Activity（中文清单）",
            "dumpsys package 的 Activity Resolver Table，输出可直接复制去跳转", SHELL,
            params = listOf(PKG_P.copy(default = "com.android.settings")),
            cmd = { ToolboxV24.listActivitiesScript(it) },
            transform = ToolboxV24::formatActivities,
            note = "能列出来 ≠ 能启动。exported=false 或带权限的仍会被 AMS 拒绝，先用「探测组件是否可启动」。")
        cap("activity.resolve", G26, "查 Action 由谁响应", "cmd package resolve-activity --brief -a <action>", SHELL,
            params = listOf(ACT_A_P.copy(default = "android.settings.SETTINGS")),
            cmd = { "echo '=== resolve-activity ==='; cmd package resolve-activity --brief -a ${p(it, "action")} 2>&1 | head -20; " +
                "echo '--- 完整版 ---'; cmd package resolve-activity -a ${p(it, "action")} 2>&1 | head -40" },
            note = "用来解释为什么 ACTION_SETTINGS 在 OriginOS 上跳到 vivo 定制首页（v23 那个坑）。")

        // ==================== 27. 直驱供电（v31：真实键已落地，一键可用） ====================
        val G27 = "直驱供电（OriginOS）"
        // 用户在本机实测提供并验证：写 1 能读回 1、可持久化；验证后已还原 0。
        val DIRECT_NOTE = "键由用户实测提供：secure/settings_battery_charge_director（主）与 " +
            "secure/settings_battery_charge_director_game_cube（游戏魔盒），0=关 / 1=开。" +
            "官方条件：有线充电中且电量>20%，单次充电生效、拔线自动关。\n" +
            "零参数一键，不用先探测找键名；每个键写完都回读，不一致就 exit 2 自动升级到 Root，不装成功。"

        cap("power.direct_main_on", G27, "★ 直驱供电 · 开（一键）",
            "settings put secure settings_battery_charge_director 1 + 回读校验", SHELL,
            risk = Risk.MEDIUM, cmd = { ToolboxV24.directPowerToggle("main", true) },
            note = DIRECT_NOTE)
        cap("power.direct_main_off", G27, "★ 直驱供电 · 关（一键）",
            "settings put secure settings_battery_charge_director 0 + 回读校验", SHELL,
            risk = Risk.MEDIUM, cmd = { ToolboxV24.directPowerToggle("main", false) },
            note = DIRECT_NOTE)
        cap("power.direct_game_on", G27, "★ 游戏魔盒直驱供电 · 开（一键）",
            "settings put secure settings_battery_charge_director_game_cube 1 + 回读校验", SHELL,
            risk = Risk.MEDIUM, cmd = { ToolboxV24.directPowerToggle("game", true) },
            note = DIRECT_NOTE + "\n游戏魔盒 / 游戏侧边栏那份是独立键，和系统主开关互不影响。")
        cap("power.direct_game_off", G27, "★ 游戏魔盒直驱供电 · 关（一键）",
            "settings put secure settings_battery_charge_director_game_cube 0 + 回读校验", SHELL,
            risk = Risk.MEDIUM, cmd = { ToolboxV24.directPowerToggle("game", false) },
            note = DIRECT_NOTE)
        cap("power.direct_all_on", G27, "★ 两个开关都开（一键）",
            "主 + 游戏魔盒两个键一起写 1，逐个回读", SHELL,
            risk = Risk.MEDIUM, cmd = { ToolboxV24.directPowerToggle("all", true) },
            note = DIRECT_NOTE)
        cap("power.direct_all_off", G27, "★ 两个开关都关 / 恢复默认（一键）",
            "主 + 游戏魔盒两个键一起写 0，逐个回读", SHELL,
            risk = Risk.MEDIUM, cmd = { ToolboxV24.directPowerToggle("all", false) },
            note = DIRECT_NOTE + "\n想知道改完到底生效没有，跑下面「查看直驱供电开关状态」。")
        cap("power.direct_status", G27, "★ 查看直驱供电开关状态",
            "读两个键 + dumpsys battery 充电条件 + secure 表全部直驱相关键", SHELL,
            cmd = { ToolboxV24.directPowerStatus() },
            note = "纯只读。null 表示这台 ROM 没有这个键；值为 1 但没插线 / 电量≤20% 时硬件不会真的走直驱。")

        cap("power.direct_ui", G27, "打开电池 / 直驱供电设置页",
            "SDK→shell 显式组件→root→隐式 action，多级回退", SDK_SHELL,
            sdk = "intent.battery_health",
            cmd = { ToolboxV24.directPowerUiScript() },
            note = "官方路径：设置>电池>电池健康与充电>直驱供电；也可控制中心快捷图标或游戏侧边栏>游戏工具。" +
                "必须插着有线充电器且电量>20% 开关才可用，单次充电生效、拔线自动关闭。" +
                "现在一般不用进 GUI 了，上面 6 条一键直接写键。")
        cap("power.battery_state", G27, "查看电池 / 充电状态", "dumpsys battery + 充电相关属性", SHELL,
            cmd = { "echo '=== dumpsys battery ==='; dumpsys battery 2>&1 | head -30; " +
                "echo '=== 充电属性 ==='; getprop | grep -iE 'charging|battery|charge|usb' | head -30" })

        // ↓ 下面两条降级为「高级 / 实验」，不再是普通用户的使用前置步骤
        cap("power.direct_probe", G27, "探测本机直驱供电相关键（找新键用）",
            "列 Settings 三表 / getprop / dumpsys battery 里 charge|bypass|direct|drive|supply 相关项", SHELL,
            cmd = { ToolboxV24.directPowerProbe() },
            note = "v31 起两个真实键已内置成一键开关，**不用再先跑这条找键名**。保留给别的 ROM / 新固件找新键用。" +
                "探测本身不写任何值。")
        cap("power.direct_set", G27, "写入任意直驱供电键（高级 / 实验）",
            "自己填 namespace / key / value，写前写后都回读", SHELL,
            risk = Risk.MEDIUM,
            params = listOf(
                ps("ns", "namespace", "secure", "", listOf("global", "system", "secure")),
                KEY_P.copy(default = ToolboxV24.DIRECT_MAIN, hint = "默认已是实测主开关键，一般不用改"),
                VALUE_P.copy(default = "1")
            ),
            cmd = { ToolboxV24.directPowerSet(it) },
            note = "一般用不到：上面 6 条一键能力已经内置两个实测键且带回读校验。" +
                "这条留给别的 ROM 或新键做实验。别乱改 charge 相关系统属性。")

        // ==================== 28. 锁屏与休眠 ====================
        val G28 = "锁屏与休眠"
        val SLEEP_TIMEOUT_P = ps("value", "自动锁屏时间", "60000",
            "选中文标签即可，不用记毫秒", ToolboxV24.TIMEOUT_OPTIONS, ToolboxV24.TIMEOUT_LABELS)
        cap("screen.timeout_set", G28, "★ 自动锁屏时间调整（中文档位）",
            "settings put system screen_off_timeout，写前写后都回读", SETTINGS_CHAIN,
            params = listOf(SLEEP_TIMEOUT_P),
            secureKey = "system:screen_off_timeout",
            cmd = { ToolboxV24.screenTimeoutScript(it) },
            note = "15秒/30秒/1分/2分/5分/10分/30分/永不休眠。「永不」= 2147483647（Integer.MAX_VALUE）。" +
                "写的是 Settings.System，持久化到 /data/system/users/0/，重启保留；部分 ROM 的设置 UI 会覆盖它。" +
                "与分组「系统设置」里那条 sys.screen_timeout 是同一个键，这里只是做成不用记毫秒的中文档位。")
        cap("screen.timeout_get", G28, "查看当前锁屏时间", "回读 screen_off_timeout 与 stay_on_while_plugged_in", SHELL,
            cmd = { ToolboxV24.screenTimeoutRead() })
        cap("screen.stay_on", G28, "充电时保持唤醒", "settings put system stay_on_while_plugged_in 位掩码", SETTINGS_CHAIN,
            risk = Risk.MEDIUM,
            params = listOf(ps("value", "掩码", "0", "0=关闭 1=AC 2=USB 4=无线 7=全部",
                listOf("0", "1", "2", "4", "7"), listOf("关闭", "仅 AC", "仅 USB", "仅无线", "全部"))),
            secureKey = "system:stay_on_while_plugged_in",
            cmd = { "echo '=== 充电时保持唤醒 ==='; settings put system stay_on_while_plugged_in ${V(it)} 2>&1; " +
                "settings get system stay_on_while_plugged_in 2>&1" },
            note = "开发调试用；长期开着插电时屏幕不熄，注意烧屏。")
        cap("screen.reset", G28, "恢复默认锁屏时间", "写回 60000（1 分钟）并关闭充电保唤醒", SHELL,
            cmd = { "echo '=== 恢复默认 ==='; settings put system screen_off_timeout 60000 2>&1; " +
                "settings put system stay_on_while_plugged_in 0 2>&1; " +
                "echo -n 'screen_off_timeout = '; settings get system screen_off_timeout 2>&1; " +
                "echo -n 'stay_on_while_plugged_in = '; settings get system stay_on_while_plugged_in 2>&1" })

        // ==================== 29. 权限整合控制台 ====================
        // 用户：「权限管理做成整合的吧，拒绝，允许，忽略（空白信息），查看授权状态」
        // 这四种动作对应两层：pm grant/revoke（运行时权限）+ cmd appops set（MODE_*）。
        // 「忽略」= MODE_IGNORED，返回空数据而不是抛 SecurityException，应用不会「不给权限就罢工」。
        val G29 = "权限整合控制台"
        val PERM_MODE_P = ps("mode", "动作", "status", "一条能力里整合四种动作 + 状态查看",
            listOf("grant", "deny", "ignore", "default", "status"),
            listOf("允许", "拒绝", "忽略（空白信息）", "交还默认", "查看授权状态"))
        cap("perm.console", G29, "★ 权限控制台（允许 / 拒绝 / 忽略 / 查看）",
            "选应用+权限+动作，一条能力搞定；状态查看输出中文清单", SHELL,
            risk = Risk.HIGH,
            params = listOf(PKG_P, PERM_P, PERM_MODE_P),
            cmd = { ToolboxV24.permConsoleScript(it) },
            transform = ToolboxV24::formatPermConsole,
            note = "允许 = pm grant + appops allow；拒绝 = pm revoke + appops deny（会抛 SecurityException，应用可能罢工）；" +
                "忽略（空白信息）= appops ignore，应用照常运行但拿到空联系人/空剪贴板/空位置，就是权限狗那第三个选项；" +
                "交还默认 = appops default。查看授权状态会把 dumpsys 的 granted= 与 appops 的 mode= 翻成中文清单。" +
                "AppOps op 名由运行时权限自动映射，报 Unknown operation 时可在终端里直接试大写 op 名或数字编号。")
        cap("perm.console_batch", G29, "批量设置某应用全部运行时权限",
            "按常见运行时权限列表逐条 grant 或 revoke", SHELL,
            risk = Risk.HIGH,
            params = listOf(PKG_P, ps("mode", "动作", "grant", "",
                listOf("grant", "revoke"), listOf("全部允许", "全部撤销"))),
            cmd = {
                val p = PKG(it)
                val m = it["mode"].orEmpty()
                PermissionCatalog.COMMON_RUNTIME.joinToString("; ") { perm -> "$m $p '$perm' 2>&1" } +
                    "; echo '=== 完成（部分权限不受 pm grant 管，会如实报错）==='"
            },
            note = "只对 declared 且 protection 为 dangerous 的有效；signature 级权限 pm grant 会被拒，输出里能看到。")

        // ==================== 30. 应用动作（可单独挑执行方式） ====================
        // 用户截图里那种「强行停止 / 停用 / 隐藏 / 暂停」各自配一个执行方式下拉。
        // 之前同一个动作被拆成两条能力（app.hide 走 pm hide、dpm.hide_app 走 Dhizuku），
        // 没法在一个动作里挑。这里收拢成一条，同时带 sdkAction(dpm.*) 和 command(pm *)，
        // 于是 DO / Dhizuku / Shizuku / Root 四层都能跑，执行弹窗里可单独指定。
        val G30 = "应用动作（可选执行方式）"
        val ACT_USER_P = ps("user", "目标用户", "",
            "留空=当前用户；auto=自动探测工作资料/分身；也可直接填数字 ID（用「列出用户」查）")
        val ACT_ON_P = ps("on", "动作", "true", "true=执行 / false=反向恢复",
            listOf("true", "false"), listOf("执行", "反向恢复"))
        val DO_SHELL = listOf(Backend.DO, Backend.DHIZUKU, Backend.SHIZUKU, Backend.ROOT)
        cap("act.force_stop", G30, "★ 强行停止（选 Shizuku / Root）",
            "am force-stop；执行弹窗里可固定用某个后端", SHELL,
            risk = Risk.MEDIUM, params = listOf(PKG_P, ACT_USER_P),
            cmd = { ToolboxV26.forceStop(it) },
            note = "可选方式：Shizuku / Root / 炼妖壶·Insular（对工作资料用户执行）。" +
                "设备所有者没有 force-stop 的 DPM 接口，所以不列 DO / Dhizuku。")
        cap("act.disable", G30, "★ 停用 / 启用应用（选 Shizuku / Root）",
            "pm disable-user / pm enable，图标从启动器消失", SHELL,
            risk = Risk.MEDIUM, params = listOf(PKG_P, ACT_ON_P, ACT_USER_P),
            cmd = { ToolboxV26.disable(it) },
            note = "on=true 停用、false 启用。DPM 没有等价的整包停用接口（只有隐藏与暂停），故只列 shell 两层。")
        cap("act.hide", G30, "★ 隐藏应用（DO / Dhizuku / Shizuku / Root）",
            "setApplicationHidden 或 pm hide；一条动作四种执行方式", DO_SHELL,
            risk = Risk.HIGH, params = listOf(PKG_P, ACT_ON_P, ADMIN_P, ACT_USER_P),
            sdk = "dpm.hide_app", cmd = { ToolboxV26.hide(it) },
            note = "on=true 隐藏、false 取消隐藏。DO=本应用自己就是设备所有者（本地 DPM 直调）；" +
                "Dhizuku=借共享的 owner 身份；Shizuku/Root=pm hide，可带 --user 指向工作资料。" +
                "四条方式都可在执行弹窗的「执行方式」里固定下来，互不干扰。")
        cap("act.suspend", G30, "★ 暂停 / 挂起应用（DO / Dhizuku / Shizuku / Root）",
            "setPackagesSuspended 或 pm suspend；冻结后台、图标置灰", DO_SHELL,
            risk = Risk.HIGH, params = listOf(PKG_P, ACT_ON_P, ADMIN_P, ACT_USER_P),
            sdk = "dpm.suspend_app", cmd = { ToolboxV26.suspend(it) },
            note = "on=true 暂停、false 解挂。数据保留，只是不能跑。" +
                "⚠ 挂起按 suspendingPackage 归属：桌面弹「已被工作政策禁用」的 DPM 来源挂起，" +
                "shell 的 pm unsuspend 清不掉（会返回成功但状态不变），必须用与设置者相同的 owner 走 DO/Dhizuku。" +
                "脚本已加回读校验，状态没变会如实报失败并继续升级，不再装成功。" +
                "部分 Android 版本的 pm suspend 不带 --user，脚本会先试 --user、报不支持就回退当前用户并如实打印。")
        cap("act.freeze_state", G30, "★ 识别冻结状态与来源（先看这个）",
            "dumpsys 里读各 User 的 hidden / suspended / enabled / suspendParams，判断是谁冻的", SHELL,
            params = listOf(PKG_P), cmd = { ToolboxV26.freezeState(it) },
            note = "OwnDroid 那个「挂起」开关读的就是这些字段。先看清楚来源再选执行方式：" +
                "DPM 来源走 DO/Dhizuku，shell 来源走 Shizuku，别拿 pm unsuspend 去解 DPM 的挂起。")
        cap("act.dpm_freeze_state", G30, "DO 视角：识别挂起 / 隐藏状态",
            "isApplicationHidden / isPackageSuspended / isUninstallBlocked",
            listOf(Backend.DO, Backend.DHIZUKU),
            params = listOf(PKG_P, ADMIN_P), sdk = "dpm.freeze_state",
            note = "用与设置者相同的 owner admin 读状态，比 dumpsys 更贴近 OwnDroid 的开关。" +
                "会先自动申请 delegation-package-access 委托。")
        // v50：原来只声明 Backend.DO，而 DO 后端要求「本应用自己被设为设备所有者/资料所有者」。
        // 通过 Dhizuku 共享 DO 的用户（本应用不是 owner）会让这条永远判不可执行，
        // 首页因此显示「616 条里只能执行 615 条」—— root 也补不上，因为计数只按声明的后端列表算。
        // 读的是同一组 isApplicationHidden / isPackageSuspended / isUninstallBlocked，
        // Dhizuku 通道 v28 已修好 owner Context，真实可跑，不是假放行。
        cap("act.do_status", G30, "设备所有者视角：查隐藏 / 暂停状态",
            "isApplicationHidden / isPackageSuspended / isUninstallBlocked",
            listOf(Backend.DO, Backend.DHIZUKU),
            params = listOf(PKG_P, ADMIN_P), sdk = "dpm.hide_status",
            note = "优先走本应用自设 DO/PO 的本地 DPM；没设过则经 Dhizuku 共享的 owner 读同一组状态。" +
                "与「★ 识别冻结状态与来源」读的是同一组字段，只是这条保留 DO 视角的标题。")
        cap("act.dhizuku_diag", G30, "★ Dhizuku 调用身份诊断（先看这个）",
            "打印 DPM 实例自报包名 / owner 包名 / uid / scopes / activeAdmins", listOf(Backend.DHIZUKU),
            params = listOf(ADMIN_P), sdk = "dpm.diag",
            note = "「DPM 实例自报包名」必须等于 Dhizuku owner 包名。不等就会报 " +
                "`Caller with uid X is not <包名>`，隐藏/挂起/状态查询全被拒（v27 的病根）。")
        cap("act.grant_delegation", G30, "★ 申请 Dhizuku 包访问委托",
            "setDelegatedScopes(DELEGATION_PACKAGE_ACCESS)，让隐藏/挂起接口能被调用", SDK,
            sdk = "sdk.grant_delegation",
            note = "走 Dhizuku 代理时本应用只是 delegate，没有这个 scope 调 setPackagesSuspended 会被系统" +
                "拒绝（v26 那个 SecurityException）。执行 DO/Dhizuku 的隐藏/挂起时会再自动确保一次，" +
                "这条可以单独手动跑、看当前生效的 scopes。")
        cap("act.status", G30, "查看应用动作状态（全用户）",
            "列用户、禁用列表、dumpsys 里的隐藏/挂起字段、appops", SHELL,
            params = listOf(PKG_P), cmd = { ToolboxV26.status(it) },
            note = "先跑这条再决定用哪个方式，改完再跑一次核对。")
        cap("act.unfreeze_root", G30, "root 强制解冻（改系统状态文件）",
            "直接改 package-restrictions.xml 的 suspended / hidden / enabled 位", ROOT_ONLY,
            risk = Risk.DANGER, params = listOf(PKG_P), cmd = { ToolboxV26.unfreezeRoot(it) },
            note = "最后手段：DO/Dhizuku 都解不掉、又不方便回原工具时用。会自动备份成 .hyperbak，" +
                "改完必须重启或软重启框架才生效。跨 Android 版本字段名可能不同，优先用正常路径。")
        cap("act.soft_reboot", G30, "软重启框架（ADB 标准 stop; start）",
            "直接 stop; start 重启 zygote / framework，不再 killall system_server / am restart", ROOT_ONLY,
            risk = Risk.DANGER, cmd = { ToolboxV26.softReboot() },
            note = "ADB 本来就有的命令；改完 package-restrictions.xml 或 policy 后执行，会短暂黑屏。")
        cap("act.mode_clear", G30, "清空所有能力的执行方式覆盖",
            "把每条能力都恢复成「跟随全局策略」", SDK,
            sdk = "sdk.clear_cap_modes",
            note = "只清「每条能力单独指定」的设置，不动首页的全局后端策略。")

        // ==================== 31. 按键模拟（一键） ====================
        // 每个按钮都在能力表里有一条对应能力：可搜索、可单独指定后端、可复制命令；
        // 面板只是免填 KeyEvent 码的快捷入口，真正的执行仍走 Engine 的升级链。
        val G31 = "按键模拟（一键）"
        KeyPad.all.forEach { k ->
            val c = k.command
            cap("key.${k.id}", G31, "按键 · ${k.label}", c, SHELL,
                risk = if (k.caution) Risk.MEDIUM else Risk.LOW,
                cmd = { _ -> c },
                note = k.note + "\n也可以点「能力库」顶部的按键面板一键发送，不用记码。")
        }
        // ==================== 32. 系统洞察 / 应用详情（v32） ====================
        // 带 pkg 的 7 条会自动出现在「应用 → 点某个应用」的能力列表里，
        // 另外 AppsScreen 弹窗把这 4 类做成置顶按钮，不用翻 500 条能力。
        val G32 = "系统洞察 · 应用详情"
        val DAYS_P = ps("days", "统计天数", "7", "", listOf("1", "3", "7", "14", "30"),
            listOf("今天", "最近 3 天", "最近 7 天", "最近 14 天", "最近 30 天"))

        cap("insight.wifi_pass", G32, "★ 查看已保存 WiFi 密码",
            "读 WifiConfigStore.xml 的 SSID / PreSharedKey，读不到自动升级 Root", SHELL,
            risk = Risk.MEDIUM, cmd = { AppExtras.wifiPasswordsScript() },
            note = "配置在 /data/misc/apexdata/com.android.wifi/（A11+）或 /data/misc/wifi/（A10-），" +
                "目录 0700，Shizuku(2000) 通常读不到 → 脚本 exit 2 → Engine 自动升 Root。\n" +
                "没有 root 的退路：WiFi 设置 → 已连接网络 → 分享 → 二维码，扫码文本里带密码。\n" +
                "WPA2-Enterprise / WPA3-SAE 的凭据可能存成证书或加密 blob，不一定有明文。⚠ 密码属敏感信息。")
        cap("insight.wifi_share_ui", G32, "打开 WiFi 设置页（分享二维码）",
            "am start -a android.settings.WIFI_SETTINGS", SHELL,
            cmd = { "am start -a android.settings.WIFI_SETTINGS 2>&1; echo '进去后点已连接网络 → 分享，二维码里能看到密码（免 root）'" },
            note = "上面那条读不到配置文件时的免 root 退路。")

        cap("insight.usage_sdk", G32, "★ 查看使用情况（按应用前台时长排行）",
            "UsageStatsManager.queryUsageStats，中文清单 + 最近使用时间", SDK,
            params = listOf(DAYS_P), sdk = "sdk.usage_stats",
            note = "需要用户手动授予「使用情况访问」（PACKAGE_USAGE_STATS），adb / root 都替你点不了这个开关。" +
                "没授权会如实报并指路；不想授权就用下面 shell 版（dumpsys usagestats，无需授权）。")
        cap("insight.usage_shell", G32, "使用情况（shell 版，无需授权）",
            "dumpsys usagestats：按包字段 + 最近事件 + 原始输出", SHELL,
            cmd = { AppExtras.usageShellScript() },
            note = "不需要「使用情况访问」授权，shell(2000) 可读。各 Android 版本 dump 格式差异大，末尾保留原始 100 行核对。")
        cap("insight.usage_events", G32, "使用情况 · 事件明细",
            "dumpsys usagestats 的 Event Log 段 + --checkin 机器可读格式", SHELL,
            cmd = { AppExtras.usageEventsScript() },
            note = "看「什么时候启动了哪个 Activity」用这条；按应用汇总用上面那条。")

        cap("insight.battery_rank", G32, "★ 查看应用耗电排行",
            "dumpsys batterystats 的 Estimated power use，把 UID 自动翻成包名并按 mAh 降序", SHELL,
            cmd = { AppExtras.batteryRankScript() },
            transform = AppExtras::formatBatteryRank,
            note = "系统「电池」页用的也是这套 BatteryStats 估算值（CPU/唤醒/网络时长模型），不是硬件实测电流。" +
                "统计自上次充满或上次 --reset 起累计，刚拔线时可能很小。末尾保留原始段，ROM 改格式也不丢信息。")
        cap("insight.battery_raw", G32, "耗电统计原始输出",
            "dumpsys batterystats 前 200 行，排行解析不出来时核对用", SHELL,
            cmd = { "dumpsys batterystats 2>&1 | head -200" })
        cap("insight.battery_ui", G32, "打开系统电池使用页",
            "am start -a android.intent.action.POWER_USAGE_SUMMARY", SHELL,
            cmd = { "am start -a android.intent.action.POWER_USAGE_SUMMARY 2>&1; echo '部分 ROM 会跳到 battery saver 页，属正常'" })
        cap("insight.battery_reset", G32, "重置耗电统计",
            "dumpsys batterystats --reset，从零开始累计", SHELL,
            risk = Risk.MEDIUM, cmd = { "dumpsys batterystats --reset 2>&1; echo '✓ 已重置，充满或拔线后开始新的统计周期'" },
            note = "只清统计计数器，不影响电池 / 应用数据。")

        cap("insight.crash_all", G32, "★ 全局崩溃 / ANR 总览",
            "logcat -b crash + DropBox data_app_crash + ActivityManager 记录", SHELL,
            cmd = { AppExtras.crashAllScript() },
            note = "logcat -b crash 是环形缓冲，重启后清空；DropBox 保留更久。看某个具体应用用下面「按应用抓崩溃」。")
        cap("insight.anr", G32, "ANR 抓取（DropBox + /data/anr）",
            "data_app_anr / system_app_anr + traces 文件列表", SHELL,
            cmd = { AppExtras.anrScript() },
            note = "/data/anr 下的 traces 通常只有 root 能读；shell 侧主要靠 DropBox。")

        // ↓ 下面 7 条都带 pkg，自动进入「应用 → 点某个应用」的能力列表
        cap("app.apk_info", G32, "★ APK 信息（版本 / 路径 / 大小 / 签名段）",
            "pm path + dumpsys package + stat + SHA256/MD5", SHELL,
            params = listOf(PKG_P), cmd = { AppExtras.apkInfoScript(it["pkg"].orEmpty()) },
            note = "含 versionName/Code、首次安装/更新时间、targetSdk、codePath、APK 大小与哈希、" +
                "dumpsys 里的原始签名段。要看**证书指纹**点下面那条 SDK 版（用公开 API 算，最准）。")
        cap("app.cert", G32, "★ APK 签名证书指纹（MD5 / SHA-1 / SHA-256）",
            "PackageManager.GET_SIGNING_CERTIFICATES，纯 SDK", SDK,
            params = listOf(PKG_P), sdk = "sdk.app_cert",
            note = "不需要 shell / root。输出 Subject / Issuer / 序列号 / 有效期 / 多签名 / 证书轮换历史。" +
                "两个 APK 的 SHA-256 一致 = 同签名，可直接覆盖安装。")
        cap("app.shortcuts", G32, "查看应用创建的快捷方式",
            "dumpsys shortcut 按包名过滤（静态 / 动态 / pinned）", SHELL,
            params = listOf(PKG_P), cmd = { AppExtras.shortcutsScript(it["pkg"].orEmpty()) },
            note = "ShortcutManager 只允许应用读自己的 pinned shortcuts，这里走 shell dumpsys 能看全部。" +
                "部分 ROM 把桌面图标存在 launcher.db（需 root），这条只覆盖系统 shortcut 服务里的记录。")
        cap("app.widgets", G32, "查看应用的小组件",
            "dumpsys appwidget 的 provider / 已放置 widget / host", SHELL,
            params = listOf(PKG_P), cmd = { AppExtras.widgetsScript(it["pkg"].orEmpty()) },
            note = "列的是「系统里注册 / 已放置」的 widget；Manifest 声明但从未被加载的 provider 可能不出现。")
        cap("app.shortcut_widget", G32, "★ 快捷方式 + 小组件（一键看两样）",
            "上面两条合并输出，应用详情页置顶按钮用这条", SHELL,
            params = listOf(PKG_P), cmd = { AppExtras.shortcutWidgetScript(it["pkg"].orEmpty()) },
            note = "应用详情页那个「🔖 快捷方式 / 小组件」按钮就是这条，包名自动带入。")
        cap("app.crash", G32, "★ 按应用抓崩溃 / ANR 日志",
            "logcat -b crash + DropBox data_app_crash / anr + 全量 logcat 过滤", SHELL,
            params = listOf(PKG_P), cmd = { AppExtras.crashLogScript(it["pkg"].orEmpty()) },
            note = "包名自动带入。崩溃日志可能含账号 / 路径 / 堆栈里的敏感串，复制出去前想清楚贴到哪。")
        cap("app.crash_save", G32, "导出该应用崩溃日志到 Download",
            "同上，但整段输出 tee 到 /sdcard/Download/crash_<pkg>_<时间>.log", SHELL,
            risk = Risk.MEDIUM, params = listOf(PKG_P),
            cmd = { AppExtras.crashLogScript(it["pkg"].orEmpty(), true) },
            note = "文件名带时间戳，不会覆盖旧日志。输出里会打印完整路径。")

        // 【v33】两个数据目录：也带 pkg，自动进「应用 → 点某个应用」列表
        cap("app.data_dirs", G32, "★ 查看应用两个数据目录（内部 + 外部）",
            "/data/user/0/<pkg> 与 /sdcard/Android/data/<pkg>（含 obb），带占用与顶层清单", SHELL,
            params = listOf(PKG_P), cmd = { FileOps.appDataDirsScript(it["pkg"].orEmpty()) },
            note = "「两个数据目录」= ① 内部私有 /data/user/0/<pkg>（/data/data 是软链，0700，shell 读不到）" +
                "② 外部私有 /sdcard/Android/data/<pkg>（另列 obb）。\n" +
                "读不到会如实写，不装成功；想真看内部就在应用详情页点「🗂 在文件管理器打开」自动升 Root，" +
                "或跑下面那条自动升级能力。⚠ 里面有账号 / 数据库 / 密钥。")
        cap("app.data_internal", G32, "内部数据目录（读不到自动升 Root）",
            "ls /data/user/0/<pkg> + shared_prefs/databases/files/cache 各自占用", SHELL,
            params = listOf(PKG_P), cmd = { FileOps.appDataInternalScript(it["pkg"].orEmpty()) },
            note = "脚本检测到 Permission denied 就 exit 2 → Engine 自动升级到 Root 重试。" +
                "没有 root 时会如实报失败，不会假装成功。")
        cap("app.data_external", G32, "外部数据目录（Android/data + obb）",
            "ls /sdcard/Android/data/<pkg> 与 /sdcard/Android/obb/<pkg>", SHELL,
            params = listOf(PKG_P), cmd = { FileOps.appDataExternalScript(it["pkg"].orEmpty()) },
            note = "Android 11+ 普通应用连别的包 Android/data 都读不了，shell / root 可以。卸载应用通常一起删掉。")

        // ==================== 33. 文件管理（轻量） ====================
        // UI 页面是首页「📂 文件管理器」/ 底部导航「文件」；这里把同样的命令做成能力，
        // 好处是能搜索、能单独指定 Shizuku / Root、能复制输出。
        val G33 = "文件管理（轻量）"
        val FILE_PATH_P = ps("path", "路径", "/sdcard",
            "完整路径，单引号自动加；支持空格。可点下方按钮用内置文件管理器选", picker = "path")
        val FILE_DST_P = ps("dst", "目标路径", "", "完整路径；重命名只填新名字也行。可点按钮先选目标目录", picker = "path")
        val FILE_KW_P = ps("kw", "关键词", "", "文件名片段，不区分大小写")
        val FILE_MODE_P = ps("mode", "权限", "644",
            "3~4 位八进制：644 / 777 / 4755（设置UID）/ 1777（粘滞）")

        cap("file.open_ui", G33, "★ 打开文件管理器页面",
            "切到「文件」页：浏览 / 复制 / 移动到 / 权限 / 多算法哈希 / 用其他应用打开", SDK,
            sdk = "sdk.open_files",
            note = "轻量版，不是 MT / NP 完整移植：没有双窗口、压缩解压、文本编辑保存、APK 反编译、缩略图。" +
                "\nv36：默认「应用自身」档（MANAGE_EXTERNAL_STORAGE，无需 shell）逛 /sdcard；" +
                "只有 /data/user/0/<pkg> 这类 0700 私有目录才需要切 Shizuku，读不到再升 Root。")
        cap("file.list", G33, "列出目录（中文清单）",
            "stat -c 结构化列目录，目录在前、按名排序，最多 300 项", SHELL,
            params = listOf(FILE_PATH_P),
            cmd = { FileOps.listCmd(it["path"].orEmpty()) },
            transform = FileOps::formatListing,
            note = "不用 ls -la 解析：各 ROM 时间列 2/3 段、ACL 的 +、SELinux 的 . 会让名字带空格时错位。" +
                "stat -c '%F|%A|%U|%G|%s|%y|%n' 格式固定，末尾保留原始输出核对。")
        cap("file.stat", G33, "查看文件 / 目录属性", "stat + 权限八进制 + 大小", SHELL,
            params = listOf(FILE_PATH_P), cmd = { FileOps.statCmd(it["path"].orEmpty()) })
        // v35：按用户要求去掉内置预览，文件页改成「用其他应用打开」；
        // 能力库补一条最低权限的列目录（不需要任何 shell 身份）。
        cap("file.list_local", G33, "★ 应用自身列目录（无需 shell / Shizuku / Root）",
            "java.io.File + 所有文件访问权限，纯 SDK 读 /sdcard", SDK,
            params = listOf(FILE_PATH_P), sdk = "sdk.file_list_local",
            note = "用户问「管理所有文件的权限不就可以了吗」—— 对 /sdcard 确实可以。" +
                "这条完全不碰 shell，属主/组用「app 视角」近似标注。" +
                "\n⚠ 边界：/data/user/0/<pkg> 是 0700 私有目录，MANAGE_EXTERNAL_STORAGE 也读不到，" +
                "只能用上面 `file.list` 走 Shizuku / Root。")
        cap("file.hash", G33, "★ 计算哈希（常用 4 + 扩展 3）",
            "MD5 / SHA-1 / SHA-256 / CRC32（常用）+ SHA-224/384/512（扩展）+ 大小", SHELL,
            params = listOf(FILE_PATH_P), cmd = { FileOps.hashCmd(it["path"].orEmpty()) },
            note = "v37：把建议里「MD5 / SHA-1 / SHA-256 / CRC32 够用」放前面，扩展三种保留（多给不亏，ROM 缺的跳过）。" +
                "全部 sum 工具本身就流式读；应用自身档用 64 KiB buffer 一次流式读喂给全部算法，几百 MB 不进内存也不读 7 遍。" +
                "\n这套摘要同时供「复制后校验 / 移动前校验 / 比较两个文件」复用。CRC32 不是密码学哈希。")
        val FILE_EXPECT_P = ps("expect", "期望 SHA-256", "",
            "64 位十六进制；只保留 0-9a-f，不会注入命令")
        cap("file.hash_verify", G33, "★ 用 SHA-256 校验文件",
            "算实际值并与期望值比对，不一致 exit 2", SHELL,
            params = listOf(FILE_PATH_P, FILE_EXPECT_P),
            cmd = { FileOps.hashVerifyCmd(it["path"].orEmpty(), it["expect"].orEmpty()) },
            note = "适合下完 ROM / 镜像后核对；期望值不是 64 位十六进制会直接拒绝执行。")
        cap("file.du", G33, "查看占用 du", "du -sh + 子项占用前 40 条", SHELL,
            params = listOf(FILE_PATH_P), cmd = { FileOps.duCmd(it["path"].orEmpty()) })
        cap("file.find", G33, "按名字查找文件",
            "find -maxdepth 2 -iname，最多 120 条", SHELL,
            params = listOf(FILE_PATH_P, FILE_KW_P),
            cmd = { FileOps.findCmd(it["path"].orEmpty(), it["kw"].orEmpty()) })
        cap("file.mkdir", G33, "新建文件夹", "mkdir -p", SHELL,
            risk = Risk.MEDIUM, params = listOf(FILE_PATH_P),
            cmd = { FileOps.mkdirCmd(it["path"].orEmpty()) },
            note = "填完整新路径，不是当前目录名。系统分区只读会失败并 exit 2 自动升级 Root。")
        cap("file.copy", G33, "复制文件 / 目录", "cp -r 源 → 目标", SHELL,
            risk = Risk.MEDIUM, params = listOf(FILE_PATH_P, FILE_DST_P),
            cmd = { FileOps.copyCmd(it["path"].orEmpty(), it["dst"].orEmpty()) })
        cap("file.move", G33, "重命名 / 移动（mv）", "mv 源 → 目标", SHELL,
            risk = Risk.MEDIUM, params = listOf(FILE_PATH_P, FILE_DST_P),
            cmd = { FileOps.moveCmd(it["path"].orEmpty(), it["dst"].orEmpty()) },
            note = "跨分区 mv 可能不支持，输出里会提示改用下一条「移动到」。")
        cap("file.move_to", G33, "★ 移动到（mv 原子优先 → 跨分区回退校验）",
            "同分区直接 rename；跨分区才 cp -a → size + SHA-256 → 删源", SHELL,
            risk = Risk.MEDIUM, params = listOf(FILE_PATH_P, FILE_DST_P),
            cmd = { FileOps.moveToCmd(it["path"].orEmpty(), it["dst"].orEmpty()) },
            note = "v37 按建议改顺序：① 先试 `mv` —— 同分区是 rename(2)，原子、瞬时，" +
                "SELinux 标签 / 属主 / xattr / 符号链接 / mtime 全跟着 inode 走，不丢属性也不慢一个数量级；" +
                "② 只有跨分区才回退 `cp -a`（失败退 `cp -r`）→ 比大小 → 比 SHA-256 → 一致才删源。" +
                "\n⚠ 补了 Android 特有坑：toybox `mv` 跨分区可能自己 copy+delete 且返回 0，" +
                "所以必须回读「源还在不在 / 目标在不在」判定是否真走了原子 rename，不能只看退出码。" +
                "\n目标已存在直接拒绝（不覆盖）；校验不通过保留源；只有「校验通过但删原失败」会提示两份都在。" +
                "\n跨分区副本不保证 SELinux 上下文一致，必要时看 `file.selinux` / `file.restorecon`。")
        cap("file.compare", G33, "★ 比较两个文件 / 目录是否相同",
            "并排列 size 与全部摘要；目录逐文件 SHA-256 清单比对", SHELL,
            params = listOf(FILE_PATH_P, FILE_DST_P),
            cmd = { FileOps.compareCmd(it["path"].orEmpty(), it["dst"].orEmpty()) },
            note = "v37 可复用动作之三：与「复制后校验 / 移动前校验」共用同一套校验逻辑。" +
                "\n普通文件比 size + SHA-256；目录各自生成「相对路径 → sha256」清单再 cmp（纯 POSIX，不依赖 sort -z）。" +
                "\n应用自身档用同一套 64 KiB 流式摘要并排输出，逐项标 ✓/✗。")
        cap("file.copy_verify", G33, "★ 复制并校验",
            "cp -a → size + SHA-256 → 通过才报成功", SHELL,
            risk = Risk.MEDIUM, params = listOf(FILE_PATH_P, FILE_DST_P),
            cmd = { FileOps.copyVerifyCmd(it["path"].orEmpty(), it["dst"].orEmpty()) },
            note = "v37 可复用动作之二：复制后不立刻报成功，先跑与「移动到」相同的 `verify_pair()`。" +
                "\n目标已存在拒绝覆盖；校验不通过会明说副本可能不完整。跨分区 cp 不保证 SELinux 标签 / xattr 一致。")
        cap("file.selinux", G33, "★ 查看 SELinux 上下文（ls -ldZ）",
            "ls -ldZ + getenforce + stat，说明 chmod 改不了什么", SHELL,
            params = listOf(FILE_PATH_P),
            cmd = { FileOps.selinuxLabelCmd(it["path"].orEmpty()) },
            note = "v37：`chmod 777` 只改 ugo mode 位，改不了 `u:object_r:app_data_file:s0` 这类标签。" +
                "Android 上标签往往比 mode 更要紧，改错可能导致应用读不到自己的数据。" +
                "\n同分区 mv / rename 会保留标签，跨分区 cp 不会。")
        val FILE_CTX_P = ps("ctx", "SELinux 上下文", "u:object_r:app_data_file:s0",
            "如 u:object_r:app_data_file:s0；字符已白名单过滤")
        cap("file.chcon", G33, "修改 SELinux 上下文 chcon（危险）",
            "chcon 指定上下文，需要 root 且 policy 允许", SHELL,
            risk = Risk.DANGER, params = listOf(FILE_PATH_P, FILE_CTX_P),
            cmd = { FileOps.chconCmd(it["path"].orEmpty(), it["ctx"].orEmpty()) },
            note = "enforcing 下常被拒；改错会让应用/系统读不到该文件。先用 `file.selinux` 看当前标签。")
        cap("file.restorecon", G33, "恢复默认 SELinux 上下文 restorecon（危险）",
            "restorecon -R 按 sepolicy 恢复，需要 root", SHELL,
            risk = Risk.DANGER, params = listOf(FILE_PATH_P),
            cmd = { FileOps.restoreconCmd(it["path"].orEmpty()) },
            note = "部分 ROM 没有 restorecon；跨分区复制后标签不对时可用它恢复。")
        cap("file.delete", G33, "删除文件 / 目录（rm -rf）",
            "不可撤销；UI 页面有二次确认与系统目录黑名单", SHELL,
            risk = Risk.DANGER, params = listOf(FILE_PATH_P),
            cmd = { FileOps.deleteCmd(it["path"].orEmpty()) },
            note = "能力库这边没有二次确认（执行弹窗本身就是确认动作），请自己核对路径。" +
                "文件管理器 UI 里会拦住 /、/sdcard、/data、/system 等关键目录。")
        cap("file.chmod", G33, "修改权限 chmod（回读判定 + 预设）", "chmod → 回读 %a 比对 → 不一致报 ✗", SHELL,
            risk = Risk.MEDIUM, params = listOf(FILE_PATH_P, FILE_MODE_P),
            cmd = { FileOps.chmodCmd(it["path"].orEmpty(), it["mode"].orEmpty()) },
            note = "v38 **修了假成功**：你在 /sdcard 上 chmod 666，命令返回 0 但 stat 仍是 660，" +
                "v37 只把实际值打印出来、结果头却还是「✓ 执行成功」。现在把期望与实际都补成 4 位字符串比对，" +
                "**不一致直接 exit 2 → 结果标 ✗ 未生效**，并自动用 Root 重试一次把两次输出都留着。" +
                "\n诊断会说明：/sdcard 是 FUSE/sdcardfs 模拟存储，内核不保存 POSIX mode 位，" +
                "mode 由挂载选项固定（常见 660/664/770），**切 Root 也不会变，不是权限不足**。" +
                "\n弹窗有 **600 / 644 / 700 / 755 / 777 预设 chips** + 九宫格 + 实时 `rw-r--r-- (644)`。" +
                "4=设置UID、2=设置GID、1=粘滞；符号链接会改到目标文件。" +
                "\n⚠ 只改 ugo 权限位，**不改 SELinux 上下文**，改错可能导致应用读不到自己的数据。")

        // ---------------- v38：所有者 / 用户组 / 修改时间 ----------------
        val FILE_UID_P = ps("uid", "所有者 UID", "", "纯数字；留空或 -1 = 保持原值。常见 0=root 1000=system 2000=shell")
        val FILE_GID_P = ps("gid", "用户组 GID", "", "纯数字；留空或 -1 = 保持原值。常见 1023=media_rw 1015=sdcard_rw")
        val FILE_TIME_P = ps("time", "时间 yyyy-MM-dd HH:mm:ss", "2026-10-20 22:45:59",
            "也接受 yyyy-MM-dd HH:mm / yyyyMMddHHmmss；touch -c 不创建文件")
        val FILE_REC_P = ps("rec", "递归 -R", "false", "目录内全部文件",
            listOf("false", "true"), listOf("不递归", "递归 -R"))

        cap("file.attr", G33, "★ 查看结构化属性（可改字段）",
            "stat 输出 KEY|VALUE 块，UI 属性弹窗直接解析", SHELL,
            params = listOf(FILE_PATH_P),
            cmd = { FileOps.attrCmd(it["path"].orEmpty()) },
            note = "v38：文件管理器点「ℹ️ 属性（可改）」走这个 —— 权限 / 所有者 / 用户组 / 修改时间" +
                "四行各带「修改」，参照 MT 的属性页。用 `__HT_ATTR_BEGIN__/END__` 块标记，只解析块内行，" +
                "不会被命令回显污染（v35 那个「滚木」假文件就是没做隔离）。")
        cap("file.chown", G33, "★ 更改所有者 / 用户组（回读判定）",
            "chown UID:GID → 回读 %u %g 比对", SHELL,
            risk = Risk.MEDIUM, params = listOf(FILE_PATH_P, FILE_UID_P, FILE_GID_P, FILE_REC_P),
            cmd = { FileOps.chownCmd(it["path"].orEmpty(), it["uid"].orEmpty(), it["gid"].orEmpty(),
                it["rec"] == "true") },
            note = "v38 新功能，参照你给的 MT 属性页（`u0_a0 - 10000` / `media_rw - 1023`）。" +
                "UI 弹窗给常用 UID/GID 预设 chips + 数字输入，留空 = 保持；目录可勾递归 -R。" +
                "\n`chown uid:gid` 写法失败会自动退成 `chown` + `chgrp` 分两次重试。" +
                "\n**同样回读判定**：/sdcard 是 FUSE/sdcardfs，uid/gid 由挂载选项固定，" +
                "chown 常返回 0 却不生效 → 明确报 ✗ 并说明切 Root 也无效。" +
                "\n「应用自身」档没有 chown 的 File API，会直接拒绝而不是报成功；chown 一般需要 root。")
        cap("file.chgrp", G33, "更改用户组 chgrp（回读判定）",
            "只改 GID，等价于 chown 里 UID 留空", SHELL,
            risk = Risk.MEDIUM, params = listOf(FILE_PATH_P, FILE_GID_P, FILE_REC_P),
            cmd = { FileOps.chgrpCmd(it["path"].orEmpty(), it["gid"].orEmpty(), it["rec"] == "true") },
            note = "和 `file.chown` 共用回读逻辑；常用 GID：1023 media_rw、1015 sdcard_rw、1077 external_storage。")
        cap("file.ids", G33, "★ 查询本机 UID / GID 清单",
            "常用内置 id + pm list packages -U 应用 uid + 当前身份", SHELL,
            params = emptyList(),
            cmd = { FileOps.idsCmd() },
            note = "改所有者前先跑这条，参考 MT 属性页那种 `名字 - 数字`。输出含应用 uid、" +
                "`id` 当前身份，并写明 /sdcard 上 chown 不生效的边界。")
        cap("file.touch_time", G33, "★ 更改修改时间（回读判定）",
            "touch -c -t YYYYMMDDHHmm.ss → 回读 stat %y 比对", SHELL,
            risk = Risk.MEDIUM, params = listOf(FILE_PATH_P, FILE_TIME_P),
            cmd = { FileOps.touchTimeCmd(it["path"].orEmpty(), it["time"].orEmpty(), false) },
            note = "v38 新功能，参照你给的 MT「修改时间」弹窗（输入框 + 当前时间 / 取消 / 确定）。" +
                "\n`touch -c` 不创建文件；指定时间用本地时间，与 `stat %y` 同一时区，回读前 19 字符比对。" +
                "**不一致报 ✗**，不拿 exit 0 当成功。符号链接默认改到目标文件。" +
                "\n「应用自身」档用 `File.setLastModified()` 并回读 `lastModified()` 判定（2 秒内容差）。")
        cap("file.touch_now", G33, "把修改时间设为当前时间",
            "touch -c → epoch 差值 ±3 秒判定", SHELL,
            risk = Risk.MEDIUM, params = listOf(FILE_PATH_P),
            cmd = { FileOps.touchTimeCmd(it["path"].orEmpty(), "", true) },
            note = "对应弹窗里的「当前时间」按钮。用 `date +%s` 与 `stat %Y` 的差值判定（容忍 3 秒执行延迟），" +
                "比逐秒比对字符串稳。")

        // ============================================================ v39：图 83 / 84 的建议 ============================================================
        val D = "$"   // Kotlin 模板里拼裸 $，避免 $(...) 被当成字符串模板

        val G34 = "应用备份 / 还原"
        val BK_PKG_P = ps("pkg", "包名", "com.example.app", "点下方按钮从已安装应用里选", picker = "app")
        val BK_FILE_P = ps("path", "备份文件 / 目录完整路径", "/sdcard/Download/HyperToolbox/backup/xxx.ab",
            "可点下方按钮从内置文件管理器选", picker = "path")
        val BK_ENTRY_P = ps("entry", "tar 条目名", "", "从「查看 .ab 内容」的输出里复制，如 apps/com.x/f/data.db")
        val BK_DST_P = ps("dst", "导出到", "", "留空 = Download/HyperToolbox/<文件名>；可点按钮选目录", picker = "dir")
        val BK_DIR_P = ps("path", "备份目录", "/sdcard/Download/HyperToolbox/backup/xxx-full-20261109-000000",
            "填 backup.root_full 打印的目录（含 ce.tar.gz / de.tar.gz / SHA256SUMS.txt）；可点按钮选", picker = "dir")
        val BK_SHARED_P = ps("shared", "含共享存储", "false", "true / false",
            listOf("false", "true"), listOf("不含", "包含"))
        val BK_WAIT_P = ps("wait", "等待系统确认框（秒）", "180", "没 root 时可调大，慢慢点确认",
            listOf("60", "180", "300", "600"), listOf("1 分钟", "3 分钟（推荐）", "5 分钟", "10 分钟"))

        cap("backup.bu", G34, "★ 备份应用数据（免 root → 自动升级 Root）",
            "先 bu backup 系统通道；空壳/失败自动升级 Root 打包 CE+DE", SHELL,
            risk = Risk.MEDIUM, params = listOf(BK_PKG_P, BK_SHARED_P, BK_WAIT_P),
            cmd = { BackupTools.buBackupScript(
                it["pkg"].orEmpty(), false, it["shared"] == "true",
                it["wait"].orEmpty().toIntOrNull() ?: 180) },
            rootCmd = { BackupTools.rootDataScript(it["pkg"].orEmpty()) },
            timeoutSec = 660,
            note = "**图 89 那条通道做实了**：`/system/bin/bu` 是 adb backup 的设备端实现，走 " +
                "system_server 里的 BackupManagerService，只接受 shell(2000)/root uid —— **Shizuku 就能调，不需要 root**。" +
                "\n执行顺序：① 预检 allowBackup / targetSdk / debuggable，明确拿不到就快速失败；" +
                "② 弹系统「备份我的数据」确认框，按上面选的档位等待；③ 回读文件头与大小，" +
                "1KB 空壳或任何失败都 `exit 2` → **v12 自动升级链切到 Root**，改跑 CE+DE 完整打包。" +
                "结果里会有「后端尝试记录」显示 `SHIZUKU ✗ → ROOT ✓`，不装成功。" +
                "\n**边界（不装万能）**：Android 12+ 起 targetSdk≥31 的应用数据被排除（除非 debuggable），" +
                "`allowBackup=false` 也拒；走「备份」语义，`cache` / `no_backup` 不在内，数据库经备份代理导出可能延迟。" +
                "\n**vivo 互传跨厂商那条做不进来**：它是 /system/priv-app 平台签名应用，在 OPPO/小米上由" +
                "「对方系统」的 backupmanager.impl 读数据再经私有协议交给它；单机第三方既没平台签名、也没对方系统，" +
                "所以不再留跳界面的假入口。要完整数据就是 Root CE+DE 这一条。")
        cap("backup.bu_all", G34, "免 root 备份全部用户应用（bu -all）",
            "bu backup -all -nosystem -apk -obb", SHELL,
            risk = Risk.MEDIUM, params = listOf(BK_SHARED_P, BK_WAIT_P),
            cmd = { BackupTools.buBackupScript(
                "", true, it["shared"] == "true", it["wait"].orEmpty().toIntOrNull() ?: 180) },
            timeoutSec = 660,
            note = "同样会弹系统确认框；系统应用用 -nosystem 排除。空壳判定与 backup.bu 一致，" +
                "但全部应用不自动升级 Root（root 那条按单包打包），失败会如实报错。")
        cap("backup.bu_restore", G34, "系统还原 .ab（bu restore）",
            "bu restore FILE，会弹系统确认框", SHELL,
            risk = Risk.DANGER, params = listOf(BK_FILE_P),
            cmd = { BackupTools.buRestoreScript(it["path"].orEmpty()) },
            timeoutSec = 660,
            note = "⚠ 还原会覆盖目标应用现有数据。加密备份需要密码，本工具不解；" +
                "PC 上可用 `java -jar abe.jar unpack x.ab x.tar 密码` 检查内容。")
        cap("backup.root_full", G34, "★ root 完整备份（APK + CE + DE + 外部数据）",
            "/data/user/0 (CE) + /data/user_de/0 (DE) + Android/data + APK + SHA256SUMS", ROOT_ONLY,
            risk = Risk.MEDIUM, params = listOf(BK_PKG_P),
            cmd = { BackupTools.rootDataScript(it["pkg"].orEmpty()) },
            timeoutSec = 660,
            note = "按你说的「有 root 时打包 data/data 下 CE+DE」做：CE=凭据加密存储 `/data/user/0/<pkg>`，" +
                "DE=设备加密存储 `/data/user_de/0/<pkg>`，另带外部私有目录、obb 与全部 split APK。" +
                "\n⚠ 内含账号、数据库、令牌和密钥材料，**别外传**；恢复必须同机同签名，跨版本可能让应用崩溃。")
        cap("backup.root_restore", G34, "root 恢复完整备份（危险）",
            "强停应用 → 解压 CE/DE → 回读属主", ROOT_ONLY,
            risk = Risk.DANGER, params = listOf(BK_PKG_P, BK_DIR_P),
            cmd = { BackupTools.rootRestoreScript(it["pkg"].orEmpty(), it["path"].orEmpty()) },
            timeoutSec = 660,
            note = "⚠ 会覆盖现有数据。keystore / 设备绑定密钥不会跟着回来，登录态可能失效；" +
                "建议恢复后重启一次。path 填 backup.root_full 打印的目录。")
        cap("backup.apk", G34, "提取 / 备份 APK（含 split）",
            "pm path → 复制到备份目录", SHELL,
            params = listOf(BK_PKG_P),
            cmd = { "echo '=== 备份 APK ==='; p=${q(it["pkg"].orEmpty())}; " +
                "mkdir -p ${BackupTools.DIR}; " +
                "pm path ${D}p | sed 's/^package://' | while read -r a; do cp \"${D}a\" ${BackupTools.DIR}/ 2>&1 && echo \"  ✓ ${D}a\"; done; " +
                "ls -lh ${BackupTools.DIR} | tail -12" },
            note = "配合 backup.root_full 就是完整备份；单独用只拿安装包。部分 ROM 的 shell 读不到 /data/app 会失败，改用 Root。")
        cap("backup.list", G34, "列出已有备份",
            ".ab / .tar.gz / SHA256SUMS", SHELL,
            cmd = { BackupTools.listScript() },
            note = "默认目录 ${BackupTools.DIR}。")
        cap("backup.ab_list", G34, "★ 查看 .ab 内容（含备份头，免 root）",
            "DEFLATE 解出 tar，列出全部条目与大小", SDK,
            risk = Risk.HIGH, params = listOf(BK_FILE_P), sdk = "sdk.backup_ab_list",
            note = "**.ab = `ANDROID BACKUP` 头 4 行 + DEFLATE 压缩 TAR**。这里用 InflaterInputStream " +
                "直接解出 tar 头列条目，最多 400 条；文件小（<2KB）会提示是空壳。" +
                "\n能读到应用数据库 / 令牌，只在你自己的备份上用。PC 上完整解包可用 " +
                "`java -jar abe.jar unpack x.ab x.tar`。")
        cap("backup.ab_extract", G34, "从 .ab 导出指定文件（免 root）",
            "按 tar 条目名另存到 Download", SDK,
            risk = Risk.HIGH, params = listOf(BK_FILE_P, BK_ENTRY_P, BK_DST_P),
            sdk = "sdk.backup_ab_extract",
            note = "条目名从 backup.ab_list 的输出里复制；加密备份不支持。")

        val G35 = "硬件自检"
        cap("hw.open_ui", G35, "★ 打开硬件自检页面",
            "传感器 / 坏点 / 触摸 / 振动 / 音频 / 指纹 / NFC / 电池", SDK,
            sdk = "sdk.open_hw",
            note = "全部公开 SDK，不需要 Shizuku / Root。屏幕坏点是纯色全屏轮播（点一下换色、双击退出），" +
                "触摸轨迹画整屏手指路径；麦克风振幅要运行时 RECORD_AUDIO，没授权会明说。")
        cap("hw.sensors_dump", G35, "传感器清单（dumpsys）",
            "dumpsys sensorservice", SHELL,
            cmd = { "echo '=== sensorservice ==='; dumpsys sensorservice 2>&1 | head -80; " +
                "echo '--- 输入设备 ---'; getevent -il 2>/dev/null | head -40 || true" },
            note = "和自检页的 SensorManager 清单互补：dumpsys 能看到内核侧注册了什么。")
        cap("hw.audio_dump", G35, "音频设备与路由（dumpsys audio）",
            "dumpsys audio + media.audio_flinger", SHELL,
            cmd = { "echo '=== dumpsys audio ==='; dumpsys audio 2>&1 | head -70; " +
                "echo '--- audio_flinger ---'; dumpsys media.audio_flinger 2>&1 | head -40" })
        cap("hw.battery_dump", G35, "电池健康与充电状态",
            "dumpsys battery / batterystats", SHELL,
            cmd = { "echo '=== dumpsys battery ==='; dumpsys battery 2>&1 | head -40; " +
                "echo '--- 电池属性 ---'; dumpsys batteryproperties 2>&1 | head -30 || true; " +
                "echo '--- 厂商健康（若有）---'; getprop | grep -iE 'battery.*(health|cycle|capacity)|cycle_count' | head -20 || true" })
        cap("hw.display_dump", G35, "显示 / 刷新率档位（dumpsys display）",
            "dumpsys display + SurfaceFlinger 支持档位", SHELL,
            cmd = { "echo '=== dumpsys display ==='; dumpsys display 2>&1 | grep -iE 'refresh|mode|fps|resolution|density' | head -50; " +
                "echo '--- wm ---'; wm size; wm density; " +
                "echo '--- SurfaceFlinger ---'; dumpsys SurfaceFlinger 2>&1 | grep -iE 'refresh|fps|display mode' | head -30" })
        cap("hw.nfc_settings", G35, "打开 NFC 设置",
            "am start -a android.settings.NFC_SETTINGS", SHELL,
            cmd = { "am start -a android.settings.NFC_SETTINGS 2>&1 || am start -a android.settings.WIRELESS_SETTINGS 2>&1" })

        val G36 = "通知历史（按应用筛选）"
        cap("notif.history_ui", G36, "★ 打开通知历史页面",
            "200 条环形缓冲 · 按应用筛选 / 搜索 / 复制", SDK,
            sdk = "sdk.open_notif_history",
            note = "扩自你已授权的通知使用权：结构化记录 POST / REMOVE 的标题、正文、包名、key、时间。" +
                "\n⚠ 能读到验证码与聊天预览，只在本机内存里，重启清空，不写文件不上传。")
        cap("notif.history_text", G36, "导出结构化通知历史（文本）",
            "全部记录，按时间倒序", SDK,
            risk = Risk.HIGH, sdk = "sdk.notif_history",
            note = "和旧的「通知事件历史」不同：这条按 POST/REMOVE 拆开标题与正文，方便长按局部复制。")
        cap("notif.history_pkg", G36, "按应用筛选通知历史",
            "填包名，留空 = 全部", SDK,
            risk = Risk.HIGH, params = listOf(ps("pkg", "包名", "", "留空 = 全部应用", picker = "app")),
            sdk = "sdk.notif_history_by_pkg",
            note = "页面里有应用名 chips，这条给能力库 / 复制用。")

        val G37 = "显示类整合（刷新率 / 超时 / 亮度 / 旋转）"
        val REFRESH_P = ps("v", "刷新率", "120", "",
            listOf("60", "90", "120", "144"), listOf("60 Hz（省电）", "90 Hz", "120 Hz", "144 Hz（最高）"))
        val BRIGHT_P = ps("v", "亮度", "128", "",
            listOf("0", "64", "128", "192", "255"),
            listOf("最暗 0", "25% 64", "50% 128", "75% 192", "最亮 255"))
        val ROT_P = ps("v", "旋转策略", "auto", "",
            listOf("auto", "0", "1", "2", "3"),
            listOf("自动旋转", "锁定竖屏", "锁定横屏", "反向竖屏", "反向横屏"))
        cap("disp.all_status", G37, "★ 显示类总览（一次读全部）",
            "刷新率 / 超时 / 亮度 / 自动亮度 / 旋转 / 密度 / 分辨率", SHELL,
            cmd = { "echo '=== 显示类总览 ==='; for k in peak_refresh_rate min_refresh_rate screen_off_timeout " +
                "screen_brightness screen_brightness_mode accelerometer_rotation user_rotation stay_on_while_plugged_in; do " +
                "printf '%-28s = %s\\n' \"${D}k\" \"${D}(settings get system ${D}k 2>&1)\"; done; " +
                "echo '--- wm ---'; wm size; wm density; " +
                "echo '--- 当前刷新率 ---'; dumpsys display 2>&1 | grep -i 'refreshRate' | head -5" },
            note = "和已有的分辨率 / 密度是同一家；先总览再挑单条改，改完再跑一次核对。")
        cap("disp.refresh", G37, "刷新率（中文档位 + 回读）",
            "peak_refresh_rate / min_refresh_rate，写前写后回读", SHELL,
            risk = Risk.MEDIUM, params = listOf(REFRESH_P),
            cmd = { v -> val x = v["v"].orEmpty().filter { it.isDigit() }.ifBlank { "120" }
                "echo '=== 刷新率 → $x Hz ==='; " +
                "echo \"改前：peak=${D}(settings get system peak_refresh_rate) min=${D}(settings get system min_refresh_rate)\"; " +
                "settings put system peak_refresh_rate $x; settings put system min_refresh_rate $x; " +
                "a=${D}(settings get system peak_refresh_rate); b=${D}(settings get system min_refresh_rate); " +
                "echo \"改后：peak=${D}a min=${D}b\"; " +
                "if [ \"${D}a\" = '$x' ] && [ \"${D}b\" = '$x' ]; then echo '✓ 回读一致'; " +
                "else echo '✗ 写入未生效（ROM 可能限制档位 / 覆盖了该键）'; exit 2; fi" },
            note = "档位必须在 `hw.display_dump` 列出的支持档位里；部分 ROM 用私有键控制，写入后会被系统改回。" +
                "\n和 v21 的 sys.refresh_rate 同一个键，这条只是中文下拉 + 回读判定。")
        cap("disp.timeout", G37, "自动锁屏时间（中文档位 + 回读）",
            "screen_off_timeout，写前写后回读", SHELL,
            risk = Risk.MEDIUM,
            params = listOf(ps("v", "超时", "60000", "毫秒",
                listOf("15000", "30000", "60000", "120000", "300000", "600000", "1800000", "2147483647"),
                listOf("15 秒", "30 秒", "1 分钟", "2 分钟", "5 分钟", "10 分钟", "30 分钟", "永不"))),
            cmd = { v -> val x = v["v"].orEmpty().filter { it.isDigit() }.ifBlank { "60000" }
                "echo \"改前：${D}(settings get system screen_off_timeout)\"; " +
                "settings put system screen_off_timeout $x; " +
                "g=${D}(settings get system screen_off_timeout); echo \"改后：${D}g\"; " +
                "if [ \"${D}g\" = '$x' ]; then echo '✓ 回读一致'; else echo '✗ 未生效'; exit 2; fi" },
            note = "2147483647 = 永不。充电时若开了「充电保持唤醒」会盖掉这个值，见 disp.stay_on。")
        cap("disp.brightness", G37, "亮度（中文档位 + 回读）",
            "screen_brightness 0~255，自动亮度会覆盖", SHELL,
            risk = Risk.MEDIUM, params = listOf(BRIGHT_P),
            cmd = { v -> val x = v["v"].orEmpty().filter { it.isDigit() }.ifBlank { "128" }
                "echo '=== 亮度 → $x ==='; " +
                "echo \"自动亮度：${D}(settings get system screen_brightness_mode)\"; " +
                "settings put system screen_brightness $x; g=${D}(settings get system screen_brightness); " +
                "echo \"回读：${D}g\"; " +
                "if [ \"${D}g\" = '$x' ]; then echo '✓ 回读一致'; else echo '✗ 未生效'; exit 2; fi" },
            note = "自动亮度 = 1 时系统会随时改这个值；想固定先关自动亮度（sys.brightness_mode）。")
        cap("disp.rotate", G37, "自动旋转策略（整合）",
            "自动 / 锁定四个方向，accelerometer_rotation + user_rotation", SHELL,
            risk = Risk.MEDIUM, params = listOf(ROT_P),
            cmd = { v -> val x = v["v"].orEmpty()
                if (x == "auto")
                    "settings put system accelerometer_rotation 1; " +
                        "echo \"accelerometer_rotation=${D}(settings get system accelerometer_rotation)\""
                else
                    "settings put system accelerometer_rotation 0; settings put system user_rotation $x; " +
                        "echo \"accelerometer_rotation=${D}(settings get system accelerometer_rotation) " +
                        "user_rotation=${D}(settings get system user_rotation)\"" },
            note = "和 v6 悬浮窗强制旋转（sdk.rot_*）不是一回事：那个是覆盖层，这个是系统设置。")
        cap("disp.stay_on", G37, "充电时保持唤醒",
            "stay_on_while_plugged_in 位掩码", SHELL,
            risk = Risk.MEDIUM,
            params = listOf(ps("v", "状态", "0", "",
                listOf("0", "1", "2", "4", "7"), listOf("关闭", "仅 AC", "仅 USB", "仅无线", "全部"))),
            cmd = { v -> val x = v["v"].orEmpty().filter { it.isDigit() }.ifBlank { "0" }
                "settings put system stay_on_while_plugged_in $x; " +
                "echo \"回读：${D}(settings get system stay_on_while_plugged_in)\"" },
            note = "开着时屏幕不受 screen_off_timeout 控制，调试完记得关。")
        cap("disp.density_reset", G37, "恢复默认密度 / 分辨率",
            "wm density reset + wm size reset", SHELL,
            risk = Risk.MEDIUM,
            cmd = { "echo '=== 恢复默认 ==='; wm density reset 2>&1; wm size reset 2>&1; " +
                "echo '--- 回读 ---'; wm size; wm density" },
            note = "改坏了用这条救回来；部分 ROM 的 wm size reset 需要重启才完全生效。")

        // ==================== 38. 曲线 / 监视器 / 后台应用（v43，Scene 风格） ====================
        val G38 = "曲线 · 监视器 · 后台应用"
        cap("scene.open_ui", G38, "★ 打开曲线 / 监视器页面",
            "充放电曲线（功率/电量/温度）、省电熄屏、六个悬浮窗、后台应用读取", SDK,
            sdk = "sdk.open_scene",
            note = "首页快捷入口「📈 充电 / 耗电曲线」也能进；本页不占底部导航（底栏保持 5 项）。")

        cap("scene.bg_apps", G38, "读取后台应用（dumpsys）",
            "dumpsys activity recents + processes，看最近任务与进程 oom 档位", SHELL,
            cmd = {
                "echo '=== 最近任务 ==='; " +
                "dumpsys activity recents 2>/dev/null | head -70; " +
                "echo; echo '=== 进程表（Proc / oom 档位） ==='; " +
                "dumpsys activity processes 2>/dev/null | grep -iE 'Proc #|oom:|curAdj|setAdj|cached' | head -90"
            },
            note = "ActivityManager.getRunningAppProcesses() 只能拿到本应用可见的进程；完整列表必须走 dumpsys。")

        cap("scene.proc_top", G38, "进程 CPU 排行（top）",
            "top -n 1，按 CPU 占用排序；ROM 不支持 -o 时自动回退", SHELL,
            cmd = { "top -n 1 -q -o PID,%CPU,ARGS 2>/dev/null | head -12 || top -n 1 2>/dev/null | head -16" },
            note = "Android 10+ 对 /proc 有 hidepid，普通应用读不到别的进程，需要 Shizuku/Root。")

        cap("scene.thermal_nodes", G38, "列出全部温度传感器（原始值）",
            "grep -H . /sys/class/thermal/thermal_zone*/temp|type，供诊断", SHELL,
            cmd = {
                "echo '=== thermal_zone 原始值（毫摄氏度；-273000 = 探头未连接） ==='; " +
                "grep -H . /sys/class/thermal/thermal_zone*/temp /sys/class/thermal/thermal_zone*/type 2>/dev/null | head -100"
            },
            note = "⚠ -273000 是高通驱动的「未连接」哨兵，不是真温度。悬浮窗的温度监视器已过滤并单独计数；" +
                "这条是原始输出，方便核对驱动。想看中文清单用「硬件自检」页。")

        cap("scene.current_nodes", G38, "读取电流 / 电压节点",
            "current_now、BatteryAverageCurrent、voltage_now + dumpsys battery", SHELL,
            cmd = {
                "echo '=== 内核电流节点 ==='; " +
                "grep -H . /sys/class/power_supply/battery/current_now " +
                "/sys/class/power_supply/battery/BatteryAverageCurrent " +
                "/sys/class/power_supply/battery/voltage_now " +
                "/sys/class/power_supply/battery/charge_full_design 2>/dev/null; " +
                "echo; echo '=== dumpsys battery ==='; dumpsys battery 2>/dev/null | head -24"
            },
            note = "读不到节点时曲线页显示「本机未提供」，不会拿 Int.MIN_VALUE 当负电量。")

        cap("scene.guard_stat", G38, "查看曲线守护进程状态",
            "检查 /data/local/tmp/hyper_curve_guard.stop 与相关 shell 进程", SHELL,
            cmd = {
                "echo '=== 守护退出标记 ==='; ls -l /data/local/tmp/hyper_curve_guard.stop 2>&1; " +
                "echo; echo '=== 相关进程 ==='; " +
                "ps -A 2>/dev/null | grep -E 'sleep 5|pidof|hyper_curve' | grep -v grep | head -20"
            })

        cap("scene.guard_stop", G38, "停止曲线守护进程",
            "写退出标记让守护循环自己退出，不用 pkill（避免匹配到执行它的 shell 自己）", SHELL,
            cmd = {
                "echo 1 > /data/local/tmp/hyper_curve_guard.stop && " +
                "echo '✓ 已写退出标记；守护进程下一轮循环（≤5s）会退出'"
            },
            note = "正常点「■ 停止记录」会自动撤销全部保活，这条是手动兜底。")

        cap("scene.curve_session", G38, "查看落盘的曲线采样 session",
            "读 session.csv 头尾，确认守护拉起后能恢复的数据有没有写进去", SHELL,
            cmd = {
                "F=/sdcard/Android/data/com.hyper.toolbox.debug/files/scene/session.csv; " +
                "echo '=== 文件 ==='; ls -l ${D}F 2>&1; " +
                "echo '=== 前 4 行 ==='; head -4 ${D}F 2>&1; " +
                "echo '=== 后 6 行 ==='; tail -6 ${D}F 2>&1"
            },
            note = "debug 包名带 .debug 后缀；release 包路径会变。每 10 个样本落一次盘。")

        cap("scene.cpu_gpu_shizuku", G38, "★ 诊断 CPU / GPU 读取通道（Shizuku）",
            "本地 /proc/stat 差值 + GPU sysfs 节点；普通应用被 SELinux 挡时走 Shizuku(shell 2000) 读", SHELL,
            cmd = {
                "echo '=== /proc/stat 双快照（CPU 占用） ==='; " +
                "head -1 /proc/stat; sleep 0.35; head -1 /proc/stat; " +
                "echo; echo '=== GPU 利用率节点 ==='; " +
                "grep -H . /sys/class/kgsl/kgsl-3d0/utilization " +
                "/sys/class/gpu/gpu0/utilization " +
                "/sys/devices/platform/kgsl-3d0.0/kgsl/kgsl-3d0/utilization " +
                "/sys/class/misc/mali0/utilization " +
                "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage 2>/dev/null; " +
                "echo; echo '=== 当前进程身份 ==='; id; " +
                "echo '=== 提示 ==='; " +
                "echo '应用自身读不到这些节点时，监视器会自动用本条同样的命令走 Shizuku 回退。'"
            },
            note = "悬浮窗「负载 / 迷你」显示「未提供」时跑这条，能直接看出是节点不存在、SELinux 拦截，还是 Shizuku 没激活。")

        cap("scene.fps_probe", G38, "帧率 / 渲染延迟探测",
            "SurfaceFlinger --latency + gfxinfo，纯文本回读", SHELL,
            cmd = {
                "echo '=== SurfaceFlinger latency（前 20 行） ==='; " +
                "dumpsys SurfaceFlinger --latency 2>/dev/null | head -20; " +
                "echo; echo '=== gfxinfo ==='; dumpsys gfxinfo 2>/dev/null | head -40"
            })

        cap("scene.dim_5s", G38, "省电熄屏：临时改 5 秒休眠",
            "settings put system screen_off_timeout 5000，写完回读", SHELL,
            cmd = {
                "echo '=== 原值 ==='; settings get system screen_off_timeout; " +
                "settings put system screen_off_timeout 5000; " +
                "echo '=== 回读（必须为 5000，不是就报失败） ==='; " +
                "r=${D}(settings get system screen_off_timeout); echo ${D}r; " +
                "if [ \"${D}r\" != \"5000\" ]; then echo '✗ 未生效（需要 WRITE_SETTINGS，或 ROM 拦截）'; exit 2; fi"
            },
            note = "UI 的「🌙 省电熄屏」会记住原值并在退出时恢复；这条是命令行版，不会自动还原。")

        // ==================== 39. Root 环境检测（v53：默认不升 Root） ====================
        val G39 = "Root 环境检测"
        cap("env.open_ui", G39, "★ 打开 Root 环境检测页",
            "205 项只读检查：当前身份可见痕迹、SELinux/AVB、内核模块、Hook 注入、权限越界", SDK,
            sdk = "sdk.open_env",
            note = "页面默认只走 Shizuku shell(2000)，不升级 Root；SDK 层 12 项本地算。" +
                "已给 root 时不必用它判断有没有 root（同义反复），另有手动「Root 视角复核」。" +
                "首页快捷入口「🔍 Root 环境检测」也能进；本页不占底部导航。")
        cap("env.session", G39, "★ 临时 root 会话是否还在（轻量）",
            "只看 su -v / /dev/dfm6 / /dev/df / dfroot.ko / getenforce 五个点，重启失效时提示重新获取", SHIZUKU_ONLY,
            cmd = { RootCheck.sessionScript() },
            transform = { RootCheck.sessionFromRaw(it) },
            timeoutSec = 20,
            note = "不跑 205 项、不升 Root、不获取 root。会话是一次性的，重启必然失效。" +
                "检测页顶部每 30 秒自动刷新同一脚本。")
        cap("env.full_report", G39, "★ 全量扫描并生成中文报告（不升 Root）",
            "一次跑完所有 shell 项，输出按分类翻译好的中文报告（命中 / 未命中 / 受限统计）", SHIZUKU_ONLY,
            cmd = { RootCheck.buildScript() },
            transform = { RootCheck.shellReportFromRaw(it) },
            timeoutSec = 120,
            note = "只走 Shizuku，不升级 Root —— root 已给时 su / /data/adb 必然命中，那种报告没有判定价值。" +
                "报告里「本应用自身环境」12 项由页面本地计算，这里标注为信息项。命令全部只读。")
        cap("env.sdk_checks", G39, "本应用自身环境（纯 SDK 12 项）",
            "签名 / debuggable / 安装来源 / 模拟器 / Xposed / maps 注入 / TracerPid / Frida 线程，无需权限", SDK,
            sdk = "sdk.env_sdk",
            note = "debug 构建的 debuggable、Build.TAGS=test-keys 命中不代表有 root，只作环境信息。")
        RootCheck.categories.forEachIndexed { i, c ->
            cap("env.cat.$i", G39, "分类扫描：$c",
                "逐条输出「$c」下每个检测点的原始回显（中文标题）", SHIZUKU_ONLY,
                cmd = { RootCheck.categoryCommand(c) }, timeoutSec = 60,
                note = "只走 Shizuku shell(2000)，不升 Root；读不到的节点如实标受限。")
        }
        RootCheck.Kind.entries.forEachIndexed { i, k ->
            cap("env.kind.$i", G39, "专项扫描：${k.label}",
                "跨分类聚合「${k.label}」全部检测点的原始回显", SHIZUKU_ONLY,
                cmd = { RootCheck.kindCommand(k) }, timeoutSec = 60,
                note = "只走 Shizuku shell(2000)，不升 Root。")
        }
        cap("env.su_version", G39, "su 版本与可执行性",
            "command -v su / su -v / su --version，判断当前身份能否直接调用 su", SHIZUKU_ONLY,
            cmd = { "echo '=== which su ==='; command -v su 2>/dev/null; " +
                "echo '=== su -v ==='; su -v 2>/dev/null | head -1; " +
                "echo '=== su --version ==='; su --version 2>/dev/null | head -1; " +
                "echo '=== 当前身份 ==='; id 2>/dev/null" },
            note = "能回显版本不代表设备已 root：Shizuku(2000) 也可能被允许执行，看 id 输出确认。只走 Shizuku，不升 Root。")

        // ==================== 40. Seccomp 模式（v55） ====================
        // 先立账：seccomp 单向不可逆，没有 SELinux 那种 Enforcing⇄Permissive 来回切。
        // 能真改的只有两条 —— ① 全局 sysctl actions_logged（可回读校验）
        // ② AOSP zygote 的 gIsSecurityEnforced 联动（setenforce 0 + 重启 zygote，只影响新 fork 的进程，必须验证）。
        // v56 起替换 policy 由 G41 做实（备份 / dry-run / 可回滚），其余三条仍不做假按钮。
        val G40 = "Seccomp 模式"
        val SC_TARGET_P = ps("target", "PID 或包名", "com.hyper.toolbox.debug",
            "填纯数字按 PID 查；填包名自动 pidof，可查多个同名进程")
        val SC_ACT_P = ps("actions", "要记录的返回值", "kill_process kill_thread trap errno user_notif trace log",
            "空格分隔，从 actions_avail 里挑；allow 会被自动剔除（内核明确 EINVAL）。回读按 actions_avail 重排属正常")
        cap("sc.status", G40, "★ 查看 seccomp 模式（本机概览）",
            "内核 / SELinux / sysctl + zygote / system_server / 本应用 / 本 shell 的 Seccomp、NoNewPrivs、filters 与中文判定",
            SHIZUKU_ONLY, cmd = { SeccompTools.statusScript() }, timeoutSec = 60,
            note = "只读、不升 Root。2=FILTER 是 Android 应用正常状态；0=未装过滤器；1=STRICT。" +
                "adbd / Shizuku 派生的 shell 不经 zygote，不能拿它当应用 seccomp 的判定依据。")
        cap("sc.verify", G40, "★ 验证应用进程 seccomp（改完必跑）",
            "扫描 Uid>=10000 的进程按 Seccomp 值分组统计，判断关闭/恢复是否真的生效", SHIZUKU_ONLY,
            cmd = { SeccompTools.verifyScript() }, timeoutSec = 90,
            note = "这是本组唯一的「生效判定」。执行 sc.off / sc.on 后等桌面回来再跑它；" +
                "命令返回 0 不等于 seccomp 变了。读不到进程如实报受限，不写成「已关闭」。")
        cap("sc.diag", G40, "★ 探测本机可改通道（只读）",
            "逐项检查 actions_logged 可写、Root / setenforce / stop 是否可用、policy 目录是否只读，并列出做不到的两条",
            SHIZUKU_ONLY, cmd = { SeccompTools.diagScript() }, timeoutSec = 30,
            note = "先跑这条再决定用哪个开关。不改任何状态。")
        cap("sc.faq", G40, "为什么没有「一键切换 seccomp 模式」",
            "内核单向不可逆；列清能改的两条、做不到的四条与常见错误说法", SDK,
            sdk = "sdk.sc_faq",
            note = "网上 prctl(PR_SET_SECCOMP, SECCOMP_DISABLE) 是错的，内核无此宏；" +
                "对已处于 filter 模式的进程传 0 只会 EINVAL。")
        cap("sc.pid", G40, "查指定进程 seccomp 状态",
            "读 /proc/<pid>/status 的 Uid / Seccomp / NoNewPrivs / Seccomp_filters", SHIZUKU_ONLY,
            params = listOf(SC_TARGET_P), cmd = { SeccompTools.pidScript(it["target"].orEmpty()) },
            timeoutSec = 30, note = "读不到（hidepid / SELinux）会如实显示「不可读」，不猜值。")
        cap("sc.sysctl", G40, "读 seccomp sysctl（actions_avail / actions_logged）",
            "列出内核支持的返回值与当前被记录的动作", SHIZUKU_ONLY,
            cmd = { SeccompTools.sysctlScript() },
            note = "actions_avail 只读；actions_logged 可读写，写 allow 会 EINVAL。")
        cap("sc.policy", G40, "列出系统 seccomp policy 文件",
            "/system、/vendor、/product 下 *.policy 的大小与 sha256 前缀", SHIZUKU_ONLY,
            cmd = { SeccompTools.policyScript() }, timeoutSec = 60,
            note = "只读列出。v56 起 G41 做实替换：改前 /sdcard 备份 → dry-run → bind mount → 可回滚卡；改错可能无法开机。")
        cap("sc.kernel", G40, "读内核 seccomp 编译配置",
            "zcat /proc/config.gz 过滤 CONFIG_SECCOMP / HAVE_ARCH_SECCOMP_FILTER", SHIZUKU_ONLY,
            cmd = { SeccompTools.kernelScript() }, timeoutSec = 30,
            note = "很多手机内核不导出 /proc/config.gz，读不到就明说，不猜编译选项。")
        cap("sc.self", G40, "本应用自身 seccomp（纯 SDK）",
            "读 /proc/self/status，不需要 Shizuku / Root / 任何权限", SDK,
            sdk = "sdk.sc_self",
            note = "本应用由 zygote fork，正常是 Seccomp=2；已装 filter 不能卸掉。")
        cap("sc.log_set", G40, "★ 修改 seccomp 日志动作（actions_logged）",
            "写 sysctl 前自动备份到 /data/local/tmp，写后回读做集合比对，不一致就报失败并自动升 Root 重试",
            SHELL, risk = Risk.MEDIUM, params = listOf(SC_ACT_P),
            cmd = { SeccompTools.logSetScript(it["actions"].orEmpty()) }, timeoutSec = 30,
            note = "这是真正可来回改的一项：只控制哪些 SECCOMP_RET_* 记日志，不改变过滤规则本身。" +
                "内核回读会按 actions_avail 顺序重排，所以校验用集合比对而不是逐字符相等。")
        cap("sc.log_restore", G40, "★ 恢复 seccomp 日志动作",
            "从备份还原；没有备份就用 actions_avail 去掉 allow 作为默认，同样回读校验",
            SHELL, risk = Risk.MEDIUM, cmd = { SeccompTools.logRestoreScript() }, timeoutSec = 30,
            note = "备份文件 /data/local/tmp/ht_seccomp_actions_logged.bak；没有备份时明确写清用了哪种默认值。")
        cap("sc.off", G40, "★ 关闭应用 seccomp（Root，需重启 zygote）",
            "setenforce 0 → 回读 SELinux → 延迟软重启 zygote；之后新 fork 的应用进程才可能不装 filter",
            ROOT_ONLY, risk = Risk.DANGER, cmd = { SeccompTools.offScript() }, timeoutSec = 40,
            note = "AOSP SetUpSeccompFilter 在 gIsSecurityEnforced=false 时直接 return。" +
                "⚠ 只影响重启后新 fork 的进程，已有进程不变；user 版 ROM 可能完全不响应。" +
                "本条只回读 SELinux 并下发重启，绝不宣称 seccomp 已关 —— 必须再跑「★ 验证应用进程 seccomp」。" +
                "同时把 SELinux 降到 Permissive 是更大的安全降级，用完请跑「★ 恢复应用 seccomp」。")
        cap("sc.on", G40, "★ 恢复应用 seccomp（Root，需重启 zygote）",
            "setenforce 1 → 回读 → 延迟软重启 zygote，让新应用进程重新装回 filter",
            ROOT_ONLY, risk = Risk.DANGER, cmd = { SeccompTools.onScript() }, timeoutSec = 40,
            note = "恢复后同样要跑「★ 验证应用进程 seccomp 模式」确认新进程回到 FILTER(2)。")
        cap("sc.zygote_restart", G40, "仅软重启 zygote / framework（Root）",
            "不改 SELinux，只让策略 / 状态变更对新 fork 的进程生效；ADB 单条命令 am restart 优先",
            ROOT_ONLY, risk = Risk.DANGER, cmd = { SeccompTools.zygoteRestartScript() }, timeoutSec = 30,
            note = "v56 修订：ADB 本来就有单条 am restart 直接软重启，不再两步 stop; start 打头。" +
                "输出文本判定 + 回读 zygote pid，没换补 setprop ctl.restart zygote，最后才 stop; start。" +
                "只报「已下发」，生效请跑 sc.verify；系统界面会短暂重载，不清数据。")


        // ==================== 41. Seccomp 策略编辑（v56：图 115 四条规范） ====================
        // 按用户意见：zygote 不再硬禁，所有 *.policy 都可选，只在高危项上弹窗警示。
        val G41 = "Seccomp 策略编辑"
        val SCP_TARGET = ps("target", "目标 policy 路径", "",
            "从「Seccomp 策略」页点选，或点下方按钮用内置文件管理器选", picker = "file")
        val SCP_CAND = ps("cand", "候选 policy 文件", "",
            "用内置文件管理器选；必须先 dry-run 拿到 FULL_PASS 才能写入", picker = "file")
        val SCP_BAK = ps("bak", "备份文件", "",
            "/sdcard/Download/HyperToolbox/seccomp-backups 下的 .bak", picker = "file")
        cap("scpol.open_ui", G41, "★ 打开 Seccomp 策略编辑页",
            "备份 / dry-run / 可回滚卡 / 一键恢复 + 软重启；底栏仍 5 项", SDK,
            sdk = "sdk.open_secpol",
            note = "改前自动备份到 /sdcard；改后常驻可回滚卡；写入前先 dry-run（结构 + 子进程真实加载 BPF 并 exec 测试程序）。" +
                "确认弹窗写明「这项改错可能导致无法开机，恢复需要 recovery」。zygote 不再硬禁。")
        cap("scpol.list", G41, "列出系统 policy 文件（结构化）",
            "四个分区下 *.policy 的大小 / sha / 可写状态，块标记输出", SHIZUKU_ONLY,
            cmd = { SeccompPolicyTools.listScript() }, timeoutSec = 60,
            note = "*.policy 是编译好的 BPF 字节码（sock_filter[]），不是文本。只读、不升 Root。")
        cap("scpol.status", G41, "查看可回滚备份与覆盖状态",
            "列出 /sdcard 下的 .bak + 当前 seccomp_policy 的 bind 覆盖", SHIZUKU_ONLY,
            cmd = { SeccompPolicyTools.statusScript() }, timeoutSec = 30)
        cap("scpol.backup", G41, "★ 改前备份到 /sdcard",
            "复制目标 policy 到 Download/HyperToolbox/seccomp-backups 并写 .meta", SHELL,
            risk = Risk.MEDIUM, params = listOf(SCP_TARGET),
            cmd = { SeccompPolicyTools.backupScript(it["target"].orEmpty()) }, timeoutSec = 30,
            note = "一键恢复靠这份备份；/sdcard 备份别删，改错可能需要 recovery 里手动拷回。")
        cap("scpol.dryrun", G41, "★ Dry-run（结构 + 真实加载）",
            "校验 8 字节对齐 / 末条 RET，再用内置 arm64 ELF 在子进程里装 filter 并 exec /system/bin/true", SHELL,
            risk = Risk.MEDIUM, params = listOf(SCP_CAND),
            cmd = { SeccompPolicyTools.dryRunScript(it["cand"].orEmpty()) }, timeoutSec = 60,
            note = "只有输出 DRYRUN=FULL_PASS 才允许写入 /system。非 arm64 或缺 base64 会如实标 STRUCT_ONLY，" +
                "不把结构校验说成真实加载。SIGSYS / EINVAL 一律 FAIL，绝不写 /system。")
        cap("scpol.apply", G41, "★ 应用 policy 到 /system（DANGER）",
            "校验 dry-run 标记 + sha → 自动备份 → bind mount 优先 → 回读 sha → 提示软重启", ROOT_ONLY,
            risk = Risk.DANGER, params = listOf(SCP_TARGET, SCP_CAND),
            cmd = { SeccompPolicyTools.applyScript(it["target"].orEmpty(), it["cand"].orEmpty()) },
            timeoutSec = 90,
            note = "这项改错可能导致无法开机，恢复需要 recovery。bind 模式不动物理块、重启自动消失；" +
                "remount rw 兜底会写物理块，可能被 AVB 拦。回读不一致会 umount 并报 ✗，不装成功。")
        cap("scpol.restore", G41, "★ 一键恢复 + 软重启",
            "从 /sdcard 备份还原原 policy，回读 sha 一致后执行 am restart 软重启", ROOT_ONLY,
            risk = Risk.DANGER, params = listOf(SCP_BAK),
            cmd = { SeccompPolicyTools.restoreScript(it["bak"].orEmpty()) }, timeoutSec = 90,
            note = "页面「可回滚」卡片一键调用这条；恢复后自动软重启让 zygote 重读原策略。")
        cap("scpol.soft_reboot", G41, "软重启（ADB 单条命令 am restart）",
            "am restart 直接重启 system_server / framework；回读 zygote pid 没换就补 ctl.restart zygote，最后才 stop; start", ROOT_ONLY,
            risk = Risk.DANGER, cmd = { SeccompPolicyTools.softRebootScript() }, timeoutSec = 40,
            note = "ADB 本来就有的单条命令，不再两步 stop; start 打头、也不 killall system_server。" +
                "每级按输出文本判定，zygote 仍未换直接报 ✗；只报「已下发」，生效请再跑验证能力。不清数据、不断 adb。")

        // ==================== 42. 系统应用 / priv-app（v57） ====================
        val G42 = "系统应用（priv-app）"
        val SA_PRIV = ps("priv", "放入", "app", "app=普通系统应用；priv-app=特权系统应用（需白名单）",
            listOf("app", "priv-app"), listOf("普通系统应用 /system/app", "特权应用 /system/priv-app"))
        val SA_UNINST = ps("uninst", "卸载用户副本", "1", "避免 /data/app 与 /system 副本重复",
            listOf("1", "0"), listOf("卸载（保数据，推荐）", "保留"))
        val SA_TARGET = ps("target", "已存在的系统 APK 路径", "",
            "bind 只能覆盖已存在的文件，不能凭空新增", picker = "file")
        cap("sysapp.env", G42, "★ 探测系统分区与 priv-app 环境",
            "/system 挂载、动态分区 / AVB、priv-app 目录与白名单（只读）", SHIZUKU_ONLY,
            cmd = { SystemAppTools.envScript() }, timeoutSec = 30,
            note = "只读，不写 /system。ro + avb_version 非空说明物理写入可能被校验拒绝。")
        cap("sysapp.list", G42, "列出系统应用与 priv-app 目录",
            "pm list packages -s -f + 各分区 priv-app 目录 + 已更新系统应用", SHELL,
            cmd = { SystemAppTools.listScript() }, timeoutSec = 40)
        cap("sysapp.flags", G42, "查看指定包是否已是系统应用",
            "pm path + dumpsys package 的 flags / privateFlags，并给出判定", SHELL,
            params = listOf(PKG_P), cmd = { SystemAppTools.flagsScript(it["pkg"].orEmpty()) }, timeoutSec = 30)
        cap("sysapp.plan", G42, "★ Dry-run：迁移计划（不写任何东西）",
            "打印源 APK、目标目录、备份位置、将要执行的 6 步与全部风险", SHELL,
            params = listOf(PKG_P, SA_PRIV),
            cmd = { SystemAppTools.planScript(it["pkg"].orEmpty(), it["priv"] == "priv-app") }, timeoutSec = 30,
            note = "输出 DRYRUN=NO_WRITE。先看这条再决定要不要跑 sysapp.convert。")
        cap("sysapp.convert", G42, "★ 把应用设为系统应用（DANGER）",
            "备份 → remount rw → 写入 /system/app 或 priv-app → 回读字节 → 卸载用户副本 → 提示重启", ROOT_ONLY,
            risk = Risk.DANGER, params = listOf(PKG_P, SA_PRIV, SA_UNINST),
            cmd = { SystemAppTools.convertScript(it["pkg"].orEmpty(), it["priv"] == "priv-app", it["uninst"] != "0") },
            timeoutSec = 120,
            note = "这项改错可能导致无法开机；本机无 BL 解锁，recovery / 线刷是唯一退路。" +
                "只报 CONVERT=ISSUED_NOT_VERIFIED，绝不宣称已变成系统应用 —— 重启后必须跑 sysapp.verify 回读。" +
                "priv-app 的 privileged 权限白名单不自动写。")
        cap("sysapp.bind", G42, "临时 bind 覆盖已有系统 APK（重启失效）",
            "mount -o bind 覆盖 /system 下已存在的 APK，不动物理块，cmp 回读", ROOT_ONLY,
            risk = Risk.DANGER, params = listOf(PKG_P, SA_TARGET),
            cmd = { SystemAppTools.bindScript(it["pkg"].orEmpty(), it["target"].orEmpty()) }, timeoutSec = 60,
            note = "只能覆盖已存在文件；目标不在系统分区直接拒绝。撤销：umount 目标路径，或重启。")
        cap("sysapp.verify", G42, "★ 回读校验：真的变成系统应用了吗",
            "pm path 必须以 /system 等开头，否则 ✗ 并 exit 2，不把命令返回 0 当成功", SHELL,
            params = listOf(PKG_P), cmd = { SystemAppTools.verifyScript(it["pkg"].orEmpty()) }, timeoutSec = 30,
            note = "convert 之后、重启或 am restart 之后再跑。VERIFY=STILL_USER_APP 就是没生效。")
        cap("sysapp.rollback", G42, "★ 一键回滚（从备份装回）",
            "只删带 .ht_sysapp_marker 的目录，再从 /sdcard 备份 pm install 装回", ROOT_ONLY,
            risk = Risk.DANGER, params = listOf(PKG_P),
            cmd = { SystemAppTools.rollbackScript(it["pkg"].orEmpty()) }, timeoutSec = 120,
            note = "convert 会写标记文件，回滚凭标记才删目录，不会误删系统自带目录。没备份会如实报失败。")
        cap("sysapp.privperm", G42, "查看 / 参考 privapp-permissions 白名单",
            "列出现有白名单 + 格式参考（只读，不自动写）", SHIZUKU_ONLY,
            params = listOf(PKG_P), cmd = { SystemAppTools.privPermScript(it["pkg"].orEmpty()) }, timeoutSec = 30,
            note = "写错白名单可能导致拒授权甚至无法开机。signature 级权限即使白名单放行也拿不到。")
        cap("sysapp.faq", G42, "说明：能做什么 / 做不到什么",
            "目录差异、AVB 风险、用户副本冲突、priv-app ≠ 平台签名", SHIZUKU_ONLY,
            cmd = { SystemAppTools.sysappFaqScript() }, timeoutSec = 20,
            note = "重点：把应用设为系统应用并不能拿到 CAPTURE_SECURE_OUTPUT，别指望顺带解锁录屏。")

        // ==================== 43. 山寨机真实配置（v61 · 白眼式） ====================
        // 针对 k68v1 / MT6768 系：标 G85 实 P65、64G eMMC 伪装 256G、
        // 刷 LineageOS 18.1 a64_bvS(GSI) 后伪装仍在（伪装在 system 之下）。
        // 只交叉三层硬证据：系统宣称 / 内核 sysfs / eMMC 寄存器，读不到写「无法判定」。
        val G43 = "山寨机真实配置"
        val SZ_DIR = ps("dir", "MTKClient 导出目录", "/sdcard/Download/emmc backup",
            "图119 那批 vendor_boot_a/b、proinfo、nvram、lk、tee、boot 的 .bin 所在目录", picker = "dir")
        val SZ_FILE = ps("file", "分区镜像文件", "/sdcard/Download/emmc backup/proinfo.bin",
            "点下方按钮用内置文件管理器选", picker = "file")
        val SZ_LBA = ps("lba", "回绕探测 LBA", "122224640",
            "64G eMMC 用户区末端约 122224640；256G 宣称末端约 488554496")
        cap("sz.open_ui", G43, "★ 打开山寨机验机页（白眼式三列交叉）",
            "独立页并排 宣称值 / 内核真值 / eMMC 寄存器，差异高亮；不占底栏", SDK,
            sdk = "sdk.open_sz", timeoutSec = 20,
            note = "v61 新增。只从首页快捷入口与本能力进，底栏仍 5 项。")
        cap("sz.overview", G43, "★ 白眼式总览：三列交叉（宣称 / 内核 / 寄存器）",
            "容量、SoC、运存、屏幕、电池、CID、GSI 层来源一次出齐，页面据此渲染", SHELL,
            cmd = { ShanZhaiTools.overviewScript() }, timeoutSec = 90,
            note = "OVERVIEW=READ_ONLY_NO_WRITE。输出 __SZ_ROW__ 块；差异只写「疑似」，不自动定罪。")
        cap("sz.emmc_id", G43, "读 eMMC 身份寄存器（CID / CSD / SCR / OCR）",
            "厂商 MID/OID、PNM、序列号、固件/硬件版本、生产日期；CSD 原文", SHELL,
            cmd = { ShanZhaiTools.emmcIdScript() }, timeoutSec = 40,
            note = ">2GB 器件 C_SIZE 按规范应恒 0xFFF；CSD 中段不是 fff 是固件被改的线索，非定罪。")
        cap("sz.capacity", G43, "★ 真实容量：EXT_CSD SEC_COUNT × 512B",
            "CSD 线索 + SEC_COUNT + /sys/block/mmcblk0/size 三方比对，给伪装倍数", SHELL,
            cmd = { ShanZhaiTools.capacityScript() }, timeoutSec = 60,
            note = "CAP=READ_ONLY_NO_WRITE。SEC_COUNT 读不到写「无法判定」，不拿 CSD 猜一个数当真值。" +
                "v62 起补了写入实测：sz.headroom（只读安全余量）与 sz.write_probe（写 256MB 前后对比），本条仍是只读金标准。")
        cap("sz.extcsd", G43, "读 EXT_CSD 512B 与关键字段",
            "SEC_COUNT / BOOT_SIZE_MULT / RPMB_SIZE_MULT / DEVICE_TYPE / RST_N_FUNCTION", SHELL,
            cmd = { ShanZhaiTools.extcsdScript() }, timeoutSec = 40,
            note = "需 debugfs 挂载 + Root；节点不存在直接 exit 2 报未执行。")
        cap("sz.block", G43, "块设备 / 分区表 / MMC 初始化日志",
            "/sys/block/mmcblk0、/proc/partitions、by-name、分区 size 求和、dmesg", SHELL,
            cmd = { ShanZhaiTools.blockScript() }, timeoutSec = 60,
            note = "分区扇区合计超过内核 size 是分区表按 256G 排过的线索。")
        cap("sz.dumchar", G43, "MTK 私有分区真值 /proc/dumchar_info",
            "比 /proc/partitions 更接近 PMT；4.14 内核可能已移除该节点", SHELL,
            cmd = { ShanZhaiTools.dumcharScript() }, timeoutSec = 40,
            note = "不存在就写 UNAVAILABLE 并指向 PC 侧 mtkclient printgpt / read_pmt。")
        cap("sz.gpt", G43, "分区表（GPT / PMT / scatter 线索）",
            "by-name 链接、各分区 start/size、sgdisk -p（若可用）", SHELL,
            cmd = { ShanZhaiTools.gptScript() }, timeoutSec = 60,
            note = "设备端常无 sgdisk，退路是 PC 侧 printgpt + 离线解析。")
        cap("sz.prop_hw", G43, "★ 宣称配置 vs 硬件真值",
            "getprop / build.prop 与 /proc/cpuinfo、CPU 频率、MemTotal、GPU 节点并排", SHIZUKU_ONLY,
            cmd = { ShanZhaiTools.propHwScript() }, timeoutSec = 50,
            note = "宣称值最容易被改；差异请自行对照，本条不自动定罪。")
        cap("sz.ram", G43, "真实运存（MemTotal / MTK reserve memory）",
            "/proc/meminfo、cmdline mblock、MTK mblock 节点、dmesg DRAM 行", SHIZUKU_ONLY,
            cmd = { ShanZhaiTools.ramScript() }, timeoutSec = 40,
            note = "山寨机常把 4G 写成 8G/12G，MemTotal 骗不了。")
        cap("sz.soc", G43, "★ k68v1 板级识别：P65(MT6768) 还是 G85(MT6769Z)",
            "cpuinfo_max_freq / GPU clk / MTK 芯片寄存器，附 P65 与 G85 判读参考", SHIZUKU_ONLY,
            cmd = { ShanZhaiTools.socScript() }, timeoutSec = 40,
            note = "两者同平台、仅频率差 +100/+180MHz，山寨 ODM 把 P65 标 G85 是同批套路。")
        cap("sz.screen", G43, "真实分辨率 / 密度 / 刷新率",
            "wm size / density + dumpsys display + fb0 / drm modes", SHIZUKU_ONLY,
            cmd = { ShanZhaiTools.screenScript() }, timeoutSec = 40)
        cap("sz.battery", G43, "电池标称 vs 电量计",
            "charge_full / design / technology / health / dumpsys battery", SHIZUKU_ONLY,
            cmd = { ShanZhaiTools.batteryScript() }, timeoutSec = 40,
            note = "同批山寨机标 5000mAh、实测约 2300mAh；先看量纲再算，别把 uAh 当 mAh。")
        cap("sz.overlay", G43, "可疑伪装层扫描（bind mount / overlay / init 写 sysfs）",
            "mount、init*.rc 的 write /sys、第三方 overlay APK、resetprop 痕迹", SHELL,
            cmd = { ShanZhaiTools.overlayScript() }, timeoutSec = 60,
            note = "未命中 ≠ 没有伪装；伪装更可能在 eMMC 固件或内核 MMC 驱动里。")
        cap("sz.gsi_layers", G43, "★ GSI 混刷体检：为什么刷了 Lineage 伪装还在",
            "逐层标来源（system=GSI / boot,vendor,preloader,lk,nvram,proinfo=原厂）", SHIZUKU_ONLY,
            cmd = { ShanZhaiTools.gsiLayersScript() }, timeoutSec = 50,
            note = "GSI 只换 system，伪装落在 system 之下的四层，刷系统一层都动不到。")
        cap("sz.klog", G43, "内核 / logcat 里的容量与分区告警",
            "dmesg mmc / I/O error / EXT_CSD、logcat StorageManager、last_kmsg", SHELL,
            cmd = { ShanZhaiTools.klogScript() }, timeoutSec = 50,
            note = "dmesg_restrict 挡住就写「无法判定」，不把没读到说成没告警。")
        cap("sz.report", G43, "★ 导出验机报告（Download/hypertoolbox/report）",
            "固定目录 + 时间戳文件名；执行结果直接回显完整路径、文件名与报告全文（含三列交叉总览）", SHELL,
            risk = Risk.MEDIUM,
            cmd = { ShanZhaiTools.reportScript() }, timeoutSec = 60,
            note = "v63：目录 /sdcard/Download/hypertoolbox/report，文件名 ht_shanzhai_时间戳.txt；" +
                "输出 REPORT_FILE / REPORT_NAME 并在页面与弹窗直接显示报告全文，不用去 Download 里翻新增文件。" +
                "REPORT=FILE_WRITTEN_CONTENT_UNVERIFIED；宣称值要自己填，报告里不编造。")
        cap("sz.wrap_test", G43, "⚠ LBA 回绕只读探测（DANGER，默认不跑）",
            "dd 只读两个扇区比对；相同内容 = 疑似环回；不写任何扇区", SHELL,
            risk = Risk.DANGER, params = listOf(SZ_LBA),
            cmd = { ShanZhaiTools.wrapTestScript(it["lba"].orEmpty()) }, timeoutSec = 60,
            note = "WRAP_TEST=READ_ONLY。读不到/越界/设备忙写「无法判定」；真正写满校验请到 PC 上先全盘备份再做。")
        cap("sz.faq", G43, "★ 原理与边界（为什么刷 GSI 还在 / 绝不写哪些层）",
            "白眼三层交叉、CSD/SEC_COUNT 扩容原理、k68v1 套路、PC 侧 BROM 边界", SHIZUKU_ONLY,
            cmd = { ShanZhaiTools.faqScript() }, timeoutSec = 20)
        // v62：用户问「获取真实储存不会只有读取吧」—— 确实此前全是只读，补写入实测。
        // 只写 /sdcard 普通文件，绝不写裸块；逼近寄存器真容量直接拒绝，避免越界回绕覆盖系统区。
        val SZ_MB = ps("mb", "每轮写入大小 MB", "256", "16~1024；默认 256MB，伪装盘别填太大",
            listOf("16", "64", "128", "256", "512", "1024"))
        val SZ_ROUNDS = ps("rounds", "轮数", "1", "1~64；每轮前按真实容量重算安全门，逼近即拒绝",
            listOf("1", "2", "4", "8", "16", "32", "64"))
        val SZ_PDIR = ps("dir", "写入目录", "/sdcard/Download",
            "只写一个普通测试文件，结束自动删除", picker = "dir")
        cap("sz.headroom", G43, "★ 可用空间三列对比与安全余量（只读）",
            "df 宣称可用 / 已用 / 真容量并排，算「按真容量还能安全写多少」与虚标差额", SHIZUKU_ONLY,
            params = listOf(SZ_PDIR), cmd = { ShanZhaiTools.headroomScript(it["dir"].orEmpty()) },
            timeoutSec = 40,
            note = "v62 新增。HEADROOM=READ_ONLY_NO_WRITE。读不到 SEC_COUNT / sys/block 就写「无法判定」，不猜数；不写任何文件。")
        cap("sz.write_probe", G43, "★ 写入实测：256MB 前后可用空间对比",
            "先读 df 可用 → 写默认 256MB 数据 → 再读可用，比对减少量、头尾 magic 回读、删除后归还，并与 SEC_COUNT 真容量并列分析",
            SHIZUKU_ONLY, risk = Risk.MEDIUM,
            params = listOf(SZ_MB, SZ_ROUNDS, SZ_PDIR),
            cmd = { ShanZhaiTools.writeProbeScript(it["mb"].orEmpty(), it["rounds"].orEmpty(), it["dir"].orEmpty()) },
            timeoutSec = 600,
            note = "v62 新增。只写普通文件、绝不写 /dev/mmcblk* 裸块：越界 LBA 会回绕覆盖分区表 / boot / metadata。" +
                "逼近寄存器真容量直接 exit 2 拒绝；读不到真容量时禁止加大轮数/容量。" +
                "正常结果只说明「这 256MB 确实被记账」，不等于整盘没扩容，整盘真值仍看 sz.capacity 的 SEC_COUNT。" +
                "写 256MB 需要较长时间，故超时 600s。")

        // ==================== 44. 分区镜像离线取证（v61） ====================
        // 把图119 的 MTKClient dump 用起来：纯本地文件、零 root、不碰设备块。
        // 图120 的 lineage-18.1-...-a64_bvS.img.xz 也在这里做 strings 级体检。
        val G44 = "分区镜像离线取证"
        cap("sz.dump_list", G44, "★ 镜像清单（识别 + 大小 + sha256）",
            "认 vendor_boot_a/b、tee、proinfo、nvram、lk、boot、preloader", SHELL,
            params = listOf(SZ_DIR), cmd = { ShanZhaiTools.dumpListScript(it["dir"].orEmpty()) },
            timeoutSec = 60,
            note = "DUMP_LIST=READ_ONLY。proinfo/nvram 含 IMEI 与无线校准数据，只在本地看，别上传别发人。")
        cap("sz.dump_proinfo", G44, "解析 proinfo（可打印串 + IMEI/MAC 打码）",
            "布局随 chipset/OEM/Android 版本变化 → 只提取可打印串，不假装结构化解码", SHELL,
            params = listOf(SZ_FILE), cmd = { ShanZhaiTools.dumpProinfoScript(it["file"].orEmpty()) },
            timeoutSec = 40,
            note = "未识别就写「未识别」，不编造字段含义；设备端无 strings 直接 exit 2 指向 PC 侧。")
        cap("sz.dump_nvram", G44, "解析 NVRAM / NVDATA（只读）",
            "hex 头 + LID / 校准字段名线索 + sha256", SHELL,
            params = listOf(SZ_FILE), cmd = { ShanZhaiTools.dumpNvramScript(it["file"].orEmpty()) },
            timeoutSec = 40,
            note = "出厂无线校准数据，丢了 WiFi/蓝牙可能永久异常；本条不写、不跨机恢复。")
        cap("sz.dump_lk", G44, "解析 LK / bootloader（板级 / 容量线索）",
            "strings 找 k68v1、mt6768、androidboot、mblock、capacity、pmt", SHELL,
            params = listOf(SZ_FILE), cmd = { ShanZhaiTools.dumpLkScript(it["file"].orEmpty()) },
            timeoutSec = 40,
            note = "LK=READ_ONLY。要反汇编请用 PC 侧 Ghidra/IDA，本条只做 strings 级线索。")
        cap("sz.dump_boot", G44, "解析 boot / vendor_boot（cmdline + dtb 线索）",
            "魔数、内核版本、androidboot、mblock、可用 unpack 工具探测", SHELL,
            params = listOf(SZ_FILE), cmd = { ShanZhaiTools.dumpBootScript(it["file"].orEmpty()) },
            timeoutSec = 40,
            note = "BOOT=READ_ONLY_STRINGS_ONLY。设备端常缺 unpack_bootimg/lz4，不把「没解出来」说成「没有」。")
        cap("sz.dump_lineage", G44, "解析 LineageOS GSI 镜像（图120 那个 a64_bvS）",
            "xz 可用则解压 → 判类型 → 提 build.prop 片段；只用来确认刷进去的是哪一层", SHELL,
            params = listOf(SZ_FILE), cmd = { ShanZhaiTools.dumpLineageScript(it["file"].orEmpty()) },
            timeoutSec = 90,
            note = "设备端无 xz 就 exit 2 让你在 PC 上先解压；sparse/erofs 需 PC 侧 simg2img + 解包工具。")
        cap("sz.dump_compare", G44, "★ 离线镜像 vs 在线真值 并排",
            "PMT 分区末端 vs /sys/block size、离线板级串 vs 在线 platform", SHELL,
            params = listOf(SZ_DIR), cmd = { ShanZhaiTools.dumpCompareScript(it["dir"].orEmpty()) },
            timeoutSec = 50,
            note = "结论模板由人填写，不自动判定。")

        // ==================== 45. 真实配置恢复（v61 · Root，只碰显示层） ====================
        // 用户「有能力就加 root 下恢复真实配置」。先把边界写死：
        // 能恢复 = 显示层；写 EXT_CSD / 刷 preloader / 改内核驱动一律不做（PC BROM 工程，写错变砖）。
        val G45 = "真实配置恢复（Root）"
        cap("szr.scan", G45, "★ 可恢复项预检（只读，分 A/B/C 三类）",
            "A=显示层可试、B=需 PC BROM、C=不可逆不建议", SHELL,
            cmd = { ShanZhaiTools.restoreScanScript() }, timeoutSec = 40,
            note = "RESTORE_SCAN=READ_ONLY_NO_WRITE。先看这张表再决定要不要动。")
        cap("szr.display", G45, "★ 显示层恢复（Root，逐项回读）",
            "umount 假 sysfs bind；有 resetprop 时只给手工改属性的命令，不自动改型号", ROOT_ONLY,
            risk = Risk.MEDIUM,
            cmd = { ShanZhaiTools.restoreDisplayScript() }, timeoutSec = 60,
            note = "RESTORE_DISPLAY=ISSUED_NOT_VERIFIED。只改显示，不解决 LBA 环回；失败 exit 2 报 ✗，必须自己回读。")
        cap("szr.overlay", G45, "可疑 overlay / 伪装 APK（dry-run，不卸载）",
            "列第三方包与 vendor/product overlay 目录，不自动停用任何包", SHELL,
            cmd = { ShanZhaiTools.restoreOverlayScript() }, timeoutSec = 40,
            note = "DRYRUN=NO_UNINSTALL。伪装更可能在 eMMC 固件而非 APK 层。")
        cap("szr.faq", G45, "★ 能恢复什么 / 做不到什么 / PC 侧指引",
            "为什么刷 GSI 还在、为什么不能写 EXT_CSD、MTKClient printgpt 与写满校验", SHIZUKU_ONLY,
            cmd = { ShanZhaiTools.restoreFaqScript() }, timeoutSec = 20)

        // ==================== 46. DSU 侧载 GSI（v61） ====================
        // AOSP 官方两条路：shell/adb 交 com.android.dynsystem/.VerificationActivity；
        // root 直接 gsi_tool install。DSU Sideloader 也是这两条，不自己造 API。
        val G46 = "DSU 侧载 GSI"
        val DSU_IMG = ps("img", "GSI 镜像路径（.img / .gz / .xz）", "/sdcard/Download/system.raw.img",
            "点下方按钮用内置文件管理器选；gz 可直接喂系统安装器，gsi_tool 只吃 raw", picker = "file")
        val DSU_GB = ps("gb", "用户空间大小（GB，整数）", "8",
            "DSU Sideloader 默认 2GB；大 GSI 常要 ≥10GB；平台常按 /data 可用空间 40% 封顶")
        val DSU_WIPE = ps("wipe", "清空已有 userdata", "false", "true / false",
            options = listOf("true", "false"))
        val DSU_APPLY = ps("apply", "真正执行（false=只打印）", "false", "true / false",
            options = listOf("false", "true"))

        cap("dsu.check", G46, "★ DSU 环境预检（只读）",
            "系统版本 / dynsystem / gsid / gsi_tool / BL / 动态分区 / /data 空间 / /metadata/gsi", SHIZUKU_ONLY,
            cmd = { DsuTools.checkScript() }, timeoutSec = 30,
            note = "DSU_CHECK=READ_ONLY_NO_WRITE。ROM 阉割 dynsystem/gsid 就装不了，别用 root 硬来。")
        cap("dsu.userdata", G46, "★ 用户空间大小换算与上限校验",
            "GB → KEY_USERDATA_SIZE 字节，按 df 实算 40% 常见上限", SHIZUKU_ONLY,
            params = listOf(DSU_GB), cmd = { DsuTools.userdataScript(it["gb"].orEmpty()) }, timeoutSec = 20,
            note = "纯计算不写盘。已装实例改大小不会原地生效，要带 --wipe 重装。")
        cap("dsu.image_probe", G46, "镜像探测（格式 / 魔数 / 解压器）",
            "gz / xz / sparse / raw 判别，列出设备端解压工具", SHELL,
            params = listOf(DSU_IMG), cmd = { DsuTools.imageProbeScript(it["img"].orEmpty()) }, timeoutSec = 40,
            note = "PROBE=READ_ONLY_NO_INSTALL。xz 没解压器就让 PC 先 unxz，不猜解压后大小。")
        cap("dsu.prepare", G46, "★ 解压 GSI 为 raw（gz / xz）",
            "写到 /sdcard/Download，回读文件大小给出 KEY_SYSTEM_SIZE", SHELL,
            params = listOf(DSU_IMG), cmd = { DsuTools.prepareScript(it["img"].orEmpty()) }, timeoutSec = 900,
            note = "PREPARE=VERIFIED_RAW_READY 才把镜像路径改成 RAW_PATH。设备端没 xz 直接 exit 2 让 PC 解压。")
        cap("dsu.adb_install", G46, "★ ADB / Shizuku 常规系统路线安装",
            "am start-activity 交系统 VerificationActivity，弹确认框 → 通知栏进度", SHELL,
            risk = Risk.HIGH,
            params = listOf(DSU_IMG, DSU_GB),
            cmd = { DsuTools.adbInstallScript(it["img"].orEmpty(), it["gb"].orEmpty()) }, timeoutSec = 120,
            note = "AOSP 官方命令行流程；Shizuku 不可用时引擎会升 Root，但仍是同一条系统安装器命令，不会变成 gsi_tool。只报 ISSUED_NOT_VERIFIED。")
        cap("dsu.root_install", G46, "★ Root 直接安装（gsi_tool，免确认框）",
            "gsi_tool install --gsi-size --userdata-size [--wipe] < raw.img", ROOT_ONLY,
            risk = Risk.HIGH,
            params = listOf(DSU_IMG, DSU_GB, DSU_WIPE),
            cmd = { DsuTools.rootInstallScript(it["img"].orEmpty(), it["gb"].orEmpty(), it["wipe"].orEmpty()) },
            timeoutSec = 1800,
            note = "先探 gsi_tool --help 认参数格式，认不出就停；压缩镜像要先跑 prepare。只报 ISSUED_NOT_VERIFIED，装没装好看通知栏。")
        cap("dsu.one_click", G46, "★ 一键侧载：有 root 就直接装，否则走 ADB 系统路线",
            "自动判身份：uid 0 / su 可用 → gsi_tool；否则 → am start-activity", SHELL,
            risk = Risk.HIGH,
            params = listOf(DSU_IMG, DSU_GB, DSU_WIPE),
            cmd = { DsuTools.oneClickScript(it["img"].orEmpty(), it["gb"].orEmpty(), it["wipe"].orEmpty()) },
            timeoutSec = 1800,
            note = "输出 DSU_MODE=ROOT_GSITOOL 或 ADB_SYSTEM_INSTALLER。把 DSU Sideloader 的多模式选择压成一条；仍不改签名校验、不动物理分区。")
        cap("dsu.resize", G46, "★ 调整已装 DSU 的用户空间",
            "默认 dry-run；真正执行 = 带 --wipe 按新 GB 重装", ROOT_ONLY,
            risk = Risk.HIGH,
            params = listOf(DSU_IMG, DSU_GB, DSU_APPLY),
            cmd = { DsuTools.resizeScript(it["img"].orEmpty(), it["gb"].orEmpty(), it["apply"].orEmpty()) },
            timeoutSec = 1800,
            note = "会清空该 DSU 实例的 userdata（主系统不受影响）。apply=false 明确写 DRYRUN_NO_WRITE，不装成功。")
        cap("dsu.status", G46, "★ DSU 状态回读（只读）",
            "gsi_tool status / install_status / /data/gsi / gsid / dynsystem", SHIZUKU_ONLY,
            cmd = { DsuTools.statusScript() }, timeoutSec = 30,
            note = "install_status=ok 且通知栏有「动态系统」才算就绪；读不到一律「无法判定」。")
        cap("dsu.enable", G46, "设为 sticky（多次重启仍进 GSI）",
            "gsi_tool enable + 回读 install_status", SHELL, risk = Risk.MEDIUM,
            cmd = { DsuTools.enableScript() }, timeoutSec = 40,
            note = "忘了关会以为变砖；用 dsu.disable 退。回读不到就写「无法判定」，不装成功。")
        cap("dsu.oneshot", G46, "单次启动（one-shot，重启一次回原系统）",
            "gsi_tool enable -s + 回读", SHELL, risk = Risk.MEDIUM,
            cmd = { DsuTools.oneshotScript() }, timeoutSec = 40,
            note = "以本机 gsi_tool --help 为准；参数不被支持会 exit 2 报 ✗。")
        cap("dsu.disable", G46, "禁用（下次启动回原系统，镜像保留）",
            "gsi_tool disable + 回读", SHELL, risk = Risk.MEDIUM,
            cmd = { DsuTools.disableScript() }, timeoutSec = 40)
        cap("dsu.discard", G46, "丢弃 DSU（gsi_tool wipe）",
            "删除 GSI 镜像与该实例 userdata；主系统不动", ROOT_ONLY,
            risk = Risk.DANGER,
            cmd = { DsuTools.discardScript() }, timeoutSec = 120,
            note = "DANGER：通知栏 Discard 按钮效果等同；执行后回读 /metadata/gsi，读不到写「无法判定」。")
        cap("dsu.adb_script", G46, "生成 PC 侧 adb 命令（只打印，不执行）",
            "完全没有 Shizuku 时，复制这几行到电脑跑", SHIZUKU_ONLY,
            params = listOf(DSU_GB), cmd = { DsuTools.adbScriptText(it["gb"].orEmpty()) }, timeoutSec = 20,
            note = "ADB_SCRIPT=TEXT_ONLY_NO_EXEC。KEY_SYSTEM_SIZE 必须是解压后 raw 的字节数。")
        cap("dsu.log", G46, "DSU / gsid 日志（只读）",
            "logcat -d -t 300 + dmesg 中的 gsi 线索", SHIZUKU_ONLY,
            cmd = { DsuTools.logScript() }, timeoutSec = 30,
            note = "logcat / dmesg 被挡就写「无法判定」，不写「没错误」。")
        cap("dsu.faq", G46, "★ 两条路线 / 用户空间 / 镜像格式 / 边界说明",
            "为什么 DSU 不刷物理分区、40% 上限、sticky 与 Discard", SHIZUKU_ONLY,
            cmd = { DsuTools.faqScript() }, timeoutSec = 20)

        // ==================== 47. 内核调校 / 硬件参数（v64） ====================
        // UART 读取 / build.prop / CPU-GPU 频率 / 调度器 / 温控预设。
        // 每个写入都逐节点回读，改前自动落基线；不把「没读到」说成「没有」，不拿 rc=0 装成功。
        val G47 = "内核调校 / 硬件参数"
        val T_KEY = ps("key", "属性键", "ro.product.model",
            "如 ro.product.model；改 ro.* 需要 resetprop 或改文件，setprop 通常被拒")
        val T_PVAL = ps("value", "属性值", "",
            "引号 / 换行 / 命令分隔符会被削掉；file 方式改前自动备份")
        val T_METHOD = ps("method", "改法", "runtime",
            "runtime=setprop(重启失效) / resetprop(不落盘) / file(改只读分区，可能变砖)",
            listOf("runtime", "resetprop", "file"))
        val T_KHZ = ps("khz", "频率 kHz", "",
            "从 *_scan 的 scaling_available_frequencies / OPP 表里挑真实值，驱动会 clamp")
        val T_TARGET = ps("target", "上限 / 下限", "max", "", listOf("min", "max"))
        val T_SEL = ps("sel", "CPU 范围", "all", "all / cpu0 / policy0 …",
            listOf("all", "cpu0", "cpu4", "policy0", "policy4"))
        val T_NODE = ps("node", "GPU 节点（留空自动猜）", "",
            "从 tune.gpu_scan 结果里复制确切路径；留空只按常见候选找第一个可写的")
        val T_KIND = ps("kind", "调度器类型", "cpu", "", listOf("cpu", "io"))
        val T_SCHED = ps("value", "调度器名", "schedutil",
            "先跑 tune.sched_scan 看 scaling_available_governors / queue/scheduler 里的真实可选项",
            listOf("schedutil", "interactive", "ondemand", "performance", "powersave",
                "conservative", "noop", "deadline", "cfq", "mq-deadline", "kyber", "bfq"))
        val T_PRESET = ps("preset", "温控预设", "balanced",
            "performance=拉满 CPU 上限 / balanced=恢复上限 / cool=降上限 / restore=回基线",
            listOf("performance", "balanced", "cool", "restore"))
        val T_MODE = ps("mode", "温控模式", "enabled",
            "disabled 会让 SoC 失去热保护，可能过热损坏硬件", listOf("enabled", "disabled"))
        val T_UART_DEV = ps("dev", "串口设备", "/dev/ttyS0",
            "先跑 tune.uart_scan 看有哪些节点，别拿基带 AT 通道乱读")
        val T_UART_SEC = ps("sec", "读取秒数", "2", "1~10；timeout 强制结束",
            listOf("1", "2", "3", "5", "10"))

        cap("tune.open_ui", G47, "★ 打开内核调校页（UART / 频率 / 调度 / 温控）",
            "独立页分区放 5 类探测与预设按钮，结果直接显示；底栏仍 5 项", SDK,
            sdk = "sdk.open_tune", timeoutSec = 20,
            note = "v64 新增。精细参数（khz / key / node / governor）仍走能力库执行弹窗。")
        cap("tune.env", G47, "★ 环境总探测：身份 / SELinux / 可写性 / remount",
            "uid、getenforce、resetprop 是否存在、各关键节点 RW/RO/MISS、mount 快照", SHELL,
            cmd = { DeviceTuneTools.envScript() }, timeoutSec = 40,
            note = "ENV=READ_ONLY_NO_WRITE。只是 [ -w ] 速览，不代表 SELinux 一定放行。")
        cap("tune.uart_scan", G47, "★ UART 串口探测（只读元数据）",
            "console= 启动参数、/proc/tty/drivers、/sys/class/tty、/dev 候选、dmesg、MTK 私有节点", SHELL,
            cmd = { DeviceTuneTools.uartScanScript() }, timeoutSec = 40,
            note = "UART_SCAN=READ_ONLY_NO_OPEN。绝不 cat /dev/tty*：手机串口常连基带 AT 通道，直接读会阻塞/干扰通信。")
        cap("tune.uart_read", G47, "⚠ UART 串口限时抓字节（DANGER）",
            "timeout 限时 + 最多 256 字节 + 十六进制输出，只报读到字节不解释帧", SHELL,
            risk = Risk.DANGER, params = listOf(T_UART_DEV, T_UART_SEC),
            cmd = { DeviceTuneTools.uartReadScript(it["dev"].orEmpty(), it["sec"].orEmpty()) },
            timeoutSec = 30,
            note = "不是字符设备 / 无读权限 / 没数据都 exit 2 报未执行。该口可能连着基带或调试控制台，读取会占用通道。")
        cap("tune.buildprop_scan", G47, "★ build.prop 定位与属性快照（只读）",
            "多份 build.prop 逐一定位（存在 / 大小 / RW）、getprop 当前值、setprop/resetprop 可用性", SHELL,
            cmd = { DeviceTuneTools.buildPropScanScript() }, timeoutSec = 40,
            note = "BUILD_PROP=READ_ONLY_NO_WRITE。Android 10+ 动态分区下 /system 默认只读，文件值未必等于运行时属性。")
        cap("tune.buildprop_set", G47, "⚠ 修改 build.prop（三种方式如实区分）",
            "runtime=setprop / resetprop=Magisk / file=备份后 remount rw 改文件；三种都回读", SHELL,
            risk = Risk.DANGER, params = listOf(T_KEY, T_PVAL, T_METHOD),
            cmd = { DeviceTuneTools.buildPropSetScript(it["key"].orEmpty(), it["value"].orEmpty(), it["method"].orEmpty()) },
            timeoutSec = 90,
            note = "runtime/resetprop 都不持久化；file 会被 AVB / dm-verity 拦到无法开机，改前备份到 Download/hypertoolbox/backup/tune/buildprop，改后回读文件内容。remount 失败一个字节都不动。")
        cap("tune.buildprop_restore", G47, "★ 从备份恢复 build.prop（sha256 校验）",
            "取最近一份 .prop.bak 写回，回读 sha256 一致才报 VERIFIED", SHELL,
            risk = Risk.DANGER, cmd = { DeviceTuneTools.buildPropRestoreScript() }, timeoutSec = 60,
            note = "BUILD_PROP=RESTORE_VERIFIED / RESTORE_MISMATCH。恢复后仍需重启才生效。")
        cap("tune.cpu_scan", G47, "★ CPU 频率与调度器（只读）",
            "policy*/ 的 min/max、cpuinfo_min/max、可用频率表、可用 governor、当前值、online", SHELL,
            cmd = { DeviceTuneTools.cpuScanScript() }, timeoutSec = 40,
            note = "CPU_SCAN=READ_ONLY_NO_WRITE。写频率前先看 scaling_available_frequencies，驱动会 clamp。")
        cap("tune.cpu_freq", G47, "修改 CPU 最小 / 最大频率（逐节点回读）",
            "写 policy*/scaling_min_freq 或 max_freq，支持 all / cpuN / policyN", SHELL,
            risk = Risk.MEDIUM, params = listOf(T_TARGET, T_KHZ, T_SEL),
            cmd = { DeviceTuneTools.cpuFreqScript(it["target"].orEmpty(), it["khz"].orEmpty(), it["sel"].orEmpty()) },
            timeoutSec = 60,
            note = "CPU_FREQ=VERIFIED 只保证 sysfs 回读一致；无节点写成功 / 部分失败分别 exit 2 / exit 3，不装成功。")
        cap("tune.gpu_scan", G47, "★ GPU 频率节点探测（只读）",
            "MTK GED / gpufreq、高通 kgsl、devfreq 候选逐个列值与 RW 状态", SHELL,
            cmd = { DeviceTuneTools.gpuScanScript() }, timeoutSec = 40,
            note = "GPU_SCAN=READ_ONLY_NO_WRITE。各 SoC 节点含义完全不同，本工具不替你猜哪个是 min/max。")
        cap("tune.gpu_freq", G47, "修改 GPU 最小 / 最大频率（逐节点回读）",
            "node 留空时按常见候选找第一个可写的并明说是猜测；写入后回读", SHELL,
            risk = Risk.MEDIUM, params = listOf(T_TARGET, T_KHZ, T_NODE),
            cmd = { DeviceTuneTools.gpuFreqScript(it["target"].orEmpty(), it["khz"].orEmpty(), it["node"].orEmpty()) },
            timeoutSec = 60,
            note = "GPU_FREQ=UNSUPPORTED_NO_NODE / READBACK_MISMATCH 都非零退出；回读一致 ≠ GPU 真跑在该频率。")
        cap("tune.sched_scan", G47, "★ 调度器可用值与当前值（只读）",
            "CPU governor 可用表 / 当前值、I/O scheduler（方括号=当前）、内核 sched tunable", SHELL,
            cmd = { DeviceTuneTools.schedScanScript() }, timeoutSec = 40,
            note = "SCHED_SCAN=READ_ONLY_NO_WRITE。别填表里没有的值。")
        cap("tune.sched_set", G47, "选择 CPU / I/O 调度器（写入 + 回读）",
            "cpu=scaling_governor、io=queue/scheduler；先核对可用表，逐节点回读", SHELL,
            risk = Risk.MEDIUM, params = listOf(T_KIND, T_SCHED),
            cmd = { DeviceTuneTools.schedSetScript(it["kind"].orEmpty(), it["value"].orEmpty()) },
            timeoutSec = 60,
            note = "不支持的值直接拒绝；SCHED=NO_NODE / PARTIAL 都非零退出。")
        cap("tune.thermal_scan", G47, "★ 温控节点与基线（只读）",
            "thermal_zone* 的 type/temp/mode/policy/trip_point、厂商私有节点、基线文件状态", SHELL,
            cmd = { DeviceTuneTools.thermalScanScript() }, timeoutSec = 40,
            note = "THERMAL_SCAN=READ_ONLY_NO_WRITE。多数 ROM 的 mode / trip_point 并不可写。")
        cap("tune.thermal_preset", G47, "★ 选择温控预设（性能 / 均衡 / 清凉 / 恢复）",
            "performance 拉满上限、balanced 恢复、cool 降中位 + powersave、restore 回基线", SHELL,
            risk = Risk.MEDIUM, params = listOf(T_PRESET),
            cmd = { DeviceTuneTools.thermalPresetScript(it["preset"].orEmpty()) }, timeoutSec = 120,
            note = "所有预设都不关温控（过热会伤硬件）；非 restore 预设自动先存基线。节点不可写只跳过并明说，不装成功。")
        cap("tune.thermal_mode", G47, "⚠ 温控开关 enabled / disabled（DANGER）",
            "逐 thermal_zone*/mode 写入并回读，强制先存基线；disabled = 失去热保护", SHELL,
            risk = Risk.DANGER, params = listOf(T_MODE),
            cmd = { DeviceTuneTools.thermalModeScript(it["mode"].orEmpty()) }, timeoutSec = 60,
            note = "可能过热降频 / 重启 / 损坏硬件，默认预设绝不碰它。恢复用 tune.restore 或本条填 enabled。")
        cap("tune.snapshot", G47, "★ 保存调校基线（CPU / I/O / 温控）",
            "把 min/max、governor、I/O scheduler、thermal mode 逐项写到 baseline.txt 并回显", SHELL,
            cmd = { DeviceTuneTools.snapshotScript() }, timeoutSec = 60,
            note = "SNAPSHOT=SAVED；路径 /sdcard/Download/hypertoolbox/backup/tune/baseline.txt。一个节点都读不到就 exit 2，不建空基线。")
        cap("tune.restore", G47, "★ 一键恢复基线（逐项回读）",
            "按 baseline.txt 逐节点写回，I/O scheduler 解析当前选中项，OK/BAD 计数", SHELL,
            risk = Risk.MEDIUM, cmd = { DeviceTuneTools.restoreScript() }, timeoutSec = 90,
            note = "RESTORE=VERIFIED 才算全过；NO_BASELINE / INCOMPLETE 都非零退出。")
        cap("tune.faq", G47, "★ 原理与边界（UART / build.prop / 频率 / 温控）",
            "三种改属性方式的区别、各厂商 GPU 节点差异、为什么预设不关温控", SHELL,
            cmd = { DeviceTuneTools.faqScript() }, timeoutSec = 20,
            note = "TUNE_FAQ=TEXT_ONLY_NO_EXEC。改 build.prop / 关温控可能变砖，请确保能进 recovery。")

    }

    val groups: List<String> = all.map { it.group }.distinct()

    fun byGroup(group: String): List<Capability> = all.filter { it.group == group }

    fun search(q: String): List<Capability> {
        if (q.isBlank()) return all
        val k = q.trim().lowercase()
        return all.filter {
            it.title.contains(k, true) || it.desc.contains(k, true) ||
                it.id.contains(k, true) || it.group.contains(k, true)
        }
    }

    /** 应用管理页：列出所有带 pkg 参数的能力，直接对某个包执行 */
    fun forPackage(): List<Capability> =
        all.filter { it.params.any { p -> p.key == "pkg" } }
}
