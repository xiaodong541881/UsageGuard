package com.usageguard.ui.screens

import com.usageguard.data.repo.BEHAVIOR_CATEGORIES
import com.usageguard.data.repo.EventLogRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryViewLogicTest {

    private fun event(pkg: String, op: String, ts: Long, fg: Boolean = true) = EventLogRow(
        type = "permission",
        ts = ts,
        pkg = pkg,
        label = pkg,
        op = op,
        detail = op,
        foreground = fg,
    )

    @Test
    fun `empty rows still returns all 21 categories in fixed order`() {
        val rows = buildCategoryViewRows(emptyList())
        assertEquals(21, rows.size)
        assertEquals(BEHAVIOR_CATEGORIES, rows.map { it.cat })
        assertTrue(rows.all { it.total == 0 && it.apps == 0 && it.bg == 0 && it.lastTs == 0L })
    }

    @Test
    fun `active categories sort by total desc and zero categories follow fixed order`() {
        val rows = buildCategoryViewRows(
            listOf(
                event("com.a", "android:read_sms", 10L),
                event("com.b", "android:read_sms", 20L, fg = false),
                event("com.a", "android:system_alert_window", 30L),
                event("com.a", "android:system_alert_window", 40L),
                event("com.c", "android:system_alert_window", 50L, fg = false),
                event("com.a", "android:fine_location", 60L),
            )
        )
        assertEquals(21, rows.size)
        assertEquals(listOf("悬浮窗与安装", "短信", "定位"), rows.take(3).map { it.cat })
        assertEquals(listOf(3, 2, 1), rows.take(3).map { it.total })
        assertEquals(2, rows[0].apps)
        assertEquals(1, rows[0].bg)
        assertEquals(50L, rows[0].lastTs)
        assertEquals(listOf("短信", "定位"), rows.take(3).drop(1).map { it.cat })
        // 0 次类别全部排在后面，并保持 BEHAVIOR_CATEGORIES 固定顺序
        val expectedZeros = BEHAVIOR_CATEGORIES - setOf("悬浮窗与安装", "短信", "定位")
        assertEquals(expectedZeros, rows.drop(3).map { it.cat })
        assertTrue(rows.drop(3).all { it.total == 0 })
    }

    @Test
    fun `search matches readable label or package ignoring case`() {
        assertTrue(categoryQueryMatches("微信", "com.tencent.mm", ""))
        assertTrue(categoryQueryMatches("微信", "com.tencent.mm", "  "))
        assertTrue(categoryQueryMatches("微信", "com.tencent.mm", "微"))
        assertTrue(categoryQueryMatches("微信", "com.tencent.mm", "TENCENT"))
        assertTrue(categoryQueryMatches("Application Store", "com.xiaomi.market", "store"))
        assertFalse(categoryQueryMatches("微信", "com.tencent.mm", "应用商店"))
    }
}