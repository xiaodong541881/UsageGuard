package com.usageguard.update

import java.util.Locale

/** 已发现的新版本信息（来自 GitHub Release，不含任何用户信息）。 */
data class AvailableUpdate(
    val version: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val summary: List<String>,
)

/** 下载状态在切页、切后台与回前台之间保持。 */
sealed interface DownloadState {
    data object Idle : DownloadState
    data class Downloading(
        val version: String,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : DownloadState {
        val percent: Int
            get() = if (totalBytes > 0) {
                ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
            } else 0
    }

    data class Downloaded(val version: String, val fileName: String) : DownloadState
    data class Failed(val version: String, val message: String) : DownloadState
}

data class UpdateUiState(
    val checking: Boolean = false,
    val available: AvailableUpdate? = null,
    val autoCheck: Boolean = true,
    val showDialog: Boolean = false,
    val download: DownloadState = DownloadState.Idle,
    /** 自增令牌：通知 UI 调起系统安装确认（或先引导安装未知应用权限）。 */
    val installRequestToken: Long = 0L,
)

/** 展示用文件大小：约 9.0 MB / 512 KB。 */
fun formatUpdateSize(bytes: Long): String {
    if (bytes <= 0) return "大小未知"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 0.1) String.format(Locale.US, "%.1f MB", mb)
    else String.format(Locale.US, "%.0f KB", bytes / 1024.0)
}