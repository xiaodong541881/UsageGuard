package com.usageguard.monitor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 已知数据收集平台（追踪器）IP 网段规则。 */
data class TrackerRule(val name: String, val cidrs: List<Cidr>)

/** CIDR 网段（IPv4/IPv6 均可）。 */
class Cidr private constructor(
    private val baseIpv4: Long?,
    private val baseIpv6: ByteArray?,
    private val prefixLen: Int,
) {
    /** IPv4 匹配：把输入 IP 与掩码对齐后与网段基址比较。 */
    fun matches(ipv4: Long): Boolean {
        val base = baseIpv4 ?: return false
        val mask = if (prefixLen == 0) 0L else (-1L shl (32 - prefixLen)) and 0xFFFF_FFFFL
        return (ipv4 and mask) == (base and mask)
    }

    /** IPv6 匹配：比较前 prefixLen 位。 */
    fun matches(ipv6: ByteArray): Boolean {
        val base = baseIpv6 ?: return false
        if (ipv6.size != 16 || base.size != 16) return false
        val fullBytes = prefixLen / 8
        val remBits = prefixLen % 8
        for (i in 0 until fullBytes) {
            if (ipv6[i] != base[i]) return false
        }
        if (remBits > 0) {
            val mask = (0xFF shl (8 - remBits)) and 0xFF
            if ((ipv6[fullBytes].toInt() and mask) != (base[fullBytes].toInt() and mask)) return false
        }
        return true
    }

    companion object {
        /** 解析 "a.b.c.d/n" 或 IPv6 "x:x::y/n"。 */
        fun parse(spec: String): Cidr? {
            val idx = spec.indexOf('/')
            if (idx <= 0) return null
            val addr = spec.substring(0, idx)
            val prefix = spec.substring(idx + 1).toIntOrNull() ?: return null
            if (prefix < 0 || prefix > 128) return null
            val ipv4 = parseIpv4(addr)
            if (ipv4 != null) {
                if (prefix > 32) return null
                return Cidr(ipv4, null, prefix)
            }
            val ipv6 = parseIpv6(addr) ?: return null
            return Cidr(null, ipv6, prefix)
        }

        fun parseIpv4(s: String): Long? {
            val parts = s.split('.')
            if (parts.size != 4) return null
            var value = 0L
            for (p in parts) {
                val n = p.toIntOrNull() ?: return null
                if (n < 0 || n > 255) return null
                value = (value shl 8) or n.toLong()
            }
            return value
        }

        /** 解析 IPv6（含 :: 压缩）为 16 字节。 */
        fun parseIpv6(s: String): ByteArray? {
            if (s.isEmpty() || s.contains('%')) return null
            val dc = s.indexOf("::")
            val left = if (dc >= 0) s.substring(0, dc) else s
            val right = if (dc >= 0) s.substring(dc + 2) else ""

            fun parseGroups(t: String): IntArray? {
                if (t.isEmpty()) return intArrayOf()
                val gs = t.split(':')
                val out = IntArray(gs.size)
                for ((i, g) in gs.withIndex()) {
                    if (g.length > 4) return null
                    out[i] = g.toIntOrNull(16) ?: return null
                }
                return out
            }

            val l = parseGroups(left) ?: return null
            val r = parseGroups(right) ?: return null
            val total = l.size + r.size
            val zeros = 16 - total
            if (zeros < 0) return null
            if (dc < 0 && zeros != 0) return null
            val bytes = ByteArray(16)
            var idx = 0
            for (v in l) {
                bytes[idx++] = ((v shr 8) and 0xFF).toByte()
                bytes[idx++] = (v and 0xFF).toByte()
            }
            idx = 16 - r.size * 2
            for (v in r) {
                bytes[idx++] = ((v shr 8) and 0xFF).toByte()
                bytes[idx++] = (v and 0xFF).toByte()
            }
            return bytes
        }
    }
}

/** 追踪器规则集：给定 IP 返回匹配的平台名称（未命中返回 null）。 */
class TrackerRules(private val rules: List<TrackerRule>) {

    fun match(addr: String): String? {
        val ipv4 = Cidr.parseIpv4(addr)
        if (ipv4 != null) {
            for (r in rules) for (c in r.cidrs) if (c.matches(ipv4)) return r.name
            return null
        }
        val ipv6 = Cidr.parseIpv6(addr) ?: return null
        for (r in rules) for (c in r.cidrs) if (c.matches(ipv6)) return r.name
        return null
    }

    companion object {
        /** 从 JSON 文本构建（assets/trackers.json 的格式）。 */
        fun parse(json: String): TrackerRules {
            val obj = JSONObject(json)
            val arr = obj.optJSONArray("rules") ?: JSONArray()
            val rules = mutableListOf<TrackerRule>()
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                val name = r.optString("name")
                if (name.isEmpty()) continue
                val nets = r.optJSONArray("nets") ?: continue
                val cidrs = mutableListOf<Cidr>()
                for (j in 0 until nets.length()) {
                    Cidr.parse(nets.getString(j))?.let { cidrs.add(it) }
                }
                if (cidrs.isNotEmpty()) rules.add(TrackerRule(name, cidrs))
            }
            return TrackerRules(rules)
        }

        /** 从 assets 加载；失败返回空规则集。 */
        fun load(context: Context): TrackerRules {
            return try {
                context.assets.open("trackers.json").bufferedReader().use { parse(it.readText()) }
            } catch (_: Exception) {
                TrackerRules(emptyList())
            }
        }
    }
}
