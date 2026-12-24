package com.hyper.toolbox.core

import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * 本地 VPN 防火墙。不需要 root，不需要 Shizuku，只要一次 VpnService 授权确认。
 *
 * 两种模式：
 *  - DNS：只把 10.10.0.1:53 路由进 tun。命中域名黑名单 → 伪造 NXDOMAIN 回写；
 *         未命中 → protect() 一个 DatagramSocket 转发到上游 DNS，把响应包回 tun。
 *         真实 TCP/UDP 流量不进 tun，所以不占带宽。
 *  - BLACKHOLE：把指定应用用 addAllowedApplication 圈进 tun，然后**不转发任何包**
 *         → WiFi + 蜂窝一起断。必须至少有一个包名，否则拒绝启动以免整机断网。
 *
 * 与 chain3 的关系：chain3 是内核 eBPF、免 VPN 槽位、重启失效；
 * 这个是标准 VpnService、占唯一 VPN 槽、能与真实 VPN 二选一，但配置可持久化。
 */
class HyperVpnService : VpnService() {

    companion object {
        private const val TAG = "HyperVpn"
        const val ACTION_START = "com.hyper.toolbox.vpn.START"
        const val ACTION_STOP = "com.hyper.toolbox.vpn.STOP"

        fun start(ctx: Context) {
            ctx.startService(Intent(ctx, HyperVpnService::class.java).setAction(ACTION_START))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, HyperVpnService::class.java).setAction(ACTION_STOP))
        }
    }

    @Volatile
    private var pfd: ParcelFileDescriptor? = null

    @Volatile
    private var worker: Thread? = null

    @Volatile
    private var alive = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                shutdown()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                shutdown()
                boot()
            }
        }
        return START_STICKY
    }

    private fun boot() {
        val mode = VpnConfig.mode
        val pkgs = VpnConfig.packageRules()
        if (mode == VpnMode.BLACKHOLE && pkgs.isEmpty()) {
            VpnConfig.note("✗ 黑洞模式必须至少填一个包名，已拒绝启动（否则会整机断网）")
            VpnConfig.setRunning(false)
            return
        }
        val fd = runCatching {
            val b = Builder()
                .setSession("满血工具箱 · 本地防火墙")
                .addAddress("10.10.0.2", 32)
                .addDnsServer("10.10.0.1")
                .setMtu(1500)

            when (mode) {
                VpnMode.DNS -> {
                    // 只把伪造的 DNS 服务器地址导进 tun
                    b.addRoute("10.10.0.1", 32)
                }
                VpnMode.BLACKHOLE -> {
                    // IPv4 + IPv6 全量路由，仅对被圈选的应用生效
                    b.addAddress("fd00:1:1:1::2", 128)
                    b.addRoute("0.0.0.0", 0)
                    b.addRoute("::", 0)
                    pkgs.forEach { p ->
                        runCatching { b.addAllowedApplication(p) }
                            .onFailure { VpnConfig.note("⚠ 找不到包：$p，已跳过") }
                    }
                }
            }
            b.establish()
        }.onFailure { t ->
            VpnConfig.note("✗ establish() 失败：${t.javaClass.simpleName}: ${t.message}")
            Log.e(TAG, "establish failed", t)
        }.getOrNull()

        if (fd == null) {
            VpnConfig.setRunning(false)
            return
        }
        pfd = fd
        alive = true
        VpnConfig.setRunning(true)
        VpnConfig.note("● 已启动：${mode.title}；上游 DNS=${VpnConfig.upstream}")
        if (mode == VpnMode.BLACKHOLE) {
            VpnConfig.note("圈选 ${pkgs.size} 个应用：${pkgs.joinToString(", ")}")
        }
        worker = Thread({ loop(fd, mode) }, "hyper-vpn").also { it.start() }
    }

    private fun loop(fd: ParcelFileDescriptor, mode: VpnMode) {
        val inp = FileInputStream(fd.fileDescriptor)
        val out = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(32767)
        try {
            while (alive) {
                val n = runCatching { inp.read(buf) }.getOrDefault(-1)
                if (n <= 0) continue
                val pkt = buf.copyOf(n)
                if (mode == VpnMode.BLACKHOLE) {
                    // 不转发 = 彻底断网；每包都写日志会把 UI 刷爆，只累加计数 + 前 5 条采样
                    VpnConfig.incBlocked()
                    if (VpnConfig.blocked.value <= 5) {
                        VpnConfig.note("丢弃 → ${DnsPacket.destIp(pkt)}")
                    }
                    continue
                }
                val q = DnsPacket.parse(pkt)
                if (q == null) {
                    // 路由进 tun 的非 DNS 包（例如 TCP/53）直接丢，不伪装成功
                    continue
                }
                val host = DnsPacket.qname(q.dns)?.first.orEmpty()
                if (VpnConfig.matches(host)) {
                    VpnConfig.note("⛔ 拦截 $host", blockedHit = true)
                    runCatching {
                        out.write(DnsPacket.response(pkt, q, DnsPacket.blocked(q)))
                        out.flush()
                    }
                } else {
                    val resp = forward(q.dns)
                    if (resp != null) {
                        runCatching {
                            out.write(DnsPacket.response(pkt, q, resp))
                            out.flush()
                        }
                    } else {
                        VpnConfig.note("⚠ 上游 DNS 无响应：$host")
                    }
                }
            }
        } catch (t: Throwable) {
            if (alive) VpnConfig.note("✗ VPN 循环异常：${t.javaClass.simpleName}: ${t.message}")
        } finally {
            runCatching { inp.close() }
            runCatching { out.close() }
        }
    }

    /** protect() 让这个 socket 走真实网络，否则它自己也会被路由进 tun 造成死循环 */
    private fun forward(dns: ByteArray): ByteArray? = runCatching {
        val s = DatagramSocket(0)
        if (!protect(s)) {
            s.close()
            return null
        }
        s.soTimeout = 3000
        val upstream = VpnConfig.upstream.trim().ifBlank { "223.5.5.5" }
        s.send(DatagramPacket(dns, dns.size, InetAddress.getByName(upstream), 53))
        val rb = ByteArray(4096)
        val rp = DatagramPacket(rb, rb.size)
        s.receive(rp)
        s.close()
        rb.copyOf(rp.length)
    }.onFailure { t ->
        Log.w(TAG, "upstream dns failed", t)
    }.getOrNull()

    private fun shutdown() {
        alive = false
        worker?.interrupt()
        worker = null
        runCatching { pfd?.close() }
        pfd = null
        VpnConfig.setRunning(false)
        VpnConfig.note("○ 已停止")
    }

    /** 用户在系统设置里撤销 VPN 授权，或别的 VPN 抢走槽位 */
    override fun onRevoke() {
        VpnConfig.note("○ 系统撤销了 VPN 授权（可能被其它 VPN 占用）")
        shutdown()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }
}
