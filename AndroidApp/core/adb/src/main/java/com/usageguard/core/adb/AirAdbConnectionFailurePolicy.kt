package com.usageguard.core.adb

import java.io.IOException
import javax.net.ssl.SSLException

class AirAdbAuthorizationException(
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

object AirAdbConnectionFailurePolicy {
    // Lower-level TLS stacks can surface BoringSSL alert tokens rather than JSSE prose.
    private val certificateAlert = Regex(
        """\b(?:fatal alert:\s*|(?:sslv3|tlsv1|tlsv13)_alert_)""" +
            """(?:bad_certificate|certificate_(?:unknown|required|expired|revoked)|unknown_ca|access_denied)\b""" +
            """|\btlsv1_certificate_required\b""",
        RegexOption.IGNORE_CASE
    )

    internal fun endpointFailure(endpointFound: Boolean): AirPairingFailure =
        if (endpointFound) AirPairingFailure.ADB_ENDPOINT_UNREACHABLE else AirPairingFailure.ADB_ENDPOINT_NOT_FOUND

    fun requiresPairing(error: Throwable): Boolean =
        causeChain(error).any { it is AirAdbAuthorizationException }

    fun isExplicitTlsAuthorizationRejection(error: SSLException): Boolean =
        causeChain(error).any { certificateAlert.containsMatchIn(it.message.orEmpty()) }

    private fun causeChain(error: Throwable): Sequence<Throwable> =
        generateSequence(error) { current -> current.cause }
}