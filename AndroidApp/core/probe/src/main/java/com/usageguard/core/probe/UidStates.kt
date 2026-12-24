package com.usageguard.core.probe

import android.app.ActivityManager
import android.app.AppOpsManager
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import java.lang.reflect.Proxy
import kotlin.math.abs

/**
 * Resolves a UID's process importance and screen state at the moment an event occurred, using the
 * same state names as AppOps history ("pers", "top", "fgsvc", "fg", "bg", "cch", "gone").
 *
 * [start] seeds a [StateHistory] and keeps it current through system importance listeners and screen
 * polling, so delayed processing still sees the state from the event time. Permission access events
 * prefer the state AppOps recorded alongside the access via [accessState].
 *
 * Running processes are read with getRunningAppProcesses rather than getUidImportance, because the
 * latter is itself recorded by AppOps and would appear as an access by this monitor.
 */
internal class UidStates(context: Context) {
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    private val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val history = StateHistory()
    private var importanceByUid: Map<Int, Int> = emptyMap()
    private var importanceAt = 0L

    /** Whether history is live; if listener registration failed, lookups use the current state. */
    @Volatile private var live = false
    private val listeners = ArrayList<Any>()

    /** Called for every importance change reported by a registered listener. */
    @Volatile var onChange: ((uid: Int, state: String) -> Unit)? = null

    val screenOn: Boolean get() = power.isInteractive

    /** Starts history tracking; if the system refuses listeners, [stateAt] falls back to [state]. */
    fun start() {
        val now = System.currentTimeMillis()
        val running = runCatching {
            activityManager.runningAppProcesses.orEmpty()
                .groupBy { it.uid }
                .mapValues { (_, processes) -> name(processes.minOf { it.importance }) }
        }.getOrDefault(emptyMap())
        history.begin(now, running, screenOn)

        live = runCatching {
            CUTPOINTS.forEach { cutpoint -> listeners += attachListener(cutpoint) }
        }.onFailure {
            ProbeMain.log("uid importance listener failed: ${it.javaClass.simpleName}")
        }.isSuccess

        val thread = HandlerThread("screen-state").apply { start() }
        val handler = Handler(thread.looper)
        handler.post(object : Runnable {
            override fun run() {
                history.recordScreen(System.currentTimeMillis(), screenOn)
                handler.postDelayed(this, SCREEN_POLL_MS)
            }
        })
    }

    /** Returns the UID's state at [t] from history when available, otherwise its current state. */
    fun stateAt(uid: Int, t: Long): String =
        (if (live) history.stateAt(uid, t) else null) ?: state(uid)

    fun screenAt(t: Long): Boolean = history.screenAt(t) ?: screenOn

    /**
     * Returns the AppOps-recorded state for the latest access of [op] by [uid]/[pkg] when it is
     * within [MATCH_MS] of [t]; falls back to the state history otherwise.
     */
    fun accessState(op: String, uid: Int, pkg: String?, t: Long): String =
        pkg?.let { owner -> runCatching { recordedState(op, uid, owner, t) }.getOrNull() } ?: stateAt(uid, t)

    private fun recordedState(op: String, uid: Int, pkg: String, t: Long): String? {
        val packages = getOpsForPackageMethod.invoke(appOps, uid, pkg, arrayOf(op)) as? List<*> ?: return null
        val entry = packages.firstNotNullOfOrNull { packageOps ->
            val ops = packageOps!!.javaClass.getMethod("getOps").invoke(packageOps) as List<*>
            ops.firstOrNull()
        } ?: return null

        val lastAccess = entry.javaClass.getMethod(
            "getLastAccessTime", Int::class.java, Int::class.java, Int::class.java
        )
        var bestCode = -1
        var bestTime = Long.MIN_VALUE
        for ((code, _) in UID_STATES) {
            val time = lastAccess.invoke(entry, code, code, OP_FLAGS_ALL) as Long
            if (time > bestTime) {
                bestTime = time
                bestCode = code
            }
        }
        if (bestTime <= 0 || abs(bestTime - t) > MATCH_MS) return null
        return UID_STATES[bestCode]
    }

    private fun attachListener(cutpoint: Int): Any {
        val listenerType = Class.forName("android.app.ActivityManager\$OnUidImportanceListener")
        val proxy = Proxy.newProxyInstance(listenerType.classLoader, arrayOf(listenerType)) { instance, method, args ->
            when (method.name) {
                "onUidImportance" -> {
                    val uid = args[0] as Int
                    val state = name(args[1] as Int)
                    history.recordNow(uid, state)
                    onChange?.invoke(uid, state)
                }
                "hashCode" -> System.identityHashCode(instance)
                "equals" -> instance === args?.get(0)
                "toString" -> "UidImportanceListener($cutpoint)"
                else -> null
            }
        }
        ActivityManager::class.java
            .getMethod("addOnUidImportanceListener", listenerType, Int::class.java)
            .invoke(activityManager, proxy, cutpoint)
        return proxy
    }

    /** Current state from a process list cached for [CACHE_MS], including negative results. */
    @Synchronized
    fun state(uid: Int): String {
        val now = System.currentTimeMillis()
        if (importanceAt == 0L || now - importanceAt > CACHE_MS) {
            importanceByUid = runCatching {
                activityManager.runningAppProcesses.orEmpty()
                    .groupBy { it.uid }
                    .mapValues { (_, processes) -> processes.minOf { it.importance } }
            }.getOrDefault(emptyMap())
            importanceAt = now
        }
        return importanceByUid[uid]?.let(::name) ?: StateHistory.GONE
    }

    private fun name(importance: Int): String = when {
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "top"
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "fgsvc"
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "fg"
        importance < ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "bg"
        importance < ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE -> "cch"
        else -> StateHistory.GONE
    }

    private companion object {
        val getOpsForPackageMethod by lazy {
            AppOpsManager::class.java.getMethod(
                "getOpsForPackage", Int::class.java, String::class.java, Array<String>::class.java
            )
        }
        const val CACHE_MS = 2_000L
        const val SCREEN_POLL_MS = 1_000L
        const val MATCH_MS = 10_000L
        /** AppOpsManager.OP_FLAGS_ALL: self, proxy and proxied accesses alike. */
        const val OP_FLAGS_ALL = 0x1F
        /** Importance thresholds where [name] changes state; one listener is registered per value. */
        val CUTPOINTS = listOf(
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND,
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE,
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE,
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED - 1,
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE - 1
        )
        /** AppOpsManager.UID_STATE_* codes and their state names. */
        val UID_STATES = linkedMapOf(
            100 to "pers", 200 to "top", 300 to "fgsvc", 400 to "fgsvc", 500 to "fg", 600 to "bg", 700 to "cch"
        )
    }
}