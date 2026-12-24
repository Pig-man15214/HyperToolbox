package com.hyper.toolbox.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hyper.toolbox.core.CapPrefs
import com.hyper.toolbox.core.Capability
import com.hyper.toolbox.core.CapabilityRegistry
import com.hyper.toolbox.core.Risk
import com.hyper.toolbox.ui.theme.HyperTheme

/**
 * v46：收藏 / 最近使用**独立 Activity**。
 *
 * 用户原话「收藏和最近使用直接放首页，并且单开一个 activity 不要做成折叠列表」：
 *  - 首页有一张预览卡（平铺几条 + 一个「打开」按钮）
 *  - 这里用 M3 TabRow 分两个 tab，各自是平铺 LazyColumn，没有任何可折叠区块
 *  - 和 SubActivity 一样是独立 Activity，系统自己画 cross-activity 预测返回动画，
 *    全程不注册任何 OnBackInvokedCallback / OnBackAnimationCallback（v20 的规矩）
 */
class FavoritesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            HyperTheme {
                FavoritesScreen(onBack = { finish() })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoritesScreen(onBack: () -> Unit) {
    var tab by remember { mutableStateOf(0) }
    var selected by remember { mutableStateOf<Capability?>(null) }

    val favs by CapPrefs.favs.collectAsState()
    val recent by CapPrefs.recent.collectAsState()
    val showDanger by CapPrefs.showDanger.collectAsState()

    val allById = remember { CapabilityRegistry.all.associateBy { it.id } }

    // 「显示危险功能」关了就真隐藏，但这里要告诉用户「不是丢了」，
    // 免得又出现「我收藏的东西怎么不见了」。
    val favAll = remember(favs) { favs.mapNotNull { allById[it] } }
    val recentAll = remember(recent) {
        recent.asReversed().mapNotNull { allById[it] }
    }
    val favCaps = remember(favAll, showDanger) { favAll.filterVisible(showDanger) }
    val recentCaps = remember(recentAll, showDanger) { recentAll.filterVisible(showDanger) }
    val hidden = (favAll.size - favCaps.size) + (recentAll.size - recentCaps.size)

    val caps = if (tab == 0) favCaps else recentCaps

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("⭐ 收藏 / 🕒 最近使用") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Text("←", style = MaterialTheme.typography.titleLarge)
                    }
                },
                actions = {
                    TextButton(onClick = {
                        if (tab == 0) CapPrefs.clearFavs() else CapPrefs.clearRecent()
                    }) { Text(if (tab == 0) "清空收藏" else "清空最近") }
                }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 },
                    text = { Text("⭐ 收藏 (${favCaps.size})") })
                Tab(selected = tab == 1, onClick = { tab = 1 },
                    text = { Text("🕒 最近 (${recentCaps.size})") })
            }
            if (hidden > 0) {
                Text(
                    "⚠ 有 $hidden 条被「显示危险功能」隐藏了 —— 去首页右上角 ⚙ 设置打开",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFC78600),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            if (caps.isEmpty()) {
                Text(
                    if (tab == 0)
                        "还没有收藏。去「能力库」点条目右边的 ☆ 就能加进来（最多 ${CapPrefs.MAX_FAV} 条）。"
                    else
                        "还没有执行过能力。每次在能力库 / 这里点「执行」，都会自动记到最近使用（最多 ${CapPrefs.MAX_RECENT} 条）。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.Gray,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                // 平铺列表，不做任何折叠 / 分组头
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    items(caps, key = { it.id }, contentType = { "cap" }) { cap ->
                        CapabilityRow(
                            cap = cap,
                            starred = cap.id in favs,
                            onFav = { CapPrefs.toggleFav(cap.id) }
                        ) { selected = cap }
                    }
                }
            }
        }
    }

    selected?.let { cap ->
        ExecutorDialog(cap = cap, initialArgs = emptyMap(), onDismiss = { selected = null })
    }
}

private fun List<Capability>.filterVisible(showDanger: Boolean) =
    if (showDanger) this else filter { it.risk != Risk.DANGER }
