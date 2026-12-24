package com.hyper.toolbox.core.backends

import android.app.ActivityManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.text.format.Formatter
import android.widget.Toast
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.Tasks
import com.hyper.toolbox.HyperApplication
import com.hyper.toolbox.core.AppApiSupport
import com.hyper.toolbox.core.OwnerInstaller
import com.hyper.toolbox.core.OwnerRelease
import com.hyper.toolbox.core.RotationOverlay
import com.hyper.toolbox.core.UserRestrictions
import com.hyper.toolbox.core.HyperVpnService
import com.hyper.toolbox.core.VpnConfig
import com.hyper.toolbox.core.SettingsActions
import com.hyper.toolbox.core.PermissionCatalog
import com.hyper.toolbox.core.OriginOsExtras
import com.hyper.toolbox.core.ToolboxV24
import com.hyper.toolbox.core.AppExtras
import com.hyper.toolbox.core.NavBus
import com.hyper.toolbox.core.CapBackendPrefs
import com.hyper.toolbox.core.FileOps
import com.hyper.toolbox.core.BackupTools
import com.hyper.toolbox.core.RootCheck
import com.hyper.toolbox.core.SeccompTools
import com.hyper.toolbox.receivers.HyperNotificationListener
import com.hyper.toolbox.core.Backend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.hyper.toolbox.core.BackendHandler
import com.hyper.toolbox.core.Capability
import com.hyper.toolbox.core.ExecResult
import java.util.concurrent.TimeUnit

/**
 * 「应用 API」这一层。
 *
 * 之前把这一层写窄了：只放了一堆跳设置页的 Intent，于是看起来像
 * 「普通应用什么都干不了」。实际上 targetSdk 35 上仍有大量真实可用的接口，
 * 只是要分三档理解：
 *
 *  A) 读取类，完全可用：WifiManager.startScan/getScanResults/getConnectionInfo、
 *     ConnectivityManager.NetworkCallback/getNetworkCapabilities、LocationManager
 *     状态、BluetoothAdapter 状态、Settings.Secure 读值。
 *  B) 应用发起 + 一次系统确认即生效：Settings.Panel.ACTION_WIFI、
 *     BluetoothAdapter.ACTION_REQUEST_ENABLE、WifiNetworkSpecifier + requestNetwork、
 *     GMS LocationSettingsRequest 的 resolution 对话框（就是那种「开启定位」弹窗）。
 *     这和「让用户自己进设置里翻开关」完全不是一回事。
 *  C) 无确认静默开关，普通第三方确实被挡：setWifiEnabled / BluetoothAdapter.enable
 *     / 写 Secure.LOCATION_MODE。targetSdk≥29 返回 false、≥33 返回 false、
 *     WRITE_SECURE_SETTINGS 是 signature 级。豁免只有 DO/PO、系统应用、
 *     或把 targetSdk 降到 28 以下（很多玩机工具就是这么干的）。
 *
 * 本后端对 C 档如实返回系统结果并给出替代路径，绝不伪装成功。
 */
object SdkBackend : BackendHandler {

    override val kind: Backend = Backend.SDK
    override fun available(): Boolean = true

    private val ctx get() = HyperApplication.ctx
    private val appCtx get() = ctx.applicationContext
    private val wm: WifiManager get() = appCtx.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val cm: ConnectivityManager get() = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val lm: LocationManager get() = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val bm: BluetoothManager? get() = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    override suspend fun execute(cap: Capability, args: Map<String, String>): ExecResult =
        executeOn(cap, args, forceMain = false)

    /**
     * 【v25】Engine.run() 全程在 Dispatchers.IO 上跑，但 Toast / WindowManager.addView
     * 这类 UI 动作要求调用线程有 Looper，否则抛
     * `java.lang.NullPointerException: Can't toast on a thread that has not called Looper.prepare()`。
     * 不能一刀切 Main —— locationResolution() 里 Tasks.await(8s)、Wifi 扫描、反射探测
     * 都是阻塞调用，切主线程会 ANR。所以：① 已知 UI 动作按白名单走 Main；
     * ② 兜底：真漏了就在 catch 里识别 Looper 异常，自动切 Main 重跑一次。
     */
    private suspend fun executeOn(
        cap: Capability,
        args: Map<String, String>,
        forceMain: Boolean
    ): ExecResult = withContext(
        if (forceMain || isUiAction(cap.sdkAction)) Dispatchers.Main else Dispatchers.IO
    ) {
        val a = cap.sdkAction ?: return@withContext ExecResult(false, "无 SDK 动作", kind)
        val pkg = args["pkg"].orEmpty()
        val on = args["on"] != "false"
        return@withContext try {
            when (a) {
                // ---------------- 跳转 / 面板 ----------------
                "intent.uninstall" -> launch(
                    Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")),
                    "已打开卸载确认页，仍需用户点击确认（普通应用不能静默卸载）"
                )
                "intent.install" -> {
                    val raw = args["apk"].orEmpty()
                    val uri: Uri = if (raw.startsWith("content://") || raw.startsWith("http")) {
                        Uri.parse(raw)
                    } else {
                        androidx.core.content.FileProvider.getUriForFile(
                            ctx, "${ctx.packageName}.fileprovider", java.io.File(raw)
                        )
                    }
                    launch(
                        Intent(Intent.ACTION_VIEW)
                            .setDataAndType(uri, "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        "已打开安装确认页（普通应用无法静默安装）"
                    )
                }
                "intent.app_details" -> launch(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")),
                    "已打开应用详情页（可在其中清除数据 / 强制停止）"
                )
                "intent.wifi_panel" -> launch(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY), "已打开网络连接面板")
                "intent.wifi_panel_only" -> launch(Intent(Settings.Panel.ACTION_WIFI), "已打开 WiFi 控制面板（浮层，不离开本应用）")
                "intent.nfc_panel" -> launch(Intent(Settings.Panel.ACTION_NFC), "已打开 NFC 面板")
                "intent.volume_panel" -> launch(Intent(Settings.Panel.ACTION_VOLUME), "已打开音量面板")
                "intent.manage_write_settings" -> launch(
                    Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$pkg")), "已打开修改系统设置授权页"
                )
                "intent.usage_access" -> launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), "已打开使用情况访问页")
                "intent.notification_listener" -> launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), "已打开通知使用权页")
                "intent.accessibility" -> launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "已打开无障碍设置页")
                "intent.device_admin" -> launch(Intent(Settings.ACTION_SECURITY_SETTINGS), "已打开安全设置（设备管理员在更深处）")
                "intent.developer" -> launch(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), "已打开开发者选项")
                "intent.wireless_debug" -> launch(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), "已打开开发者选项，请进入「无线调试」并配对 Shizuku")
                "intent.location" -> launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), "已打开位置设置")
                "intent.bluetooth" -> launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "已打开蓝牙设置")
                "intent.nfc" -> launch(Intent(Settings.ACTION_NFC_SETTINGS), "已打开 NFC 设置")
                "intent.display" -> launch(Intent(Settings.ACTION_DISPLAY_SETTINGS), "已打开显示设置")
                "intent.apn" -> launch(Intent(Settings.ACTION_APN_SETTINGS), "已打开 APN 设置")
                "intent.tether" -> launch(Intent(Settings.ACTION_WIRELESS_SETTINGS), "已打开网络共享设置")
                "intent.data_usage" -> launch(Intent(Settings.ACTION_DATA_USAGE_SETTINGS), "已打开流量统计")
                "intent.vpn" -> launch(Intent(Settings.ACTION_VPN_SETTINGS), "已打开 VPN 设置")
                "intent.vpn_settings" -> launch(Intent(Settings.ACTION_VPN_SETTINGS), "已打开 VPN / 私人 DNS 设置页")
                "intent.vpn_ui" -> launch(Intent(Settings.ACTION_VPN_SETTINGS), "已打开 VPN 设置")
                "intent.battery" -> launch(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), "已打开电池优化设置")
                "intent.airplane" -> launch(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS), "已打开飞行模式设置")
                "intent.notification_settings" -> launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg), "已打开应用通知设置")
                "intent.overlay" -> launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$pkg")), "已打开悬浮窗授权页")

                // ---------------- v21：原生设置直达 / 权限清单 ----------------
                "intent.settings_home" -> launch(Intent(Settings.ACTION_SETTINGS), "已打开系统设置首页 ACTION_SETTINGS")
                "intent.settings_page" -> {
                    val field = args["page"].orEmpty().ifBlank { "ACTION_SETTINGS" }
                    val action = SettingsActions.resolve(field)
                    if (action.isNullOrBlank()) {
                        ExecResult(
                            false,
                            "本机 SDK 里找不到常量 $field（可能是隐藏 API 或该版本没有）。\n\n" +
                                "可先跑「探测本机可用的设置页」看哪些能用；或用「用 action 字符串强制跳设置页」直接填完整 action。",
                            kind
                        )
                    } else {
                        val i = Intent(action)
                        if (SettingsActions.needsPackage(field) && pkg.isNotBlank()) {
                            when (field) {
                                "ACTION_APPLICATION_DETAILS_SETTINGS",
                                "ACTION_MANAGE_OVERLAY_PERMISSION",
                                "ACTION_MANAGE_WRITE_SETTINGS",
                                "ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS" ->
                                    i.data = Uri.parse("package:$pkg")
                                "ACTION_APP_NOTIFICATION_SETTINGS" ->
                                    i.putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                            }
                        }
                        val cn = SettingsActions.labels.getOrNull(SettingsActions.fields.indexOf(field)) ?: field
                        launch(i, "已打开「$cn」\nfield=$field\naction=$action" +
                            if (SettingsActions.needsPackage(field)) "\n附带包名：$pkg" else "")
                    }
                }
                "sdk.settings_probe" -> ok(SettingsActions.probeText())
                "sdk.perm_inspect" -> ok(PermissionCatalog.inspectText(appCtx, pkg))

                // ---------------- v33/v34：文件管理器页面 ----------------
                "sdk.open_files" -> {
                    NavBus.go("FILES")
                    ok("已切到「文件」页。\n入口只有首页快捷入口与本能力库（v34 起底栏不再放「文件」）；" +
                        "应用详情页也能直接定位到该应用的 /data/user/0/<pkg>。")
                }

                // ---------------- v39：新页面 / 应用备份 .ab / 通知历史 ----------------
                "sdk.open_hw" -> {
                    NavBus.go("HW")
                    ok("已切到「硬件自检」页：传感器实时读数、纯色坏点轮播、触摸轨迹、振动、" +
                        "扬声器 440Hz、麦克风振幅、指纹 / NFC / 电池状态。全部公开 SDK，不需要 Shizuku / Root。")
                }
                "sdk.open_scene" -> {
                    NavBus.go("SCENE")
                    ok("已切到「曲线 / 监视器」页：充放电曲线（功率/电量/温度）、省电熄屏、" +
                        "六个悬浮窗监视器、后台应用读取。\n" +
                        "耗电记录会自动走 DO → ADB 守护 → 通知/无障碍 三级保活，停止时撤销。")
                }
                // ---------------- v52：Root 环境检测页 ----------------
                "sdk.open_env" -> {
                    NavBus.go("ENV")
                    ok("已切到「Root 环境检测」页：${RootCheck.all.size} 项只读检查，" +
                        "覆盖常驻 root 与临时 root 痕迹、SELinux/AVB、内核模块、Hook 注入、权限越界。\n" +
                        "自动按 Shizuku → Root 依次尝试；SDK 层 12 项本地算，不需要高权限。" +
                        "\n本模块只观测，不获取 root、不触发提权、不修改系统状态。")
                }
                "sdk.env_sdk" -> ok(RootCheck.sdkText(appCtx))
                // ---------------- v55：Seccomp ----------------
                "sdk.sc_self" -> ok(SeccompTools.selfStatus())
                "sdk.sc_faq" -> ok(SeccompTools.faq())
                // ---------------- v56：Seccomp 策略编辑页 ----------------
                "sdk.open_secpol" -> {
                    NavBus.go("SECPOL")
                    ok("已切到「Seccomp 策略编辑」页：改前备份到 /sdcard、dry-run（结构 + 子进程真实加载 BPF）、" +
                        "常驻可回滚卡、一键恢复 + 软重启。\n" +
                        "按你意见 zygote 不再硬禁，所有 policy 都可选；改错可能无法开机，恢复需要 recovery。")
                }
                // ---------------- v61：山寨机验机页 ----------------
                "sdk.open_sz" -> {
                    NavBus.go("SZ")
                    ok("已切到「山寨机验机」页：白眼式三列交叉（系统宣称 / 内核 sysfs / " +
                        "eMMC 寄存器），覆盖容量、SoC、运存、屏幕、电池、GSI 层来源。\n" +
                        "本页只读；离线解析 MTKClient dump 与 root 显示层恢复在能力库 sz.dump_* / szr.*。")
                }
                // ---------------- v65：主动放弃设备所有者（自救出口） ----------------
                "sdk.owner_status" -> ok(OwnerRelease.statusText())
                "sdk.owner_release" -> {
                    val mode = args["mode"].orEmpty().ifBlank { "auto" }
                    val text = OwnerRelease.release(mode)
                    if (text.contains("RELEASE=VERIFIED") || text.contains("RELEASE=NOT_OWNER")) {
                        ExecResult(true, text, kind)
                    } else {
                        ExecResult(false, text, kind)
                    }
                }
                // ---------------- v64：内核调校页 ----------------
                "sdk.open_tune" -> {
                    NavBus.go("TUNE")
                    ok("已切到「内核调校」页：UART 串口元数据、build.prop 三种改法、CPU/GPU 频率、" +
                        "CPU/I/O 调度器、温控预设。\n" +
                        "所有写入逐节点回读，改前自动存基线到 Download/hypertoolbox/backup/tune；" +
                        "预设不关温控，关温控单列 DANGER。精细参数在能力库 tune.* 里填。")
                }
                "sdk.open_notif_history" -> {
                    NavBus.go("NOTIF_HISTORY")
                    ok("已切到「通知历史」页：200 条内存环形缓冲，按应用筛选 / 搜索 / 复制。" +
                        "\n需先在系统设置里授予「通知使用权」；能读到验证码与聊天预览，只在本机显示。")
                }
                "sdk.backup_ab_list" -> {
                    val p = args["path"].orEmpty()
                    val text = BackupTools.abInspect(p, list = true)
                    if (text.startsWith("✗")) ExecResult(false, text, kind) else ok(text)
                }
                "sdk.backup_ab_extract" -> {
                    val p = args["path"].orEmpty()
                    val e = args["entry"].orEmpty()
                    val d = args["dst"].orEmpty().ifBlank {
                        "/sdcard/Download/HyperToolbox/" + e.substringAfterLast('/')
                    }
                    val text = BackupTools.abExtract(p, e, d)
                    if (text.startsWith("✗")) ExecResult(false, text, kind) else ok(text)
                }
                "sdk.notif_history" -> ok(HyperNotificationListener.recordText())
                "sdk.notif_history_by_pkg" -> {
                    val pkg = args["pkg"].orEmpty()
                    val rows = HyperNotificationListener.byApp(pkg)
                    if (rows.isEmpty()) ok("（该应用暂无通知记录，或还没授予通知使用权）")
                    else {
                        val fmt = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.getDefault())
                        ok(buildString {
                            appendLine("=== ${if (pkg.isBlank()) "全部" else pkg} 的通知历史（${rows.size} 条）===")
                            rows.forEach {
                                appendLine("${fmt.format(java.util.Date(it.time))}  ${it.kind}  ${it.pkg}")
                                appendLine("    ${it.title} | ${it.body}")
                            }
                        }.trimEnd())
                    }
                }

                // v35：应用自身档列目录 —— 不需要 Shizuku / Root / 任何 shell
                "sdk.file_list_local" -> {
                    val p = args["path"].orEmpty().ifBlank { "/sdcard" }
                    val l = FileOps.listLocal(p)
                    ExecResult(l.errors.isEmpty(), FileOps.formatLocalListing(l, p), kind)
                }

                // ---------------- v32：使用情况 / APK 签名证书 ----------------
                "sdk.usage_stats" -> {
                    val txt = AppExtras.usageText(appCtx, args["days"]?.toIntOrNull() ?: 7)
                    if (txt.startsWith("✗") || txt.startsWith("查询返回空"))
                        ExecResult(false, txt, kind) else ok(txt)
                }
                "sdk.app_cert" -> {
                    val txt = AppExtras.certText(appCtx, pkg)
                    if (txt.startsWith("✗")) ExecResult(false, txt, kind) else ok(txt)
                }

                // ---------------- v23：拨号暗码 ----------------
                "sdk.secret_known" -> ok(OriginOsExtras.knownText())
                "intent.secret_dial" -> {
                    val c = args["code"].orEmpty().filter { it.isDigit() }
                    if (c.isBlank()) {
                        ExecResult(false, "暗码为空，请只填中间数字（如 2288）。", kind)
                    } else {
                        val full = "*#*#$c#*#*"
                        // '#' 在 URI 里是 fragment 分隔符，必须编码，否则拨号盘只收到前半段
                        launch(
                            Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(full))),
                            "已把 *#*#$c#*#* 填入拨号盘（不会自动拨出）\n" +
                                "输完最后一个字符后系统会发 android_secret_code://$c 广播。"
                        )
                    }
                }
                "intent.secret_mmi" -> {
                    val c = args["code"].orEmpty().filter { it.isDigit() }
                    if (c.isBlank()) {
                        ExecResult(false, "暗码为空，请只填中间数字（如 225）。", kind)
                    } else {
                        launch(
                            Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode("*#$c#"))),
                            "已把 *#$c# 填入拨号盘（MMI / USSD 形式，不是 SECRET_CODE 广播）"
                        )
                    }
                }
                // ---------------- v24：任意 Activity 跳转（SDK 层，失败交由 shell/root 升级） ----------------
                "intent.start_component" -> {
                    val comp = args["comp"].orEmpty().trim()
                    val slash = comp.indexOf('/')
                    if (slash <= 0) {
                        ExecResult(false, "组件名格式不对：$comp（应为 包名/类名）", kind)
                    } else {
                        val p = comp.substring(0, slash)
                        var c = comp.substring(slash + 1)
                        if (c.startsWith('.')) c = p + c
                        val i = Intent().setClassName(p, c)
                        applyIntentArgs(i, args, withAction = true)
                        launch(
                            i,
                            "已用应用 API 发起启动 $comp\n" +
                                "若屏幕无变化：exported=false / 类不存在 / 需要特定用户，" +
                                "Engine 会自动升级到 Shizuku(shell)，再不行升 root。"
                        )
                    }
                }
                "intent.start_implicit" -> {
                    val act = args["action"].orEmpty().trim()
                    if (act.isBlank()) {
                        ExecResult(false, "Action 为空，没有可匹配的 Activity", kind)
                    } else {
                        val i = Intent(act)
                        applyIntentArgs(i, args, withAction = false)
                        launch(i, "已用应用 API 发起隐式启动 action=$act；无响应者会自动升级到 shell/root")
                    }
                }
                "intent.user_settings" -> launch(
                    Intent("android.settings.USER_SETTINGS"),
                    "已打开系统多用户设置页；在里面点「添加用户」即可创建。\n" +
                        "若 ROM 藏了入口会自动升级到 shell 显式组件重试。"
                )
                "intent.battery_health" -> launch(
                    Intent("android.settings.BATTERY_SAVER_SETTINGS"),
                    "已打开系统电池设置；找「电池健康与充电 > 直驱供电」。\n" +
                        "需插着充电器且电量>20%；若该页没有直驱供电会自动升级到 shell 显式组件重试。"
                )
                "sdk.clear_cap_modes" -> {
                    val n = CapBackendPrefs.count()
                    CapBackendPrefs.clearAll()
                    ok("已清空 $n 条能力的执行方式覆盖，全部恢复为「跟随全局策略」。\n" +
                        "首页的全局后端策略未被改动。")
                }
                "sdk.grant_delegation" -> {
                    val before = com.hyper.toolbox.core.DhizukuClient.delegatedScopesText()
                    val r = com.hyper.toolbox.core.DhizukuClient.grantDelegatedScopes()
                    val after = com.hyper.toolbox.core.DhizukuClient.delegatedScopesText()
                    ok("申请前 scopes：$before\n\n$r\n\n申请后 scopes：$after\n\n" +
                        "setPackagesSuspended / setApplicationHidden 需要 delegation-package-access；" +
                        "没有它，走 Dhizuku 代理时会报 SecurityException。")
                }
                "sdk.device_name_get" -> {
                    val n = runCatching {
                        Settings.Global.getString(appCtx.contentResolver, Settings.Global.DEVICE_NAME)
                    }.getOrNull()
                    ok("Settings.Global.DEVICE_NAME = $n\n" +
                        "公开 API 直接读取，无需任何权限；要修改请用「修改设备名称」能力（走 shell 写 global 表）。")
                }

                // ---------------- WiFi：读取类（真·应用 API，无需确认） ----------------
                "sdk.wifi_state" -> ok(
                    "wifiEnabled=${wm.isWifiEnabled}\nwifiState=${wm.wifiState} " +
                        "(0=DISABLING 1=DISABLED 2=ENABLING 3=ENABLED 4=UNKNOWN)\n" +
                        "本机 WiFi 状态由 WifiManager 直接读出，无需任何高权限。"
                )
                "sdk.wifi_scan" -> {
                    val r = wm.startScan()
                    ok(
                        "startScan() 返回 $r\n" +
                            if (!r) "返回 false 通常是被系统节流（Android 9+ 前台约每 2 分钟 4 次、后台更严）或定位/NEARBY_WIFI 未满足；稍后用「读取 WiFi 扫描结果」查看缓存结果。"
                            else "扫描已发起，结果通过 SCAN_RESULTS_AVAILABLE_ACTION 送达，稍等 1~3 秒执行「读取 WiFi 扫描结果」。"
                    )
                }
                "sdk.wifi_scan_results" -> {
                    val list = try { wm.scanResults } catch (t: Throwable) { emptyList() }
                    if (list.isEmpty()) ok(
                        "扫描结果为空。常见原因：定位服务未开启、未授予 ACCESS_FINE_LOCATION / NEARBY_WIFI、" +
                            "或扫描被节流。可先执行「开启定位（系统弹窗）」再重试。"
                    )
                    else ok(buildString {
                        appendLine("扫描结果 ${list.size} 条（按信号强度排序）：")
                        list.sortedByDescending { it.level }.take(60).forEach { s ->
                            val band = if (s.frequency > 5000) "5GHz" else if (s.frequency > 2400) "2.4GHz" else "${s.frequency}MHz"
                            appendLine("• ${s.SSID}  ${s.level} dBm  $band  BSSID=${s.BSSID}  ${s.capabilities}")
                        }
                    })
                }
                "sdk.wifi_info" -> {
                    // v66：Android 16 / 部分 GSI 下 WifiManager.connectionInfo 的 networkId
                    // 固定为 -1，但 supplicantState / ipAddress 仍有效；旧版仅凭 networkId==-1
                    // 就把已连 WiFi 报成「未连接」（同机 api.wifi_dhcp 与 api.net_active 都读到了
                    // 192.168.1.104）。改为按真实连接信号判定，并用 ConnectivityManager
                    // activeNetwork 的 TransportInfo（Android 12+ 官方替代路径）交叉验证。
                    fun safe(block: () -> String): String = runCatching(block).getOrDefault("<读不到>")
                    val legacy = runCatching { wm.connectionInfo }.getOrNull()
                    val active = runCatching {
                        cm.getNetworkCapabilities(cm.activeNetwork)?.transportInfo as? android.net.wifi.WifiInfo
                    }.getOrNull()
                    fun android.net.wifi.WifiInfo.connectedLike(): Boolean = runCatching {
                        networkId != -1 ||
                            supplicantState == android.net.wifi.SupplicantState.COMPLETED ||
                            ipAddress != 0
                    }.getOrDefault(false)
                    val i = listOfNotNull(active, legacy).firstOrNull { it.connectedLike() }
                    val dhcpIp = runCatching { wm.dhcpInfo.ipAddress }.getOrDefault(0)
                    if (i == null) ok(
                        "当前未连接 WiFi（connectionInfo=" +
                            (legacy?.let { "networkId=${it.networkId},supplicant=${it.supplicantState},ip=${it.ipAddress}" } ?: "null") +
                            "，activeWifi=${active != null}，dhcpIp=${Formatter.formatIpAddress(dhcpIp)}）"
                    ) else {
                        val src = if (i === active) "ConnectivityManager.activeNetwork.TransportInfo" else "WifiManager.connectionInfo"
                        val ip = if (i.ipAddress != 0) i.ipAddress else dhcpIp
                        val ssid = safe { i.ssid }
                        ok(
                            "已连接 WiFi（来源：$src）\n" +
                                "SSID=$ssid\nBSSID=${safe { i.bssid }}\nRSSI=${safe { "${i.rssi} dBm" }}\n" +
                                "linkSpeed=${safe { "${i.linkSpeed} Mbps" }}\nfrequency=${safe { "${i.frequency} MHz" }}\n" +
                                "ip=${Formatter.formatIpAddress(ip)}\nnetworkId=${safe { "${i.networkId}" }}\n" +
                                "supplicantState=${safe { "${i.supplicantState}" }}" +
                                (if (i.networkId == -1)
                                    "\n注：networkId=-1 在 Android 16 / 部分 GSI 上不代表未连接，以 supplicantState / IP 为准。"
                                else "") +
                                (if (ssid == "<unknown ssid>")
                                    "\n注：SSID 被系统脱敏为 <unknown ssid>，需开启定位并授予定位权限才能读到真实名称，不影响连接判定。"
                                else "")
                        )
                    }
                }
                "sdk.wifi_dhcp" -> {
                    val d = wm.dhcpInfo
                    ok(
                        "ip=${Formatter.formatIpAddress(d.ipAddress)}\ngateway=${Formatter.formatIpAddress(d.gateway)}\n" +
                            "netmask=${Formatter.formatIpAddress(d.netmask)}\ndns1=${Formatter.formatIpAddress(d.dns1)}\n" +
                            "dns2=${Formatter.formatIpAddress(d.dns2)}\nserver=${Formatter.formatIpAddress(d.serverAddress)}\n" +
                            "lease=${d.leaseDuration}s"
                    )
                }
                "sdk.wifi_configured" -> {
                    val c = try { wm.configuredNetworks } catch (t: Throwable) { emptyList() }
                    ok(
                        "getConfiguredNetworks() 返回 ${c?.size ?: 0} 条\n" +
                            "Android 10+ 对第三方应用固定返回空列表（仅系统应用 / DO / PO / 运营商应用可见），" +
                            "这是隐私限制，不是权限没给够。替代：WifiNetworkSuggestion 或 Shizuku 下 `cmd wifi list-networks`。"
                    )
                }

                // ---------------- WiFi：应用发起 + 一次系统确认 ----------------
                "sdk.wifi_connect" -> ok(
                    AppApiSupport.requestWifi(
                        args["ssid"].orEmpty(), args["pass"].orEmpty(),
                        args["wpa3"] != "true"
                    )
                )
                "sdk.wifi_disconnect_spec" -> ok(AppApiSupport.dropWifiRequest())
                "sdk.wifi_suggest_add" -> ok(AppApiSupport.suggest(args["ssid"].orEmpty(), args["pass"].orEmpty()))
                "sdk.wifi_suggest_clear" -> ok(AppApiSupport.clearSuggestions())

                // ---------------- WiFi：C 档，如实报系统拒绝 ----------------
                "sdk.wifi_set_enabled" -> {
                    val probe = runCatching { @Suppress("DEPRECATION") wm.setWifiEnabled(on) }
                    if (probe.getOrDefault(false)) {
                        ok("setWifiEnabled($on) 返回 true（本设备/本 ROM 放行了旧接口）")
                    } else {
                        val err = probe.exceptionOrNull()?.let { "（${it.javaClass.simpleName}: ${it.message}）" } ?: ""
                        ExecResult(
                            false,
                            "setWifiEnabled($on) 未生效$err\n" +
                                "原因：本应用 targetSdk=35，Android 10+ 起第三方应用（非系统/DO/PO）不能静默开关 WiFi。" +
                                "AOSP WifiServiceImpl 会检查 isTargetSdkLessThanQ，不满足直接 return false。\n" +
                                "可选路径：① Settings.Panel.ACTION_WIFI 面板（一次点击）；② DO/PO（Dhizuku）；" +
                                "③ Shizuku 下 `svc wifi enable/disable`；④ 把 targetSdk 降到 28（很多玩机工具这么做，但会牺牲新版本兼容与上架资格）。",
                            kind
                        )
                    }
                }
                "sdk.wifi_legacy_disconnect" -> {
                    val probe = runCatching { @Suppress("DEPRECATION") wm.disconnect() }
                    if (probe.getOrDefault(false)) {
                        ok("disconnect() 返回 true")
                    } else {
                        ExecResult(
                            false,
                            "disconnect() 未生效 —— Android 10+ 第三方应用不能强制断开当前 WiFi。\n" +
                                "替代：若这是本应用用 WifiNetworkSpecifier 连的，执行「断开 WifiNetworkSpecifier 连接」；" +
                                "否则走 Settings.Panel / Shizuku。", kind
                        )
                    }
                }

                // ---------------- 定位：读取 + GMS 一次确认即开 ----------------
                "sdk.location_state" -> ok(
                    "isLocationEnabled=${lm.isLocationEnabled}\n" +
                        "GPS_PROVIDER=${lm.isProviderEnabled(LocationManager.GPS_PROVIDER)}\n" +
                        "NETWORK_PROVIDER=${lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)}\n" +
                        "LOCATION_MODE(读)=${try { Settings.Secure.getInt(ctx.contentResolver, Settings.Secure.LOCATION_MODE) } catch (t: Throwable) { "不可读" }}\n" +
                        "注意：读不需要权限；写 LOCATION_MODE 需要 signature 级 WRITE_SECURE_SETTINGS。"
                )
                "sdk.location_providers" -> ok(
                    "allProviders=${lm.allProviders}\nenabledProviders=${lm.getProviders(true)}"
                )
                "sdk.location_resolution" -> locationResolution(args)
                "sdk.location_settings" -> launch(
                    Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS),
                    "已打开位置信息设置页（GMS 不可用时的降级路径）"
                )

                // ---------------- 蓝牙：读取 + 一次确认 + 如实报拒绝 ----------------
                "sdk.bt_state" -> {
                    val ad = bm?.adapter
                    if (ad == null) ok("本设备无蓝牙适配器")
                    else ok(
                        "state=${ad.state} (10=OFF 11=TURNING_ON 12=ON 13=TURNING_OFF)\n" +
                            "isEnabled=${ad.isEnabled}\nname=${ad.name}\naddress=${ad.address}\n" +
                            "scanMode=${ad.scanMode}\nisDiscovering=${ad.isDiscovering}"
                    )
                }
                "sdk.bt_bonded" -> {
                    val ad = bm?.adapter
                    if (ad == null) ok("无蓝牙适配器")
                    else ok(
                        "已配对 ${ad.bondedDevices.size} 台：\n" +
                            ad.bondedDevices.joinToString("\n") { "• ${it.name ?: "(无名)"}  ${it.address}  type=${it.type}" }
                    )
                }
                "sdk.bt_enable_ui" -> launch(
                    Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE),
                    "已弹出系统「允许开启蓝牙」确认框，点一下即生效（Android 13+ 的正确路径）"
                )
                "sdk.bt_discovery" -> {
                    val r = try { bm?.adapter?.startDiscovery() ?: false } catch (t: Throwable) { false }
                    ok(
                        "startDiscovery() 返回 $r\n" +
                            if (!r) "需要 BLUETOOTH_SCAN 运行时权限且定位服务开启；Android 12+ 还需声明 neverForLocation。" else "扫描已启动，约 12 秒。"
                    )
                }
                "sdk.bt_enable_legacy" -> {
                    val r = try {
                        @Suppress("DEPRECATION") bm?.adapter?.enable() ?: false
                    } catch (t: Throwable) { false }
                    if (!r) ExecResult(
                        false,
                        "BluetoothAdapter.enable() 返回 false —— targetSdk≥33 起第三方应用禁止直接开关蓝牙。" +
                            "豁免仅 DO/PO/系统应用/GMS。正确替代：ACTION_REQUEST_ENABLE 弹一次确认，或 Shizuku 下 `svc bluetooth enable`。",
                        kind
                    ) else ok("enable() 返回 true（本 ROM 放行了旧接口）")
                }
                "sdk.bt_disable_legacy" -> {
                    val r = try {
                        @Suppress("DEPRECATION") bm?.adapter?.disable() ?: false
                    } catch (t: Throwable) { false }
                    if (!r) ExecResult(false, "BluetoothAdapter.disable() 返回 false —— 同上，targetSdk≥33 被禁。", kind)
                    else ok("disable() 返回 true")
                }

                // ---------------- 网络状态与网络日志（BroadcastReceiver 的现代等价） ----------------
                "sdk.net_active" -> ok(AppApiSupport.activeNetwork())
                "sdk.net_log_start" -> ok(AppApiSupport.startNetLog())
                "sdk.net_log_stop" -> ok(AppApiSupport.stopNetLog())
                "sdk.net_log_dump" -> {
                    val l = AppApiSupport.netLog()
                    ok(if (l.isEmpty()) "暂无网络事件，先执行「启动网络日志监听」" else "网络事件 ${l.size} 条：\n" + l.joinToString("\n"))
                }
                "sdk.net_log_clear" -> ok(AppApiSupport.clearNetLog())
                "sdk.net_bind_none" -> {
                    cm.bindProcessToNetwork(null)
                    ok("已清除本进程的网络绑定。注意：这只影响本应用自己走哪个网络，不是「关掉设备的网」。\n" +
                        "真正的断网需要 Settings.Panel / DO / Shizuku `svc data disable` / 飞行模式。")
                }
                "sdk.net_caps" -> {
                    val n = cm.activeNetwork
                    val c = n?.let { cm.getNetworkCapabilities(it) }
                    ok(
                        "activeNetwork=$n\ncapabilities=$c\n" +
                            "WIFI=${c?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)} " +
                            "CELLULAR=${c?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)} " +
                            "VPN=${c?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)}\n" +
                            "VALIDATED=${c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)}"
                    )
                }

                // ---------------- 原有自身能力 ----------------
                // ---------------- 本地 VPN 防火墙 ----------------
                "vpn.open_page" -> {
                    // 不再 startActivity 再压一个 MainActivity：统一交给 HyperRoot 切页，
                    // 这样从 VPN 页按返回会回到主界面，而不是回到旧 Activity 或退桌面。
                    com.hyper.toolbox.core.NavBus.go("VPN")
                    ok("已打开本地 VPN 防火墙页")
                }
                "vpn.start" -> {
                    val need = VpnService.prepare(ctx)
                    if (need != null) {
                        ExecResult(
                            false,
                            "✗ 还没拿到 VPN 授权。VpnService.prepare() 返回了一个系统确认 Intent，\n" +
                                "但能力库的执行器跑在后台，收不到 Activity result。\n" +
                                "请点「打开本地 VPN 防火墙页 ⭐」，在那里按「启动（需授权）」完成一次系统确认。",
                            kind
                        )
                    } else {
                        HyperVpnService.start(ctx)
                        ok("已有 VPN 授权，已发送启动指令（配置取 VPN 页最后一次保存的值）")
                    }
                }
                "vpn.stop" -> { HyperVpnService.stop(ctx); ok("已发送停止指令，tun 接口将关闭") }
                "vpn.status" -> ok(buildString {
                    appendLine("运行中：${if (VpnConfig.running.value) "是" else "否"}")
                    appendLine("模式：${VpnConfig.mode.title}")
                    appendLine("累计拦截 / 丢弃：${VpnConfig.blocked.value}")
                    appendLine("域名规则：${VpnConfig.domainRules().size} 条")
                    appendLine("圈选应用：${VpnConfig.packageRules().size} 个")
                    appendLine("上游 DNS：${VpnConfig.upstream}")
                }.trim())
                "vpn.log" -> ok(
                    if (VpnConfig.log.value.isEmpty()) "（暂无日志）"
                    else VpnConfig.log.value.joinToString("\n")
                )
                "vpn.blacklist_show" -> ok(buildString {
                    val r = VpnConfig.domainRules()
                    appendLine("当前域名黑名单共 ${r.size} 条：")
                    r.forEach { appendLine("  $it") }
                }.trim())
                "vpn.blacklist_add" -> {
                    val d = args["text"].orEmpty().trim().lowercase().removePrefix("*.")
                    if (d.isBlank()) ExecResult(false, "域名为空", kind)
                    else {
                        val lines = VpnConfig.domains.lines().toMutableList()
                        if (lines.none { it.trim().lowercase() == d }) lines.add(d)
                        VpnConfig.domains = lines.joinToString("\n")
                        ok("已加入黑名单：$d（子域同样生效）")
                    }
                }
                "vpn.blacklist_del" -> {
                    val d = args["text"].orEmpty().trim().lowercase().removePrefix("*.")
                    val before = VpnConfig.domainRules().size
                    VpnConfig.domains = VpnConfig.domains.lines()
                        .filter { it.trim().lowercase() != d }
                        .joinToString("\n")
                    ok("已移除 $d；规则数 $before → ${VpnConfig.domainRules().size}")
                }
                "vpn.blacklist_preset" -> {
                    VpnConfig.domains = VpnConfig.DEFAULT_DOMAINS
                    ok("已恢复预设广告域名清单（${VpnConfig.domainRules().size} 条）")
                }
                "sdk.toast" -> {
                    // Toast 内部要 Looper.myLooper() 建 Handler；由 executeOn 的白名单切到 Main
                    Toast.makeText(appCtx, args["text"].orEmpty(), Toast.LENGTH_SHORT).show()
                    ok("已弹出 Toast")
                }
                "sdk.vibrate" -> {
                    val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                    val ms = args["ms"]?.toLongOrNull() ?: 200L
                    if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
                    else @Suppress("DEPRECATION") v.vibrate(ms)
                    ok("已振动 $ms ms")
                }
                "sdk.clipboard" -> {
                    val cmgr = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cmgr.setPrimaryClip(android.content.ClipData.newPlainText("hyper", args["text"].orEmpty()))
                    ok("已写入剪贴板（Android 13+ 后台读取仍受限）")
                }
                "sdk.kill_self_bg" -> {
                    val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                    @Suppress("DEPRECATION") am.killBackgroundProcesses(ctx.packageName)
                    ok("已请求系统回收本应用后台进程（Android 14 起仅限自身；系统可能立刻重启组件）")
                }
                "sdk.component_toggle" -> {
                    val cn = ComponentName(pkg, args["comp"].orEmpty())
                    val state = if (args["state"] == "disable")
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    else PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    ctx.packageManager.setComponentEnabledSetting(cn, state, PackageManager.DONT_KILL_APP)
                    ok("已${if (state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) "禁用" else "启用"}自身组件 ${cn.flattenToShortString()}")
                }
                "sdk.hiddenapi" -> {
                    val c = Class.forName("org.lsposed.hiddenapibypass.HiddenApiBypass")
                    val m = c.getDeclaredMethod("addHiddenApiExemptions", Array<String>::class.java)
                    m.isAccessible = true
                    m.invoke(null, arrayOf("L"))
                    ok("已为本进程添加 hiddenapi 豁免（只影响本进程，不等于获得系统权限）")
                }
                "sdk.monitor" -> {
                    val i = Intent(ctx, com.hyper.toolbox.core.MonitorService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i)
                    else ctx.startService(i)
                    ok("已请求启动常驻监控服务（Android 15 要求用户在前台触发）")
                }
                // ---------------- 全局强制方向（悬浮窗，不用无障碍） ----------------
                "sdk.rot_permission" -> rot(RotationOverlay.openPermissionPage())
                "sdk.rot_status" -> ok(RotationOverlay.describe())
                "sdk.rot_force" -> rot(RotationOverlay.apply(args["mode"].orEmpty()))

                // ---- DO 安装的辅助能力（本身不需要 DO 身份）----
                "sdk.install_probe" -> rot(OwnerInstaller.probeFlags())
                "sdk.install_sessions" -> rot(OwnerInstaller.listSessions())
                "sdk.install_details" -> rot(OwnerInstaller.sessionDetails(args["value"].orEmpty()))
                "sdk.install_abandon" -> rot(OwnerInstaller.abandonSession(args["value"].orEmpty()))
                "sdk.restriction_list" -> rot(buildString {
                    appendLine("本设备可见的全部用户限制（${UserRestrictions.all.size} 项，反射自 android.os.UserManager）：")
                    UserRestrictions.all.forEach {
                        appendLine("  ${it.label.padEnd(40)} [${it.key}]  ${it.constName}")
                    }
                    appendLine()
                    append("⭐ 标记的是用户限制层面的全局开关；用「DO 用户限制」分组里的能力添加/清除。")
                })

                "sdk.notification" -> {
                    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                    if (Build.VERSION.SDK_INT >= 26) {
                        nm.createNotificationChannel(
                            android.app.NotificationChannel("hyper_test", "工具箱测试通知", android.app.NotificationManager.IMPORTANCE_DEFAULT)
                        )
                    }
                    val n = android.app.Notification.Builder(ctx, "hyper_test")
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle("满血工具箱")
                        .setContentText(args["text"].orEmpty())
                        .build()
                    nm.notify(1001, n)
                    ok("已发送测试通知")
                }
                else -> if (a.startsWith("sdk.rot@")) {
                    rot(RotationOverlay.apply(a.removePrefix("sdk.rot@")))
                } else {
                    ExecResult(false, "未实现的 SDK 动作：$a", kind)
                }
            }
        } catch (t: Throwable) {
            if (!forceMain && isLooperError(t)) {
                // 漏网之鱼：识别到 Looper 异常就自动切主线程重跑一次，用户看不到第一次失败
                executeOn(cap, args, forceMain = true)
            } else {
                val hint = if (isLooperError(t))
                    "\n\n⚠ 这是 UI 动作跑在 IO 线程导致的线程问题，不是权限 / 身份不足。" +
                        "已自动切主线程重试仍失败，请把这条能力 id 反馈。" else ""
                ExecResult(false, t.stackTraceToString().take(3000) + hint, kind)
            }
        }
    }

    /**
     * 哪些 SDK 动作必须在有 Looper 的线程跑。
     * RotationOverlay.apply 会 WindowManager.addView / updateViewLayout，
     * 跟 Toast 是同一个坑，只是之前没被点到；一并列入白名单。
     */
    private fun isUiAction(a: String?): Boolean {
        if (a == null) return false
        return a == "sdk.toast" ||
            a == "sdk.clipboard" ||
            a == "sdk.notification" ||
            a == "sdk.rot_permission" ||
            a == "sdk.rot_force" ||
            a.startsWith("sdk.rot@")
    }

    /** 异常链里找 Looper 特征（Toast / ViewRootImpl / Handler） */
    private fun isLooperError(t: Throwable): Boolean {
        var c: Throwable? = t
        var depth = 0
        while (c != null && depth++ < 12) {
            val m = c.message.orEmpty()
            if (m.contains("Looper.prepare", true) ||
                m.contains("not called Looper", true) ||
                m.contains("Can't create handler inside thread", true) ||
                m.contains("ViewRootImpl", true)
            ) return true
            c = c.cause
        }
        return false
    }

    /**
     * Google Play 服务的 LocationSettingsRequest 分辨率流程。
     * 就是玩机 App 里「开启定位」按钮点一下、弹出「如要继续，您的设备需要使用
     * 位置信息精确度功能」那个对话框的本体：应用 API 发起 → 用户点一次「开启」
     * → 定位服务与高精度同时打开 → WifiManager 扫描结果立刻回来。
     */
    private fun locationResolution(args: Map<String, String>): ExecResult {
        return try {
            val lr = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L).build()
            val builder = LocationSettingsRequest.Builder()
                .addLocationRequest(lr)
                .setNeedBle(args["ble"] != "false")
            val client = LocationServices.getSettingsClient(ctx)
            try {
                Tasks.await(client.checkLocationSettings(builder.build()), 8, TimeUnit.SECONDS)
                ok("✓ 位置设置已满足要求（定位服务已开、精度足够），无需改动")
            } catch (e: Exception) {
                var c: Throwable? = e
                while (c != null && c !is ResolvableApiException) c = c.cause
                if (c is ResolvableApiException) {
                    c.resolution.send()
                    ok(
                        "✓ 已弹出系统的「位置信息精确度 / 开启设备位置信息」确认框。\n" +
                            "点「开启」后定位与高精度会立即生效，WiFi 扫描结果随即返回。\n" +
                            "这是应用 API 发起 + 一次确认，不是让用户自己进设置里翻开关。"
                    )
                } else throw e
            }
        } catch (t: Throwable) {
            val noGms = t is NoClassDefFoundError || t is ClassNotFoundException ||
                (t.message ?: "").contains("Google Play", true) ||
                (t.message ?: "").contains("availability", true)
            if (noGms) {
                launch(
                    Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS),
                    "设备缺少 Google Play 服务，已降级为打开系统位置设置页"
                )
            } else {
                ExecResult(
                    false,
                    "定位分辨率请求失败：${t.javaClass.simpleName}: ${t.message}\n" +
                        "可降级执行「打开位置设置」，或用 WRITE_SECURE_SETTINGS 写 LOCATION_MODE / Shizuku。",
                    kind
                )
            }
        }
    }

    /** v24：给任意 Activity 跳转的 Intent 附加 action / data / 字符串 extras */
    private fun applyIntentArgs(i: Intent, a: Map<String, String>, withAction: Boolean) {
        if (withAction) {
            val act = a["action"].orEmpty().trim()
            if (act.isNotBlank()) i.action = act
        }
        val d = a["data"].orEmpty().trim()
        if (d.isNotBlank()) i.data = runCatching { Uri.parse(d) }.getOrNull()
        a["extras"].orEmpty().split(',').map { it.trim() }
            .filter { it.contains('=') }
            .forEach {
                val k = it.substringBefore('=').trim()
                val v = it.substringAfter('=').trim()
                if (k.matches(Regex("[A-Za-z0-9_.-]+"))) i.putExtra(k, v)
            }
    }

    private fun launch(intent: Intent, msg: String): ExecResult = try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ExecResult(true, "✓ $msg", kind)
    } catch (t: Throwable) {
        ExecResult(false, "无法打开该设置页：${t.message}\n（部分厂商 ROM 会隐藏这些入口，Android 13+ 对侧载应用还会限制跳通知使用权页）", kind)
    }

    /** 悬浮窗动作自己会写明 ✓/✗，别再无条件套一层「✓」把失败伪装成成功 */
    private fun rot(msg: String): ExecResult =
        if (msg.startsWith("✗")) ExecResult(false, msg, kind) else ExecResult(true, msg, kind)

    private fun ok(msg: String) = ExecResult(true, "✓ $msg", kind)
}
