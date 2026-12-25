package com.usageguard.data.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 事件详情权限用途说明：已知权限给具体用途，未知操作给通用说明且不丢失。 */
class PermissionPurposeTest {
    @Test
    fun `usage stats purpose explains what it is used for`() {
        assertEquals(
            "统计各应用的屏幕使用时长与启动情况，用于查看使用习惯。",
            opPurpose("GET_USAGE_STATS"),
        )
        assertEquals(opPurpose("GET_USAGE_STATS"), opPurpose("android:get_usage_stats"))
        assertEquals(opPurpose("GET_USAGE_STATS"), opPurpose("使用情况统计"))
    }

    @Test
    fun `newly split behavior ops and vendor ops have readable purposes`() {
        assertTrue(opPurpose("ACCESS_LOCAL_NETWORK").contains("局域网"))
        assertTrue(opPurpose("WAKE_LOCK").contains("后台"))
        assertTrue(opPurpose("VENDOR:MIUIOP").contains("厂商扩展"))
    }

    @Test
    fun `unknown op still gets a generic explanation`() {
        val text = opPurpose("android:some_brand_new_op")
        assertTrue(text.contains("系统操作"))
        assertTrue(text.length >= 15)
    }
}