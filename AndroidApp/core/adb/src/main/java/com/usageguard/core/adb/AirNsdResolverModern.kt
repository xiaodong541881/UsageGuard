// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.usageguard.core.adb

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Android 14+ 的 NsdManager.ServiceInfoCallback 实现隔离在单独类中，避免 Android 8/9 类校验时加载不存在接口。 */
internal data class AirNsdCallbackOutcome(val handled: Boolean, val service: NsdServiceInfo?)

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object AirNsdResolverModern {
    suspend fun resolve(
        manager: NsdManager,
        service: NsdServiceInfo,
        isCurrent: () -> Boolean,
        onDiagnostic: (String) -> Unit,
        timeoutMs: Long,
    ): AirNsdCallbackOutcome {
        if (!isCurrent()) return AirNsdCallbackOutcome(handled = true, service = null)
        val result = CompletableDeferred<NsdServiceInfo?>()
        var registered = false
        var registrationFailed = false
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                registrationFailed = true
                onDiagnostic("nsd_callback_reg_failed code=$errorCode")
                result.complete(null)
            }

            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.port in 1..65535 && serviceInfo.compatHostAddresses().isNotEmpty()) {
                    result.complete(serviceInfo)
                }
            }

            override fun onServiceLost() {
                result.complete(null)
            }

            override fun onServiceInfoCallbackUnregistered() = Unit
        }
        return try {
            manager.registerServiceInfoCallback(service, { it.run() }, callback)
            registered = true
            val resolved = withTimeoutOrNull(timeoutMs) { result.await() }
            if (!isCurrent()) return AirNsdCallbackOutcome(handled = true, service = null)
            if (resolved == null && !result.isCompleted) onDiagnostic("nsd_resolve_timeout")
            AirNsdCallbackOutcome(handled = !registrationFailed, service = resolved)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            onDiagnostic("nsd_callback_exception ${error.javaClass.simpleName}")
            AirNsdCallbackOutcome(handled = false, service = null)
        } finally {
            if (registered) runCatching { manager.unregisterServiceInfoCallback(callback) }
        }
    }
}