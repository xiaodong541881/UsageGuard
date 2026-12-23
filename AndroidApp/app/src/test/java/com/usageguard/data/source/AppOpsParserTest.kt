package com.usageguard.data.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class AppOpsParserTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private val dump = """
        Uid 10001:
          PKG com.unknown.app:
            OPSTR_FINE_LOCATION:
              access: 2024-05-06 08:12:33 (foreground)
              access: 2024-05-06 08:20:10.123 (background)
            OPSTR_READ_CONTACTS:
              time=1714975953000 (bg)
              time=1714975953
          PKG com.other.app:
            OPSTR_CAMERA:
              access: 2024-05-06T23:59:59 (fg)
    """.trimIndent()

    @Test
    fun `parses both time formats with fg bg flags`() {
        val events = AppOpsParser.parse(dump, zone)
        assertEquals(5, events.size)

        val e0 = events[0]
        assertEquals("com.unknown.app", e0.pkg)
        assertEquals("FINE_LOCATION", e0.op)
        assertTrue(e0.foreground)
        assertEquals(
            LocalDateTime.of(2024, 5, 6, 8, 12, 33).atZone(zone).toInstant().toEpochMilli(),
            e0.timestamp
        )

        val e1 = events[1]
        assertFalse(e1.foreground)

        val e2 = events[2]
        assertEquals("READ_CONTACTS", e2.op)
        assertEquals(1714975953000L, e2.timestamp)
        assertFalse(e2.foreground)

        val e3 = events[3]
        assertEquals(1714975953000L, e3.timestamp) // 10 位秒级 → 毫秒

        val e4 = events[4]
        assertEquals("com.other.app", e4.pkg)
        assertEquals("CAMERA", e4.op)
        assertTrue(e4.foreground)
    }

    @Test
    fun `ignores lines without pkg or op context`() {
        val events = AppOpsParser.parse(
            "some unrelated header\n  access: 2024-05-06 08:12:33 (foreground)\n", zone
        )
        assertTrue(events.isEmpty())
    }

    @Test
    fun `opLabel maps to chinese`() {
        assertEquals("定位", AppOpsParser.opLabel("FINE_LOCATION"))
        assertEquals("定位", AppOpsParser.opLabel("COARSE_LOCATION"))
        assertEquals("定位", AppOpsParser.opLabel("ACCESS_BACKGROUND_LOCATION"))
        assertEquals("相机", AppOpsParser.opLabel("CAMERA"))
        assertEquals("麦克风", AppOpsParser.opLabel("RECORD_AUDIO"))
        assertEquals("通讯录", AppOpsParser.opLabel("READ_CONTACTS"))
        assertEquals("短信", AppOpsParser.opLabel("READ_SMS"))
        assertEquals("短信", AppOpsParser.opLabel("RECEIVE_SMS"))
        assertEquals("短信", AppOpsParser.opLabel("SEND_SMS"))
        assertEquals("设备信息(电话)", AppOpsParser.opLabel("READ_PHONE_STATE"))
        assertEquals("通话记录", AppOpsParser.opLabel("READ_CALL_LOG"))
        assertEquals("UNKNOWN_OP", AppOpsParser.opLabel("UNKNOWN_OP"))
        // 揪咪探针实时事件使用 appops 全名（android: 前缀），同样要映射为中文
        assertEquals("定位", AppOpsParser.opLabel("android:fine_location"))
        assertEquals("麦克风", AppOpsParser.opLabel("android:record_audio"))
        assertEquals("附近设备扫描", AppOpsParser.opLabel("android:bluetooth_scan"))
        assertEquals("蓝牙连接", AppOpsParser.opLabel("android:bluetooth_connect"))
        assertEquals("使用情况访问", AppOpsParser.opLabel("android:get_usage_stats"))
        assertEquals("设备信息(电话)", AppOpsParser.opLabel("android:use_icc_auth_with_device_identifier"))
    }
}
