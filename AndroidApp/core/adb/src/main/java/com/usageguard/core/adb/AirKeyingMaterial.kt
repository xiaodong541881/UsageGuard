// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.usageguard.core.adb

import android.net.ssl.SSLSockets
import android.os.Build
import androidx.annotation.RequiresApi
import org.conscrypt.Conscrypt
import javax.net.ssl.SSLSocket

/** Android 12+ 使用平台 SSLSockets，旧系统走 Conscrypt；API 29+ 平台类单独隔离，避免 Android 8 校验加载。 */
internal object AirKeyingMaterial {
    fun export(socket: SSLSocket, label: String, context: ByteArray?, length: Int): ByteArray? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AirKeyingMaterialApi31.export(socket, label, context, length)
        } else {
            Conscrypt.exportKeyingMaterial(socket, label, context, length)
        }
}

@RequiresApi(Build.VERSION_CODES.S)
private object AirKeyingMaterialApi31 {
    fun export(socket: SSLSocket, label: String, context: ByteArray?, length: Int): ByteArray? =
        SSLSockets.exportKeyingMaterial(socket, label, context, length)
}