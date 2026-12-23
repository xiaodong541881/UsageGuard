package com.usageguard.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 第 2 步：全局字号规范——主题大字收敛（headlineMedium 26sp），避免首页大字/电量行溢出。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeTypographyTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `headline medium is capped at 24sp`() {
        var size = 0f
        compose.setContent {
            UsageGuardTheme {
                size = MaterialTheme.typography.headlineMedium.fontSize.value
            }
        }
        assertEquals(24f, size, 0.01f)
    }

    @Test
    fun `label medium shrunk for supporting text`() {
        var size = 0f
        compose.setContent {
            UsageGuardTheme {
                size = MaterialTheme.typography.labelMedium.fontSize.value
            }
        }
        assertEquals(11f, size, 0.01f)
    }
}
