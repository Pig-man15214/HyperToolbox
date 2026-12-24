package com.hyper.toolbox.core.backends

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import com.hyper.toolbox.HyperApplication
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.BackendHandler
import com.hyper.toolbox.core.Capability
import com.hyper.toolbox.core.ExecResult

/**
 * 【v26】「设备所有者」后端 —— 本应用**自己**是 DO / PO 时，直接用系统 DPM。
 *
 * 与 DhizukuBackend 的区别：那个会先试 isDeviceOwnerApp / isProfileOwnerApp，
 * 失败才去拿 Dhizuku 的 binder 代理；所以一个绿灯里混了两种身份，
 * 用户没法指定「这次就要本应用自己的 DO」。这里只认本地 owner，
 * 没设过就明确报未激活，绝不退化成 Dhizuku 代理。
 *
 * 目前接管「隐藏 / 暂停 / 禁止卸载」这几条应用动作（也就是玩机工具
 * 「设备所有者 - 隐藏 / 暂停」那两行）；其余 DPM 策略仍走 Dhizuku 后端，
 * 并在报错里明说，不装全能。
 */
object SelfOwnerBackend : BackendHandler {

    override val kind: Backend = Backend.DO
    private val ctx get() = HyperApplication.ctx

    private fun sysDpm(): DevicePolicyManager =
        ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    private fun ownerKind(): String? = runCatching {
        val d = sysDpm()
        when {
            d.isDeviceOwnerApp(ctx.packageName) -> "Device Owner"
            d.isProfileOwnerApp(ctx.packageName) -> "Profile Owner"
            else -> null
        }
    }.getOrNull()

    override fun available(): Boolean = ownerKind() != null

    fun describe(): String = ownerKind()?.let { "本应用已是 $it（本地 DPM 直调）" }
        ?: "未激活：本应用不是 Device Owner / Profile Owner（用 adb shell dpm set-device-owner 设置，或改用 Dhizuku 后端）"

    /** 【v27】优先用系统里真实激活的 owner admin，别硬写本应用的 receiver 类名 */
    private fun admin(args: Map<String, String>, dpm: DevicePolicyManager): ComponentName {
        val raw = args["admin"].orEmpty().trim()
        if (raw.contains("/")) ComponentName.unflattenFromString(raw)?.let { return it }
        val actives = runCatching {
            @Suppress("DEPRECATION") dpm.getActiveAdmins().orEmpty()
        }.getOrDefault(emptyList())
        actives.firstOrNull { c ->
            runCatching {
                dpm.isDeviceOwnerApp(c.packageName) || dpm.isProfileOwnerApp(c.packageName)
            }.getOrDefault(false)
        }?.let { return it }
        if (actives.size == 1) return actives[0]
        return ComponentName(ctx.packageName, "com.hyper.toolbox.receivers.HyperDeviceAdminReceiver")
    }

    override suspend fun execute(cap: Capability, args: Map<String, String>): ExecResult {
        val who = ownerKind()
            ?: return ExecResult(false, "设备所有者后端未激活：${describe()}", kind)
        val dpm = sysDpm()
        val adm = admin(args, dpm)
        val pkg = args["pkg"].orEmpty()
        val on = args["on"] == "true"
        val a = cap.sdkAction?.removePrefix("dpm.") ?: "unknown"

        return try {
            val msg = when (a) {
                "hide_app" -> {
                    val r = dpm.setApplicationHidden(adm, pkg, on)
                    val back = runCatching { dpm.isApplicationHidden(adm, pkg) }.getOrElse { "读取失败" }
                    "隐藏 $pkg = $r；回读 isApplicationHidden=$back" +
                        if (back is Boolean && back != on) "\n✗ 回读与目标不一致，未生效" else ""
                }
                "suspend_app" -> {
                    val r = dpm.setPackagesSuspended(adm, arrayOf(pkg), on)
                    val back = runCatching { dpm.isPackageSuspended(adm, pkg) }.getOrElse { "读取失败：${it.message}" }
                    buildString {
                        appendLine("暂停 $pkg = on:$on  未被暂停的包=${r?.joinToString().orEmpty()}")
                        append("回读 isPackageSuspended($pkg) = $back")
                        if (back is Boolean && back == on) append(" ✓ 状态正确")
                        else appendLine().append(
                            "✗ 回读与目标不一致。挂起按 suspendingPackage 归属，" +
                                "若这个应用是别的工具/别的 admin 挂起的，需要用与设置者相同的 owner 才能解除。"
                        )
                    }
                }
                "block_uninstall" -> {
                    dpm.setUninstallBlocked(adm, pkg, on)
                    "禁止卸载 $pkg = $on"
                }
                "hide_status", "freeze_state" -> buildString {
                    appendLine("身份：$who")
                    appendLine("admin：${adm.flattenToShortString()}")
                    // isPackageSuspended 声明会抛 NameNotFoundException，逐项兜住
                    appendLine("isApplicationHidden($pkg) = " +
                        runCatching { dpm.isApplicationHidden(adm, pkg) }
                            .getOrElse { "✗ 读取失败：${it.message}" })
                    appendLine("isPackageSuspended($pkg) = " +
                        runCatching { dpm.isPackageSuspended(adm, pkg) }
                            .getOrElse { "✗ 读取失败：${it.message}" })
                    append("isUninstallBlocked($pkg) = " +
                        runCatching { dpm.isUninstallBlocked(adm, pkg) }
                            .getOrElse { "✗ 读取失败：${it.message}" })
                }
                // ---- v45：撤销「禁止用户控制」，本应用即 DO/PO 时也必须能自救 ----
                "clear_user_control_disabled", "enable_user_control", "unlock_self_user_control" -> {
                    val me = com.hyper.toolbox.HyperApplication.ctx.packageName
                    val target = when (a) {
                        "unlock_self_user_control" -> me
                        "enable_user_control" -> pkg
                        else -> ""
                    }
                    val before = runCatching {
                        dpm.getUserControlDisabledPackages(adm)?.toList().orEmpty()
                    }.getOrDefault(emptyList())
                    val keep = if (a == "clear_user_control_disabled") emptyList()
                    else before.filter { it != target }
                    val r = dpm.setUserControlDisabledPackages(adm, keep)
                    val after = runCatching {
                        dpm.getUserControlDisabledPackages(adm)?.toList().orEmpty()
                    }.getOrDefault(emptyList())
                    val bad = if (a == "clear_user_control_disabled") after.isNotEmpty()
                    else after.contains(target)
                    buildString {
                        appendLine("身份：$who；动作：$a；目标包：${target.ifBlank { "（清空全部）" }}")
                        appendLine("清空前（${before.size}）：$before")
                        appendLine("重设列表（${keep.size}）：$keep；返回 $r")
                        append("回读（${after.size}）：$after")
                        if (bad) appendLine("\n✗ 回读仍有残留，未生效")
                        else append(" ✓ 已恢复用户控制")
                    }
                }
                else -> return ExecResult(
                    false,
                    "「设备所有者」后端目前接管应用隐藏 / 暂停 / 禁止卸载 / 状态查询 / 用户控制恢复。\n" +
                        "动作 $a 请在执行弹窗里把方式改成「Dhizuku（共享 DO）」或「跟随全局策略」。",
                    kind
                )
            }
            val mismatch = msg.contains("✗ 回读与目标不一致") || msg.contains("✗ 读取失败")
            val body = "由设备所有者（$who，本地 DPM 直调）执行\n" +
                "admin=${adm.flattenToShortString()}\n\n$msg"
            if (msg.startsWith("✗") || mismatch) ExecResult(false, body, kind)
            else ExecResult(true, "✓ $body", kind)
        } catch (t: Throwable) {
            ExecResult(
                false,
                "设备所有者执行失败：${t.javaClass.simpleName}: ${t.message}\n" +
                    "admin=${adm.flattenToShortString()}\n" +
                    t.stackTraceToString().take(1500),
                kind
            )
        }
    }
}
