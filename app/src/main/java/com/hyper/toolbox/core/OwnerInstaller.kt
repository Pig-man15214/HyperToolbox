package com.hyper.toolbox.core

import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.hyper.toolbox.HyperApplication
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 「Install with Options」——把所有能拿到的安装标志位、自动授权、
 * 默认安装器、会话管理都做成 DO 侧能力。
 *
 * 身份边界（很重要，别装成功）：
 *  - 本应用**自己**是 Device Owner / affiliated Profile Owner 时，
 *    PackageInstaller.Session.commit() 按官方文档无需用户确认，真静默。
 *  - 走 Dhizuku 共享时，我们只是把 **DPM 调用**代理给了 DO；
 *    PackageInstaller 的调用者 UID 仍是本应用，commit() 照样可能弹确认。
 *    InstallerX Revived 的 Dhizuku 实现也只用它做 setDefaultInstaller，
 *    没在共享模式下做 session 静默安装。这种情况下请改用 Shizuku 的
 *    `pm install`（UID 2000 shell 天然静默，且 flags 最全）。
 *  - 结论如实写进执行结果，绝不把「可能弹窗」说成「已静默」。
 */
object OwnerInstaller {

    private val ctx get() = HyperApplication.ctx
    private const val RESULT_ACTION = "com.hyper.toolbox.INSTALL_RESULT"

    // ---------------- Install with Options ----------------

    data class Flag(val name: String, val label: String, val defaultOn: Boolean)

    /** 常量名 → 中文说明；真正的值运行时从 PackageManager 反射取，不硬编码数值 */
    val FLAGS: List<Flag> = listOf(
        Flag("INSTALL_REPLACE_EXISTING", "覆盖安装（保留数据）", true),
        Flag("INSTALL_GRANT_RUNTIME_PERMISSIONS", "自动授予所有请求的运行时权限", true),
        Flag("INSTALL_ALLOW_TEST", "允许 testOnly 包", true),
        Flag("INSTALL_FROM_ADB", "标记为来自 ADB 的安装请求", false),
        Flag("INSTALL_DISABLE_VERIFICATION", "禁用安装时包验证", false),
        Flag("INSTALL_ALLOW_DOWNGRADE", "允许降级", false),
        Flag("INSTALL_REQUEST_DOWNGRADE", "请求降级（Android 15 更常用）", false),
        Flag("INSTALL_BYPASS_LOW_TARGET_SDK_BLOCK", "绕过低 targetSdk 拦截", false),
        Flag("INSTALL_REQUEST_UPDATE_OWNERSHIP", "请求后续更新所有权", false),
        Flag("INSTALL_ALL_USERS", "为所有用户安装", false),
        Flag("INSTALL_DONT_KILL_APP", "更新时不杀进程", false),
        Flag("INSTALL_INTERNAL", "强制内置存储", false),
        Flag("INSTALL_EXTERNAL", "强制外置存储（旧版）", false),
        Flag("INSTALL_INSTANT_APP", "作为免安装应用", false),
        Flag("INSTALL_FULL_APP", "作为完整应用", false),
        Flag("INSTALL_ALLOCATE_AGGRESSIVE", "优先保障存储分配", false),
        Flag("INSTALL_VIRTUAL_PRELOAD", "虚拟预装", false),
        Flag("INSTALL_APEX", "APEX 包", false),
        Flag("INSTALL_ENABLE_ROLLBACK", "启用回滚", false),
        Flag("INSTALL_STAGED", "分阶段（重启生效）", false),
        Flag("INSTALL_DRY_RUN", "仅校验不安装", false),
        Flag("INSTALL_DISABLE_ALLOWED_APEX_UPDATE_CHECK", "跳过 APEX 更新检查", false),
        Flag("INSTALL_FORCE_PERMISSION_PROMPT", "强制弹权限确认", false)
    )

    /** 预设组合：名字 → 常量名列表 */
    val PRESETS: Map<String, List<String>> = linkedMapOf(
        "standard" to listOf("INSTALL_REPLACE_EXISTING", "INSTALL_GRANT_RUNTIME_PERMISSIONS", "INSTALL_ALLOW_TEST"),
        "full" to FLAGS.filter {
            it.name !in setOf("INSTALL_APEX", "INSTALL_STAGED", "INSTALL_DRY_RUN",
                "INSTALL_DISABLE_ALLOWED_APEX_UPDATE_CHECK", "INSTALL_VIRTUAL_PRELOAD")
        }.map { it.name },
        "adb" to listOf("INSTALL_FROM_ADB", "INSTALL_REPLACE_EXISTING", "INSTALL_ALLOW_DOWNGRADE",
            "INSTALL_REQUEST_DOWNGRADE", "INSTALL_GRANT_RUNTIME_PERMISSIONS", "INSTALL_ALLOW_TEST",
            "INSTALL_DISABLE_VERIFICATION", "INSTALL_BYPASS_LOW_TARGET_SDK_BLOCK"),
        "dev" to listOf("INSTALL_REPLACE_EXISTING", "INSTALL_ALLOW_TEST",
            "INSTALL_BYPASS_LOW_TARGET_SDK_BLOCK", "INSTALL_REQUEST_UPDATE_OWNERSHIP",
            "INSTALL_DONT_KILL_APP", "INSTALL_GRANT_RUNTIME_PERMISSIONS"),
        "none" to emptyList()
    )

    val presetKeys: List<String> = PRESETS.keys.toList()
    val presetLabels: List<String> = listOf(
        "标准安装（覆盖 + 自动授权 + 允许测试包）",
        "全量 flags（含 ADB 来源 / 禁验证 / 降级 / 绕低 SDK）",
        "ADB 来源（模仿 adb install，跳过验证）",
        "开发调试（测试包 + 绕低 SDK + 更新所有权）",
        "不加任何 flag（系统默认）"
    )

    /** 反射读设备上真实的 INSTALL_* 常量值，取不到的如实列出 */
    private fun resolveFlagValues(names: List<String>): Pair<Int, List<String>> {
        var bits = 0
        val missing = mutableListOf<String>()
        runCatching {
            HiddenApiBypass.setHiddenApiExemptions(
                "Landroid/content/pm/PackageManager;",
                "Landroid/content/pm/PackageInstaller;",
                "Landroid/content/pm/PackageInstaller\$SessionParams;"
            )
        }
        names.filter { it.isNotBlank() }.forEach { n ->
            val v = runCatching {
                val f = PackageManager::class.java.getDeclaredField(n.trim())
                f.isAccessible = true
                f.getInt(null)
            }.getOrNull()
            if (v == null) missing.add(n.trim()) else bits = bits or v
        }
        return bits to missing
    }

    fun probeFlags(): String = buildString {
        appendLine("本设备 PackageManager 中可解析的安装标志位：")
        val (bits, missing) = resolveFlagValues(FLAGS.map { it.name })
        FLAGS.forEach { f ->
            val v = runCatching {
                val field = PackageManager::class.java.getDeclaredField(f.name)
                field.isAccessible = true
                field.getInt(null)
            }.getOrNull()
            appendLine("  ${if (v != null) "0x%08x".format(v) else "  缺失  "}  ${f.name.padEnd(48)} ${f.label}")
        }
        appendLine()
        appendLine("全量组合值 = 0x%08x".format(bits))
        if (missing.isNotEmpty()) appendLine("本机取不到（已跳过）：${missing.joinToString()}")
        appendLine()
        appendLine("提示：这些是「请求」，系统可能按调用者身份、ROM 策略、Android 版本忽略其中一部分。")
    }

    private fun flagsFromArgs(args: Map<String, String>): Pair<Int, List<String>> {
        val custom = args["flags_custom"].orEmpty().trim()
        val names = if (custom.isNotBlank()) {
            custom.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotBlank() }
                .map { if (it.startsWith("INSTALL_")) it else "INSTALL_$it" }
        } else {
            PRESETS[args["preset"].orEmpty().ifBlank { "standard" }] ?: PRESETS.getValue("standard")
        }
        return resolveFlagValues(names)
    }

    /** 把 file path / content:// 统一变成一个可读流；解析 APK 权限时还会落一份到 cache */
    private fun openApk(src: String): Pair<InputStream, Long> {
        val s = src.trim()
        if (s.startsWith("content://", true)) {
            val stream = ctx.contentResolver.openInputStream(Uri.parse(s))
                ?: throw IllegalArgumentException("打不开 content URI：$s（权限可能已过期，请重新选一次文件）")
            return stream to -1L
        }
        val f = File(s)
        if (!f.exists() || !f.canRead()) throw IllegalArgumentException("读不到 APK 文件：$s")
        return f.inputStream() to f.length()
    }

    private fun materialize(src: String): File {
        val s = src.trim()
        if (!s.startsWith("content://", true)) return File(s)
        val out = File(ctx.cacheDir, "owner_install_pick.apk")
        ctx.contentResolver.openInputStream(Uri.parse(s))?.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            ?: throw IllegalArgumentException("打不开 content URI：$s")
        return out
    }

    /**
     * DO / PO 会话安装。返回完整状态文字。
     * @param dpm 经 Dhizuku 代理或本应用自身的 DPM（用于自动授权）
     */
    fun install(dpm: DevicePolicyManager?, adm: ComponentName?, args: Map<String, String>): String {
        val src = args["apk"].orEmpty()
        if (src.isBlank()) return "✗ 请先填 APK 路径或点「选择 APK 文件」拿 content:// URI"

        val sysDpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val selfIsOwner = runCatching {
            sysDpm.isDeviceOwnerApp(ctx.packageName) || sysDpm.isProfileOwnerApp(ctx.packageName)
        }.getOrDefault(false)

        val (bits, missing) = flagsFromArgs(args)
        val pi = ctx.packageManager.packageInstaller
        var sessionId = -1
        val latch = CountDownLatch(1)
        // latch.countDown() 之前的写对 await() 之后的读可见，不需要 @Volatile
        var status = Int.MIN_VALUE
        var statusMsg = ""
        var installedPkg = ""
        var sessionPackage = ""

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
                statusMsg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                installedPkg = i.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME).orEmpty()
                sessionPackage = i.getStringExtra(PackageInstaller.EXTRA_OTHER_PACKAGE_NAME).orEmpty()
                latch.countDown()
            }
        }
        val filter = IntentFilter(RESULT_ACTION)
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(receiver, filter, null, null, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            ctx.registerReceiver(receiver, filter)
        }

        return try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            // installFlags 是 @hide 字段，反射写入；不同版本可能被系统重算，故结果里如实列出
            val appliedFlags = runCatching {
                HiddenApiBypass.setHiddenApiExemptions("Landroid/content/pm/PackageInstaller\$SessionParams;")
                val f = PackageInstaller.SessionParams::class.java.getDeclaredField("installFlags")
                f.isAccessible = true
                val base = f.getInt(params)
                f.setInt(params, base or bits)
                "已写入 installFlags=0x%08x".format(base or bits)
            }.getOrElse { "✗ 反射写 installFlags 失败：${it.message}（将只用系统默认 flags）" }

            // 可选：请求更新所有权（API 34+ 公开，低版本反射）
            runCatching {
                PackageInstaller.SessionParams::class.java
                    .getDeclaredMethod("setRequestUpdateOwnership", Boolean::class.javaPrimitiveType)
                    .invoke(params, args["preset"] == "dev")
            }

            sessionId = pi.createSession(params)
            val session = pi.openSession(sessionId)
            val (input, size) = openApk(src)
            var out: OutputStream? = null
            try {
                out = session.openWrite("base.apk", 0, size)
                input.use { i -> out!!.use { o -> i.copyTo(o) } }
                session.fsync(out!!)
            } finally {
                runCatching { out?.close() }
                runCatching { input.close() }
            }

            val flagsPi = if (Build.VERSION.SDK_INT >= 31) {
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val intent = Intent(RESULT_ACTION).setPackage(ctx.packageName)
            val pending = PendingIntent.getBroadcast(ctx, sessionId, intent, flagsPi)
            session.commit(pending.intentSender)
            runCatching { session.close() }

            val done = latch.await(120, TimeUnit.SECONDS)
            val ok = done && status == PackageInstaller.STATUS_SUCCESS

            val sb = StringBuilder()
            sb.appendLine(if (ok) "✓ 安装成功：$installedPkg" else "✗ 安装未成功（status=$status）")
            if (statusMsg.isNotBlank()) sb.appendLine("系统消息：$statusMsg")
            if (!done) sb.appendLine("（120 秒内没收到回调：多半是系统在等你点「安装」确认，或会话被挂起）")
            sb.appendLine()
            sb.appendLine("=== 身份 ===")
            sb.appendLine(if (selfIsOwner) "本应用自身即 DO/PO → commit 按官方文档无需用户确认"
                else "⚠ 本应用不是 DO/PO（当前是 Dhizuku 共享）→ Dhizuku 只代理 DPM，不改变 PackageInstaller 的调用者 UID；commit 仍可能弹确认。要真静默请用「DO 安装：shell 版（pm install）」或把本应用设为 DO。")
            sb.appendLine()
            sb.appendLine("=== Install with Options ===")
            sb.appendLine("预设=${args["preset"].orEmpty().ifBlank { "standard" }} 自定义=${args["flags_custom"].orEmpty().ifBlank { "(无)" }}")
            sb.appendLine(appliedFlags)
            if (missing.isNotEmpty()) sb.appendLine("本机取不到的 flag：${missing.joinToString()}")
            sb.appendLine("sessionId=$sessionId  来源=$src")

            // 自动授权：先靠 INSTALL_GRANT_RUNTIME_PERMISSIONS，再用 DO 策略补一遍，
            // 后者是「用户无法在设置里撤销」的强制授权。
            if (ok && args["grant"] != "false" && dpm != null && adm != null && installedPkg.isNotBlank()) {
                sb.appendLine()
                sb.appendLine("=== DO 自动赋予权限 ===")
                sb.appendLine(grantAll(dpm, adm, installedPkg, src, args["grant_extra"].orEmpty()))
            }
            sb.toString()
        } catch (t: Throwable) {
            "✗ 会话安装失败：${t.javaClass.simpleName}: ${t.message}\n" +
                t.stackTraceToString().take(1500) +
                "\n\nsessionId=$sessionId（可用「放弃安装会话」清理）"
        } finally {
            runCatching { ctx.unregisterReceiver(receiver) }
        }
    }

    /** 枚举 APK / 已安装包的 requestedPermissions，逐条 setPermissionGrantState */
    fun grantAll(
        dpm: DevicePolicyManager, adm: ComponentName,
        pkg: String, apkSrc: String = "", extra: String = ""
    ): String {
        val perms = mutableSetOf<String>()
        runCatching {
            val f = materialize(apkSrc)
            if (f.exists()) {
                @Suppress("DEPRECATION")
                val info = ctx.packageManager.getPackageArchiveInfo(f.absolutePath, PackageManager.GET_PERMISSIONS)
                info?.requestedPermissions?.let { perms.addAll(it) }
            }
        }
        if (perms.isEmpty()) runCatching {
            @Suppress("DEPRECATION")
            val info = ctx.packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            info?.requestedPermissions?.let { perms.addAll(it) }
        }
        extra.split(',', ' ', '\n').map { it.trim() }.filter { it.startsWith("android.permission.") }
            .let { perms.addAll(it) }
        if (perms.isEmpty()) return "没解析到任何权限（APK 可能读不到或没声明），可用 grant_extra 手动补。"

        val okList = mutableListOf<String>()
        val failList = mutableListOf<String>()
        perms.sorted().forEach { p ->
            val r = runCatching {
                dpm.setPermissionGrantState(adm, pkg, p, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
            }.getOrElse { t ->
                failList.add("$p → ${t.javaClass.simpleName}: ${t.message}")
                return@forEach
            }
            if (r) okList.add(p) else failList.add("$p → 系统拒绝（多为非运行时权限 / 传感器权限受限 / 版本限制）")
        }
        return buildString {
            appendLine("✓ 强制授予 ${okList.size} 项（用户在设置里无法撤销）")
            if (okList.isNotEmpty()) appendLine("  ${okList.joinToString()}")
            if (failList.isNotEmpty()) {
                appendLine("✗ 未生效 ${failList.size} 项（如实列出，不装成功）")
                failList.take(12).forEach { appendLine("  $it") }
                if (failList.size > 12) appendLine("  …还有 ${failList.size - 12} 项")
            }
            append("注意：特殊权限（无障碍 / 通知使用权 / 悬浮窗 / 所有文件访问）不属于运行时权限，DO 也授不了，仍需用户手动开。")
        }
    }

    fun setGrantState(dpm: DevicePolicyManager, adm: ComponentName, args: Map<String, String>): String {
        val pkg = args["pkg"].orEmpty()
        val perm = args["perm"].orEmpty()
        val state = when (args["grant_state"].orEmpty()) {
            "deny" -> DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED
            "default" -> DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT
            else -> DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
        }
        if (pkg.isBlank() || perm.isBlank()) return "✗ 需要包名和权限名"
        return try {
            val r = dpm.setPermissionGrantState(adm, pkg, perm, state)
            val now = runCatching { dpm.getPermissionGrantState(adm, pkg, perm) }.getOrDefault(-1)
            "setPermissionGrantState($state) = $r；当前状态 = $now（0=默认 1=授予 2=拒绝）"
        } catch (t: Throwable) {
            "✗ ${t.javaClass.simpleName}: ${t.message}\n" +
                "提示：Android 12+ 的 Profile Owner 无法强授定位/相机/麦克风/身体传感器等；DO 才可以。"
        }
    }

    // ---------------- 会话管理 ----------------

    fun listSessions(): String = try {
        val pi = ctx.packageManager.packageInstaller
        val mine = pi.mySessions
        if (mine.isEmpty()) "当前没有属于本应用的安装会话"
        else buildString {
            appendLine("本应用的安装会话（${mine.size}）：")
            mine.forEach { s ->
                appendLine("  id=${s.sessionId}  pkg=${s.appPackageName ?: "-"}  " +
                    "size=${s.size}  staged=${s.isStaged}  active=${s.isActive}  " +
                    "installer=${s.installerPackageName ?: "-"}")
            }
        }
    } catch (t: Throwable) {
        "✗ 读会话失败：${t.message}"
    }

    fun abandonSession(id: String): String = try {
        val n = id.toInt()
        ctx.packageManager.packageInstaller.abandonSession(n)
        "✓ 已放弃会话 $n"
    } catch (t: Throwable) {
        "✗ ${t.javaClass.simpleName}: ${t.message}（填 sessionId，可用「列出安装会话」查）"
    }

    fun sessionDetails(id: String): String = try {
        val n = id.toInt()
        val s = ctx.packageManager.packageInstaller.getSessionInfo(n)
            ?: return "✗ 找不到会话 $n"
        "id=$n pkg=${s.appPackageName} label=${s.appLabel ?: "-"} " +
            "progress=${s.progress} size=${s.size} active=${s.isActive} staged=${s.isStaged} " +
            "installer=${s.installerPackageName}  ${s.appIcon?.let { "有图标" } ?: ""}"
    } catch (t: Throwable) {
        "✗ ${t.javaClass.simpleName}: ${t.message}"
    }

    // ---------------- 默认安装器（InstallerX 的 Dhizuku 做法） ----------------

    fun setDefaultInstaller(dpm: DevicePolicyManager, adm: ComponentName, pkg: String): String {
        if (pkg.isBlank()) return "✗ 需要目标安装器包名"
        return try {
            val comp = ComponentName(pkg, resolveInstallerActivity(pkg))
            val f = IntentFilter(Intent.ACTION_INSTALL_PACKAGE).apply {
                addDataScheme("content")
                addDataType("application/vnd.android.package-archive")
            }
            dpm.addPersistentPreferredActivity(adm, f, comp)
            "✓ 已把 ACTION_INSTALL_PACKAGE 默认指向 $pkg / ${comp.className}\n" +
                "这正是 InstallerX Revived 的 Dhizuku 模式：不追求 session 静默，而是让所有安装请求先过它，由它带 flags 提交。"
        } catch (t: Throwable) {
            "✗ addPersistentPreferredActivity 失败：${t.javaClass.simpleName}: ${t.message}\n" +
                "若只填了包名，可改用「组件类名」参数指定能处理安装 Intent 的 Activity。"
        }
    }

    private fun resolveInstallerActivity(pkg: String): String {
        val i = Intent(Intent.ACTION_INSTALL_PACKAGE).setPackage(pkg)
        val ri = ctx.packageManager.queryIntentActivities(i, 0)
        return ri.firstOrNull()?.activityInfo?.name ?: "$pkg/.InstallActivity"
    }

    fun clearDefaultInstaller(dpm: DevicePolicyManager, adm: ComponentName, pkg: String): String = try {
        dpm.clearPackagePersistentPreferredActivities(adm, pkg)
        "✓ 已清除 $pkg 的持久首选活动"
    } catch (t: Throwable) {
        "✗ ${t.javaClass.simpleName}: ${t.message}"
    }

    // ---------------- 用户限制 ----------------

    fun getUserRestrictions(dpm: DevicePolicyManager, adm: ComponentName): String = try {
        val b: Bundle = dpm.getUserRestrictions(adm)
        val on = b.keySet().filter { b.getBoolean(it, false) }.sorted()
        buildString {
            appendLine("当前已启用的用户限制（${on.size}）：")
            on.forEach { appendLine("  ✓ ${UserRestrictions.labelOf(it)}  [$it]") }
            if (on.isEmpty()) appendLine("  （无）")
            appendLine()
            appendLine("本设备可见的限制共 ${UserRestrictions.all.size} 项，可用「任意用户限制」能力查看全表。")
        }
    } catch (t: Throwable) {
        "✗ getUserRestrictions 失败：${t.javaClass.simpleName}: ${t.message}"
    }

    fun setRestriction(dpm: DevicePolicyManager, adm: ComponentName, key: String, add: Boolean): String {
        val k = UserRestrictions.normalize(key)
        if (k.isBlank()) return "✗ 限制键为空"
        return try {
            if (add) dpm.addUserRestriction(adm, k) else dpm.clearUserRestriction(adm, k)
            val now = runCatching { dpm.getUserRestrictions(adm).getBoolean(k, false) }.getOrDefault(false)
            val extra = when (k) {
                "no_install_apps" -> "\n⚠ 这条连 DO 自己安装应用也一起禁。恢复办法：立刻执行「清除用户限制 no_install_apps」，或用 adb shell dpm / Shizuku 清；别把自己锁死。"
                "no_uninstall_apps" -> "\n这是系统级禁令：所有用户、所有应用（含本工具箱）都不能被卸载，和单应用 setUninstallBlocked 不同。"
                "no_control_apps" -> "\n用户将无法在设置里强停 / 清数据 / 禁用应用，但卸载仍可用；要全禁卸载请再加 no_uninstall_apps。"
                else -> ""
            }
            "✓ ${if (add) "添加" else "清除"} [$k] ${UserRestrictions.labelOf(k)}；回读=$now$extra"
        } catch (t: Throwable) {
            "✗ addUserRestriction 被拒绝：${t.javaClass.simpleName}: ${t.message}\n" +
                "常见原因：调用者不是 DO/PO、admin 组件不是所有者、或该限制需要特定 Android 版本。"
        }
    }

    /** shell 版 pm install 的 flags 白名单，防止把任意字符串拼进命令 */
    fun shellFlags(raw: String): String {
        val allowed = setOf(
            "-l", "-r", "-t", "-s", "-f", "-d", "-g", "-p", "--dont-kill",
            "--install-from-adb", "--bypass-low-target-sdk-block", "--disable-verification",
            "--staged", "--apex", "--force-sdk", "--user", "--installer", "-i", "0", "all"
        )
        return raw.split(Regex("[\\s,]+"))
            .map { it.trim() }
            .filter { it.isNotBlank() && (it in allowed || it.matches(Regex("[0-9]+"))) }
            .joinToString(" ")
    }
}
