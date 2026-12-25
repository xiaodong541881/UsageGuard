package com.usageguard.monitor

import com.usageguard.data.repo.BEHAVIOR_CATEGORIES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryOpsTest {

    @Test
    fun `all categories non-empty and disjoint`() {
        val all = categoryOpsShort.values.flatten()
        assertTrue(categoryOpsShort.isNotEmpty())
        for (ops in categoryOpsShort.values) {
            assertTrue("类别应有权限", ops.isNotEmpty())
        }
        assertEquals("权限不应跨类别重复", all.size, all.distinct().size)
    }

    @Test
    fun `ALL_OPS_SHORT covers every category op exactly once`() {
        val all = categoryOpsShort.values.flatten()
        assertEquals("ALL_OPS_SHORT 应覆盖全部类别权限", all.sorted(), ALL_OPS_SHORT.sorted())
        assertEquals("ALL_OPS_SHORT 不应重复", ALL_OPS_SHORT.size, ALL_OPS_SHORT.distinct().size)
    }

    @Test
    fun `known ops have chinese labels and unknown falls back`() {
        assertEquals("精确定位", opShortLabel("FINE_LOCATION"))
        assertEquals("麦克风录音", opShortLabel("RECORD_AUDIO"))
        assertEquals("悬浮窗", opShortLabel("SYSTEM_ALERT_WINDOW"))
        assertEquals("其他权限", opShortLabel("NOT_A_REAL_OP"))
        assertEquals("获取音频焦点", opShortLabel("TAKE_AUDIO_FOCUS"))
        assertEquals("控制音频", opShortLabel("CONTROL_AUDIO"))
        assertEquals("振动", opShortLabel("VIBRATE"))
        assertEquals("保持唤醒", opShortLabel("WAKE_LOCK"))
        assertEquals("访问本地网络", opShortLabel("ACCESS_LOCAL_NETWORK"))
        assertEquals("启动前台服务", opShortLabel("START_FOREGROUND"))
        assertEquals("安装未知应用", opShortLabel("REQUEST_INSTALL_PACKAGES"))
        assertEquals("读取 Wi-Fi 信息", opShortLabel("READ_WIFI_INFO"))
        assertEquals("定位更新", opShortLabel("LOCATION_UPDATE"))
    }

    @Test
    fun `opShortLabel normalizes appops full names`() {
        assertEquals("精确定位", opShortLabel("android:fine_location"))
        assertEquals("读取短信", opShortLabel("android:read_sms"))
        assertEquals("获取音频焦点", opShortLabel("android:take_audio_focus"))
        assertEquals("其他权限", opShortLabel("android:not_a_real_op"))
    }

    @Test
    fun `every op has a non-blank label`() {
        for (op in ALL_OPS_SHORT) {
            assertFalse("op $op 应有标签", opShortLabel(op).isBlank())
        }
    }

    @Test
    fun `privacy sensitive categories are present`() {
        for (cat in listOf(
            "定位", "摄像头", "麦克风", "通讯录", "短信", "通话记录", "电话", "日历",
            "剪贴板", "账户", "照片与视频", "音频", "文件与存储", "设备标识", "附近设备",
            "身体与运动", "使用情况", "通知与无障碍", "悬浮窗与安装", "VPN",
        )) {
            assertTrue("缺少类别 $cat", categoryOpsShort.containsKey(cat))
        }
    }

    @Test
    fun `category ops cover all behavior categories except fallback other`() {
        assertEquals(24, BEHAVIOR_CATEGORIES.size)
        assertEquals(20, categoryOpsShort.size)
        // 权限管理用的 20 类固定顺序全部保留在行为分类中，新增的三类行为分类不反向污染权限管理分类
        assertEquals(BEHAVIOR_CATEGORIES.filter { it in categoryOpsShort.keys }, categoryOpsShort.keys.toList())
        assertEquals(listOf("SYSTEM_ALERT_WINDOW", "REQUEST_INSTALL_PACKAGES"), categoryOpsShort["悬浮窗与安装"])
        assertEquals(listOf("READ_MEDIA_AUDIO"), categoryOpsShort["音频"])
        assertEquals(listOf("READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE"), categoryOpsShort["文件与存储"])
        assertEquals(listOf("GET_USAGE_STATS"), categoryOpsShort["使用情况"])
        assertEquals(listOf("ACTIVATE_VPN"), categoryOpsShort["VPN"])
    }
}
