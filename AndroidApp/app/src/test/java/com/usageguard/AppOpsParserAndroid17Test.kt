package com.usageguard

import com.usageguard.data.source.AppOpsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Android 14+ / HyperOS（Android 17 实机 dumpsys appops）新格式解析。 */
class AppOpsParserAndroid17Test {

    private val zone = ZoneId.of("Asia/Shanghai")

    // 摘自已 Root 的 Android 17 实机 dump（2026-12-18），字段原样保留
    private val realDump = """
  Uid 1000:
    Package com.android.dynsystem:
      READ_EXTERNAL_STORAGE (default): 
        null=[
          Access: [pers-s] 2026-12-06 23:53:39.620 (-11d1h56m58s609ms)
        ]
      ACCESS_LOCAL_NETWORK (default): 
        null=[
          Access: [pers-s] 2026-12-16 09:26:03.747 (-1d16h24m34s482ms)
        ]
    Package com.example.app:
      FINE_LOCATION (default): 
        null=[
          Access: [fg-s] 2026-12-18 01:49:00.777 (-1m37s452ms)
          Access: [bg-s] 2026-12-18 00:30:11.123 (-1h56m27s106ms)
          Access: [cch-s] 2026-12-17 22:28:32.759 (-3h22m5s470ms)
          Access: [pers-s] 2026-12-17 07:29:10.251 (-18h21m27s978ms) duration=+378ms
        ]
      CAMERA (default): 
        null=[
          Access: [fgsvc-s] 2026-12-18 01:10:05.500 (-38m32s729ms)
        ]
""".trimIndent()

    @Test
    fun parsesAndroid17RealFormat() {
        val events = AppOpsParser.parse(realDump, zone)
        assertEquals(7, events.size)

        val byOp = events.groupBy { it.op to it.pkg }
        // READ_EXTERNAL_STORAGE ×1, ACCESS_LOCAL_NETWORK ×1, FINE_LOCATION ×4, CAMERA ×1
        assertEquals(1, byOp.getValue("READ_EXTERNAL_STORAGE" to "com.android.dynsystem").size)
        assertEquals(4, byOp.getValue("FINE_LOCATION" to "com.example.app").size)
        assertEquals(1, byOp.getValue("CAMERA" to "com.example.app").size)
    }

    @Test
    fun foregroundFlagFromBracketTag() {
        val events = AppOpsParser.parse(realDump, zone)
        val loc = events.filter { it.op == "FINE_LOCATION" }.associateBy { it.timestamp }

        // fg-s → 前台
        assertTrue(loc.values.any { it.foreground })
        // bg-s / cch-s / pers-s → 后台
        assertFalse(loc.values.filter { !it.foreground }.isEmpty())
        assertEquals(3, loc.values.count { !it.foreground })
        // fgsvc-s（前台服务）按后台处理
        val cam = events.first { it.op == "CAMERA" }
        assertFalse(cam.foreground)
    }

    @Test
    fun oldFormatStillWorks() {
        val old = """
    PKG com.legacy.app:
      OPSTR_CAMERA:
        Access: 2024-05-06 08:12:33 (foreground)
        Access: 2024-05-06 09:30:00.500 (background)
""".trimIndent()
        val events = AppOpsParser.parse(old, zone)
        assertEquals(2, events.size)
        assertTrue(events[0].foreground)
        assertFalse(events[1].foreground)
        assertEquals("CAMERA", events[0].op)
        assertEquals("com.legacy.app", events[0].pkg)
    }
}
