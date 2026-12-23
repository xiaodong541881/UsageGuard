package com.usageguard.monitor

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TrackerRulesTest {

    @Test
    fun `parse loads rules from json`() {
        val rules = TrackerRules.parse(JSON)
        assertNotNull(rules)
    }

    @Test
    fun `ipv4 inside google segment matches`() {
        val rules = TrackerRules.parse(JSON)
        // 142.250.0.1（142.250.0.0/15 内）
        assertEquals("Google 数据平台", rules.match("142.250.0.1"))
        // 172.217.6.1（172.217.0.0/16 内）
        assertEquals("Google 数据平台", rules.match("172.217.6.1"))
    }

    @Test
    fun `ipv4 outside any segment is null`() {
        val rules = TrackerRules.parse(JSON)
        assertNull(rules.match("8.8.8.8"))
        assertNull(rules.match("110.242.68.66"))
        assertNull(rules.match("127.0.0.1"))
    }

    @Test
    fun `meta and twitter segments match`() {
        val rules = TrackerRules.parse(JSON)
        assertEquals("Meta（脸书）", rules.match("157.240.10.1"))
        assertEquals("Meta（脸书）", rules.match("69.171.230.1"))
        assertEquals("X（推特）", rules.match("104.244.42.1"))
    }

    @Test
    fun `ipv6 matches`() {
        val rules = TrackerRules.parse(JSON)
        assertEquals("Google 数据平台", rules.match("2001:4860:4860::8888"))
        assertNull(rules.match("240e:390:5c00:0:0:0:0:1"))
    }

    @Test
    fun `cidr boundary respects prefix length`() {
        // 142.251.255.255 在 142.250.0.0/15 内（第 16 位可变）
        assertNotNull(Cidr.parse("142.250.0.0/15"))
        // 142.249.255.255 不在 142.250.0.0/15 内
        val rules = TrackerRules(
            listOf(TrackerRule("g", listOf(Cidr.parse("142.250.0.0/15")!!)))
        )
        assertNull(rules.match("142.249.255.255"))
        assertNotNull(rules.match("142.251.255.255"))
    }

    @Test
    fun `ipv6 parser handles compressed forms`() {
        val r1 = Cidr.parseIpv6("::1")
        assertEquals(16, r1!!.size)
        assertEquals(1.toByte(), r1[15])

        val r2 = Cidr.parseIpv6("2001:4860:4860::8888")
        assertEquals(16, r2!!.size)
        assertEquals(0x48.toByte(), r2[4])
        assertEquals(0x88.toByte(), r2[15])

        val r3 = Cidr.parseIpv6("fe80::")
        assertEquals(16, r3!!.size)
        assertEquals(0xfe.toByte(), r3[0])
        assertEquals(0x80.toByte(), r3[1])
        assertEquals(0.toByte(), r3[14])

        assertNull(Cidr.parseIpv6("2001:4860"))
        assertNull(Cidr.parseIpv6("not-an-ip"))
    }

    @Test
    fun `load from assets returns rules`() {
        // Robolectric 提供 Context，assets 应有 trackers.json
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val rules = TrackerRules.load(ctx)
        assertTrue(rules.match("142.250.0.1") != null)
    }

    companion object {
        private val JSON = """
            {"rules":[
              {"name":"Google 数据平台","nets":["142.250.0.0/15","172.217.0.0/16","172.253.0.0/16","216.58.192.0/19","74.125.0.0/16","2001:4860::/32"]},
              {"name":"Meta（脸书）","nets":["157.240.0.0/16","69.171.224.0/19","31.13.24.0/21","179.60.192.0/22"]},
              {"name":"X（推特）","nets":["104.244.42.0/24","199.59.148.0/22"]}
            ]}
        """
    }

    // ---- v1.5.0：国内数据平台网段扩充 ----

    @Test
    fun `domestic platforms matched from assets`() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val rules = TrackerRules.load(ctx)
        assertEquals("腾讯数据平台", rules.match("119.28.0.1"))
        assertEquals("腾讯数据平台", rules.match("162.14.1.1"))
        assertEquals("百度数据平台", rules.match("180.76.3.15"))
        assertEquals("百度数据平台", rules.match("202.108.22.5"))
        assertEquals("阿里云数据平台", rules.match("47.100.10.10"))
        assertEquals("阿里云数据平台", rules.match("140.205.1.1"))
        assertEquals("快手数据平台", rules.match("140.207.1.1"))
        assertEquals("美团数据平台", rules.match("118.31.1.1"))
        assertEquals("京东数据平台", rules.match("101.226.1.1"))
        assertEquals("网易数据平台", rules.match("221.229.1.1"))
        assertNull(rules.match("8.8.8.8"))
        assertNull(rules.match("114.114.114.114"))
    }
}
