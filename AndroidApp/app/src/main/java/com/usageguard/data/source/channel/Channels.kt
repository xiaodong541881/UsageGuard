package com.usageguard.data.source.channel

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.usageguard.data.source.AppSnapshot
import com.usageguard.data.source.AppSourceClassifier
import com.usageguard.monitor.access.RootShell
import com.usageguard.monitor.access.ShizukuShell
import com.usageguard.core.adb.AirModePairingManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 只读命令通道（方案 v2.1 阶段一）：仅执行系统只读查询命令。 */
interface ReadChannel {
    val name: String
    /** 通道是否已就绪（Root 曾授权 / 无线已配对 / Shizuku 已授权运行）。 */
    val available: Boolean

    /** 执行只读命令并返回输出；不可用或执行失败返回 null。 */
    suspend fun run(command: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String?
}

/** 单条命令超时：与 MonitorManager 无线/Shizuku 通道执行保持一致量级。 */
const val DEFAULT_TIMEOUT_MS = 15_000L

/** 安装来源：API 30+ 用 getInstallSourceInfo；旧系统才走已弃用的 getInstallerPackageName（兼容 minSdk 26）。 */
@Suppress("DEPRECATION")
private fun legacyInstallerPackageName(pm: PackageManager, pkg: String): String? = pm.getInstallerPackageName(pkg)

fun installerPackageName(pm: PackageManager, pkg: String): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching {
            val src = pm.getInstallSourceInfo(pkg)
            val installing = src.installingPackageName
            val initiating = src.initiatingPackageName
            // 部分 ROM（如 MIUI/HyperOS）会对 ADB/本地侧载包把 installingPackageName
            // 误报为 com.android.vending；发起安装者为 com.android.shell 时应按侧载处理。
            if (installing == "com.android.vending" && initiating == "com.android.shell") null
            else installing
        }.getOrNull()
    } else {
        runCatching { legacyInstallerPackageName(pm, pkg) }.getOrNull()
    }

/** Root 通道：以 root 身份执行（RootShell.asRoot，经 su，仅 root 已就绪时尝试）。 */
class RootChannel(private val root: RootShell) : ReadChannel {
    override val name: String = "root"
    override val available: Boolean get() = root.ready || root.wasReady

    override suspend fun run(command: String, timeoutMs: Long): String? = withContext(Dispatchers.IO) {
        root.asRoot(command, timeoutMs)?.output?.takeIf { it.isNotBlank() }
    }
}

/** 无线调试通道：经已配对 adb 以 shell 身份执行。 */
class WirelessChannel(private val pairing: AirModePairingManager) : ReadChannel {
    override val name: String = "wireless"
    override val available: Boolean get() = pairing.isShellReady

    override suspend fun run(command: String, timeoutMs: Long): String? = withContext(Dispatchers.IO) {
        pairing.shell(command, timeoutMs)?.output?.takeIf { it.isNotBlank() }
    }
}

/** Shizuku 通道：经 Shizuku 以 shell 身份执行（授权且运行时可用）。 */
class ShizukuChannel(private val shizuku: ShizukuShell) : ReadChannel {
    override val name: String = "shizuku"
    override val available: Boolean get() = shizuku.state.value.ready

    override suspend fun run(command: String, timeoutMs: Long): String? = withContext(Dispatchers.IO) {
        (shizuku.shell(command, timeoutMs) as? ShizukuShell.Result.Completed)
            ?.output?.takeIf { it.isNotBlank() }
    }
}

/** PackageManager API 包清单来源（无 shell 通道时的最后回退，不执行任何命令）。 */
interface PmInventorySource {
    /** 已安装（含已停用）包快照；includeDisabled=false 时排除已停用。 */
    fun installedSnapshots(includeDisabled: Boolean): List<AppSnapshot>
}

/** PM API 实现：公共 API 无 overlayTarget 字段（overlay 系统应用由「无启动入口」规则归入系统组件）。 */
class AndroidPmInventorySource(private val context: Context) : PmInventorySource {
    private val pm = context.packageManager

    override fun installedSnapshots(includeDisabled: Boolean): List<AppSnapshot> {
        val packages = runCatching {
            pm.getInstalledPackages(PackageManager.MATCH_DISABLED_COMPONENTS)
        }.getOrElse { return emptyList() }
        val launcherSet = runCatching {
            pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0,
            ).mapNotNull { it.activityInfo?.packageName }.toSet()
        }.getOrDefault(emptySet())
        return packages.mapNotNull { p ->
            val pkg = p.packageName
            val ai = p.applicationInfo ?: return@mapNotNull null
            val system = (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0 ||
                AppSourceClassifier.inSystemPartition(ai.sourceDir)
            AppSnapshot(
                pkg = pkg,
                uid = ai.uid,
                sourceDir = ai.sourceDir,
                system = system,
                updatedSystemApp = (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
                overlayTarget = null,
                isOverlay = false,
                sharedUserId = p.sharedUserId,
                installer = installerPackageName(pm, pkg),
                hasLauncher = pkg in launcherSet,
                enabled = runCatching {
                    pm.getApplicationEnabledSetting(pkg) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                }.getOrDefault(true),
                suspended = if (android.os.Build.VERSION.SDK_INT >= 29) {
                    runCatching { pm.isPackageSuspended(pkg) }.getOrDefault(false)
                } else false,
                installed = true,
            )
        }
    }
}

/**
 * 通道回退执行器：按给定顺序尝试已就绪通道，取第一个成功输出；
 * 全部不可用或输出为空 → 返回 null（上层判失败或走 PM 回退）。
 * 通道与 PM 来源均为注入项，可纯 JVM 单测。
 */
class ChannelFallback(
    private val channels: () -> List<ReadChannel>,
    private val pm: PmInventorySource? = null,
) {
    /** 按顺序尝试通道；返回第一个非空输出。可指定单条命令超时与是否优先 Root（大输出 dump 走本地 root 更快）。 */
    suspend fun run(
        command: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        preferRoot: Boolean = false,
    ): String? {
        val list = channels().let { cs ->
            if (preferRoot) {
                val root = cs.filter { it.name == "root" }
                root + cs.filter { it.name != "root" }
            } else cs
        }
        for (ch in list) {
            if (!ch.available) continue
            val out = runCatching { ch.run(command, timeoutMs) }.getOrNull()
            if (!out.isNullOrBlank()) return out
        }
        return null
    }

    /**
     * 已安装（含已停用）包清单：三通道 shell 输出（pm list -U -i + dumpsys package packages
     *  + launcher + overlay 列表）→ 无通道或解析为空时回退 PM API。
     */
    suspend fun snapshots(includeDisabled: Boolean = true): List<AppSnapshot> =
        snapshotsFromChannels() ?: pmFallback(includeDisabled)

    /** 仅通过 shell 通道读取的包清单；无可用通道或解析为空返回 null（不写入缓存）。 */
    suspend fun snapshotsFromChannels(): List<AppSnapshot>? {
        val pmList = run("pm list packages -U -i --user 0") ?: return null
        // -u 同时带回保留数据的已卸载包（用于「已卸载」页与系统真实口径一致）
        val pmAll = run("pm list packages -u --user 0")
        val dump = run("dumpsys package packages") ?: return null
        val launcher = run(
            "cmd package query-activities --components --user 0 " +
                "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER",
        )
        val overlay = run("cmd overlay list --user 0")
        val parsed = com.usageguard.data.source.InventoryParser.inventory(
            pmList, dump, launcher, overlay, pmAll,
        )
        return parsed.takeIf { it.isNotEmpty() }
    }

    /**
     * 其他用户 / 应用分身 / 工作资料下的已安装包：先读 `pm list users`，再逐个非 0 用户读取包清单，
     * 按包名去重并带上所属 userId。无通道或没有多用户时返回空列表（不伪造数据）。
     */
    suspend fun otherUserSnapshots(): List<Pair<Int, AppSnapshot>> {
        val usersOut = run("pm list users") ?: return emptyList()
        val userIds = Regex("UserInfo\\{(\\d+):").findAll(usersOut)
            .mapNotNull { it.groupValues.getOrNull(1)?.toIntOrNull() }
            .filter { it != 0 }
            .distinct()
            .toList()
        if (userIds.isEmpty()) return emptyList()
        val dump = run("dumpsys package packages") ?: return emptyList()
        val out = ArrayList<Pair<Int, AppSnapshot>>()
        for (uid in userIds) {
            val pmList = run("pm list packages -U -i --user $uid") ?: continue
            val pmAll = run("pm list packages -u --user $uid")
            val launcher = run(
                "cmd package query-activities --components --user $uid " +
                    "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER",
            )
            val overlay = run("cmd overlay list --user $uid")
            val parsed = com.usageguard.data.source.InventoryParser.inventory(
                pmList, dump, launcher, overlay, pmAll,
            )
            parsed.filter { it.installed }.forEach { out.add(uid to it) }
        }
        return out
    }

    private fun pmFallback(includeDisabled: Boolean): List<AppSnapshot> =
        pm?.installedSnapshots(includeDisabled).orEmpty()
}
