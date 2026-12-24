package com.hyper.toolbox

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.hyper.toolbox.ui.HomeRoot
import com.hyper.toolbox.ui.Page
import com.hyper.toolbox.ui.SubActivity
import com.hyper.toolbox.ui.theme.HyperTheme

/** 部分 SDK platform 的 android.jar 没导出这个常量，直接用字符串最稳 */
private const val NEARBY_WIFI = "android.permission.NEARBY_WIFI"

/** 生成打开子页面 Activity 的 Intent；page 用 Page 的枚举名传递 */
internal fun subPageIntent(ctx: Context, page: String) =
    Intent(ctx, SubActivity::class.java).putExtra("page", page)

class MainActivity : ComponentActivity() {

    /** 应用 API 那一层需要的运行时权限，一次性申请，拒绝的能力会在执行时如实报错。 */
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { /* 用户自行决定 */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val needed = buildList {
            if (Build.VERSION.SDK_INT >= 33) {
                if (granted(Manifest.permission.POST_NOTIFICATIONS).not()) add(Manifest.permission.POST_NOTIFICATIONS)
                if (granted(NEARBY_WIFI).not()) add(NEARBY_WIFI)
            }
            if (granted(Manifest.permission.ACCESS_FINE_LOCATION).not()) add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= 31) {
                if (granted(Manifest.permission.BLUETOOTH_CONNECT).not()) add(Manifest.permission.BLUETOOTH_CONNECT)
                if (granted(Manifest.permission.BLUETOOTH_SCAN).not()) add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }
        if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())

        // v39：桌面动态快捷方式在系统重启后需要重放
        com.hyper.toolbox.core.CapPrefs.replayShortcuts()

        // 兼容外部以 open_page=VPN 等启动的场景
        intent?.getStringExtra("open_page")?.let { p ->
            if (p != "HOME") startActivity(subPageIntent(this, p))
        }

        setContent {
            HyperTheme {
                HomeRoot(
                    onOpen = { p -> startActivity(subPageIntent(this@MainActivity, p.name)) }
                )
            }
        }
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
}
