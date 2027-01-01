package com.usageguard.data.source

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Process
import android.app.usage.StorageStatsManager
import android.os.storage.StorageManager
import com.usageguard.data.repo.AppGraph
import com.usageguard.data.repo.AppArchiveRow
import com.usageguard.data.repo.ComponentRow
import com.usageguard.data.repo.isAppDisabled
import com.usageguard.data.source.channel.ChannelFallback
import com.usageguard.data.source.channel.AndroidPmInventorySource
import com.usageguard.data.source.channel.ReadChannel
import com.usageguard.data.source.channel.RootChannel
import com.usageguard.data.source.channel.ShizukuChannel
import com.usageguard.data.source.channel.WirelessChannel
import com.usageguard.monitor.MonitorManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.ZipFile

/**
 * 应用安装快照：分类所需的全部可采集事实（与采集通道无关）。
 * [source] 由六桶分类器计算（互斥、全函数）。
 */
data class AppSnapshot(
    val pkg: String,
    val uid: Int = -1,
    val sourceDir: String? = null,
    val system: Boolean = false,
    val updatedSystemApp: Boolean = false,
    val overlayTarget: String? = null,
    val isOverlay: Boolean = false,
    val sharedUserId: String? = null,
    val installer: String? = null,
    val hasLauncher: Boolean = false,
    val enabled: Boolean = true,
    val suspended: Boolean = false,
    val installed: Boolean = true,
) {
    val isDisabled: Boolean get() = !enabled
    val source: AppSource get() = AppSourceClassifier.classify(
        AppSourceInput(
            sourceDir = sourceDir,
            systemFlags = system,
            overlayTarget = overlayTarget,
            isOverlay = isOverlay,
            sharedUserId = sharedUserId,
            uid = uid,
            hasLauncher = hasLauncher,
            installer = installer,
        )
    )
}

/** 包清单缓存：通道切换 / 重配对 / 重授权后失效（仅置脏标记，下次查询时重建）。 */
object SystemQueryCache {
    @Volatile var value: List<AppSnapshot>? = null
        private set
    @Volatile var dirty: Boolean = true
        private set

    fun set(v: List<AppSnapshot>) {
        value = v
        dirty = false
    }

    fun invalidate() {
        dirty = true
    }
}

/**
 * 系统只读查询入口（方案 v2.1 阶段一）：
 *  - AppOps / 单包 dump：按「当前选中通道 → 其余已就绪通道」顺序取第一个可用通道执行；
 *  - 包清单：三通道 shell 输出 → 无通道时回退 PackageManager API；
 *  - 通道切换（MonitorManager.setMethod / refreshChecks）使缓存失效。
 * 仅执行只读命令（pm list / dumpsys / cmd package query-activities / cmd overlay list / dumpsys appops）。
 */
class SystemQuery(
    private val context: Context,
    private val monitor: () -> MonitorManager? = { AppGraph.monitor },
) {
    private val pm = AndroidPmInventorySource(context)
    private val snapMutex = Mutex()
    private val fallback = ChannelFallback(
        channels = { channels() },
        pm = pm,
    )

    /** 通道顺序：当前选中通道优先，其余按 Root → 无线 → Shizuku 偏好补齐。 */
    private fun channels(): List<ReadChannel> {
        val m = monitor() ?: return emptyList()
        // 基础模式不允许任何 shell 通道（Root/无线/Shizuku）；包清单走 PackageManager 回退。
        if (!m.isAdvancedMode) return emptyList()
        val root = RootChannel(m.root)
        val wireless = WirelessChannel(m.pairing)
        val shizuku = ShizukuChannel(m.shizuku)
        val selected = m.state.value.method
        val ordered = when (selected) {
            MonitorManager.Method.ROOT -> listOf(root, wireless, shizuku)
            MonitorManager.Method.WIRELESS -> listOf(wireless, root, shizuku)
            MonitorManager.Method.SHIZUKU -> listOf(shizuku, root, wireless)
            MonitorManager.Method.NETWORK -> listOf(root, wireless, shizuku)
        }
        return ordered
    }

    /** dumpsys appops 输出；无可用通道返回 null（上层据此判同步失败）。 */
    suspend fun appOpsDump(): String? = fallback.run("dumpsys appops")

    /** dumpsys batterystats 输出（第三批电池统计；无可用通道返回 null）。 */
    suspend fun batteryStatsDump(): String? =
        fallback.run("/system/bin/dumpsys batterystats --charged", timeoutMs = 60_000L, preferRoot = true)

    /** dumpsys batterystats 摘要（容量字段、起始时钟）；先取完整输出再在本地筛选，避免远程 shell 的 grep 环境差异。 */
    suspend fun batteryStatsSummary(): String? {
        val full = fallback.run(
            "/system/bin/dumpsys batterystats --charged",
            timeoutMs = 60_000L,
            preferRoot = true,
        ) ?: return null
        val lines = full.lineSequence()
            .map { it.trim() }
            .filter { line ->
                line.contains("Estimated battery capacity") ||
                    line.contains("Last learned battery capacity") ||
                    line.contains("Start clock time") ||
                    (line.contains("Capacity:") && line.contains("Computed drain"))
            }
            .take(20)
            .toList()
        return lines.joinToString("\n").takeIf { it.isNotBlank() }
    }

    suspend fun batteryHistoryDump(): String? =
        fallback.run("/system/bin/dumpsys batterystats", timeoutMs = 60_000L, preferRoot = true)

    /** dumpsys battery 输出（电量/温度/电压/技术/充电状态；无可用通道返回 null）。 */
    suspend fun batteryDump(): String? = fallback.run("/system/bin/dumpsys battery", timeoutMs = 15_000L)

    /** 经当前只读通道执行任意只读 shell 命令；无通道返回 null。 */
    suspend fun rawShell(command: String, timeoutMs: Long = 15_000L, preferRoot: Boolean = false): String? =
        fallback.run(command, timeoutMs, preferRoot)

    /** 单包 dumpsys package 输出；无可用通道返回 null。 */
    suspend fun packageDump(pkg: String): String? = fallback.run("dumpsys package $pkg")

    /** 电池健康节点：逐个读取 /sys/class/power_supply/{battery,bms,BAT0,BAT1} 与小米电量计
     *  /sys/class/xm_power/fg_master/{cyclecount,qmax_cyclecount} 候选路径，
     *  每读到一个值输出 "==路径/字段==\n值"；使用绝对路径避免远程 shell PATH 差异。 */
    suspend fun batteryHealthDump(): String? {
        val cmd = buildString {
            for (d in listOf("battery", "bms", "BAT0", "BAT1")) {
                for (f in listOf("cycle_count", "cycle_count_learned", "charge_full", "charge_full_design", "health", "temp", "voltage_now")) {
                    append("echo ==$d/$f==; ")
                    append("/system/bin/cat /sys/class/power_supply/$d/$f 2>/dev/null; ")
                }
            }
            for (f in listOf("cyclecount", "qmax_cyclecount")) {
                append("echo ==fg_master/$f==; ")
                append("/system/bin/cat /sys/class/xm_power/fg_master/$f 2>/dev/null; ")
            }
            append("true")
        }
        return fallback.run(cmd, timeoutMs = 15_000L, preferRoot = true)
    }

    /** 已安装（含已停用）包快照；缓存命中直接返回。
     *  只缓存 shell 通道解析出的完整包清单：PM API 回退（部分 ROM 安装来源不准）不写缓存，
     *  通道就绪后下一次查询会自动改走通道。 */
    suspend fun snapshots(): List<AppSnapshot> = withContext(Dispatchers.IO) {
        if (!SystemQueryCache.dirty) return@withContext SystemQueryCache.value.orEmpty()
        // 冷启动时首页、应用页与后台同步可能同时触发重建；串行化并二次检查，避免并发重复扫描 shell 通道。
        snapMutex.withLock {
            if (!SystemQueryCache.dirty) return@withLock SystemQueryCache.value.orEmpty()
            val fromChannels = fallback.snapshotsFromChannels()
            if (fromChannels != null) {
                val onlySelf = fromChannels.size == 1 && fromChannels.single().pkg == context.packageName
                if (!onlySelf) {
                    SystemQueryCache.set(fromChannels)
                    return@withLock fromChannels
                }
            }
            fallback.snapshots(includeDisabled = true)
        }
    }

    /** 其他用户 / 应用分身 / 工作资料下的已安装包；无通道或基础模式返回空列表。 */
    suspend fun otherUserSnapshots(): List<Pair<Int, AppSnapshot>> = withContext(Dispatchers.IO) {
        fallback.otherUserSnapshots()
    }

    fun invalidate() = SystemQueryCache.invalidate()

    /** 实时应用级停用判断（PackageManager 当前设置，与缓存扫描无关；包不存在 / 抛异常 → 不算停用）。 */
    suspend fun appDisabled(pkg: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val appContext = context.applicationContext
            val pm = appContext.packageManager
            isAppDisabled(
                pm.getApplicationEnabledSetting(pkg),
                pm.getApplicationInfo(pkg, 0).enabled,
            )
        }.getOrDefault(false)
    }

    /** 应用档案：PackageInfo 全量（含已禁用组件）+ 存储占用 + 签名指纹 + 原生库 + 安装来源（仅 PackageManager API，IO 线程）。 */
    // API 28 以下没有 signingInfo，需回退 deprecated 的 info.signatures（兼容 minSdk 26）
    @Suppress("DEPRECATION")
    suspend fun appArchive(pkg: String): AppArchiveRow? = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        runCatching {
            val pm = appContext.packageManager
            var flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS or
                PackageManager.MATCH_DISABLED_COMPONENTS
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                flags = flags or PackageManager.GET_SIGNING_CERTIFICATES
            }
            // 带 MATCH_DISABLED_COMPONENTS 优先；失败降级重试（去掉该 flag）
            val info: PackageInfo = runCatching { pm.getPackageInfo(pkg, flags) }.getOrElse {
                pm.getPackageInfo(
                    pkg,
                    PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                        PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS or
                        if (android.os.Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0,
                )
            }
            val ai = info.applicationInfo ?: return@runCatching null
            val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pkg)

            // 安装来源：优先以通道 `dumpsys package <pkg>` 的 installerPackageName / initiatingPackageName 为准，
            // 避免部分 ROM（MIUI/HyperOS）的 getInstallSourceInfo 把侧载包误报为 com.android.vending。
            var sourceLabel: String? = null
            var sourcePkg: String? = null
            var installerRaw: String? = null
            var initiatingRaw: String? = null
            runCatching {
                val dump = packageDump(pkg)
                if (!dump.isNullOrBlank()) {
                    val re = Regex("""\b(installerPackageName|initiatingPackageName|originatingPackageName)=(\S+)""")
                    for (m in re.findAll(dump)) {
                        val v = m.groupValues[2].takeIf { it != "null" && it.isNotBlank() }
                        when (m.groupValues[1]) {
                            "installerPackageName" -> installerRaw = v
                            "initiatingPackageName" -> initiatingRaw = v
                            "originatingPackageName" -> if (sourcePkg == null)
                                m.groupValues[2].takeIf { it != "null" && it.isNotBlank() }?.let { sourcePkg = it }
                        }
                    }
                }
            }
            if (installerRaw == null && initiatingRaw == null) {
                runCatching {
                    if (android.os.Build.VERSION.SDK_INT >= 30) {
                        val src = pm.getInstallSourceInfo(pkg)
                        installerRaw = src.installingPackageName?.takeIf { it.isNotBlank() }
                        initiatingRaw = src.initiatingPackageName?.takeIf { it.isNotBlank() }
                        // 与 installerPackageName 同一兼容处理：MIUI 对 ADB 侧载包误报 vending
                        if (installerRaw == "com.android.vending" && initiatingRaw == "com.android.shell") installerRaw = null
                    } else {
                        @Suppress("DEPRECATION")
                        installerRaw = pm.getInstallerPackageName(pkg)?.takeIf { it.isNotBlank() }
                    }
                }
            }
            val effectiveInstaller = installerRaw
            when {
                !effectiveInstaller.isNullOrBlank() -> {
                    sourcePkg = effectiveInstaller
                    sourceLabel = runCatching {
                        pm.getApplicationLabel(pm.getApplicationInfo(effectiveInstaller, 0)).toString()
                    }.getOrNull() ?: effectiveInstaller
                }
                initiatingRaw == "com.android.shell" -> {
                    sourcePkg = "com.android.shell"
                    sourceLabel = "ADB 调试安装"
                }
                initiatingRaw != null -> {
                    val init = initiatingRaw
                    sourcePkg = init
                    sourceLabel = runCatching {
                        pm.getApplicationLabel(pm.getApplicationInfo(init, 0)).toString()
                    }.getOrNull()?.let { "$it（本地安装）" } ?: "本地安装"
                }
                else -> {
                    sourceLabel = "本地安装（无商店来源）"
                    sourcePkg = null
                }
            }

            // 存储占用：SecurityException（未授权）→ null（页面显示「不可用」）
            var storage: Triple<Long, Long, Long>? = null
            runCatching {
                val sm = appContext.getSystemService(Context.STORAGE_STATS_SERVICE) as? StorageStatsManager
                    ?: return@runCatching
                val stats = sm.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle())
                storage = Triple(stats.appBytes, stats.dataBytes, stats.cacheBytes)
            }

            // 签名 SHA-256：apkContentsSigners → signingCertificateHistory → signatures 兜底
            var sha: String? = null
            runCatching {
                val sigs = if (android.os.Build.VERSION.SDK_INT >= 28) {
                    val signing = info.signingInfo
                    when {
                        signing == null -> @Suppress("DEPRECATION") info.signatures
                        signing.hasMultipleSigners() -> signing.apkContentsSigners
                        else -> signing.signingCertificateHistory ?: signing.apkContentsSigners
                    }
                } else {
                    @Suppress("DEPRECATION")
                    info.signatures
                }
                if (sigs != null && sigs.isNotEmpty()) {
                    val digest = MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray())
                    sha = digest.joinToString(":") { "%02X".format(it) }
                }
            }

            // 原生库：nativeLibraryDir 下 .so（父目录名作架构）；为空再扫 sourceDir zip lib/<abi>
            fun normalizeAbi(raw: String): String = when (raw.lowercase()) {
                "arm64" -> "arm64-v8a"
                "arm" -> "armeabi-v7a"
                "x64" -> "x86_64"
                "x86" -> "x86"
                "riscv" -> "riscv64"
                else -> raw
            }
            val libs = mutableListOf<Pair<String, String>>()
            runCatching {
                File(ai.nativeLibraryDir).listFiles()
                    ?.filter { it.isFile && it.name.endsWith(".so") }
                    ?.forEach { libs.add(it.name to normalizeAbi(it.parentFile?.name ?: "unknown")) }
            }
            if (libs.isEmpty()) {
                runCatching {
                    ZipFile(ai.sourceDir).use { zip ->
                        zip.entries().asSequence()
                            .filter { !it.isDirectory && it.name.startsWith("lib/") && it.name.endsWith(".so") }
                            .forEach { e ->
                                val abi = e.name.substringAfter("lib/").substringBefore("/")
                                libs.add(e.name.substringAfterLast("/") to normalizeAbi(abi))
                            }
                    }
                }
            }

            fun comps(list: Array<out ComponentInfo>?): List<ComponentRow> = list?.mapNotNull { c ->
                ComponentRow(c.name, c.exported, c.enabled)
            } ?: emptyList()

            val bootActions = setOf(
                "android.intent.action.BOOT_COMPLETED",
                "android.intent.action.LOCKED_BOOT_COMPLETED",
                "android.intent.action.QUICKBOOT_POWERON",
            )
            val bootReceiverNames = bootActions.flatMap { action ->
                runCatching {
                    pm.queryBroadcastReceivers(Intent(action), 0).mapNotNull { it.activityInfo?.name }
                }.getOrNull().orEmpty()
            }.toSet()
            val receivers = info.receivers?.mapNotNull { r ->
                ComponentRow(r.name, r.exported, r.enabled, bootReceiver = r.name in bootReceiverNames)
            } ?: emptyList()

            val unifiedSourceLabel = snapshots().firstOrNull { it.pkg == pkg }?.source?.label
                ?: AppSource.OTHER.label

            AppArchiveRow(
                label = label,
                versionName = info.versionName?.takeIf { it.isNotBlank() } ?: "",
                versionCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info),
                targetSdk = ai.targetSdkVersion,
                minSdk = ai.minSdkVersion,
                installedAt = Instant.ofEpochMilli(info.firstInstallTime),
                updatedAt = Instant.ofEpochMilli(info.lastUpdateTime),
                sourceLabel = unifiedSourceLabel,
                sourcePkg = sourcePkg,
                apkBytes = runCatching { File(ai.sourceDir).length() }.getOrDefault(0L),
                storageTotal = storage?.let { it.first + it.second + it.third },
                storageApp = storage?.first,
                storageData = storage?.second,
                storageCache = storage?.third,
                usesCleartext = (ai.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC) != 0,
                sha256 = sha,
                nativeLibs = libs.distinct(),
                activities = comps(info.activities),
                services = comps(info.services),
                receivers = receivers,
                providers = comps(info.providers),
                sourceDir = ai.sourceDir,
                dataDir = ai.dataDir,
                externalDir = "/storage/emulated/0/Android/data/$pkg",
            )
        }.getOrNull()
    }
}
