package com.usageguard.ui.common

import androidx.compose.material3.Text

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.usageguard.domain.EventGroupRow
import com.usageguard.domain.fmtEventTime
import com.usageguard.ui.theme.Card
import com.usageguard.ui.theme.EventAbnormalBg
import com.usageguard.ui.theme.EventAbnormalFg
import com.usageguard.ui.theme.EventBgStrip
import com.usageguard.ui.theme.EventNetBg
import com.usageguard.ui.theme.EventNetFg
import com.usageguard.ui.theme.EventNormalBg
import com.usageguard.ui.theme.EventNormalFg
import com.usageguard.ui.theme.EventPermBg
import com.usageguard.ui.theme.EventPermFg
import com.usageguard.ui.theme.TextFaint
import com.usageguard.ui.theme.TextMain
import com.usageguard.ui.theme.TextSub
import java.time.Instant
import java.time.ZoneId

/**
 * 2C：统一事件卡片（记录页卡片流与首页「最近活动」共用一套，避免两套样式）。
 * 复测修正：固定两列紧凑布局——左 应用图标（最左元素，第 2 批第 2 项已删除左侧彩色细竖线）；中 自适应文本区（weight(1f)）；
 * 右 固定时间列（固定最小宽度、不收缩、不换行、只放时间，右边缘对齐）。
 * 第二行 = 事件名称（过长省略）+ 末尾「×N」（合并事件只显示一次）；
 * 右侧固定列 = 可选紧凑「后台」胶囊 + 单个时间（合并事件取首次发生时间），时间右边缘对齐。
 * 卡片高度固定一致，不因有无后台标签或文字长短变化；删除右侧类型小标签。
 * 第 2 批第 2 项：左右内边距统一 14dp。
 */
@Composable
fun EventCard(
    g: EventGroupRow,
    now: Instant,
    zone: ZoneId,
    onClick: (() -> Unit)?,
) {
    val title = g.label.ifBlank { g.pkg }
    // 网络行：detail 可能已含 "TCP · " 前缀（Real）或只有地址（Mock），统一归一
    // 副标题只保留事件描述（如 "TCP · 1.2.3.4:443"），时间由右侧固定时间列展示
    val netDetail = if (g.detail.startsWith("${g.op?.uppercase()} · ")) g.detail
    else "${g.op?.uppercase()} · ${g.detail}"
    // 合并次数 ×N 由独立文本节点渲染（第二行），不混入 subtitle 字符串
    val subtitle = when (g.type) {
        "network" -> netDetail
        else -> g.detail
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = Card),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(g.pkg, title, 28.dp)
            Spacer(Modifier.width(10.dp))
            // 中间：自适应文本区（占满剩余宽度），两行均单行省略
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                // 第二行：事件名称（过长只省略名称，不换行不撑高卡片）+ 合并次数 ×N 独立文本节点
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        subtitle,
                        fontSize = 10.sp,
                        color = TextSub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (g.count > 1) {
                        Spacer(Modifier.width(4.dp))
                        Text("×${g.count}", fontSize = 10.sp, color = TextSub)
                    }
                }
            }
            // 右侧固定列：可选「后台」紧凑标签 → 单个时间（固定最小列宽、右边缘对齐）
            if (!g.foreground) {
                BgEventBadge(
                    fontSize = 9.sp,
                    horizontalPadding = 4.dp,
                    corner = 7.dp,
                    height = 15.dp,
                )
                Spacer(Modifier.width(6.dp))
            }
            // 单个时间：合并事件取首次发生时间；不再显示区间与 ×N（×N 仅在第二行事件描述末尾出现一次）
            Text(
                fmtEventTime(g.firstTs, now, zone),
                fontSize = 10.sp,
                color = TextFaint,
                maxLines = 1,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 78.dp),
            )
        }
    }
}

/** 统一紧凑「后台」胶囊标签：去掉字体上下留白，底块紧贴文字；记录页与首页按各自字号传入比例尺寸。 */
@Composable
fun BgEventBadge(
    fontSize: TextUnit,
    horizontalPadding: Dp,
    corner: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .height(height)
            .clip(RoundedCornerShape(corner))
            .background(EventBgStrip.copy(alpha = 0.10f))
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "后台",
            fontSize = fontSize,
            lineHeight = fontSize,
            color = EventBgStrip,
            maxLines = 1,
            style = LocalTextStyle.current.copy(
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
    }
}

/** 事件类型小标签（权限/异常/网络/事件），颜色收进主题语义色（结构保持原样）。 */
@Composable
fun EventTypeBadge(type: String) {
    val (bg, fg, label) = when (type) {
        "permission" -> Triple(EventPermBg, EventPermFg, "权限")
        "abnormal" -> Triple(EventAbnormalBg, EventAbnormalFg, "异常")
        "network" -> Triple(EventNetBg, EventNetFg, "网络")
        else -> Triple(EventNormalBg, EventNormalFg, "事件")
    }
    Text(
        label, fontSize = 11.sp, color = fg,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}
