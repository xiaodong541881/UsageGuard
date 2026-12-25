package com.usageguard.ui.common

import androidx.compose.foundation.background
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import com.usageguard.domain.TrendPoint
import com.usageguard.ui.theme.Card
import com.usageguard.ui.theme.Field
import com.usageguard.ui.theme.Line
import com.usageguard.ui.theme.Primary
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import com.usageguard.ui.theme.tnum
import com.usageguard.util.Range
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// ---------- 格式化 ----------

fun fmtDuration(ms: Long): String {
    val min = ms / 60_000
    if (min < 1) return "${ms / 1000}秒"
    val h = min / 60
    val m = min % 60
    return if (h > 0) "${h}小时${m}分" else "${m}分钟"
}

/** 纵轴时间刻度文案（按分钟）：整小时 → "5小时"，含分钟 → "2小时30分"，不足 1 小时 → "45分钟"。 */
fun fmtAxisMin(min: Long): String {
    if (min < 60) return "${min}分钟"
    val h = min / 60
    val m = min % 60
    return if (m == 0L) "${h}小时" else "${h}小时${m}分"
}

fun fmtDateTime(ts: Long, now: Long = System.currentTimeMillis()): String {
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(ts).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day = date.toLocalDate()
    val time = date.format(DateTimeFormatter.ofPattern("HH:mm"))
    return when (day) {
        today -> "今天 $time"
        today.minusDays(1) -> "昨天 $time"
        else -> day.format(DateTimeFormatter.ofPattern("MM-dd"))
    }
}

fun dayGroupLabel(ts: Long, now: Long = System.currentTimeMillis()): String {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (day) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> day.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
    }
}

// ---------- 图表公共件（第 2 步：全局图表格式统一，各图表共用一套刻度/网格/气泡） ----------

/** 纵轴刻度列（0 / 中值 / 最大值，labelSmall 右对齐）。 */
@Composable
fun ChartYAxis(tickMax: Int, midTick: String, barAreaHeight: Dp, width: Dp = 34.dp) {
    Column(
        Modifier
            .width(width)
            .height(barAreaHeight),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.End
    ) {
        Text("$tickMax", style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1)
        Text(midTick, style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1)
        Text("0", style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1)
    }
}

/** 水平网格/辅助线：按区域高度 1/4、1/2、3/4 画 3 条细线（置于图表背景层）。 */
@Composable
fun ChartGrid(modifier: Modifier = Modifier) {
    val lineColor = Line
    Canvas(modifier) {
        val h = size.height
        val w = size.width
        for (i in 1..3) {
            drawLine(lineColor, Offset(0f, h * i / 4f), Offset(w, h * i / 4f), strokeWidth = 1f)
        }
    }
}

/** 图表气泡区：选中槽位弹出两行提示气泡（不遮柱、宽度随内容自适应，整张卡片宽度内水平居中、点气泡取消）。
 *  @param chartWidth 卡片可用总宽度（含纵轴区，保证气泡视觉居中）；@param bubble 渲染气泡内容（第一行浅色辅助文字、第二行深色粗体数值）。 */
@Composable
fun ChartBubbleZone(
    modifier: Modifier,
    chartWidth: Dp,
    bubbleZone: Dp,
    selected: Int?,
    slotWidth: Dp,
    testTag: String,
    onDismiss: () -> Unit,
    bubble: @Composable (Int) -> Unit,
) {
    Box(
        modifier
            .width(chartWidth)
            .height(bubbleZone)
    ) {
        if (selected != null) {
            val maxBubble = (chartWidth - 8.dp).coerceAtLeast(0.dp)
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .wrapContentWidth()
                    .widthIn(max = maxBubble)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Card)
                    .clickable { onDismiss() }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .testTag(testTag)
            ) {
                bubble(selected)
            }
        }
    }
}

/** 气泡两行内容：第一行时间段+指标名（TextSub，可换行居中），第二行数值（TextMain 粗体）。 */
@Composable
fun ChartBubbleContent(firstLine: String, secondLine: String) {
    Column(Modifier.wrapContentWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            firstLine,
            style = MaterialTheme.typography.labelSmall,
            color = TextSub,
            maxLines = 2,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            secondLine,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = TextMain,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

// ---------- 时间线曲线（首页权限访问 / 应用详情趋势 / 风险分趋势共用） ----------

/** 把数值画成平滑曲线（Catmull-Rom 贝塞尔 + 渐变面积 + 数据点），全零时显示占位文案。
 *  第 2 步统一：纵轴刻度列 + 水平网格线；横轴左右留白一致，首尾标签不贴边、不裁切。
 *  labels 非空时横轴渲染其 5 个均匀采样标签（如周/月按天、近 12 周），否则渲染 0-23 时。 */
@Composable
fun TimelineCurve(
    values: IntArray,
    labels: List<String>? = null,
    emptyText: String = "该时间范围暂无权限访问",
    valueLabel: String = "数值",
    valueFormatter: (Int) -> String = { "$it" },
) {
    if (values.all { it == 0 }) {
        Text(emptyText, fontSize = 13.sp, color = TextFaint)
        return
    }
    val maxVal = values.maxOrNull() ?: 1
    val positives = values.filter { it > 0 }.sorted()
    val secondMax = positives.dropLast(1).lastOrNull() ?: 0
    // 单个/少数极大值会把其余点多压成贴底直线时，用平方根刻度压缩纵轴，仍按真实数值提示
    val compressed = maxVal >= 10 && (secondMax == 0 || maxVal > secondMax * 3)
    val tickMax = if (compressed) maxVal else niceTickMax(maxVal)
    val topLabel = "$tickMax"
    val midTick = if (compressed) "${tickMax / 4}" else if (tickMax % 2 == 0) "${tickMax / 2}" else String.format("%.1f", tickMax / 2.0)
    val yAxisWidth = 34.dp
    val chartHeight = 96.dp
    val bubbleZone = 50.dp
    val primaryColor = Primary
    var selected by remember(values.toList()) { mutableStateOf<Int?>(null) }
    fun labelOf(i: Int): String = if (labels == null) "${i}时" else labels.getOrElse(i) { "" }
    fun fracOf(v: Int): Float {
        if (v <= 0) return 0f
        val raw = (v.toFloat() / tickMax).coerceIn(0f, 1f)
        return if (compressed) kotlin.math.sqrt(raw) else raw
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val totalWidth = maxWidth
        Column(Modifier.fillMaxWidth()) {
            // 气泡放在曲线上方统一区域，避免遮挡曲线；点击气泡本身可取消选中
            ChartBubbleZone(
                modifier = Modifier.fillMaxWidth(),
                chartWidth = totalWidth,
                bubbleZone = bubbleZone,
                selected = selected,
                slotWidth = totalWidth / values.size.coerceAtLeast(1),
                testTag = "timeline_bubble",
                onDismiss = { selected = null },
            ) { i ->
                ChartBubbleContent(
                    firstLine = "${labelOf(i)} $valueLabel",
                    secondLine = valueFormatter(values.getOrElse(i) { 0 }),
                )
            }
            Row(Modifier.fillMaxWidth().height(chartHeight)) {
                Column(
                    Modifier.width(yAxisWidth).height(chartHeight),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(topLabel, style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1)
                    Text(midTick, style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1)
                    Text("0", style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1)
                }
                Spacer(Modifier.width(6.dp))
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    ChartGrid(Modifier.matchParentSize())
                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(values.size, compressed) {
                                detectHorizontalDragGestures(
                                    onDragStart = { off ->
                                        val w = size.width.toFloat()
                                        val padX = 8.dp.toPx()
                                        val plotW = w - padX * 2f
                                        if (plotW > 0f && values.isNotEmpty()) {
                                            val f = ((off.x - padX) / plotW).coerceIn(0f, 1f)
                                            selected = if (values.size <= 1) 0 else (f * (values.size - 1)).toInt().coerceIn(values.indices)
                                        }
                                    },
                                    onHorizontalDrag = { change, _ ->
                                        change.consume()
                                        val w = size.width.toFloat()
                                        val padX = 8.dp.toPx()
                                        val plotW = w - padX * 2f
                                        if (plotW > 0f && values.isNotEmpty()) {
                                            val f = ((change.position.x - padX) / plotW).coerceIn(0f, 1f)
                                            selected = if (values.size <= 1) 0 else kotlin.math.round(f * (values.size - 1)).toInt().coerceIn(values.indices)
                                        }
                                    },
                                )
                            }
                            .pointerInput(values.size, compressed) {
                                detectTapGestures { off ->
                                    val w = size.width.toFloat()
                                    val padX = 8.dp.toPx()
                                    val plotW = w - padX * 2f
                                    if (plotW > 0f && values.isNotEmpty()) {
                                        val f = ((off.x - padX) / plotW).coerceIn(0f, 1f)
                                        selected = if (values.size <= 1) 0 else kotlin.math.round(f * (values.size - 1)).toInt().coerceIn(values.indices)
                                    }
                                }
                            }
                    ) {
                        val w = size.width
                        val h = size.height
                        val padX = 8.dp.toPx()
                        val plotW = w - padX * 2f
                        val n = values.size
                        val stepX = if (n <= 1) 0f else plotW / (n - 1)
                        fun px(i: Int): Float = padX + i * stepX
                        fun yOf(v: Int): Float = h - fracOf(v) * (h - 4.dp.toPx())
                        fun pt(i: Int): Offset = Offset(px(i), yOf(values[i]))
                        val linePath = Path()
                        val areaPath = Path()
                        linePath.moveTo(px(0), yOf(values[0]))
                        areaPath.moveTo(px(0), yOf(values[0]))
                        for (i in 0 until n - 1) {
                            val p0 = if (i - 1 >= 0) pt(i - 1) else pt(0)
                            val p1 = pt(i)
                            val p2 = pt(i + 1)
                            val p3 = if (i + 2 < n) pt(i + 2) else p2
                            val cp1 = Offset(p1.x + (p2.x - p0.x) / 6f, (p1.y + (p2.y - p0.y) / 6f).coerceIn(0f, h))
                            val cp2 = Offset(p2.x - (p3.x - p1.x) / 6f, (p2.y - (p3.y - p1.y) / 6f).coerceIn(0f, h))
                            linePath.cubicTo(cp1.x, cp1.y, cp2.x, cp2.y, p2.x, p2.y)
                            areaPath.cubicTo(cp1.x, cp1.y, cp2.x, cp2.y, p2.x, p2.y)
                        }
                        areaPath.lineTo(w, h)
                        areaPath.lineTo(padX, h)
                        areaPath.close()
                        drawPath(
                            areaPath,
                            Brush.verticalGradient(listOf(primaryColor.copy(alpha = 0.28f), primaryColor.copy(alpha = 0.02f)))
                        )
                        drawPath(
                            linePath,
                            primaryColor,
                            style = Stroke(width = 2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                        values.forEachIndexed { i, v ->
                            if (v > 0) {
                                drawCircle(primaryColor, radius = 3.dp.toPx(), center = pt(i))
                            }
                        }
                        // 选中点：竖线 + 描边圆点，横向拖动时实时跟随
                        val sel = selected
                        if (sel != null && sel in values.indices) {
                            val p = pt(sel)
                            drawLine(
                                primaryColor.copy(alpha = 0.35f),
                                Offset(p.x, 0f),
                                Offset(p.x, h),
                                strokeWidth = 1.5.dp.toPx(),
                            )
                            drawCircle(Color.White, radius = 5.dp.toPx(), center = p)
                            drawCircle(primaryColor, radius = 4.dp.toPx(), center = p)
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            // 横轴标签：与曲线区同宽同左留白，首尾标签对齐首尾数据点（不再贴最右）
            Row(Modifier.fillMaxWidth().padding(start = yAxisWidth + 6.dp)) {
                if (labels == null) {
                    listOf(0, 6, 12, 18, 23).forEach { h ->
                        Text("$h 时", fontSize = 10.sp, color = TextFaint, modifier = Modifier.weight(1f))
                    }
                } else {
                    val idx = listOf(0, labels.size / 4, labels.size / 2, labels.size * 3 / 4, labels.size - 1)
                        .distinct()
                        .filter { it in labels.indices }
                    idx.forEach { i ->
                        Text(labels[i], fontSize = 10.sp, color = TextFaint, modifier = Modifier.weight(1f))
                    }
                }
            }
            if (compressed) {
                Spacer(Modifier.height(2.dp))
                Text(
                    "为便于比较，纵轴刻度已压缩显示，气泡内为真实数值。",
                    fontSize = 10.sp, color = TextFaint,
                    modifier = Modifier.padding(start = yAxisWidth + 6.dp),
                )
            }
        }
    }
}

// ---------- 范围切换 / 分段控件（第 3 轮统一：容器高 44dp、圆角 24、选项圆角 20、文字 14sp、选中 Primary 白字、颜色动画） ----------

@Composable
fun AppSegmentedControl(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    optionTag: (Int) -> String? = { null },
    containerColor: Color = Card,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(containerColor, RoundedCornerShape(24.dp))
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        labels.forEachIndexed { i, label ->
            val selected = i == selectedIndex
            val bg by animateColorAsState(if (selected) Primary else Color.Transparent, tween(140), label = "seg_bg")
            val fg by animateColorAsState(if (selected) Color.White else TextSub, tween(140), label = "seg_fg")
            // 点击区域整体 ≥44dp（视觉胶囊内缩 4dp）；大字体下随文字增高，不固定裁切
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .clickable { onSelect(i) }
                    .then(optionTag(i)?.let { tag -> Modifier.testTag(tag) } ?: Modifier),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .matchParentSize()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(bg)
                )
                Text(
                    label,
                    color = fg,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** 范围切换（保留原签名，内部走统一分段控件）。 */
@Composable
fun RangeSwitcher(
    range: Range,
    onChange: (Range) -> Unit,
    options: List<Range> = Range.entries,
) {
    AppSegmentedControl(
        labels = options.map { it.label },
        selectedIndex = options.indexOf(range),
        onSelect = { onChange(options[it]) }
    )
}

/** 通用筛选 chip：视觉高约 34dp、圆角 18、13sp；外层热区 ≥44dp。 */
@Composable
fun AppFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) Primary else Field, tween(140), label = "chip_bg")
    val fg by animateColorAsState(if (selected) Color.White else TextSub, tween(140), label = "chip_fg")
    Box(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .clickable { onClick() }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ---------- 加载 / 空 / 错误 状态（第 3 轮统一） ----------

@Composable
fun LoadingState(text: String = "加载中…", modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
            color = Primary
        )
        Spacer(Modifier.height(8.dp))
        Text(text, fontSize = 13.sp, color = TextFaint)
    }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 14.sp, color = TextFaint, textAlign = TextAlign.Center)
    }
}

@Composable
fun ErrorState(text: String, onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text, fontSize = 14.sp, color = TextSub, textAlign = TextAlign.Center)
        if (onRetry != null) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onRetry) { Text("重试", fontSize = 13.sp, color = Primary) }
        }
    }
}

// ---------- 卡片 ----------

@Composable
fun ListRow(
    pkg: String, label: String, secondLine: String? = null,
    trailing: @Composable () -> Unit = {},
    onClick: (() -> Unit)? = null,
    iconSize: Dp = 44.dp,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Card, RoundedCornerShape(16.dp))
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIcon(pkg, label, iconSize)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (secondLine != null) {
                Spacer(Modifier.height(2.dp))
                Text(secondLine, fontSize = 12.sp, color = TextSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing()
    }
}

@Composable
fun AppIcon(pkg: String, label: String, size: Dp = 48.dp) {
    val ctx = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceIn(32, 192)
    var icon by remember(pkg, px) { mutableStateOf(AppIconCache.peek(pkg, px)) }
    var failed by remember(pkg, px) { mutableStateOf(false) }
    LaunchedEffect(pkg, px) {
        if (icon == null) {
            val loaded = AppIconCache.load(ctx, pkg, px)
            icon = loaded
            failed = loaded == null
        }
    }
    val bmp = icon
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = label,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(size / 5))
        )
    } else {
        // 加载中保持中性占位；取不到图标时统一显示灰底安卓机器人占位，不再使用彩色首字
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(size / 5))
                .background(if (failed) Field else Line.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center
        ) {
            if (failed) {
                val tint = TextSub
                val bg = Field
                Canvas(Modifier.fillMaxSize().padding(size * 0.18f)) {
                    val w = this.size.width
                    val h = this.size.height
                    val stroke = w * 0.075f
                    drawLine(tint, Offset(w * 0.34f, h * 0.42f), Offset(w * 0.25f, h * 0.22f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.66f, h * 0.42f), Offset(w * 0.75f, h * 0.22f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawCircle(tint, w * 0.06f, Offset(w * 0.25f, h * 0.2f))
                    drawCircle(tint, w * 0.06f, Offset(w * 0.75f, h * 0.2f))
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(w * 0.16f, h * 0.38f),
                        size = Size(w * 0.68f, h * 0.56f),
                        cornerRadius = CornerRadius(w * 0.24f, w * 0.24f)
                    )
                    drawCircle(bg, w * 0.075f, Offset(w * 0.37f, h * 0.62f))
                    drawCircle(bg, w * 0.075f, Offset(w * 0.63f, h * 0.62f))
                }
            }
        }
    }
}

@Composable
fun SectionTitle(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
        )
        if (action != null) {
            Box(
                modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    action, fontSize = 14.sp, color = Primary,
                    modifier = Modifier.clickable { onAction?.invoke() }
                )
            }
        }
    }
}

// ---------- 设置页分组导航组件 ----------

/** 圆角图标容器（设置分组行左侧图标）。 */
@Composable
fun IconTile(
    content: @Composable () -> Unit,
    size: Dp = 40.dp,
    bg: Color = Primary.copy(alpha = 0.10f),
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(bg),
        contentAlignment = Alignment.Center
    ) { content() }
}

/** 行尾右箭头。 */
@Composable
fun Chevron() {
    Icon(
        Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = TextFaint,
        modifier = Modifier.size(22.dp)
    )
}

/** 分组内行间分隔线（左侧留出图标区）。 */
@Composable
fun InsetDivider() {
    Box(Modifier.fillMaxWidth().padding(start = 72.dp).height(1.dp).background(Line))
}

/** 分组底部脚注说明。 */
@Composable
fun GroupFooter(text: String) {
    Text(
        text,
        fontSize = 12.sp,
        color = TextFaint,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

/** 设置分组行：图标 + 标题 + 副标题 + 尾部内容 + 箭头（热区 ≥44dp）。 */
@Composable
fun SettingsSectionRow(
    label: String,
    secondLine: String? = null,
    trailing: @Composable () -> Unit = {},
    onClick: (() -> Unit)? = null,
    iconContent: (@Composable () -> Unit)? = null,
    showChevron: Boolean = true,
    enabled: Boolean = true,
) {
    val rowAlpha = if (enabled) 1f else 0.45f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp)
            .clickable(enabled = enabled && onClick != null) { onClick?.invoke() }
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .alpha(rowAlpha),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (iconContent != null) {
            IconTile(content = iconContent)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                color = if (enabled) TextMain else TextSub,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (secondLine != null) {
                Spacer(Modifier.height(2.dp))
                Text(secondLine, fontSize = 12.sp, color = TextSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        trailing()
        if (showChevron) Chevron()
    }
}

/** 带开关的设置行（点击整行也切换开关）。 */
@Composable
fun SwitchRow(
    label: String,
    secondLine: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    iconContent: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    SettingsSectionRow(
        label = label,
        secondLine = secondLine,
        onClick = { onCheckedChange(!checked) },
        iconContent = iconContent,
        showChevron = false,
        enabled = enabled,
        trailing = {
            Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
        }
    )
}

/** 按天柱状图（周 7 根带日期标签；月 30 根紧凑）。
 *  第 2 步统一：纵轴刻度列 + 水平网格线 + 圆角柱 + 点击柱子弹两行气泡（点其他柱切换、点空白/再点取消）；
 *  周/月（7~31 点）保留「平均」虚线，说明文字统一放在图表上方独立图例行（右对齐）；
 *  时长口径刻度按时长取整（默认 1 分钟基准，经 niceTickMax 得到整齐时间刻度如 300 分钟→5小时）；
 *  次数口径传 tickBaseMs = null，按整数次数取整。
 *  @param tickBaseMs 非空=时长口径刻度基准（毫秒，默认 60_000 分钟）；null=次数口径整数取整 */
@Composable
fun TrendBars(
    points: List<TrendPoint>,
    valueLabel: String = "屏幕使用时长",
    valueOf: (Long) -> String = { fmtDuration(it) },
    showAverage: Boolean = points.size in 7..31,
    tickBaseMs: Long? = 60_000L,
    axisValueOf: (Long) -> String = { v -> fmtAxisMin(v / 60_000) },
) {
    if (points.isEmpty()) {
        Text("该时间范围暂无数据", fontSize = 14.sp, color = TextFaint)
        return
    }
    val rawMax = points.maxOf { it.ms }.coerceAtLeast(1L)
    val tickMax = if (tickBaseMs != null) {
        // 时长口径：以小时为单位取整齐刻度（1/2/2.5/5 ×10^k），7 小时 → 10 小时；
        // 不再直接显示原始分钟数（如 166/333），刻度为整点小时或 30 分钟档。
        niceTickMax((rawMax / 3_600_000L).coerceAtLeast(1).toInt()).toLong() * 3_600_000L
    } else {
        // 次数口径：整数取整（1/2/5 ×10^k），不套 60 分钟上限。
        niceCountMax(rawMax.coerceAtMost(2_000_000_000L).toInt()).toLong()
    }.coerceAtLeast(1L)
    val midTick = tickMax / 2
    val showLabels = points.size <= 8
    var selected by remember { mutableStateOf<Int?>(null) }
    val avg = if (showAverage) points.map { it.ms }.average() else null
    val legendZone = if (avg != null) 18.dp else 0.dp
    val barAreaHeight = 96.dp
    val bubbleZone = 52.dp
    val yAxisWidth = 34.dp
    val labelsZone = 20.dp
    val barW = if (points.size <= 8) 16.dp else 6.dp
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(legendZone + bubbleZone + barAreaHeight + labelsZone)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { selected = null }
    ) {
        val chartWidth = maxWidth - yAxisWidth
        val slot = chartWidth / points.size
        // 平均图例：统一放在图表上方独立一行，右对齐，不在绘图区内浮动
        if (avg != null) {
            Row(
                Modifier
                    .align(Alignment.TopEnd)
                    .height(legendZone),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val avgColor = Primary
                Canvas(Modifier.width(16.dp).height(8.dp)) {
                    val y = size.height / 2f
                    drawLine(
                        avgColor.copy(alpha = 0.7f),
                        Offset(0f, y),
                        Offset(size.width, y),
                        strokeWidth = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    "平均 ${valueOf(avg.toLong())}",
                    color = TextSub,
                    style = tnum(TextStyle(fontSize = 10.sp)),
                    maxLines = 1,
                )
            }
        }
        // 气泡区（柱区上方预留，不遮柱）：整卡宽度内水平居中
        ChartBubbleZone(
            modifier = Modifier.align(Alignment.TopStart).fillMaxWidth().offset(y = legendZone),
            chartWidth = maxWidth,
            bubbleZone = bubbleZone,
            selected = selected,
            slotWidth = slot,
            testTag = "trend_bubble",
            onDismiss = { selected = null },
        ) { i ->
            val p = points[i]
            ChartBubbleContent("${p.label} $valueLabel", valueOf(p.ms))
        }
        // 纵轴刻度
        Column(
            Modifier
                .align(Alignment.TopStart)
                .offset(x = 0.dp, y = legendZone + bubbleZone)
                .width(yAxisWidth)
                .height(barAreaHeight),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.End
        ) {
            Text(axisValueOf(tickMax), style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1)
            Text(axisValueOf(midTick), style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1)
            Text("0", style = tnum(MaterialTheme.typography.labelSmall), color = TextFaint, maxLines = 1)
        }
        // 柱状区：网格线在柱后，柱为圆角定宽（周 16dp / 月 6dp），零值显示最小可见底色条
        Box(
            Modifier
                .align(Alignment.TopStart)
                .offset(x = yAxisWidth, y = legendZone + bubbleZone)
                .width(chartWidth)
                .height(barAreaHeight)
        ) {
            ChartGrid(Modifier.matchParentSize())
            Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                points.forEachIndexed { i, p ->
                    val frac = p.ms.toFloat() / tickMax
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier
                                .width(barW)
                                .height(8.dp + 84.dp * frac)
                                .clip(RoundedCornerShape(if (p.ms > 0L) 4.dp else 2.dp))
                                .background(if (p.ms > 0L) Primary else Line)
                                .clickable { selected = if (selected == i) null else i }
                                .testTag("trend_bar_$i")
                        )
                    }
                }
            }
            // 平均线（周/月按天保留）：图内只画虚线，说明文字统一放上方图例
            if (avg != null) {
                val avgFrac = (avg.toFloat() / tickMax).coerceIn(0f, 1f)
                val avgY = barAreaHeight * (1f - avgFrac)
                val avgColor = Primary
                Canvas(Modifier.matchParentSize()) {
                    val y = avgY.toPx().coerceIn(0f, size.height)
                    val dash = 6.dp.toPx()
                    var x = 0f
                    while (x < size.width) {
                        drawLine(
                            avgColor.copy(alpha = 0.7f),
                            Offset(x, y),
                            Offset((x + dash).coerceAtMost(size.width), y),
                            strokeWidth = 1.5f
                        )
                        x += dash * 2f
                    }
                }
            }
            // 按住横向拖动连续选中柱子（仅横向手势，不抢页面纵向滚动）
            Box(
                Modifier
                    .matchParentSize()
                    .pointerInput(points.size) {
                        fun pick(x: Float): Int {
                            val w = size.width
                            if (w <= 0) return 0
                            return ((x / w) * points.size).toInt().coerceIn(0, points.lastIndex)
                        }
                        detectHorizontalDragGestures(
                            onDragStart = { off -> selected = pick(off.x) },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                selected = pick(change.position.x)
                            },
                        )
                    }
                    .pointerInput(points.size) {
                        detectTapGestures { off ->
                            val w = size.width
                            if (w > 0) {
                                val idx = ((off.x / w) * points.size).toInt().coerceIn(0, points.lastIndex)
                                selected = if (selected == idx) null else idx
                            }
                        }
                    }
            )
        }
        // 横轴标签（周 7 根带日期；月 30 根抽样 5 个，不重叠）
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .offset(x = yAxisWidth, y = 0.dp)
                .width(chartWidth)
        ) {
            val labelIdx = if (showLabels) points.indices.toList() else
                listOf(0, points.size / 4, points.size / 2, points.size * 3 / 4, points.size - 1)
                    .distinct()
                    .filter { it in points.indices }
            labelIdx.forEach { i ->
                Text(
                    points[i].label, fontSize = 11.sp, color = TextFaint,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f), textAlign = TextAlign.Center
                )
            }
        }
    }
}
