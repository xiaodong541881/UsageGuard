package com.usageguard.crash

import android.content.Context
import android.os.Build
import android.os.Process
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 全局崩溃采集（本地优先：只写应用私有目录，不联网、不上传）。
 *
 * 目的：偶发闪退无堆栈可查时无法定位。这里捕获未处理异常，把
 * 时间 / 版本与构建类型 / ABI / 机型 / 进程 PID 与 TID / 当时所在页面 / 线程 / 内存 / 最近操作痕迹 / 完整堆栈
 * 落到 filesDir/crash/crash_*.txt，供「关于本应用 → 崩溃记录」查看、复制全部、分享。
 *
 * 约束：
 * - 只在崩溃线程内做同步文件写，不启动协程、不碰数据库，避免二次崩溃；
 * - 任何一步失败都吞掉，绝不能影响系统原本的崩溃处理流程；
 * - 最多保留 [MAX_FILES] 条，自动清理旧的。
 */
object CrashReporter {

    private const val DIR_NAME = "crash"
    private const val MAX_FILES = 20
    private const val MAX_BREADCRUMBS = 30

    @Volatile
    private var installed = false

    @Volatile
    private var appContext: Context? = null

    /** 崩溃发生时所在的导航路由。 */
    @Volatile
    private var screen: String = "未知"

    private val crumbs = ArrayDeque<String>()

    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    private val fileStamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.getDefault())

    /** Application.onCreate 最早期调用一次；重复调用无效。 */
    fun install(context: Context) {
        if (installed) return
        installed = true
        appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { writeReport(thread, error) }
            // 交回系统默认处理：保留系统崩溃弹窗/日志行为，不改变进程退出的表现
            previous?.uncaughtException(thread, error)
        }
    }

    /** 记录当前页面（导航切换时调用）。 */
    fun setScreen(route: String?) {
        if (route.isNullOrBlank()) return
        screen = route
        mark("进入页面 $route")
    }

    /** 记录一条操作痕迹，崩溃时随堆栈一起落盘。 */
    @Synchronized
    fun mark(action: String) {
        if (crumbs.size >= MAX_BREADCRUMBS) crumbs.removeFirst()
        crumbs.addLast("${stamp.format(Date())}  $action")
    }

    /** 已保存的崩溃记录，按时间从新到旧。 */
    fun files(context: Context): List<File> =
        runCatching {
            dir(context).listFiles()
                ?.filter { it.isFile && it.name.startsWith("crash_") && it.name.endsWith(".txt") }
                ?.sortedByDescending { it.name }
                ?: emptyList()
        }.getOrDefault(emptyList())

    fun read(file: File): String = runCatching { file.readText() }.getOrDefault("")

    fun delete(file: File) {
        runCatching { file.delete() }
    }

    fun clearAll(context: Context) {
        files(context).forEach { runCatching { it.delete() } }
    }

    private fun dir(context: Context): File =
        File(context.filesDir, DIR_NAME).apply { if (!exists()) mkdirs() }

    private fun writeReport(thread: Thread, error: Throwable) {
        val context = appContext ?: return
        val now = Date()
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val maxMb = rt.maxMemory() / (1024 * 1024)
        val sysMem = systemMemory(context)
        val body = StringBuilder()
        body.appendLine("时间：${stamp.format(now)}")
        body.appendLine("应用：${appVersion(context)}")
        body.appendLine("系统：Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）")
        body.appendLine("机型：${Build.MANUFACTURER} ${Build.MODEL}")
        body.appendLine("进程：${context.applicationInfo.processName} · PID ${Process.myPid()} · TID ${Process.myTid()} · UID ${context.applicationInfo.uid}")
        body.appendLine("页面：$screen")
        body.appendLine("线程：${thread.name}")
        body.appendLine("内存：Java 堆 已用 $usedMb MB / 上限 $maxMb MB$sysMem")
        body.appendLine()
        body.appendLine("最近操作：")
        crumbs.forEach { body.appendLine("  $it") }
        body.appendLine()
        body.appendLine("异常：")
        var cause: Throwable? = error
        var depth = 0
        while (cause != null && depth < 5) {
            if (depth > 0) body.appendLine("----- caused by -----")
            body.appendLine("[${depth}] ${cause.javaClass.name}: ${cause.message}")
            body.appendLine(cause.stackTraceToString())
            cause = cause.cause
            depth++
        }
        val target = File(dir(context), "crash_${fileStamp.format(now)}.txt")
        target.writeText(body.toString())
        // 只保留最新的若干条，避免占用空间
        files(context).drop(MAX_FILES).forEach { runCatching { it.delete() } }
    }

    /** 系统内存概览（崩溃线程内同步读取；失败返回空串，不抛异常）。 */
    private fun systemMemory(context: Context): String = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        " · 系统可用 ${mi.availMem / (1024 * 1024)} MB / 总计 ${mi.totalMem / (1024 * 1024)} MB · lowMemory=${mi.lowMemory}"
    }.getOrDefault("")

    private fun appVersion(context: Context): String = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        val debuggable = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "?"
        "${info.versionName ?: "?"} ($code) · ${if (debuggable) "debug" else "release"} · $abi"
    }.getOrDefault("?")
}
