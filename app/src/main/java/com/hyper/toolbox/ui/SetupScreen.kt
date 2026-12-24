package com.hyper.toolbox.ui

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.DhizukuClient
import com.hyper.toolbox.core.Engine
import com.hyper.toolbox.core.Identity
import com.hyper.toolbox.core.OwnerRelease
import com.hyper.toolbox.core.ResultLogger
import com.hyper.toolbox.core.RotationOverlay
import com.hyper.toolbox.core.ShizukuHolder
import com.hyper.toolbox.core.StatusCenter
import com.hyper.toolbox.receivers.HyperDeviceAdminReceiver
import kotlinx.coroutines.launch

/**
 * 每张卡片都能「点一下直达对应设置页」。
 * adb 命令降级为可折叠的高级备选，不再是主入口。
 */
private data class Guide(
    val id: Identity,
    val steps: String,
    val adb: String = "",
    val openLabel: String = "",
    /** 主入口：尽量精确到「本应用」的那一页 */
    val settingsIntent: ((Context, String) -> Intent?)? = null,
    /** 备用入口：主入口被 ROM 隐藏 / Android 13+ 限制时用 */
    val fallbackIntent: ((Context, String) -> Intent?)? = null,
    /** 主入口本来就不存在时（例如没装 root 管理器）如实说明，不假装打开了 */
    val noEntryHint: String = "",
    /** 非空时显示「走 Shizuku 一键授权」按钮，命令以 shell 身份执行 */
    val grantCmd: String = ""
)

private fun guides(pkg: String) = listOf(
    Guide(
        Identity.SDK,
        "无需授权，安装即可用：应用 API（WiFi 扫描 / 网络日志 / 定位 / 蓝牙 / 设置面板）、" +
            "Toast、通知、剪贴板、自身组件开关等。",
        openLabel = "本应用详情页",
        settingsIntent = { _, p -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$p")) }
    ),
    Guide(
        Identity.SETTINGS,
        "直接点下方按钮打开「修改系统设置」开关即可，不用 adb。\n" +
            "注意：那个开关给的是 WRITE_SETTINGS，只管 System 表；写 Global / Secure 表仍需要 " +
            "WRITE_SECURE_SETTINGS（signature|privileged|development）。\n" +
            "没拿到也没关系：v12 起某一级失败会自动升级到 Shizuku 执行 `settings put`。" +
            "想让应用进程内直写，可用下面的「一键授权」（走 Shizuku，本机完成，不用电脑）。",
        "adb shell pm grant $pkg android.permission.WRITE_SECURE_SETTINGS",
        openLabel = "打开「修改系统设置」开关",
        settingsIntent = { _, p -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$p")) },
        grantCmd = "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS"
    ),
    Guide(
        Identity.ACCESSIBILITY,
        "点下方按钮直接进无障碍设置 →「已下载应用」→ 启用「满血工具箱」。\n" +
            "Android 14/15 对非辅助用途收紧；高级保护模式可能直接撤销。本应用已声明 " +
            "isAccessibilityTool=false，不伪装成辅助工具。",
        "adb shell settings put secure enabled_accessibility_services $pkg/com.hyper.toolbox.receivers.HyperAccessibilityService",
        openLabel = "打开无障碍设置",
        settingsIntent = { _, _ -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
    ),
    Guide(
        Identity.NOTIF,
        "点下方按钮直接进通知使用权列表，打开「满血工具箱」开关。授权后能读取活跃通知的" +
            "标题/正文/包名、取消或延后通知、读勿扰状态；内容只留在本进程内存里，不写文件不上传。\n" +
            "Android 13+ 对侧载应用可能拦截直达，打不开时按钮会自动退回系统设置首页，手动搜「通知使用权」即可。\n" +
            "应用 API 补强：WiFi 扫描/扫描结果、WifiInfo、NetworkCallback 网络日志、" +
            "WifiNetworkSpecifier 连接、Settings.Panel、GMS 定位分辨率弹窗、蓝牙状态与 ACTION_REQUEST_ENABLE " +
            "都放在「应用 API ·」分组，无需高权限即可用（静默开关仍会被系统拒绝，界面会如实显示）。",
        "# 通知使用权无法用 pm grant 授予，必须用户在设置里点开\n" +
            "adb shell am start -a android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS",
        openLabel = "打开通知使用权",
        settingsIntent = { _, _ -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
    ),
    Guide(
        Identity.ADMIN,
        "点下方按钮会直接弹出「激活设备管理器」确认页（已自动带上本应用的管理组件），" +
            "点「激活」即可，不用 adb 也不用翻安全设置。\n" +
            "用户随时可以取消，能力仅限已声明的密码 / 锁屏 / 相机策略。",
        "adb shell dpm set-active-admin $pkg/com.hyper.toolbox.receivers.HyperDeviceAdminReceiver",
        openLabel = "激活设备管理员（直达确认页）",
        settingsIntent = { c, _ ->
            Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(
                    DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                    ComponentName(c, HyperDeviceAdminReceiver::class.java)
                )
                .putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "满血工具箱：用于演示设备管理员策略（锁屏 / 相机 / 密码），可随时在设置里取消激活。"
                )
        },
        fallbackIntent = { _, _ -> Intent(Settings.ACTION_SECURITY_SETTINGS) }
    ),
    Guide(
        Identity.DHIZUKU,
        "【共享·推荐】Dhizuku 已是 Device Owner → 点下方「向 Dhizuku 申请授权」并在弹窗同意，" +
            "本应用随即出现在 Dhizuku → 应用管理；再点「授予委托作用域」即可共享 DO 能力，" +
            "不影响 MT管理器 / 雹 / OwnDroid / 爱玩机工具箱等已授权应用。\n" +
            "【独占·谨慎】在 Dhizuku 的「激活（通过 Dhizuku）」里把 DO 转移给本应用：这会让 Dhizuku " +
            "失去所有者权限，上面那些应用全部失效；恢复要重新设 DO，设备有账号时常失败。\n" +
            "DO 本身不能用设置页设置（必须 adb dpm），所以这里给的是打开 Dhizuku 本体。",
        "adb shell dpm set-device-owner com.rosan.dhizuku/.server.DhizukuDAReceiver\n" +
            "# 独占方案（先取消激活）：\n" +
            "adb shell dpm set-device-owner $pkg/com.hyper.toolbox.receivers.HyperDeviceAdminReceiver",
        openLabel = "打开 Dhizuku",
        settingsIntent = { c, _ -> c.packageManager.getLaunchIntentForPackage("com.rosan.dhizuku") },
        fallbackIntent = { _, _ ->
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:com.rosan.dhizuku"))
        }
    ),
    Guide(
        Identity.SHIZUKU,
        "① 安装 Shizuku；② 点下方按钮进开发者选项 → 无线调试 → 用配对码配对；" +
            "③ 在 Shizuku 里启动服务；④ 回到本页点「请求 Shizuku 授权」。\n" +
            "重启后通常要重新配对，这是设计如此，不是 bug。",
        "adb devices   # 确认设备已连接\n# 无线调试端口与配对码每次都会变，请在系统设置里查看",
        openLabel = "打开开发者选项 / 无线调试",
        settingsIntent = { _, _ -> Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) },
        fallbackIntent = { _, _ -> Intent(Settings.ACTION_SETTINGS) }
    ),
    Guide(
        Identity.ROOT,
        "Magisk / KernelSU / APatch 给本应用授权 su 即可。点下方按钮直接打开已安装的 root 管理器。\n" +
            "即使 UID 0，SELinux 仍会拦一部分操作；root 后端只用于确实需要 Linux 层的能力" +
            "（prop、iptables、/data、reboot）。",
        openLabel = "打开 Root 管理器",
        settingsIntent = { c, _ ->
            listOf("com.topjohnwu.magisk", "me.weishu.kernelsu", "me.bmax.apatch")
                .firstNotNullOfOrNull { p -> c.packageManager.getLaunchIntentForPackage(p) }
        },
        noEntryHint = "本机没找到 Magisk / KernelSU / APatch 的可启动入口。若已用其他方式 root，" +
            "可直接去能力库跑 root 能力；这条按钮只负责打开管理器。"
    )
)

/**
 * 依次尝试：主入口 → 备用入口 → 系统设置首页。
 * 只有全部失败才算「打不开」，并把原因显示出来，不静默吞掉。
 */
private fun openSettings(ctx: Context, g: Guide, pkg: String): String {
    val primary = g.settingsIntent?.invoke(ctx, pkg)
    if (primary == null && g.fallbackIntent == null && g.noEntryHint.isNotBlank()) {
        return g.noEntryHint
    }
    val candidates = buildList {
        primary?.let { add(it) }
        g.fallbackIntent?.invoke(ctx, pkg)?.let { add(it) }
        add(Intent(Settings.ACTION_SETTINGS))
    }
    var last: Throwable? = null
    for ((idx, i) in candidates.withIndex()) {
        try {
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val suffix = when {
                idx == 0 && primary != null -> ""
                idx == 0 -> "（直达入口不存在，已用备用入口）"
                idx == 1 -> "（直达页不可用，已用备用入口）"
                else -> "（已退回系统设置首页，请手动搜索对应项）"
            }
            return "✓ 已打开「${g.openLabel}」$suffix"
        } catch (t: Throwable) {
            last = t
        }
    }
    return "✗ 打不开设置页：${last?.javaClass?.simpleName}: ${last?.message}\n" +
        "这台 ROM 把入口藏得比较深，请从系统设置手动进入。"
}

@Composable
private fun GuideCard(g: Guide, ok: Boolean) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    var showAdb by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var grantMsg by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row {
                Text(
                    if (ok) "● 已就绪" else "○ 未激活",
                    color = if (ok) Color(0xFF2E9E5B) else Color.Gray,
                    style = MaterialTheme.typography.labelMedium
                )
                Spacer(Modifier.weight(1f))
                Text(g.id.label, style = MaterialTheme.typography.titleSmall)
            }
            Spacer(Modifier.height(6.dp))
            Text(g.steps, style = MaterialTheme.typography.bodySmall)

            if (g.openLabel.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { msg = openSettings(ctx, g, ctx.packageName) },
                        modifier = Modifier.weight(1f)
                    ) { Text(g.openLabel) }
                    if (g.adb.isNotBlank()) {
                        TextButton(onClick = { showAdb = !showAdb }) {
                            Text(if (showAdb) "收起 adb" else "adb 备选")
                        }
                    }
                }
                if (msg.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            msg.startsWith("✓") -> Color(0xFF2E9E5B)
                            msg.startsWith("✗") -> Color(0xFFB3261E)
                            else -> MaterialTheme.colorScheme.primary
                        }
                    )
                }
            }

            if (g.grantCmd.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        grantMsg = "执行中…（走 Shizuku）"
                        scope.launch {
                            val r = Engine.raw(g.grantCmd, Backend.SHIZUKU, 20, false)
                            grantMsg = (if (r.ok) "✓ 授权命令已执行" else "✗ 授权未成功") +
                                "\n${r.output.take(1200)}"
                            StatusCenter.requestRefresh(force = true)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("一键授权 WRITE_SECURE_SETTINGS（走 Shizuku）") }
                Text(
                    "等价 adb：`adb shell ${g.grantCmd}`。授权跨重启保留，卸载重装后需再来一次。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
                if (grantMsg.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        grantMsg,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = if (grantMsg.startsWith("✓")) Color(0xFF2E9E5B)
                        else if (grantMsg.startsWith("✗")) Color(0xFFB3261E)
                        else MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (showAdb && g.adb.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(g.adb, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                TextButton(onClick = { clip.setText(AnnotatedString(g.adb)) }) { Text("复制 adb 命令") }
            }
        }
    }
}

/**
 * 【v65】主动放弃设备所有者的自救卡。
 * 两层防误触：第一次点只是「 armed」，5 秒内第二次点才真的执行；期间可取消。
 * 只认 OwnerRelease 的逐项回读文字，不预先写「已放弃」。
 */
@Composable
private fun OwnerReleaseCard(onReleased: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val label = OwnerRelease.shortLabel()

    Card(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = Color(0xFFFFF3E0)
        )
    ) {
        Column(Modifier.padding(12.dp)) {
            Text("⚠ 主动放弃设备所有者（正式版自救出口）", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(
                "debug 版能用 adb 关 DO；正式版去掉 debug 后命令行可能被拒、系统设置又没有 DO 的取消入口。" +
                    "这里让本应用自己调用 clearDeviceOwnerApp，不需要 root / adb / debug。" +
                    "放弃后 DO 下发的策略会失效，DO 类能力需重新设置才能用。",
                style = MaterialTheme.typography.labelSmall, color = Color(0xFF8A4B08)
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        detail = true
                        msg = OwnerRelease.statusText()
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("查看身份（只读）") }
                Button(
                    onClick = {
                        if (!armed) {
                            armed = true
                            msg = "⚠ 5 秒内再点一次「确认放弃」才会真的执行；期间本按钮变为取消。"
                        } else {
                            armed = false
                            detail = true
                            msg = "执行中…"
                            scope.launch {
                                val text = OwnerRelease.release("auto")
                                msg = text
                                onReleased()
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = if (armed) Color(0xFF6E6E6E) else Color(0xFFB3261E)
                    )
                ) { Text(if (armed) "取消（再点一次）" else "主动放弃 DO / 管理员") }
            }
            if (armed) {
                TextButton(onClick = { armed = false; msg = "已取消，未执行任何释放。" }) {
                    Text("取消，不要放弃")
                }
            }
            if (detail && msg.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                SelectionContainer {
                    Text(
                        msg,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = when {
                            msg.contains("RELEASE=VERIFIED") -> Color(0xFF2E9E5B)
                            msg.contains("RELEASE=PARTIAL") || msg.contains("✗") -> Color(0xFFB3261E)
                            else -> MaterialTheme.colorScheme.primary
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun SetupScreen() {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val snap by StatusCenter.state.collectAsState()
    val status = snap.status
    var dhizukuMsg by remember { mutableStateOf("") }
    var overlayMsg by remember { mutableStateOf("") }
    val logs by ResultLogger.logs.collectAsState()

    // 进页面刷一次即可。原先每 2.5 秒无脑重算整张状态表是掉帧主因之一。
    LaunchedEffect(Unit) { StatusCenter.requestRefresh() }

    // 从系统设置页返回时自动刷新状态灯：授权完回来立刻变绿，不用手点刷新。
    @Suppress("DEPRECATION")
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) StatusCenter.requestRefresh(force = true)
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(12.dp)
    ) {
        Text("激活引导", style = MaterialTheme.typography.titleMedium)
        Text(
            "每张卡片都有「直达设置页」按钮，点一下就跳到对应开关；adb 命令已收进「adb 备选」，" +
                "只在没有图形界面时才需要。从设置返回会自动刷新状态灯。",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { ShizukuHolder.requestPermission(1001) }, modifier = Modifier.weight(1f)) {
                Text("请求 Shizuku 授权")
            }
            Button(
                onClick = { StatusCenter.requestRefresh(force = true) },
                enabled = !snap.refreshing,
                modifier = Modifier.weight(1f)
            ) { Text(if (snap.refreshing) "刷新中…" else "刷新状态") }
        }
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = { overlayMsg = RotationOverlay.openPermissionPage() }) {
            Text("开启悬浮窗权限（全局强制方向用，不需要无障碍）")
        }
        if (overlayMsg.isNotBlank()) {
            Text(overlayMsg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(8.dp))
        Text(snap.dhizukuNote, style = MaterialTheme.typography.labelSmall)

        Spacer(Modifier.height(12.dp))
        Text("Dhizuku 共享（不抢 DO）", style = MaterialTheme.typography.titleSmall)
        Text(snap.dhizukuClientNote, style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    DhizukuClient.request { _, msg ->
                        ctx.mainExecutor.execute {
                            dhizukuMsg = msg
                            StatusCenter.requestRefresh(force = true)
                        }
                    }
                },
                modifier = Modifier.weight(1f)
            ) { Text("向 Dhizuku 申请授权") }
            Button(
                onClick = {
                    dhizukuMsg = DhizukuClient.grantDelegatedScopes()
                    StatusCenter.requestRefresh(force = true)
                },
                modifier = Modifier.weight(1f)
            ) { Text("授予委托作用域") }
        }
        if (dhizukuMsg.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(dhizukuMsg, style = MaterialTheme.typography.labelSmall, color = Color(0xFF1A5FB4))
        }

        Spacer(Modifier.height(10.dp))
        OwnerReleaseCard(onReleased = { StatusCenter.requestRefresh(force = true) })

        Spacer(Modifier.height(8.dp))
        guides(ctx.packageName).forEach { g ->
            val ok = status[when (g.id) {
                Identity.SDK -> Backend.SDK
                Identity.SETTINGS -> Backend.SETTINGS
                Identity.ACCESSIBILITY -> Backend.ACCESSIBILITY
                Identity.NOTIF -> Backend.NOTIF
                Identity.ADMIN -> Backend.ADMIN
                Identity.DHIZUKU -> Backend.DHIZUKU
                Identity.SHIZUKU -> Backend.SHIZUKU
                Identity.ROOT -> Backend.ROOT
            }] == true
            GuideCard(g, ok)
        }

        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("执行日志（${logs.size}）", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = {
                clip.setText(AnnotatedString(logs.joinToString("\n\n") { l ->
                    "${l.time} [${if (l.ok) "✓" else "✗"}] ${l.title} · ${l.backend?.name ?: "-"}\n${l.output}"
                }))
            }) { Text("复制日志") }
            TextButton(onClick = { ResultLogger.clear() }) { Text("清空") }
        }
        SelectionContainer {
            Column(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                logs.take(30).forEach { l ->
                    Text(
                        "${l.time} [${if (l.ok) "✓" else "✗"}] ${l.title} · ${l.backend?.name ?: "-"}",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text(
                        l.output.lineSequence().take(3).joinToString(" ").take(180),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.Gray
                    )
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
        Text("列表里只显示前 3 行摘要；「复制日志」会带上每条的完整原始输出。",
            style = MaterialTheme.typography.labelSmall, color = Color.Gray)
    }
}
