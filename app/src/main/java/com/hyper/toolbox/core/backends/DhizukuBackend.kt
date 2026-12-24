package com.hyper.toolbox.core.backends

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import com.hyper.toolbox.HyperApplication
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.BackendHandler
import com.hyper.toolbox.core.Capability
import com.hyper.toolbox.core.DhizukuClient
import com.hyper.toolbox.core.ExecResult
import com.hyper.toolbox.core.OwnerInstaller
import com.hyper.toolbox.core.UserRestrictions

/**
 * Dhizuku 把 Device Owner / Profile Owner 的策略调用共享给第三方应用。
 * 解析顺序：
 *   A) 本应用自己被 adb / Dhizuku 转移设为 DO/PO → 直接用系统 DevicePolicyManager；
 *   B) 通过 Dhizuku-API 拿到授权后，用 binderWrapper 构造经 Dhizuku 转发的代理 DPM；
 *   C) 都没有就明确报「未激活」，绝不假装执行成功。
 *
 * 注意：老版本那样反射探测 com.iamr0s.dhizuku.* 是无效的——
 * 现版 Dhizuku 包名是 com.rosan.dhizuku，且必须走官方 API 的
 * init / requestPermission 才会被服务端登记。
 */
object DhizukuBackend : BackendHandler {

    override val kind: Backend = Backend.DHIZUKU
    private val ctx get() = HyperApplication.ctx

    private var cachedDpm: DevicePolicyManager? = null
    private var failedAt = 0L
    private var source: String = "未激活"
    private var selfOwner = false

    /** 授权状态变化后由 DhizukuClient.invalidate() 调用 */
    fun invalidate() {
        cachedDpm = null
        failedAt = 0L
        selfOwner = false
        source = "未激活（等待刷新）"
    }

    private fun resolveDpm(): DevicePolicyManager? {
        // 成功结果永久缓存：代理 DPM 是独立实例，不会被二次包装搞坏，
        // 也不会因为周期性重探测而让 UI 上的绿灯忽然灭掉。
        cachedDpm?.let { return it }
        // 失败结果节流，避免每次刷新都做一遍昂贵的 hiddenapi + binder 反射
        val now = System.currentTimeMillis()
        if (now - failedAt < 10_000) return null
        failedAt = now

        // 注意：这里只读系统单例，绝不修改它的 mService（v3 修复）
        val sys = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (runCatching { sys.isDeviceOwnerApp(ctx.packageName) }.getOrDefault(false)) {
            cachedDpm = sys; selfOwner = true; source = "本应用已是 Device Owner"; return sys
        }
        if (runCatching { sys.isProfileOwnerApp(ctx.packageName) }.getOrDefault(false)) {
            cachedDpm = sys; selfOwner = true; source = "本应用已是 Profile Owner"; return sys
        }

        val proxied = DhizukuClient.proxyDpm()
        if (proxied != null) {
            cachedDpm = proxied
            source = "Dhizuku binder 代理（owner=${DhizukuClient.ownerComponent()?.flattenToShortString()}）"
            return proxied
        }

        cachedDpm = null
        source = "未取得 DO/PO 身份：${DhizukuClient.statusCached()}" +
            if (DhizukuClient.lastError.isNotBlank()) "；${DhizukuClient.lastError}" else ""
        return null
    }

    fun describe(): String = source

    override fun available(): Boolean = resolveDpm() != null

    /**
     * 【v27】admin 组件必须是**系统里真实激活的那个 owner**，不是猜出来的类名。
     *
     * v26 在这里硬编码了 `com.rosan.dhizuku/...DhizukuDAReceiver` 作为兜底，
     * 还在 selfOwner 时无脑返回本应用的 receiver。结果用户解挂别的工具设置的
     * 应用时报 `SecurityException: Caller with uid 10410 is not com.hyper.toolbox.debug`
     * —— 服务端校验的是「admin 所属包 == 调用者 uid 所属包」，传错组件直接被拒。
     * OwnDroid / 雹之所以能正常操作，是因为它们用的是真实 active admin。
     *
     * 解析顺序：① 用户显式填的；② Dhizuku 报告的 owner；③ getActiveAdmins()
     * 里 isDeviceOwnerApp / isProfileOwnerApp 为真的那个；④ 只有一个激活 admin 就用它；
     * ⑤ 本应用确实是 DO/PO 才用自己的 receiver；⑥ 都拿不到就返回 null，明确报错。
     */
    private fun admin(args: Map<String, String>, dpm: DevicePolicyManager): ComponentName? {
        val raw = args["admin"].orEmpty().trim()
        if (raw.contains("/")) ComponentName.unflattenFromString(raw)?.let { return it }

        DhizukuClient.ownerComponent()?.let { return it }

        val actives = runCatching {
            @Suppress("DEPRECATION") dpm.getActiveAdmins().orEmpty()
        }.getOrDefault(emptyList())
        actives.firstOrNull { c ->
            runCatching {
                dpm.isDeviceOwnerApp(c.packageName) || dpm.isProfileOwnerApp(c.packageName)
            }.getOrDefault(false)
        }?.let { return it }
        if (actives.size == 1) return actives[0]

        if (runCatching {
                dpm.isDeviceOwnerApp(ctx.packageName) || dpm.isProfileOwnerApp(ctx.packageName)
            }.getOrDefault(false)) {
            return ComponentName(ctx.packageName, "com.hyper.toolbox.receivers.HyperDeviceAdminReceiver")
        }
        return actives.firstOrNull()
    }

    /** 本次调用实际用的 admin / uid / 委托范围，出错时一并打印，不再靠猜 */
    private fun diag(adm: ComponentName?, extra: String = ""): String = buildString {
        appendLine("--- 调用诊断 ---")
        appendLine("admin：${adm?.flattenToShortString() ?: "(未探测到)"}")
        appendLine("调用者 uid：${android.os.Process.myUid()}  本应用：${ctx.packageName}")
        appendLine("Dhizuku owner：${DhizukuClient.ownerComponent()?.flattenToShortString() ?: "未知"}")
        appendLine("DPM 实例自报包名：${DhizukuClient.proxyContextPackage()}  ← 必须等于 Dhizuku owner 包名")
        appendLine("身份来源：$source")
        appendLine("delegated scopes：${runCatching { DhizukuClient.delegatedScopesText() }.getOrElse { "读取失败：${it.message}" }}")
        append("提示：若报 `Caller with uid X is not <包名>`，说明 DPM 自报包名与 binder 转发后的 uid 不一致。")
        if (extra.isNotBlank()) appendLine().append(extra)
    }

    /**
     * setPackagesSuspended / setApplicationHidden 这几个接口，除了 DO/PO 本人，
     * 还可以由被授予 DELEGATION_PACKAGE_ACCESS 的 delegate 调用。
     * 走 Dhizuku 代理时本应用只是 delegate，没这个 scope 就会被系统拒。
     * v26 之前 grantDelegatedScopes() 只挂在激活页的一个按钮上，执行路径从没调过 —— 补上。
     */
    private fun ensureDelegation(): String {
        val cur = runCatching { DhizukuClient.delegatedScopesText() }.getOrDefault("")
        if (cur.contains("delegation-package-access")) {
            return "✓ 已具备 delegation-package-access，无需重复申请\n当前 scopes：$cur"
        }
        return runCatching { DhizukuClient.grantDelegatedScopes() }
            .getOrElse { "委托申请异常：${it.message}" }
    }

    /** 是不是「DPM 自报包名 与 binder 转发后的 uid 不一致」那类拒绝 */
    private fun isUidMismatch(t: Throwable): Boolean {
        val m = t.message.orEmpty()
        return m.contains("Caller with uid") ||
            (m.contains("is not ") && m.contains(ctx.packageName))
    }

    override suspend fun execute(cap: Capability, args: Map<String, String>): ExecResult {
        var dpm = resolveDpm()
            ?: return ExecResult(
                false,
                "未取得 DO/PO 身份：$source\n" +
                    "解决：① 到「激活引导」点「向 Dhizuku 申请授权」并在弹窗里同意；" +
                    "② 或把本应用设为 Device Owner（会抢走 Dhizuku 的 DO，其他依赖它的应用将失效）。",
                kind
            )
        val adm = admin(args, dpm)
            ?: return ExecResult(
                false,
                "探测不到系统里真实激活的 owner admin 组件。\n" +
                    "请在「DO 管理组件」里填 OwnDroid / 系统设置里显示的那个组件名（格式 包名/类名），" +
                    "或先到「激活引导」向 Dhizuku 申请授权。\n\n" +
                    diag(null, "v26 曾在这里硬编码猜测的 Dhizuku receiver 类名，已移除。"),
                kind
            )
        val pkg = args["pkg"].orEmpty()
        val v = args["value"].orEmpty()
        val on = args["on"] == "true"
        val a = cap.sdkAction?.removePrefix("dpm.") ?: "unknown"

        // 【v28】不再无条件申请委托：binder 代理路径伪装成 owner 直调，
        // 根本不走 delegate 校验，申请了也没用（v27 就是这么白忙一场）。
        // 只有下面捕获到 uid 不匹配、回退到「系统 DPM + delegate」路径时才申请。
        var delegationNote = ""
        var attempt = 0

        while (true) {
        try {
            val msg = when (a) {
                "lock" -> { dpm.lockNow(); "已立即锁屏" }
                "wipe" -> { dpm.wipeData(0); "已下发擦除数据指令" }
                "camera" -> { dpm.setCameraDisabled(adm, on); "相机禁用=$on" }
                "screen_capture" -> { dpm.setScreenCaptureDisabled(adm, on); "禁止截屏=$on" }
                "statusbar" -> { dpm.setStatusBarDisabled(adm, on); "状态栏禁用=$on" }
                "hide_app" -> {
                    val r = dpm.setApplicationHidden(adm, pkg, on)
                    val back = runCatching { dpm.isApplicationHidden(adm, pkg) }.getOrElse { "读取失败" }
                    "应用隐藏 setApplicationHidden 返回 $r；回读 isApplicationHidden=$back" +
                        if (back is Boolean && back == on) "" else "\n✗ 回读与目标不一致或读取失败，未生效"
                }
                "block_uninstall" -> { dpm.setUninstallBlocked(adm, pkg, on); "禁止卸载 $pkg = $on" }
                "suspend_app" -> {
                    val r = dpm.setPackagesSuspended(adm, arrayOf(pkg), on)
                    // 【v27】回读校验：setPackagesSuspended 返回 null/空也可能其实没改状态，
                    // 因为挂起按 suspendingPackage 归属，不同来源要由同一来源解除。
                    val back = runCatching { dpm.isPackageSuspended(adm, pkg) }.getOrElse { "读取失败：${it.message}" }
                    val okState = back is Boolean && back == on
                    buildString {
                        appendLine("setPackagesSuspended($pkg, $on) 未生效的包 = ${r?.joinToString().orEmpty()}")
                        append("回读 isPackageSuspended($pkg) = $back")
                        if (okState) append(" ✓ 状态正确")
                        else appendLine().append(
                            "✗ 回读与目标不一致。可能原因：这个挂起是另一个 admin / 另一个来源设置的，" +
                                "AOSP 的 suspendParamsMap 按 suspendingPackage 归属，必须用与设置者相同的 admin 才能解除。" +
                                "请核对 OwnDroid 里的「挂起」开关是用哪个 owner 打开的。"
                        )
                    }
                }
                // v50：act.do_status 的 sdk 是 dpm.hide_status，与 freeze_state 读同一组字段。
                // 原来 Dhizuku 只认 freeze_state，导致该能力在共享 DO 下判不可执行。
                "freeze_state", "hide_status" -> buildString {
                    appendLine("目标：$pkg")
                    appendLine("isApplicationHidden = " +
                        runCatching { dpm.isApplicationHidden(adm, pkg) }
                            .getOrElse { "✗ 读取失败：${it.message}" })
                    appendLine("isPackageSuspended = " +
                        runCatching { dpm.isPackageSuspended(adm, pkg) }
                            .getOrElse { "✗ 读取失败：${it.message}" })
                    append("isUninstallBlocked = " +
                        runCatching { dpm.isUninstallBlocked(adm, pkg) }
                            .getOrElse { "✗ 读取失败：${it.message}" })
                }
                "add_restriction" -> OwnerInstaller.setRestriction(dpm, adm, v, true)
                "clear_restriction" -> OwnerInstaller.setRestriction(dpm, adm, v, false)
                "restriction_query" -> OwnerInstaller.getUserRestrictions(dpm, adm)
                "restriction_add" -> OwnerInstaller.setRestriction(dpm, adm, v, true)
                "restriction_clear" -> OwnerInstaller.setRestriction(dpm, adm, v, false)
                "restriction_toggle" -> OwnerInstaller.setRestriction(dpm, adm, v, on)
                "restriction_batch" -> {
                    val keys = v.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotBlank() }
                    if (keys.isEmpty()) "✗ 没填任何限制键（逗号分隔）"
                    else buildString {
                        keys.forEach { k ->
                            val kk = UserRestrictions.normalize(k)
                            val r = runCatching { dpm.addUserRestriction(adm, kk) }
                            appendLine("${if (r.isSuccess) "✓" else "✗"} [$kk] ${UserRestrictions.labelOf(kk)} " +
                                (r.exceptionOrNull()?.message ?: ""))
                        }
                    }
                }
                "restriction_reset" -> {
                    val b = dpm.getUserRestrictions(adm)
                    val on = b.keySet().filter { b.getBoolean(it, false) }
                    on.forEach { runCatching { dpm.clearUserRestriction(adm, it) } }
                    "✓ 已清除全部 ${on.size} 条用户限制：${on.joinToString()}"
                }
                "set_user_control_disabled" -> try {
                    val list = pkg.split(',', ' ').map { it.trim() }.filter { it.isNotBlank() }
                    val r = dpm.setUserControlDisabledPackages(adm, list)
                    "setUserControlDisabledPackages($list) 返回 $r\n" +
                        "这些包用户无法在设置里强停 / 清数据 / 卸载 / 禁用（比全局限制更精细）。"
                } catch (t: Throwable) { "✗ ${t.javaClass.simpleName}: ${t.message}（需 Android 9+ 且 DO）" }
                "get_user_control_disabled" -> try {
                    "当前被禁用用户控制的包：${dpm.getUserControlDisabledPackages(adm)?.joinToString().orEmpty()}"
                } catch (t: Throwable) { "✗ ${t.javaClass.simpleName}: ${t.message}" }

                // ---- v45：撤销「禁止用户控制」，全部带回读，不装成功 ----
                "clear_user_control_disabled" -> try {
                    val before = runCatching {
                        dpm.getUserControlDisabledPackages(adm)?.toList().orEmpty()
                    }.getOrDefault(emptyList())
                    val r = dpm.setUserControlDisabledPackages(adm, emptyList())
                    val after = runCatching {
                        dpm.getUserControlDisabledPackages(adm)?.toList().orEmpty()
                    }.getOrDefault(emptyList())
                    buildString {
                        appendLine("清空前被禁控的包（${before.size}）：$before")
                        appendLine("setUserControlDisabledPackages([]) 返回 $r")
                        append("回读（${after.size}）：$after")
                        if (after.isNotEmpty())
                            appendLine("\n✗ 回读仍有残留，未生效（可能被别的 admin 重设）")
                        else append(" ✓ 已全部解除，用户可在设置里强停 / 清数据 / 卸载")
                    }
                } catch (t: Throwable) { "✗ ${t.javaClass.simpleName}: ${t.message}（需 Android 9+ 且 DO/PO）" }

                "enable_user_control" -> try {
                    val before: MutableList<String> = runCatching {
                        dpm.getUserControlDisabledPackages(adm)?.toMutableList()
                    }.getOrNull() ?: mutableListOf()
                    val had = before.removeAll { it == pkg }
                    val r = dpm.setUserControlDisabledPackages(adm, before)
                    val after = runCatching {
                        dpm.getUserControlDisabledPackages(adm)?.toList().orEmpty()
                    }.getOrDefault(emptyList())
                    buildString {
                        appendLine("目标包：$pkg；清空前原本在列表里 = $had")
                        appendLine("重设列表（${before.size}）：$before；返回 $r")
                        append("回读：$after")
                        if (after.contains(pkg))
                            appendLine("\n✗ 回读仍包含 $pkg，未生效")
                        else append(" ✓ $pkg 已恢复用户控制")
                    }
                } catch (t: Throwable) { "✗ ${t.javaClass.simpleName}: ${t.message}" }

                "unlock_self_user_control" -> try {
                    val me = ctx.packageName
                    val before = runCatching {
                        dpm.getUserControlDisabledPackages(adm)?.toList().orEmpty()
                    }.getOrDefault(emptyList())
                    val keep = before.filter { it != me }
                    val r = dpm.setUserControlDisabledPackages(adm, keep)
                    val after = runCatching {
                        dpm.getUserControlDisabledPackages(adm)?.toList().orEmpty()
                    }.getOrDefault(emptyList())
                    buildString {
                        appendLine("本应用：$me")
                        appendLine("清空前列表（${before.size}）：$before")
                        appendLine("本包原本被禁控 = ${before.contains(me)}；保留其它 ${keep.size} 个")
                        appendLine("setUserControlDisabledPackages(...) 返回 $r")
                        append("回读：$after")
                        if (after.contains(me))
                            appendLine("\n✗ 回读仍包含本应用，未生效")
                        else append(" ✓ 本应用已可正常强停 / 清数据 / 卸载")
                    }
                } catch (t: Throwable) { "✗ ${t.javaClass.simpleName}: ${t.message}" }

                // ---- Install with Options（DO / PO 会话安装 + 自动赋予权限）----
                "install_session" -> OwnerInstaller.install(dpm, adm, args)
                "install_grant_all" -> OwnerInstaller.grantAll(
                    dpm, adm, pkg, args["apk"].orEmpty(), args["grant_extra"].orEmpty()
                )
                "install_grant_state" -> OwnerInstaller.setGrantState(dpm, adm, args)
                "install_query_grant" -> try {
                    val state = dpm.getPermissionGrantState(adm, pkg, v)
                    "getPermissionGrantState($pkg, $v) = $state（0=默认 1=强制授予 2=强制拒绝）"
                } catch (t: Throwable) { "✗ ${t.javaClass.simpleName}: ${t.message}" }
                "install_set_default" -> OwnerInstaller.setDefaultInstaller(dpm, adm, pkg)
                "install_clear_default" -> OwnerInstaller.clearDefaultInstaller(dpm, adm, pkg)
                "install_existing" -> {
                    val r = runCatching { dpm.installExistingPackage(adm, pkg) }.getOrElse { t -> t.message }
                    "installExistingPackage($pkg) = $r（用于恢复被 disable-user 的系统包）"
                }
                "global_setting" -> { dpm.setGlobalSetting(adm, args["key"].orEmpty(), v); "已设置 Global 设置" }
                "secure_setting" -> { dpm.setSecureSetting(adm, args["key"].orEmpty(), v); "已设置 Secure 设置" }
                "locktask" -> { dpm.setLockTaskPackages(adm, arrayOf(pkg)); "已设置锁定任务包" }
                "always_vpn" -> { dpm.setAlwaysOnVpnPackage(adm, pkg, on); "已设置始终开启 VPN" }
                "network_logging" -> { dpm.setNetworkLoggingEnabled(adm, on); "网络日志=$on" }
                "account_disable" -> { dpm.setAccountManagementDisabled(adm, v, on); "账号类型 $v 禁用=$on" }
                "auto_time" -> {
                    @Suppress("DEPRECATION") dpm.setAutoTimeRequired(adm, on)
                    "自动时间强制=$on"
                }
                "pw_quality" -> { dpm.setPasswordQuality(adm, DevicePolicyManager.PASSWORD_QUALITY_COMPLEX); "已设密码质量" }
                "pw_length" -> { dpm.setPasswordMinimumLength(adm, args["n"]?.toIntOrNull() ?: 6); "已设最小密码长度" }
                "max_fail" -> { dpm.setMaximumFailedPasswordsForWipe(adm, args["n"]?.toIntOrNull() ?: 10); "已设失败擦除次数" }
                "lock_screen_info" -> { dpm.setDeviceOwnerLockScreenInfo(adm, args["text"].orEmpty()); "已设置锁屏机主信息" }
                "org_name" -> { dpm.setOrganizationName(adm, args["text"].orEmpty()); "已设置组织名称" }
                "permission_grant" -> {
                    dpm.setPermissionGrantState(adm, pkg, v, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
                    "已把 $v 授予 $pkg"
                }
                "app_restriction" -> {
                    val b = Bundle().apply { putString(args["key"].orEmpty(), v) }
                    dpm.setApplicationRestrictions(adm, pkg, b)
                    "已写入应用限制"
                }
                "permitted_ime" -> {
                    dpm.setPermittedInputMethods(adm, listOf(v))
                    "已限制输入法白名单"
                }
                "permitted_a11y" -> {
                    dpm.setPermittedAccessibilityServices(adm, listOf(v))
                    "已限制无障碍服务白名单"
                }
                "mute_volume" -> { dpm.setMasterVolumeMuted(adm, on); "主音量静音=$on" }
                "keyguard" -> {
                    dpm.setKeyguardDisabledFeatures(adm, DevicePolicyManager.KEYGUARD_DISABLE_FEATURES_ALL)
                    "已限制锁屏功能"
                }
                "bt_sharing" -> { dpm.setBluetoothContactSharingDisabled(adm, on); "蓝牙联系人共享禁用=$on" }
                "diag" -> buildString {
                    appendLine("=== Dhizuku 调用身份诊断（只读）===")
                    appendLine("DPM 实例自报包名：${DhizukuClient.proxyContextPackage()}")
                    appendLine("Dhizuku owner 包名：${DhizukuClient.ownerComponent()?.packageName ?: "未知"}")
                    appendLine("两者一致 = " +
                        (DhizukuClient.proxyContextPackage() ==
                            DhizukuClient.ownerComponent()?.packageName))
                    appendLine("getActiveAdmins：${
                        runCatching { @Suppress("DEPRECATION") dpm.getActiveAdmins()?.joinToString() }
                            .getOrElse { "读取失败：${it.message}" }
                    }")
                    appendLine()
                    append(diag(adm))
                }
                else -> return ExecResult(false, "未实现的 DO 策略：$a", kind)
            }
            // 【v28】状态查询里任何一项「读取失败」都算失败，
            // 不再像图65 那样两项失败还显示「✓ 由 DHIZUKU 执行」。
            val mismatch = msg.contains("✗ 回读与目标不一致") || msg.contains("✗ 读取失败")
            val body = "[$source] $msg\nadmin=${adm.flattenToShortString()}$delegationNote\n\n" +
                diag(adm)
            if (msg.startsWith("✗") || mismatch) return ExecResult(false, body, kind)
            return ExecResult(true, "✓ $body", kind)
        } catch (t: Throwable) {
            // 【v28】路径 A（ownerContext 代理 DPM）若仍报 uid 不匹配，
            // 自动切路径 B：本应用系统 DPM + delegated scope。
            // 这时 Binder uid 与自报包名都是本应用，DPMS 会走 delegate 校验。
            if (attempt == 0 && isUidMismatch(t)) {
                delegationNote = "\n【自动回退到 delegate 路径】\n" + ensureDelegation()
                dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                attempt++
                continue
            }
            return ExecResult(
                false,
                "DO 策略调用被拒绝：${t.javaClass.simpleName}: ${t.message}\n\n" +
                    diag(adm, "委托：$delegationNote") +
                    "\n\n" + t.stackTraceToString().take(2000),
                kind
            )
        }
        }
    }
}
