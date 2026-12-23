package com.usageguard.data.repo

import android.content.pm.PackageManager

/**
 * 应用级是否被停用（纯函数，可单测）：
 * 以实时 PackageManager 的 getApplicationEnabledSetting 为准，
 * DISABLED / DISABLED_USER / DISABLED_UNTIL_USED 才算停用；
 * ENABLED 直接算启用；DEFAULT 回退看 ApplicationInfo.enabled（false 才算停用）。
 */
fun isAppDisabled(enabledSetting: Int, appEnabled: Boolean): Boolean = when (enabledSetting) {
    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
    PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
    PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> true
    PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> false
    else -> !appEnabled // COMPONENT_ENABLED_STATE_DEFAULT
}
