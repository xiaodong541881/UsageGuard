package com.usageguard.core.probe

import android.content.Context
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.guard.ipc.probe.IProbeService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CompletableFuture

internal class ProbeService(
    private val context: Context,
    private val packageName: String,
    private val ownerUid: Int,
    private val dataDirectory: File,
    private val spool: EventSpool,
    private val accessWatcher: AccessWatcher,
    private val tracer: PerfettoTracer,
    private val connectionWatcher: ConnectionWatcher,
    private val onDetached: () -> Unit
) : IProbeService.Stub() {
    private val startedAt = SystemClock.elapsedRealtime()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val configFile = File(dataDirectory, "config.json")
    @Volatile var probeToken: String = ""
        private set
    @Volatile private var ownerToken: IBinder? = null
    @Volatile private var configuredOps: Set<String> = emptySet()

    val isAttached: Boolean get() = ownerToken?.isBinderAlive == true

    override fun protocolVersion(): Int = ProbeProtocol.VERSION

    override fun attach(token: IBinder) {
        requireOwner()
        ownerToken = token
        runCatching {
            token.linkToDeath({
                if (ownerToken === token) {
                    ownerToken = null
                    mainHandler.post(onDetached)
                }
            }, 0)
        }.onFailure {
            ownerToken = null
            mainHandler.post(onDetached)
        }
    }

    @Synchronized
    override fun configure(config: String) {
        requireOwner()
        if (stopping) return
        val parsed = JSONObject(config)
        val staged = File(configFile.parentFile, ".config.json")
        staged.writeText(parsed.toString())
        Files.move(
            staged.toPath(),
            configFile.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING
        )
        apply(parsed)
    }

    /** Keeps running across restarts with the last configuration delivered to the monitor. */
    fun restoreConfiguration() {
        if (configFile.exists()) apply(JSONObject(configFile.readText()))
    }

    private fun apply(config: JSONObject) {
        config.optString("probeToken").takeIf { it.isNotEmpty() }?.let { probeToken = it }
        spool.exclusions = MonitoringExclusions.parse(config.optJSONArray("exclusions"))
        // Zero keeps everything until read, subject only to the spool cap.
        config.optJSONObject("spool")?.let {
            spool.limitBytes = it.optLong("limitMb", 256) * 1024 * 1024
        }
        val opsArray = config.optJSONArray("ops") ?: JSONArray()
        val opList = (0 until opsArray.length()).map { opsArray.getString(it) }
        val selectedOps = opList.toSet()
        if (configuredOps != selectedOps) {
            configuredOps = selectedOps
            accessWatcher.watch(opList)
        }
        accessWatcher.watchProjection(config.optString("projectionOp").takeIf(String::isNotEmpty))
        val calls = config.optJSONObject("calls")
        val methods = calls?.optJSONArray("methods") ?: JSONArray()
        val network = config.optJSONObject("network")
        val providerOps = calls?.optJSONObject("providerOperations")?.let { mapping ->
            mapping.keys().asSequence()
                .mapNotNull { key -> key.toIntOrNull()?.let { it to mapping.getString(key) } }
                .toMap()
        }.orEmpty()
        tracer.configure(
            calls = calls?.optBoolean("enabled") == true,
            selected = (0 until methods.length()).map { methods.getString(it) },
            providerOperations = providerOps,
            packets = network?.optBoolean("enabled") == true && network.optBoolean("packets")
        )
        connectionWatcher.configure(
            network?.optBoolean("enabled") == true,
            network?.optLong("intervalMs") ?: 0L
        )
    }

    override fun readEvents(epoch: Long, afterSeq: Long, max: Int): String {
        requireOwner()
        return spool.read(epoch, afterSeq, max.coerceIn(1, MAX_EVENTS_PER_READ)).toString()
    }

    private data class DiscreteSnapshot(val from: Long, val rows: List<JSONObject>)
    private val discreteLock = Any()
    private var discreteSnapshot: DiscreteSnapshot? = null

    override fun readDiscreteHistory(fromTime: Long, offset: Int, max: Int): String {
        requireOwner()
        val latestOnly = Build.VERSION.SDK_INT == Build.VERSION_CODES.R && !dumpOptions.hasIncludeDiscrete
        if (!latestOnly && !dumpOptions.hasIncludeDiscrete) {
            return DiscreteHistory.page(emptyList(), 0, 1).toString()
        }
        synchronized(discreteLock) {
            val rows = if (offset == 0) {
                discreteSnapshot = null
                val parsed = if (latestOnly) {
                    val dump = runAppOpsDump(emptyList()) { it == DiscreteHistory.APP_OPS_STATE }
                    DiscreteHistory.parseLatest(
                        dump,
                        configuredOps,
                        fromTime,
                        System.currentTimeMillis(),
                        spool.exclusions
                    )
                } else {
                    DiscreteHistory.parse(
                        readAppOpsDump(discrete = true),
                        configuredOps,
                        fromTime,
                        spool.exclusions
                    )
                }
                parsed.also { discreteSnapshot = DiscreteSnapshot(fromTime, it) }
            } else {
                checkNotNull(discreteSnapshot?.takeIf { it.from == fromTime }?.rows) {
                    "Missing discrete AppOps snapshot"
                }
            }
            val page = DiscreteHistory.page(rows, offset, max.coerceIn(1, MAX_HISTORY_PER_READ))
            if (!page.getBoolean("more")) discreteSnapshot = null
            return page.toString()
        }
    }

    private data class HistorySnapshot(val since: Long, val slots: JSONArray)
    private val historyLock = Any()
    private var historySnapshot: HistorySnapshot? = null

    override fun readHistoricalOps(sinceTime: Long, skip: Int, max: Int): String {
        requireOwner()
        // Android 11 exposes last-access times but no historical counters.
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.R && !dumpOptions.hasHistory) return "[]"
        synchronized(historyLock) {
            val slots = if (skip == 0) {
                historySnapshot = null
                val dump = readAppOpsDump(discrete = false)
                val discreteDump = if (AppOpsHistoryTable.contains(dump, AppOpsHistoryTable.AGGREGATED)) {
                    readAppOpsDump(discrete = true)
                } else null
                AppOpsHistory.parse(
                    dump,
                    configuredOps,
                    sinceTime,
                    System.currentTimeMillis(),
                    spool.exclusions,
                    discreteDump,
                    ::isMakerOp
                ).also { historySnapshot = HistorySnapshot(sinceTime, it) }
            } else {
                checkNotNull(historySnapshot?.takeIf { it.since == sinceTime }?.slots) {
                    "Missing AppOps snapshot"
                }
            }
            if (skip >= slots.length()) {
                historySnapshot = null
                return "[]"
            }
            val page = JSONArray()
            val limit = minOf(slots.length(), skip + max.coerceIn(1, MAX_HISTORY_SLOTS))
            var chars = 2
            for (index in skip until limit) {
                val item = slots.get(index)
                val size = item.toString().length + 1
                if (page.length() > 0 && chars + size > MAX_HISTORY_PAGE_CHARS) break
                page.put(item)
                chars += size
            }
            return page.toString()
        }
    }

    private data class DumpOptions(
        val hasHistory: Boolean,
        val hasHistoryLimit: Boolean,
        val hasIncludeDiscrete: Boolean
    )

    private val dumpOptions by lazy {
        val help = Shell.run(listOf("dumpsys", "appops", "-h"))
        check(help.exitCode == 0 && !help.truncated) { "AppOps dump options could not be read" }
        val flags = help.output.lineSequence().map { it.trim().substringBefore(' ') }.toSet()
        DumpOptions(
            hasHistory = "--history" in flags || "--history-limit" in flags,
            hasHistoryLimit = "--history-limit" in flags,
            hasIncludeDiscrete = "--include-discrete" in flags
        )
    }

    private fun readAppOpsDump(discrete: Boolean): String {
        val hasHistoryLimit = dumpOptions.hasHistoryLimit
        val args = when {
            discrete && hasHistoryLimit -> listOf("--history", "--include-discrete", "0")
            discrete -> listOf("--include-discrete", "0")
            hasHistoryLimit -> listOf("--history", "--history-limit", "0")
            else -> listOf("--history")
        }
        return runAppOpsDump(args) { line ->
            if (discrete) {
                line == DiscreteHistory.SECTION || line == AppOpsHistoryTable.DISCRETE
            } else {
                line == AppOpsHistoryTable.AGGREGATED ||
                    (line.startsWith(AppOpsHistory.SECTION) &&
                        line.substringAfter(':').trimStart().startsWith("mode=HISTORICAL_MODE_ENABLED"))
            }
        }
    }

    private fun runAppOpsDump(args: List<String>, header: (String) -> Boolean): String {
        val result = Shell.run(listOf("dumpsys", "-t", "25", "appops") + args, timeoutMs = 30_000)
        check(
            result.exitCode == 0 && !result.truncated &&
                !result.output.contains("DUMP TIMEOUT") &&
                result.output.lineSequence().any { header(it.trim()) }
        ) { "AppOps history could not be read" }
        return result.output
    }

    /** Operations added by the device maker register either unknown names or ids far above AOSP's. */
    private fun isMakerOp(op: String): Boolean {
        val code = runCatching {
            android.app.AppOpsManager::class.java
                .getMethod("strOpToOp", String::class.java)
                .invoke(null, op) as Int
        }.getOrDefault(-1)
        return code < 0 || code >= FIRST_MAKER_OP
    }

    override fun footprint(): String {
        requireOwner()
        val status = runCatching { File("/proc/self/status").readLines() }.getOrDefault(emptyList())
        // Proportional memory avoids counting shared framework pages at full size as RSS does.
        val rollup = runCatching { File("/proc/self/smaps_rollup").readLines() }.getOrDefault(emptyList())
        fun kb(lines: List<String>, key: String): Long =
            lines.firstOrNull { it.startsWith("$key:") }
                ?.filter { it.isDigit() }?.toLongOrNull() ?: -1L
        val stat = runCatching {
            File("/proc/self/stat").readText().substringAfterLast(')').trim().split(' ')
        }.getOrDefault(emptyList())
        // Fields 14 and 15 of /proc/<pid>/stat are utime and stime, i.e. indices 11 and 12 after the name.
        val ticks = (stat.getOrNull(11)?.toLongOrNull() ?: 0L) +
            (stat.getOrNull(12)?.toLongOrNull() ?: 0L)
        return JSONObject()
            .put("pid", android.os.Process.myPid())
            .put("pssKb", kb(rollup, "Pss"))
            .put("privateDirtyKb", kb(rollup, "Private_Dirty"))
            .put("threads", kb(status, "Threads"))
            .put("cpuMs", ticks * 10)
            .put("uptimeMs", SystemClock.elapsedRealtime() - startedAt)
            .put("spoolBytes", spool.sizeBytes())
            .toString()
    }

    override fun diagnostics(): String {
        requireOwner()
        val logFile = File(dataDirectory, "probe.log")
        val tail = runCatching {
            java.io.RandomAccessFile(logFile, "r").use { file ->
                val start = (file.length() - DIAGNOSTIC_LOG_BYTES).coerceAtLeast(0L)
                file.seek(start)
                ByteArray((file.length() - start).toInt()).also(file::readFully).toString(Charsets.UTF_8)
                    // Drop a line cut at the start of the window.
                    .let { if (start > 0) it.substringAfter('\n') else it }
            }
        }.getOrElse { "unreadable: ${it.javaClass.simpleName}" }
        return JSONObject()
            .put("uid", android.os.Process.myUid())
            .put("pid", android.os.Process.myPid())
            .put("context", ProbeMain.selinuxContext())
            .put("uptimeMs", SystemClock.elapsedRealtime() - startedAt)
            .put("spoolBytes", spool.sizeBytes())
            .put("spoolSeq", spool.lastSequence())
            .put("spoolWriteFailures", spool.writeFailureCount)
            .apply { spool.lastWriteError?.let { put("spoolLastError", it) } }
            .put("log", tail)
            .toString()
    }

    private var stopPartial: Boolean? = null
    @Volatile private var stopping = false
    val isRecording get() = !stopping
    var finishEventLog: () -> Unit = {}

    @Synchronized
    override fun finishRecording(): Boolean {
        requireOwner()
        stopPartial?.let { return it }
        stopping = true
        accessWatcher.finishRecording()
        val traceIncomplete = runCatching { tracer.finishRecording() }.onFailure {
            ProbeMain.log("perfetto finish failed: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrDefault(true)
        val connectionsIncomplete = runCatching { connectionWatcher.finishRecording() }.onFailure {
            ProbeMain.log("connections finish failed: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrDefault(true)
        runCatching { finishEventLog() }.onFailure {
            ProbeMain.log("event log finish failed: ${it.javaClass.simpleName}: ${it.message}")
        }
        val partial = traceIncomplete || connectionsIncomplete
        val reason = if (partial) ProbeProtocol.STOP_PARTIAL_TRACE else "requested"
        spool.append(
            JSONObject()
                .put("kind", "monitor")
                .put("state", "stop")
                .put("reason", reason)
                .put("t", System.currentTimeMillis())
        )
        stopPartial = partial
        // The app follows with shutdown after reading the rest. If none arrives, exit so a stopped
        // monitor is not mistaken for a live one.
        mainHandler.postDelayed({ ProbeMain.exit(0, "stopped and no shutdown followed") }, STOPPED_EXIT_MS)
        return partial
    }

    override fun shutdown() {
        requireOwner()
        runCatching { finishRecording() }.onFailure {
            ProbeMain.log("shutdown finishRecording failed: ${it.javaClass.simpleName}: ${it.message}")
        }
        mainHandler.postDelayed({ ProbeMain.exit(0, "shutdown requested") }, 100)
    }

    private val accessTool by lazy { AppAccess(context, dataDirectory, packageName) }

    override fun appAccess(packageName: String, uid: Int, action: String, permission: String, expert: Boolean): String {
        requireOwner()
        require(PACKAGE_NAME.matches(packageName))
        val user = Binder.getCallingUid() / PER_USER_RANGE
        val identity = Binder.clearCallingIdentity()
        return try {
            accessTool.run(packageName, uid, user, action, permission, expert).toString()
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun ownedNetworkRules(): String {
        requireOwner()
        val user = Binder.getCallingUid() / PER_USER_RANGE
        val identity = Binder.clearCallingIdentity()
        return try {
            accessTool.ownedNetworkRules(user).toString()
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun ownedChanges(): String {
        requireOwner()
        val user = Binder.getCallingUid() / PER_USER_RANGE
        val identity = Binder.clearCallingIdentity()
        return try {
            accessTool.ownedChanges(user).toString()
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun capabilities(ops: String): String {
        requireOwner()
        val user = Binder.getCallingUid() / PER_USER_RANGE
        val identity = Binder.clearCallingIdentity()
        return try {
            val names = ops.split(',').map(String::trim).filter(String::isNotEmpty)
            accessTool.capabilities(user, names).toString()
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun packagePermissions(packages: String, permissions: String): String {
        requireOwner()
        val user = Binder.getCallingUid() / PER_USER_RANGE
        val names = packages.split(',')
            .map(String::trim)
            .filter { PACKAGE_NAME.matches(it) }
            .distinct()
        require(names.size <= ProbeProtocol.MAX_PERMISSION_PACKAGES) { "too many packages" }
        val wanted = permissions.split(',').map(String::trim).filter(String::isNotEmpty).toSet()
        val identity = Binder.clearCallingIdentity()
        return try {
            accessTool.packagePermissions(user, names, wanted).toString()
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    private val apkInspector = PackageApks(context)

    private inline fun <T> inspectApks(pkg: String, uid: Int, read: (Int) -> T): T {
        requireOwner()
        val user = Binder.getCallingUid() / PER_USER_RANGE
        require(PACKAGE_NAME.matches(pkg) && pkg != packageName && uid >= 0 && uid / PER_USER_RANGE == user)
        val identity = Binder.clearCallingIdentity()
        return try {
            read(user)
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun packageApks(packageName: String, uid: Int): String =
        inspectApks(packageName, uid) { apkInspector.describe(packageName, uid, it) }

    override fun openPackageApk(
        packageName: String,
        uid: Int,
        index: Int,
        token: String
    ): android.os.ParcelFileDescriptor =
        inspectApks(packageName, uid) { apkInspector.open(packageName, uid, it, index, token) }

    override fun managePackage(
        action: String,
        packageName: String,
        backedUpVersion: Long,
        keepData: Boolean,
        resetUpdates: Boolean
    ): String {
        requireOwner()
        // The app decides what is allowed; the monitor only rejects invalid or self-targeted requests.
        require(PACKAGE_NAME.matches(packageName)) { "not a package name" }
        require(packageName != this.packageName) { "the monitor does not change its own app" }
        val user = Binder.getCallingUid() / PER_USER_RANGE
        val target = listOf("--user", "$user", packageName)
        require(!resetUpdates || (action == "remove" && !keepData))
        val started = System.currentTimeMillis()
        val response = when (action) {
            "disable" -> changeEnabled(
                listOf("pm", "disable-user") + target,
                user,
                packageName,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
            )
            "enable" -> changeEnabled(
                listOf("pm", "enable") + target,
                user,
                packageName,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            )
            "suspend" -> {
                val before = runCatching {
                    readPackageDump(packageName, user)?.userStates?.get(packageName)
                }.getOrNull()
                if (before == null || !before.installed || before.suspended != false) {
                    return manageResult(false, "")
                }
                changePackageState(listOf("pm", "suspend") + target, user, packageName) {
                    it.installed && it.suspended == true && it.suspendedByShell
                }
            }
            "unsuspend" -> changePackageState(
                listOf("pm", "unsuspend") + target, user, packageName
            ) { it.installed && it.suspended == false }
            "remove" -> {
                val identity = Binder.clearCallingIdentity()
                try {
                    removePreinstalled(packageName, user, keepData, resetUpdates)
                } finally {
                    Binder.restoreCallingIdentity(identity)
                }
            }
            "restore" -> changePackageState(
                listOf("cmd", "package", "install-existing") + target, user, packageName
            ) { it.installed }
            // This user only: copies in work profiles or secondary users remain installed.
            "uninstall" -> {
                require(backedUpVersion >= 0)
                val (ok, output) = runPm(
                    listOf("pm", "uninstall", "--versionCode", "$backedUpVersion") + target
                )
                val failure = PackageChangeFailure.uninstall(ok, output, installedForUser(packageName, user))
                manageResult(failure == null, output, failure)
            }
            "reinstall" -> {
                val (ok, output) = reinstall(user, packageName)
                if (ok && installedForUser(packageName, user) != true) {
                    manageResult(false, output, PackageChangeFailure.UNVERIFIED)
                } else {
                    manageResult(ok, output)
                }
            }
            // Force-stop through the root/shell channel; restricted channels report failure upstream.
            "force_stop" -> {
                val (ok, output) = runPm(listOf("am", "force-stop", "--user", "$user", packageName))
                manageResult(ok, output)
            }
            else -> throw IllegalArgumentException("unknown action $action")
        }
        if (action != "remove" && action != "disable") return response
        val result = JSONObject(response)
        val failure = result.optString("failure")
        if (failure !in setOf(
                PackageChangeFailure.NOT_APPLIED.name,
                PackageChangeFailure.RESET_ONLY.name,
                PackageChangeFailure.POLICY_BLOCKED.name,
                PackageChangeFailure.PERMISSION_DENIED.name
            )
        ) return response
        val evidence = PackageProtection.query(packageName, action == "disable", started) ?: return response
        if (failure != PackageChangeFailure.RESET_ONLY.name) {
            result.put("failure", PackageChangeFailure.VENDOR_BLOCKED.name)
        }
        return result.put("output", evidence).toString()
    }

    private fun removePreinstalled(pkg: String, user: Int, keepData: Boolean, resetUpdates: Boolean): String {
        fun installed() = runCatching {
            readPackageDump(pkg, user)?.userStates?.get(pkg)?.installed
        }.getOrNull()
        // Command removal is safe only before the first installer call, never after a lost reply.
        val installer = try {
            SystemInstaller(pkg, user)
        } catch (error: ReflectiveOperationException) {
            if (resetUpdates) {
                return manageResult(false, error.toString(), PackageChangeFailure.UNVERIFIED)
            }
            val command = listOf("pm", "uninstall") +
                (if (keepData) listOf("-k") else emptyList()) +
                listOf("--user", "$user", pkg)
            val (ok, output) = runPm(command)
            val failure = PackageChangeFailure.uninstall(ok, output, installed())
            return manageResult(
                failure == null,
                output,
                failure,
                running = if (failure == null) packageProcessRunning(pkg, user) else null,
                path = "pm"
            )
        }
        val result = runCatching {
            removeSystemApp(keepData, resetUpdates, installer::target, ::installed, installer::uninstall)
        }.getOrElse { RemovalResult(PackageChangeFailure.UNVERIFIED, it.toString()) }
        return manageResult(
            result.failure == null,
            result.detail,
            result.failure,
            running = if (result.failure == null) packageProcessRunning(pkg, user) else null,
            path = "installer"
        )
    }

    private fun manageResult(
        ok: Boolean,
        output: String,
        failure: PackageChangeFailure? = null,
        running: Boolean? = null,
        path: String? = null
    ) = JSONObject().put("ok", ok).put("output", output.take(MAX_OUTPUT)).apply {
        if (!ok) (failure ?: PackageChangeFailure.fromCommandOutput(output))?.let { put("failure", it.name) }
        if (running != null) put("running", running)
        if (path != null) put("path", path)
    }.toString()

    private fun changeEnabled(command: List<String>, user: Int, pkg: String, target: Int): String {
        val identity = Binder.clearCallingIdentity()
        val change = try {
            changeEnabledSetting(target, { readEnabled(pkg, user) }, { runEnabledCommand(command) }) {
                PackageEnabledBinder.write(pkg, user, target)
            }
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
        val result = if (target == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER) {
            change.confirmDisabled(pkg) { packageList("-d", "--user", "$user", pkg) }
        } else {
            change
        }
        if (result.failure != null || result.path == "pm,binder") {
            ProbeMain.log("Package enable state $target: ${result.attempts}")
        }
        val running = if (result.failure == null &&
            target == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
        ) {
            packageProcessRunning(pkg, user)
        } else null
        return manageResult(result.failure == null, result.output, result.failure, running, result.path)
    }

    private fun readEnabled(pkg: String, user: Int): Int? = PackageEnabledBinder.read(pkg, user)
        ?: runCatching {
            readPackageDump(pkg, user)?.userStates?.get(pkg)?.takeIf { it.installed }?.enabled
        }.getOrNull()

    private fun runEnabledCommand(command: List<String>): PackageCommand = try {
        val result = Shell.run(command, timeoutMs = 60_000)
        val output = result.output.trim()
        val outcome = when {
            PackageChangeFailure.fromCommandOutput(output) == PackageChangeFailure.PERMISSION_DENIED ->
                PackageCommandOutcome.DENIED
            result.truncated -> PackageCommandOutcome.UNKNOWN
            else -> PackageCommandOutcome.FINISHED
        }
        PackageCommand(outcome, output)
    } catch (error: Shell.StartFailed) {
        PackageCommand(PackageCommandOutcome.UNAVAILABLE, error.toString())
    } catch (error: Exception) {
        PackageCommand(PackageCommandOutcome.UNKNOWN, error.toString())
    }

    /** Runs a package command; pm reports "Success" or state, and failures exit non-zero or name the error. */
    private fun runPm(command: List<String>): Pair<Boolean, String> {
        val result = runCatching { Shell.run(command, timeoutMs = 60_000) }
        val output = result.getOrNull()?.output?.trim() ?: result.exceptionOrNull()?.message.orEmpty()
        val ok = result.getOrNull()?.let { run ->
            run.exitCode == 0 && !run.truncated &&
                !run.output.contains("Failure") &&
                !run.output.contains("Error") &&
                !run.output.contains("Exception") &&
                PackageChangeFailure.fromCommandOutput(output) == null
        } == true
        return ok to output
    }

    /** Reads back the active package entry for the same user before claiming the requested state. */
    private fun changePackageState(
        command: List<String>,
        user: Int,
        pkg: String,
        checkRunning: Boolean = false,
        matches: (PackageDump.UserState) -> Boolean
    ): String {
        val (ok, output) = runPm(command)
        if (!ok) return manageResult(false, output)
        val state = runCatching {
            readPackageDump(pkg, user)?.userStates?.get(pkg)
        }.getOrNull() ?: return manageResult(false, output, failure = PackageChangeFailure.UNVERIFIED)
        if (!matches(state)) return manageResult(false, output, failure = PackageChangeFailure.NOT_APPLIED)
        val running = if (checkRunning) packageProcessRunning(pkg, user) else null
        return manageResult(true, output, running = running)
    }

    private fun installedForUser(pkg: String, user: Int): Boolean? =
        packageList("--user", "$user")?.let { PackageInventory.installed(it, pkg) }

    override fun packageState(packageName: String, checkRunning: Boolean): String {
        requireOwner()
        require(PACKAGE_NAME.matches(packageName)) { "not a package name" }
        val user = Binder.getCallingUid() / PER_USER_RANGE
        val state = runCatching {
            readPackageDump(packageName, user)?.userStates?.get(packageName)
        }.getOrNull() ?: return JSONObject()
            .put("installed", installedForUser(packageName, user))
            .toString()
        return JSONObject()
            .put("installed", state.installed)
            .put("enabled", state.enabled)
            .put("suspended", state.suspended == true)
            .apply {
                if (checkRunning) {
                    packageProcessRunning(packageName, user)?.let { put("running", it) }
                }
            }
            .toString()
    }

    private fun packageProcessRunning(pkg: String, user: Int): Boolean? = runCatching {
        val result = Shell.run(listOf("dumpsys", "activity", "processes", pkg), timeoutMs = 5_000)
        if (result.exitCode == 0) PackageDump.processRunning(result.output, user) else null
    }.getOrNull()

    override fun locationProviders(): String {
        requireOwner()
        val dump = Shell.run(listOf("dumpsys", "location"), timeoutMs = 30_000).output
        // Android 11 names the provider package without a uid.
        return LocationProviders.parse(dump) { pkg ->
            runCatching { context.packageManager.getPackageUid(pkg, 0) }.getOrNull()
        }.toString()
    }

    override fun listPackages(): String {
        requireOwner()
        val user = Binder.getCallingUid() / PER_USER_RANGE
        val installers = HashMap<String, String>()
        fun list(vararg flags: String): Map<String, Int>? =
            packageList("-U", "--user", "$user", *flags)
                ?.lineSequence()
                ?.mapNotNull { line ->
                    val name = line.substringAfter("package:", "").substringBefore(' ').trim()
                    val uid = line.substringAfter("uid:", "").trim()
                        .substringBefore(',').substringBefore(' ').toIntOrNull() ?: -1
                    if ("installer=" in line) {
                        val installer = line.substringAfter("installer=").substringBefore(' ').trim()
                        if (installer.isNotEmpty() && installer != "null") {
                            synchronized(installers) { installers[name] = installer }
                        }
                    }
                    name.takeIf(PackageInventory::acceptsName)?.let { it to uid }
                }
                ?.toMap()
        // Each listing is an independent shell call; run them in parallel to wait only for the slowest.
        val launcherFuture = CompletableFuture.supplyAsync {
            runCatching {
                Shell.run(
                    listOf(
                        "cmd", "package", "query-activities", "--components", "--user", "$user",
                        "-a", "android.intent.action.MAIN",
                        "-c", "android.intent.category.LAUNCHER"
                    ),
                    timeoutMs = 30_000
                ).output
                    .lineSequence()
                    .map { it.substringBefore('/').trim() }
                    .filter { PACKAGE_NAME.matches(it) }
                    .toSet()
            }.getOrNull()
        }
        // First-install times: preloads in the data partition carry the first boot's time, as the
        // system itself sees them; later user installs have later timestamps.
        val dumpFuture = CompletableFuture.supplyAsync {
            runCatching { readPackageDump("packages", user) }
                .onFailure { ProbeMain.log("package inventory dump failed: ${it.javaClass.simpleName}") }
                .getOrNull()
        }
        val modulesFuture = CompletableFuture.supplyAsync {
            packageList("--apex-only", "-f", "--show-versioncode")?.let(PackageInventory::modules)
        }
        val lists = listOf(arrayOf("-u", "-i"), emptyArray(), arrayOf("-s", "-u"))
            .map { flags -> CompletableFuture.supplyAsync { list(*flags) } }
            .map { it.join() }
        val launcher = launcherFuture.join()
        val dump = dumpFuture.join()
        val packages = PackageInventory.packages(
            user,
            dump,
            lists[0].orEmpty(),
            lists[1],
            lists[2],
            installers,
            launcher
        )
        val complete = dump != null && "android" in dump.userStates &&
            lists[1].orEmpty().keys.all { it in dump.userStates }
        return JSONObject()
            .put("packages", packages)
            .put("packagesComplete", complete)
            .put("modules", modulesFuture.join())
            .toString()
    }

    private fun packageList(vararg flags: String): String? = runCatching {
        Shell.run(listOf("pm", "list", "packages") + flags, timeoutMs = 30_000)
            .takeIf { it.exitCode == 0 && !it.truncated }?.output
    }.getOrNull()

    private fun readPackageDump(target: String, user: Int): PackageDump? {
        val result = Shell.run(listOf("dumpsys", "package", target), timeoutMs = 30_000)
        return if (result.exitCode == 0 && !result.truncated) {
            PackageDump.parse(result.output, user)
        } else null
    }

    /**
     * Installs APKs the app backed up in its external files. The system server cannot read shared
     * storage directly, so each APK is streamed into an install session through the shell.
     */
    private fun reinstall(user: Int, pkg: String): Pair<Boolean, String> {
        val dir = File("/storage/emulated/$user/Android/data/$packageName/files/backups/$pkg")
        val apks = dir.listFiles { file -> file.isFile && file.name.endsWith(".apk") }
            .orEmpty()
            .sortedBy { it.name }
        if (apks.isEmpty()) return false to "no backup"
        val created = Shell.run(listOf("pm", "install-create", "-r", "--user", "$user")).output
        val session = Regex("\\[(\\d+)]").find(created)?.groupValues?.get(1) ?: return false to created
        for (apk in apks) {
            val written = runCatching {
                Shell.run(
                    listOf("pm", "install-write", "-S", "${apk.length()}", session, apk.name, "-"),
                    timeoutMs = 120_000,
                    stdinFile = apk
                )
            }.getOrNull()
            if (written == null || written.exitCode != 0 || !written.output.contains("Success")) {
                runCatching { Shell.run(listOf("pm", "install-abandon", session)) }
                return false to (written?.output ?: "write failed")
            }
        }
        val committed = runCatching {
            Shell.run(listOf("pm", "install-commit", session), timeoutMs = 120_000)
        }.getOrNull()
        return (committed != null && committed.exitCode == 0 && !committed.truncated &&
            committed.output.lineSequence().any { it.trim() == "Success" }) to committed?.output.orEmpty()
    }

    private fun requireOwner() {
        if (Binder.getCallingUid() != ownerUid) throw SecurityException("caller is not the owning app")
    }

    private companion object {
        const val MAX_EVENTS_PER_READ = 500
        const val MAX_HISTORY_PER_READ = 2_000
        const val MAX_HISTORY_SLOTS = 8
        const val MAX_HISTORY_PAGE_CHARS = 180_000
        const val FIRST_MAKER_OP = 1_000
        const val PER_USER_RANGE = 100_000
        const val MAX_OUTPUT = 2_000
        const val DIAGNOSTIC_LOG_BYTES = 48 * 1024L
        /** Well past the app's 30 s wait between finishRecording and shutdown. */
        const val STOPPED_EXIT_MS = 60_000L
        val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    }
}