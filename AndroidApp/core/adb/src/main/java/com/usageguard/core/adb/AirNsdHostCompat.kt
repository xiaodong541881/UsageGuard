// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.usageguard.core.adb

import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import java.net.InetAddress

/** Android 14 新增 getHostAddresses；低版本回退 getHost，避免旧系统缺少方法引用。 */
internal fun NsdServiceInfo.compatHostAddresses(): List<InetAddress> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        AirNsdHostsApi34.hosts(this)
    } else {
        @Suppress("DEPRECATION")
        listOfNotNull(host)
    }

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private object AirNsdHostsApi34 {
    fun hosts(info: NsdServiceInfo): List<InetAddress> = info.hostAddresses
}