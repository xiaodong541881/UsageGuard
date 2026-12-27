package com.usageguard.ui.screens

import android.widget.Toast
import com.usageguard.ui.common.rememberPersistentScrollState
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
import androidx.compose.runtime.produceState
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
import com.usageguard.monitor.opRuntimePermission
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
import kotlinx.coroutines.delay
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
    var mgmtTick by remember { mutableStateOf(0L) }
    var showTrial by remember { mutableStateOf(false) }
    var trialBusy by remember { mutableStateOf(false) }
    // 只临时禁用当前已允许的权限，避免试用到期后把从未授权的权限一并放开
    val trialContext = LocalContext.current
    val probeMonitor = monitor
    val trialOps by produceState<List<String>>(emptyList(), pkg, probeMonitor, mgmtTick) {
        val uid = runCatching { trialContext.packageManager.getPackageUid(pkg, 0) }.getOrNull()
        if (probeMonitor == null || uid == null) return@produceState
        val requested = requestedManagedOps(trialContext, pkg)
        val modes = probeMonitor.appOpsQuery(pkg, uid, requested) ?: return@produceState
        value = requested.filter { modes[it]?.let { m -> m !in DENIED_MODES && m != "default" } == true }
    }
    val scope = rememberCoroutineScope()
    // 只在进入页面/试用状态变化时读一次到期时间，之后本地每秒倒计时，不再周期查询系统权限
    var trialLeftSec by remember(pkg, probeMonitor) { mutableStateOf(-1L) }
    LaunchedEffect(pkg, probeMonitor, mgmtTick) {
        val end = probeMonitor?.activeTrials()?.get(pkg)
        if (end == null) {
            trialLeftSec = -1L
            return@LaunchedEffect
        }
        while (true) {
            val left = ((end - System.currentTimeMillis()) / 1000).coerceAtLeast(0L)
            trialLeftSec = left
            if (left <= 0L) {
                // 试用到期：执行一次恢复并刷新本页状态，不依赖整页定时轮询
                delay(800)
                runCatching { probeMonitor?.trialRestoreIfExpired() }
                mgmtTick++
                break
            }
            delay(1_000)
        }
    }
    // 只管理该应用实际声明申请的权限对应 AppOps：部分 ROM 会给未申请的运行时权限
    // 写入 UID 级 ignore（默认拒绝），若不按声明过滤会误报为“部分禁用/已禁用”。
    val relevantOps = remember(pkg) { requestedManagedOps(trialContext, pkg) }
    val bundle by androidx.compose.runtime.produceState<com.usageguard.data.repo.AppDetail?>(null, pkg, refreshKey) {
        value = repo.detail(pkg, com.usageguard.util.Range.TODAY)
    }
    // 没有今日记录的应用 detail 为 null，标题需要回退到应用档案里的真实应用名。
    val profile by androidx.compose.runtime.produceState<com.usageguard.data.repo.AppProfileRow?>(null, pkg) {
        value = repo.appProfile(pkg)
    }
    val label = com.usageguard.ui.common.AppLabel.readable(bundle?.label ?: profile?.label ?: pkg, pkg)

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
        Column(Modifier.fillMaxSize().verticalScroll(rememberPersistentScrollState("PermManageScreen.PermManageScreen.1")).padding(horizontal = 16.dp)) {
            Text("权限管理", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Spacer(Modifier.height(6.dp))
            Text("按行为类别一键禁用或允许敏感权限；试用 15 分钟到期自动恢复。", fontSize = 12.sp, color = TextFaint)
            Spacer(Modifier.height(12.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    PermissionManageCard(
                        pkg = pkg,
                        uid = remember(pkg, mgmtTick) {
                            runCatching { trialContext.packageManager.getPackageUid(pkg, 0) }.getOrNull()
                        },
                        monitor = monitor,
                        refreshKey = mgmtTick,
                        onChanged = { mgmtTick++ },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = { showTrial = true },
                enabled = monitor != null && !trialBusy && trialOps.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    when {
                        trialBusy -> "正在临时禁用…"
                        monitor == null -> "试用 15 分钟（临时禁用敏感权限）"
                        trialLeftSec >= 0 -> "试用进行中 · 到期自动恢复"
                        trialOps.isEmpty() -> "暂无可临时禁用的已允许权限"
                        else -> "试用 15 分钟（临时禁用 ${trialOps.size} 项已允许权限）"
                    },
                    fontSize = 13.sp,
                )
            }
            if (trialLeftSec >= 0) {
                Spacer(Modifier.height(10.dp))
                Card(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("权限试用中", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Primary)
                            Text(
                                if (trialLeftSec > 0) {
                                    val m = trialLeftSec / 60
                                    val s = trialLeftSec % 60
                                    "剩余 %d:%02d 后自动恢复为允许".format(m, s)
                                } else "试用已到期，正在自动恢复为允许…",
                                fontSize = 12.sp, color = TextSub
                            )
                        }
                        if (trialLeftSec > 0) {
                            TextButton(onClick = {
                                val m = monitor ?: return@TextButton
                                scope.launch {
                                    m.trialRestore(pkg)
                                    mgmtTick++
                                    Toast.makeText(trialContext, "已立即恢复临时禁用的权限", Toast.LENGTH_SHORT).show()
                                }
                            }) { Text("立即恢复", color = Primary) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (showTrial) {
        AlertDialog(
            onDismissRequest = { showTrial = false },
            title = { Text("临时禁用敏感权限？") },
            text = { Text("将临时禁用该应用当前已允许的 ${trialOps.size} 项敏感权限，到期后自动恢复为允许；原本未授权的权限不会变动。") },
            confirmButton = {
                TextButton(onClick = {
                    showTrial = false
                    val m = monitor ?: return@TextButton
                    if (trialOps.isEmpty()) return@TextButton
                    trialBusy = true
                    scope.launch {
                        val ok = m.trialDeny(pkg, trialOps, 15)
                        trialBusy = false
                        mgmtTick++
                        Toast.makeText(
                            trialContext,
                            if (ok) "已临时禁用 ${trialOps.size} 项权限 15 分钟，到期自动恢复" else "部分权限受系统限制，其余已临时禁用 15 分钟",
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

/** AppOps 短名对应的声明权限（运行时权限 + 特殊 AppOps 权限）；无对应权限返回 null。 */
private fun opBackingPermission(op: String): String? = opRuntimePermission(op) ?: when (op) {
    "GET_USAGE_STATS" -> "android.permission.PACKAGE_USAGE_STATS"
    else -> null
}

/** 该应用实际声明申请的受管 AppOps（按 categoryOpsShort 顺序，去重）。 */
private fun requestedManagedOps(context: android.content.Context, pkg: String): List<String> {
    val requested = runCatching {
        context.packageManager.getPackageInfo(pkg, android.content.pm.PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.toSet()
    }.getOrNull() ?: emptySet()
    if (requested.isEmpty()) return emptyList()
    return categoryOpsShort.values.flatten().distinct().filter { op ->
        val perm = opBackingPermission(op)
        perm != null && perm in requested
    }
}

/** 按行为类别的权限状态卡（原详情页组件迁入）：查询 → 类别状态 → 展开明细 → 禁用/恢复。 */
@Composable
fun PermissionManageCard(pkg: String, uid: Int?, monitor: MonitorManager?, refreshKey: Long = 0, onChanged: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val relevantOps = remember(pkg) { requestedManagedOps(context, pkg) }
    val relevantCategories = remember(relevantOps) {
        categoryOpsShort.mapValues { (_, ops) -> ops.filter { it in relevantOps } }
            .filterValues { it.isNotEmpty() }
    }
    var states by remember(pkg, monitor, uid) { mutableStateOf<Map<String, String>?>(null) }
    var loading by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        states = if (monitor == null || uid == null) null
        else monitor.appOpsQuery(pkg, uid, relevantOps)
    }

    suspend fun apply(cat: String, deny: Boolean) {
        val m = monitor ?: return
        val ops = relevantCategories[cat] ?: return
        var failed = false
        for (op in ops) {
            val cur = states?.get(op) ?: continue
            val denied = cur in DENIED_MODES
            if (deny == denied) continue
            if (!m.appOpsSet(pkg, uid!!, op, deny)) failed = true
        }
        load()
        onChanged()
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
        onChanged()
    }

    LaunchedEffect(pkg, monitor, uid, refreshKey) { load() }

    when {
        monitor == null || uid == null -> EmptyState(text = "请先开启监控后管理权限")
        relevantOps.isEmpty() -> EmptyState(text = "该应用未申请可管理的敏感权限")
        states == null -> LoadingState(text = "正在查询权限状态…")
        else -> Column {
            relevantCategories.forEach { (cat, ops) ->
                val deniedCount = ops.count { (states!![it] ?: "default") in DENIED_MODES }
                val statusText = when {
                    deniedCount == 0 -> "已允许"
                    deniedCount == ops.size -> "未允许"
                    else -> "部分允许"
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
                            Text(if (deniedCount == 0) "禁用" else "允许", fontSize = 13.sp)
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
                                if (opDenied) "未允许" else "已允许",
                                fontSize = 12.sp,
                                color = if (opDenied) TextSub else TextFaint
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
                                Text(if (opDenied) "允许" else "禁用", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
