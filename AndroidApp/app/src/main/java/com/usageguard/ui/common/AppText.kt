package com.usageguard.ui.common

import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import java.util.Locale

/** 全局界面语言状态：仅由 App 根组合注入，避免测试直接渲染页面时受系统语言影响。 */
val LocalUiLanguage = compositionLocalOf { false }

/**
 * 全应用统一文本入口：中文下原样渲染；英文下经集中词典与动态模式翻译，避免每个页面遗漏。
 */
@Composable
fun Text(
    text: String,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current,
) {
    val shown = if (LocalUiLanguage.current) translateUiText(text) else text
    val merged = style.withOverrides(color, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing, textDecoration, textAlign, lineHeight)
    androidx.compose.material3.Text(
        text = shown, modifier = modifier, maxLines = maxLines,
        overflow = overflow, softWrap = softWrap, style = merged,
    )
}

@Composable
fun Text(
    text: AnnotatedString,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current,
) {
    val merged = style.withOverrides(color, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing, textDecoration, textAlign, lineHeight)
    androidx.compose.material3.Text(
        text = text, modifier = modifier, maxLines = maxLines,
        overflow = overflow, softWrap = softWrap, style = merged,
    )
}

private val exact: Map<String, String> = mapOf(
    // 导航 / 通用
    "首页" to "Home", "记录" to "Records", "应用" to "Apps", "电池" to "Battery", "设置" to "Settings",
    "返回" to "Back", "取消" to "Cancel", "确定" to "OK", "保存" to "Save", "删除" to "Delete",
    "确认" to "Confirm", "忽略" to "Ignore", "完成" to "Done", "关闭" to "Close", "重试" to "Retry",
    "开始" to "Start", "开始 ›" to "Start ›", "打开 ›" to "Open ›", "查看 ›" to "View ›",
    "加载中…" to "Loading…", "加载更多" to "Load more", "统计中…" to "Calculating…",
    "今天" to "Today", "本周" to "This week", "本月" to "This month", "总共" to "All time", "昨日" to "Yesterday",
    "今日" to "Today", "今日耗电" to "Today's battery use", "全部" to "All", "全部时间" to "All time",
    "全部应用" to "All apps", "未知" to "Not available", "不可得" to "Not available", "未授权" to "Not authorized",
    "系统未提供" to "Not provided by system", "不可用" to "Unavailable", "需开启高级采集" to "Requires Advanced collection",
    "已卸载" to "Uninstalled", "已停用" to "Disabled", "后台" to "Background", "前台" to "Foreground",
    "刷新" to "Refresh", "导出" to "Export", "导入" to "Import", "搜索" to "Search",
    // 记录页
    "时间线" to "Timeline", "流量" to "Traffic", "分类" to "Categories", "应用分类" to "App categories",
    "管理分类" to "Manage categories", "权限访问" to "Permission access", "网络连接" to "Network connections",
    "异常行为" to "Abnormal activity", "联网详情" to "Network details", "连接记录" to "Connection records",
    "总流量" to "Total traffic", "下载" to "Download", "上传" to "Upload", "连接次数" to "Connections",
    "本区间流量合计" to "Traffic in this period", "全部网络" to "All networks", "移动网络" to "Mobile",
    "今天 · 每小时流量趋势" to "Today · hourly traffic", "本周 · 每天流量趋势" to "This week · daily traffic",
    "本月 · 每天流量趋势" to "This month · daily traffic", "总共 · 每周流量趋势" to "All time · weekly traffic",
    "系统未返回带时间戳的流量桶，无法按小时/天拆分趋势。" to "The system returned no timestamped traffic buckets, so the trend cannot be split by hour/day.",
    "来自系统 NetworkStats（Wi-Fi / 移动网络 / 以太网按 UID 汇总）" to "From system NetworkStats (Wi-Fi / mobile / Ethernet by UID)",
    "当前系统不支持 NetworkStatsManager" to "This system does not support NetworkStatsManager",
    // 设置
    "高级采集" to "Advanced collection", "未开启" to "Off", "开启高级采集" to "Turn on Advanced collection",
    "高级采集设置" to "Advanced collection settings", "停止监控" to "Stop monitoring",
    "采集与白名单" to "Collection & allowlist", "监控白名单" to "Monitoring allowlist",
    "忽略这些应用的采集与提醒" to "Ignore these apps for collection and alerts",
    "采集开关" to "Collection switches", "权限访问 · 网络连接 · 异常检测" to "Permission access · Network · Abnormal detection",
    "提醒与自启" to "Alerts & auto-start", "提醒设置" to "Alert settings",
    "常驻通知 · 风险阈值 · 免打扰时段" to "Ongoing notification · Risk threshold · Quiet hours",
    "监控自启" to "Auto-start monitoring", "开机后自动开始监控" to "Start monitoring automatically after boot",
    "提醒与目标" to "Reminders & goals",
    "屏幕时间目标、夜间使用、休息提醒、久未使用与新装提示等（默认关闭）" to "Screen time goal, night use, break reminder, unused apps, new app tips (off by default)",
    "数据" to "Data", "上次同步" to "Last synced", "从未同步" to "Never synced",
    "数据管理" to "Data management", "导出记录、应用备份、数据保留与清空" to "Export records, app backup, retention and clear data",
    "隐私周报" to "Weekly privacy report", "系统历史" to "System history",
    "隐私仪表盘" to "Privacy dashboard", "应用敏感权限" to "Sensitive app permissions",
    "查看应用被授予的敏感权限，一键跳转系统设置" to "View granted sensitive permissions and jump to system settings",
    "隐私风险扫描" to "Privacy risk scan", "通知统计" to "Notification stats",
    "按应用统计通知数量与最频繁应用" to "Notification counts by app and most frequent apps",
    "界面" to "Interface", "显示" to "Display", "深色模式" to "Dark mode", "语言" to "Language",
    "跟随系统" to "Follow system", "简体中文" to "简体中文", "隐藏最近任务" to "Hide in recent tasks",
    "最近任务与截图不显示本应用内容" to "Hide app content in recent tasks and screenshots",
    "关于" to "About", "风险分怎么算" to "How risk score works", "查看完整加分规则" to "View full scoring rules",
    "关于本应用" to "About this app", "有新版本" to "Update available",
    // 分类 / 联网
    "总使用时长" to "Total usage time", "包含系统应用" to "Include system apps",
    "系统应用计入总时长与分类排行" to "System apps are included in totals and ranking",
    "系统应用已从总时长与排行中剔除" to "System apps are excluded from totals and ranking",
    "一键自动联网分类" to "Auto-classify online",
    "自动识别未分类应用，仅查询应用宝 / 酷安公开页面，不修改已有分类" to "Identify uncategorized apps via public Tencent MyApp / Coolapk pages; existing categories are never changed",
    "正在联网分类" to "Classifying online",
    "未分类" to "Uncategorized", "社交" to "Social", "视频" to "Video", "音乐音频" to "Music & Audio",
    "游戏" to "Games", "新闻资讯" to "News", "学习阅读" to "Learning & Reading", "工作办公" to "Work & Office",
    "金融理财" to "Finance", "购物" to "Shopping", "生活服务" to "Life Services", "出行地图" to "Travel & Maps",
    "健康运动" to "Health & Fitness", "摄影剪辑" to "Photo & Video Editing", "工具" to "Tools", "系统" to "System",
    "系统兜底" to "System fallback", "新建分类" to "New category", "分类详情" to "Category details",
    "分布图" to "Distribution",
    // 电池
    "电池用量" to "Battery usage", "今日应用耗电" to "Today's app battery use", "整机每日耗电（近 7 天）" to "Daily device battery use (last 7 days)",
    "耗电诊断" to "Battery diagnosis", "系统 / 模块耗电估算" to "System / module battery estimate",
    "系统组件 / WakeLock" to "System components / WakeLock", "Root 模块进程" to "Root module processes",
    "待机监测" to "Standby monitoring", "待机详情" to "Standby details", "后台时长" to "Background time",
    "消耗电量" to "Battery used", "查看后台运行详情 ›" to "View background details ›",
    "开始待机记录" to "Start standby recording", "结束待机记录" to "Stop standby recording",
    // 应用详情
    "系统管理" to "System management", "权限" to "Permissions", "通知" to "Notifications", "存储" to "Storage",
    "电池优化" to "Battery optimization", "安装信息" to "Install info",
    "打开系统应用权限页" to "Open system app permissions", "打开系统通知设置页" to "Open system notification settings",
    "打开系统应用信息页查看存储" to "Open system app info for storage", "打开系统电池优化列表" to "Open system battery optimization list",
    "打开系统应用信息页" to "Open system app info", "应用详情" to "App details",
    "查看应用管理、功能管理与权限信息" to "View app management, features and permissions",
    "使用限制" to "Usage limit", "设置使用限制（分钟）" to "Set usage limit (minutes)", "保存" to "Save",
    "存储详情" to "Storage details", "应用存储占用" to "App storage usage", "应用大小（APK）" to "App size (APK)",
    "应用数据" to "App data", "应用缓存" to "App cache", "合计" to "Total", "大小" to "Size", "名称" to "Name",
    "上次使用日期" to "Last used",
    // 提醒
    "每日屏幕时间目标" to "Daily screen time goal", "默认 2 小时" to "Default: 2 hours",
    "夜间使用提醒" to "Night use reminder", "默认 23:00–7:00" to "Default: 23:00–7:00",
    "久未使用应用" to "Unused apps", "默认 30 天" to "Default: 30 days",
    "连续使用休息提醒" to "Continuous use break reminder", "默认 45 分钟" to "Default: 45 minutes",
    "新装应用安全提示" to "New app security tip", "点击通知进入应用详情" to "Tap notification to open app details",
    "异常行为提醒" to "Abnormal activity alert", "阈值可修改" to "Editable threshold",
    "存储空间提醒" to "Storage alert", "流量使用提醒" to "Traffic alert", "电量提醒" to "Battery alert",
    "已开启" to "On", "已关闭" to "Off", "已关闭（默认）" to "Off (default)", "减少" to "Decrease", "增加" to "Increase",
    "所有提醒默认关闭，开启后可修改推荐值；现有应用使用限额保留不变。" to "All reminders are off by default. You can adjust recommended values after enabling them. Existing app usage limits are unchanged.",
    // 通知统计
    "尚未授权通知使用权" to "Notification access not granted",
    "授权后仅统计通知数量、所属应用与最近时间，不读取通知标题、正文或验证码内容。" to "Only notification counts, app and last seen time are recorded. Titles, content and verification codes are never read.",
    "去系统授权" to "Open system settings", "累计通知" to "Total notifications", "通知最频繁" to "Most frequent",
    "该时段暂无通知记录" to "No notifications in this period", "该时间范围暂无通知统计" to "No notification stats in this range",
    "数据来自本地 notification_daily 表；仅记录包名与次数。" to "Data comes from the local notification_daily table; only package names and counts are stored.",
    // 关于
    "版本" to "Version", "开发者" to "Developer", "开源地址" to "Source code", "检查更新" to "Check for updates",
    "自动检查更新" to "Auto-check for updates", "功能介绍" to "Features", "更新日志" to "Changelog",
    "开源许可" to "Open-source licenses", "第三方许可" to "Third-party licenses",
)

private val patterns: List<Pair<Regex, String>> = listOf(
    Regex("""版本 v(.+)""") to "Version v$1",
    Regex("""(\d+) 个应用""") to "$1 apps",
    Regex("""共 (\d+) 个应用""") to "$1 apps in total",
    Regex("""(\d+) 小时 (\d+) 分""") to "$1 h $2 min",
    Regex("""(\d+)小时(\d+)分""") to "$1 h $2 min",
    Regex("""(\d+)小时""") to "$1 h",
    Regex("""(\d+)分钟""") to "$1 min",
    Regex("""(\d+)分(\d+)秒""") to "$1 min $2 s",
    Regex("""(\d+)秒""") to "$1 s",
    Regex("""(\d+) 天""") to "$1 days",
    Regex("""(\d+) 次""") to "$1 times",
    Regex("""(?:共 )?(\d+) 条""") to "$1",
    Regex("""启动 (\d+) 次 · 使用 (\d+) 天""") to "Launched $1 times · Used $2 days",
    Regex("""已统计 ([\d小时分秒]+)""") to "Tracked $1",
    Regex("""后台运行 ([\d小时分秒]+) · 占 (\d+)%""") to "Background $1 · $2%",
    Regex("""通知 (\d+) 条 · 使用时长 ([\d小时分秒]+)""") to "Notifications $1 · Usage $2",
    Regex("""正在联网分类 (\d+)/(\d+)…（点击停止）""") to "Classifying $1/$2… (tap to stop)",
    Regex("""正在联网分类 (\d+)/(\d+)：(.*)""") to "Classifying $1/$2: $3",
    Regex("""共 (\d+) 个未分类应用：自动归类 (\d+) 个，待确认建议 (\d+) 个，未识别 (\d+) 个""") to "$1 uncategorized apps: $2 classified, $3 suggested, $4 unrecognized",
    Regex("""已停止：已处理 (\d+)/(\d+) 个未分类应用，已有归类结果已保留""") to "Stopped: $1/$2 processed; completed classifications kept",
    Regex("""查看后台运行详情 ›""") to "View background details ›",
)

/** 英文模式下翻译界面文本；未命中词典时返回原文（包名/路径/系统专名保持原样）。 */
fun translateUiText(text: String): String {
    if (text.isBlank()) return text
    exact[text]?.let { return it }
    // 处理前后空白，保留排版
    val trimmed = text.trim()
    exact[trimmed]?.let { mapped ->
        val lead = text.takeWhile { it.isWhitespace() }
        val tail = text.takeLastWhile { it.isWhitespace() }
        return lead + mapped + tail
    }
    for ((re, repl) in patterns) {
        if (re.matches(trimmed)) {
            val r = re.replace(trimmed, repl)
            // 处理替换结果里残留的中文单位
            return r.replace("小时", "h").replace("分钟", "min").replace("秒", "s")
        }
    }
    // 组合句：按常见分隔符逐段翻译，段内未命中保留原文
    val seps = listOf(" · ", " / ", "：", ": ")
    for (sep in seps) {
        if (trimmed.contains(sep)) {
            val parts = trimmed.split(sep)
            val mapped = parts.map { p ->
                exact[p.trim()] ?: patterns.firstOrNull { it.first.matches(p.trim()) }?.let { it.first.replace(p.trim(), it.second) } ?: p.trim()
            }
            if (mapped.any { it != parts[parts.indexOf(it)].trim() } || mapped != parts) {
                val joined = mapped.joinToString(sep)
                return joined.replace("小时", "h").replace("分钟", "min").replace("秒", "s")
                    .replace("个应用", " apps").replace("次", " times").replace("天", " days")
            }
        }
    }
    return text
}
private fun TextStyle.withOverrides(
    color: Color, fontSize: TextUnit, fontStyle: FontStyle?, fontWeight: FontWeight?,
    fontFamily: FontFamily?, letterSpacing: TextUnit, textDecoration: TextDecoration?,
    textAlign: TextAlign?, lineHeight: TextUnit,
): TextStyle {
    var s = this
    if (color != Color.Unspecified) s = s.copy(color = color)
    if (fontSize != TextUnit.Unspecified) s = s.copy(fontSize = fontSize)
    if (fontStyle != null) s = s.copy(fontStyle = fontStyle)
    if (fontWeight != null) s = s.copy(fontWeight = fontWeight)
    if (fontFamily != null) s = s.copy(fontFamily = fontFamily)
    if (letterSpacing != TextUnit.Unspecified) s = s.copy(letterSpacing = letterSpacing)
    if (textDecoration != null) s = s.copy(textDecoration = textDecoration)
    if (textAlign != null) s = s.copy(textAlign = textAlign)
    if (lineHeight != TextUnit.Unspecified) s = s.copy(lineHeight = lineHeight)
    return s
}