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
    suspend fun batteryStatsDump(): String? = fallback.run("dumpsys batterystats")

    /** 单包 dumpsys package 输出；无可用通道返回 null。 */
    suspend fun packageDump(pkg: String): String? = fallback.run("dumpsys package $pkg")

    /** 电池健康节点：一次 shell 命令遍历 /sys/class/power_supply/{battery,BAT0,BAT1} 候选路径
     *  （cycle_count / charge_full / charge_full_design / health / temp / voltage_now），
     *  每读到一个值输出 "==路径/字段==\n值"；无可用通道返回 null。 */
    suspend fun batteryHealthDump(): String? = fallback.run(
        "for d in battery BAT0 BAT1; do p=/sys/class/power_supply/\$d; " +
            "for f in cycle_count charge_full charge_full_design health temp voltage_now; do " +
            "echo \"==\$d/\$f==\"; cat \$p/\$f 2>/dev/null; done; done; true"
    )

    /** 已安装（含已停用）包快照；缓存命中直接返回。 */
    suspend fun snapshots(): List<AppSnapshot> = withContext(Dispatchers.IO) {
        if (SystemQueryCache.dirty) {
            val v = fallback.snapshots(includeDisabled = true)
            SystemQueryCache.set(v)
            v
        } else {
            SystemQueryCache.value.orEmpty()
        }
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
            val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS or
                PackageManager.MATCH_DISABLED_COMPONENTS
            // 带 MATCH_DISABLED_COMPONENTS 优先；失败降级重试（去掉该 flag）
            val info: PackageInfo = runCatching { pm.getPackageInfo(pkg, flags) }.getOrElse {
                pm.getPackageInfo(
                    pkg,
                    PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                        PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS,
                )
            }
            val ai = info.applicationInfo ?: return@runCatching null
            val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pkg)

            // 安装来源：installingPackageName 优先，空则 initiatingPackageName；查应用名失败显示未知
            var sourceLabel: String? = null
            var sourcePkg: String? = null
            runCatching {
                val sp = if (android.os.Build.VERSION.SDK_INT >= 30) {
                    val src = pm.getInstallSourceInfo(pkg)
                    src.installingPackageName ?: src.initiatingPackageName
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstallerPackageName(pkg)
                }
                if (!sp.isNullOrBlank()) {
                    sourcePkg = sp
                    sourceLabel = runCatching {
                        pm.getApplicationLabel(pm.getApplicationInfo(sp, 0)).toString()
                    }.getOrNull()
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
            val libs = mutableListOf<Pair<String, String>>()
            runCatching {
                File(ai.nativeLibraryDir).listFiles()
                    ?.filter { it.isFile && it.name.endsWith(".so") }
                    ?.forEach { libs.add(it.name to (it.parentFile?.name ?: "unknown")) }
            }
            if (libs.isEmpty()) {
                runCatching {
                    ZipFile(ai.sourceDir).use { zip ->
                        zip.entries().asSequence()
                            .filter { !it.isDirectory && it.name.startsWith("lib/") && it.name.endsWith(".so") }
                            .forEach { e ->
                                val abi = e.name.substringAfter("lib/").substringBefore("/")
                                libs.add(e.name.substringAfterLast("/") to abi)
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

            AppArchiveRow(
                label = label,
                versionName = info.versionName ?: "未知",
                versionCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info),
                targetSdk = ai.targetSdkVersion,
                minSdk = ai.minSdkVersion,
                installedAt = Instant.ofEpochMilli(info.firstInstallTime),
                updatedAt = Instant.ofEpochMilli(info.lastUpdateTime),
                sourceLabel = sourceLabel,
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
