package com.usageguard.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLabelTest {

    @Test
    fun mapsCommonSystemComponentsToChinese() {
        assertEquals("蓝牙扩展", AppLabel.readable("Bluetooth Extension", "com.android.bluetooth"))
        assertEquals("蓝牙", AppLabel.readable("Bluetooth", "com.android.bluetooth"))
        assertEquals("Shell/外壳", AppLabel.readable("Shell", "com.android.shell"))
        assertEquals("系统设置", AppLabel.readable("Settings", "com.android.settings"))
        assertEquals("系统界面", AppLabel.readable("System UI", "com.android.systemui"))
        assertEquals("软件包安装程序", AppLabel.readable("Package Installer", "com.miui.packageinstaller"))
    }

    @Test
    fun mapsCommonAppNamesToChinese() {
        assertEquals("微信", AppLabel.readable("WeChat", "com.tencent.mm"))
        assertEquals("微信", AppLabel.readable("微信", "com.tencent.mm"))
        assertEquals("支付宝", AppLabel.readable("Alipay", "com.eg.android.AlipayGphone"))
        assertEquals("滴滴出行", AppLabel.readable("Didi", "com.sdu.didi.psnger"))
    }

    @Test
    fun mapsPureEnglishPkgToReadableDescription() {
        assertEquals("支付宝", AppLabel.readable("com.eg.android.AlipayGphone", "com.eg.android.AlipayGphone"))
        assertEquals("微信", AppLabel.readable("", "com.tencent.mm"))
        assertEquals("系统桌面", AppLabel.readable("com.miui.home", "com.miui.home"))
    }

    @Test
    fun unknownPkgFallsBackToPkgOrReadableSegment() {
        // 最后一段太短（<4）→ 用完整包名兜底，不只剩一两个字
        assertEquals("com.removed.app", AppLabel.readable("com.removed.app", "com.removed.app"))
        // 最后一段可读 → 首字母大写
        assertEquals("Deltaloot", AppLabel.readable("local.qiuye.deltaloot", "local.qiuye.deltaloot"))
        // 可读英文名保持原样
        assertEquals("MyApp", AppLabel.readable("MyApp", "com.example.myapp"))
        // 中文标签原样
        assertEquals("备忘录", AppLabel.readable("备忘录", "com.example.notes"))
    }
}
