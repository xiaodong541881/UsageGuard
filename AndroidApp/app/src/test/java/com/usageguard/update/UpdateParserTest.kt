package com.usageguard.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateParserTest {

    @Test
    fun parseLatestReleaseReadsTagApkSizeAndSummaryOnly() {
        val json = """
            {
              "tag_name": "v1.9.0",
              "body": "## 更新摘要\n- 新增应用内检查更新\n- 兼容 Android 8.0\n\n## 完整更新日志\n- 这里是很长的详细说明，不应该进弹窗\n",
              "assets": [
                {"name": "notes.txt", "browser_download_url": "https://example.com/notes.txt", "size": 10},
                {"name": "UsageGuard-v1.9.0-release.apk", "browser_download_url": "https://example.com/UsageGuard-v1.9.0-release.apk", "size": 1234567}
              ]
            }
        """.trimIndent()
        val release = parseLatestRelease(json)
        assertEquals("1.9.0", release.version)
        assertEquals("https://example.com/UsageGuard-v1.9.0-release.apk", release.apkUrl)
        assertEquals(1234567L, release.sizeBytes)
        assertEquals(listOf("新增应用内检查更新", "兼容 Android 8.0"), release.summary)
    }

    @Test
    fun parseSummaryFallsBackToBodyBulletsWhenNoSummarySection() {
        val summary = parseReleaseSummary(
            "本次更新：\n- 第一条\n* 第二条\n- **第三条**\n```\n- 代码块里的不算吗\n```\n"
        )
        assertTrue(summary.contains("第一条"))
        assertTrue(summary.contains("第二条"))
        assertTrue(summary.contains("第三条"))
        assertFalse(summary.any { it.contains("**") })
    }

    @Test
    fun missingApkAssetThrowsReadableError() {
        val json = """{"tag_name":"v2.0.0","body":"- 更新","assets":[]}"""
        val error = assertThrows(IOException::class.java) { parseLatestRelease(json) }
        assertEquals("发布中未找到 APK 安装包", error.message)
    }

    @Test
    fun versionCompareUsesNumericSegments() {
        assertTrue(isNewerVersion("1.10.0", "1.9.0"))
        assertFalse(isNewerVersion("1.9.0", "1.9.0"))
        assertTrue(isNewerVersion("1.9.1", "1.9"))
        assertEquals(0, compareVersion("v1.9", "1.9.0"))
        assertEquals("1.9.0", normalizeVersion("V1.9.0-beta1"))
    }

    @Test
    fun semverPrereleasePrecedenceMatchesSpec() {
        assertTrue(isNewerVersion("1.11.1", "1.11.1-beta.1"))
        assertFalse(isNewerVersion("1.11.0", "1.11.1-beta.1"))
        assertTrue(isNewerVersion("1.11.1-beta.1", "1.11.0"))
        assertTrue(compareVersion("1.11.1-beta.10", "1.11.1-beta.2") > 0)
        assertTrue(compareVersion("1.11.1-alpha", "1.11.1-alpha.1") < 0)
        assertTrue(compareVersion("1.11.1-beta.1", "1.11.1-beta.alpha") < 0)
        assertEquals(0, compareVersion("1.11.1-beta.1+build.5", "1.11.1-beta.1+build.9"))
        assertTrue(isNewerVersion("1.11.1-rc.1", "1.11.1-beta.9"))
    }

    @Test
    fun formatUpdateSizeUsesMbOrKb() {
        assertEquals("6.2 MB", formatUpdateSize(6_500_000L))
        assertEquals("0.5 MB", formatUpdateSize(512_000L))
        assertEquals("大小未知", formatUpdateSize(-1L))
    }
}