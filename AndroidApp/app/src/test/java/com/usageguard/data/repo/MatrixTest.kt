package com.usageguard.data.repo

import org.junit.Assert.assertEquals
import org.junit.Test

/** v1.4.0 批次 2：隐私仪表盘矩阵的纯函数（labelCategory / matrixApps）。 */
class MatrixTest {

    @Test
    fun `label category maps chinese permission labels`() {
        assertEquals("定位", labelCategory("精确定位"))
        assertEquals("定位", labelCategory("模糊位置"))
        assertEquals("摄像头", labelCategory("相机"))
        assertEquals("摄像头", labelCategory("摄像头"))
        assertEquals("麦克风", labelCategory("录音"))
        assertEquals("麦克风", labelCategory("麦克风"))
        assertEquals("通讯录", labelCategory("通讯录"))
        assertEquals("短信", labelCategory("短信"))
        assertEquals("短信", labelCategory("彩信"))
        assertEquals("通话记录", labelCategory("通话记录"))
        assertEquals("电话", labelCategory("电话"))
        assertEquals("日历", labelCategory("日历"))
        assertEquals("剪贴板", labelCategory("剪贴板"))
        assertEquals("账户", labelCategory("账户"))
        assertEquals("照片与视频", labelCategory("照片和视频"))
        assertEquals("音频", labelCategory("音频"))
        assertEquals("文件与存储", labelCategory("存储"))
        assertEquals("文件与存储", labelCategory("所有文件"))
        assertEquals("设备标识", labelCategory("设备标识"))
        assertEquals("附近设备", labelCategory("Wi-Fi 信息"))
        assertEquals("附近设备", labelCategory("蓝牙"))
        assertEquals("身体与运动", labelCategory("身体传感器"))
        assertEquals("使用情况", labelCategory("使用情况"))
        assertEquals("通知与无障碍", labelCategory("通知"))
        assertEquals("通知与无障碍", labelCategory("无障碍"))
        assertEquals("悬浮窗与安装", labelCategory("悬浮窗"))
        assertEquals("悬浮窗与安装", labelCategory("安装未知应用"))
        assertEquals("VPN", labelCategory("VPN"))
        assertEquals("其他", labelCategory("其他权限"))
    }

    @Test
    fun `matrix apps unions grants disabled and apps dedup sorted`() {
        val grants = listOf(
            PermGrantRow("com.b", "应用B", listOf("相机")),
            PermGrantRow("com.a", "应用A", listOf("麦克风")),
        )
        val disabled = listOf("com.c", "com.a")
        val apps = listOf("com.b", "com.d")
        assertEquals(listOf("com.a", "com.b", "com.c", "com.d"), matrixApps(grants, disabled, apps))
    }

    @Test
    fun `matrix apps empty inputs`() {
        assertEquals(emptyList<String>(), matrixApps(emptyList(), emptyList(), emptyList()))
        assertEquals(listOf("com.x"), matrixApps(emptyList(), listOf("com.x"), emptyList()))
    }

    @Test
    fun `matrix apps ignores disabled duplicates`() {
        val grants = listOf(PermGrantRow("com.a", "应用A", listOf("定位")))
        assertEquals(listOf("com.a"), matrixApps(grants, listOf("com.a"), listOf("com.a")))
    }
}
