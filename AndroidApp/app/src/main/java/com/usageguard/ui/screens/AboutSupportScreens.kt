// 用量管家：关于页二级页面 —— 赞赏作者（支付宝 / 微信赞赏码）与联系作者。
package com.usageguard.ui.screens

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.usageguard.R
import com.usageguard.ui.common.AppSegmentedControl
import com.usageguard.ui.common.rememberPersistentScrollState
import com.usageguard.ui.theme.Card as CardColor
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 赞赏作者独立页：顶部支付宝 / 微信切换，图片本身裁成圆角，不加外层卡片，长按保存透明底 PNG。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SupportAuthorScreen(onBack: () -> Unit) {
    var tab by remember { mutableStateOf(0) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resId = if (tab == 0) R.drawable.ic_support_alipay else R.drawable.ic_support_wechat
    val fileName = if (tab == 0) "UsageGuard_alipay_${System.currentTimeMillis()}.png" else "UsageGuard_wechat_${System.currentTimeMillis()}.png"
    var pendingRes by remember { mutableStateOf<Pair<Int, String>?>(null) }
    val save: (Int, String) -> Unit = { id, name ->
        scope.launch {
            val ok = withContext(Dispatchers.IO) { saveRoundedQrToGallery(context, id, name) }
            Toast.makeText(context, if (ok) "已保存到相册" else "保存失败，请检查存储权限", Toast.LENGTH_SHORT).show()
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val target = pendingRes
        pendingRes = null
        if (granted && target != null) save(target.first, target.second)
        else if (!granted) Toast.makeText(context, "未授予存储权限，无法保存图片", Toast.LENGTH_SHORT).show()
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("AboutSupport.SupportAuthorScreen.1")).padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            Text("赞赏作者", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        }
        Spacer(Modifier.height(12.dp))
        AppSegmentedControl(
            labels = listOf("支付宝", "微信"),
            selectedIndex = tab,
            onSelect = { tab = it },
        )
        Spacer(Modifier.height(20.dp))
        Text(
            "您的支持就是我最大的动力",
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(
                painter = painterResource(resId),
                contentDescription = if (tab == 0) "支付宝赞赏码" else "微信赞赏码",
                modifier = Modifier
                    .size(260.dp)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = {
                            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                            ) {
                                pendingRes = resId to fileName
                                permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            } else {
                                save(resId, fileName)
                            }
                        },
                    ),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "长按图片可保存",
            fontSize = 12.sp, color = TextFaint, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(28.dp))
    }
}

/** 保存已裁成圆角、透明背景的二维码 PNG 到系统相册（Android 10+ 走 MediaStore，无需存储权限）。 */
private fun saveRoundedQrToGallery(context: Context, resId: Int, name: String): Boolean = runCatching {
    val bitmap = BitmapFactory.decodeResource(context.resources, resId)?.let { src ->
        if (src.config == android.graphics.Bitmap.Config.ARGB_8888) src
        else src.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
    } ?: return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/UsageGuard")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        try {
            resolver.openOutputStream(uri)?.use { out ->
                if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)) return false
            } ?: return false
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            false
        }
    } else {
        @Suppress("DEPRECATION")
        val dir = java.io.File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "UsageGuard")
        if (!dir.exists() && !dir.mkdirs()) return false
        val file = java.io.File(dir, name)
        java.io.FileOutputStream(file).use { out ->
            if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)) return false
        }
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("image/png"), null)
        true
    }
}.getOrDefault(false)

/** 联系作者独立页：QQ 整行点击复制；酷安已安装直接跳转作者主页，未安装复制昵称。 */
@Composable
fun ContactAuthorScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("AboutSupport.ContactAuthorScreen.1")).padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            Text("联系作者", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "遇到问题、有更好的建议或想交流，都可以通过下面的方式联系我。\n如果建议被采纳，说不定下个版本就会加上。",
            fontSize = 14.sp, color = TextSub, lineHeight = 22.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Spacer(Modifier.height(14.dp))
        Text(
            "点击可复制或跳转",
            fontSize = 11.sp, color = TextFaint,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Spacer(Modifier.height(8.dp))
        ContactRow(
            label = "QQ",
            value = "2591669385",
            onClick = {
                copyPlainText(context, "QQ号", "2591669385")
                Toast.makeText(context, "已复制 QQ 号", Toast.LENGTH_SHORT).show()
            },
        )
        Spacer(Modifier.height(10.dp))
        ContactRow(
            label = "酷安",
            value = "董胖不胖",
            onClick = { openCoolapkAuthor(context) },
        )
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun ContactRow(label: String, value: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CardColor),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, fontSize = 15.sp, color = TextMain)
            Spacer(Modifier.weight(1f))
            Text(value, fontSize = 14.sp, color = TextSub)
        }
    }
}

@Suppress("DEPRECATION")
private fun copyPlainText(context: Context, label: String, text: String) {
    runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    }
}

private fun openCoolapkAuthor(context: Context) {
    val pkg = "com.coolapk.market"
    val installed = runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
    if (!installed) {
        copyPlainText(context, "酷安昵称", "董胖不胖")
        Toast.makeText(context, "已复制酷安昵称", Toast.LENGTH_SHORT).show()
        return
    }
    val profile = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.coolapk.com/u/17381294")).apply {
        setPackage(pkg)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(profile) }.isSuccess) return
    val home = context.packageManager.getLaunchIntentForPackage(pkg)?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    if (home != null && runCatching { context.startActivity(home) }.isSuccess) return
    copyPlainText(context, "酷安昵称", "董胖不胖")
    Toast.makeText(context, "已复制酷安昵称", Toast.LENGTH_SHORT).show()
}