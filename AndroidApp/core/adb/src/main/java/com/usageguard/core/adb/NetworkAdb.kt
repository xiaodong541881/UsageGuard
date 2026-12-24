package com.usageguard.core.adb

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

/** Connects to an already listening classic ADB port on this device without modifying adbd. */
class NetworkAdb(
    private val context: Context,
    private val scope: CoroutineScope,
    private val log: PairingLog
) {
    sealed interface Result {
        data class Ready(val port: Int, val root: Boolean = false) : Result
        data class NeedsAuthorization(val port: Int) : Result
        data object Unavailable : Result
        data object WrongIdentity : Result
        data object KeyUnavailable : Result
    }

    private val prefs = AdbPrefs.open(context, "usageguard_network_adb", "jiumi_network_adb")
    private val storedPort = MutableStateFlow(prefs.getInt("port", 0).takeIf { it in 1..65535 })
    val savedPort = storedPort.asStateFlow()
    private val serial = Mutex()

    fun rememberPort(port: Int) {
        require(port in 1..65535)
        prefs.edit().putInt("port", port).apply()
        storedPort.value = port
    }

    /**
     * Only an explicit request may submit the public key for a system prompt, and only to the
     * chosen port. Automatic attempts sign challenges silently with the existing key.
     */
    suspend fun use(
        port: Int? = null,
        allowAuthorization: Boolean = false,
        onShell: (AirAdbClient, Boolean) -> Unit = { _, _ -> }
    ): Result = withContext(Dispatchers.IO) {
        require(port == null || port in 1..65535)
        require(!allowAuthorization || port != null)
        serial.withLock {
            val key = try {
                AirAdbKey.loadOrCreate(
                    File(context.filesDir, "adb_key"),
                    File(context.filesDir, "adb_key.pub"),
                    replaceInvalidKey = true
                ) { error -> log.event("network ADB rebuilding invalid local key: ${error.diagnostic}") }
            } catch (error: IOException) {
                val reason = (error as? InvalidAdbPrivateKeyException)?.diagnostic
                    ?: error.javaClass.simpleName
                log.event("network ADB key unavailable: $reason")
                return@withLock Result.KeyUnavailable
            }
            val visited = mutableSetOf<Int>()
            var bestFailure: Result = Result.Unavailable

            fun probe(candidate: Int): Result? {
                if (!visited.add(candidate)) return null
                val client = AirAdbClient(
                    "127.0.0.1",
                    candidate,
                    key,
                    allowAuthorization,
                    legacyOnly = true
                )
                client.use {
                    val identity = try {
                        it.connect()
                        it.shell("id -u")
                    } catch (error: AirAdbAuthorizationException) {
                        return Result.NeedsAuthorization(candidate)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        log.event("network ADB port $candidate unavailable: ${error.javaClass.simpleName}")
                        return Result.Unavailable
                    }
                    if (!identity.isSupportedUid) return Result.WrongIdentity
                    val root = identity.uid == AdbShellResult.ANDROID_ROOT_UID
                    ensureActive()
                    log.event("network ADB verified shell port=$candidate uid=${identity.uid}")
                    onShell(it, root)
                    return Result.Ready(candidate, root)
                }
            }

            fun tryCandidate(candidate: Int): Result.Ready? = when (val result = probe(candidate)) {
                is Result.Ready -> result
                is Result.NeedsAuthorization, Result.WrongIdentity -> {
                    if (bestFailure == Result.Unavailable) bestFailure = result
                    null
                }
                else -> null
            }

            // Try the last verified port first, then system properties and the classic default.
            // Discovery only covers the classic ADB service name and stays on loopback.
            val candidates = port?.let(::listOf) ?: listOfNotNull(
                storedPort.value,
                readAdbPortProperty("service.adb.tcp.port"),
                readAdbPortProperty("persist.adb.tcp.port"),
                5555
            )
            for (candidate in candidates) {
                ensureActive()
                tryCandidate(candidate)?.let { return@withLock it }
            }
            if (port == null && bestFailure !is Result.NeedsAuthorization) {
                discoverPort()?.let { found ->
                    tryCandidate(found)?.let { return@withLock it }
                }
            }
            bestFailure
        }
    }

    private suspend fun discoverPort(): Int? {
        val resolved = CompletableDeferred<Int>()
        val discovery = AirMdnsDiscovery(
            context,
            scope,
            "_adb._tcp",
            onResolved = { resolved.complete(it.first().port) },
            loopbackOnly = true
        )
        return try {
            discovery.start()
            withTimeoutOrNull(2_500) { resolved.await() }
        } finally {
            discovery.stop()
        }
    }
}