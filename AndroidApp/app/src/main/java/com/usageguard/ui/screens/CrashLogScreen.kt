package com.usageguard.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.crash.CrashReporter
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.rememberPersistentLazyListState
import com.usageguard.ui.theme.Field
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub

/**
 * 崩溃记录页：列出本机保存的闪退记录（时间 / 页面 / 异常摘要），
 * 可展开看完整堆栈、复制、分享或删除。全部数据只在本机，不上传。
 */
@Composable
fun CrashLogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val entries = remember { mutableStateListOf(*CrashReporter.files(context).toTypedArray()) }
    var expanded by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        entries.clear()
        entries.addAll(CrashReporter.files(context))
        expanded = null
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        state = rememberPersistentLazyListState("Screens.CrashLogScreen.1"),
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain) }
                Text("崩溃记录", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
                if (entries.isNotEmpty()) {
                    OutlinedButton(onClick = {
                        val all = entries.joinToString("\n\n===== 上一条 / 下一条 =====\n\n") { CrashReporter.read(it) }
                        copyText(context, "崩溃记录（全部 ${entries.size} 条）", all)
                        Toast.makeText(context, "已复制全部 ${entries.size} 条", Toast.LENGTH_SHORT).show()
                    }) { Text("复制全部", fontSize = 13.sp) }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = {
                        CrashReporter.clearAll(context)
                        refresh()
                        Toast.makeText(context, "已清空崩溃记录", Toast.LENGTH_SHORT).show()
                    }) { Text("清空", fontSize = 13.sp) }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "闪退时自动保存到本机，包含时间、版本与构建类型、ABI、机型、进程 PID、页面路由、线程、内存、最近操作痕迹和完整堆栈，不上传、不联网；「复制全部」会按时间从新到旧拼接所有记录。",
                fontSize = 12.sp, color = TextFaint, lineHeight = 17.sp
            )
            Spacer(Modifier.height(6.dp))
        }
        if (entries.isEmpty()) {
            item { EmptyState("暂无崩溃记录：正常使用即可，闪退会自动保存到这里。") }
        } else {
            items(entries, key = { it.name }) { file ->
                val open = expanded == file.name
                val text = remember(file.name, open) { if (open) CrashReporter.read(file) else "" }
                val header = remember(file.name) { crashHeader(CrashReporter.read(file)) }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(header.time, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                        Spacer(Modifier.height(4.dp))
                        Text("${header.page} · ${header.summary}", fontSize = 12.sp, color = TextSub, lineHeight = 17.sp)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BoxedAction("${if (open) "收起" else "展开堆栈"}") {
                                expanded = if (open) null else file.name
                            }
                            BoxedAction("复制") {
                                copyText(context, "崩溃记录 ${header.time}", CrashReporter.read(file))
                                Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                            }
                            BoxedAction("分享") {
                                shareText(context, CrashReporter.read(file))
                            }
                            BoxedAction("删除", tint = TextFaint) {
                                CrashReporter.delete(file)
                                refresh()
                            }
                        }
                        if (open) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                color = TextSub,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Field)
                                    .padding(10.dp),
                            )
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

private data class CrashHeader(val time: String, val page: String, val summary: String)

private fun crashHeader(raw: String): CrashHeader {
    var time = "未知时间"
    var page = "未知页面"
    var summary = "未知异常"
    var expectException = false
    raw.lineSequence().forEach { line ->
        when {
            line.startsWith("时间：") -> time = line.removePrefix("时间：").trim()
            line.startsWith("页面：") -> page = line.removePrefix("页面：").trim()
            line.startsWith("异常：") -> expectException = true
            expectException && line.trim().startsWith("[0]") ->
                summary = line.trim().removePrefix("[0]").trim()
        }
    }
    return CrashHeader(time, page, summary)
}

@Composable
private fun BoxedAction(label: String, tint: androidx.compose.ui.graphics.Color = Primary, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Field)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tint)
    }
}

private fun copyText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun shareText(context: Context, text: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, "分享崩溃记录"))
    }
}
