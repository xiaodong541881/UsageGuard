package com.usageguard.core.probe

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.StandardOpenOption
import kotlin.system.exitProcess

/**
 * app_process entry point for the shell-side monitor.
 *
 * Arguments are the target package, the protocol version, and the APK path. Exit code 0 asks the
 * supervisor not to restart (deliberate stop, duplicate instance, replaced APK); other exit codes
 * are treated as failures worth restarting.
 */
object ProbeMain {
    /** Keep package checks short so an updated app does not wait long for the old monitor to leave. */
    private const val PACKAGE_CHECK_INTERVAL_MS = 5_000L
    /** How long a newly started monitor waits for a predecessor to release the lock. */
    private const val LOCK_WAIT_MS = 10_000L
    /** Liveness marker cadence; the app uses these to separate covered time from gaps. */
    private const val HEARTBEAT_MS = 5 * 60_000L
    /** Marker written by a second launch so the running monitor offers itself again. */
    private const val REOFFER_FILE = "reoffer"
    @Volatile private var spool: EventSpool? = null
    private val initialOfferDelaysMs = longArrayOf(0, 700, 2_000, 5_000, 10_000)
    /** Repeat cadence after the initial burst until the app attaches. */
    private const val OFFER_REPEAT_MS = 30_000L
    /** States indicating the owning app is in use, where a missed offer must be retried at once. */
    private val foregroundStates = setOf("top", "fgsvc", "fg")
    /** Must stay referenced or the FileObserver stops delivering events. */
    @Volatile private var reofferObserver: android.os.FileObserver? = null

    @Volatile private var lock: FileLock? = null
    /** Child processes survive exitProcess unless torn down explicitly. */
    private val children = java.util.Collections.synchronizedSet(HashSet<java.lang.Process>())

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            if (android.os.Process.myUid() != ProbeProtocol.SHELL_UID) {
                exit(0, "refusing to run as uid ${android.os.Process.myUid()}")
            }
            if (args.size != 3 || args[1].toIntOrNull() != ProbeProtocol.VERSION) {
                exit(0, "unexpected arguments")
            }
            val packageName = args[0]
            val apkPath = args[2]
            if (!acquireLock(packageName)) exit(0, "another monitor is already running; asked it to offer again")
            // Signals kill app_process without cleanup and can orphan its watcher; the next launch
            // removes it. Match only this monitor's own command line.
            removeOrphanedWatchers()
            Looper.prepareMainLooper()
            val context = ShellContext.create()
            val identity = PackageIdentity.capture(context, packageName)
            if (identity.sourcePath != apkPath) exit(0, "APK no longer matches the installed package")
            val handler = Handler(Looper.getMainLooper())
            val dataDirectory = File(ProbeProtocol.dataDirectory(packageName))
            val spool = EventSpool(dataDirectory).also { this.spool = it }
            recordState("start", "launch")
            val states = UidStates(context).also { it.start() }
            val accessWatcher = AccessWatcher(context, spool, states)
            val connectionWatcher = ConnectionWatcher(spool, states).also { it.start() }
            val tracer = PerfettoTracer(
                packageName,
                spool,
                states,
                connectionWatcher,
                register = { children += it },
                unregister = { children -= it }
            )
            tracer.start()
            lateinit var service: ProbeService
            val offer = BinderOffer(context, packageName, identity, handler) { service }
            service = ProbeService(
                context,
                packageName,
                identity.uid,
                dataDirectory,
                spool,
                accessWatcher,
                tracer,
                connectionWatcher
            ) {
                offer.offerUntilAttached()
            }
            service.restoreConfiguration()
            val eventLog = EventLogWatcher(
                spool,
                packageName,
                register = { children += it },
                unregister = { children -= it }
            ) {
                handler.post { if (service.isRecording && !service.isAttached) offer.offerUntilAttached() }
            }.also { it.start() }
            service.finishEventLog = eventLog::finishRecording
            // The app entering use is when it most needs the monitor, so offer immediately.
            states.onChange = { uid, state ->
                if (uid == identity.uid && state in foregroundStates) {
                    handler.post { if (service.isRecording && !service.isAttached) offer.offerUntilAttached() }
                }
            }
            watchReoffer(dataDirectory, handler) {
                // A start arriving after recording stopped is meant for a fresh monitor: release the lock.
                if (!service.isRecording) exit(0, "stopped; a new start takes over")
                if (!service.isAttached) {
                    log("asked to offer again")
                    offer.offerUntilAttached()
                }
            }
            offer.offerUntilAttached()
            handler.postDelayed(object : Runnable {
                override fun run() {
                    if (!service.isRecording) return
                    recordState("alive", null)
                    handler.postDelayed(this, HEARTBEAT_MS)
                }
            }, HEARTBEAT_MS)
            handler.postDelayed(object : Runnable {
                override fun run() {
                    if (identity.state(context) != PackageIdentity.State.CURRENT) {
                        recordState("stop", "apk_changed")
                        exit(0, "APK changed or removed")
                    }
                    handler.postDelayed(this, PACKAGE_CHECK_INTERVAL_MS)
                }
            }, PACKAGE_CHECK_INTERVAL_MS)
            log("monitor started pid=${android.os.Process.myPid()} context=${selinuxContext()}")
            Looper.loop()
        } catch (error: Throwable) {
            log("monitor failed: ${error.javaClass.simpleName}: ${error.message}")
            error.printStackTrace()
            exit(1, "crash")
        }
    }

    /** Watches for the marker a competing launch leaves, answering it while that launch still waits. */
    private fun watchReoffer(dataDirectory: File, handler: Handler, onAsked: () -> Unit) {
        val marker = File(dataDirectory, REOFFER_FILE)
        fun consume() {
            if (marker.delete()) onAsked()
        }
        val observer = if (android.os.Build.VERSION.SDK_INT >= 29) {
            object : android.os.FileObserver(dataDirectory, CREATE or MOVED_TO) {
                override fun onEvent(event: Int, path: String?) {
                    if (path == REOFFER_FILE) handler.post(::consume)
                }
            }
        } else {
            @Suppress("DEPRECATION")
            object : android.os.FileObserver(dataDirectory.absolutePath, CREATE or MOVED_TO) {
                override fun onEvent(event: Int, path: String?) {
                    if (path == REOFFER_FILE) handler.post(::consume)
                }
            }
        }
        reofferObserver = observer.also { it.startWatching() }
        // Handle one left behind before watching began.
        handler.post(::consume)
    }

    /** Records start, alive, or stop; the app derives covered time and interruptions from these. */
    internal fun recordState(state: String, reason: String?) {
        runCatching {
            spool?.append(
                org.json.JSONObject()
                    .put("kind", "monitor")
                    .put("state", state)
                    .put("reason", reason)
                    .put("t", System.currentTimeMillis())
            )
        }
    }

    internal fun exit(code: Int, reason: String): Nothing {
        log("monitor exit code=$code reason=$reason")
        destroyChildren()
        runCatching { lock?.release() }
        exitProcess(code)
    }

    private fun destroyChildren() {
        synchronized(children) {
            children.forEach { child -> runCatching { child.destroy() } }
        }
    }

    private fun removeOrphanedWatchers() {
        File("/proc").listFiles { file -> file.name.all(Char::isDigit) }.orEmpty().forEach { dir ->
            runCatching {
                val argv = File(dir, "cmdline").readText().split('\u0000').filter { it.isNotEmpty() }
                val parentPid = File(dir, "stat").readText().substringAfterLast(')').trim().split(' ')[1]
                if (parentPid == "1" && argv == EventLogWatcher.COMMAND) {
                    android.os.Process.killProcess(dir.name.toInt())
                }
            }
        }
    }

    /** Current SELinux context; shell runs as u:r:shell:s0 while a root manager supplies its own. */
    internal fun selinuxContext(): String =
        runCatching { File("/proc/self/attr/current").readText().trim('\u0000', ' ', '\n') }
            .getOrDefault("unknown")

    internal fun log(message: String) {
        println("${System.currentTimeMillis() / 1000} $message")
    }

    private fun acquireLock(packageName: String): Boolean {
        val file = File(ProbeProtocol.dataDirectory(packageName), "probe.lock")
        file.parentFile?.mkdirs()
        val channel = FileChannel.open(
            file.toPath(),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE
        )
        val deadline = System.currentTimeMillis() + LOCK_WAIT_MS
        var requestedReoffer = false
        while (true) {
            lock = runCatching { channel.tryLock() }.getOrNull()
            if (lock != null || System.currentTimeMillis() >= deadline) break
            if (!requestedReoffer) {
                // The app asked for a monitor because it lost contact with the running one. Ask that
                // monitor to re-offer immediately; if it is exiting for an update, it frees the lock.
                runCatching { File(file.parentFile, REOFFER_FILE).createNewFile() }
                requestedReoffer = true
            }
            Thread.sleep(250)
        }
        if (lock == null) channel.close()
        return lock != null
    }

    /**
     * Delivers the binder only to the owning app's dynamically registered receiver, so an offer can
     * never start a stopped app process.
     */
    private class BinderOffer(
        private val context: Context,
        private val packageName: String,
        private val identity: PackageIdentity,
        private val handler: Handler,
        private val service: () -> ProbeService
    ) {
        private var generation = 0

        /** Offers immediately, retries over the next few seconds, then repeats until attached. */
        fun offerUntilAttached() {
            val current = ++generation
            initialOfferDelaysMs.forEach { delay ->
                handler.postDelayed({
                    if (current == generation && !service().isAttached) send()
                }, delay)
            }
            handler.postDelayed(object : Runnable {
                override fun run() {
                    if (current != generation || service().isAttached) return
                    send()
                    handler.postDelayed(this, OFFER_REPEAT_MS)
                }
            }, initialOfferDelaysMs.last() + OFFER_REPEAT_MS)
        }

        private fun send() {
            val intent = Intent(ProbeProtocol.ACTION_READY)
                .setPackage(packageName)
                // A frozen app keeps one pending offer rather than one per round.
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY or Intent.FLAG_RECEIVER_REPLACE_PENDING)
                .putExtras(Bundle().apply {
                    putBinder(ProbeProtocol.EXTRA_BINDER, service())
                    putInt(ProbeProtocol.EXTRA_UID, android.os.Process.myUid())
                    putInt(ProbeProtocol.EXTRA_PROTOCOL, ProbeProtocol.VERSION)
                    putString(ProbeProtocol.EXTRA_SOURCE, identity.sourcePath)
                    putLong(ProbeProtocol.EXTRA_UPDATED_AT, identity.updatedAt)
                    putString(ProbeProtocol.EXTRA_TOKEN, service().probeToken)
                })
            runCatching { context.sendBroadcast(intent) }
                .onSuccess { log("binder offer sent") }
                .onFailure { log("binder offer failed: ${it.javaClass.simpleName}: ${it.message}") }
        }
    }
}

/** Identifies the APK this process started from and detects in-place updates. */
internal class PackageIdentity private constructor(
    val packageName: String,
    val sourcePath: String,
    val updatedAt: Long,
    val uid: Int
) {
    enum class State { CURRENT, CHANGED, UNAVAILABLE }

    fun state(context: Context): State = try {
        val installed = capture(context, packageName)
        if (installed.sourcePath == sourcePath && installed.updatedAt == updatedAt) {
            State.CURRENT
        } else {
            State.CHANGED
        }
    } catch (_: Exception) {
        State.UNAVAILABLE
    }

    companion object {
        fun capture(context: Context, packageName: String): PackageIdentity {
            val info = context.packageManager.getPackageInfo(packageName, 0)
            val app = checkNotNull(info.applicationInfo) { "package source unavailable" }
            return PackageIdentity(packageName, app.sourceDir, info.lastUpdateTime, app.uid)
        }
    }
}