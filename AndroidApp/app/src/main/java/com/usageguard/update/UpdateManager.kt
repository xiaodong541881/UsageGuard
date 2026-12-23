package com.usageguard.update

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import com.usageguard.notify.Notifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * v1.9.0 应用内更新：GitHub 最新 Release 检查、每天一次自动检查、系统 DownloadManager 下载、
 * 安装确认与清理。联网只在检查/下载更新时发生，不上传任何本地数据。
 */
object UpdateManager {
    private const val API_LATEST = "https://api.github.com/repos/xiaodong541881/UsageGuard/releases/latest"
    private const val PREFS = "usageguard_update_prefs"

    private const val KEY_AUTO = "auto_check_update"
    private const val KEY_LAST_AUTO_DATE = "last_auto_check_date"
    private const val KEY_AVAILABLE_VERSION = "available_version"
    private const val KEY_AVAILABLE_URL = "available_url"
    private const val KEY_AVAILABLE_SIZE = "available_size"
    private const val KEY_AVAILABLE_SUMMARY = "available_summary"
    private const val KEY_SNOOZE_VERSION = "snooze_version"
    private const val KEY_SNOOZE_DATE = "snooze_date"
    private const val KEY_DOWNLOAD_ID = "download_id"
    private const val KEY_DOWNLOAD_VERSION = "download_version"
    private const val KEY_DOWNLOAD_FILE = "download_file"
    private const val KEY_DOWNLOAD_SIZE = "download_size"
    private const val KEY_PENDING_INSTALL = "pending_install_prompt"
    private const val KEY_WAITING_PERMISSION = "waiting_install_permission"
    private const val KEY_INSTALL_ATTEMPTED = "install_attempted"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private var appContext: Context? = null
    @Volatile private var initialized = false
    @Volatile private var foreground = false
    @Volatile private var pendingManual = false
    private var pollJob: Job? = null

    @Synchronized
    fun initialize(context: Context) {
        if (initialized && appContext != null) return
        val app = context.applicationContext
        appContext = app
        Notifier.ensureChannels(app)
        cleanupIfInstalled(app)
        val prefs = prefs(app)
        val available = readAvailable(prefs)
        val download = restoreDownload(app, prefs)
        _state.value = UpdateUiState(
            checking = false,
            available = available,
            autoCheck = prefs.getBoolean(KEY_AUTO, true),
            showDialog = false,
            download = download,
        )
        initialized = true
    }

    private fun requireContext(context: Context): Context {
        val app = context.applicationContext
        if (!initialized) initialize(app)
        return app
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun appPrefs(context: Context) =
        context.getSharedPreferences("usageguard_prefs", Context.MODE_PRIVATE)

    private fun versionName(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull() ?: "0"

    // ---------- 自动/手动检查 ----------

    /** App 回到前台时调用；每天第一次回到前台才触发一次自动检查（含隔天从后台切回）。 */
    fun onAppForeground(context: Context) {
        val app = requireContext(context)
        foreground = true
        if (!appPrefs(app).getBoolean("onboarded", false)) return
        val p = prefs(app)

        if (p.getBoolean(KEY_WAITING_PERMISSION, false)) {
            p.edit().putBoolean(KEY_WAITING_PERMISSION, false).apply()
            if (app.packageManager.canRequestPackageInstalls()) {
                requestInstallToken()
            } else if (_state.value.download is DownloadState.Downloaded) {
                // 用户未授予“安装未知应用”权限并返回：结束本次安装尝试并清理安装包，避免每次回前台都被阻塞。
                clearDownloadInternal(app, p)
                cleanupApkDir(app, keepVersion = null)
                _state.update { it.copy(download = DownloadState.Idle) }
                toast(app, "未授予安装权限，已取消本次安装")
            }
            return
        }

        // 已调起系统安装确认后回到本应用且当前版本未变化：视为取消安装，清理安装包与下载状态。
        if (p.getBoolean(KEY_INSTALL_ATTEMPTED, false)) {
            p.edit().putBoolean(KEY_INSTALL_ATTEMPTED, false).apply()
            val downloaded = _state.value.download
            if (downloaded is DownloadState.Downloaded &&
                compareVersion(versionName(app), downloaded.version) < 0
            ) {
                clearDownloadInternal(app, p)
                cleanupApkDir(app, keepVersion = null)
                _state.update { it.copy(download = DownloadState.Idle) }
            }
        }

        val download = _state.value.download
        if (download is DownloadState.Downloaded && p.getBoolean(KEY_PENDING_INSTALL, false)) {
            p.edit().putBoolean(KEY_PENDING_INSTALL, false).apply()
            requestInstallToken()
            return
        }
        if (download is DownloadState.Downloading || download is DownloadState.Downloaded) return

        if (!p.getBoolean(KEY_AUTO, true)) return
        val today = LocalDate.now().toString()
        if (p.getString(KEY_LAST_AUTO_DATE, null) != today) {
            p.edit().putString(KEY_LAST_AUTO_DATE, today).apply()
            checkForUpdate(app, manual = false)
        }
    }

    fun onAppBackground() {
        foreground = false
    }

    /** 首次引导结束后调用一次，让新安装用户当天就能按默认开启的自动检查执行。 */
    fun onOnboarded(context: Context) {
        onAppForeground(context)
    }

    fun manualCheck(context: Context) {
        val app = requireContext(context)
        checkForUpdate(app, manual = true)
    }

    /** 打开开关：持久化，并立刻按“当天已自动检查”执行一次。 */
    fun setAutoCheck(context: Context, enabled: Boolean) {
        val app = requireContext(context)
        val p = prefs(app)
        p.edit().putBoolean(KEY_AUTO, enabled).apply()
        _state.update { it.copy(autoCheck = enabled) }
        if (enabled) {
            p.edit().putString(KEY_LAST_AUTO_DATE, LocalDate.now().toString()).apply()
            checkForUpdate(app, manual = false)
        }
    }

    private fun checkForUpdate(app: Context, manual: Boolean) {
        if (_state.value.checking) {
            if (manual) pendingManual = true
            return
        }
        _state.update { it.copy(checking = true) }
        scope.launch {
            val result = runCatching { fetchLatestUpdate(app) }
            val manualResult = manual || pendingManual
            pendingManual = false
            result.onSuccess { latest ->
                val update = latest?.let {
                    AvailableUpdate(it.version, it.apkUrl, it.sizeBytes, it.summary)
                }
                val p = prefs(app)
                val current = versionName(app)
                if (update != null && isNewerVersion(update.version, current)) {
                    val previous = readAvailable(p)
                    val sameVersion = previous?.version == update.version
                    if (!sameVersion) {
                        clearDownloadInternal(app, p)
                        cleanupApkDir(app, keepVersion = null)
                    }
                    persistAvailable(p, update)
                    val currentState = _state.value
                    val keptDownload = if (sameVersion) currentState.download else DownloadState.Idle
                    val suppressed = !manualResult && isSnoozedToday(p, update.version)
                    _state.value = currentState.copy(
                        checking = false,
                        available = update,
                        download = keptDownload,
                        showDialog = manualResult || !suppressed,
                    )
                } else {
                    clearAvailableAndDownload(app, p)
                    _state.update {
                        it.copy(checking = false, available = null, download = DownloadState.Idle, showDialog = false)
                    }
                    if (manualResult) toast(app, "当前已是最新版本")
                }
            }.onFailure {
                _state.update { it.copy(checking = false) }
                if (manualResult) toast(app, "检查更新失败，请检查网络")
            }
        }
    }

    private fun fetchLatestUpdate(app: Context): LatestRelease? {
        val connection = (URL(API_LATEST).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "UsageGuard-Android/${versionName(app)}")
        }
        try {
            val code = connection.responseCode
            if (code != 200) throw IOException("HTTP $code")
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val release = parseLatestRelease(body)
            return release.takeIf { isNewerVersion(it.version, versionName(app)) }
        } finally {
            connection.disconnect()
        }
    }

    private fun persistAvailable(p: android.content.SharedPreferences, update: AvailableUpdate) {
        p.edit()
            .putString(KEY_AVAILABLE_VERSION, update.version)
            .putString(KEY_AVAILABLE_URL, update.apkUrl)
            .putLong(KEY_AVAILABLE_SIZE, update.sizeBytes)
            .putString(KEY_AVAILABLE_SUMMARY, update.summary.joinToString("\n"))
            .apply()
    }

    private fun readAvailable(p: android.content.SharedPreferences): AvailableUpdate? {
        val version = p.getString(KEY_AVAILABLE_VERSION, null)?.takeIf { it.isNotBlank() } ?: return null
        val url = p.getString(KEY_AVAILABLE_URL, null)?.takeIf { it.isNotBlank() } ?: return null
        val size = p.getLong(KEY_AVAILABLE_SIZE, -1L)
        val summary = p.getString(KEY_AVAILABLE_SUMMARY, "")
            .orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
        return AvailableUpdate(version, url, size, summary)
    }

    private fun isSnoozedToday(p: android.content.SharedPreferences, version: String): Boolean =
        p.getString(KEY_SNOOZE_VERSION, null) == version &&
            p.getString(KEY_SNOOZE_DATE, null) == LocalDate.now().toString()

    /** 点“稍后”：当天自动检查不再弹同一版本，但红点/有新版本保留；手动检查仍可弹。 */
    fun snooze(context: Context) {
        val app = requireContext(context)
        val version = _state.value.available?.version ?: _state.value.download.downloadVersionOrNull()
        if (version != null) {
            prefs(app).edit()
                .putString(KEY_SNOOZE_VERSION, version)
                .putString(KEY_SNOOZE_DATE, LocalDate.now().toString())
                .apply()
        }
        _state.update { it.copy(showDialog = false) }
    }

    private fun DownloadState.downloadVersionOrNull(): String? = when (this) {
        is DownloadState.Downloading -> version
        is DownloadState.Downloaded -> version
        is DownloadState.Failed -> version
        DownloadState.Idle -> null
    }

    // ---------- 下载 ----------

    /** 点击“下载并安装”：已有同版本完整包时直接复用并调起安装；否则用系统下载器下载。 */
    fun downloadAndInstall(context: Context) {
        val app = requireContext(context)
        val update = _state.value.available ?: readAvailable(prefs(app)) ?: return
        _state.update { it.copy(available = update, showDialog = true) }
        val p = prefs(app)
        val fileName = apkFileName(update.version)
        val file = updateFile(app, fileName)
        val download = _state.value.download
        if (download is DownloadState.Downloading && download.version == update.version) return
        if (download is DownloadState.Downloaded && download.version == update.version &&
            download.fileName == fileName && isValidApk(file, update.sizeBytes)
        ) {
            p.edit()
                .putString(KEY_DOWNLOAD_VERSION, update.version)
                .putString(KEY_DOWNLOAD_FILE, fileName)
                .putLong(KEY_DOWNLOAD_SIZE, update.sizeBytes)
                .apply()
            requestInstallToken()
            return
        }
        if (isValidApk(file, update.sizeBytes)) {
            clearPollJob()
            p.edit()
                .putString(KEY_DOWNLOAD_VERSION, update.version)
                .putString(KEY_DOWNLOAD_FILE, fileName)
                .putLong(KEY_DOWNLOAD_SIZE, update.sizeBytes)
                .putBoolean(KEY_PENDING_INSTALL, false)
                .apply()
            _state.update { it.copy(download = DownloadState.Downloaded(update.version, fileName)) }
            requestInstallToken()
            return
        }
        clearDownloadInternal(app, p)
        cleanupApkDir(app, keepVersion = null)
        startDownload(app, update, fileName, file)
    }

    private fun startDownload(app: Context, update: AvailableUpdate, fileName: String, file: File) {
        val dm = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        file.parentFile?.mkdirs()
        if (file.exists()) file.delete()
        val request = DownloadManager.Request(Uri.parse(update.apkUrl)).apply {
            setTitle("用量管家 v${update.version}")
            setDescription("正在下载新版本")
            setMimeType("application/vnd.android.package-archive")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_HIDDEN)
            setAllowedOverMetered(true)
            setAllowedOverRoaming(false)
            setDestinationInExternalFilesDir(app, "updates", fileName)
        }
        val id = runCatching { dm.enqueue(request) }.getOrElse { error ->
            _state.update {
                it.copy(download = DownloadState.Failed(update.version, "无法开始下载，请重试"))
            }
            toast(app, "无法开始下载：${error.message ?: "未知错误"}")
            return
        }
        prefs(app).edit()
            .putLong(KEY_DOWNLOAD_ID, id)
            .putString(KEY_DOWNLOAD_VERSION, update.version)
            .putString(KEY_DOWNLOAD_FILE, fileName)
            .putLong(KEY_DOWNLOAD_SIZE, update.sizeBytes)
            .putBoolean(KEY_PENDING_INSTALL, false)
            .apply()
        _state.update {
            it.copy(download = DownloadState.Downloading(update.version, 0L, update.sizeBytes))
        }
        startPolling(app, id, update.version, file, update.sizeBytes)
    }

    private fun startPolling(app: Context, id: Long, version: String, file: File, expectedSize: Long) {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            try {
                while (isActive) {
                    val info = queryDownload(app, id)
                    if (info == null) {
                        failDownload(app, version, file, "下载任务不存在，请重试")
                        return@launch
                    }
                    when (info.status) {
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            finishDownload(app, id, version, file, expectedSize)
                            return@launch
                        }
                        DownloadManager.STATUS_FAILED -> {
                            failDownload(app, version, file, "下载失败，请检查网络后重试")
                            return@launch
                        }
                        else -> {
                            val total = if (info.totalBytes > 0) info.totalBytes else expectedSize
                            _state.update {
                                it.copy(
                                    download = DownloadState.Downloading(
                                        version = version,
                                        downloadedBytes = info.downloadedBytes.coerceAtLeast(0L),
                                        totalBytes = total.coerceAtLeast(0L),
                                    )
                                )
                            }
                        }
                    }
                    delay(350L)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failDownload(app, version, file, "下载失败，请检查网络后重试")
            }
        }
    }

    fun cancelDownload(context: Context) {
        val app = requireContext(context)
        val download = _state.value.download
        if (download is DownloadState.Downloading) {
            clearPollJob()
            val p = prefs(app)
            val id = p.getLong(KEY_DOWNLOAD_ID, -1L)
            if (id != -1L) {
                runCatching { (app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(id) }
            }
            val fileName = p.getString(KEY_DOWNLOAD_FILE, null)
            if (fileName != null) updateFile(app, fileName).delete()
            clearDownloadPrefs(p)
        }
        _state.update { it.copy(download = DownloadState.Idle, showDialog = false) }
    }

    private fun clearPollJob() {
        pollJob?.cancel()
        pollJob = null
    }

    // ---------- 广播/完成/失败 ----------

    /** Manifest 广播接收器调用：App 退出后下载完成仍可发通知；App 在前台则交给 UI 调起安装。 */
    fun onDownloadCompleteBroadcast(context: Context, downloadId: Long) {
        val app = requireContext(context)
        if (downloadId <= 0L) return
        val p = prefs(app)
        if (p.getLong(KEY_DOWNLOAD_ID, -1L) != downloadId) return
        val version = p.getString(KEY_DOWNLOAD_VERSION, null) ?: return
        val fileName = p.getString(KEY_DOWNLOAD_FILE, null) ?: apkFileName(version)
        val file = updateFile(app, fileName)
        val expectedSize = p.getLong(KEY_DOWNLOAD_SIZE, -1L)
        val info = queryDownload(app, downloadId)
        if (info == null) {
            if (isValidApk(file, expectedSize)) {
                finishDownload(app, downloadId, version, file, expectedSize)
            }
            return
        }
        when (info.status) {
            DownloadManager.STATUS_SUCCESSFUL ->
                finishDownload(app, downloadId, version, file, expectedSize)
            DownloadManager.STATUS_FAILED ->
                failDownload(app, version, file, "下载失败，请检查网络后重试")
            else -> {
                if (pollJob?.isActive != true) startPolling(app, downloadId, version, file, expectedSize)
            }
        }
    }

    @Synchronized
    private fun finishDownload(app: Context, id: Long, version: String, file: File, expectedSize: Long) {
        val current = _state.value
        val p = prefs(app)
        if ((current.download as? DownloadState.Downloaded)?.version == version &&
            current.download.fileNameOrNull() == file.name
        ) {
            if (!foreground) {
                p.edit().putBoolean(KEY_PENDING_INSTALL, true).apply()
                Notifier.postUpdateReady(app, version)
            }
            return
        }
        if (!isValidApk(file, expectedSize)) {
            failDownloadLocked(app, version, file, "安装包校验失败，请重试")
            return
        }
        val available = current.available ?: readAvailable(p)
        if (available?.version != version) {
            file.delete()
            clearDownloadPrefs(p)
            _state.update { it.copy(download = DownloadState.Idle) }
            pollJob = null
            return
        }
        pollJob = null
        _state.update {
            it.copy(
                available = available,
                download = DownloadState.Downloaded(version, file.name),
            )
        }
        if (foreground) {
            p.edit().putBoolean(KEY_PENDING_INSTALL, false).apply()
            requestInstallToken()
        } else {
            p.edit().putBoolean(KEY_PENDING_INSTALL, true).apply()
            Notifier.postUpdateReady(app, version)
        }
        clearPollJob()
    }

    @Synchronized
    private fun failDownload(app: Context, version: String, file: File, message: String) {
        failDownloadLocked(app, version, file, message)
    }

    private fun failDownloadLocked(app: Context, version: String, file: File, message: String) {
        val p = prefs(app)
        val current = _state.value
        if ((current.download as? DownloadState.Downloaded)?.version == version &&
            current.download.fileNameOrNull() == file.name
        ) return
        clearPollJob()
        val id = p.getLong(KEY_DOWNLOAD_ID, -1L)
        if (id != -1L) {
            runCatching { (app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(id) }
        }
        if (file.exists()) file.delete()
        clearDownloadPrefs(p)
        _state.update { it.copy(download = DownloadState.Failed(version, message)) }
    }

    private fun DownloadState.fileNameOrNull(): String? =
        (this as? DownloadState.Downloaded)?.fileName

    private fun clearDownloadPrefs(p: android.content.SharedPreferences) {
        p.edit()
            .remove(KEY_DOWNLOAD_ID)
            .remove(KEY_DOWNLOAD_VERSION)
            .remove(KEY_DOWNLOAD_FILE)
            .remove(KEY_DOWNLOAD_SIZE)
            .remove(KEY_PENDING_INSTALL)
            .remove(KEY_INSTALL_ATTEMPTED)
            .apply()
    }

    private fun clearDownloadInternal(app: Context, p: android.content.SharedPreferences) {
        clearPollJob()
        val id = p.getLong(KEY_DOWNLOAD_ID, -1L)
        if (id != -1L) {
            runCatching { (app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(id) }
        }
        val fileName = p.getString(KEY_DOWNLOAD_FILE, null)
        if (fileName != null) updateFile(app, fileName).delete()
        clearDownloadPrefs(p)
    }

    private fun clearAvailableAndDownload(app: Context, p: android.content.SharedPreferences) {
        clearDownloadInternal(app, p)
        p.edit()
            .remove(KEY_AVAILABLE_VERSION)
            .remove(KEY_AVAILABLE_URL)
            .remove(KEY_AVAILABLE_SIZE)
            .remove(KEY_AVAILABLE_SUMMARY)
            .remove(KEY_SNOOZE_VERSION)
            .remove(KEY_SNOOZE_DATE)
            .remove(KEY_WAITING_PERMISSION)
            .apply()
        cleanupApkDir(app, keepVersion = null)
        _state.update { it.copy(download = DownloadState.Idle) }
    }

    // ---------- 恢复/清理 ----------

    private fun cleanupIfInstalled(app: Context) {
        val p = prefs(app)
        val current = versionName(app)
        val availableVersion = p.getString(KEY_AVAILABLE_VERSION, null)
        if (availableVersion != null && compareVersion(current, availableVersion) >= 0) {
            clearDownloadInternal(app, p)
            p.edit()
                .remove(KEY_AVAILABLE_VERSION)
                .remove(KEY_AVAILABLE_URL)
                .remove(KEY_AVAILABLE_SIZE)
                .remove(KEY_AVAILABLE_SUMMARY)
                .remove(KEY_SNOOZE_VERSION)
                .remove(KEY_SNOOZE_DATE)
                .remove(KEY_WAITING_PERMISSION)
                .apply()
            cleanupApkDir(app, keepVersion = null)
        }
        val downloadVersion = p.getString(KEY_DOWNLOAD_VERSION, null)
        if (downloadVersion != null && compareVersion(current, downloadVersion) >= 0) {
            clearDownloadInternal(app, p)
            cleanupApkDir(app, keepVersion = null)
        }
    }

    private fun restoreDownload(app: Context, p: android.content.SharedPreferences): DownloadState {
        val version = p.getString(KEY_DOWNLOAD_VERSION, null)
        if (version == null) {
            cleanupApkDir(app, keepVersion = null)
            return DownloadState.Idle
        }
        if (compareVersion(versionName(app), version) >= 0) {
            clearDownloadInternal(app, p)
            cleanupApkDir(app, keepVersion = null)
            return DownloadState.Idle
        }
        val fileName = p.getString(KEY_DOWNLOAD_FILE, null) ?: apkFileName(version)
        val file = updateFile(app, fileName)
        val expectedSize = p.getLong(KEY_DOWNLOAD_SIZE, -1L)
        val id = p.getLong(KEY_DOWNLOAD_ID, -1L)
        if (id != -1L) {
            when (val info = queryDownload(app, id)) {
                null -> {
                    if (isValidApk(file, expectedSize)) {
                        p.edit().putBoolean(KEY_PENDING_INSTALL, true).apply()
                        return DownloadState.Downloaded(version, fileName)
                    }
                    clearDownloadInternal(app, p)
                    return DownloadState.Idle
                }
                else -> when (info.status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        if (isValidApk(file, expectedSize)) {
                            p.edit().putBoolean(KEY_PENDING_INSTALL, true).apply()
                            return DownloadState.Downloaded(version, fileName)
                        }
                        clearDownloadInternal(app, p)
                        return DownloadState.Idle
                    }
                    DownloadManager.STATUS_FAILED -> {
                        clearDownloadInternal(app, p)
                        return DownloadState.Failed(version, "下载失败，请检查网络后重试")
                    }
                    else -> {
                        val total = if (info.totalBytes > 0) info.totalBytes else expectedSize
                        startPolling(app, id, version, file, expectedSize)
                        return DownloadState.Downloading(version, info.downloadedBytes.coerceAtLeast(0L), total.coerceAtLeast(0L))
                    }
                }
            }
        }
        if (isValidApk(file, expectedSize)) {
            p.edit().putBoolean(KEY_PENDING_INSTALL, true).apply()
            return DownloadState.Downloaded(version, fileName)
        }
        clearDownloadInternal(app, p)
        return DownloadState.Idle
    }

    private fun cleanupApkDir(app: Context, keepVersion: String?) {
        val dir = app.getExternalFilesDir("updates") ?: return
        val keepName = keepVersion?.let { apkFileName(it) }
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".apk", ignoreCase = true) && file.name != keepName) {
                file.delete()
            }
        }
    }

    // ---------- 安装 ----------

    /** 由 UI 在收到 installRequestToken 后调用：有权限直接调起系统安装确认，无权限先引导授权。 */
    fun launchInstaller(context: Context) {
        val app = requireContext(context)
        val p = prefs(app)
        val download = _state.value.download as? DownloadState.Downloaded ?: return
        val available = _state.value.available ?: readAvailable(p)
        if (available?.version != download.version && available != null &&
            !isNewerVersion(download.version, versionName(app))
        ) {
            clearDownloadInternal(app, p)
            _state.update { it.copy(download = DownloadState.Idle) }
            return
        }
        val file = updateFile(app, download.fileName)
        if (!isValidApk(file, available?.sizeBytes ?: p.getLong(KEY_DOWNLOAD_SIZE, -1L))) {
            failDownload(app, download.version, file, "安装包校验失败，请重试")
            _state.update { it.copy(showDialog = true) }
            return
        }
        p.edit().putBoolean(KEY_PENDING_INSTALL, false).apply()
        if (!app.packageManager.canRequestPackageInstalls()) {
            p.edit().putBoolean(KEY_WAITING_PERMISSION, true).apply()
            toast(app, "请允许安装未知应用，返回后将自动继续安装")
            val settings = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${app.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(settings) }.onFailure {
                p.edit().putBoolean(KEY_WAITING_PERMISSION, false).apply()
                toast(app, "无法打开安装权限设置")
            }
            return
        }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        val install = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        p.edit().putBoolean(KEY_INSTALL_ATTEMPTED, true).apply()
        runCatching { context.startActivity(install) }.onFailure {
            p.edit().putBoolean(KEY_INSTALL_ATTEMPTED, false).apply()
            toast(app, "无法打开系统安装界面")
        }
    }

    /** 点击“新版本已下载”通知进入 App 时调用。 */
    fun onInstallNotificationOpened(context: Context) {
        val app = requireContext(context)
        if (_state.value.download !is DownloadState.Downloaded) {
            val p = prefs(app)
            val version = p.getString(KEY_DOWNLOAD_VERSION, null)
            val fileName = p.getString(KEY_DOWNLOAD_FILE, null)
            if (version != null && fileName != null) {
                val file = updateFile(app, fileName)
                if (isValidApk(file, p.getLong(KEY_DOWNLOAD_SIZE, -1L))) {
                    _state.update { it.copy(download = DownloadState.Downloaded(version, fileName)) }
                }
            }
        }
        prefs(app).edit().putBoolean(KEY_PENDING_INSTALL, false).apply()
        requestInstallToken()
    }

    private fun requestInstallToken() {
        _state.update { it.copy(installRequestToken = it.installRequestToken + 1L) }
    }

    // ---------- 工具 ----------

    private fun apkFileName(version: String): String = "UsageGuard-v$version-release.apk"

    private fun updateFile(app: Context, fileName: String): File =
        File(app.getExternalFilesDir("updates"), fileName)

    private fun isValidApk(file: File, expectedSize: Long): Boolean {
        if (!file.isFile || file.length() <= 0) return false
        if (expectedSize > 0 && file.length() != expectedSize) return false
        return runCatching {
            file.inputStream().use { input ->
                val a = input.read()
                val b = input.read()
                a == 'P'.code && b == 'K'.code
            }
        }.getOrDefault(false)
    }

    private data class DownloadQuery(
        val status: Int,
        val downloadedBytes: Long,
        val totalBytes: Long,
    )

    private fun queryDownload(app: Context, id: Long): DownloadQuery? {
        val dm = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val cursor = dm.query(DownloadManager.Query().setFilterById(id)) ?: return null
        return cursor.use {
            if (!it.moveToFirst()) return null
            val statusCol = it.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val downloadedCol = it.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalCol = it.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            if (statusCol < 0) return null
            DownloadQuery(
                status = it.getInt(statusCol),
                downloadedBytes = if (downloadedCol >= 0) it.getLong(downloadedCol) else 0L,
                totalBytes = if (totalCol >= 0) it.getLong(totalCol) else -1L,
            )
        }
    }

    private fun toast(app: Context, message: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(app.applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }
}