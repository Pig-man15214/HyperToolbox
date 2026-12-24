package com.hyper.toolbox.core

/**
 * 极简 IPv4 / UDP / DNS 包处理，只服务于「本地 VPN 域名黑名单」。
 *
 * 不实现完整 tun2socks，也不转发 TCP：DNS 模式只把 10.10.0.1:53 这条路由
 * 导进 tun，命中黑名单就伪造 NXDOMAIN，未命中用 protect() 后的 DatagramSocket
 * 转发到上游 DNS 再回写。其余流量仍走真实网络，所以不占带宽、不影响网速。
 */
object DnsPacket {

    private fun u16(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun put16(b: ByteArray, o: Int, v: Int) {
        b[o] = ((v shr 8) and 0xFF).toByte()
        b[o + 1] = (v and 0xFF).toByte()
    }

    private fun ipChecksum(b: ByteArray, len: Int): Int {
        var sum = 0L
        var i = 0
        while (i + 1 < len) {
            sum += u16(b, i).toLong()
            i += 2
        }
        if (i < len) sum += (b[i].toInt() and 0xFF) shl 8
        while ((sum shr 16) > 0) sum = (sum and 0xFFFF) + (sum shr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }

    /** 解析 DNS question 里的 QNAME；返回 (域名, question 结束偏移，相对 dns payload 起点) */
    fun qname(dns: ByteArray): Pair<String, Int>? {
        if (dns.size < 16) return null
        var p = 12
        val sb = StringBuilder()
        var jumps = 0
        while (p < dns.size && jumps++ < 64) {
            val len = dns[p].toInt() and 0xFF
            if (len == 0) { p++; break }
            // 压缩指针：查询里一般不出现，遇到了就停
            if ((len and 0xC0) == 0xC0) return null
            if (len > 63 || p + 1 + len > dns.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (i in 1..len) {
                val c = dns[p + i].toInt() and 0xFF
                sb.append(if (c in 32..126) c.toChar() else '?')
            }
            p += 1 + len
        }
        // QTYPE(2) + QCLASS(2)
        val end = p + 4
        if (sb.isEmpty() || end > dns.size) return null
        return sb.toString() to end
    }

    data class Query(
        val ipHeaderLen: Int,
        val srcPort: Int,
        val dns: ByteArray,
        val questionEnd: Int
    )

    /** 只认 IPv4 + UDP + 目的端口 53，其余返回 null（交给上层丢弃） */
    fun parse(pkt: ByteArray): Query? = runCatching {
        if (pkt.size < 28) return null
        val ver = (pkt[0].toInt() and 0xFF) shr 4
        if (ver != 4) return null
        val ihl = (pkt[0].toInt() and 0x0F) * 4
        if (ihl < 20 || ihl + 8 > pkt.size) return null
        if ((pkt[9].toInt() and 0xFF) != 17) return null        // UDP
        val srcPort = u16(pkt, ihl)
        val dstPort = u16(pkt, ihl + 2)
        if (dstPort != 53) return null
        val udpLen = u16(pkt, ihl + 4)
        if (udpLen < 16) return null
        val dnsLen = minOf(udpLen - 8, pkt.size - ihl - 8)
        if (dnsLen < 12) return null
        val dns = pkt.copyOfRange(ihl + 8, ihl + 8 + dnsLen)
        val (_, end) = qname(dns) ?: return null
        Query(ihl, srcPort, dns, end)
    }.getOrNull()

    /** 命中黑名单：把原查询改写成 QR=1 / RA=1 / RCODE=3(NXDOMAIN)，只保留 question 段 */
    fun blocked(q: Query): ByteArray {
        val d = q.dns.copyOf(q.questionEnd)
        if (d.size >= 4) {
            d[2] = 0x81.toByte()   // QR=1, RD=1
            d[3] = 0x83.toByte()   // RA=1, NXDOMAIN
            put16(d, 6, 0)         // ANCOUNT
            put16(d, 8, 0)         // NSCOUNT
            put16(d, 10, 0)        // ARCOUNT（丢掉 EDNS0）
        }
        return d
    }

    /**
     * 把 DNS 载荷包回一个 IPv4/UDP 响应：源目的 IP 与端口互换，
     * 重算 IPv4 头校验和；UDP checksum 置 0（IPv4 下合法，表示不校验）。
     */
    fun response(pkt: ByteArray, q: Query, dns: ByteArray): ByteArray {
        val ihl = q.ipHeaderLen
        val total = ihl + 8 + dns.size
        val out = ByteArray(total)
        System.arraycopy(pkt, 0, out, 0, ihl)
        // 交换 IP：原 dst(16..19) → 新 src(12..15)，原 src(12..15) → 新 dst(16..19)
        System.arraycopy(pkt, 16, out, 12, 4)
        System.arraycopy(pkt, 12, out, 16, 4)
        put16(out, 2, total)
        put16(out, 4, 0x0000)          // ID 随便
        put16(out, 6, 0x0000)          // 不分片
        out[8] = 64                     // TTL
        out[9] = 17                     // UDP
        put16(out, 10, 0)
        put16(out, 10, ipChecksum(out, ihl))

        put16(out, ihl, 53)             // src port = DNS
        put16(out, ihl + 2, q.srcPort)  // dst port = 原查询源端口
        put16(out, ihl + 4, 8 + dns.size)
        put16(out, ihl + 6, 0)         // UDP checksum 0
        System.arraycopy(dns, 0, out, ihl + 8, dns.size)
        return out
    }

    /** 给黑洞模式用的简单描述：包的目标 IP */
    fun destIp(pkt: ByteArray): String = runCatching {
        if (pkt.size < 20) return "?"
        "${pkt[16].toInt() and 0xFF}.${pkt[17].toInt() and 0xFF}." +
            "${pkt[18].toInt() and 0xFF}.${pkt[19].toInt() and 0xFF}"
    }.getOrDefault("?")
}
