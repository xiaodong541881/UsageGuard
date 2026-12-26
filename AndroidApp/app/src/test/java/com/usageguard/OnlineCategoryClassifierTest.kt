package com.usageguard

import com.usageguard.data.category.CategoryIds
import com.usageguard.data.category.OnlineCategoryClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnlineCategoryClassifierTest {
    @Test fun mapsCommonStoreCategories() {
        assertEquals(CategoryIds.SOCIAL, OnlineCategoryClassifier.mapStoreCategory("通讯社交"))
        assertEquals(CategoryIds.GAME, OnlineCategoryClassifier.mapStoreCategory("休闲益智 / 策略"))
        assertEquals(CategoryIds.TOOLS, OnlineCategoryClassifier.mapStoreCategory("系统工具"))
        assertNull(OnlineCategoryClassifier.mapStoreCategory("完全未知的新类别"))
    }

    @Test fun parsesJsonLdHighConfidence() {
        val html = """<html><head><title>示例</title><script type="application/ld+json">{"name":"示例","applicationCategory":"办公商务"}</script></head><body>com.example.app</body></html>"""
        val p = OnlineCategoryClassifier.parsePage(html, "com.example.app", "示例")
        assertEquals(CategoryIds.WORK, p.categoryId)
        assertEquals("high", p.confidence)
    }

    @Test fun rejectsWrongPackagePage() {
        val html = """<html><title>推荐</title><meta name="category" content="游戏"></html>"""
        val p = OnlineCategoryClassifier.parsePage(html, "com.target.app", "目标应用")
        assertNull(p.categoryId)
        assertEquals("low", p.confidence)
    }

    @Test fun combinesTwoSourcesAgreement() {
        val a = "应用宝" to OnlineCategoryClassifier.Parsed(CategoryIds.SOCIAL, "high", "社交", null)
        val b = "酷安" to OnlineCategoryClassifier.Parsed(CategoryIds.SOCIAL, "high", "社交", null)
        val (cid, tag) = OnlineCategoryClassifier.combine(listOf(a, b))
        assertEquals(CategoryIds.SOCIAL, cid)
        assertEquals(true, tag.startsWith("HIGH"))
    }

    @Test fun keywordOnlyIsLowConfidenceSuggestion() {
        val html = """<html><head><title>某某</title><meta name="keywords" content="工具"></head><body>com.x.y</body></html>"""
        val p = OnlineCategoryClassifier.parsePage(html, "com.x.y", "某某")
        assertEquals(CategoryIds.TOOLS, p.categoryId)
        assertEquals("low", p.confidence)
    }
}