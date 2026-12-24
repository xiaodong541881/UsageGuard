package com.usageguard.core.adb

import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import java.net.InetAddress

/** Returns all resolved addresses on Android 14+, falling back to the single legacy host below it. */
internal fun NsdServiceInfo.compatHostAddresses(): List<InetAddress> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        NsdAddressesApi34.read(this)
    } else {
        @Suppress("DEPRECATION")
        listOfNotNull(host)
    }

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private object NsdAddressesApi34 {
    fun read(service: NsdServiceInfo): List<InetAddress> = service.hostAddresses
}