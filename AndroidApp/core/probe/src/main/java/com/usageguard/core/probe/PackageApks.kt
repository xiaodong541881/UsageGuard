package com.usageguard.core.probe

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import kotlin.concurrent.thread

/** Serves APK files only for a verified, non-system installation. */
internal class PackageApks(context: Context) {
    private val manager = context.packageManager

    private fun resolve(pkg: String, uid: Int, user: Int): ApkSet {
        require(PackageInventory.acceptsName(pkg) && user >= 0 && uid / 100_000 == user && uid % 100_000 >= 10_000)
        // The shell process runs as user 0, so other users must be queried explicitly.
        val info: PackageInfo = if (user == 0) {
            manager.getPackageInfo(pkg, 0)
        } else {
            val intType = Int::class.javaPrimitiveType!!
            PackageManager::class.java
                .getMethod("getPackageInfoAsUser", String::class.java, intType, intType)
                .invoke(manager, pkg, 0, user) as PackageInfo
        }
        val app = checkNotNull(info.applicationInfo)
        check(info.packageName == pkg && app.packageName == pkg && app.uid == uid)
        check(app.flags and ApplicationInfo.FLAG_INSTALLED != 0)
        check(app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP or ApplicationInfo.FLAG_PERSISTENT) == 0)
        val splits = app.splitSourceDirs.orEmpty()
        check(splits.size == info.splitNames.orEmpty().size)
        val paths = listOf(checkNotNull(app.sourceDir)) + splits
        return ApkSet(pkg, uid, info.firstInstallTime, info.lastUpdateTime, info.versionCodeLong(), paths.map(::File))
    }

    fun describe(pkg: String, uid: Int, user: Int): String = resolve(pkg, uid, user).describe()

    fun open(pkg: String, uid: Int, user: Int, index: Int, token: String): ParcelFileDescriptor {
        val file = resolve(pkg, uid, user).select(index, token)
        // Stream from the shell process; the client checks the exact byte count on the other end.
        val (readEnd, writeEnd) = ParcelFileDescriptor.createPipe()
        thread(isDaemon = true, name = "apk-backup") {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use { sink ->
                    file.inputStream().use { source -> source.copyTo(sink, 128 * 1024) }
                }
            } catch (_: IOException) {
                // A reader that closes early makes the copy fail; the incomplete backup is rejected.
            }
        }
        return readEnd
    }
}

/** Android 8.0–8.1 do not expose longVersionCode (API 28+), so normalize the value here. */
internal fun PackageInfo.versionCodeLong(): Long =
    if (android.os.Build.VERSION.SDK_INT >= 28) longVersionCode
    else @Suppress("DEPRECATION") versionCode.toLong()

/** APKs are looked up again on every operation so a package update invalidates the old token. */
internal class ApkSet(
    private val pkg: String,
    private val uid: Int,
    installed: Long,
    updated: Long,
    private val version: Long,
    private val files: List<File>
) {
    private val sizes = files.map { it.length() }
    private val token: String

    init {
        check(files.isNotEmpty() && files.distinct().size == files.size)
        check(files.all { it.isAbsolute && it.isFile && it.extension == "apk" } && sizes.all { it > 0 })
        val identity = JSONArray()
            .put(pkg)
            .put(uid)
            .put(installed)
            .put(updated)
            .put(version)
            .put(JSONArray(files.map { it.path }))
            .put(JSONArray(sizes))
            .toString()
        val digest = MessageDigest.getInstance("SHA-256").digest(identity.encodeToByteArray())
        token = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun describe(): String = JSONObject()
        .put("pkg", pkg)
        .put("uid", uid)
        .put("versionCode", version)
        .put("token", token)
        .put("sizes", JSONArray(sizes))
        .toString()

    fun select(index: Int, expectedToken: String): File {
        require(expectedToken == token && index in files.indices)
        return files[index]
    }
}