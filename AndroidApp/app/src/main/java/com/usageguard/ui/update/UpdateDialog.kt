package com.usageguard.ui.update

import androidx.compose.foundation.layout.Arrangement
import com.usageguard.ui.common.rememberPersistentScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.usageguard.ui.theme.Card
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.UpdateRed
import com.usageguard.update.AvailableUpdate
import com.usageguard.update.DownloadState
import com.usageguard.update.formatUpdateSize

/** 全局更新弹窗：自动/手动检查发现新版本时显示在当前页面上方；下载中不可点击外侧/返回关闭。 */
@Composable
fun UpdateDialog(
    update: AvailableUpdate,
    download: DownloadState,
    onSnooze: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: () -> Unit,
) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            shape = RoundedCornerShape(20.dp),
            color = Card,
            tonalElevation = 0.dp,
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(
                    "新版本 ${update.version}",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextMain,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "安装包大小：${formatUpdateSize(update.sizeBytes)}",
                    fontSize = 12.sp,
                    color = TextFaint,
                )
                Spacer(Modifier.height(14.dp))

                if (download is DownloadState.Downloading) {
                    Text(
                        "正在下载 ${download.percent}%",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextMain,
                    )
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { download.percent / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = Primary,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onCancelDownload) {
                            Text("取消下载", fontSize = 14.sp, color = TextSub)
                        }
                    }
                } else {
                    Text(
                        "更新内容",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextMain,
                    )
                    Spacer(Modifier.height(6.dp))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberPersistentScrollState("UpdateDialog.UpdateDialog.1")),
                    ) {
                        if (update.summary.isEmpty()) {
                            Text(
                                "建议前往项目地址查看完整更新日志。",
                                fontSize = 13.sp,
                                color = TextSub,
                            )
                        } else {
                            update.summary.take(6).forEach { line ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                    Text("·  ", fontSize = 13.sp, color = Primary)
                                    Text(
                                        line,
                                        fontSize = 13.sp,
                                        color = TextSub,
                                        lineHeight = 19.sp,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                    if (download is DownloadState.Failed) {
                        Spacer(Modifier.height(8.dp))
                        Text(download.message, fontSize = 12.sp, color = UpdateRed)
                    }
                    if (download is DownloadState.Downloaded) {
                        Spacer(Modifier.height(8.dp))
                        Text("安装包已下载完成，可直接继续安装。", fontSize = 12.sp, color = TextFaint)
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onSnooze) {
                            Text("稍后", fontSize = 14.sp, color = TextSub)
                        }
                        Spacer(Modifier.width(8.dp))
                        val primaryText = when (download) {
                            is DownloadState.Failed -> "重试下载"
                            is DownloadState.Downloaded -> "安装"
                            else -> "下载并安装"
                        }
                        val primaryAction = when (download) {
                            is DownloadState.Downloaded -> onInstall
                            else -> onDownload
                        }
                        Button(onClick = primaryAction) {
                            Text(primaryText, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}