package com.usageguard.core.probe

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import org.json.JSONObject
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Turns the notifications AppOps already delivers into spool entries. Identical accesses arriving
 * within a short window collapse into one counted record. If the process may not watch other apps'
 * operations, the same streams are rebuilt by sampling AppOps periodically instead.
 */
internal class AccessWatcher(
    context: Context,
    private val spool: EventSpool,
    private val states: UidStates
) {
    private val worker = HandlerThread("access-watch").apply { start() }
    private val handler = Handler(worker.looper)
    private val handlerExecutor = Executor { command -> handler.post(command) }
    private val manager = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    private val pending = LinkedHashMap<NotedKey, ObservationBucket>()
    private var activeListeners: List<Any> = emptyList()
    private var closed = false
    private val canWatchOthers =
        context.checkSelfPermission(PERMISSION_WATCH_APPOPS) == PackageManager.PERMISSION_GRANTED
    private var sampledOps: Array<String> = emptyArray()
    private var sampler: AccessPolls? = null
    private var projectionToWatch: String? = null
    private var projectionReader = ProjectionPoll()

    private val packagesForOps by lazy {
        AppOpsManager::class.java.getMethod("getPackagesForOps", Array<String>::class.java)
    }
    private val nameToCode by lazy {
        AppOpsManager::class.java.getMethod("strOpToOp", String::class.java)
    }
    private val codeToName by lazy {
        AppOpsManager::class.java.getMethod("opToPublicName", Int::class.javaPrimitiveType)
    }
    private var packageAccessors: Triple<Method, Method, Method>? = null
    private var opEntryAccessors: Pair<Method, Method>? = null
    private var attributedAccessors: Array<Method>? = null

    private val projectionTask = object : Runnable {
        override fun run() {
            val operation = projectionToWatch ?: return
            runCatching {
                val dump = Shell.run(listOf("dumpsys", "-t", "1", "media_projection"), timeoutMs = 2_000)
                if (dump.exitCode == 0 && !dump.truncated) {
                    val at = System.currentTimeMillis()
                    projectionReader.update(dump.output).forEach { (owner, startedAt) ->
                        emitActive(operation, owner.uid, owner.pkg, null, startedAt, at, kind = "projection")
                    }
                }
            }.onFailure { ProbeMain.log("projection poll failed: ${it.javaClass.simpleName}") }
            handler.postDelayed(this, POLL_PERIOD_MS)
        }
    }

    private val samplingTask = object : Runnable {
        override fun run() {
            val current = sampler ?: return
            runCatching { snapshot() }
                .onSuccess { entries ->
                    current.diff(entries, System.currentTimeMillis()).forEach(::emitPolled)
                }
                .onFailure { ProbeMain.log("AppOps poll failed: ${it.javaClass.simpleName}: ${it.message}") }
            handler.postDelayed(this, POLL_PERIOD_MS)
        }
    }

    private data class NotedKey(
        val op: String,
        val uid: Int,
        val pkg: String?,
        val attribution: String?,
        val flags: Int?,
        val result: Int
    )

    /** Replaces the watched operation set; names unsupported on this release are dropped. */
    fun watch(ops: List<String>) = handler.post {
        if (closed) return@post
        detach()
        val usable = ops.filter { name ->
            runCatching { resolveCode(name) >= 0 }.getOrDefault(false)
        }
        if (usable.isEmpty()) return@post
        val notedWatcher = if (canWatchOthers) {
            runCatching { attachNoted(usable) }
                .onFailure { ProbeMain.log("noted watch failed: ${rootName(it)}") }
                .getOrNull()
        } else null
        val activeWatcher = if (canWatchOthers) {
            runCatching { attachActive(usable) }
                .onFailure { ProbeMain.log("active watch failed: ${rootName(it)}") }
                .getOrNull()
        } else null
        activeListeners = listOfNotNull(notedWatcher, activeWatcher)
        if (notedWatcher == null || activeWatcher == null) {
            sampledOps = usable.toTypedArray()
            sampler = AccessPolls(
                System.currentTimeMillis(),
                includeNoted = notedWatcher == null,
                includeActive = activeWatcher == null
            )
            handler.post(samplingTask)
        }
        ProbeMain.log(
            "AppOps ${usable.size} operations: noted=${if (notedWatcher == null) "poll" else "watch"}, " +
                "active=${if (activeWatcher == null) "poll" else "watch"}"
        )
    }

    fun watchProjection(op: String?) = handler.post {
        if (closed || projectionToWatch == op) return@post
        handler.removeCallbacks(projectionTask)
        projectionToWatch = op
        projectionReader = ProjectionPoll()
        if (op != null) handler.post(projectionTask)
    }

    fun finishRecording() {
        val drained = CountDownLatch(1)
        val outcome = AtomicReference<Result<Unit>>()
        check(
            handler.post {
                closed = true
                handler.removeCallbacks(projectionTask)
                outcome.set(runCatching { detach() })
                drained.countDown()
            }
        )
        check(drained.await(5, TimeUnit.SECONDS)) { "AppOps watcher could not be drained" }
        outcome.get().getOrThrow()
    }

    private fun detach() {
        handler.removeCallbacks(samplingTask)
        sampler = null
        flushBuckets(force = true)
        activeListeners.forEach { listener ->
            runCatching {
                val listenerType = listener.javaClass.interfaces.first()
                val stopMethod = if (listenerType.simpleName == "OnOpNotedListener") {
                    "stopWatchingNoted"
                } else {
                    "stopWatchingActive"
                }
                AppOpsManager::class.java.getMethod(stopMethod, listenerType).invoke(manager, listener)
            }
        }
        activeListeners = emptyList()
    }

    private fun attachNoted(ops: List<String>): Any {
        val listenerType = Class.forName("android.app.AppOpsManager\$OnOpNotedListener")
        val listener = lateBindingProxy(listenerType) { arguments ->
            val call = NotedCall.parse(arguments)
            val operation = call.op as? String ?: resolveName(call.op as Int)
            emitNoted(operation, call.uid, call.pkg, call.attribution, call.flags, call.result)
        }
        val starter = AppOpsManager::class.java.methods.first { method ->
            method.name == "startWatchingNoted" &&
                method.parameterTypes.size == 2 &&
                method.parameterTypes[1] == listenerType
        }
        val opArgument: Any = if (starter.parameterTypes[0] == IntArray::class.java) {
            ops.map(::resolveCode).toIntArray()
        } else {
            ops.toTypedArray()
        }
        starter.invoke(manager, opArgument, listener)
        return listener
    }

    private fun attachActive(ops: List<String>): Any {
        val listenerType = Class.forName("android.app.AppOpsManager\$OnOpActiveChangedListener")
        val listener = lateBindingProxy(listenerType) { arguments ->
            val flag = arguments.firstOrNull { it is Boolean } as? Boolean ?: return@lateBindingProxy
            val attribution = arguments.getOrNull(3) as? String
            val at = System.currentTimeMillis()
            handler.post {
                emitActive(
                    arguments[0] as String,
                    arguments[1] as Int,
                    arguments[2] as String?,
                    attribution,
                    flag,
                    at
                )
            }
        }
        AppOpsManager::class.java.getMethod(
            "startWatchingActive",
            Array<String>::class.java,
            Executor::class.java,
            listenerType
        ).invoke(manager, ops.toTypedArray(), handlerExecutor, listener)
        return listener
    }

    private fun emitActive(
        op: String,
        uid: Int,
        pkg: String?,
        attribution: String?,
        active: Boolean,
        at: Long,
        kind: String = "active"
    ) {
        if (closed || spool.exclusions.blocks(uid, pkg, at)) return
        val state = if (active && kind == "active") {
            states.accessState(op, uid, pkg, at)
        } else {
            states.stateAt(uid, at)
        }
        write(
            JSONObject()
                .put("kind", kind)
                .put("t", at)
                .put("op", op)
                .put("uid", uid)
                .put("pkg", pkg)
                .put("attr", attribution)
                .put("active", active)
                .put("state", state)
                .put("screen", states.screenAt(at))
        )
    }

    private fun emitPolled(event: AccessPolls.Event) {
        when (event) {
            is AccessPolls.Event.Noted ->
                emitNoted(event.op, event.uid, event.pkg, event.attr, event.flags, event.result, event.t)
            is AccessPolls.Event.Active ->
                emitActive(event.op, event.uid, event.pkg, event.attr, event.active, event.t)
        }
    }

    /** Reads every app's entries for the sampled operations, one entry per attribution tag. */
    private fun snapshot(): List<AccessPolls.Entry> {
        val packageList = packagesForOps.invoke(manager, sampledOps) as? List<*> ?: return emptyList()
        val primitiveInt = Int::class.javaPrimitiveType
        val result = ArrayList<AccessPolls.Entry>()
        for (item in packageList) {
            val packageOps = item ?: continue
            val packageMethods = packageAccessors ?: run {
                val type = packageOps.javaClass
                Triple(
                    type.getMethod("getUid"),
                    type.getMethod("getPackageName"),
                    type.getMethod("getOps")
                ).also { packageAccessors = it }
            }
            val uid = packageMethods.first.invoke(packageOps) as Int
            val pkg = packageMethods.second.invoke(packageOps) as String?
            val entries = packageMethods.third.invoke(packageOps) as List<*>
            for (rawEntry in entries) {
                val opEntry = rawEntry ?: continue
                val entryMethods = opEntryAccessors ?: run {
                    val type = opEntry.javaClass
                    (type.getMethod("getOpStr") to type.getMethod("getAttributedOpEntries"))
                        .also { opEntryAccessors = it }
                }
                val operation = entryMethods.first.invoke(opEntry) as String
                val attributedMap = entryMethods.second.invoke(opEntry) as Map<*, *>
                for ((tag, rawAttributed) in attributedMap) {
                    val attributed = rawAttributed ?: continue
                    val accessors = attributedAccessors ?: run {
                        val type = attributed.javaClass
                        arrayOf(
                            type.getMethod("getLastAccessTime", primitiveInt),
                            type.getMethod("getLastRejectTime", primitiveInt),
                            type.getMethod("getLastDuration", primitiveInt),
                            type.getMethod("isRunning")
                        ).also { attributedAccessors = it }
                    }
                    fun readTimes(flags: Int) = AccessPolls.Times(
                        accessors[0].invoke(attributed, flags) as Long,
                        accessors[1].invoke(attributed, flags) as Long,
                        accessors[2].invoke(attributed, flags) as Long
                    )
                    result += AccessPolls.Entry(
                        operation,
                        uid,
                        pkg,
                        tag as String?,
                        readTimes(AccessPolls.SELF_FLAGS),
                        readTimes(AccessPolls.PROXIED_FLAGS),
                        accessors[3].invoke(attributed) as Boolean
                    )
                }
            }
        }
        return result
    }

    private fun emitNoted(
        op: String,
        uid: Int,
        pkg: String?,
        attribution: String?,
        flags: Int?,
        result: Int,
        at: Long = System.currentTimeMillis()
    ) {
        handler.post {
            if (closed || spool.exclusions.blocks(uid, pkg, at)) return@post
            val key = NotedKey(op, uid, pkg, attribution, flags, result)
            val observed = ObservationState(states.stateAt(uid, at), states.screenAt(at))
            val existing = pending[key]
            if (existing?.add(at, observed, DEDUPE_WINDOW_MS) == true) return@post
            existing?.let { write(it.event()) }
            val wasEmpty = pending.isEmpty()
            val event = JSONObject()
                .put("kind", "access")
                .put("op", op)
                .put("uid", uid)
                .put("pkg", pkg)
                .put("attr", attribution)
                .put("result", result)
            // Releases that do not supply flags simply omit the field.
            if (flags != null) event.put("flags", flags)
            pending[key] = ObservationBucket(event, at, observed)
            if (wasEmpty) handler.postDelayed({ flushBuckets(force = false) }, DEDUPE_WINDOW_MS)
        }
    }

    private fun flushBuckets(force: Boolean) {
        val now = System.currentTimeMillis()
        val iterator = pending.values.iterator()
        while (iterator.hasNext()) {
            val bucket = iterator.next()
            if (!force && now - bucket.first < DEDUPE_WINDOW_MS) continue
            val appended = write(bucket.event())
            if (closed) appended.getOrThrow()
            iterator.remove()
        }
        if (pending.isNotEmpty()) {
            handler.postDelayed({ flushBuckets(force = false) }, DEDUPE_WINDOW_MS / 4)
        }
    }

    private fun write(event: JSONObject) = runCatching { spool.append(event) }
        .onFailure { ProbeMain.log("spool write failed: ${it.javaClass.simpleName}") }

    private fun resolveCode(op: String): Int = nameToCode.invoke(null, op) as Int

    private fun resolveName(code: Int): String = codeToName.invoke(null, code) as String

    private fun rootName(error: Throwable): String =
        error.cause?.javaClass?.simpleName ?: error.javaClass.simpleName

    private fun lateBindingProxy(type: Class<*>, onEvent: (Array<Any?>) -> Unit): Any =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, arguments ->
            when (method.name) {
                "equals" -> proxy === arguments?.get(0)
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "UsageGuardWatcher"
                else -> {
                    if (method.returnType == Void.TYPE && arguments != null) {
                        runCatching { onEvent(arguments) }
                            .onFailure { ProbeMain.log("watch callback failed: ${it.javaClass.simpleName}") }
                    }
                    null
                }
            }
        }

    private companion object {
        const val DEDUPE_WINDOW_MS = 60_000L
        const val POLL_PERIOD_MS = 5_000L
        const val PERMISSION_WATCH_APPOPS = "android.permission.WATCH_APPOPS"
    }
}

/**
 * Decodes the argument layouts used by AppOpsManager.OnOpNotedListener across releases:
 * four arguments on Android 11, six from Android 12, and a virtual-device id inserted before
 * the trailing flags/result pair on newer releases. The first argument may be a name or a code.
 */
internal class NotedCall(
    val op: Any,
    val uid: Int,
    val pkg: String?,
    val attribution: String?,
    val flags: Int?,
    val result: Int
) {
    companion object {
        fun parse(args: Array<Any?>): NotedCall = when {
            args.size == 4 -> NotedCall(
                args[0]!!,
                args[1] as Int,
                args[2] as String?,
                null,
                null,
                args[3] as Int
            )
            args.size >= 6 -> NotedCall(
                args[0]!!,
                args[1] as Int,
                args[2] as String?,
                args[3] as String?,
                args[args.size - 2] as Int,
                args[args.size - 1] as Int
            )
            else -> throw IllegalArgumentException("unexpected onOpNoted arity ${args.size}")
        }
    }
}