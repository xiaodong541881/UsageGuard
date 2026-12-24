package com.usageguard.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CorePrefsMigrationTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `legacy settings are copied into new prefs and legacy file is cleared`() {
        val ctx = context()
        ctx.getSharedPreferences("jiumi_settings", Context.MODE_PRIVATE).edit()
            .putString("access_method", "ROOT")
            .putBoolean("root_granted", true)
            .putString("monitoring_exclusions", "[]")
            .putString("domain_bypass", "[\"com.example.app\"]")
            .commit()

        val prefs = CorePrefs.open(ctx)

        assertEquals("ROOT", prefs.getString("access_method", null))
        assertTrue(prefs.getBoolean("root_granted", false))
        assertEquals("[]", prefs.getString("monitoring_exclusions", null))
        assertEquals("[\"com.example.app\"]", prefs.getString("domain_bypass", null))
        assertTrue(ctx.getSharedPreferences("jiumi_settings", Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test
    fun `values already in new prefs are not overwritten by legacy values`() {
        val ctx = context()
        ctx.getSharedPreferences("usageguard_core", Context.MODE_PRIVATE).edit()
            .putString("access_method", "WIRELESS")
            .putBoolean("root_granted", false)
            .commit()
        ctx.getSharedPreferences("jiumi_settings", Context.MODE_PRIVATE).edit()
            .putString("access_method", "ROOT")
            .putBoolean("root_granted", true)
            .putString("monitoring_exclusions", "[]")
            .commit()

        val prefs = CorePrefs.open(ctx)

        assertEquals("WIRELESS", prefs.getString("access_method", null))
        assertFalse(prefs.getBoolean("root_granted", true))
        assertEquals("[]", prefs.getString("monitoring_exclusions", null))
        assertTrue(ctx.getSharedPreferences("jiumi_settings", Context.MODE_PRIVATE).all.isEmpty())
    }
}