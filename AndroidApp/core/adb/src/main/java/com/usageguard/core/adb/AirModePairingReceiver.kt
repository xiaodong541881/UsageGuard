package com.usageguard.core.adb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput

/** Implemented by the application so notification replies reach the running pairing manager. */
interface AdbPairingHost {
    val pairingManager: AirModePairingManager
}

class AirModePairingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AirModeNotificationController.ACTION_SUBMIT_CODE) return
        val host = context.applicationContext as? AdbPairingHost ?: return
        val results = RemoteInput.getResultsFromIntent(intent)
        val code = results?.getCharSequence(AirModeNotificationController.KEY_PAIRING_CODE)?.toString()
        host.pairingManager.requestPairingFromNotification(
            session = intent.data?.lastPathSegment,
            input = code,
            hasResults = results != null
        )
    }
}