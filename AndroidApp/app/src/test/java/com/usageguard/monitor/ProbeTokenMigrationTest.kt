package com.usageguard.monitor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.usageguard.core.probe.ProbeClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProbeTokenMigrationTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `legacy probe token is reused and moved to new prefs`() {
        val ctx = context()
        val legacyToken = "a".repeat(64)
        ctx.getSharedPreferences("jiumi_probe_auth", Context.MODE_PRIVATE).edit()
            .putString("session_token", legacyToken)
            .commit()

        val client = ProbeClient(ctx)

        assertEquals(legacyToken, client.sessionToken)
        assertEquals(
            legacyToken,
            ctx.getSharedPreferences("usageguard_probe_auth", Context.MODE_PRIVATE)
                .getString("session_token", null)
        )
        assertTrue(ctx.getSharedPreferences("jiumi_probe_auth", Context.MODE_PRIVATE).all.isEmpty())
    }
}