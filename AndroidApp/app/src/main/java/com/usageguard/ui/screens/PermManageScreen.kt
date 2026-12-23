package com.usageguard.ui.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.domain.RiskLevel
import com.usageguard.monitor.ALL_OPS_SHORT
import com.usageguard.monitor.MonitorManager
import com.usageguard.monitor.categoryOpsShort
import com.usageguard.monitor.opShortLabel
import com.usageguard.ui.common.AppIcon
import com.usageguard.ui.common.EmptyState
import com.usageguard.ui.common.LoadingState
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.riskColor
import com.usageguard.ui.theme.tnum
import kotlinx.coroutines.launch

/** 权限管理独立页：一键禁用 / 恢复敏感权限（按行为类别） + 试用 15 分钟。 */
@Composable
fun PermManageScreen(
    pkg: String,
    repo: com.usageguard.data.repo.UsageRepository,
    onBack: () -> Unit,
    monitor: MonitorManager? = null,
    refreshKey: Long = 0,
) {
    var mgmtTick by remember { mutableStateOf(0) }
    var showTrial by remember { mutableStateOf(false) }
    var trialBusy by remember { mutableStateOf(false) }
    val trialContext = LocalContext.current
    val scope = rememberCoroutineScope()
    val bundle by androidx.compose.runtime.produceState<com.usageguard.data.repo.AppDetail?>(null, pkg, refreshKey) {
        value = repo.detail(pkg, com.usageguard.util.Range.TODAY)
    }
    val label = bundle?.label ?: pkg

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
            }
            AppIcon(pkg = pkg, label = label, size = 40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(pkg, fontSize = 12.sp, color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(4.dp))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Text("权限管理", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Spacer(Modifier.height(6.dp))
            Text("按行为类别一键禁用或恢复敏感权限；试用 15 分钟到期自动恢复。", fontSize = 12.sp, color = TextFaint)
            Spacer(Modifier.height(12.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    PermissionManageCard(
                        pkg = pkg,
                        uid = remember(pkg, mgmtTick) {
                            runCatching { trialContext.packageManager.getPackageUid(pkg, 0) }.getOrNull()
                        },
                        monitor = monitor,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = { showTrial = true },
                enabled = monitor != null && !trialBusy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (trialBusy) "正在临时禁用…" else "试用 15 分钟（临时禁用敏感权限）", fontSize = 13.sp)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (showTrial) {
        AlertDialog(
            onDismissRequest = { showTrial = false },
            title = { Text("临时禁用敏感权限？") },
            text = { Text("将临时禁用该应用的全部敏感权限，到期后自动恢复为允许。") },
            confirmButton = {
                TextButton(onClick = {
                    showTrial = false
                    val m = monitor ?: return@TextButton
                    trialBusy = true
                    scope.launch {
                        val ok = m.trialDeny(pkg, ALL_OPS_SHORT, 15)
                        trialBusy = false
                        Toast.makeText(
                            trialContext,
                            if (ok) "已临时禁用 15 分钟，到期自动恢复" else "部分权限受系统限制，其余已临时禁用 15 分钟",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }) { Text("禁用 15 分钟", color = Primary) }
            },
            dismissButton = {
                TextButton(onClick = { showTrial = false }) { Text("取消", fontSize = 14.sp) }
            }
        )
    }
}

private val DENIED_MODES = setOf("ignore", "deny", "errored")

/** 按行为类别的权限状态卡（原详情页组件迁入）：查询 → 类别状态 → 展开明细 → 禁用/恢复。 */
@Composable
fun PermissionManageCard(pkg: String, uid: Int?, monitor: MonitorManager?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var states by remember(pkg, monitor, uid) { mutableStateOf<Map<String, String>?>(null) }
    var loading by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        states = if (monitor == null || uid == null) null
        else monitor.appOpsQuery(pkg, uid, ALL_OPS_SHORT)
    }

    suspend fun apply(cat: String, deny: Boolean) {
        val m = monitor ?: return
        val ops = categoryOpsShort.getValue(cat)
        var failed = false
        for (op in ops) {
            val cur = states?.get(op) ?: continue
            val denied = cur in DENIED_MODES
            if (deny == denied) continue
            if (!m.appOpsSet(pkg, uid!!, op, deny)) failed = true
        }
        load()
        if (failed) {
            Toast.makeText(context, "部分权限受系统限制，无法修改", Toast.LENGTH_SHORT).show()
        }
    }

    suspend fun applySingle(op: String, deny: Boolean) {
        val m = monitor ?: return
        val cur = states?.get(op) ?: return
        val denied = cur in DENIED_MODES
        if (deny == denied) return
        if (!m.appOpsSet(pkg, uid!!, op, deny)) {
            Toast.makeText(context, "该权限受系统限制，无法修改", Toast.LENGTH_SHORT).show()
        }
        load()
    }

    LaunchedEffect(pkg, monitor, uid) { load() }

    when {
        monitor == null || uid == null -> EmptyState(text = "请先开启监控后管理权限")
        states == null -> LoadingState(text = "正在查询权限状态…")
        else -> Column {
            categoryOpsShort.forEach { (cat, ops) ->
                val deniedCount = ops.count { (states!![it] ?: "default") in DENIED_MODES }
                val statusText = when {
                    deniedCount == 0 -> "已允许"
                    deniedCount == ops.size -> "已禁用"
                    else -> "部分禁用"
                }
                val statusColor = when {
                    deniedCount == 0 -> TextSub
                    deniedCount == ops.size -> riskColor(RiskLevel.DANGEROUS)
                    else -> Primary
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { expanded = if (expanded == cat) null else cat }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(cat, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                        Text(
                            "${ops.size} 项权限 · $statusText",
                            style = tnum(TextStyle(fontSize = 12.sp)), color = statusColor, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (loading == cat) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        TextButton(
                            onClick = {
                                loading = cat
                                scope.launch {
                                    apply(cat, deny = deniedCount == 0)
                                    loading = null
                                }
                            }
                        ) {
                            Text(if (deniedCount == 0) "禁用" else "恢复", fontSize = 13.sp)
                        }
                    }
                }
                if (expanded == cat) {
                    ops.forEach { op ->
                        val opDenied = (states!![op] ?: "default") in DENIED_MODES
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(opShortLabel(op), fontSize = 13.sp, color = TextSub, modifier = Modifier.weight(1f))
                            Text(
                                if (opDenied) "已禁用" else "允许",
                                fontSize = 12.sp,
                                color = if (opDenied) riskColor(RiskLevel.DANGEROUS) else TextFaint
                            )
                            TextButton(
                                onClick = {
                                    loading = cat
                                    scope.launch {
                                        applySingle(op, deny = !opDenied)
                                        loading = null
                                    }
                                }
                            ) {
                                Text(if (opDenied) "恢复" else "禁用", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
