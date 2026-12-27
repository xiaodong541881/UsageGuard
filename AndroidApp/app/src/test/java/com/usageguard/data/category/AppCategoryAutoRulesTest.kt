package com.usageguard.data.category

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 自动分类：名称明确词优先（新闻不被视频抢走）与手动同系列学习。 */
class AppCategoryAutoRulesTest {

    @Test
    fun labelRules_newsBeatsVideo_andClassifyObviousApps() {
        assertEquals(CategoryIds.NEWS, AppCategoryCatalog.builtinSuggestion("com.example.app1", "IT之家"))
        assertEquals(CategoryIds.NEWS, AppCategoryCatalog.builtinSuggestion("com.example.app2", "腾讯新闻"))
        assertEquals(CategoryIds.VIDEO, AppCategoryCatalog.builtinSuggestion("com.example.app3", "腾讯视频"))
        assertEquals(CategoryIds.NEWS, AppCategoryCatalog.builtinSuggestion("com.example.app4", "央视新闻"))
        assertEquals(CategoryIds.VIDEO, AppCategoryCatalog.builtinSuggestion("com.example.app5", "央视频"))
        assertEquals(CategoryIds.PHOTO, AppCategoryCatalog.builtinSuggestion("com.example.app6", "剪映-视频剪辑"))
        assertEquals(CategoryIds.SHOPPING, AppCategoryCatalog.builtinSuggestion("com.example.app7", "OPPO商城"))
        assertEquals(CategoryIds.TOOLS, AppCategoryCatalog.builtinSuggestion("com.example.app8", "WiFi万能钥匙"))
        assertEquals(CategoryIds.TOOLS, AppCategoryCatalog.builtinSuggestion("com.example.app9", "DeepSeek"))
        assertEquals(CategoryIds.FINANCE, AppCategoryCatalog.builtinSuggestion("com.example.app10", "小星记账"))
    }

    @Test
    fun learnedFromManual_sameSeriesLabelWithoutEditionSuffix() {
        val samples = listOf(
            ManualCategorySample("com.example.news", "示例新闻", CategoryIds.NEWS),
            ManualCategorySample("com.example.chat", "微信", CategoryIds.SOCIAL),
        )
        assertEquals(
            CategoryIds.NEWS,
            AppCategoryCatalog.learnedFromManual("com.other.pkg", "示例新闻极速版", samples),
        )
        // 微信读书不是微信，不能因为同品牌就归为社交
        assertNull(AppCategoryCatalog.learnedFromManual("com.other.weread", "微信读书", samples))
    }

    @Test
    fun learnedFromManual_samePackageFamilyPrefix() {
        val samples = listOf(ManualCategorySample("com.example.reader", "阅读", CategoryIds.READING))
        assertEquals(
            CategoryIds.READING,
            AppCategoryCatalog.learnedFromManual("com.example.reader.lite", "Reader Lite", samples),
        )
        // 三组包名相同但不同产品不能乱学（仅同包名子系列）
        assertNull(AppCategoryCatalog.learnedFromManual("com.example.video", "Example Video", samples))
    }

    @Test
    fun autoAssign_sourceIsLearned_manualBeatsBuiltin() {
        val samples = listOf(ManualCategorySample("com.example.news", "示例新闻", CategoryIds.NEWS))
        val (cid, src) = AppCategoryCatalog.autoAssign(
            "com.example.video",
            android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED,
            false,
            "示例新闻极速版",
            samples,
        )
        assertEquals(CategoryIds.NEWS, cid)
        assertEquals("LEARNED_AUTO", src)
    }

    @Test
    fun autoAssign_systemComponentAndApexModuleAlwaysSystem() {
        val samples = listOf(ManualCategorySample("com.example.news", "示例新闻", CategoryIds.NEWS))
        val component = AppCategoryCatalog.autoAssign(
            "com.android.systemui", android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED,
            true, "示例新闻", samples, com.usageguard.data.source.AppSource.SYSTEM_COMPONENT,
        )
        assertEquals(CategoryIds.SYSTEM, component.first)
        assertEquals("SYSTEM_AUTO", component.second)
        val module = AppCategoryCatalog.autoAssign(
            "com.android.art", android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED,
            true, "示例新闻", samples, com.usageguard.data.source.AppSource.SYSTEM_MODULE,
        )
        assertEquals(CategoryIds.SYSTEM, module.first)
        assertEquals("SYSTEM_AUTO", module.second)
        // 系统预装应用的普通功能应用仍按功能规则归类，不强制归系统
        val preinstalled = AppCategoryCatalog.autoAssign(
            "com.example.browser", android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED,
            true, "浏览器", samples, com.usageguard.data.source.AppSource.SYSTEM_PREINSTALLED,
        )
        assertEquals(CategoryIds.TOOLS, preinstalled.first)
    }
}