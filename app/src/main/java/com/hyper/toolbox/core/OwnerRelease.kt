package com.hyper.toolbox.core

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import com.hyper.toolbox.HyperApplication
import com.hyper.toolbox.receivers.HyperDeviceAdminReceiver

/**
 * 【v65】主动放弃设备所有者 / 设备管理员（自救出口）。
 *
 * 为什么必须有这个东西：
 *  - debug 构建的 applicationId 带 `.debug` 后缀且 debuggable，`adb shell dpm clear-device-owner`
 *    能直接把 DO 清掉；一旦出正式版（非 debuggable），命令行这条路在部分 ROM / Android 版本上
 *    会被拒（「Caller is not the device owner」/ 非 debug 包），而系统设置里**没有**任何
 *    「取消设备所有者」入口（只有普通设备管理员的取消激活）。结果就是除了 root 删
 *    /data/system/device_owner.xml 之外没有别的办法。
 *  - 本文件提供**应用内**的主动放弃：DPM 规定 `clearDeviceOwnerApp(pkg)` 只能由「该 pkg 自己」
 *    调用。本应用正是 DO 时，从本进程调用就是合法路径，不需要 root、不需要 adb、不需要 debug。
 *
 * 身份边界（别装成功）：
 *  - 本应用自己不是 DO/PO → clearDeviceOwnerApp / clearProfileOwner 必失败，直接如实报「无权」，
 *    并提示：若 DO 是 Dhizuku，请去 Dhizuku 里操作；不要假装已释放。
 *  - 普通设备管理员（active admin）可单独释放；DO/PO 释放后 admin 可能仍激活，`auto` 会再试一次
 *    removeActiveAdmin，并把每一步结果分别列出。
 *  - 只动**本应用自己**的身份，绝不尝试清别人的 owner（那既做不到也不该做）。
 */
object OwnerRelease {

    private val ctx get() = HyperApplication.ctx
    private val dpm: DevicePolicyManager
        get() = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val admin: ComponentName get() = ComponentName(ctx, HyperDeviceAdminReceiver::class.java)

    /** getDeviceOwner / getProfileOwner 是 @hide，反射读；读不到就返回 null，不猜 */
    private fun ownerPackageName(d: DevicePolicyManager): String? {
        for (name in listOf("getDeviceOwner", "getProfileOwner")) {
            val v = runCatching {
                val m = DevicePolicyManager::class.java.getDeclaredMethod(name)
                m.isAccessible = true
                val c = m.invoke(d) as? ComponentName
                c?.packageName
            }.getOrNull()
            if (!v.isNullOrBlank()) return v
        }
        return null
    }

    /** 只读身份快照，所有能力/UI 都先显示它，再谈释放 */
    data class State(
        val pkg: String,
        val isDeviceOwner: Boolean,
        val isProfileOwner: Boolean,
        val adminActive: Boolean,
        val activeAdmins: List<String>,
        val ownerPackage: String?,
    ) {
        val heldBySelf: Boolean get() = isDeviceOwner || isProfileOwner || adminActive
        val summary: String get() = when {
            isDeviceOwner -> "本应用是 Device Owner"
            isProfileOwner -> "本应用是 Profile Owner"
            adminActive -> "本应用只是普通设备管理员（不是 DO/PO）"
            else -> "本应用没有设备所有权，也没有激活的管理员"
        }
    }

    fun state(): State = runCatching {
        val d = dpm
        val me = ctx.packageName
        @Suppress("DEPRECATION")
        val admins = d.activeAdmins?.map { it.flattenToShortString() }.orEmpty()
        State(
            pkg = me,
            isDeviceOwner = runCatching { d.isDeviceOwnerApp(me) }.getOrDefault(false),
            isProfileOwner = runCatching { d.isProfileOwnerApp(me) }.getOrDefault(false),
            adminActive = runCatching { d.isAdminActive(admin) }.getOrDefault(false),
            activeAdmins = admins,
            ownerPackage = ownerPackageName(d),
        )
    }.getOrDefault(
        State(ctx.packageName, false, false, false, emptyList(), null)
    )

    /** 只读：当前身份 + 可用的放弃路径 + 为什么正式版需要应用内出口 */
    fun statusText(): String {
        val s = state()
        return buildString {
            appendLine("=== 本应用设备身份（只读） ===")
            appendLine("包名：${s.pkg}")
            appendLine("身份：${s.summary}")
            appendLine("isDeviceOwnerApp = ${s.isDeviceOwner}")
            appendLine("isProfileOwnerApp = ${s.isProfileOwner}")
            appendLine("isAdminActive    = ${s.adminActive}")
            appendLine("系统记录的 owner 包：${s.ownerPackage ?: "读不到（部分 ROM 不给读）"}")
            appendLine("激活的管理员（${s.activeAdmins.size}）：${s.activeAdmins.joinToString().ifBlank { "（无）" }}")
            appendLine()
            appendLine("=== 可用的放弃路径 ===")
            if (s.isDeviceOwner) appendLine("✓ Device Owner：可在本应用内 clearDeviceOwnerApp 主动放弃（无需 root / adb / debug）")
            if (s.isProfileOwner) appendLine("✓ Profile Owner：可在本应用内 clearProfileOwner 主动放弃")
            if (s.adminActive) appendLine("✓ 设备管理员：可 removeActiveAdmin，或去 设置 → 安全 → 设备管理员 手动取消")
            if (!s.heldBySelf) {
                appendLine("✗ 本应用不持有任何设备身份 → 没有可放弃的东西")
                if (!s.ownerPackage.isNullOrBlank()) {
                    appendLine("  当前 owner 是 ${s.ownerPackage}：请到那个应用里放弃（例如 Dhizuku → 撤销激活）。")
                    appendLine("  本工具不会、也无法清除别人应用的 owner。")
                }
            }
            appendLine()
            appendLine("=== 为什么正式版要留应用内出口 ===")
            appendLine("debug 包 debuggable，`adb shell dpm clear-device-owner ${s.pkg}` 通常能直接清；")
            appendLine("正式版去掉 debug 后这条命令在部分 ROM 上会被拒，而系统设置里没有 DO 的取消入口，")
            appendLine("只剩 root 删 /data/system/device_owner.xml。所以本应用必须自己能主动放弃。")
            appendLine()
            appendLine("⚠ 放弃后：由 DO/PO 下发的策略（密码质量、应用隐藏、用户限制、默认安装器等）")
            appendLine("会随所有权一起被系统清除或失效；本工具箱的 DO 类能力随即不可用，需要重新设置 DO。")
            appendLine("命令备选（仅在你确实还有 shell/adb 时用）：")
            appendLine("  adb shell dpm clear-device-owner ${s.pkg}")
        }
    }

    /**
     * 主动放弃。mode: auto / device_owner / profile_owner / admin
     * auto = 依次释放本应用持有的 DO → PO → 普通管理员，每一步都回读。
     */
    fun release(mode: String = "auto"): String {
        val m = mode.lowercase().trim().ifBlank { "auto" }
        val before = state()
        val lines = mutableListOf<String>()
        lines += "=== 主动放弃设备身份（mode=$m） ==="
        lines += "操作前：包名=${before.pkg}；${before.summary}"

        var anyAttempt = false
        var allVerified = true
        var anyFailed = false

        fun verify(label: String, check: () -> Boolean): Boolean {
            val ok = runCatching { check() }.getOrDefault(false)
            lines += "回读 $label = $ok ${if (ok) "✓ 已释放" else "✗ 仍在"}"
            if (!ok) allVerified = false
            return ok
        }

        // 1) Device Owner —— 必须由该 pkg 自己调用，本应用正是 DO 时合法
        if (m == "auto" || m == "device_owner" || m == "clear_do") {
            if (before.isDeviceOwner) {
                anyAttempt = true
                val r = runCatching { dpm.clearDeviceOwnerApp(before.pkg) }
                lines += if (r.isSuccess) {
                    "clearDeviceOwnerApp(${before.pkg}) 已调用"
                } else {
                    anyFailed = true; allVerified = false
                    "✗ clearDeviceOwnerApp 抛错：${r.exceptionOrNull()?.javaClass?.simpleName}: ${r.exceptionOrNull()?.message}"
                }
                verify("isDeviceOwnerApp") { !dpm.isDeviceOwnerApp(before.pkg) }
            } else {
                lines += "跳过 DO：本应用不是 Device Owner${if (m != "auto") "（指定了该模式但身份不匹配）" else ""}"
                if (m != "auto") allVerified = false
            }
        }

        // 2) Profile Owner
        if (m == "auto" || m == "profile_owner" || m == "clear_po") {
            if (before.isProfileOwner) {
                anyAttempt = true
                val r = runCatching { dpm.clearProfileOwner(admin) }
                lines += if (r.isSuccess) {
                    "clearProfileOwner(${admin.flattenToShortString()}) 已调用"
                } else {
                    anyFailed = true; allVerified = false
                    "✗ clearProfileOwner 抛错：${r.exceptionOrNull()?.javaClass?.simpleName}: ${r.exceptionOrNull()?.message}"
                }
                verify("isProfileOwnerApp") { !dpm.isProfileOwnerApp(before.pkg) }
            } else {
                lines += "跳过 PO：本应用不是 Profile Owner${if (m != "auto") "（指定了该模式但身份不匹配）" else ""}"
                if (m != "auto") allVerified = false
            }
        }

        // 3) 普通设备管理员 —— DO/PO 清掉后可能仍激活，auto 下再收一次尾
        if (m == "auto" || m == "admin" || m == "remove_admin") {
            val stillActive = runCatching { dpm.isAdminActive(admin) }.getOrDefault(false)
            if (stillActive) {
                anyAttempt = true
                val r = runCatching { dpm.removeActiveAdmin(admin) }
                lines += if (r.isSuccess) {
                    "removeActiveAdmin(${admin.flattenToShortString()}) 已调用"
                } else {
                    anyFailed = true; allVerified = false
                    "✗ removeActiveAdmin 抛错：${r.exceptionOrNull()?.javaClass?.simpleName}: ${r.exceptionOrNull()?.message}"
                }
                verify("isAdminActive") { !dpm.isAdminActive(admin) }
            } else {
                lines += "跳过管理员：本应用的 admin 组件未激活"
            }
        }

        val after = state()
        lines += ""
        lines += "操作后：${after.summary}"
        lines += "操作后仍激活的管理员（${after.activeAdmins.size}）：${after.activeAdmins.joinToString().ifBlank { "（无）" }}"

        val verdict = when {
            !anyAttempt -> if (before.heldBySelf) "RELEASE=NO_PATH（身份在但 mode 没覆盖）" else "RELEASE=NOT_OWNER（本应用无可放弃身份）"
            allVerified && !anyFailed -> "RELEASE=VERIFIED（本应用已完全放弃）"
            else -> "RELEASE=PARTIAL_OR_FAILED（见上方逐项回读，不视为已放弃）"
        }
        lines += verdict
        if (!before.heldBySelf) {
            lines += ""
            lines += "提示：若 owner 是 Dhizuku，请到 Dhizuku 里撤销激活；本工具不会动别人的 owner。"
        }
        if (verdict.startsWith("RELEASE=VERIFIED")) {
            lines += "建议：回到「激活引导」页刷新状态，确认身份灯变化；DO 类能力需要先重新设置 DO 才能用。"
        }
        return lines.joinToString("\n")
    }

    /** UI 用：一句话状态灯文案 */
    fun shortLabel(): String {
        val s = state()
        return when {
            s.isDeviceOwner -> "当前：本应用是 Device Owner（可用下方按钮主动放弃）"
            s.isProfileOwner -> "当前：本应用是 Profile Owner（可用下方按钮主动放弃）"
            s.adminActive -> "当前：仅设备管理员激活（非 DO/PO，设置里也能取消）"
            else -> "当前：本应用不持有设备所有权（无需放弃）"
        }
    }
}
