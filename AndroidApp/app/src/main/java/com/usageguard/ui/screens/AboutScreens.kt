// 用量管家：关于本应用独立页 + 功能介绍 + 更新日志（列表/详情，独立二级页不弹窗）。
// 更新日志数据源：ChangelogData（从 releases/ 各版本 CHANGELOG.md 打包，离线读取）。
package com.usageguard.ui.screens

import com.usageguard.ui.common.AppSwitch
import androidx.compose.foundation.clickable
import com.usageguard.ui.common.rememberPersistentScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.pm.PackageInfoCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.data.ChangelogData
import com.usageguard.data.ChangelogEntry
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.Chevron
import com.usageguard.ui.common.ErrorState
import com.usageguard.ui.common.InsetDivider
import com.usageguard.ui.theme.Card
import com.usageguard.ui.theme.Line
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.UpdateRed
import com.usageguard.ui.theme.tnum
import com.usageguard.update.UpdateUiState

/** 关于本应用独立页（居中图标/名称/版本 + 更新与项目入口 + 简介 + 隐私承诺 + 开发者信息）。 */
@Composable
fun AboutScreen(
    onBack: () -> Unit,
    onOpenFeatures: () -> Unit,
    onOpenChangelog: () -> Unit,
    updateState: UpdateUiState = UpdateUiState(),
    onCheckUpdate: () -> Unit = {},
    onAutoCheckChange: (Boolean) -> Unit = {},
    onOpenProject: () -> Unit = {},
    onOpenSupport: () -> Unit = {},
    onOpenContact: () -> Unit = {},
    onOpenLicense: () -> Unit = {},
    onOpenThirdParty: () -> Unit = {},
) {
    val context = LocalContext.current
    val info = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
    }
    val versionName = info?.versionName ?: "?"
    val versionCode = info?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L
    val checkStatus = when {
        updateState.checking -> "检查中…"
        updateState.available != null -> "有新版本"
        else -> "版本 $versionName"
    }
    val checkStatusColor = if (!updateState.checking && updateState.available != null) UpdateRed else TextFaint
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("AboutScreens.AboutScreen.1")).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            Text("关于", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        }
        Spacer(Modifier.height(20.dp))
        // 顶部居中：应用图标 + 名称 + 版本号
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            AppIcon(context.packageName, "用量管家", 72.dp)
            Spacer(Modifier.height(12.dp))
            Text("用量管家", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Spacer(Modifier.height(4.dp))
            Text("版本 v$versionName（$versionCode）", style = tnum(TextStyle(fontSize = 13.sp)), color = TextFaint)
            Spacer(Modifier.height(2.dp))
            Text("开发者：董胖不胖", fontSize = 12.sp, color = TextFaint)
        }
        Spacer(Modifier.height(16.dp))
        // 检查更新 / 自动检查更新
        Card(Modifier.fillMaxWidth()) {
            Column {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !updateState.checking, onClick = onCheckUpdate)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("检查更新", fontSize = 15.sp, color = TextMain, modifier = Modifier.weight(1f))
                    Text(checkStatus, fontSize = 12.sp, color = checkStatusColor)
                    Spacer(Modifier.width(8.dp))
                    Chevron()
                }
                InsetDivider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onAutoCheckChange(!updateState.autoCheck) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("自动检查更新", fontSize = 15.sp, color = TextMain, modifier = Modifier.weight(1f))
                    AppSwitch(
                        checked = updateState.autoCheck,
                        onCheckedChange = onAutoCheckChange,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        // 功能与项目入口
        Card(Modifier.fillMaxWidth()) {
            Column {
                AboutLinkRow("功能介绍", onClick = onOpenFeatures)
                InsetDivider()
                AboutLinkRow("更新日志", trailing = "查看各版本更新内容", onClick = onOpenChangelog)
                InsetDivider()
                AboutLinkRow("项目地址", trailing = "GitHub", onClick = onOpenProject)
                InsetDivider()
                AboutLinkRow("赞赏作者", onClick = onOpenSupport)
                InsetDivider()
                AboutLinkRow("联系作者", onClick = onOpenContact)
                InsetDivider()
                AboutLinkRow("许可协议", trailing = "PolyForm Noncommercial 1.0.0", onClick = onOpenLicense)
                InsetDivider()
                AboutLinkRow("第三方许可", onClick = onOpenThirdParty)
            }
        }
        Spacer(Modifier.height(12.dp))
        // 隐私承诺
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("隐私承诺", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Spacer(Modifier.height(6.dp))
                Text(
                    "本应用联网仅用于检查更新、下载新版本；不会上传您的个人隐私或手机中其他应用信息，所有监控数据只保存在本机。",
                    fontSize = 13.sp, color = TextSub, textAlign = TextAlign.Start
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
@Composable
private fun AboutLinkRow(
    label: String,
    trailing: String? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 15.sp, color = TextMain, modifier = Modifier.weight(1f))
        if (!trailing.isNullOrBlank()) {
            Text(trailing, fontSize = 12.sp, color = TextFaint)
            Spacer(Modifier.width(8.dp))
        }
        Chevron()
    }
}
/** 功能介绍独立页（静态详细说明）。 */
@Composable
fun FeaturesScreen(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("AboutScreens.FeaturesScreen.1")).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            Text("功能介绍", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "用量管家（UsageGuard）是一款本地优先的安卓使用统计、权限与隐私监控、应用管理和电池统计工具：支持屏幕与后台使用时长、应用分类、权限调用与网络连接记录、风险提醒、电池与耗电诊断、待机监测，以及流量、通知统计和本地数据导出。所有监控数据只保存在本机，不上传隐私。",
            fontSize = 13.sp, color = TextSub, lineHeight = 20.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                FeatureBlock(
                    title = "核心功能",
                    lines = listOf(
                        "使用统计：屏幕 / 后台使用时长、启动与后台次数、日周月趋势与排行、按小时分布",
                        "权限与隐私监控：AppOps 权限调用明细（中文）、行为分类明细、异常记录与风险分",
                        "应用管理：强行停止 / 停用 / 卸载、权限一键禁用 / 恢复、监控白名单、APK 备份",
                        "电池统计：电量状态、逐应用真实耗电排行（mAh，Root 直读系统数据）、每日耗电快照、电池健康",
                        "风险分与提醒：异常调用即时提醒、隐私周报、使用时长超限提醒",
                        "本地数据：导出权限 / 网络记录（CSV / JSON / 文本）、数据保留策略",
                    )
                )
                Spacer(Modifier.height(14.dp))
                FeatureBlock(
                    title = "适用人群",
                    lines = listOf(
                        "注重隐私、不想数据上云的普通用户",
                        "想查应用后台权限 / 行为的用户",
                        "需要屏幕时长、应用管理与耗电统计的用户",
                        "使用 Root / 无线调试 / Shizuku 的进阶用户",
                    )
                )
                Spacer(Modifier.height(14.dp))
                FeatureBlock(
                    title = "支持监控方式",
                    lines = listOf(
                        "Root（SukiSU / KernelSU 等，全功能采集与管理）",
                        "无线调试（免 Root，通知内输入配对码即可连接）",
                        "Shizuku（免 Root，轻量授权后连接）",
                    )
                )
                Spacer(Modifier.height(14.dp))
                FeatureBlock(
                    title = "权限细分清单",
                    lines = listOf(
                        "常用权限：精确 / 粗略位置、后台位置、相机、麦克风、通讯录、照片和媒体、电话、短信、日历、附近设备、通知、身体传感器、剪贴板、已安装应用列表、媒体位置信息、NFC、生物识别、健康数据",
                        "联网与后台：网络权限仅用于检查更新和下载新版本（不上传个人隐私或任何应用信息）、后台数据与后台调用次数",
                        "特殊权限：Root（SukiSU / KernelSU）、无线调试配对、Shizuku、通知使用权、使用情况访问权限",
                        "系统管理：应用安装 / 卸载、强制停止 / 停用 / 启用、电池优化",
                    )
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
@Composable
private fun FeatureBlock(title: String, lines: List<String>) {
    Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
    Spacer(Modifier.height(6.dp))
    lines.forEach { line ->
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text("·  ", fontSize = 13.sp, color = Primary)
            Text(line, fontSize = 13.sp, color = TextSub, modifier = Modifier.weight(1f))
        }
    }
}
/** 更新日志列表页（从新到旧，行间细分割线，整行可点击进入详情）。 */
@Composable
fun ChangelogListScreen(
    onBack: () -> Unit,
    onOpenVersion: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            Text("更新日志", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        }
        Spacer(Modifier.height(6.dp))
        Text("各版本主要更新内容（数据随应用内置保存）", fontSize = 12.sp, color = TextFaint)
        Spacer(Modifier.height(10.dp))
        Card(Modifier.fillMaxWidth()) {
            LazyColumn {
                items(ChangelogData.entries, key = { it.version }) { entry ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onOpenVersion(entry.version) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "用量管家 ${entry.version} 主要更新",
                                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(entry.date, fontSize = 12.sp, color = TextFaint)
                        }
                        Spacer(Modifier.width(8.dp))
                        Chevron()
                    }
                    InsetDivider()
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
/** 更新日志详情页（独立二级页：返回 + 标题 + 日期 + 该版本 CHANGELOG 正文）。 */
@Composable
fun ChangelogDetailScreen(
    version: String,
    onBack: () -> Unit,
) {
    val entry = ChangelogData.entries.firstOrNull { it.version == version }
    Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("AboutScreens.ChangelogDetailScreen.$version")).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            Text(
                entry?.let { "用量管家 ${it.version} 主要更新" } ?: "$version 更新内容",
                fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(entry?.date ?: "", fontSize = 12.sp, color = TextFaint)
        Spacer(Modifier.height(10.dp))
        if (entry == null) {
            ErrorState(text = "未找到该版本更新日志")
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    ChangelogBody(entry.body)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
/** 按行渲染 CHANGELOG 正文（## 分段标题加粗；**加粗**标记去掉；列表行原样展示，不编造）。 */
@Composable
private fun ChangelogBody(body: String) {
    body.lineSequence().forEach { raw ->
        val line = raw.trimEnd()
        when {
            line.isBlank() -> Spacer(Modifier.height(6.dp))
            line.startsWith("### ") -> {
                Spacer(Modifier.height(8.dp))
                Text(
                    line.removePrefix("### ").replace("**", ""),
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain
                )
                Spacer(Modifier.height(4.dp))
            }
            line.startsWith("## ") -> {
                Spacer(Modifier.height(10.dp))
                Text(
                    line.removePrefix("## ").replace("**", ""),
                    fontSize = 15.sp, fontWeight = FontWeight.Bold, color = TextMain
                )
                Spacer(Modifier.height(4.dp))
            }
            line.startsWith("# ") -> Unit // 顶部版本标题行（正文不含）
            else -> {
                val clean = line.replace("**", "")
                Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
                    if (clean.startsWith("- ")) {
                        Text("·  ", fontSize = 13.sp, color = Primary)
                        Text(clean.removePrefix("- "), fontSize = 13.sp, color = TextSub, modifier = Modifier.weight(1f))
                    } else {
                        Text(clean, fontSize = 13.sp, color = TextSub, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
