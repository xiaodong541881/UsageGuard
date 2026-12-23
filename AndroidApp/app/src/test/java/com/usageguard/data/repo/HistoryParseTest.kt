package com.usageguard.data.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryParseTest {

    private val json = """
        [
          {"from":1797000000000,"to":1797003600000,"ops":[
            {"uid":10295,"pkg":"com.tencent.mm","op":"android:fine_location","fg":2,"bg":8,"fgRejected":0,"bgRejected":1,"durationMs":120000},
            {"uid":10295,"pkg":"com.tencent.mm","op":"android:fine_location","fg":1,"bg":0,"fgRejected":0,"bgRejected":0,"durationMs":30000},
            {"uid":1000,"pkg":"com.android.phone","op":"android:use_icc_auth_with_device_identifier","fg":0,"bg":4,"fgRejected":0,"bgRejected":0,"durationMs":40000},
            {"uid":10123,"pkg":"","op":"android:camera","fg":1,"bg":0,"fgRejected":0,"bgRejected":0,"durationMs":0}
          ]},
          {"from":1797003600000,"to":1797007200000,"ops":[]}
        ]
    """.trimIndent()

    @Test
    fun parsesSlotsAndOps() {
        val slots = parseHistoricalOps(json)
        assertEquals(2, slots.size)
        val first = slots[0]
        assertEquals(1797000000000L, first.from)
        assertEquals(1797003600000L, first.to)
        // 第 4 行 pkg 为空 → 跳过；第 2 槽无 ops
        assertEquals(3, first.ops.size)
        assertEquals("com.tencent.mm", first.ops[0].pkg)
        assertEquals("FINE_LOCATION", first.ops[0].shortOp)
        assertEquals(2, first.ops[0].fg)
        assertEquals(1, first.ops[0].bgRejected)
        assertTrue(slots[1].ops.isEmpty())
    }

    @Test
    fun aggregatesDuplicateOpsPerPkg() {
        val slot = parseHistoricalOps(json)[0]
        val agg = aggregateSlotOps(slot)
        // 微信 fine_location 两行合并：fg=3、bg=8、bgRejected=1、duration 取最大
        val wechat = agg.first { it.pkg == "com.tencent.mm" }
        assertEquals("FINE_LOCATION", wechat.shortOp)
        assertEquals(3, wechat.fg)
        assertEquals(8, wechat.bg)
        assertEquals(1, wechat.bgRejected)
        assertEquals(120000L, wechat.durationMs)
        assertEquals(2, agg.size) // 微信合并为 1 行 + 电话 1 行
    }

    @Test
    fun rejectsBadInput() {
        assertTrue(parseHistoricalOps("not json").isEmpty())
        assertTrue(parseHistoricalOps("[]").isEmpty())
        assertTrue(parseHistoricalOps("""[{"from":1,"to":2}]""").isEmpty())
    }
}
