package com.usageguard.ui.screens

import androidx.compose.foundation.clickable
import com.usageguard.ui.common.rememberPersistentLazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.ui.common.Chevron
import com.usageguard.ui.common.InsetDivider
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub

/** 第三方许可条目：只列出 UsageGuard 实际打包/使用的组件。 */
data class ThirdPartyLicenseItem(
    val id: String,
    val name: String,
    val license: String,
    val assetPath: String,
    val note: String? = null,
)

val ThirdPartyLicenses: List<ThirdPartyLicenseItem> = listOf(
    ThirdPartyLicenseItem(
        id = "shizuku",
        name = "Shizuku",
        license = "Apache-2.0",
        assetPath = "licenses/libadb/Shizuku-LICENSE.txt",
        note = "Shizuku API / Provider（dev.rikka.shizuku），及其无线 ADB 配对实现。",
    ),
        ThirdPartyLicenseItem(
        id = "conscrypt",
        name = "Conscrypt",
        license = "Apache-2.0",
        assetPath = "licenses/conscrypt/LICENSE",
        note = "org.conscrypt:conscrypt-android，包含 Netty 与 Apache Harmony 的修改部分，声明见 Conscrypt NOTICE。",
    ),
    ThirdPartyLicenseItem(
        id = "boringssl",
        name = "BoringSSL",
        license = "OpenSSL, ISC, MIT",
        assetPath = "licenses/conscrypt/BoringSSL-LICENSE.txt",
        note = "BoringSSL 及其随附的 OpenSSL、SSLeay、ISC、fiat-crypto MIT 等许可声明。",
    ),
    ThirdPartyLicenseItem(
        id = "android_ndk",
        name = "Android NDK",
        license = "Apache-2.0 及其他开源许可",
        assetPath = "licenses/libadb/NDK-NOTICE.txt",
        note = "用于构建 libusageguard_shell.so，NDK 工具链与运行时组件声明见下。",
    ),
    ThirdPartyLicenseItem(
        id = "androidx",
        name = "AndroidX",
        license = "Apache-2.0",
        assetPath = "licenses/apache-2.0.txt",
        note = "Activity、Core、DocumentFile、Lifecycle、Navigation、Room 等 AndroidX 库。",
    ),
    ThirdPartyLicenseItem(
        id = "compose",
        name = "Jetpack Compose",
        license = "Apache-2.0",
        assetPath = "licenses/apache-2.0.txt",
        note = "Compose UI、Material 3 与相关 Compose 运行时。",
    ),
    ThirdPartyLicenseItem(
        id = "kotlin",
        name = "Kotlin, kotlinx.coroutines",
        license = "Apache-2.0",
        assetPath = "licenses/apache-2.0.txt",
        note = "Kotlin 标准库与 kotlinx.coroutines 协程库。",
    ),
    ThirdPartyLicenseItem(
        id = "json",
        name = "JSON (org.json)",
        license = "JSON License",
        assetPath = "licenses/json-license.txt",
        note = "org.json:json，用于解析发布接口与本地数据序列化。",
    ),
)

@Composable
fun LicenseScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val body = remember {
        loadLicenseAsset(context, "licenses/POLYFORM-NONCOMMERCIAL-1.0.0.txt")
    }
    LicenseReader(
        title = "许可协议",
        content = body,
        note = "PolyForm Noncommercial License 1.0.0\nCopyright (c) 2026 xiaodong541881",
        onBack = onBack,
    )
}

@Composable
fun ThirdPartyLicensesScreen(
    onBack: () -> Unit,
    onOpenLicense: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            Text("第三方许可", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        }
        Spacer(Modifier.height(8.dp))
        Card(Modifier.fillMaxWidth()) {
            LazyColumn {
                items(ThirdPartyLicenses, key = { it.id }) { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onOpenLicense(item.id) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                            Spacer(Modifier.height(2.dp))
                            Text(item.license, fontSize = 12.sp, color = TextSub)
                        }
                        Chevron()
                    }
                    InsetDivider()
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun ThirdPartyLicenseDetailScreen(
    id: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val item = ThirdPartyLicenses.firstOrNull { it.id == id }
    if (item == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("未找到该许可条目", fontSize = 14.sp, color = TextFaint)
        }
        return
    }
    val body = remember(item.id) { loadLicenseAsset(context, item.assetPath) }
    val note = buildString {
        append(item.name).append(" · ").append(item.license)
        item.note?.let { append("\n").append(it) }
    }
    LicenseReader(
        title = item.name,
        content = body,
        note = note,
        onBack = onBack,
    )
}

@Composable
private fun LicenseReader(
    title: String,
    content: String,
    note: String?,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        }
        Spacer(Modifier.height(8.dp))
        Card(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 16.dp),
        ) {
            val lines = remember(content) { content.lines() }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
    state = rememberPersistentLazyListState("LicenseScreens.LicenseReader.${title.hashCode()}")
) {
                if (!note.isNullOrBlank()) {
                    item {
                        Text(note, fontSize = 13.sp, color = TextMain, lineHeight = 20.sp)
                        Spacer(Modifier.height(14.dp))
                    }
                }
                items(lines) { line ->
                    if (line.isBlank()) {
                        Spacer(Modifier.height(6.dp))
                    } else {
                        Text(line, fontSize = 12.sp, color = TextSub, lineHeight = 18.sp)
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

private fun loadLicenseAsset(context: android.content.Context, path: String): String =
    runCatching {
        context.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }.getOrElse { "未找到许可文本：$path" }