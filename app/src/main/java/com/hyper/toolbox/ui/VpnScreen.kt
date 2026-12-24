package com.hyper.toolbox.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.hyper.toolbox.core.HyperVpnService
import com.hyper.toolbox.core.VpnConfig
import com.hyper.toolbox.core.VpnMode

/**
 * 本地 VPN 防火墙。
 * 不需要 root / Shizuku，只要一次 VpnService 授权确认；会占掉设备唯一的 VPN 槽。
 */
@Composable
fun VpnScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val scroll = rememberScrollState()

    val running by VpnConfig.running.collectAsState()
    val blocked by VpnConfig.blocked.collectAsState()
    val log by VpnConfig.log.collectAsState()

    var mode by remember { mutableStateOf(VpnConfig.mode) }
    var domains by remember { mutableStateOf(VpnConfig.domains) }
    var packages by remember { mutableStateOf(VpnConfig.packages) }
    var upstream by remember { mutableStateOf(VpnConfig.upstream) }
    var msg by remember { mutableStateOf("") }
    var showPreset by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            saveAll(mode, domains, packages, upstream)
            HyperVpnService.start(ctx)
            msg = "✓ 授权成功，正在启动"
        } else {
            msg = "✗ 未授予 VPN 权限，未启动"
        }
    }

    fun requestStart() {
        if (mode == VpnMode.BLACKHOLE && VpnConfig.parseList(packages).isEmpty()) {
            msg = "✗ 黑洞模式必须至少填一个包名；留空会把整机流量导进 tun 并全部丢弃"
            return
        }
        val i: Intent? = VpnService.prepare(ctx)
        if (i == null) {
            saveAll(mode, domains, packages, upstream)
            HyperVpnService.start(ctx)
            msg = "✓ 已有 VPN 授权，正在启动"
        } else {
            launcher.launch(i)
        }
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(scroll).padding(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("本地 VPN 防火墙", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onBack) { Text("← 返回首页") }
        }
        Text(
            "免 root、免 Shizuku，一次系统确认即可。与 chain3 的区别：这个占唯一 VPN 槽，" +
                "但配置可持久化；chain3 走内核 eBPF、不占槽、重启后清空。",
            style = MaterialTheme.typography.bodySmall,
            color = Color.Gray
        )
        Spacer(Modifier.height(10.dp))

        // ── 运行状态 ──
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    if (running) "● 运行中：${mode.title}" else "○ 未运行",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (running) Color(0xFF2E9E5B) else Color.Gray
                )
                Text("累计拦截 / 丢弃：$blocked", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { requestStart() },
                        enabled = !running,
                        modifier = Modifier.weight(1f)
                    ) { Text(if (running) "已在运行" else "启动（需授权）") }
                    Button(
                        onClick = { HyperVpnService.stop(ctx); msg = "○ 已发送停止指令" },
                        enabled = running,
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        modifier = Modifier.weight(1f)
                    ) { Text("停止") }
                }
                if (msg.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(msg, style = MaterialTheme.typography.labelSmall,
                        color = if (msg.startsWith("✓")) Color(0xFF2E9E5B)
                        else if (msg.startsWith("✗")) Color(0xFFD32F2F)
                        else MaterialTheme.colorScheme.primary)
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        // ── 模式 ──
        Text("工作模式", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        VpnMode.entries.forEach { m ->
            Card(
                Modifier.fillMaxWidth().padding(vertical = 3.dp)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { mode = m }) {
                            Text(if (mode == m) "● ${m.title}" else "○ ${m.title}")
                        }
                    }
                    Text(m.desc, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        // ── 域名黑名单 ──
        if (mode == VpnMode.DNS) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("域名黑名单（${VpnConfig.parseList(domains).size} 条）",
                    style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { showPreset = true }) { Text("恢复预设") }
            }
            OutlinedTextField(
                value = domains,
                onValueChange = { domains = it; VpnConfig.domains = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp),
                minLines = 8,
                label = { Text("一行一个域名，# 为注释") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            )
            Text("写 example.com 会连 a.example.com 一起拦；不支持按端口 / URL 路径过滤。",
                style = MaterialTheme.typography.labelSmall, color = Color.Gray)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = upstream,
                onValueChange = { upstream = it; VpnConfig.upstream = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("上游 DNS") },
                supportingText = { Text("未命中黑名单的查询会转发到这里，默认 223.5.5.5") }
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text("打开系统 VPN / 私人 DNS 设置") }
            Text(
                "⚠ 若系统「私人 DNS」设了 DoT/DoH，DNS 查询会绕过本 tun；请设为「自动」或关闭。" +
                    "硬编码 IP 直连、不走域名解析的请求也不受域名黑名单影响（可用下面黑洞模式兜底）。",
                style = MaterialTheme.typography.labelSmall, color = Color(0xFFC78600)
            )
        } else {
            // ── 黑洞应用列表 ──
            Text("圈选应用（${VpnConfig.parseList(packages).size} 个）",
                style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = packages,
                onValueChange = { packages = it; VpnConfig.packages = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                minLines = 6,
                label = { Text("包名，一行一个或逗号分隔") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    val p = ctx.packageName
                    if (!packages.contains(p)) packages = (packages.trimEnd() + "\n" + p).trim()
                    VpnConfig.packages = packages
                }) { Text("填入本应用包名") }
                TextButton(onClick = { packages = ""; VpnConfig.packages = "" }) { Text("清空") }
            }
            Text(
                "⚠ 只列你确实想断网的应用。留空会拒绝启动——否则默认路由会把整机流量全部导进 tun 并丢弃。" +
                    "注意别把系统关键组件圈进来，也别把自己正在用的网络工具圈进来。",
                style = MaterialTheme.typography.labelSmall, color = Color(0xFFD32F2F)
            )
        }
        Spacer(Modifier.height(14.dp))

        // ── 日志 ──
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Row {
                    Text("运行日志", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { clip.setText(AnnotatedString(log.joinToString("\n"))) }) {
                        Text("复制日志")
                    }
                    TextButton(onClick = { VpnConfig.clearLog() }) { Text("清空") }
                }
                Box(Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer {
                        Text(
                            if (log.isEmpty()) "（暂无）" else log.joinToString("\n"),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
                Text("长按可局部选择；日志只留内存最近 120 条，不写文件不上传。",
                    style = MaterialTheme.typography.labelSmall, color = Color.Gray)
            }
        }
        Spacer(Modifier.height(20.dp))
    }

    if (showPreset) {
        AlertDialog(
            onDismissRequest = { showPreset = false },
            title = { Text("恢复预设域名清单？") },
            text = { Text("会覆盖当前编辑的域名黑名单（含你自定义的条目）。") },
            confirmButton = {
                TextButton(onClick = {
                    domains = VpnConfig.DEFAULT_DOMAINS
                    VpnConfig.domains = domains
                    showPreset = false
                }) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { showPreset = false }) { Text("取消") } }
        )
    }
}

private fun saveAll(mode: VpnMode, domains: String, packages: String, upstream: String) {
    VpnConfig.modeName = mode.name
    VpnConfig.domains = domains
    VpnConfig.packages = packages
    VpnConfig.upstream = upstream.trim().ifBlank { "223.5.5.5" }
}
