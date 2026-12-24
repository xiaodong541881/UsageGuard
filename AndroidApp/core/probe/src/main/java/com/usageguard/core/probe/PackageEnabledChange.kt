package com.usageguard.core.probe

import android.os.Build
import android.os.IBinder
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

internal enum class PackageCommandOutcome { FINISHED, UNAVAILABLE, DENIED, UNKNOWN }

internal data class PackageCommand(val outcome: PackageCommandOutcome, val output: String)

internal data class EnabledChange(
    val failure: PackageChangeFailure?,
    val path: String,
    val output: String,
    val attempts: String
)

/** Runs the shell command, verifies the state for the same user, and retries once via binder if safe. */
internal fun changeEnabledSetting(
    target: Int,
    read: () -> Int?,
    command: () -> PackageCommand,
    binder: () -> PackageCommand
): EnabledChange {
    val initial = read()
    val first = command()
    val observed = read()
    val firstFailure = enabledFailure(first, observed, target)
    val summary = "pm=${first.outcome}/${firstFailure?.name ?: "VERIFIED"}"
    val unchanged = observed == initial
    val retryWithBinder =
        (first.outcome == PackageCommandOutcome.UNAVAILABLE && (initial == null || unchanged)) ||
            (first.outcome == PackageCommandOutcome.FINISHED && initial != null && unchanged)
    if (firstFailure == null || !retryWithBinder || observed == null) {
        return EnabledChange(firstFailure, "pm", first.output, summary)
    }

    val second = binder()
    val finalState = if (second.outcome == PackageCommandOutcome.UNAVAILABLE) observed else read()
    val finalFailure = enabledFailure(second, finalState, target)
    return EnabledChange(
        failure = finalFailure,
        path = "pm,binder",
        output = "pm: ${first.output}\nbinder: ${second.output}",
        attempts = "$summary binder=${second.outcome}/${finalFailure?.name ?: "VERIFIED"}"
    )
}

private fun enabledFailure(command: PackageCommand, state: Int?, target: Int): PackageChangeFailure? = when {
    command.outcome == PackageCommandOutcome.DENIED -> PackageChangeFailure.PERMISSION_DENIED
    state == target -> null
    command.outcome == PackageCommandOutcome.UNKNOWN || state == null -> PackageChangeFailure.UNVERIFIED
    else -> PackageChangeFailure.NOT_APPLIED
}

/** A package name filter also matches longer names. Only the exact active user entry counts. */
internal fun EnabledChange.confirmDisabled(pkg: String, disabledPackages: () -> String?): EnabledChange {
    if (failure != null) return this
    val exactEntry = disabledPackages()?.lineSequence()?.any { it.trim() == "package:$pkg" } == true
    if (exactEntry) return this
    return copy(
        failure = PackageChangeFailure.UNVERIFIED,
        attempts = "$attempts disabledList=UNVERIFIED"
    )
}

/** Talks to the package service through the framework proxy for this OS version. */
internal object PackageEnabledBinder {
    class Service(val remote: Any, val type: Class<*>) {
        fun method(name: String, vararg parameters: Class<*>): Method = type.getMethod(name, *parameters)
    }

    fun connect(): Service {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, "package") as IBinder
        check(binder.isBinderAlive) { "Package service is unavailable" }
        val stub = Class.forName("android.content.pm.IPackageManager\$Stub")
        val proxy = checkNotNull(stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder))
        return Service(proxy, Class.forName("android.content.pm.IPackageManager"))
    }

    fun read(pkg: String, user: Int): Int? = runCatching {
        val service = connect()
        val nameType = String::class.java
        val intType = Int::class.javaPrimitiveType!!
        val appInfo = try {
            service.method("getApplicationInfo", nameType, Long::class.javaPrimitiveType!!, intType)
                .invoke(service.remote, pkg, 0L, user)
        } catch (_: NoSuchMethodException) {
            service.method("getApplicationInfo", nameType, intType, intType)
                .invoke(service.remote, pkg, 0, user)
        }
        if (appInfo == null) null
        else service.method("getApplicationEnabledSetting", nameType, intType)
            .invoke(service.remote, pkg, user) as Int
    }.getOrNull()

    private class Invocation(val service: Service, val method: Method, val arguments: Array<Any>)

    fun write(pkg: String, user: Int, target: Int): PackageCommand {
        val intType = Int::class.javaPrimitiveType!!
        val nameType = String::class.java
        val call = try {
            val service = connect()
            // `pm` already attempted the simple call. On Android 13+ use the list API instead;
            // the String constructor applies to the whole application.
            if (Build.VERSION.SDK_INT >= 33) {
                val type = Class.forName("android.content.pm.PackageManager\$ComponentEnabledSetting")
                val setting = type.getConstructor(nameType, intType, intType).newInstance(pkg, target, 0)
                val method = service.method("setComponentEnabledSettings", List::class.java, intType, nameType)
                Invocation(service, method, arrayOf(listOf(setting), user, "com.android.shell"))
            } else {
                val method = service.method("setApplicationEnabledSetting", nameType, intType, intType, intType, nameType)
                Invocation(service, method, arrayOf(pkg, target, 0, user, "com.android.shell"))
            }
        } catch (error: Exception) {
            return failedCommand(error, PackageCommandOutcome.UNAVAILABLE)
        }
        return try {
            call.method.invoke(call.service.remote, *call.arguments)
            PackageCommand(PackageCommandOutcome.FINISHED, "Package manager returned")
        } catch (error: InvocationTargetException) {
            failedCommand(error.targetException, PackageCommandOutcome.UNKNOWN)
        } catch (error: Exception) {
            failedCommand(error, PackageCommandOutcome.UNAVAILABLE)
        }
    }

    private fun failedCommand(error: Throwable, fallback: PackageCommandOutcome): PackageCommand {
        val outcome = if (error is SecurityException) PackageCommandOutcome.DENIED else fallback
        return PackageCommand(outcome, error.toString())
    }
}