package com.usageguard.core.adb

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import java.util.UUID

enum class AirPairingNotificationAvailability {
    AVAILABLE,
    PERMISSION_REQUIRED,
    APP_NOTIFICATIONS_DISABLED,
    CHANNEL_DISABLED,
    POST_FAILED
}

data class PairingNotificationPostResult(
    val posted: Boolean,
    val availability: AirPairingNotificationAvailability,
    val detail: String = ""
)

class AirModeNotificationController(
    private val context: Context,
    private val log: PairingLog
) {
    companion object {
        const val CHANNEL_ID = "usageguard_adb_pairing"
        const val NOTIFICATION_ID = 7301
        const val ACTION_SUBMIT_CODE = "com.usageguard.core.adb.SUBMIT_PAIRING_CODE"
        const val KEY_PAIRING_CODE = "pairing_code"
        private const val EXTRA_SESSION = "com.usageguard.core.adb.pairing_session"
        private const val EXTRA_BOOT = "com.usageguard.core.adb.pairing_boot"
    }

    @Volatile private var pairingActive = false
    @Volatile private var replySession: String? = null
    @Volatile private var canRestoreSession = true

    private val notifications = NotificationManagerCompat.from(context)
    private val localized get() = ContextCompat.getContextForLanguage(context)

    private fun createChannel() {
        val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManager.IMPORTANCE_HIGH)
            .setName(localized.getString(R.string.settings_air_notification_channel))
            .build()
        notifications.createNotificationChannel(channel)
    }

    // Some notification surfaces remove actions once a reply is delivered.
    internal fun currentPairingSession(): String? =
        replySession ?: if (canRestoreSession) restoredSession() else null

    private fun clearReplySession() {
        canRestoreSession = false
        replySession = null
    }

    /** Android may keep the reply notification alive across process recreation. */
    private fun restoredSession(): String? = runCatching {
        val notification = notifications.activeNotifications
            .firstOrNull { it.id == NOTIFICATION_ID && it.tag == null }?.notification
            ?: return@runCatching null
        val currentBoot = bootCount()
        val savedBoot = notification.extras.getInt(EXTRA_BOOT, -1)
        if (notification.actions.isNullOrEmpty() ||
            (currentBoot >= 0 && savedBoot >= 0 && savedBoot != currentBoot)
        ) return@runCatching null
        notification.extras.getString(EXTRA_SESSION)
    }.getOrNull()

    private fun bootCount(): Int = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1)

    fun availability(): AirPairingNotificationAvailability {
        if (runCatching { createChannel() }.isFailure) {
            return AirPairingNotificationAvailability.POST_FAILED
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return AirPairingNotificationAvailability.PERMISSION_REQUIRED
        }
        if (!notifications.areNotificationsEnabled()) {
            return AirPairingNotificationAvailability.APP_NOTIFICATIONS_DISABLED
        }
        val channel = context.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(CHANNEL_ID)
        if (channel == null) return AirPairingNotificationAvailability.POST_FAILED
        if (channel.importance == NotificationManager.IMPORTANCE_NONE) {
            return AirPairingNotificationAvailability.CHANNEL_DISABLED
        }
        return AirPairingNotificationAvailability.AVAILABLE
    }

    private fun baseBuilder(@StringRes title: Int, @StringRes text: Int): NotificationCompat.Builder {
        val resources = localized
        val body = resources.getString(text)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(resources.getString(title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setOnlyAlertOnce(true)
    }

    private fun showStatus(
        @StringRes title: Int,
        @StringRes text: Int,
        ongoing: Boolean,
        indeterminate: Boolean = false,
        timeoutMs: Long = 0L
    ) {
        createChannel()
        val notification = baseBuilder(title, text)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setProgress(0, 0, indeterminate)
            .setTimeoutAfter(timeoutMs)
            .build()
        post("status", notification)
    }

    fun showPairingRequest(
        failure: AirPairingFailure? = null,
        alert: Boolean = true
    ): PairingNotificationPostResult {
        val state = availability()
        if (state != AirPairingNotificationAvailability.AVAILABLE) {
            logPairingEvent("pairing notification blocked: availability=${state.name.lowercase()}")
            return PairingNotificationPostResult(false, state)
        }
        pairingActive = true
        val session = currentPairingSession() ?: UUID.randomUUID().toString()
        val text = failure?.messageRes() ?: R.string.settings_air_notification_text
        val title = if (failure == null) {
            R.string.settings_air_notification_title
        } else {
            R.string.settings_air_notification_failed_title
        }
        val notification = baseBuilder(title, text)
            .setSilent(!alert)
            .setOnlyAlertOnce(!alert)
            .setAutoCancel(false)
            .setOngoing(true)
            .setPriority(if (alert) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH)
            .addExtras(android.os.Bundle().apply {
                putString(EXTRA_SESSION, session)
                putInt(EXTRA_BOOT, bootCount())
            })
            .addAction(replyAction(session))
            .build()

        // Updating the existing notification keeps an open reply attached.
        return post(if (alert) "pairing_request" else "pairing_input_ready", notification).fold(
            onSuccess = {
                replySession = session
                canRestoreSession = false
                PairingNotificationPostResult(
                    posted = true,
                    availability = AirPairingNotificationAvailability.AVAILABLE
                )
            },
            onFailure = { error ->
                PairingNotificationPostResult(
                    posted = false,
                    availability = AirPairingNotificationAvailability.POST_FAILED,
                    detail = error.message.orEmpty().take(160)
                )
            }
        )
    }

    private fun replyAction(session: String): NotificationCompat.Action {
        val input = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel(localized.getString(R.string.settings_air_notification_input_label))
            .build()
        val intent = Intent(context, AirModePairingReceiver::class.java).apply {
            action = ACTION_SUBMIT_CODE
            data = Uri.parse("usageguard://adb-pairing/$session")
        }
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE
        } else 0
        val pending = PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or mutable
        )
        return NotificationCompat.Action.Builder(
            0,
            localized.getString(R.string.settings_air_notification_action),
            pending
        ).addRemoteInput(input).build()
    }

    private fun post(kind: String, notification: android.app.Notification): Result<Unit> =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) throw SecurityException("Notification permission unavailable")
            notifications.notify(NOTIFICATION_ID, notification)
        }.onSuccess {
            logPairingEvent(
                "pairing notification sent: kind=$kind notifications_enabled=${notifications.areNotificationsEnabled()}"
            )
        }.onFailure { error ->
            logPairingEvent(
                "pairing notification failed: kind=$kind ${error::class.java.simpleName}: " +
                    error.message.orEmpty().take(160)
            )
        }

    private fun logPairingEvent(event: String) = log.event(event)

    fun showPairingSubmitted(timeoutMs: Long) {
        clearReplySession()
        pairingActive = true
        showStatus(
            R.string.settings_air_notification_submitted_title,
            R.string.settings_air_notification_submitted_text,
            ongoing = false,
            indeterminate = true,
            timeoutMs = timeoutMs
        )
    }

    fun showPairingWaitingForService(timeoutMs: Long) {
        clearReplySession()
        pairingActive = true
        showStatus(
            R.string.settings_air_notification_submitted_title,
            R.string.settings_air_notification_waiting_text,
            ongoing = false,
            indeterminate = true,
            timeoutMs = timeoutMs
        )
    }

    fun showPairingConnecting() {
        if (!pairingActive) return
        showStatus(
            R.string.settings_air_notification_succeeded_title,
            R.string.settings_air_notification_connecting_text,
            ongoing = false,
            indeterminate = true
        )
    }

    fun showPairingSucceeded() {
        if (!pairingActive) return
        pairingActive = false
        showStatus(
            R.string.settings_air_notification_succeeded_title,
            R.string.settings_air_notification_succeeded_text,
            ongoing = false,
            indeterminate = false
        )
    }

    fun showPairingUnavailable() {
        showPairingFailure(AirPairingFailure.PAIRING_REQUEST_UNAVAILABLE)
    }

    fun showPairingFailure(failure: AirPairingFailure) {
        pairingActive = false
        clearReplySession()
        createChannel()
        val notification = baseBuilder(
            R.string.settings_air_notification_failed_title,
            failure.messageRes()
        ).setAutoCancel(true)
            .setOngoing(false)
            .setProgress(0, 0, false)
        post("pairing_failure", notification.build())
    }

    fun showConnectionFailure(failure: AirPairingFailure) {
        if (!pairingActive) return
        pairingActive = false
        showStatus(
            R.string.settings_air_notification_connection_failed_title,
            failure.messageRes(),
            ongoing = false
        )
    }

    fun showPairingRequired() {
        pairingActive = false
        clearReplySession()
        createChannel()
        // Pairing must be initiated in UsageGuard before opening the system pairing-code dialog.
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(
                context,
                1,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val notification = baseBuilder(
            R.string.settings_air_notification_pairing_required_title,
            R.string.settings_air_notification_pairing_required_text
        ).setOnlyAlertOnce(false)
            .setAutoCancel(true)
            .setContentIntent(launch)
            .build()
        post("pairing_required", notification)
    }

    fun cancel() {
        clearReplySession()
        pairingActive = false
        notifications.cancel(NOTIFICATION_ID)
        logPairingEvent("pairing notification canceled: id=$NOTIFICATION_ID")
    }
}