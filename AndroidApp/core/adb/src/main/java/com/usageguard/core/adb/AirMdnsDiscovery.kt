package com.usageguard.core.adb

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.nio.ByteBuffer
import java.util.Locale

internal class AirMdnsDiscovery(
    private val context: Context,
    private val appScope: CoroutineScope,
    private val serviceType: String,
    private val onResolved: (List<InetSocketAddress>) -> Unit,
    private val onDiagnostic: (String) -> Unit = {},
    private val loopbackOnly: Boolean = false,
    private val resolver: AirNsdResolver = AirNsdResolver(),
    private val onLocalServiceLost: (() -> Unit)? = null,
    private val onLocalPortFound: (() -> Unit)? = null
) {
    private val pendingResolves = ArrayDeque<NsdServiceInfo>()
    private val advertisedNames = mutableSetOf<String>()
    private val localServiceNames = mutableSetOf<String>()

    private inner class Discovery : NsdManager.DiscoveryListener {
        lateinit var manager: NsdManager
        @Volatile private var failedToStart = false

        suspend fun run() {
            // System NSD calls may block on Binder; keep them off the UI thread and outside locks.
            try {
                manager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
                if (discovery !== this) return
                manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, this)
                try {
                    awaitCancellation()
                } finally {
                    if (!failedToStart) runCatching { manager.stopServiceDiscovery(this) }
                        .onFailure { onDiagnostic("nsd_stop_exception service=$serviceType ${it.javaClass.simpleName}") }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                onDiagnostic("nsd_start_exception service=$serviceType ${error.javaClass.simpleName}")
            }
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            failedToStart = true
            onDiagnostic("nsd_start_failed service=$serviceType code=$errorCode")
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            onDiagnostic("nsd_stop_failed service=$serviceType code=$errorCode")
        }

        override fun onDiscoveryStarted(serviceType: String) {
            onDiagnostic("nsd_started service=$serviceType")
        }

        override fun onDiscoveryStopped(serviceType: String) {
            onDiagnostic("nsd_stopped service=$serviceType")
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            val wasLocal = synchronized(this@AirMdnsDiscovery) {
                if (discovery !== this || onLocalServiceLost == null) return
                val name = serviceInfo.serviceName
                advertisedNames.remove(name)
                pendingResolves.removeAll { it.serviceName == name }
                localServiceNames.remove(name)
            }
            if (wasLocal) onLocalServiceLost?.invoke()
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            synchronized(this@AirMdnsDiscovery) {
                if (discovery !== this) return
                if (onLocalServiceLost != null) advertisedNames.add(serviceInfo.serviceName)
                onDiagnostic("service_found service=$serviceType")
                pendingResolves.addLast(serviceInfo)
                drainResolveQueue(this)
            }
        }
    }

    @Volatile private var discovery: Discovery? = null
    private var nsdJob: Job? = null
    private var resolveJob: Job? = null
    private var rawListenerJob: Job? = null
    private var rawListenerSocket: MulticastSocket? = null
    private val activePortProbes = mutableMapOf<Int, PortProbe>()

    private class PortProbe(val addresses: MutableSet<InetAddress>) {
        var job: Job? = null
    }

    @Synchronized
    fun start() {
        if (discovery != null) return
        val current = Discovery()
        discovery = current
        nsdJob = appScope.launch(Dispatchers.IO) { current.run() }
        // Early connection discovery watches NSD for disappearance; normal search also listens raw mDNS.
        if (onLocalServiceLost == null) startRawListener(current)
    }

    @Synchronized
    fun stop() {
        discovery = null
        pendingResolves.clear()
        advertisedNames.clear()
        localServiceNames.clear()
        nsdJob?.cancel()
        nsdJob = null
        resolveJob?.cancel()
        resolveJob = null
        rawListenerJob?.cancel()
        rawListenerJob = null
        rawListenerSocket?.close()
        rawListenerSocket = null
        activePortProbes.values.forEach { it.job?.cancel() }
        activePortProbes.clear()
    }

    private fun drainResolveQueue(current: Discovery) {
        if (resolveJob != null || discovery !== current) return
        val serviceInfo = pendingResolves.removeFirstOrNull() ?: return
        resolveJob = appScope.launch(Dispatchers.IO) {
            try {
                val resolved = resolver.resolve(
                    current.manager,
                    serviceInfo,
                    isCurrent = { discovery === current },
                    onDiagnostic = { onDiagnostic("$it service=$serviceType") }
                ) ?: return@launch
                val hosts = resolved.compatHostAddresses()
                probeEndpoints(current, resolved.port, hosts, serviceInfo.serviceName)
            } finally {
                synchronized(this@AirMdnsDiscovery) {
                    if (discovery === current) {
                        resolveJob = null
                        drainResolveQueue(current)
                    }
                }
            }
        }
    }

    private fun notifyResolved(current: Discovery, endpoints: List<InetSocketAddress>) {
        synchronized(this) {
            if (discovery !== current) return
            if (onLocalServiceLost == null) stop()
        }
        val addresses = endpoints.joinToString(",") { it.address.localAdbAddressKind() }
        onDiagnostic("resolved service=$serviceType addresses=$addresses port=${endpoints.first().port}")
        onResolved(endpoints)
    }

    private fun probeEndpoints(
        current: Discovery,
        port: Int,
        hosts: List<InetAddress>,
        serviceName: String? = null
    ) {
        if (port !in 1..65535 || discovery !== current) return
        val addresses = localAdbCandidates(hosts, localWifiAddresses(context), loopbackOnly)
        if (addresses.isEmpty()) {
            onDiagnostic("resolved_no_local_address service=$serviceType")
            return
        }
        synchronized(this) {
            if (discovery !== current) return
            if (onLocalServiceLost != null) {
                if (serviceName == null || serviceName !in advertisedNames) return
                localServiceNames.add(serviceName)
            }
            onLocalPortFound?.invoke()
            activePortProbes[port]?.let {
                it.addresses.addAll(addresses)
                return
            }
            if (activePortProbes.size >= MAX_PENDING_PORTS) return
            val probe = PortProbe(addresses.toMutableSet())
            activePortProbes[port] = probe
            probe.job = appScope.launch(Dispatchers.IO) {
                try {
                    val allowConnectFallback = serviceType == "_adb-tls-connect._tcp"
                    repeat(ENDPOINT_READY_ATTEMPTS) { attempt ->
                        val candidates = synchronized(this@AirMdnsDiscovery) {
                            if (discovery !== current) return@launch
                            probe.addresses.map { InetSocketAddress(it, port) }
                        }
                        // Binding checks for a local listener without connecting to the pairing server.
                        val outcomes = candidates.map { it to probeLocalPort(it) }
                        val ready = outcomes.filter { it.second == LocalPortProbe.OCCUPIED }.map { it.first }
                        if (ready.isNotEmpty()) {
                            notifyResolved(current, ready)
                            return@launch
                        }
                        val blocked = outcomes.filter { it.second == LocalPortProbe.BLOCKED }.map { it.first }
                        if (blocked.isNotEmpty()) {
                            onDiagnostic("endpoint_probe_blocked service=$serviceType port=$port")
                            notifyResolved(current, blocked)
                            return@launch
                        }
                        if (attempt == 0) onDiagnostic("endpoint_not_ready service=$serviceType port=$port")
                        delay(ENDPOINT_READY_RETRY_MS)
                    }
                    if (allowConnectFallback) {
                        val fallback = synchronized(this@AirMdnsDiscovery) {
                            if (discovery !== current) return@launch
                            probe.addresses.map { InetSocketAddress(it, port) }
                        }
                        if (fallback.isNotEmpty()) {
                            onDiagnostic("endpoint_probe_fallback service=$serviceType port=$port")
                            notifyResolved(current, fallback)
                            return@launch
                        }
                    }
                    onDiagnostic("endpoint_probe_exhausted service=$serviceType port=$port")
                } finally {
                    synchronized(this@AirMdnsDiscovery) { activePortProbes.remove(port, probe) }
                }
            }
        }
    }

    private fun startRawListener(current: Discovery) {
        rawListenerJob = appScope.launch(Dispatchers.IO) {
            var socket: MulticastSocket? = null
            var multicastLock: WifiManager.MulticastLock? = null
            try {
                multicastLock = acquireMulticastLock()
                val group = InetAddress.getByName(MDNS_ADDR)
                socket = MulticastSocket(MDNS_PORT)
                synchronized(this@AirMdnsDiscovery) {
                    if (discovery !== current) return@launch
                    rawListenerSocket = socket
                }
                socket.joinGroup(group)
                val buffer = ByteArray(RAW_PACKET_BYTES)
                val packet = DatagramPacket(buffer, buffer.size)
                while (discovery === current) {
                    packet.length = buffer.size
                    socket.receive(packet)
                    val port = parseSrvPort(packet.data, packet.length)
                    if (port > 0) probeEndpoints(current, port, listOf(packet.address))
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                if (discovery === current) {
                    onDiagnostic("raw_listener_failed service=$serviceType ${error::class.java.simpleName}")
                }
            } finally {
                runCatching { socket?.close() }
                runCatching { multicastLock?.release() }
            }
        }
    }

    private fun acquireMulticastLock(): WifiManager.MulticastLock? {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        return wifi?.createMulticastLock("usageguard_mdns")?.apply {
            setReferenceCounted(false)
            runCatching { acquire() }.onFailure { error ->
                onDiagnostic("multicast_lock_failed service=$serviceType ${error.javaClass.simpleName}")
            }
        }
    }

    private fun probeLocalPort(endpoint: InetSocketAddress): LocalPortProbe {
        val family = if (endpoint.address is Inet4Address) OsConstants.AF_INET else OsConstants.AF_INET6
        return try {
            val socket = Os.socket(family, OsConstants.SOCK_STREAM, 0)
            try {
                Os.bind(socket, endpoint.address, endpoint.port)
                LocalPortProbe.UNOCCUPIED
            } finally {
                Os.close(socket)
            }
        } catch (error: ErrnoException) {
            classifyPortBindErrno(error.errno, OsConstants.EADDRINUSE, OsConstants.EACCES, OsConstants.EPERM)
        }
    }

    private fun parseSrvPort(data: ByteArray, length: Int): Int {
        if (length < DNS_HEADER_BYTES) return -1
        val packet = data.copyOf(length)
        val buffer = ByteBuffer.wrap(packet)
        buffer.short
        val flags = buffer.short.toInt() and 0xffff
        if ((flags and DNS_FLAG_RESPONSE) == 0) return -1
        val questionCount = buffer.short.toInt() and 0xffff
        val recordCount = (buffer.short.toInt() and 0xffff) +
            (buffer.short.toInt() and 0xffff) +
            (buffer.short.toInt() and 0xffff)

        repeat(questionCount) {
            if (!skipDnsName(buffer) || buffer.remaining() < 4) return -1
            buffer.position(buffer.position() + 4)
        }

        val wantedName = serviceType.lowercase(Locale.ROOT)
            .removeSuffix(".local")
            .let { "$it.local" }
        repeat(recordCount) {
            if (buffer.remaining() < 12) return -1
            val name = readDnsName(packet, buffer)?.lowercase(Locale.ROOT) ?: return -1
            if (buffer.remaining() < 10) return -1
            val type = buffer.short.toInt() and 0xffff
            buffer.short
            val ttl = buffer.int
            val dataLength = buffer.short.toInt() and 0xffff
            if (buffer.remaining() < dataLength) return -1
            val dataStart = buffer.position()
            val nameMatches = name == wantedName || name.endsWith(".$wantedName")
            if (type == DNS_TYPE_SRV && ttl != 0 && nameMatches && dataLength >= 6) {
                buffer.short
                buffer.short
                return buffer.short.toInt() and 0xffff
            }
            buffer.position(dataStart + dataLength)
        }
        return -1
    }

    private fun skipDnsName(buffer: ByteBuffer): Boolean {
        while (buffer.hasRemaining()) {
            val length = buffer.get().toInt() and 0xff
            when {
                length == 0 -> return true
                (length and DNS_LABEL_MASK) == DNS_LABEL_MASK -> {
                    if (!buffer.hasRemaining()) return false
                    buffer.get()
                    return true
                }
                (length and DNS_LABEL_MASK) != 0 -> return false
                buffer.remaining() < length -> return false
                else -> buffer.position(buffer.position() + length)
            }
        }
        return false
    }

    private fun readDnsName(data: ByteArray, buffer: ByteBuffer): String? {
        val labels = mutableListOf<String>()
        var offset = buffer.position()
        var followedPointer = false
        var returnOffset = -1
        repeat(MAX_NAME_LABELS) {
            if (offset >= data.size) return null
            val length = data[offset].toInt() and 0xff
            when {
                length == 0 -> {
                    offset += 1
                    buffer.position(if (followedPointer && returnOffset >= 0) returnOffset else offset)
                    return labels.joinToString(".")
                }
                (length and DNS_LABEL_MASK) == DNS_LABEL_MASK -> {
                    if (offset + 1 >= data.size) return null
                    if (!followedPointer) returnOffset = offset + 2
                    offset = ((length and DNS_POINTER_BITS) shl 8) or (data[offset + 1].toInt() and 0xff)
                    followedPointer = true
                }
                (length and DNS_LABEL_MASK) != 0 -> return null
                else -> {
                    val start = offset + 1
                    val end = start + length
                    if (end > data.size) return null
                    labels += String(data, start, length, Charsets.UTF_8)
                    offset = end
                    if (!followedPointer) buffer.position(offset)
                }
            }
        }
        return null
    }

    private companion object {
        const val MDNS_ADDR = "224.0.0.251"
        const val MDNS_PORT = 5353
        const val DNS_HEADER_BYTES = 12
        const val DNS_FLAG_RESPONSE = 0x8000
        const val DNS_LABEL_MASK = 0xc0
        const val DNS_POINTER_BITS = 0x3f
        const val DNS_TYPE_SRV = 33
        const val MAX_NAME_LABELS = 64
        const val RAW_PACKET_BYTES = 1500
        const val ENDPOINT_READY_ATTEMPTS = 20
        const val ENDPOINT_READY_RETRY_MS = 150L
        const val MAX_PENDING_PORTS = 8
    }
}

internal enum class LocalPortProbe { OCCUPIED, BLOCKED, UNOCCUPIED }

internal fun classifyPortBindErrno(errno: Int, eaddrinuse: Int, eacces: Int, eperm: Int): LocalPortProbe = when (errno) {
    eaddrinuse -> LocalPortProbe.OCCUPIED
    eacces, eperm -> LocalPortProbe.BLOCKED
    else -> LocalPortProbe.UNOCCUPIED
}

internal fun localWifiAddresses(context: Context): List<InetAddress> = runCatching {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    @Suppress("DEPRECATION") // Wi-Fi can be present even when it is not the default network.
    connectivity.allNetworks.flatMap { network ->
        val isWifi = connectivity.getNetworkCapabilities(network)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        if (isWifi) {
            connectivity.getLinkProperties(network)?.linkAddresses.orEmpty().map { it.address }
        } else {
            emptyList()
        }
    }.distinct()
}.getOrDefault(emptyList())

internal fun localAdbCandidates(
    advertised: List<InetAddress>,
    wifi: List<InetAddress>,
    loopbackOnly: Boolean
): List<InetAddress> {
    val local = advertised.filter { it.isLoopbackAddress || it in wifi }
    if (local.isEmpty()) return emptyList()
    // IPv4 loopback stays first; verified advertised addresses keep their IPv6 scope.
    val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    return if (loopbackOnly) listOf(loopback) else (listOf(loopback) + local).distinct()
}

internal fun InetAddress.localAdbAddressKind(): String =
    if (isLoopbackAddress) "loopback" else "wifi"

/**
 * Resolves discovered NSD services. Android 14+ uses [NsdManager.registerServiceInfoCallback] to
 * avoid legacy single-slot contention and receive address updates; Android 11–13 (or ROMs that
 * reject the callback API) fall back to serialized [NsdManager.resolveService].
 */
internal class AirNsdResolver {
    private val gate = Mutex()

    suspend fun resolve(
        manager: NsdManager,
        service: NsdServiceInfo,
        isCurrent: () -> Boolean,
        onDiagnostic: (String) -> Unit
    ): NsdServiceInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val modern = AirNsdResolverModern.resolve(manager, service, isCurrent, onDiagnostic, RESOLVE_TIMEOUT_MS)
            if (modern.handled) return modern.service
        }
        return resolveLegacy(manager, service, isCurrent, onDiagnostic)
    }

    @Suppress("DEPRECATION") // Android 11–13 use ResolveListener.
    private suspend fun resolveLegacy(
        manager: NsdManager,
        service: NsdServiceInfo,
        isCurrent: () -> Boolean,
        onDiagnostic: (String) -> Unit
    ): NsdServiceInfo? = gate.withLock {
        repeat(3) { attempt ->
            if (!isCurrent()) return@withLock null
            val result = CompletableDeferred<Resolution>()
            try {
                manager.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(service: NsdServiceInfo, errorCode: Int) {
                        result.complete(Resolution(errorCode = errorCode))
                    }

                    override fun onServiceResolved(service: NsdServiceInfo) {
                        result.complete(Resolution(service = service))
                    }
                })
            } catch (error: Exception) {
                onDiagnostic("nsd_resolve_exception ${error.javaClass.simpleName}")
                return@withLock null
            }
            val response = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { result.await() }
            if (!isCurrent()) return@withLock null
            if (response == null) {
                onDiagnostic("nsd_resolve_timeout")
                return@withLock null
            }
            response.service?.let { return@withLock it }
            onDiagnostic("nsd_resolve_failed code=${response.errorCode}")
            if (response.errorCode != NsdManager.FAILURE_ALREADY_ACTIVE || attempt == 2) return@withLock null
            delay(250L)
        }
        null
    }

    private data class Resolution(val service: NsdServiceInfo? = null, val errorCode: Int? = null)

    private companion object {
        const val RESOLVE_TIMEOUT_MS = 6_000L
    }
}