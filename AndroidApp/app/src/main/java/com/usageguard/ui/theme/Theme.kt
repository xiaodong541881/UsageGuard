package com.usageguard.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import com.usageguard.domain.RiskLevel
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

val Primary: Color
    @Composable get() = MaterialTheme.colorScheme.primary
val PrimaryDark: Color
    @Composable get() = Color(0xFF1E4FD6)
val Bg: Color
    @Composable get() = MaterialTheme.colorScheme.background
val Card: Color
    @Composable get() = MaterialTheme.colorScheme.surface
val TextMain: Color
    @Composable get() = MaterialTheme.colorScheme.onBackground
val TextSub: Color
    @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
val TextFaint: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF98A2B3) else Color(0xFF7B8492)
/** 输入框占位文字（比 TextFaint 更弱一级）。 */
val TextPlaceholder: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF8C95A3) else Color(0xFF758092)
val Line: Color
    @Composable get() = MaterialTheme.colorScheme.outline
val Field: Color
    @Composable get() = MaterialTheme.colorScheme.surfaceVariant
/** v2.5.1 控件对比度：关闭态开关轨道/描边与输入框填充/边框，浅色明显区分白卡片，深色保持同级对比。 */
val ControlOffTrack: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF3A4150) else Color(0xFFCBD3DF)
val ControlStroke: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF667085) else Color(0xFFAEB9C8)
val ControlField: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF2A303B) else Color(0xFFE6ECF5)
val Shadow: Color
    @Composable get() = Color(0xFFE3E7EE)
/** 首页状态条语义色（浅色保持原有视觉值，深色用低饱和同色系）。 */
val HomeStatusRunningBg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF1E3B2C) else Color(0xFFE3F5EC)
val HomeStatusRunningText: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF7BD0A4) else Color(0xFF1B7F4D)
val HomeStatusRunningDot: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF4CBF87) else Color(0xFF22A06B)
val HomeStatusStoppedBg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF262A33) else Color(0xFFF1F2F4)
val HomeStatusStoppedDot: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF6F7785) else Color(0xFF9AA2AF)
/** 前台/后台标签语义色。 */
val FgBadgeBg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF1E3B2C) else Color(0xFFE3F5EC)
val FgBadgeFg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF4CBF87) else Color(0xFF22A06B)
val BgBadgeBg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF3B2E1E) else Color(0xFFFDEEDB)
val BgBadgeFg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFFFFA726) else Color(0xFFF08C00)
/** 事件类型标签语义色（权限/异常/网络/普通；浅色保持原有视觉值，深色低饱和同色系）。 */
val EventPermBg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF1F2B4A) else Color(0xFFE3ECFF)
val EventPermFg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF8FB0FF) else Color(0xFF2962FF)
val EventAbnormalBg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF4C2226) else Color(0xFFFDE7E9)
val EventAbnormalFg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFFFF8A8F) else Color(0xFFE5484D)
val EventNetBg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF1E3B2C) else Color(0xFFE3F5EC)
val EventNetFg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF4CBF87) else Color(0xFF22A06B)
val EventNormalBg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF262A33) else Color(0xFFF1F2F4)
val EventNormalFg: Color
    @Composable get() = if (isDarkScheme()) Color(0xFF98A2B3) else Color(0xFF5F6773)
/** 设置页“有新版本”小红点与更新失败提示颜色。 */
val UpdateRed: Color
    @Composable get() = if (isDarkScheme()) Color(0xFFFF8A8F) else Color(0xFFE5484D)
/** 风险等级配色（与 PRD 分档一致）。 */
fun riskColor(level: RiskLevel): Color = when (level) {
    RiskLevel.NORMAL -> Color(0xFF22A06B)
    RiskLevel.ATTENTION -> Color(0xFFD9A406)
    RiskLevel.CAUTION -> Color(0xFFF08C00)
    RiskLevel.HIGH -> Color(0xFFE5484D)
    RiskLevel.DANGEROUS -> Color(0xFF8E4EC6)
}
@Composable
private fun isDarkScheme(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f
/** 事件细色条配色（2C：由主题提供并随深色模式校准，UI 一律从主题读取，禁止硬编码色值）。 */
val EventBgStrip: Color
    @Composable get() = if (isDarkScheme()) Color(0xFFFFA726) else Color(0xFFF08C00)
val EventNetStrip: Color
    @Composable get() = if (isDarkScheme()) Color(0xFFBE8CE8) else Color(0xFF8E4EC6)
val EventAbnormalStrip: Color
    @Composable get() = if (isDarkScheme()) Color(0xFFF2C94C) else Color(0xFFD9A406)
val EventFgStrip: Color
    @Composable get() = MaterialTheme.colorScheme.primary
/** 充电时段柱状颜色（琥珀；充电段不计入耗电的视觉标记，第三批新增）。 */
val ChargeColor: Color
    @Composable get() = if (isDarkScheme()) Color(0xFFFFA726) else Color(0xFFD9A406)
private val LightColors = lightColorScheme(
    primary = Color(0xFF2962FF),
    onPrimary = Color.White,
    background = Color(0xFFF2F4F8),
    onBackground = Color(0xFF1A1D24),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1A1D24),
    surfaceVariant = Color(0xFFE9EEF5),
    onSurfaceVariant = Color(0xFF5F6773),
    outline = Color(0xFFEEF1F6),
    // M3 容器层级：此版本 Card 默认容器色为 surfaceContainerHighest，
    // 显式设为白色系，避免卡片呈现淡紫/灰蓝底（v1.5.1 修复）
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF2F4F8),
    surfaceContainerHigh = Color(0xFFF2F4F8),
    surfaceContainerHighest = Color(0xFFFFFFFF),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FB0FF),
    onPrimary = Color(0xFF00227E),
    background = Color(0xFF12141A),
    onBackground = Color(0xFFE3E6EC),
    surface = Color(0xFF1C1F27),
    onSurface = Color(0xFFE3E6EC),
    surfaceVariant = Color(0xFF262A33),
    onSurfaceVariant = Color(0xFFA6ADBB),
    outline = Color(0xFF2E333D),
    surfaceContainerLowest = Color(0xFF12141A),
    surfaceContainerLow = Color(0xFF1C1F27),
    surfaceContainer = Color(0xFF1C1F27),
    surfaceContainerHigh = Color(0xFF262A33),
    surfaceContainerHighest = Color(0xFF1C1F27),
)
/** 全局文字层级（第 2 步：整体适当调小、层级协调；各页不再逐处写死字号）。
 *  在 M3 默认层级基础上整体下调约 1sp，重点收敛大字（headlineMedium 28→24、titleLarge 22→20），
 *  保证「电量 100%·充电中（交流）」等长文案在 480dp 宽设备上不溢出。 */
private val UsageGuardTypography = Typography(
    headlineMedium = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp),
    headlineSmall = TextStyle(fontSize = 23.sp, fontWeight = FontWeight.SemiBold, lineHeight = 28.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 26.sp),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, lineHeight = 22.sp),
    titleSmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp),
    labelMedium = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, lineHeight = 16.sp),
    labelSmall = TextStyle(fontSize = 10.sp, lineHeight = 14.sp),
)
/** 全局圆角档位：extraSmall 10 / small 16 / medium 20 / large 24 / extraLarge 28。
 *  EventCard/HomeRecentCard 等显式 14dp 的冻结结构不受影响。 */
val UsageGuardShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)
/** 等宽数字特性（tnum）：用于动态数值，避免数字宽度跳动。 */
fun tnum(style: TextStyle): TextStyle = style.copy(fontFeatureSettings = "tnum")
@Composable
fun UsageGuardTheme(
    darkTheme: Boolean? = null,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        // null=跟随系统；false=强制浅色；true=强制深色
        colorScheme = if (darkTheme ?: isSystemInDarkTheme()) DarkColors else LightColors,
        typography = UsageGuardTypography,
        shapes = UsageGuardShapes,
        content = content
    )
}
