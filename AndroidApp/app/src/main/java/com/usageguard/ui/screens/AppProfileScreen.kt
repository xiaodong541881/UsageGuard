package com.usageguard.ui.screens
import com.usageguard.ui.common.InsetDivider

import android.widget.Toast
import com.usageguard.ui.common.rememberPersistentScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.data.repo.AppArchiveRow
import com.usageguard.data.repo.ComponentRow
import com.usageguard.data.repo.UsageRepository
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.AppFilterChip
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.ErrorState
import com.usageguard.ui.common.LoadingState
import com.usageguard.ui.common.SectionTitle
import com.usageguard.ui.theme.Field
import com.usageguard.ui.theme.Line
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.tnum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 应用档案页：所有应用共用，PackageManager 真实读取（应用档案 AppArchiveRow）。 */
@Composable
fun AppProfileScreen(
    pkg: String,
    repo: UsageRepository,
    onBack: () -> Unit,
) {
    var ui by remember(pkg) { mutableStateOf<ProfileUi>(ProfileUi.Loading) }
    LaunchedEffect(pkg) {
        // 全部真实读取放 IO 线程；首帧先出框架+占位
        ui = withContext(Dispatchers.IO) { repo.appArchive(pkg) }?.let { ProfileUi.Loaded(it) }
            ?: ProfileUi.Error
    }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            Spacer(Modifier.width(4.dp))
            Text("应用档案", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        }
        when (val s = ui) {
            is ProfileUi.Loading -> LoadingState(text = "正在加载…")
            is ProfileUi.Error -> ErrorState(text = "无法读取应用档案")
            is ProfileUi.Loaded -> ProfileContent(s.a, pkg) { text, toast ->
                clipboard.setText(AnnotatedString(text))
                Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

private sealed interface ProfileUi {
    data object Loading : ProfileUi
    data object Error : ProfileUi
    data class Loaded(val a: AppArchiveRow) : ProfileUi
}

@Composable
private fun ProfileContent(a: AppArchiveRow, pkg: String, onCopy: (String, String) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberPersistentScrollState("AppProfileScreen.ProfileContent.$pkg"))
            .padding(horizontal = 16.dp)
    ) {
        // ① 顶部卡片：图标 + 名称 + 包名（复制）+ 4 等分统计
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(pkg, a.label, size = 56.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            a.label,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextMain,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                pkg,
                                fontSize = 13.sp,
                                color = TextFaint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onCopy(pkg, "已复制包名") },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "复制",
                                    fontSize = 12.sp,
                                    color = Primary,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                InsetDivider(Modifier)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    StatCell("${a.targetSdk}", "目标 SDK", Modifier.weight(1f))
                    VDivider()
                    StatCell(fmtBytes(a.apkBytes), "安装包大小", Modifier.weight(1f))
                    VDivider()
                    StatCell("${a.nativeLibs.size}", "原生库", Modifier.weight(1f))
                    VDivider()
                    StatCell("${a.totalComponents}", "应用组件", Modifier.weight(1f))
                }
            }
        }
        Spacer(Modifier.height(18.dp))

        // ② 基本信息
        SectionTitle("基本信息")
        Spacer(Modifier.height(6.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                ArchiveRow("版本", a.versionName, a.versionCode.toString())
                ArchiveRow("目标 SDK", "${a.targetSdk}", "最低 ${a.minSdk}")
                ArchiveRow("安装时间", fmtArchTime(a.installedAt))
                ArchiveRow("更新时间", fmtArchTime(a.updatedAt))
                ArchiveRow("安装来源", a.sourceLabel ?: "本地安装（无商店来源）", a.sourcePkg)
                ArchiveRow("安装包大小", fmtBytes(a.apkBytes))
                val total = a.storageTotal
                ArchiveRow(
                    "存储占用",
                    if (total == null) "系统未授予存储统计权限" else fmtBytes(total),
                    if (total == null) "安装包大小 ${fmtBytes(a.apkBytes)}" else "应用 ${fmtBytes(a.storageApp ?: 0)} · 数据 ${fmtBytes(a.storageData ?: 0)} · 缓存 ${fmtBytes(a.storageCache ?: 0)}",
                )
                ArchiveRow("明文 HTTP", if (a.usesCleartext) "允许" else "不允许")
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "部分系统限制仅对较新的目标 SDK 生效。",
            fontSize = 11.sp,
            color = TextFaint,
            modifier = Modifier.padding(bottom = 12.dp),
        )

        // ③ 文件路径
        SectionTitle("文件路径")
        Spacer(Modifier.height(6.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                PathRow("安装包路径", a.sourceDir)
                Spacer(Modifier.height(10.dp))
                InsetDivider(Modifier)
                Spacer(Modifier.height(10.dp))
                PathRow("内部数据路径", a.dataDir)
                Spacer(Modifier.height(10.dp))
                InsetDivider(Modifier)
                Spacer(Modifier.height(10.dp))
                PathRow("外部数据路径", a.externalDir)
            }
        }
        Spacer(Modifier.height(18.dp))

        // ④ 签名证书
        SectionTitle("签名证书")
        Spacer(Modifier.height(6.dp))
        Card(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .clickable { a.sha256?.let { onCopy(it, "已复制证书指纹") } }
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("SHA-256", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Spacer(Modifier.height(6.dp))
                Text(
                    a.sha256 ?: "系统未提供签名信息",
                    fontSize = 12.sp,
                    color = TextSub,
                    lineHeight = 18.sp,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "点按可复制证书指纹。",
            fontSize = 11.sp,
            color = TextFaint,
            modifier = Modifier.padding(bottom = 12.dp),
        )

        // ⑤ 原生库
        TitleRow("原生库", "${a.nativeLibs.size}")
        Spacer(Modifier.height(6.dp))
        if (a.nativeLibs.isEmpty()) {
            EmptyState(text = "无原生库")
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    a.nativeLibs.forEachIndexed { i, (name, abi) ->
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(
                                name,
                                fontSize = 13.sp,
                                color = TextMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(abi, fontSize = 11.sp, color = TextFaint)
                        }
                        if (i < a.nativeLibs.lastIndex) {
                            InsetDivider()
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "应用自带的 .so 原生代码库，按 CPU 架构列出。",
            fontSize = 11.sp,
            color = TextFaint,
            modifier = Modifier.padding(bottom = 12.dp),
        )

        // ⑥ 应用组件
        TitleRow("应用组件", "${a.totalComponents}")
        Spacer(Modifier.height(8.dp))
        var filter by remember(a) { mutableStateOf("全部") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("全部", "开机启动", "对外开放", "已禁用").forEach { f ->
                AppFilterChip(f, filter == f) { filter = f }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "应用在清单中声明的全部组件。",
            fontSize = 11.sp,
            color = TextFaint,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        ComponentGroup("界面（Activity）", a.activities.filter { passFilter(it, filter) })
        ComponentGroup("服务（Service）", a.services.filter { passFilter(it, filter) })
        ComponentGroup("广播接收器（Receiver）", a.receivers.filter { passFilter(it, filter) })
        ComponentGroup("内容提供者（Provider）", a.providers.filter { passFilter(it, filter) })
        Spacer(Modifier.height(24.dp))
    }
}

private fun passFilter(c: ComponentRow, filter: String): Boolean = when (filter) {
    "开机启动" -> c.bootReceiver
    "对外开放" -> c.exported
    "已禁用" -> !c.enabled
    else -> true
}

@Composable
private fun StatCell(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            style = tnum(TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = TextFaint, textAlign = TextAlign.Center)
    }
}

@Composable
private fun VDivider() {
    Box(
        Modifier
            .width(0.5.dp)
            .height(36.dp)
            .background(Line)
    )
}

@Composable
private fun ArchiveRow(name: String, value: String, sub: String? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, fontSize = 13.sp, color = TextSub, modifier = Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                value,
                fontSize = 13.sp,
                color = TextMain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
            )
            if (sub != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    sub,
                    fontSize = 11.sp,
                    color = TextFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

@Composable
private fun PathRow(name: String, path: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(name, fontSize = 13.sp, color = TextSub)
        Spacer(Modifier.height(3.dp))
        Text(path, fontSize = 12.sp, color = TextMain)
    }
}

@Composable
private fun TitleRow(title: String, count: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        Spacer(Modifier.weight(1f))
        Text(count, fontSize = 13.sp, color = TextFaint)
    }
}

@Composable
private fun ComponentGroup(title: String, items: List<ComponentRow>) {
    if (items.isEmpty()) return
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        Spacer(Modifier.weight(1f))
        Text("${items.size}", fontSize = 12.sp, color = TextFaint)
    }
    Spacer(Modifier.height(6.dp))
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 4.dp)) {
            items.forEachIndexed { i, c ->
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(
                        c.name,
                        fontSize = 13.sp,
                        color = TextMain,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val tags = buildList {
                        if (c.exported) add("对外开放")
                        if (!c.enabled) add("已禁用")
                    }
                    if (tags.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            tags.forEach { t ->
                                Text(
                                    t,
                                    fontSize = 9.sp,
                                    color = TextSub,
                                    modifier = Modifier
                                        .background(Field, RoundedCornerShape(6.dp))
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                }
                if (i < items.lastIndex) {
                    InsetDivider()
                }
            }
        }
    }
}

private fun fmtArchTime(t: Instant?): String = t?.let {
    DateTimeFormatter.ofPattern("M月d日 HH:mm").withZone(ZoneId.systemDefault()).format(it)
} ?: "系统未记录"

/** 1024 进制统一字节格式化（与详情页一致，避免同一应用出现两种体积）。 */
private fun fmtBytes(b: Long): String = when {
    b >= 1L shl 30 -> String.format("%.1f GB", b.toDouble() / (1L shl 30))
    b >= 1L shl 20 -> String.format("%.1f MB", b.toDouble() / (1L shl 20))
    b >= 1L shl 10 -> String.format("%.1f KB", b.toDouble() / (1L shl 10))
    else -> "$b B"
}
