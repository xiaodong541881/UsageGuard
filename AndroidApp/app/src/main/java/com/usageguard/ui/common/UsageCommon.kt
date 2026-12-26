package com.usageguard.ui.common

import androidx.compose.material3.Text

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import com.usageguard.monitor.MonitorManager
import com.usageguard.ui.theme.Card
import com.usageguard.ui.theme.ChargeColor
import com.usageguard.ui.theme.Line
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.tnum
import com.usageguard.util.Range
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

// ---------- 使用统计公共 ----------

/** 屏幕使用 / 后台使用 口径切换。 */
enum class UsageMode(val label: String) {
    SCREEN("屏幕使用"),
    BACKGROUND("后台使用"),
}

/** 全局共享的屏幕/后台口径状态（总览、查看更多、分类详情、应用统计详情保持一致）。 */
class UsageModeViewModel : ViewModel() {
    var mode by mutableStateOf(UsageMode.SCREEN)
}

fun rangeLabel(range: Range): String = when (range) {
    Range.TODAY -> "今日"
    Range.WEEK -> "本周"
    Range.MONTH -> "本月"
    Range.ALL -> "总共"
}

/** 周/月按天柱状图标签：周显示 MM-dd，月显示 dd。 */
fun dayBarLabel(date: String, range: Range): String =
    if (range == Range.MONTH) date.substring(8) else date.substring(5)

/** 较昨日/上周/上月增减文案。delta>0 返回"较昨日 +1小时12分"这类文案。 */
fun fmtDelta(prefix: String, deltaMs: Long): String = when {
    deltaMs > 0 -> "$prefix +${fmtDuration(deltaMs)}"
    deltaMs < 0 -> "$prefix -${fmtDuration(-deltaMs)}"
    else -> "$prefix 持平"
}

/** 次数增减文案。 */
fun fmtDeltaCount(prefix: String, delta: Long): String = when {
    delta > 0 -> "$prefix +$delta 次"
    delta < 0 -> "$prefix -${-delta} 次"
    else -> "$prefix 持平"
}

/** 纵轴最大值动态取整（1/2/2.5/5 × 10^k，且不小于 max；2.5 档让 229 取 250 而非 500）。 */
fun niceTickMax(max: Int): Int {
    if (max <= 0) return 1
    val exp = 10.0.pow(floor(log10(max.toDouble()))).toInt()
    val base = max.toDouble() / exp
    val nice = when {
        base <= 1.0 -> 1.0
        base <= 2.0 -> 2.0
        base <= 2.5 -> 2.5
        base <= 5.0 -> 5.0
        else -> 10.0
    }
    return (nice * exp).roundToInt()
}

/** 次数口径纵轴取整（Long 口径，用于字节数等可能超过 Int 的值；1/2/2.5/5 × 10^k）。 */
fun niceTickMaxLong(max: Long): Long {
    if (max <= 0L) return 1L
    var exp = 1L
    while (exp <= max / 10L) exp *= 10L
    val base = max.toDouble() / exp
    val nice = when {
        base <= 1.0 -> 1.0
        base <= 2.0 -> 2.0
        base <= 2.5 -> 2.5
        base <= 5.0 -> 5.0
        else -> 10.0
    }
    return (nice * exp).toLong().coerceAtLeast(1L)
}

/** 次数口径纵轴取整（1/2/5 × 10^k，不带 2.5 档）：240 → 500、1675 → 2000、88 → 100，均为整数刻度。 */
fun niceCountMax(max: Int): Int {
    if (max <= 0) return 1
    val exp = 10.0.pow(floor(log10(max.toDouble()))).toInt()
    val base = max.toDouble() / exp
    val nice = when {
        base <= 1.0 -> 1.0
        base <= 2.0 -> 2.0
        base <= 5.0 -> 5.0
        else -> 10.0
    }
    return (nice * exp).roundToInt()
}

/** 顶部返回栏：返回箭头 + 标题 + 可选副标题。 */
@Composable
fun UsageHeader(onBack: () -> Unit, title: String, subtitle: String? = null) {
    Row(
        Modifier.fillMaxWidth().height(48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextMain)
        }
        Column(Modifier.weight(1f)) {
            Text(
                title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(subtitle, fontSize = 11.sp, color = TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** 屏幕使用 / 后台使用 分段切换（统一分段控件，保留 testTag）。 */
@Composable
fun UsageModeSwitcher(mode: UsageMode, onChange: (UsageMode) -> Unit) {
    AppSegmentedControl(
        labels = UsageMode.entries.map { it.label },
        selectedIndex = UsageMode.entries.indexOf(mode),
        onSelect = { onChange(UsageMode.entries[it]) },
        optionTag = { "usage_mode_${UsageMode.entries[it].name.lowercase()}" },
    )
}

/**
 * 按小时分布柱状图（24 根）。
 * - 纵轴按最大值动态取整（niceTickMax）显示刻度；
 * - 点击柱子弹出提示气泡（时间段+口径、数值两行），点其他柱子切换，点气泡/空白/同柱取消；
 * - 气泡显示在柱区上方预留区域（不遮柱），宽度自适应内容、受限图表宽度，可换行完整显示不截断；
 * - 横轴覆盖 00:00、06:00、12:00、18:00、23:00。
 *
 * @param values 24 个整数值（屏幕=分钟，后台=次数）
 * @param valueLabel 气泡第一行时间段后缀，如"屏幕使用时长"/"后台调用次数"
 * @param valueOf 气泡第二行数值格式化（含单位），如 { m -> fmtDuration(m * 60_000L) }
 * @param selectedHour 当前选中小时（null=无）
 * @param onSelect 点击回调（null=取消）
 * @param maxCap 纵轴最大值上限（屏幕口径传 60，后台次数传 null 按整数取整）
 */
@Composable
fun UsageBars(
    values: IntArray,
    valueLabel: String,
    valueOf: (Int) -> String,
    selectedHour: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    chargingHours: Set<Int>? = null,
    maxCap: Int? = null,
    axisValueOf: (Double) -> String = { v ->
        if (v % 1.0 == 0.0) v.toLong().toString() else String.format(java.util.Locale.US, "%.1f", v)
    },
    labelWidth: Dp = 34.dp,
) {
    if (values.all { it == 0 }) {
        Text("暂无按小时数据", fontSize = 13.sp, color = TextFaint)
        return
    }
    val tickMax = if (maxCap != null) niceTickMax(values.maxOrNull() ?: 1).coerceAtMost(maxCap)
    else niceTickMax(values.maxOrNull() ?: 1)
    UsageBarsImpl(
        values = LongArray(values.size) { values[it].toLong() },
        tickMax = tickMax.toLong(),
        valueLabel = valueLabel,
        valueOf = { v -> valueOf(v.toInt()) },
        axisValueOf = axisValueOf,
        selectedHour = selectedHour,
        onSelect = onSelect,
        modifier = modifier,
        chargingHours = chargingHours,
        labelWidth = labelWidth,
    )
}

/** Long 口径（流量字节等大数值），沿用同一柱状图样式与交互。 */
@Composable
fun UsageBars(
    values: LongArray,
    valueLabel: String,
    valueOf: (Long) -> String,
    selectedHour: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    axisValueOf: (Double) -> String = { v ->
        if (v % 1.0 == 0.0) v.toLong().toString() else String.format(java.util.Locale.US, "%.1f", v)
    },
    labelWidth: Dp = 34.dp,
) {
    if (values.all { it == 0L }) {
        Text("暂无按小时数据", fontSize = 13.sp, color = TextFaint)
        return
    }
    UsageBarsImpl(
        values = values,
        tickMax = niceTickMaxLong(values.maxOrNull() ?: 1L),
        valueLabel = valueLabel,
        valueOf = valueOf,
        axisValueOf = axisValueOf,
        selectedHour = selectedHour,
        onSelect = onSelect,
        modifier = modifier,
        chargingHours = null,
        labelWidth = labelWidth,
    )
}

@Composable
private fun UsageBarsImpl(
    values: LongArray,
    tickMax: Long,
    valueLabel: String,
    valueOf: (Long) -> String,
    axisValueOf: (Double) -> String,
    selectedHour: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier,
    chargingHours: Set<Int>?,
    labelWidth: Dp,
) {
    val barAreaHeight = 96.dp
    val bubbleZone = 52.dp
    val totalHeight = bubbleZone + barAreaHeight + 18.dp
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(totalHeight)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onSelect(null) }
    ) {
        val w = maxWidth
        val chartWidth = w - labelWidth
        val slot = chartWidth / 24f
        val barsRowWidth = chartWidth - 2.dp * 23f // spacedBy(2.dp) 合计 46dp
        // 气泡区：柱区上方预留，不遮柱；整卡宽度内水平居中，点击空白取消
        Box(
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .height(bubbleZone)
        ) {
            if (selectedHour != null && selectedHour in 0..23) {
                val maxBubble = (w - 8.dp).coerceAtLeast(0.dp)
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .wrapContentWidth()
                        .widthIn(max = maxBubble)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Card)
                        .clickable { onSelect(null) }
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                        .testTag("usage_bubble")
                ) {
                    Column(
                        Modifier.wrapContentWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            String.format("%02d:00-%02d:00", selectedHour, (selectedHour + 1) % 24) + valueLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSub,
                            maxLines = 2,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            valueOf(values[selectedHour]),
                            style = tnum(MaterialTheme.typography.labelLarge),
                            fontWeight = FontWeight.Bold,
                            color = TextMain,
                            maxLines = 1,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
        // 纵轴刻度（0 / 中值 / 最大值）
        Column(
            Modifier
                .align(Alignment.TopStart)
                .offset(x = 0.dp, y = bubbleZone)
                .width(labelWidth)
                .height(barAreaHeight)
        ) {
            Text(axisValueOf(tickMax.toDouble()), style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text(axisValueOf(tickMax / 2.0), style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text(axisValueOf(0.0), style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1)
        }
        // 柱状区（网格线在柱后；零值显示最小可见底色条）
        Box(
            Modifier
                .align(Alignment.TopStart)
                .offset(x = labelWidth, y = bubbleZone)
                .width(barsRowWidth)
                .height(barAreaHeight)
        ) {
            ChartGrid(Modifier.matchParentSize())
            Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                values.forEachIndexed { i, v ->
                    val frac = v.toFloat() / tickMax
                    // 整列全高可点（保留视觉柱宽），并保留 testTag 语义点击
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable { onSelect(if (selectedHour == i) null else i) }
                            .testTag("usage_bar_$i"),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(8.dp + 84.dp * frac)
                                .clip(RoundedCornerShape(4.dp))
                                .background(
                                    when {
                                        chargingHours?.contains(i) == true -> ChargeColor
                                        v > 0L -> Primary
                                        else -> Line
                                    }
                                )
                        )
                    }
                }
            }
            // 24 列单列很窄：柱区任意位置点击按横坐标落到最近小时，扩大实际命中范围
            val selectLatest by rememberUpdatedState(onSelect)
            Box(
                Modifier
                    .matchParentSize()
                    .pointerInput(values.size, tickMax, selectedHour) {
                        detectTapGestures { off ->
                            val slotPx = size.width / 24f
                            val idx = if (slotPx <= 0f) 0 else (off.x / slotPx).toInt().coerceIn(0, 23)
                            selectLatest(if (selectedHour == idx) null else idx)
                        }
                    }
                    // 按住横向拖动连续切换小时（仅拦截横向手势，不影响页面纵向滚动）
                    .pointerInput(values.size) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            val slotPx = size.width / 24f
                            if (slotPx > 0f) {
                                val idx = (change.position.x / slotPx).toInt().coerceIn(0, 23)
                                selectLatest(idx)
                            }
                        }
                    }
            )
        }
        // 横轴刻度
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .offset(x = labelWidth, y = 0.dp)
                .width(barsRowWidth)
        ) {
            listOf(0, 6, 12, 18, 23).forEach { h ->
                Text(
                    if (h == 23) "23:00" else String.format("%02d:00", h),
                    style = MaterialTheme.typography.labelSmall, color = TextFaint,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/** 归一化进度条：当前值 / 列表最大值；非零保证最小可见长度（3%），零不填充。 */
@Composable
fun UsageProgressBar(
    value: Long,
    maxValue: Long,
    modifier: Modifier = Modifier,
) {
    val frac = if (maxValue > 0) value.toFloat() / maxValue else 0f
    Box(modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Line)) {
        if (frac > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(frac.coerceIn(0.03f, 1f))
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Primary)
            ) {
            }
        }
    }
}

/** 分类图标：emoji 圆角底块（功能分类统一风格，不依赖应用图标）。 */
@Composable
fun CategoryIcon(
    emoji: String,
    size: Dp = 44.dp,
    bg: Color = Primary.copy(alpha = 0.10f),
) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size / 5)).background(bg),
        contentAlignment = Alignment.Center
    ) {
        Text(emoji, fontSize = (size.value * 0.42f).sp)
    }
}

/** 读取当前是否高级采集模式；未接入 MonitorManager（测试/预览）时按高级模式处理，保持原界面行为。 */
@Composable
fun rememberAdvancedMode(monitor: MonitorManager?): Boolean {
    val flow = monitor?.state ?: remember {
        kotlinx.coroutines.flow.MutableStateFlow(MonitorManager.UiState())
    }
    val state by flow.collectAsState()
    return if (monitor == null) true else state.advanced
}
