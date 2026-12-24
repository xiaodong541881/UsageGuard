package com.usageguard.core.adb

import android.os.Build
import moe.shizuku.manager.adb.PairingContext
import org.conscrypt.Conscrypt
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.net.ssl.SSLSocket

/**
 * Wireless ADB pairing client: TLS handshake, TLS keying-material export, SPAKE2 exchange, and
 * PeerInfo exchange.
 */
internal class AirPairingClient(
    private val endpoint: InetSocketAddress,
    private val pairCode: String,
    private val adbKey: AirAdbKey,
    private val onStage: (String) -> Unit
) : Closeable {

    companion object {
        private const val TYPE_SPAKE2_MSG: Byte = 0
        private const val TYPE_PEER_INFO: Byte = 1
        private const val PACKET_VERSION: Byte = 1
        private const val PEER_INFO_BYTES = 8192
        private const val PEER_DATA_BYTES = 8191
        private const val KEY_TYPE_RSA_PUBLIC: Byte = 0
        private const val EXPORT_LABEL = "adb-label\u0000"
        private const val EXPORT_LENGTH = 64
        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val READ_TIMEOUT_MS = 8_000
        // Platform export starts at API 31; keep Conscrypt provider for Android 11 pairing only.
        private val android11Provider by lazy { Conscrypt.newProvider() }
    }

    private lateinit var input: DataInputStream
    private lateinit var output: DataOutputStream
    private val socket = Socket()
    private var pairingContext: PairingContext? = null

    override fun close() = socket.close()

    fun pair(): Boolean = use {
        onStage("tls_context")
        val sslContext = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            adbKey.sslContext
        } else {
            adbKey.createSslContext(android11Provider)
        }
        onStage("tcp")
        try {
            socket.tcpNoDelay = true
            socket.connect(endpoint, CONNECT_TIMEOUT_MS)
        } catch (error: IOException) {
            throw PairingEndpointException(error)
        }
        onStage("tls_handshake")
        val tlsSocket = try {
            sslContext.socketFactory.createSocket(
                socket,
                endpoint.address.hostAddress,
                endpoint.port,
                true
            ) as SSLSocket
        } catch (error: IOException) {
            throw PairingEndpointException(error)
        }
        tlsSocket.use paired@{ tls ->
            try {
                tls.soTimeout = READ_TIMEOUT_MS
                tls.startHandshake()
            } catch (error: IOException) {
                throw PairingEndpointException(error)
            }
            try {
                onStage("tls_export")
                setupTlsConnection(tls)
                onStage("spake2")
                if (!doExchangeMsgs()) return@paired false
                onStage("peer_info")
                doExchangePeerInfo()
            } finally {
                pairingContext?.destroy()
            }
        }
    }

    private fun setupTlsConnection(sslSocket: SSLSocket) {
        input = DataInputStream(sslSocket.inputStream)
        output = DataOutputStream(sslSocket.outputStream)

        val codeBytes = pairCode.toByteArray(Charsets.UTF_8)
        val keyingMaterial = exportKeyingMaterial(sslSocket)
        val password = codeBytes + keyingMaterial
        pairingContext = PairingContext.create(password)
            ?: throw IllegalStateException("Failed to create SPAKE2 PairingContext")
    }

    private fun doExchangeMsgs(): Boolean {
        val context = pairingContext ?: return false
        writePacket(TYPE_SPAKE2_MSG, context.msg)
        val (type, payload) = readPacket() ?: return false
        if (type != TYPE_SPAKE2_MSG) return false
        return context.initCipher(payload)
    }

    private fun doExchangePeerInfo(): Boolean {
        val context = pairingContext ?: return false

        val peerInfo = ByteBuffer.allocate(PEER_INFO_BYTES).order(ByteOrder.BIG_ENDIAN)
        peerInfo.put(KEY_TYPE_RSA_PUBLIC)
        val keyData = ByteArray(PEER_DATA_BYTES)
        val keyLength = minOf(adbKey.publicKeyBytes.size, PEER_DATA_BYTES)
        System.arraycopy(adbKey.publicKeyBytes, 0, keyData, 0, keyLength)
        peerInfo.put(keyData)

        val encrypted = context.encrypt(peerInfo.array()) ?: return false
        writePacket(TYPE_PEER_INFO, encrypted)

        val (type, payload) = readPacket() ?: return false
        if (type != TYPE_PEER_INFO) return false
        val decrypted = context.decrypt(payload) ?: return false
        return decrypted.size == PEER_INFO_BYTES
    }

    private fun writePacket(type: Byte, payload: ByteArray) {
        val header = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN)
        header.put(PACKET_VERSION)
        header.put(type)
        header.putInt(payload.size)
        output.write(header.array())
        output.write(payload)
        output.flush()
    }

    private fun readPacket(): Pair<Byte, ByteArray>? {
        val headerBytes = ByteArray(6)
        input.readFully(headerBytes)
        val header = ByteBuffer.wrap(headerBytes).order(ByteOrder.BIG_ENDIAN)
        val version = header.get()
        val type = header.get()
        val size = header.getInt()
        if (version != PACKET_VERSION || size <= 0 || size > 16384) return null
        val payload = ByteArray(size)
        input.readFully(payload)
        return type to payload
    }

    @Throws(IOException::class)
    private fun exportKeyingMaterial(socket: SSLSocket): ByteArray {
        val material = AirKeyingMaterial.export(socket, EXPORT_LABEL, null, EXPORT_LENGTH)
        return material ?: throw IOException("TLS keying material unavailable")
    }
}

internal class PairingEndpointException(cause: IOException) : IOException("Pairing endpoint unavailable", cause)