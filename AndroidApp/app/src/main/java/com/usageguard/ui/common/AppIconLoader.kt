package com.usageguard.ui.common

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Collections

/**
 * 全局应用图标内存缓存：IO 线程按目标尺寸解码一次，跨页面复用。
 * 不在主线程调用 PackageManager.getApplicationIcon / toBitmap。
 */
internal object AppIconCache {
    private const val MAX = 360
    private val cache: MutableMap<String, ImageBitmap> = Collections.synchronizedMap(
        object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
                size > MAX
        }
    )

    private fun key(pkg: String, px: Int) = "$pkg@$px"

    fun peek(pkg: String, px: Int): ImageBitmap? = cache[key(pkg, px)]

    fun put(pkg: String, px: Int, bitmap: ImageBitmap) {
        cache[key(pkg, px)] = bitmap
    }

    suspend fun load(context: Context, pkg: String, px: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        peek(pkg, px)?.let { return@withContext it }
        val bmp = runCatching {
            val d: Drawable = context.packageManager.getApplicationIcon(pkg)
            drawToBitmap(d, px)
        }.getOrNull() ?: loadSystemDefault(context, px)
        if (bmp != null) put(pkg, px, bmp)
        bmp
    }

    private fun drawToBitmap(d: Drawable, px: Int): ImageBitmap {
        val size = px.coerceIn(24, 256)
        val out = if (d is BitmapDrawable && d.bitmap != null) {
            Bitmap.createScaledBitmap(d.bitmap, size, size, true)
        } else {
            val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            d.setBounds(0, 0, size, size)
            d.draw(c)
            b
        }
        return out.asImageBitmap()
    }

    private fun loadSystemDefault(context: Context, px: Int): ImageBitmap? {
        val key = "__sys_default__@$px"
        cache[key]?.let { return it }
        val bmp = runCatching {
            val d = context.getDrawable(android.R.drawable.sym_def_app_icon)
                ?: context.packageManager.getDefaultActivityIcon()
            drawToBitmap(d, px)
        }.getOrNull() ?: return null
        cache[key] = bmp
        return bmp
    }

    /** 预取一组包名图标（后台 IO，不阻塞调用方） */
    suspend fun prefetch(context: Context, pkgs: Collection<String>, px: Int = 96) {
        withContext(Dispatchers.IO) {
            for (p in pkgs.asSequence().filter { it.isNotBlank() && !it.startsWith("system:") }.distinct().take(80)) {
                if (peek(p, px) == null) load(context, p, px)
            }
        }
    }

    fun hasIcon(context: Context, pkg: String): Boolean = runCatching {
        context.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
        true
    }.getOrDefault(false)
}