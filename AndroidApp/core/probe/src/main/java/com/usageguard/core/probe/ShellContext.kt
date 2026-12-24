package com.usageguard.core.probe

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Process
import androidx.annotation.RequiresApi

/**
 * A shell-scoped context for the app_process monitor. Android framework managers capture the
 * context they are obtained from and use its package for permission checks, so services handed out
 * here are re-bound to this wrapper.
 */
internal open class ShellContext protected constructor(base: Context) : ContextWrapper(base) {
    override fun getPackageName(): String = SHELL_PACKAGE

    override fun getOpPackageName(): String = SHELL_PACKAGE

    override fun getApplicationContext(): Context = this

    override fun getSystemService(name: String): Any? {
        val service = super.getSystemService(name) ?: return null
        var type: Class<*>? = service.javaClass
        while (type != null) {
            try {
                val field = type.getDeclaredField("mContext")
                field.isAccessible = true
                field.set(service, this)
                return service
            } catch (_: NoSuchFieldException) {
                type = type.superclass
            } catch (_: Throwable) {
                return service
            }
        }
        return service
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class Api31ShellContext(base: Context) : ShellContext(base) {
        override fun getAttributionSource(): AttributionSource =
            AttributionSource.Builder(ProbeProtocol.SHELL_UID)
                .setPackageName(SHELL_PACKAGE)
                .build()
    }

    companion object {
        private const val SHELL_PACKAGE = "com.android.shell"

        val supportsAttributionSource: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        fun create(): Context {
            check(Process.myUid() == ProbeProtocol.SHELL_UID) {
                "unsupported uid ${Process.myUid()}"
            }
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val mainThread = activityThreadClass.getDeclaredMethod("systemMain").invoke(null)
            val systemContext = activityThreadClass.getDeclaredMethod("getSystemContext")
                .invoke(mainThread) as Context
            val shellBase = runCatching {
                systemContext.createPackageContext(SHELL_PACKAGE, Context.CONTEXT_IGNORE_SECURITY)
            }.getOrDefault(systemContext)
            return if (supportsAttributionSource) {
                Api31ShellContext(shellBase)
            } else {
                ShellContext(shellBase)
            }
        }
    }
}