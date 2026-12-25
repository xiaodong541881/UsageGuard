package com.usageguard.data.repo

import com.usageguard.data.source.AppSource
import com.usageguard.domain.RiskLevel
import com.usageguard.util.Range
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.6.0 要求 2/3：应用来源 / 冷应用 / allApps / 每小时用量 测试。
 *  六桶分类规则本身的测试见 AppSourceClassifierTest（本类只测 AppRow 层面的委托与展示标签）。 */
class AppSourceTest {

    private fun row(
        pkg: String, usageMs: Long = 0L, launches: Int = 0,
        installer: String? = null, isSystem: Boolean = false,
        isDisabled: Boolean = false, isSuspended: Boolean = false,
        lastUsedAt: Long = 0L, source: AppSource? = null,
    ) = AppRow(pkg, "应用", usageMs, launches, 0, RiskLevel.NORMAL, installer, isSystem, isDisabled, isSuspended, lastUsedAt, source)

    @Test
    fun `app source label maps from six buckets`() {
        assertEquals("系统预装", appSourceOf(row("com.a", source = AppSource.SYSTEM_PREINSTALLED)))
        assertEquals("系统组件", appSourceOf(row("com.b", source = AppSource.SYSTEM_COMPONENT)))
        assertEquals("系统模块", appSourceOf(row("com.c", source = AppSource.SYSTEM_MODULE)))
        assertEquals("应用商店", appSourceOf(row("com.d", source = AppSource.APP_STORE)))
        assertEquals("自行安装", appSourceOf(row("com.e", source = AppSource.SIDELOADED)))
        assertEquals("来源未知", appSourceOf(row("com.f", source = AppSource.OTHER))) // 识别不了统一显示来源未知
    }

    @Test
    fun `app source unknown row falls back to unknown`() {
        // 无分类结果的行（已卸载历史应用/记录）统一显示「来源未知」，不强行归入自行安装
        assertEquals("来源未知", appSourceOf(row("com.uninstalled", installer = "com.xiaomi.market")))
        assertEquals("来源未知", appSourceOf(row("com.legacy", isSystem = true)))
    }

    @Test
    fun `cold detection by last used window`() {
        val now = 1_000_000_000_000L
        val week = 7 * 86_400_000L
        assertFalse(isCold(row("com.a", lastUsedAt = now - 3 * 86_400_000L), now))
        assertTrue(isCold(row("com.b", lastUsedAt = now - week - 1L), now))
        assertFalse(isCold(row("com.c", lastUsedAt = 0L), now)) // 从未使用不算冷
    }

    @Test
    fun `mock all apps mixes user and system rows`() = runTest {
        val all = MockUsageRepository().allApps(Range.TODAY)
        assertTrue(all.any { it.isSystem })
        assertTrue(all.any { !it.isSystem })
        assertTrue(all.all { it.pkg.isNotBlank() })
        val settings = all.first { it.pkg == "com.android.settings" }
        assertEquals(true, settings.isSystem)
        assertEquals(0L, settings.usageMs)
    }

    @Test
    fun `mock all apps source buckets sum to total`() = runTest {
        val all = MockUsageRepository().allApps(Range.TODAY)
        val counts = all.groupingBy { appSourceOf(it) }.eachCount()
        assertEquals(all.size, counts.values.sum())
        // 演示数据覆盖：商店/自行安装/系统预装，且未识别来源统一归入「来源未知」桶
        assertTrue((counts["自行安装"] ?: 0) > 0)
        assertTrue((counts["系统预装"] ?: 0) > 0)
        assertTrue((counts["应用商店"] ?: 0) > 0)
        assertTrue(counts.keys.all { it != "其他" })
    }

    @Test
    fun `mock usage by hour has 24 slots with active hours`() = runTest {
        val hours = MockUsageRepository().usageByHour()
        assertEquals(24, hours.size)
        assertTrue(hours.any { it > 0 })
        assertTrue(hours.all { it >= 0 })
        assertEquals(0, hours[6]) // 凌晨空闲
        assertTrue(hours[19] > hours[6]) // 晚间高峰
    }

    @Test
    fun `mock apps sorted by usage desc`() = runTest {
        val sorted = MockUsageRepository().allApps(Range.TODAY).sortedByDescending { it.usageMs }
        val first = sorted.first()
        assertEquals("com.tencent.mm", first.pkg)
    }
}
