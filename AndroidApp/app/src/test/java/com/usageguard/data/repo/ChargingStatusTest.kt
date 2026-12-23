package com.usageguard.data.repo

import android.os.BatteryManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChargingStatusTest {

    @Test
    fun `charging while status charging or full`() {
        assertTrue(isCharging(BatteryManager.BATTERY_STATUS_CHARGING, 0))
        assertTrue(isCharging(BatteryManager.BATTERY_STATUS_FULL, 0))
        assertTrue(isCharging(BatteryManager.BATTERY_STATUS_FULL, 2))
    }

    @Test
    fun `charging while plugged regardless of status`() {
        assertTrue(isCharging(BatteryManager.BATTERY_STATUS_DISCHARGING, 1)) // AC
        assertTrue(isCharging(BatteryManager.BATTERY_STATUS_UNKNOWN, 2)) // USB
        assertTrue(isCharging(BatteryManager.BATTERY_STATUS_DISCHARGING, 4)) // Wireless
    }

    @Test
    fun `not charging when unplugged and not charging`() {
        assertFalse(isCharging(BatteryManager.BATTERY_STATUS_DISCHARGING, 0))
        assertFalse(isCharging(BatteryManager.BATTERY_STATUS_UNKNOWN, 0))
        assertFalse(isCharging(BatteryManager.BATTERY_STATUS_NOT_CHARGING, 0))
    }
}
