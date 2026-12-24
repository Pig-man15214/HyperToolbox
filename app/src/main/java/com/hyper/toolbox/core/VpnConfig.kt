package com.hyper.toolbox.core

import android.content.Context
import com.hyper.toolbox.HyperApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 两种本地 VPN 模式：按域名拦 DNS / 把指定应用圈进 tun 里丢包 */
enum class VpnMode(val title: String, val desc: String) {
    DNS("域名黑名单（DNS 过滤）",
        "只把 DNS 查询导进 tun，命中的域名返回 NXDOMAIN，其余转发上游。真实流量仍走原网络，不影响网速。"),
    BLACKHOLE("按应用黑洞（彻底断网）",
        "把指定应用的全部流量导进 tun 且不转发，WiFi + 蜂窝一起断。必须至少填一个包名，否则拒绝启动以免整机断网。")
}

object VpnConfig {

    private const val PREF = "hyper_vpn"
    private val prefs get() =
        HyperApplication.ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun get(k: String, d: String) = runCatching { prefs.getString(k, d) ?: d }.getOrDefault(d)
    private fun put(k: String, v: String) {
        runCatching { prefs.edit().putString(k, v).apply() }
    }

    var modeName: String
        get() = get("mode", VpnMode.DNS.name)
        set(v) = put("mode", v)

    val mode: VpnMode get() = runCatching { VpnMode.valueOf(modeName) }.getOrDefault(VpnMode.DNS)

    var domains: String
        get() = get("domains", DEFAULT_DOMAINS)
        set(v) = put("domains", v)

    var packages: String
        get() = get("packages", "")
        set(v) = put("packages", v)

    var upstream: String
        get() = get("upstream", "223.5.5.5")
        set(v) = put("upstream", v)

    /** 每行 / 逗号 / 分号都算分隔；支持 `*.example.com` 与裸域名 */
    fun parseList(raw: String): List<String> = raw
        .split('\n', ',', ';', ' ', '\t')
        .map { it.trim().lowercase().removePrefix("*.") }
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .distinct()

    fun domainRules(): List<String> = parseList(domains)
    fun packageRules(): List<String> = parseList(packages)

    /** 命中规则：精确等于，或属于该域的子域 */
    fun matches(host: String): Boolean {
        val h = host.trim().lowercase().trimEnd('.')
        return domainRules().any { r -> h == r || h.endsWith(".$r") }
    }

    // ---- 运行状态（只活在内存里，进程被杀即清空）----
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _blocked = MutableStateFlow(0)
    val blocked: StateFlow<Int> = _blocked.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    fun setRunning(v: Boolean) {
        _running.value = v
        if (v) {
            _blocked.value = 0
            _log.value = emptyList()
        }
    }

    /** 黑洞模式每包都记日志会刷爆 StateFlow，只累加计数 */
    fun incBlocked() { _blocked.value = _blocked.value + 1 }

    fun note(line: String, blockedHit: Boolean = false) {
        if (blockedHit) _blocked.value = _blocked.value + 1
        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())
        _log.value = (listOf("$t  $line") + _log.value).take(120)
    }

    fun clearLog() {
        _log.value = emptyList()
        _blocked.value = 0
    }

    const val DEFAULT_DOMAINS = """# 一行一个域名；*. 可省略，写 example.com 会连子域一起拦
# 以 # 开头的是注释
doubleclick.net
googlesyndication.com
googleadservices.com
adservice.google.com
pagead2.googlesyndication.com
umeng.com
bugsense.com
# 自定义示例（取消注释即生效）
# weibo.com
# douyin.com"""
}
