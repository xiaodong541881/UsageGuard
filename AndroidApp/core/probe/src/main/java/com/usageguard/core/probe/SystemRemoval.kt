package com.usageguard.core.probe

import android.content.Intent
import android.content.IntentSender
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

internal data class RemovalTarget(val uid: Int, val version: Long, val updated: Boolean)
internal data class RemovalResult(val failure: PackageChangeFailure?, val detail: String)

private const val DELETE_KEEP_DATA = 1
private const val DELETE_SYSTEM_APP = 4

/** Omitting DELETE_SYSTEM_APP reverts the shared APK. Only do so for an explicitly selected update. */
internal fun removeSystemApp(
    keepData: Boolean,
    resetUpdates: Boolean,
    target: () -> RemovalTarget?,
    installed: () -> Boolean?,
    uninstall: (Long, Int) -> RemovalResult
): RemovalResult {
    require(!resetUpdates || !keepData)
    val unavailable = RemovalResult(PackageChangeFailure.UNVERIFIED, "Package state unavailable")
    var current = target() ?: return unavailable

    if (resetUpdates) {
        if (!current.updated) return RemovalResult(PackageChangeFailure.NOT_APPLIED, "No system update")
        val resetResult = uninstall(current.version, 0)
        val factory = target()
        if (factory == null || factory.uid != current.uid || factory.updated) {
            return if (resetResult.failure != null) resetResult else unavailable
        }
        if (resetResult.failure != null) return RemovalResult(PackageChangeFailure.RESET_ONLY, resetResult.detail)
        current = factory
    }

    val flags = DELETE_SYSTEM_APP or (if (keepData) DELETE_KEEP_DATA else 0)
    val removal = uninstall(current.version, flags)
    return when (installed()) {
        false -> RemovalResult(null, removal.detail)
        null -> RemovalResult(PackageChangeFailure.UNVERIFIED, removal.detail)
        true -> when {
            resetUpdates -> RemovalResult(PackageChangeFailure.RESET_ONLY, removal.detail)
            removal.failure != null -> removal
            else -> RemovalResult(PackageChangeFailure.NOT_APPLIED, removal.detail)
        }
    }
}

/** Framework proxy in the shell process. Resolve all methods before issuing any deletion. */
internal class SystemInstaller(private val pkg: String, private val user: Int) {
    private val service = PackageEnabledBinder.connect()
    private val intType = Int::class.javaPrimitiveType!!
    private val info = service.method(
        "getPackageInfo",
        String::class.java,
        if (android.os.Build.VERSION.SDK_INT >= 33) Long::class.javaPrimitiveType!! else intType,
        intType
    )
    private val installer = service.method("getPackageInstaller").invoke(service.remote)
    private val delete = Class.forName("android.content.pm.IPackageInstaller").let { api ->
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            val versioned = Class.forName("android.content.pm.VersionedPackage")
            api.getMethod("uninstall", versioned, String::class.java, intType, IntentSender::class.java, intType)
        } else {
            api.getMethod("uninstall", String::class.java, String::class.java, intType, IntentSender::class.java, intType)
        }
    }

    fun target(): RemovalTarget? {
        val flags: Any = if (android.os.Build.VERSION.SDK_INT >= 33) 0L else 0
        val packageInfo = info.invoke(service.remote, pkg, flags, user) as? PackageInfo ?: return null
        val app = packageInfo.applicationInfo ?: return null
        if (packageInfo.packageName != pkg ||
            app.flags and ApplicationInfo.FLAG_SYSTEM == 0 ||
            app.flags and ApplicationInfo.FLAG_INSTALLED == 0
        ) return null
        return RemovalTarget(
            uid = app.uid,
            version = packageInfo.versionCodeLong(),
            updated = app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0
        )
    }

    fun uninstall(version: Long, flags: Int): RemovalResult {
        val receiver = StatusReceiver()
        try {
            val target: Any = if (android.os.Build.VERSION.SDK_INT >= 28) {
                Class.forName("android.content.pm.VersionedPackage")
                    .getConstructor(String::class.java, Long::class.javaPrimitiveType)
                    .newInstance(pkg, version)
            } else pkg
            delete.invoke(installer, target, null, flags, receiver.sender(), user)
        } catch (error: InvocationTargetException) {
            val cause = error.targetException
            val failure = if (cause is SecurityException) PackageChangeFailure.PERMISSION_DENIED
            else PackageChangeFailure.UNVERIFIED
            return RemovalResult(failure, cause.toString())
        }

        val intent = receiver.results.poll(30, TimeUnit.SECONDS)
            ?: return RemovalResult(PackageChangeFailure.UNVERIFIED, "PackageInstaller timeout")
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val failure = when (status) {
            PackageInstaller.STATUS_SUCCESS -> null
            PackageInstaller.STATUS_FAILURE_BLOCKED -> PackageChangeFailure.POLICY_BLOCKED
            PackageInstaller.STATUS_PENDING_USER_ACTION, Int.MIN_VALUE -> PackageChangeFailure.UNVERIFIED
            else -> PackageChangeFailure.fromCommandOutput(message) ?: PackageChangeFailure.NOT_APPLIED
        }
        return RemovalResult(failure, "PackageInstaller ($status) $message")
    }

    /** IIntentSender.send starts with resultCode and Intent. Each request uses a one-shot receiver. */
    private class StatusReceiver : Binder() {
        val results = ArrayBlockingQueue<Intent>(1)

        fun sender(): IntentSender {
            val parcel = Parcel.obtain()
            try {
                parcel.writeStrongBinder(this)
                parcel.setDataPosition(0)
                return IntentSender.CREATOR.createFromParcel(parcel)
            } finally {
                parcel.recycle()
            }
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            data.enforceInterface("android.content.IIntentSender")
            data.readInt()
            data.readTypedObject(Intent.CREATOR)?.let { results.offer(it) }
            return true
        }
    }
}