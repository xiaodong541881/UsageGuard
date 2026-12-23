package com.usageguard.data.repo

import android.content.pm.PackageManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppStatusTest {

    @Test
    fun `enabled setting is disabled state`() {
        assertTrue(isAppDisabled(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, appEnabled = true))
        assertTrue(isAppDisabled(PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, appEnabled = true))
        assertTrue(isAppDisabled(PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED, appEnabled = true))
    }

    @Test
    fun `enabled setting is enabled state`() {
        assertFalse(isAppDisabled(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, appEnabled = false))
    }

    @Test
    fun `default falls back to applicationInfo enabled`() {
        // COMPONENT_ENABLED_STATE_DEFAULT：manifest 未启用才算停用
        assertTrue(isAppDisabled(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, appEnabled = false))
        assertFalse(isAppDisabled(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, appEnabled = true))
    }
}
