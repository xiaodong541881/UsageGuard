package com.usageguard.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import com.usageguard.ui.common.rememberPersistentScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.data.category.AppCategoryCatalog
import com.usageguard.data.category.CategoryIds
import com.usageguard.data.repo.AppCategory
import com.usageguard.data.repo.OnlineBatch
import com.usageguard.data.repo.OnlineBatchItem
import com.usageguard.data.repo.UsageRepository
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.InsetDivider
import com.usageguard.ui.common.LoadingState
import com.usageguard.ui.theme.Card
import com.usageguard.ui.theme.ControlField
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 自动联网分类结果页：长期保留最近一次批次，支持确认/修改/忽略建议与再次修改。
 */
@Composable
fun OnlineCategoryResultScreen(
    repo: UsageRepository,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    var batch by remember { mutableStateOf<OnlineBatch?>(null) }
    var loading by remember { mutableStateOf(true) }
    var pickerPkg by remember { mutableStateOf<String?>(null) }
    val cats by produceState<List<AppCategory>>(emptyList(), tick) {
        value = runCatching { repo.appCategories() }.getOrDefault(emptyList())
    }

    LaunchedEffect(tick) {
        loading = true
        batch = runCatching { repo.lastOnlineBatch() }.getOrNull()
        loading = false
    }

    fun categoryName(id: Int?): String {
        if (id == null) return "未分类"
        if (id == CategoryIds.UNCLASSIFIED) return "未分类"
        val c = cats.firstOrNull { it.id == id }
        return if (c != null) AppCategoryCatalog.displayName(c.id, c.name, false) else "#$id"
    }

    val b = batch
    val autoItems = b?.items?.filter { it.kind == "AUTO" }.orEmpty()
    val suggestItems = b?.items?.filter { it.kind == "SUGGEST" }.orEmpty()

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberPersistentScrollState("OnlineCategoryResultScreen.1", ready = !loading))
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = TextMain)
            }
            Text("自动分类结果", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
        }

        if (loading && b == null) {
            LoadingState("正在读取最近一次分类结果…")
        } else if (b == null) {
            EmptyState("还没有自动联网分类记录")
        } else {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("最近一次分类结果", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.weight(1f))
                        val time = remember(b.timestamp) {
                            runCatching { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(b.timestamp)) }.getOrDefault("")
                        }
                        if (time.isNotEmpty()) Text(time, fontSize = 11.sp, color = TextFaint)
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        SummaryCell("共处理", "${b.total}", TextMain)
                        SummaryCell("自动归类", "${b.autoClassified}", Primary)
                        SummaryCell("待确认建议", "${b.suggested}", TextSub)
                        SummaryCell("未识别", "${b.failed}", TextSub)
                    }
                    if (b.canceled) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "本次任务中途停止，已保留停止前完成的分类与建议。",
                            fontSize = 11.sp, color = TextSub, lineHeight = 16.sp,
                        )
                    }
                    if (b.failed > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "未识别的 ${b.failed} 个应用仍保留在未分类，可稍后重新一键分类。",
                            fontSize = 11.sp, color = TextFaint, lineHeight = 16.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            if (autoItems.isEmpty() && suggestItems.isEmpty()) {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("本次没有可展示的归类项", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextMain)
                        Spacer(Modifier.height(4.dp))
                        Text("未识别的应用仍保留在未分类。", fontSize = 12.sp, color = TextFaint)
                    }
                }
            } else {
                if (autoItems.isNotEmpty()) {
                    SectionTitle("自动归类", autoItems.size)
                    Spacer(Modifier.height(6.dp))
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
                        Column {
                            autoItems.forEachIndexed { idx, item ->
                                BatchItemRow(
                                    item = item,
                                    categoryName = categoryName(item.categoryId),
                                    onChange = { pickerPkg = item.pkg },
                                    onConfirm = {
                                        scope.launch {
                                            runCatching { repo.confirmOnlineBatchSuggestion(item.pkg) }
                                            tick++
                                        }
                                    },
                                    onIgnore = {
                                        scope.launch {
                                            runCatching { repo.ignoreOnlineBatchSuggestion(item.pkg) }
                                            tick++
                                        }
                                    },
                                )
                                if (idx != autoItems.lastIndex) InsetDivider()
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }
                if (suggestItems.isNotEmpty()) {
                    val pending = suggestItems.count { it.status == "PENDING" }
                    SectionTitle("待确认建议", pending)
                    Spacer(Modifier.height(6.dp))
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Card)) {
                        Column {
                            suggestItems.forEachIndexed { idx, item ->
                                BatchItemRow(
                                    item = item,
                                    categoryName = categoryName(item.categoryId),
                                    onChange = { pickerPkg = item.pkg },
                                    onConfirm = {
                                        scope.launch {
                                            runCatching { repo.confirmOnlineBatchSuggestion(item.pkg) }
                                            tick++
                                        }
                                    },
                                    onIgnore = {
                                        scope.launch {
                                            runCatching { repo.ignoreOnlineBatchSuggestion(item.pkg) }
                                            tick++
                                        }
                                    },
                                )
                                if (idx != suggestItems.lastIndex) InsetDivider()
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    val editPkg = pickerPkg
    if (editPkg != null) {
        val currentId = b?.items?.firstOrNull { it.pkg == editPkg }?.categoryId
        val options = remember(cats) {
            val unclassified = cats.firstOrNull { it.id == CategoryIds.UNCLASSIFIED }
            val rest = cats.filter { it.id != CategoryIds.UNCLASSIFIED }
                .sortedWith(compareBy<AppCategory> { it.sortOrder }.thenBy { it.id })
            listOfNotNull(unclassified) + rest
        }
        AlertDialog(
            onDismissRequest = { pickerPkg = null },
            title = { Text("修改分类", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain) },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(options, key = { it.id }) { cat ->
                        val selected = currentId == cat.id
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                scope.launch {
                                    runCatching { repo.modifyOnlineBatchItem(editPkg, cat.id) }
                                    pickerPkg = null
                                    tick++
                                }
                            }.padding(vertical = 11.dp, horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                AppCategoryCatalog.displayName(cat.id, cat.name, false),
                                fontSize = 15.sp,
                                color = if (selected) Primary else TextMain,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) Text("当前", fontSize = 12.sp, color = Primary)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { pickerPkg = null }) { Text("取消", color = TextSub) }
            },
        )
    }
}

@Composable
private fun SummaryCell(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = color)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = TextFaint)
    }
}

@Composable
private fun SectionTitle(title: String, count: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        Spacer(Modifier.width(6.dp))
        Text(
            "$count",
            fontSize = 11.sp,
            color = TextSub,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(ControlField).padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun BatchItemRow(
    item: OnlineBatchItem,
    categoryName: String,
    onChange: () -> Unit,
    onConfirm: () -> Unit,
    onIgnore: () -> Unit,
) {
    val isPending = item.kind == "SUGGEST" && item.status == "PENDING"
    val badge = when (item.status) {
        "MODIFIED" -> "已修改"
        "CONFIRMED" -> "已确认"
        "IGNORED" -> "已忽略"
        else -> ""
    }
    val targetName = if (item.status == "IGNORED") "未分类" else categoryName
    val relation = if (isPending) "未分类 → 建议：$targetName" else "未分类 → $targetName"
    val sourceText = "来源：${item.source.ifBlank { "联网识别" }}"

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(item.pkg, item.label, 42.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.label,
                        fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextMain,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (badge.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            badge,
                            fontSize = 10.sp,
                            color = if (item.status == "MODIFIED") Primary else TextSub,
                            modifier = Modifier.clip(RoundedCornerShape(5.dp))
                                .background(ControlField)
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(relation, fontSize = 12.sp, color = if (isPending) Primary else TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(sourceText, fontSize = 11.sp, color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!isPending) {
                Spacer(Modifier.width(4.dp))
                CompactBatchAction("修改", Primary, onChange)
            }
        }
        if (isPending) {
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactBatchAction("确认", Primary, onConfirm)
                Spacer(Modifier.width(2.dp))
                CompactBatchAction("修改", Primary, onChange)
                Spacer(Modifier.width(2.dp))
                CompactBatchAction("忽略", TextSub, onIgnore)
            }
        }
    }
}

@Composable
private fun CompactBatchAction(text: String, color: Color, onClick: () -> Unit) {
    Text(
        text,
        fontSize = 12.sp,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}