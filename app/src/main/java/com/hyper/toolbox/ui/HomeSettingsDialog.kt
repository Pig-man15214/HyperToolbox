package com.hyper.toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hyper.toolbox.core.CapPrefs
import com.hyper.toolbox.core.HomePrefs

/**
 * v46：首页右上角 ⚙。把「显示危险功能」「桌面快捷方式」「主页自定义显示的元素」
 * 全收进来，不再在能力库里塞「⚙ 选项」，也不再把首页堆成一长条折叠列表。
 */
@Composable
fun HomeSettingsDialog(onDismiss: () -> Unit) {
    val showDanger by CapPrefs.showDanger.collectAsState()
    val shortcuts by CapPrefs.shortcuts.collectAsState()
    val vis by HomePrefs.visible.collectAsState()
    val identityExpanded by HomePrefs.identityExpanded.collectAsState()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置") },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text("能力库", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.size(4.dp))

                SettingSwitch(
                    title = "⚠ 显示危险功能",
                    hint = "关闭后 DANGER 条目直接从能力库隐藏（不是灰掉）：刷写分区、" +
                        "恢复字库、清除全部通知等就找不到了。默认开。",
                    checked = showDanger,
                    onChange = { CapPrefs.setShowDanger(it) }
                )
                SettingSwitch(
                    title = "🔗 桌面动态快捷方式",
                    hint = "长按桌面图标时加入「文件 / 硬件自检 / 通知历史 / 本地 VPN」。" +
                        "指向主页 Activity，不影响预测返回。",
                    checked = shortcuts,
                    onChange = { CapPrefs.setShortcuts(it) }
                )

                Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp)
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )
                Text("主页显示的元素", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary)
                Text("关掉的卡片不会折叠占位，直接从首页移除；随时可以再打开。",
                    style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                Spacer(Modifier.size(6.dp))

                HomePrefs.Block.entries.forEach { b ->
                    SettingSwitch(
                        title = b.label,
                        hint = b.hint,
                        checked = vis[b.key] ?: b.defaultOn,
                        onChange = { HomePrefs.set(b, it) }
                    )
                }

                Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp)
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )
                SettingSwitch(
                    title = "身份梯子默认展开",
                    hint = "关着时首页只显示一行「已激活 N/8」摘要，点一下才展开 8 级身份。",
                    checked = identityExpanded,
                    onChange = { HomePrefs.setIdentityExpanded(it) }
                )
                Text("收藏 / 最近使用的完整列表在首页卡片点「打开」进入独立页面，不占能力库。",
                    style = MaterialTheme.typography.labelSmall, color = Color.Gray)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
        dismissButton = { TextButton(onClick = { HomePrefs.reset() }) { Text("恢复默认") } }
    )
}

@Composable
private fun SettingSwitch(
    title: String,
    hint: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(hint, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
