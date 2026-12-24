package com.usageguard.core.adb

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.Provider
import java.security.ProviderException
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.InvalidKeySpecException
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPrivateKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Arrays
import java.util.Base64
import javax.crypto.Cipher
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/** Local RSA identity used for wireless debugging pairing and authentication. */
class AirAdbKey private constructor(
    private val privateKey: PrivateKey,
    private val publicKey: RSAPublicKey,
    val publicKeyBytes: ByteArray
) {
    val sslContext: SSLContext by lazy { createSslContext() }

    /** Signs a 20-byte ADB auth token with PKCS#1 v1.5 / SHA-1 padding. */
    fun signToken(token: ByteArray): ByteArray {
        require(token.size == TOKEN_BYTES) { "ADB auth token must be $TOKEN_BYTES bytes, got ${token.size}" }
        val sha1DigestPrefix = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )
        val digestInfo = sha1DigestPrefix + token
        val block = ByteArray(KEY_BYTES)
        block[0] = 0
        block[1] = 1
        val zeroIndex = KEY_BYTES - digestInfo.size - 1
        Arrays.fill(block, 2, zeroIndex, 0xff.toByte())
        block[zeroIndex] = 0
        System.arraycopy(digestInfo, 0, block, KEY_BYTES - digestInfo.size, digestInfo.size)

        return Cipher.getInstance("RSA/ECB/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, privateKey)
            doFinal(block)
        }
    }

    /**
     * Builds the client TLS context for wireless debugging. adbd authenticates this app by its
     * paired or user-approved key, while adbd's own certificate is self-signed and regenerated,
     * so server trust checks are intentionally not used. All connections target this device over
     * loopback or its own Wi-Fi address.
     */
    @android.annotation.SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    internal fun createSslContext(provider: Provider? = null): SSLContext {
        val certificate = buildSelfSignedCertificate(privateKey, publicKey)
        val keyManager = object : X509ExtendedKeyManager() {
            private val keyAlias = "adb"

            private fun chooseRsa(keyTypes: Array<out String>?): String? =
                keyTypes?.firstOrNull { it == "RSA" }?.let { keyAlias }

            override fun chooseClientAlias(
                keyTypes: Array<out String>?,
                issuers: Array<out Principal>?,
                socket: Socket?
            ): String? = chooseRsa(keyTypes)

            override fun chooseEngineClientAlias(
                keyTypes: Array<out String>?,
                issuers: Array<out Principal>?,
                engine: SSLEngine?
            ): String? = chooseRsa(keyTypes)

            override fun chooseServerAlias(
                keyType: String?,
                issuers: Array<out Principal>?,
                socket: Socket?
            ): String? = null

            override fun chooseEngineServerAlias(
                keyType: String?,
                issuers: Array<out Principal>?,
                engine: SSLEngine?
            ): String? = null

            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

            override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
                if (alias == keyAlias) arrayOf(certificate) else null

            override fun getPrivateKey(alias: String?): PrivateKey? =
                if (alias == keyAlias) privateKey else null
        }
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val context = if (provider == null) {
            SSLContext.getInstance("TLS")
        } else {
            SSLContext.getInstance("TLS", provider)
        }
        return context.apply { init(arrayOf(keyManager), arrayOf(trustManager), null) }
    }

    companion object {
        private const val TOKEN_BYTES = 20
        private const val KEY_BITS = 2048
        private const val KEY_BYTES = KEY_BITS / 8
        private const val KEY_WORDS = KEY_BYTES / 4
        private const val ADB_PUBLIC_STRUCT_BYTES = 524
        private val mimeBase64 = Base64.getMimeEncoder(64, "\n".toByteArray(Charsets.UTF_8))

        private data class KeyPairMaterial(val privateKey: PrivateKey, val publicKey: RSAPublicKey)

        @Synchronized
        internal fun deleteFiles(privateKeyFile: File, publicKeyFile: File) {
            privateKeyFile.delete()
            publicKeyFile.delete()
        }

        @Synchronized
        internal fun loadOrCreate(
            privateKeyFile: File,
            publicKeyFile: File,
            replaceInvalidKey: Boolean = false,
            onRejectedKey: (InvalidAdbPrivateKeyException) -> Unit = {}
        ): AirAdbKey {
            val material = if (!privateKeyFile.exists()) {
                generateKeyPair(privateKeyFile)
            } else {
                try {
                    readStoredKey(privateKeyFile)
                } catch (error: InvalidAdbPrivateKeyException) {
                    onRejectedKey(error)
                    if (!replaceInvalidKey) throw error
                    generateKeyPair(privateKeyFile)
                }
            }
            val publicFileBytes = encodePublicKeyFile(material.publicKey)
            if (!publicKeyFile.exists() || !publicKeyFile.readBytes().contentEquals(publicFileBytes)) {
                publicKeyFile.parentFile?.mkdirs()
                publicKeyFile.writeBytes(publicFileBytes)
            }
            return AirAdbKey(material.privateKey, material.publicKey, publicFileBytes + 0.toByte())
        }

        private fun generateKeyPair(privateKeyFile: File): KeyPairMaterial {
            val encoded = try {
                KeyPairGenerator.getInstance("RSA").apply { initialize(KEY_BITS) }
                    .generateKeyPair().private.encoded
            } catch (error: GeneralSecurityException) {
                throw InvalidAdbPrivateKeyException("generate RSA key", error)
            } catch (error: ProviderException) {
                throw InvalidAdbPrivateKeyException("generate RSA key", error)
            } catch (error: IllegalArgumentException) {
                throw InvalidAdbPrivateKeyException("generate RSA key", error)
            } ?: throw InvalidAdbPrivateKeyException("RSA provider did not export a private key")
            // Validate the exact bytes future reads will see before replacing the stored key.
            val material = parsePrivateKey(encoded)
            privateKeyFile.parentFile?.mkdirs()
            val base64 = mimeBase64.encodeToString(encoded)
            val staged = File.createTempFile("adb-key-", ".tmp", privateKeyFile.parentFile)
            try {
                staged.writeText(
                    "-----BEGIN PRIVATE KEY-----\n$base64\n-----END PRIVATE KEY-----",
                    Charsets.UTF_8
                )
                Files.move(
                    staged.toPath(),
                    privateKeyFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } finally {
                staged.delete()
            }
            return material
        }

        private fun readStoredKey(file: File): KeyPairMaterial {
            val body = file.readText(Charsets.UTF_8)
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .filterNot { it.isWhitespace() }
            val der = try {
                Base64.getDecoder().decode(body)
            } catch (error: IllegalArgumentException) {
                throw InvalidAdbPrivateKeyException("Base64", error)
            }
            return parsePrivateKey(der)
        }

        private fun parsePrivateKey(der: ByteArray): KeyPairMaterial {
            try {
                val factory = KeyFactory.getInstance("RSA")
                val privateKey = factory.generatePrivate(PKCS8EncodedKeySpec(der))
                val publicSpec = if (privateKey is RSAPrivateCrtKey) {
                    RSAPublicKeySpec(privateKey.modulus, privateKey.publicExponent)
                } else {
                    // Android 12 may expose a complete PKCS#8 key as a plain RSAPrivateKey.
                    val embedded = readEmbeddedPublicKey(der)
                    val modulus = (privateKey as? RSAPrivateKey)?.modulus
                        ?: factory.getKeySpec(privateKey, RSAPrivateKeySpec::class.java).modulus
                    if (modulus != embedded.modulus) throw InvalidKeySpecException("RSA modulus mismatch")
                    embedded
                }
                val modulusBits = publicSpec.modulus.bitLength()
                if (modulusBits != KEY_BITS || !publicSpec.modulus.testBit(0)) {
                    throw InvalidAdbPrivateKeyException("invalid RSA modulus ($modulusBits bits)")
                }
                if (publicSpec.publicExponent.signum() <= 0 || publicSpec.publicExponent.bitLength() > 32) {
                    throw InvalidAdbPrivateKeyException("invalid RSA public exponent")
                }
                val publicKey = factory.generatePublic(publicSpec) as? RSAPublicKey
                    ?: throw InvalidKeySpecException("RSA public key required")
                return KeyPairMaterial(privateKey, publicKey)
            } catch (error: GeneralSecurityException) {
                throw InvalidAdbPrivateKeyException("read PKCS#8 RSA key", error)
            } catch (error: ProviderException) {
                throw InvalidAdbPrivateKeyException("read PKCS#8 RSA key", error)
            }
        }

        /** Extracts the public modulus/exponent from an already accepted PKCS#8 RSA structure. */
        private fun readEmbeddedPublicKey(der: ByteArray): RSAPublicKeySpec {
            val info = ByteBuffer.wrap(der).derElement(0x30)
            info.derElement(0x02)
            info.derElement(0x30)
            val rsa = info.derElement(0x04).derElement(0x30)
            rsa.derElement(0x02)
            return RSAPublicKeySpec(rsa.derInteger(), rsa.derInteger())
        }

        private fun ByteBuffer.derInteger(): BigInteger {
            val element = derElement(0x02)
            if (!element.hasRemaining()) throw InvalidKeySpecException("Empty RSA DER integer")
            return BigInteger(ByteArray(element.remaining()).also { element.get(it) })
        }

        private fun ByteBuffer.derElement(tag: Int): ByteBuffer {
            if (remaining() < 2 || (get().toInt() and 0xff) != tag) {
                throw InvalidKeySpecException("Unexpected RSA DER element")
            }
            val firstLength = get().toInt() and 0xff
            var length = firstLength.toLong()
            if (firstLength >= 0x80) {
                val count = firstLength and 0x7f
                if (count !in 1..4 || count > remaining()) {
                    throw InvalidKeySpecException("Invalid RSA DER length")
                }
                length = 0
                repeat(count) { length = (length shl 8) or (get().toLong() and 0xff) }
            }
            if (length > remaining()) throw InvalidKeySpecException("Truncated RSA DER element")
            val size = length.toInt()
            val body = slice().apply { limit(size) }
            position(position() + size)
            return body
        }

        private fun encodePublicKeyFile(publicKey: RSAPublicKey): ByteArray {
            val base64 = Base64.getEncoder().encodeToString(encodeAdbPublicStruct(publicKey))
            return "$base64 unknown@unknown".toByteArray(Charsets.UTF_8)
        }

        private fun encodeAdbPublicStruct(publicKey: RSAPublicKey): ByteArray {
            val twoTo32 = BigInteger.ZERO.setBit(32)
            val modulus = publicKey.modulus
            val n0Inv = modulus.remainder(twoTo32).modInverse(twoTo32).negate()
            val rr = BigInteger.ZERO.setBit(KEY_WORDS * 32)
                .modPow(BigInteger.valueOf(2), modulus)

            return ByteBuffer.allocate(ADB_PUBLIC_STRUCT_BYTES).order(ByteOrder.LITTLE_ENDIAN).run {
                putInt(KEY_WORDS)
                putInt(n0Inv.toInt())
                littleEndianWords(modulus).forEach { putInt(it) }
                littleEndianWords(rr).forEach { putInt(it) }
                putInt(publicKey.publicExponent.toInt())
                array()
            }
        }

        private fun littleEndianWords(value: BigInteger): IntArray {
            val words = IntArray(KEY_WORDS)
            val base = BigInteger.ZERO.setBit(32)
            var rest = value
            for (index in words.indices) {
                val (quotient, remainder) = rest.divideAndRemainder(base)
                words[index] = remainder.toInt()
                rest = quotient
            }
            return words
        }

        private fun buildSelfSignedCertificate(
            privateKey: PrivateKey,
            publicKey: RSAPublicKey
        ): X509Certificate {
            val rsaSha256 = derSequence(
                derOid("1.2.840.113549.1.1.11"),
                derNull()
            )
            val subject = derSequence(
                derSet(
                    derSequence(
                        derOid("2.5.4.3"),
                        derUtf8String("UsageGuard")
                    )
                )
            )
            val validity = derSequence(
                derGeneralizedTime("20200101000000Z"),
                derGeneralizedTime("20491231235959Z")
            )
            val tbs = derSequence(
                derInteger(BigInteger.ONE),
                rsaSha256,
                subject,
                validity,
                subject,
                publicKey.encoded
            )
            val signature = Signature.getInstance("SHA256withRSA").run {
                initSign(privateKey)
                update(tbs)
                sign()
            }
            val certificateDer = derSequence(tbs, rsaSha256, derBitString(signature))
            return CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certificateDer)) as X509Certificate
        }

        private fun derSequence(vararg values: ByteArray): ByteArray = derTagged(0x30, values.concat())
        private fun derSet(vararg values: ByteArray): ByteArray = derTagged(0x31, values.concat())
        private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)
        private fun derUtf8String(value: String): ByteArray = derTagged(0x0c, value.toByteArray(Charsets.UTF_8))
        private fun derGeneralizedTime(value: String): ByteArray =
            derTagged(0x18, value.toByteArray(Charsets.US_ASCII))
        private fun derBitString(value: ByteArray): ByteArray = derTagged(0x03, byteArrayOf(0) + value)

        private fun derInteger(value: BigInteger): ByteArray =
            derTagged(0x02, value.toByteArray())

        private fun derOid(value: String): ByteArray {
            val components = value.split(".").map { it.toLong() }
            val body = ByteArrayOutputStream()
            body.write((components[0] * 40 + components[1]).toInt())
            components.drop(2).forEach { component ->
                val stack = ArrayDeque<Byte>()
                var current = component
                stack.addFirst((current and 0x7f).toByte())
                current = current shr 7
                while (current > 0) {
                    stack.addFirst(((current and 0x7f) or 0x80).toByte())
                    current = current shr 7
                }
                stack.forEach { body.write(it.toInt()) }
            }
            return derTagged(0x06, body.toByteArray())
        }

        private fun derTagged(tag: Int, body: ByteArray): ByteArray =
            byteArrayOf(tag.toByte()) + derLength(body.size) + body

        private fun derLength(length: Int): ByteArray {
            if (length < 128) return byteArrayOf(length.toByte())
            var current = length
            val octets = ArrayDeque<Byte>()
            while (current > 0) {
                octets.addFirst((current and 0xff).toByte())
                current = current shr 8
            }
            return byteArrayOf((0x80 or octets.size).toByte()) + octets.toByteArray()
        }

        private fun Array<out ByteArray>.concat(): ByteArray {
            val out = ByteArrayOutputStream()
            forEach { out.write(it) }
            return out.toByteArray()
        }
    }
}

internal class InvalidAdbPrivateKeyException(private val stage: String, cause: Throwable? = null) :
    IOException("Invalid local ADB private key", cause) {
    val diagnostic: String get() = listOfNotNull(
        stage,
        (cause as? InvalidAdbPrivateKeyException)?.diagnostic ?: cause?.javaClass?.simpleName
    ).joinToString(": ")
}