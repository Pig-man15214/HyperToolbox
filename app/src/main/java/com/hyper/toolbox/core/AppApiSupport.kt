package com.hyper.toolbox.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.WifiNetworkSuggestion
import android.net.wifi.WifiManager
import android.os.Build
import com.hyper.toolbox.HyperApplication
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * 应用 API 层里那些「有状态、需要长生命周期」的支撑件。
 *
 * 图里那个「读取网络日志 [应用API] BroadcastReceiver」和「连接 WiFi」，
 * 在 targetSdk 35 上不是 setWifiEnabled / addNetwork 那套老接口，
 * 而是 ConnectivityManager.NetworkCallback + WifiNetworkSpecifier.requestNetwork。
 * 这里把它们做成单例，避免能力表里的每条能力都各自注册一次回调。
 */
object AppApiSupport {

    private val ctx get() = HyperApplication.ctx

    private val cm: ConnectivityManager
        get() = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wm: WifiManager
        get() = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    // ---------------- 网络事件日志（NetworkCallback，动态注册，Android 7+ 仍有效） ----------------

    private val logRing = ArrayDeque<String>()
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    @Synchronized
    private fun push(s: String) {
        val t = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date())
        logRing.addFirst("$t  $s")
        while (logRing.size > 200) logRing.removeLast()
    }

    fun netLog(): List<String> = synchronized(this) { logRing.toList() }

    fun startNetLog(): String {
        if (netCallback != null) return "网络日志监听已在运行（共 ${netLog().size} 条）"
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                push("onAvailable  network=$network")
            }

            override fun onLost(network: Network) {
                push("onLost       network=$network")
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val t = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                    else -> "OTHER"
                }
                push("capsChanged  $t down=${caps.linkDownstreamBandwidthKbps}kbps up=${caps.linkUpstreamBandwidthKbps}kbps validated=${caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)}")
            }

            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
                push("linkChanged  iface=${lp.interfaceName} dns=${lp.dnsServers} routes=${lp.routes.size}")
            }

            override fun onUnavailable() {
                push("onUnavailable（请求的网络不可用或被拒）")
            }
        }
        return try {
            cm.registerDefaultNetworkCallback(cb)
            netCallback = cb
            push("日志监听已启动")
            "✓ 已注册 NetworkCallback，网络切换 / 能力变化 / 链路变化都会记入日志"
        } catch (t: Throwable) {
            "注册失败：${t.javaClass.simpleName}: ${t.message}"
        }
    }

    fun stopNetLog(): String {
        val cb = netCallback ?: return "当前没有在跑的网络日志监听"
        return try {
            cm.unregisterNetworkCallback(cb)
            netCallback = null
            push("日志监听已停止")
            "✓ 已注销 NetworkCallback，历史 ${netLog().size} 条仍可用「查看网络日志」读取"
        } catch (t: Throwable) {
            "注销失败：${t.message}"
        }
    }

    fun clearNetLog(): String {
        synchronized(this) { logRing.clear() }
        return "已清空网络日志"
    }

    fun activeNetwork(): String = buildString {
        val n = cm.activeNetwork
        appendLine("activeNetwork = $n")
        if (n == null) {
            append("当前无默认网络")
        } else {
            val caps = cm.getNetworkCapabilities(n)
            val lp = cm.getLinkProperties(n)
            appendLine("capabilities = $caps")
            appendLine("linkProperties = $lp")
            appendLine("transports: WIFI=${caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)} " +
                "CELLULAR=${caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)} " +
                "VPN=${caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)}")
            appendLine("validated=${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)} " +
                "internet=${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)} " +
                "metered=${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)?.not()}")
        }
        append("allNetworks = ${cm.allNetworks.joinToString()}")
    }

    // ---------------- WifiNetworkSpecifier：应用 API 发起连接（一次系统确认） ----------------

    private var specifierCallback: ConnectivityManager.NetworkCallback? = null

    fun requestWifi(ssid: String, pass: String, isWpa2: Boolean): String {
        if (ssid.isBlank()) return "ssid 不能为空"
        if (Build.VERSION.SDK_INT < 29) return "WifiNetworkSpecifier 需要 Android 10+"
        // 先断开上一条请求，避免系统里堆一堆 pending request
        dropWifiRequest(silent = true)
        val spec = try {
            val b = WifiNetworkSpecifier.Builder().setSsid(ssid)
            if (pass.isNotBlank()) {
                // setWpa3Passphrase 是 Android 11 (API 30) 才加的，Android 10 上会 NoSuchMethodError
                if (isWpa2 || Build.VERSION.SDK_INT < 30) b.setWpa2Passphrase(pass)
                else b.setWpa3Passphrase(pass)
            }
            b.build()
        } catch (t: Throwable) {
            return "构造 WifiNetworkSpecifier 失败：${t.message}"
        }
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) // 本地连接时常用
            .setNetworkSpecifier(spec)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                push("WifiNetworkSpecifier onAvailable $network (ssid=$ssid)")
                // 把本进程绑到这个网络上，之后本应用的流量走它
                try { cm.bindProcessToNetwork(network) } catch (_: Throwable) {}
            }

            override fun onUnavailable() {
                push("WifiNetworkSpecifier onUnavailable (ssid=$ssid，用户取消或连接失败)")
            }

            override fun onLost(network: Network) {
                push("WifiNetworkSpecifier onLost (ssid=$ssid)")
                try { cm.bindProcessToNetwork(null) } catch (_: Throwable) {}
            }
        }
        return try {
            cm.requestNetwork(req, cb)
            specifierCallback = cb
            "✓ 已向系统发起连接请求：$ssid\n" +
                "接下来会弹出系统「连接到网络」确认框（这就是应用 API 的连接路径，不是 addNetwork）。\n" +
                "点确认后连接生效；用「断开 WifiNetworkSpecifier 连接」可撤销本次请求。"
        } catch (t: Throwable) {
            "requestNetwork 失败：${t.javaClass.simpleName}: ${t.message}"
        }
    }

    fun dropWifiRequest(silent: Boolean = false): String {
        val cb = specifierCallback
        if (cb == null) return if (silent) "" else "当前没有 WifiNetworkSpecifier 请求"
        return try {
            cm.unregisterNetworkCallback(cb)
            cm.bindProcessToNetwork(null)
            specifierCallback = null
            push("已撤销 WifiNetworkSpecifier 请求")
            "✓ 已断开并撤销连接请求（当前 WiFi 会回到系统默认行为）"
        } catch (t: Throwable) {
            "撤销失败：${t.message}"
        }
    }

    // ---------------- WifiNetworkSuggestion：建议网络（不是强制连接） ----------------

    fun suggest(ssid: String, pass: String): String {
        if (ssid.isBlank()) return "ssid 不能为空"
        if (Build.VERSION.SDK_INT < 29) return "addNetworkSuggestions 需要 Android 10+"
        return try {
            val b = WifiNetworkSuggestion.Builder().setSsid(ssid)
            if (pass.isNotBlank()) b.setWpa2Passphrase(pass)
            val status = wm.addNetworkSuggestions(listOf(b.build()))
            "addNetworkSuggestions 返回 $status\n" +
                "0=SUCCESS；其余见 WifiManager.STATUS_ADD_SUGGESTION_*。\n" +
                "注意：这只是「建议」，系统在合适时才会自动连上，且用户可在 WiFi 设置里移除；" +
                "第三方应用不能强制切换当前连接。"
        } catch (t: Throwable) {
            "addNetworkSuggestions 失败：${t.javaClass.simpleName}: ${t.message}"
        }
    }

    fun clearSuggestions(): String = try {
        wm.removeNetworkSuggestions(emptyList())
        "✓ 已清空本应用提交过的全部网络建议"
    } catch (t: Throwable) {
        "removeNetworkSuggestions 失败：${t.message}"
    }
}
