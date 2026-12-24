package com.usageguard.core.adb

import android.net.ssl.SSLSockets
import android.os.Build
import androidx.annotation.RequiresApi
import org.conscrypt.Conscrypt
import javax.net.ssl.SSLSocket

/** Exports TLS keying material via the platform on Android 12+ and Conscrypt on older releases. */
internal object AirKeyingMaterial {
    fun export(socket: SSLSocket, label: String, context: ByteArray?, length: Int): ByteArray? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PlatformKeyingApi31.export(socket, label, context, length)
        } else {
            Conscrypt.exportKeyingMaterial(socket, label, context, length)
        }
}

/** Isolated so Android 8/9 class verification never resolves the API 31 platform class. */
@RequiresApi(Build.VERSION_CODES.S)
private object PlatformKeyingApi31 {
    fun export(socket: SSLSocket, label: String, context: ByteArray?, length: Int): ByteArray? =
        SSLSockets.exportKeyingMaterial(socket, label, context, length)
}