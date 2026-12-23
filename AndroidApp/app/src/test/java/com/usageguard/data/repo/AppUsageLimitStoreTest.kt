package com.usageguard.data.repo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppUsageLimitStoreTest {

    private lateinit var store: AppUsageLimitStore

    @Before
    fun setUp() {
        store = AppUsageLimitStore(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun `missing pkg returns default disabled`() {
        assertEquals(UsageLimitConfig(), store.load("com.not.saved"))
        assertFalse(store.load("com.not.saved").enabled)
        assertFalse(store.load("com.not.saved").hasValue)
    }

    @Test
    fun `save and load round trip with all fields`() {
        val cfg = UsageLimitConfig(
            enabled = true,
            dailyMs = 2 * 3_600_000L,
            workdayMs = 1 * 3_600_000L,
            holidayMs = 3 * 3_600_000L,
        )
        assertTrue(store.save("com.a", cfg))
        assertEquals(cfg, store.load("com.a"))
    }

    @Test
    fun `enabled without values round trips`() {
        val cfg = UsageLimitConfig(enabled = true, dailyMs = null, workdayMs = null, holidayMs = null)
        assertTrue(store.save("com.b", cfg))
        assertEquals(cfg, store.load("com.b"))
    }

    @Test
    fun `corrupted json falls back to default without crash`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences(AppUsageLimitStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("app_usage_limit_com.a", "{not-json").commit()
        assertEquals(UsageLimitConfig(), store.load("com.a"))
    }

    @Test
    fun `configs are isolated per pkg`() {
        store.save("com.a", UsageLimitConfig(enabled = true, dailyMs = 1000L))
        assertEquals(UsageLimitConfig(), store.load("com.b"))
    }
}
