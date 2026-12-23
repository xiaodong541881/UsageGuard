package com.usageguard.data.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 功能分类判定（纯函数）单测：代表包名/名称 → 分类；无法识别归入「其他」。 */
class FunctionalCategoryTest {

    @Test
    fun `wechat is social`() {
        assertEquals(FunctionalCategory.SOCIAL, functionalCategoryOf("com.tencent.mm", "微信"))
    }

    @Test
    fun `douyin is video by label`() {
        assertEquals(FunctionalCategory.VIDEO, functionalCategoryOf("com.ss.android.ugc.aweme", "抖音"))
    }

    @Test
    fun `bili is video by pkg`() {
        assertEquals(FunctionalCategory.VIDEO, functionalCategoryOf("tv.danmaku.bili", "哔哩哔哩"))
    }

    @Test
    fun `qqmusic is video not social`() {
        // 影音分支优先于社交分支（qq 子串不能把音乐应用归社交）
        assertEquals(FunctionalCategory.VIDEO, functionalCategoryOf("com.qqmusic", "QQ音乐"))
    }

    @Test
    fun `alipay is finance`() {
        assertEquals(FunctionalCategory.FINANCE, functionalCategoryOf("com.eg.android.AlipayGphone", "支付宝"))
    }

    @Test
    fun `cloudalbum is photo`() {
        assertEquals(FunctionalCategory.PHOTO, functionalCategoryOf("com.someone.cloudalbum", "某云相册"))
    }

    @Test
    fun `cleaner is tool`() {
        assertEquals(FunctionalCategory.TOOL, functionalCategoryOf("com.cleaner.master", "清理大师"))
    }

    @Test
    fun `notes is tool`() {
        assertEquals(FunctionalCategory.TOOL, functionalCategoryOf("com.android.notes", "备忘录"))
    }

    @Test
    fun `settings is tool`() {
        assertEquals(FunctionalCategory.TOOL, functionalCategoryOf("com.android.settings", "系统设置"))
    }

    @Test
    fun `xiaomi shop is shopping`() {
        assertEquals(FunctionalCategory.SHOPPING, functionalCategoryOf("com.xiaomi.shop", "小米商城"))
    }

    @Test
    fun `unknown app falls to other`() {
        assertEquals(FunctionalCategory.OTHER, functionalCategoryOf("com.unknown.app", "某陌生App"))
    }

    @Test
    fun `tencent game is game`() {
        assertEquals(FunctionalCategory.GAME, functionalCategoryOf("com.tencent.tmgp.sgame", "王者荣耀"))
    }

    @Test
    fun `novel reader is reading`() {
        assertEquals(FunctionalCategory.READING, functionalCategoryOf("com.qidian", "起点读书"))
    }

    @Test
    fun `wps is office`() {
        assertEquals(FunctionalCategory.OFFICE, functionalCategoryOf("cn.wps.moffice", "WPS Office"))
    }

    @Test
    fun `education app is education`() {
        assertEquals(FunctionalCategory.EDUCATION, functionalCategoryOf("com.duolingo", "多邻国"))
    }

    @Test
    fun `news app is news`() {
        assertEquals(FunctionalCategory.NEWS, functionalCategoryOf("com.ss.android.article.news", "今日头条"))
    }

    @Test
    fun `bank app is finance`() {
        assertEquals(FunctionalCategory.FINANCE, functionalCategoryOf("com.unionpay", "云闪付"))
    }

    @Test
    fun `health app is health`() {
        assertEquals(FunctionalCategory.HEALTH, functionalCategoryOf("com.xiaomi.fitness", "小米运动"))
    }

    @Test
    fun `map app is travel`() {
        assertEquals(FunctionalCategory.TRAVEL, functionalCategoryOf("com.autonavi.minimap", "高德地图"))
    }

    @Test
    fun `takeout app is home`() {
        assertEquals(FunctionalCategory.HOME, functionalCategoryOf("com.meituan.waimai", "美团外卖"))
    }

    @Test
    fun `classification is case insensitive`() {
        assertEquals(FunctionalCategory.SOCIAL, functionalCategoryOf("COM.TENCENT.MM", "WeChat"))
    }

    @Test
    fun `fixed category order is complete and unique`() {
        assertEquals(15, FUNCTIONAL_CATEGORIES.size)
        assertEquals(FUNCTIONAL_CATEGORIES.size, FUNCTIONAL_CATEGORIES.distinct().size)
        assertTrue(FUNCTIONAL_CATEGORIES.contains(FunctionalCategory.OTHER))
    }
}
