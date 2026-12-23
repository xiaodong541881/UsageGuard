package com.usageguard.monitor

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 探针 kind:"net" 事件解析（ConnectionWatcher schema）→ NetEvent 行。 */
class NetEventParseTest {

    private fun obj(vararg pairs: Pair<String, Any>): JSONObject {
        val o = JSONObject()
        pairs.forEach { (k, v) -> o.put(k, v) }
        return o
    }

    @Test
    fun `parses net event with full schema`() {
        val arr = JSONArray().apply {
            put(obj("kind" to "net", "uid" to 10083, "proto" to "tcp", "addr" to "140.82.121.6",
                "port" to 443, "state" to "top", "t" to 1000L, "end" to 9000L))
        }
        val rows = parseNetRows(arr)
        assertEquals(1, rows.size)
        val r = rows[0]
        assertEquals("uid:10083", r.pkg)          // 占位，入库前由仓库解析
        assertEquals("140.82.121.6", r.remoteAddr)
        assertEquals(443, r.port)
        assertEquals("tcp", r.proto)
        assertEquals(1000L, r.startTime)
        assertEquals(9000L, r.endTime)
        assertTrue(r.foreground)                  // state=top → 前台
    }

    @Test
    fun `skips non net and malformed entries`() {
        val arr = JSONArray().apply {
            put(obj("kind" to "access", "pkg" to "com.a", "op" to "CAMERA", "t" to 1L))
            put(obj("kind" to "net", "uid" to -1, "addr" to "1.2.3.4", "port" to 80, "t" to 1L))       // uid 非法
            put(obj("kind" to "net", "uid" to 10001, "addr" to "", "port" to 80, "t" to 1L))          // addr 空
            put(obj("kind" to "net", "uid" to 10001, "addr" to "1.2.3.4", "port" to 0, "t" to 1L))    // port 非法
            put(obj("kind" to "net", "uid" to 10001, "addr" to "1.2.3.4", "port" to 80, "t" to 0L))   // t 非法
            put(obj("kind" to "net", "uid" to 10001, "addr" to "1.2.3.4", "port" to 80, "t" to 5L))   // 合法
        }
        val rows = parseNetRows(arr)
        assertEquals(1, rows.size)
        assertEquals(5L, rows[0].startTime)
    }

    @Test
    fun `defaults proto to tcp and endTime to t`() {
        val arr = JSONArray().apply {
            put(obj("kind" to "net", "uid" to 1000, "addr" to "8.8.8.8", "port" to 53,
                "state" to "bg", "t" to 2L))
        }
        val rows = parseNetRows(arr)
        assertEquals("tcp", rows[0].proto)        // proto 缺失兜底
        assertFalse(rows[0].foreground)           // state=bg → 后台
        assertEquals("uid:1000", rows[0].pkg)
        assertEquals(2L, rows[0].endTime)         // 无 end 时兜底为 t
    }
}
