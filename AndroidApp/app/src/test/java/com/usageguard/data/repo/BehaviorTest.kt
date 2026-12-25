package com.usageguard.data.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BehaviorTest {

    @Test
    fun `behaviorCategory maps android prefixed ops to labels`() {
        assertEquals("定位", behaviorCategory("android:fine_location"))
        assertEquals("定位", behaviorCategory("android:coarse_location"))
        assertEquals("摄像头", behaviorCategory("android:camera"))
        assertEquals("麦克风", behaviorCategory("android:record_audio"))
        assertEquals("通讯录", behaviorCategory("android:read_contacts"))
        assertEquals("短信", behaviorCategory("android:read_sms"))
        assertEquals("通话记录", behaviorCategory("android:read_call_log"))
        assertEquals("电话", behaviorCategory("android:read_phone_state"))
        assertEquals("电话", behaviorCategory("android:read_phone_numbers"))
        assertEquals("日历", behaviorCategory("android:read_calendar"))
        assertEquals("剪贴板", behaviorCategory("android:read_clipboard"))
        assertEquals("账户", behaviorCategory("android:get_accounts"))
        assertEquals("设备标识", behaviorCategory("android:use_icc_auth_with_device_identifier"))
        assertEquals("摄像头", behaviorCategory("android:phone_call_camera"))
        assertEquals("麦克风", behaviorCategory("android:record_audio_output"))
        assertEquals("短信", behaviorCategory("android:receive_wap_push"))
        assertEquals("电话", behaviorCategory("android:process_outgoing_calls"))
        assertEquals("照片与视频", behaviorCategory("android:read_media_images"))
        assertEquals("照片与视频", behaviorCategory("android:read_media_visual_user_selected"))
        assertEquals("音频", behaviorCategory("android:read_media_audio"))
        assertEquals("文件与存储", behaviorCategory("android:read_external_storage"))
        assertEquals("文件与存储", behaviorCategory("android:manage_external_storage"))
        assertEquals("附近设备", behaviorCategory("android:wifi_scan"))
        assertEquals("附近设备", behaviorCategory("android:bluetooth_connect"))
        assertEquals("身体与运动", behaviorCategory("android:activity_recognition"))
        assertEquals("使用情况", behaviorCategory("android:get_usage_stats"))
        assertEquals("通知与无障碍", behaviorCategory("android:access_accessibility"))
        assertEquals("悬浮窗与安装", behaviorCategory("android:system_alert_window"))
        assertEquals("悬浮窗与安装", behaviorCategory("android:request_install_packages"))
        assertEquals("VPN", behaviorCategory("android:activate_vpn"))
    }

    @Test
    fun `behaviorCategory handles short names and unknown ops`() {
        assertEquals("定位", behaviorCategory("FINE_LOCATION"))
        assertEquals("附近设备", behaviorCategory("android:bluetooth_scan"))
        assertEquals("其他", behaviorCategory("VIBRATE"))
        // 拆分后的三类行为分类
        assertEquals("本地网络", behaviorCategory("android:access_local_network"))
        assertEquals("后台与唤醒", behaviorCategory("android:wake_lock"))
        assertEquals("后台与唤醒", behaviorCategory("android:start_foreground"))
        assertEquals("系统扩展", behaviorCategory("VENDOR:MIUIOP"))
        assertEquals("其他", behaviorCategory("android:some_unknown_op"))
        assertEquals(24, BEHAVIOR_CATEGORIES.size)
    }

    @Test
    fun `groupByBehavior orders fixed categories with time-desc rows`() {
        val rows = listOf(
            row("com.a", "android:read_contacts", 100L),
            row("com.a", "android:fine_location", 200L),
            row("com.a", "android:system_alert_window", 300L),
            row("com.b", "android:record_audio", 50L),
        )
        val groups = groupByBehavior(rows)
        // 固定顺序：定位/摄像头/麦克风/通讯录/…/悬浮窗与安装/…/其他
        assertEquals("定位", groups[0].category)
        assertEquals(1, groups[0].rows.size)
        assertEquals("麦克风", groups[1].category)
        assertEquals("通讯录", groups[2].category)
        assertEquals("悬浮窗与安装", groups[3].category)
        assertEquals(listOf(300L), groups[3].rows.map { it.timestamp })
    }

    @Test
    fun `groupByBehavior drops empty categories`() {
        val groups = groupByBehavior(listOf(row("com.a", "android:read_contacts", 100L)))
        assertEquals(1, groups.size)
        assertEquals("通讯录", groups[0].category)
    }

    @Test
    fun `sensitivePermLabel maps known permission to label`() {
        assertEquals("定位", sensitivePermLabel("android.permission.ACCESS_FINE_LOCATION"))
        assertEquals("相机", sensitivePermLabel("android.permission.CAMERA"))
        assertEquals("通讯录", sensitivePermLabel("android.permission.READ_CONTACTS"))
        assertEquals("短信", sensitivePermLabel("android.permission.READ_SMS"))
        assertEquals("通话记录", sensitivePermLabel("android.permission.READ_CALL_LOG"))
        assertEquals("麦克风", sensitivePermLabel("android.permission.RECORD_AUDIO"))
        assertEquals("所有文件", sensitivePermLabel("android.permission.MANAGE_EXTERNAL_STORAGE"))
        assertNull(sensitivePermLabel("android.permission.INTERNET"))
        assertNull(sensitivePermLabel("android.permission.VIBRATE"))
    }

    private fun row(pkg: String, op: String, timestamp: Long): PermissionRecordRow =
        PermissionRecordRow(pkg = pkg, label = pkg, op = op, permLabel = op, timestamp = timestamp, foreground = true)
}
