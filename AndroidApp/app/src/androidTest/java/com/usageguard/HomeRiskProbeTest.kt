package com.usageguard

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.usageguard.data.repo.AppSort
import com.usageguard.data.repo.RealUsageRepository
import com.usageguard.util.Range
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * 真机回归（2026-12-18 修复）：AndroidManifest 缺少 QUERY_ALL_PACKAGES 时，
 * getApplicationInfo 对所有未声明可见性的应用抛 NameNotFoundException，导致：
 *  1) isSystemPackage 恒 false → 系统应用（com.android.mms 等）被误计风险分；
 *  2) 应用标签回退为包名。
 * 修复后：系统应用必须归零分、用户应用标签必须解析为中文。
 */
@RunWith(AndroidJUnit4::class)
class HomeRiskProbeTest {
    private val repo by lazy {
        RealUsageRepository(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @Test
    fun systemAppsAreExcludedFromRisk() = kotlinx.coroutines.runBlocking<Unit> {
        val now = Instant.now()
        val apps = repo.apps(Range.WEEK, AppSort.RISK, false, "", now)
        val mms = apps.firstOrNull { it.pkg == "com.android.mms" }
        assertTrue(
            "系统应用 com.android.mms 不应有风险分（修复前误计 80 分 DANGEROUS）；实际=${mms?.score}",
            mms == null || mms.score == 0,
        )
        val labels = apps.map { it.label }
        assertTrue(
            "应用标签应解析为中文（修复前全部回退为包名）；示例=${labels.take(5)}",
            labels.any { it != "com.tencent.mm" && it.isNotBlank() && !it.startsWith("com.") && !it.startsWith("bin.") },
        )
    }
}
