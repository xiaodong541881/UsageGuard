package com.usageguard.data.repo

import android.content.Context
import com.usageguard.data.source.AppSource
import com.usageguard.domain.BatteryMath
import com.usageguard.domain.AbnormalEvent
import com.usageguard.domain.AbnormalType
import com.usageguard.domain.RiskBillItem
import com.usageguard.domain.RiskLevel
import com.usageguard.domain.TrendPoint
import com.usageguard.monitor.MonitorManager
import com.usageguard.util.Range
import java.time.Instant

enum class AppSort { USAGE, RISK, NAME }
sealed class SyncResult {
    data class Success(val eventsInserted: Int) : SyncResult()
    data class Failure(val message: String) : SyncResult()
}
data class TopRow(val pkg: String, val label: String, val usageMs: Long)
data class AbnormalRow(
    val pkg: String, val label: String, val permLabel: String,
    val type: AbnormalType, val timestamp: Long,
)
data class HomeOverview(
    val rangeLabel: String,
    val totalUsageMs: Long,
    val appCount: Int,
    val permissionCalls: Int,
    val backgroundCalls: Int,
    val riskAppCount: Int,
    val maxRiskScore: Int,
    val top5: List<TopRow>,
    val recentAbnormal: List<AbnormalRow>,
    /** 今日 0-23 点权限访问次数分布（首页时间线）。 */
    val hourly: IntArray = IntArray(24),
)
/** 需要关注热力图：某应用今日每小时的后台权限调用次数（0-23 点）。 */
data class HeatmapRow(
    val pkg: String,
    val label: String,
    val counts: IntArray,
)
data class AppRow(
    val pkg: String, val label: String,
    val usageMs: Long, val launches: Int,
    val score: Int, val level: RiskLevel,
    val installer: String? = null,
    val isSystem: Boolean = false,
    val isDisabled: Boolean = false,
    val isSuspended: Boolean = false,
    val lastUsedAt: Long = 0L,
    /** v1.6.0：安装来源六桶（系统快照分类结果）；null 表示无法判定（如已卸载的历史应用）。 */
    val source: AppSource? = null,
    /** v1.6.0：后台权限调用次数（列表行「总次数 = 启动次数 + 后台次数」口径）。 */
    val bgCalls: Int = 0,
)
data class PermissionRecordRow(
    val pkg: String, val label: String, val op: String, val permLabel: String,
    val timestamp: Long, val foreground: Boolean,
)
/** 记录页「网络连接」行：某应用与某远端 IP:port 的一段会话。 */
data class NetRecordRow(
    val pkg: String,
    val label: String,
    val remoteAddr: String,
    val port: Int,
    val proto: String,
    val startTime: Long,
    val endTime: Long,
    val foreground: Boolean,
    /** v1.3.0：命中的追踪器平台名（如 "Google 数据平台"），未命中为 null。 */
    val tracker: String? = null,
)
/** v1.5.0：应用隐私风险分趋势点（周级，risk_snapshot 聚合）。 */
data class RiskTrendPoint(
    val weekStart: Long, // 周一 00:00 本地时间
    val label: String,   // "MM-dd"（周一日期）
    val score: Int,      // 该周风险峰值（0-100）；无记录为 0
)
/** 应用风险分与等级（详情页徽章即时显示；不含趋势/明细）。 */
data class RiskScoreRow(
    val score: Int,
    val level: RiskLevel,
)
data class PermCount(val permLabel: String, val foreground: Int, val background: Int)
data class AppDetail(
    val pkg: String, val label: String,
    val score: Int, val level: RiskLevel,
    val usageMs: Long, val launches: Int, val sensitiveCalls: Int,
    val trend: List<TrendPoint>,
    val permBreakdown: List<PermCount>,
    /** 行为分类明细：按行为类别（定位/摄像头/麦克风…）汇总的前台/后台次数。 */
    val behaviorBreakdown: List<PermCount> = emptyList(),
    val abnormal: List<AbnormalRow>,
    val bill: List<RiskBillItem>,
)
/** 权限管理页：某应用被授予的敏感权限（中文标签）。 */
data class PermGrantRow(
    val pkg: String,
    val label: String,
    val perms: List<String>,
)
/** 记录页行为分类分组：按行为类别聚合的权限记录。 */
data class BehaviorGroup(
    val category: String,
    val rows: List<PermissionRecordRow>,
)
/** 热力图点击下钻：某小时内有后台敏感调用的应用及次数。 */
data class AttentionHourRow(
    val pkg: String,
    val label: String,
    val count: Int,
)
data class SyncInfo(val lastSyncTs: Long?, val eventCount: Long, val abnormalCount: Long, val dbBytes: Long)
/** 隐私健康周报（上周一至上周日统计，创新功能）。 */
data class WeeklyReport(
    val from: Long,
    val to: Long,
    val eventCount: Int,
    val backgroundCount: Int,
    val abnormalCount: Int,
    val riskApps: Int,
    val avgRisk: Int,
    val topApps: List<TopRow>,
    val topAbnormal: List<TopRow>,
)
/** 深夜活动报告（昨晚 23:00–今早 06:00 后台敏感访问，创新功能）。 */
data class NightReport(
    val from: Long,
    val to: Long,
    val eventCount: Int,
    val topApps: List<TopRow>,
)
/** 备份与导出：导出内容类型。 */
enum class ExportKind { PERMISSIONS, NETWORK }
/** 备份与导出：导出文件格式。 */
enum class ExportFormat { CSV, JSON, TEXT }
// ---------- v1.4.0 批次 1：应用画像 / 事件日志 / 备份 ----------
/** 应用画像（App 侧 PackageManager 组装，不依赖监控运行）。 */
data class AppProfileRow(
    val pkg: String,
    val label: String,
    val versionName: String?,
    val versionCode: Long,
    val targetSdk: Int,
    val minSdk: Int,
    val installedAt: Long,
    val updatedAt: Long,
    val apkBytes: Long?,
    val installer: String?,
    val preinstalled: Boolean,
    val disabled: Boolean,
    val suspended: Boolean,
    val installed: Boolean,
    val nativeLibs: List<String>,
    val requestedPermissions: List<String>,
    /** 与列表页同一套来源分类器判定的来源。 */
    val source: AppSource = AppSource.OTHER,
)
/** 应用档案组件一行。 */
data class ComponentRow(
    val name: String,
    val exported: Boolean,
    val enabled: Boolean,
    val bootReceiver: Boolean = false,
)
/** 应用档案（应用档案页 AppProfileScreen 全量数据，全部真实读取）。 */
data class AppArchiveRow(
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val targetSdk: Int,
    val minSdk: Int,
    val installedAt: Instant?,
    val updatedAt: Instant?,
    val sourceLabel: String?,
    val sourcePkg: String?,
    val apkBytes: Long,
    val storageTotal: Long?,
    val storageApp: Long?,
    val storageData: Long?,
    val storageCache: Long?,
    val usesCleartext: Boolean,
    val sha256: String?,
    val nativeLibs: List<Pair<String, String>>,
    val activities: List<ComponentRow>,
    val services: List<ComponentRow>,
    val receivers: List<ComponentRow>,
    val providers: List<ComponentRow>,
    val sourceDir: String,
    val dataDir: String,
    val externalDir: String,
) {
    val totalComponents: Int get() = activities.size + services.size + receivers.size + providers.size
}
/** 事件日志行（权限/异常/网络三表混合，按时间倒序）。 */
data class EventLogRow(
    val type: String, // "permission" | "abnormal" | "network"
    val ts: Long,
    val pkg: String,
    val label: String,
    val op: String?,
    val detail: String,
    val foreground: Boolean,
)
/** 应用运行时信息（详情页调用方卡用；PackageManager 实时取，未知字段为 null）。 */
data class AppRuntimeInfo(
    val uid: Int?,
    val enabled: Boolean?,
    val suspended: Boolean?,
)
/** 应用备份条目（filesDir/backups/<pkg>/）。 */
data class BackupRow(
    val pkg: String,
    val label: String,
    val backedUpAt: Long,
    val totalBytes: Long,
    val apkCount: Int,
)
// ---------- 第二批：使用统计（屏幕/后台口径）数据类 ----------
/** 某天全机前台使用汇总（屏幕口径）。 */
data class UsageDay(val date: String, val foregroundMs: Long, val launches: Int)
/** 区间内单应用前台使用汇总（屏幕口径）。 */
data class UsageAppRow(val pkg: String, val label: String, val usageMs: Long, val launches: Int)
/** 某天全机后台调用次数（后台口径：foreground=false 的权限事件计数；阶段二未采集 bgMs 时长，恒不提供时长）。 */
data class BgCallDay(val date: String, val count: Int)
/** 区间内单应用后台调用次数（后台口径同上）。 */
data class BgAppRow(val pkg: String, val label: String, val bgCalls: Int)
/** 某天计数器汇总（daily_counter：screen_on / screen_off / unlock；firstTs 为 0 表示当天无该类型记录）。 */
data class CounterDay(
    val date: String,
    val screenOn: Int,
    val screenOff: Int,
    val unlock: Int,
    val firstScreenOnAt: Long,
    val firstUnlockAt: Long,
)
/** 记录页「流量」视图行：系统 NetworkStats 按 UID 汇总的上传/下载流量 + 本地连接记录的去重地址数。 */
data class AppTrafficRow(
    val pkg: String,
    val label: String,
    val rxBytes: Long,
    val txBytes: Long,
    /** 去重后的远端地址数（IP:端口）。 */
    val connections: Int,
    /** 本地采集到的联网连接次数（按事件条数统计）。 */
    val connectionEvents: Int = 0,
)
/** 记录页流量汇总；系统能力不可用/无权限时 rows 为空并带原因，不伪造 0。 */
data class TrafficSummary(
    val rows: List<AppTrafficRow>,
    val totalRxBytes: Long = 0L,
    val totalTxBytes: Long = 0L,
    val unavailableReason: String? = null,
    val sourceNote: String = "",
    val wifiRxBytes: Long = 0L,
    val wifiTxBytes: Long = 0L,
    val mobileRxBytes: Long = 0L,
    val mobileTxBytes: Long = 0L,
    /** 趋势桶：标签与上下行字节（按小时/天/周聚合自系统 bucket 时间戳，拿不到时为空）。 */
    val trend: List<TrafficTrendPoint> = emptyList(),
    /** Wi-Fi 趋势桶（与 trend 同一组分格，仅统计 Wi-Fi 类型）。 */
    val wifiTrend: List<TrafficTrendPoint> = emptyList(),
    /** 移动网络趋势桶（与 trend 同一组分格，仅统计移动网络类型）。 */
    val mobileTrend: List<TrafficTrendPoint> = emptyList(),
)
data class TrafficTrendPoint(val label: String, val rxBytes: Long, val txBytes: Long)
/** 按网络类型选择对应的趋势分格：0 全部、1 Wi-Fi、2 移动网络。 */
internal fun TrafficSummary.trendForFilter(netFilter: Int): List<TrafficTrendPoint> = when (netFilter) {
    1 -> wifiTrend
    2 -> mobileTrend
    else -> trend
}
/** 区间内通知次数摘要（notification_daily 按包统计；仅日期/包名/次数，无内容）。 */
data class NotificationCountRow(val pkg: String, val label: String, val count: Int)
/** 应用使用限制配置（本地 SharedPreferences 存储；超限时由 UsageLimitReminder 发通知提醒，不强制拦截）。 */
data class UsageLimitConfig(
    val enabled: Boolean = false,
    val dailyMs: Long? = null,
    val workdayMs: Long? = null,
    val holidayMs: Long? = null,
) {
    val hasValue: Boolean get() = dailyMs != null || workdayMs != null || holidayMs != null
}
// ---------- 第三批：电池统计 数据类 ----------
/** 某自然日整机放电摘要（computeDayDrain 算法；缺日无行；drainPercent=null 表示该日无可用快照/未知）。 */
data class BatteryDayRow(
    val dayId: String,
    val drainPercent: Int?,
    val estimated: Boolean,
    val snapshotCount: Int,
    val chargeTransitions: Int,
    val firstLevel: Int?,
    val lastLevel: Int?,
)
/** 当前电池状态（BatteryManager 实时；字段不可得为 null，UI 显示「未知」，禁止编造）。 */
data class BatteryStateRow(
    val level: Int?,
    val charging: Boolean?,
    val plugType: Int?,
    val lastFullChargeAt: Long?,
    val capacityMah: Long?,
)
/** 电池耗电口径信息（UI 显示起点时间用；取不到为 null，显示「未知」）。 */
data class PowerCaliberInfo(
    val caliber: String,
    val lastFullChargeAt: Long?,
    val lastUnplugAt: Long?,
)
/** 某应用某自然日耗电（app_battery_snapshot 当日差值口径；total_mah 有值才写；fg/bg 恒 null 不可拆分）。 */
data class BatteryAppDayRow(
    val pkg: String,
    val dayId: String,
    val totalMah: Long?,
)
/** 应用耗电行（排行/单应用详情共用；当日差值口径；mAh 不可得时 UI 仍显示应用，mAh 列「未知」）。 */
data class BatteryAppRow(
    val pkg: String,
    val label: String,
    /** 当日差值 mAh（app_battery_snapshot；未知 null）。 */
    val totalMah: Long?,
    /** 占整机百分比（当日差分口径；整机 mAh 不可得 null）。 */
    val totalPercent: Int?,
    /** 前台/后台 mAh：恒 null（不可拆分），UI 不显示或显示「未知」。 */
    val fgMah: Long? = null,
    val bgMah: Long? = null,
    /** 当前电池口径窗口内的屏幕活跃时长（与列表/单应用详情同源；窗口起点未知时 null）。 */
    val fgMs: Long? = null,
    /** 后台时长：batterystats 系统累计口径，UI 必须标注「系统累计」。 */
    val bgMs: Long? = null,
    /** 系统累计 WakeLock 次数/时长（batterystats；标注「系统累计」）。 */
    val wakeLockCount: Int? = null,
    val wakeLockMs: Long? = null,
    /** 系统累计 mAh 与占比（batterystats；标注「系统累计」）。 */
    val sysTotalMah: Long? = null,
    val sysTotalPercent: Int? = null,
    /** 百分比分母是否为系统整机总耗电；false 表示分母只是已统计应用合计，UI 应显示「占已统计」。 */
    val percentWholeDevice: Boolean = true,
    /** 该行归属的包名集合（共享 UID 会合并多个包为一行；单包行只含自身）。 */
    val groupPkgs: List<String> = emptyList(),
)
/** 首页「应用活动（耗电估算）」展示数据：包含实际口径与刚充满插电时的回退标记。 */
data class AppPowerUsageDisplay(
    val rows: List<BatteryAppRow>,
    /** 当前实际展示口径："full" 或 "unplug"。 */
    val effectiveCaliber: String,
    /** true = 口径为「上次充满」但刚充满仍插电，回退展示「上次拔电」的 raw 累计。 */
    val fallbackFromFull: Boolean = false,
    /** true = 刚充满且仍插电（此时「自上次充满」本身尚无新耗电）。 */
    val justFullPlugged: Boolean = false,
    /** 当前是否能解析到系统 batterystats 内容（用于区分通道不可用与当前周期暂无该应用记录）。 */
    val channelAvailable: Boolean = false,
)
/** 电池健康（power_supply 节点真实读取；节点不可得字段为 null，整体不可得时接口返回 null）。 */
data class BatteryHealth(
    /** 循环次数（cycle_count；系统未提供 null）。 */
    val cycleCount: Long?,
    /** 系统学习到的当前满充容量 mAh（Last learned battery capacity）。 */
    val chargeFullMah: Long?,
    /** 设计/估算容量 mAh（Estimated battery capacity / Capacity）。 */
    val chargeFullDesignMah: Long?,
    /** 健康状态原文（Good / Overheat / Dead 等，UI 直接展示）。 */
    val healthText: String?,
    /** 电池温度 ℃。 */
    val tempC: Double?,
    /** 当前电压 V（保留 2 位）。 */
    val voltageV: Double?,
    /** 当前电荷量 mAh（Charge counter µAh → mAh；实时值）。 */
    val chargeCounterMah: Long? = null,
    /** 电池技术（Li-poly / Li-ion 等）。 */
    val technology: String? = null,
) {
    /** 健康度百分比 0..100（charge_full / charge_full_design；缺任一 null）。 */
    val healthPercent: Int?
        get() = if (chargeFullMah != null && chargeFullDesignMah != null && chargeFullDesignMah > 0L) {
            ((chargeFullMah * 100) / chargeFullDesignMah).toInt().coerceIn(0, 100)
        } else null
}
// ---------- v2.3.0 应用用途分类 / 数据管理 / 安装时间线 / 待机监测 ----------
data class AppCategory(
    val id: Int,
    val name: String,
    val color: Int,
    val isPreset: Boolean,
    val sortOrder: Int,
)
data class CategoryAppStat(
    val pkg: String,
    val label: String,
    val usageMs: Long,
    val launches: Int,
    val usedDays: Int,
    /** 高级模式可得；基础模式为 null。 */
    val bgMs: Long? = null,
    val bgCalls: Int? = null,
    val trafficBytes: Long? = null,
    val mah: Double? = null,
    val notifCount: Int? = null,
    val isSystem: Boolean = false,
    val installed: Boolean = true,
    val lastUsedAt: Long = 0L,
    val installer: String? = null,
)
data class CategoryStat(
    val category: AppCategory,
    val totalMs: Long,
    val appCount: Int,
    val percent: Float,
    val apps: List<CategoryAppStat>,
)
data class CategoryStatsResult(
    val range: Range,
    val includeSystem: Boolean,
    val totalMs: Long,
    val stats: List<CategoryStat>,
    /** 当前是否处于高级采集模式（决定是否展示后台/流量/电量/通知）。 */
    val advanced: Boolean,
    val advancedUnavailableReason: String? = null,
)
data class CategoryChartData(
    /** 24 小时/按天/按周对应的横轴标签。 */
    val labels: List<String>,
    /** 每个槽位的使用分钟数（四舍五入；0 表示无使用）。 */
    val valuesMinutes: List<Int>,
    val isHourly: Boolean = false,
    /** 上一周期总时长（毫秒）；null 表示不提供对比（总共）。 */
    val previousTotalMs: Long? = null,
    val currentTotalMs: Long = 0,
)
data class InstallEventRow(
    val pkg: String,
    val label: String,
    val type: String,
    val ts: Long,
    val source: String?,
    val versionName: String?,
)
data class AppStorageRow(
    val pkg: String,
    val label: String,
    val apkBytes: Long,
    val dataBytes: Long,
    val cacheBytes: Long,
    val totalBytes: Long,
    val isSystem: Boolean,
    val lastUsedAt: Long? = null,
)
data class StorageCleanupResult(val freedBytes: Long, val remainingBytes: Long)
data class TableStorageRow(val name: String, val rows: Long, val bytes: Long)
data class StorageBreakdown(
    val dbBytes: Long,
    val walBytes: Long,
    val shmBytes: Long,
    val backupBytes: Long,
    val exportBytes: Long,
    val apkBytes: Long,
    val cacheBytes: Long,
    val dataBytes: Long,
    val totalBytes: Long,
    val tables: List<TableStorageRow>,
)
data class StandbyRecordRow(
    val id: Long,
    val startAt: Long,
    val endAt: Long?,
    val startLevel: Int?,
    val endLevel: Int?,
    val auto: Boolean,
)
data class StandbySummary(
    val records: List<StandbyRecordRow>,
    val active: StandbyRecordRow?,
)
/** 待机时段内单个应用的真实后台时长与系统电池统计耗电（拿不到区间 mAh 时 powerMah=null）。 */
data class StandbyAppRow(
    val pkg: String,
    val label: String,
    val backgroundMs: Long,
    val powerMah: Long?,
    val powerPercent: Int?,
)
/** 批量联网分类结果：自动归类数、存为建议数、失败数、是否被取消（含总数）。 */
data class OnlineBatchResult(
    val total: Int,
    val autoClassified: Int,
    val suggested: Int,
    val failed: Int,
    val canceled: Boolean,
)
/** 最近一次自动联网分类的单项结果（持久化，供结果页长期查看与修改）。 */
data class OnlineBatchItem(
    val pkg: String,
    val label: String,
    /** AUTO=自动归类；SUGGEST=待确认建议 */
    val kind: String,
    /** 当前分类；待确认建议为建议分类；改回未分类时为 UNCLASSIFIED */
    val categoryId: Int?,
    /** 来源平台（如 应用宝+酷安）或 手动修改 */
    val source: String,
    /** AUTO / PENDING / CONFIRMED / MODIFIED / IGNORED */
    val status: String,
)
/** 最近一次自动联网分类批次。 */
data class OnlineBatch(
    val timestamp: Long,
    val total: Int,
    val autoClassified: Int,
    val suggested: Int,
    val failed: Int,
    val canceled: Boolean,
    val items: List<OnlineBatchItem>,
)
/** 仓库接口（计划 §3：Repository 接口先行，UI 用 Mock 驱动）。 */
interface UsageRepository {
    suspend fun home(range: Range, now: Instant = Instant.now()): HomeOverview
    suspend fun apps(range: Range, sort: AppSort, riskOnly: Boolean, query: String, now: Instant = Instant.now()): List<AppRow>
    /** 全部已安装应用（含系统应用，带安装来源/禁用/冻结/最近使用信息）。 */
    suspend fun allApps(range: Range, now: Instant = Instant.now()): List<AppRow>
    /** 已卸载/保留数据的应用（系统 -u + 安装历史 + 本地事件中出现过但当前未安装）。 */
    suspend fun uninstalledApps(range: Range, now: Instant = Instant.now()): List<AppRow> = emptyList()
    /** 实时应用级停用包集合（PackageManager 当前设置；返回入参中真正被停用的包）。 */
    suspend fun disabledAppPkgs(pkgs: List<String>): Set<String>
    suspend fun permissionRecords(range: Range, now: Instant = Instant.now()): List<PermissionRecordRow>
    suspend fun abnormalRecords(range: Range, now: Instant = Instant.now()): List<AbnormalRow>
    /** 网络连接记录（探针 kind:"net"）：按开始时间倒序。 */
    suspend fun netRecords(range: Range, now: Instant = Instant.now()): List<NetRecordRow>
    suspend fun detail(pkg: String, range: Range, now: Instant = Instant.now()): AppDetail?
    /** 已授予敏感权限的应用列表（按权限数降序）。 */
    suspend fun permissionGrants(): List<PermGrantRow>
    suspend fun refresh(): SyncResult
    suspend fun syncInfo(): SyncInfo
    /** 今日需要关注的应用热力图：仅后台敏感权限调用，按总数取前 6。 */
    suspend fun attentionHeatmap(now: Instant = Instant.now()): List<HeatmapRow>
    /** 热力图某小时（0-23）的后台敏感调用应用明细，按次数降序。 */
    suspend fun attentionHour(hour: Int, now: Instant = Instant.now()): List<AttentionHourRow>
    /** 隐私健康周报（上周统计）。 */
    suspend fun weeklyReport(now: Instant = Instant.now()): WeeklyReport
    /** 深夜活动报告（昨晚 23:00–今早 06:00 后台敏感访问）。 */
    suspend fun nightReport(now: Instant = Instant.now()): NightReport
    /** v1.4.0：应用画像（App 侧 PackageManager 组装，无需监控运行）。 */
    suspend fun appProfile(pkg: String): AppProfileRow?
    /** v1.7.x：应用档案（全量组件/签名/存储/原生库等，PackageManager 真实读取）。 */
    suspend fun appArchive(pkg: String): AppArchiveRow?
    /** v1.4.0：应用管理（disable/enable/suspend/unsuspend/uninstall/remove/restore；需监控运行）。 */
    suspend fun manageApp(pkg: String, action: String): Boolean
    /** v1.4.0：备份应用 APK 到本地（需监控运行）。成功返回备份行。 */
    suspend fun backupApp(pkg: String): BackupRow?
    /** v1.4.0：本地备份列表（按时间倒序）。 */
    suspend fun backups(): List<BackupRow>
    /** v1.4.0：从本地备份恢复重装某应用（需监控运行）。 */
    suspend fun restoreBackup(pkg: String): Boolean
    /** v1.4.0：删除某应用的本地备份。 */
    suspend fun deleteBackup(pkg: String): Boolean
    /** v1.4.0：事件日志（三表混合按时间倒序，分页；pkg 为空查全部）。 */
    suspend fun eventLog(pkg: String?, offset: Int, limit: Int): List<EventLogRow>
    /** 区间内事件日志（三表混合按时间倒序；窗口+前台过滤+分页；pkg 为空查全部；fg 为空不过滤）。 */
    suspend fun eventLogRange(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?, offset: Int, limit: Int): List<EventLogRow>
    /** 区间内事件日志总条数（与 eventLogRange 同一过滤口径；fg=true 时 abnormal 不计入）。 */
    suspend fun eventLogCount(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?): Int
    /** 某包某类型事件原始行（详情页「全部记录」重查；type 见 EventLogRow）。 */
    suspend fun eventRows(pkg: String, type: String, fromMs: Long, toMs: Long): List<EventLogRow>
    /** 应用运行时信息（UID/启用/冻结；PackageManager 实时查询，异常返回全 null）。 */
    suspend fun appRuntimeInfo(pkg: String): AppRuntimeInfo
    /** 第 4 批：区间内权限/网络/异常三表出现过的包名去重（「已卸载」= 该列表 − 当前快照包名）。 */
    suspend fun eventPkgs(fromMs: Long, toMs: Long, foreground: Boolean? = null): List<String>
    /** 第 4 批：区间内权限事件原始行（无分页；记录页应用/分类聚合用；pkg 为空查全部；fg 为空不过滤）。 */
    suspend fun permissionEventRows(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?): List<EventLogRow>
    /** v1.5.0：应用隐私风险分趋势（近 12 周，每周取该周最高分）。 */
    suspend fun riskTrend(pkg: String, now: Instant = Instant.now()): List<RiskTrendPoint>
    /** 第 4 批：应用风险分与等级（仅分数，快速路径；与 detail() 的 score/level 同口径）。 */
    suspend fun appRiskOf(pkg: String, range: Range, now: Instant = Instant.now()): RiskScoreRow?
    /** v1.5.1：全部应用按天使用时长（本周 7 点 / 本月 30 点），label 为日期。 */
    suspend fun dailyUsage(range: Range, now: Instant = Instant.now()): List<TrendPoint>
    /** 今天每小时前台使用分钟数（24 格，屏幕时间样式）。 */
    suspend fun usageByHour(now: Instant = Instant.now()): List<Int>
    // ---- 第二批：使用统计（屏幕/后台口径） ----
    /** 区间 [from, to]（yyyy-MM-dd 闭区间）内按天汇总前台使用（屏幕口径）。 */
    suspend fun usageDaysBetween(from: String, to: String, now: Instant = Instant.now()): List<UsageDay>
    /** 区间内单应用前台使用汇总，按使用时长降序（屏幕口径）。 */
    suspend fun usageAppsBetween(from: String, to: String, now: Instant = Instant.now()): List<UsageAppRow>
    /** 指定日期每小时前台使用分钟数（24 格；跨午夜会话只累计属于该日期的段）。 */
    suspend fun usageByHourOf(date: String, now: Instant = Instant.now()): List<Int>
    /** 指定日期某应用每小时前台使用分钟数（24 格）。 */
    suspend fun appUsageByHourOf(pkg: String, date: String, now: Instant = Instant.now()): List<Int>
    /** 指定日期某功能分类每小时前台使用分钟数（24 格，屏幕口径；分类规则见 FunctionalCategory）。 */
    suspend fun usageByHourOfCategory(cat: FunctionalCategory, date: String, now: Instant = Instant.now()): List<Int>
    /** 指定日期某功能分类每小时后台调用次数（24 格，后台口径）。 */
    suspend fun bgCallsByHourOfCategory(cat: FunctionalCategory, date: String, now: Instant = Instant.now()): IntArray
    /** 指定日期某应用每小时后台调用次数（24 格，后台口径）。 */
    suspend fun bgCallsByHourOfApp(pkg: String, date: String, now: Instant = Instant.now()): IntArray
    /** 区间内某应用敏感权限调用次数（前台+后台，敏感判定见 RiskRules）。 */
    suspend fun appSensitiveCallsBetween(pkg: String, from: String, to: String, now: Instant = Instant.now()): Int
    /** 区间内按天汇总后台调用次数（后台口径：foreground=false 事件计数）。 */
    suspend fun bgCallDaysBetween(from: String, to: String, now: Instant = Instant.now()): List<BgCallDay>
    /** 指定日期每小时后台调用次数（24 格）。 */
    suspend fun bgCallsByHourOf(date: String, now: Instant = Instant.now()): IntArray
    /** 区间内单应用后台调用次数，按次数降序。 */
    suspend fun bgAppsBetween(from: String, to: String, now: Instant = Instant.now()): List<BgAppRow>
    /** 区间内后台敏感调用次数（后台口径：foreground=false 且 op 为敏感权限）。 */
    suspend fun bgSensitiveCallsBetween(from: String, to: String, now: Instant = Instant.now()): Int
    /** 某天亮屏/息屏/解锁计数器汇总。 */
    suspend fun counterDay(date: String): CounterDay
    /** 指定日期每小时解锁次数（24 格，来源系统 UsageStats 的解锁事件）。 */
    suspend fun unlockByHourOf(date: String, now: Instant = Instant.now()): IntArray
    /** 区间内联网流量（按应用汇总上传/下载字节数与连接地址数）。 */
    suspend fun networkTraffic(range: Range, now: Instant = Instant.now()): TrafficSummary =
        TrafficSummary(emptyList(), unavailableReason = "当前数据源不支持流量统计")
    /** 区间内通知次数摘要（按包聚合；未授权时为空列表，UI 显示「未授权」入口而非 0）。 */
    suspend fun notificationCountsBetween(from: String, to: String, now: Instant = Instant.now()): List<NotificationCountRow>
    /** 读取应用使用限制配置（无配置返回默认关闭）。 */
    suspend fun usageLimit(pkg: String): UsageLimitConfig
    /** 保存应用使用限制配置（SharedPreferences 读写失败返回 false，不崩溃）。 */
    suspend fun setUsageLimit(pkg: String, config: UsageLimitConfig): Boolean
    // ---- 第三批：电池统计 ----
    /** 区间内每日整机放电摘要（自然日 computeDayDrain；缺日无行）。 */
    suspend fun batteryDaysBetween(from: String, to: String, now: Instant = Instant.now()): List<BatteryDayRow>
    /** 当前电池状态（BatteryManager 实时；IO 线程；字段不可得 null）。 */
    suspend fun currentBatteryState(now: Instant = Instant.now()): BatteryStateRow
    /** 指定日每小时放电/充电标记（24 行；无快照小时 hasData=false）。 */
    suspend fun batteryHourRows(dayId: String, now: Instant = Instant.now()): List<BatteryMath.HourDrain>
    /** 指定日应用耗电排行（当日差值口径；mAh 不可得时仍返回行供 UI 排序/显示）。 */
    suspend fun batteryAppsBetween(dayId: String, now: Instant = Instant.now()): List<BatteryAppRow>
    /** 逐应用耗电（系统累计口径，mAh）：su 直读 dumpsys batterystats --charged 的 Estimated power use 段，按包名映射，耗电降序。 */
    suspend fun appPowerUsage(now: Instant = Instant.now()): List<BatteryAppRow>
    /** 首页「应用活动（耗电估算）」卡专用：带实际口径与回退标记（刚充满插电回退「上次拔电」）。 */
    suspend fun appPowerUsageCard(now: Instant = Instant.now()): AppPowerUsageDisplay =
        AppPowerUsageDisplay(rows = appPowerUsage(now), effectiveCaliber = powerCaliber())
    /** 当前电池耗电口径："full"（自上次充满）或 "unplug"（自上次拔电）。 */
    suspend fun powerCaliber(): String
    /** 切换口径（"full" / "unplug"）。 */
    suspend fun setPowerCaliber(c: String): Boolean
    /** 口径信息（口径 + 上次充满时间 + 上次拔电时间；取不到 null）。 */
    suspend fun powerCaliberInfo(now: Instant = Instant.now()): PowerCaliberInfo
    /** 应用电池用量页源数据：raw / base / 状态机标记 / UID→包名 / 标签（一次 IO 读取；raw 空返回 null）。 */
    suspend fun powerRawBase(now: Instant = Instant.now()): PowerRawBase?
    /** 区间内某应用逐日耗电（app_battery_snapshot 当日差值口径；缺日无行）。 */
    suspend fun batteryAppDaysBetween(pkg: String, from: String, to: String, now: Instant = Instant.now()): List<BatteryAppDayRow>
    /** 电池健康（power_supply 节点；通道不可用或节点不存在返回 null）。 */
    suspend fun batteryHealth(now: Instant = Instant.now()): BatteryHealth?
    // ---- v2.3.0 应用分类 ----
    suspend fun appCategories(): List<AppCategory> = emptyList()
    suspend fun createAppCategory(name: String, color: Int): Int = -1
    suspend fun updateAppCategory(id: Int, name: String?, color: Int?): Boolean = false
    suspend fun deleteAppCategory(id: Int): Boolean = false
    /** 全部分类在各范围内统计（含未分类，按总时长降序；只返回有时长或已配置的分类由页面过滤）。 */
    suspend fun categoryStats(range: Range, includeSystem: Boolean, now: Instant = Instant.now()): CategoryStatsResult =
        CategoryStatsResult(range, includeSystem, 0, emptyList(), advanced = false)
    /** 某分类下应用明细（按使用时长降序）。 */
    suspend fun categoryApps(categoryId: Int, range: Range, includeSystem: Boolean, now: Instant = Instant.now()): List<CategoryAppStat> = emptyList()
    /** 分类详情页分布图：今天按小时、本周/本月按天、总共按周。 */
    suspend fun categoryChart(categoryId: Int, range: Range, includeSystem: Boolean, now: Instant = Instant.now()): CategoryChartData =
        CategoryChartData(emptyList(), emptyList(), false)
    /** 应用当前归属分类 ID（无记录先按规则自动归类）。 */
    suspend fun categoryOfApp(pkg: String): Int? = null
    /** 手动触发：按包名查询公开应用商店搜索页（应用宝、酷安等自动回退）识别分类；失败返回 null 与原因。 */
    suspend fun onlineClassifyCategory(pkg: String, label: String): Pair<Int?, String> = null to "当前版本不支持联网识别分类"
    /** 批量联网分类：只处理未分类用户应用，不改动任何已有分类；返回统计结果。 */
    suspend fun classifyUncategorizedOnline(
        onProgress: (done: Int, total: Int, currentLabel: String) -> Unit = { _, _, _ -> },
    ): OnlineBatchResult = OnlineBatchResult(0, 0, 0, 0, true)
    /** 读取某未分类应用的低置信联网分类建议（categoryId 与来源）；无建议返回 null。 */
    suspend fun onlineCategorySuggestion(pkg: String): Pair<Int, String>? = null
    /** 忽略某应用的建议（本地记录，不再重复展示）。 */
    suspend fun ignoreOnlineCategorySuggestion(pkg: String) = Unit
    /** 读取批量联网分类取消后/上次结束的摘要（用于页面重新进入提示）。 */
    suspend fun lastOnlineClassifySummary(): String = ""
    /** 最近一次自动联网分类批次（持久化；无则 null）。 */
    suspend fun lastOnlineBatch(): OnlineBatch? = null
    /** 确认结果页待确认建议：写入所选分类并标记为已确认。 */
    suspend fun confirmOnlineBatchSuggestion(pkg: String): Boolean = false
    /** 修改结果页某应用分类（含改回未分类）：标记为已修改，可再次修改。 */
    suspend fun modifyOnlineBatchItem(pkg: String, categoryId: Int): Boolean = false
    /** 忽略结果页待确认建议：本地不再提示，并在最近批次中标记已忽略。 */
    suspend fun ignoreOnlineBatchSuggestion(pkg: String): Boolean = false
    /** 全量应用→分类 ID 映射（补全已安装/历史应用的自动归类后返回）。 */
    suspend fun categoryAssignmentMap(): Map<String, Int> = emptyMap()
    /** 某分类的全部包名（含已卸载历史应用；用于分类详情按应用过滤）。 */
    suspend fun categoryPkgs(categoryId: Int): Set<String> = emptySet()
    /** 手动归类（source=USER，永久优先）；categoryId=未分类 表示手动移出分类。 */
    suspend fun assignAppCategory(pkg: String, categoryId: Int): Boolean = false
    /** 新装且本地自动归类未命中、当前仍未分类的包名（已归类或已卸载的不再返回）。 */
    suspend fun pendingNewInstallApps(): List<String> = emptyList()
    /** 临时收起当前全部新装应用分类提示；后续再有新未分类应用安装时会重新出现。 */
    suspend fun dismissNewInstallApps() = Unit
    /** 批量手动归类。 */
    suspend fun assignAppsCategory(pkgs: List<String>, categoryId: Int): Int = 0
    /** 对未分类与自动归类项重新按建议/系统类别归类，返回受影响应用数（执行前可 dryRun 预估）。 */
    suspend fun reclassifyApps(dryRun: Boolean): Int = 0
    /** 分类管理页每个分类应用数与总时长（全部范围，含系统/已卸载）。 */
    suspend fun categoryManagementRows(): List<Pair<AppCategory, Int>> = emptyList()
    /** 分类下候选应用（已安装全部，用于管理应用多选）。 */
    suspend fun allAppsForCategoryPicker(includeSystem: Boolean): List<AppRow> = emptyList()
    // ---- v2.3.0 安装/卸载/更新时间线 ----
    suspend fun installEvents(limit: Int = 200): List<InstallEventRow> = emptyList()
    suspend fun appInstallEvents(pkg: String, limit: Int = 100): List<InstallEventRow> = emptyList()
    // ---- v2.3.0 数据管理 ----
    suspend fun storageBreakdown(): StorageBreakdown =
        StorageBreakdown(0, 0, 0, 0, 0, 0, 0, 0, 0, emptyList())
    suspend fun compressDatabase(): Long = 0
    suspend fun cleanupStorage(compressDb: Boolean, clearExports: Boolean, clearBackups: Boolean, clearCache: Boolean): StorageCleanupResult =
        StorageCleanupResult(0, compressDatabase())
    suspend fun appStorageRows(): List<AppStorageRow> = emptyList()
    /** 只查询单个应用的存储占用（存储详情页不再遍历全机应用）。 */
    suspend fun appStorageRow(pkg: String): AppStorageRow? = appStorageRows().firstOrNull { it.pkg == pkg }
    /** 一次同步+快照同时产出已安装/已卸载应用，避免重复同步与串行等待。 */
    suspend fun appsOverview(range: Range, now: Instant = Instant.now()): Pair<List<AppRow>, List<AppRow>> =
        allApps(range, now) to uninstalledApps(range, now)
    // ---- v2.3.0 待机耗电监测 ----
    suspend fun startStandbyMonitor(auto: Boolean): Long = -1
    suspend fun stopStandbyMonitor(): Boolean = false
    suspend fun standbySummary(): StandbySummary = StandbySummary(emptyList(), null)
    /** 待机时段内各应用后台时长/区间耗电（真实系统使用事件；系统不提供区间 mAh 时为空/说明原因）。 */
    suspend fun standbyAppDetails(startAt: Long, endAt: Long): List<StandbyAppRow> = emptyList()
    suspend fun deleteStandbyRecord(id: Long): Boolean = false
}
// ---------- 行为分类（记录页分组 / 应用详情明细共用） ----------
/** 行为分类固定顺序（全应用统一，共 24 类；其他只用于无法归类的操作兜底）。 */
val BEHAVIOR_CATEGORIES = listOf(
    "定位", "摄像头", "麦克风", "通讯录", "短信", "通话记录",
    "电话", "日历", "剪贴板", "账户", "照片与视频", "音频",
    "文件与存储", "设备标识", "附近设备", "身体与运动",
    "使用情况", "通知与无障碍", "悬浮窗与安装", "VPN",
    "本地网络", "后台与唤醒", "系统扩展", "其他",
)
/** 把 appops 操作名（短名或 android: 全名）归类为行为类别。 */
fun behaviorCategory(op: String): String {
    val o = op.removePrefix("android:").uppercase()
    return when (o) {
        "FINE_LOCATION", "COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION",
        "MONITOR_LOCATION", "GNSS", "LOCATION_UPDATE" -> "定位"
        "CAMERA", "PHONE_CALL_CAMERA" -> "摄像头"
        "RECORD_AUDIO", "PHONE_CALL_MICROPHONE", "RECORD_AUDIO_OUTPUT" -> "麦克风"
        "READ_CONTACTS", "WRITE_CONTACTS" -> "通讯录"
        "READ_SMS", "READ_ICC_SMS", "RECEIVE_SMS", "RECEIVE_MMS",
        "RECEIVE_WAP_PUSH", "SEND_SMS", "WRITE_SMS" -> "短信"
        "READ_CALL_LOG", "WRITE_CALL_LOG" -> "通话记录"
        "READ_PHONE_STATE", "READ_PHONE_NUMBERS", "CALL_PHONE",
        "PROCESS_OUTGOING_CALLS", "READ_PRECISE_PHONE_STATE" -> "电话"
        "READ_CALENDAR", "WRITE_CALENDAR" -> "日历"
        "READ_CLIPBOARD", "WRITE_CLIPBOARD" -> "剪贴板"
        "GET_ACCOUNTS" -> "账户"
        "ACCESS_MEDIA_LOCATION", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO",
        "READ_MEDIA_VISUAL_USER_SELECTED" -> "照片与视频"
        "READ_MEDIA_AUDIO" -> "音频"
        "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE" -> "文件与存储"
        "READ_DEVICE_IDENTIFIERS", "USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER" -> "设备标识"
        "WIFI_SCAN", "NEARBY_WIFI_DEVICES", "BLUETOOTH_SCAN",
        "BLUETOOTH_CONNECT", "READ_WIFI_INFO" -> "附近设备"
        "BODY_SENSORS", "ACTIVITY_RECOGNITION" -> "身体与运动"
        "GET_USAGE_STATS" -> "使用情况"
        "ACCESS_NOTIFICATIONS", "ACCESS_ACCESSIBILITY" -> "通知与无障碍"
        "SYSTEM_ALERT_WINDOW", "REQUEST_INSTALL_PACKAGES" -> "悬浮窗与安装"
        "ACTIVATE_VPN" -> "VPN"
        "ACCESS_LOCAL_NETWORK" -> "本地网络"
        "WAKE_LOCK", "START_FOREGROUND", "RUN_IN_BACKGROUND", "RUN_ANY_IN_BACKGROUND" -> "后台与唤醒"
        else -> if (o.startsWith("VENDOR:")) "系统扩展" else "其他"
    }
}
/** 中文权限标签（sensitivePermLabel 输出）→ 行为类别（隐私仪表盘矩阵用）。 */
fun labelCategory(label: String): String {
    val l = label.lowercase()
    return when {
        l.contains("定位") || l.contains("位置") -> "定位"
        l.contains("相机") || l.contains("摄像头") -> "摄像头"
        l.contains("麦克风") || l.contains("录音") -> "麦克风"
        l.contains("通讯录") -> "通讯录"
        l.contains("短信") || l.contains("彩信") -> "短信"
        l.contains("通话记录") -> "通话记录"
        l.contains("电话") -> "电话"
        l.contains("日历") -> "日历"
        l.contains("剪贴板") -> "剪贴板"
        l.contains("账户") -> "账户"
        l.contains("照片") || l.contains("视频") || l.contains("媒体") -> "照片与视频"
        l.contains("音频") || l.contains("音乐") -> "音频"
        l.contains("存储") || l.contains("文件") || l.contains("所有文件") -> "文件与存储"
        l.contains("设备标识") -> "设备标识"
        l.contains("wifi") || l.contains("wi-fi") || l.contains("蓝牙") ||
            l.contains("附近设备") -> "附近设备"
        l.contains("身体") || l.contains("传感器") || l.contains("运动") -> "身体与运动"
        l.contains("使用情况") -> "使用情况"
        l.contains("通知") || l.contains("无障碍") -> "通知与无障碍"
        l.contains("悬浮窗") || l.contains("安装未知") -> "悬浮窗与安装"
        l.contains("vpn") -> "VPN"
        else -> "其他"
    }
}
/** 隐私仪表盘类别展开列表：已请求该类别权限 ∪ 已禁用 ∪ 今日访问，去重排序。 */
fun matrixApps(grants: List<PermGrantRow>, disabled: List<String>, apps: List<String>): List<String> =
    (grants.map { it.pkg } + disabled + apps).distinct().sorted()
/** 应用安装来源（v1.6.0 要求 2：应用页来源分类卡）。
 *  标签来自六桶分类器（AppSourceClassifier，见 data/source/AppSource.kt）；
 *  行无分类结果（如已卸载的历史应用）按「其他」显示。 */
fun appSourceOf(row: AppRow): String {
    val src = row.source
    // 识别不了统一显示「来源未知」，不再强行归入自行安装
    val mapped = if (src == null || src == AppSource.OTHER) AppSource.OTHER else src
    return mapped.label
}
/** 冷应用：最近 days 天内有使用记录但最近未使用（lastUsedAt 距今超过 days 天）。 */
fun isCold(row: AppRow, now: Long, days: Int = 7): Boolean =
    row.lastUsedAt > 0L && now - row.lastUsedAt > days * 86_400_000L
/** 按行为类别分组（固定类别顺序，组内按时间倒序）。 */
fun groupByBehavior(rows: List<PermissionRecordRow>): List<BehaviorGroup> =
    BEHAVIOR_CATEGORIES.mapNotNull { cat ->
        val inCat = rows.filter { behaviorCategory(it.op) == cat }
            .sortedByDescending { it.timestamp }
        if (inCat.isEmpty()) null else BehaviorGroup(cat, inCat)
    }
/** 敏感权限（权限管理页用）：返回中文标签；非敏感权限返回 null。 */
fun sensitivePermLabel(perm: String): String? = when (perm) {
    "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION" -> "定位"
    "android.permission.ACCESS_BACKGROUND_LOCATION" -> "后台定位"
    "android.permission.CAMERA" -> "相机"
    "android.permission.RECORD_AUDIO" -> "麦克风"
    "android.permission.READ_CONTACTS" -> "通讯录"
    "android.permission.READ_SMS", "android.permission.RECEIVE_SMS" -> "短信"
    "android.permission.READ_CALL_LOG" -> "通话记录"
    "android.permission.READ_PHONE_STATE", "android.permission.READ_PHONE_NUMBERS" -> "电话"
    "android.permission.READ_CALENDAR" -> "日历"
    "android.permission.BODY_SENSORS" -> "身体传感器"
    "android.permission.READ_EXTERNAL_STORAGE", "android.permission.READ_MEDIA_IMAGES" -> "照片和视频"
    "android.permission.READ_MEDIA_AUDIO" -> "音频"
    "android.permission.MANAGE_EXTERNAL_STORAGE" -> "所有文件"
    "android.permission.READ_DEVICE_IDENTIFIERS" -> "设备标识"
    "android.permission.SYSTEM_ALERT_WINDOW" -> "悬浮窗"
    "android.permission.REQUEST_INSTALL_PACKAGES" -> "安装未知应用"
    "android.permission.GET_ACCOUNTS" -> "账户"
    else -> null
}
/**
 * Mock 仓库：演示数据对齐 mockup（01-首页 等），用于 UI 开发期。
 * 分数/等级遵循 PRD 口径（≥60 计风险应用）。
 */
open class MockUsageRepository : UsageRepository {
    data class MockApp(
        val pkg: String, val label: String,
        val usageMin: Int, val launches: Int, val score: Int,
        val isDisabled: Boolean = false,
        val bgCalls: Int = 0,
    )
    private val apps = listOf(
        MockApp("com.tencent.mm", "微信", 125, 47, 5, bgCalls = 3),
        MockApp("com.ss.android.ugc.aweme", "抖音", 92, 21, 8, bgCalls = 1),
        MockApp("com.eg.android.AlipayGphone", "支付宝", 42, 12, 12, bgCalls = 2),
        MockApp("com.someone.cloudalbum", "某云相册", 35, 9, 45, bgCalls = 1),
        MockApp("com.cleaner.master", "清理大师", 20, 4, 38, bgCalls = 4),
        MockApp("tv.danmaku.bili", "哔哩哔哩", 36, 14, 6, bgCalls = 0),
        MockApp("com.unknown.app", "某陌生App", 8, 2, 81, bgCalls = 3),
        MockApp("com.android.notes", "备忘录", 12, 8, 2, isDisabled = true, bgCalls = 0),
    )
    private fun factor(range: Range): Long = when (range) {
        Range.TODAY -> 1
        Range.WEEK -> 7
        Range.MONTH -> 30
        Range.ALL -> 90
    }
    private fun usageMs(range: Range, min: Int) = min * 60_000L * factor(range)
    private val abnormal = listOf(
        AbnormalRow("com.unknown.app", "某陌生App", "定位", AbnormalType.BACKGROUND, nowMs() - 6_000_000),
        AbnormalRow("com.someone.cloudalbum", "某云相册", "麦克风", AbnormalType.NIGHT, nowMs() - 2_900_000),
        AbnormalRow("com.cleaner.master", "清理大师", "通讯录", AbnormalType.HIGH_FREQUENCY, nowMs() - 5_200_000),
        AbnormalRow("com.unknown.app", "某陌生App", "定位", AbnormalType.BACKGROUND, nowMs() - 9_000_000),
        AbnormalRow("com.someone.cloudalbum", "某云相册", "通讯录", AbnormalType.BACKGROUND, nowMs() - 40_000_000),
    )
    private val permissionRecords = listOf(
        PermissionRecordRow("com.tencent.mm", "微信", "FINE_LOCATION", "定位", nowMs() - 60_000, true),
        PermissionRecordRow("com.ss.android.ugc.aweme", "抖音", "RECORD_AUDIO", "麦克风", nowMs() - 900_000, true),
        PermissionRecordRow("com.unknown.app", "某陌生App", "FINE_LOCATION", "定位", nowMs() - 3_600_000, false),
        PermissionRecordRow("com.someone.cloudalbum", "某云相册", "RECORD_AUDIO", "麦克风", nowMs() - 4_800_000, false),
        PermissionRecordRow("com.cleaner.master", "清理大师", "READ_CONTACTS", "通讯录", nowMs() - 7_200_000, false),
        PermissionRecordRow("com.eg.android.AlipayGphone", "支付宝", "COARSE_LOCATION", "定位", nowMs() - 10_000_000, true),
    )
    private fun nowMs() = System.currentTimeMillis()
    private fun labelOf(pkg: String) = apps.first { it.pkg == pkg }.label
    private fun rowOf(a: MockApp, range: Range) = AppRow(
        a.pkg, a.label, usageMs(range, a.usageMin), (a.launches * factor(range)).toInt(),
        a.score, RiskLevel.of(a.score), source = AppSource.SIDELOADED,
        // 详情页「停用/启用」成功后写入 disabledOverrides；应用列表读取同样口径，返回即见状态更新
        isDisabled = disabledOverrides[a.pkg] ?: a.isDisabled,
        bgCalls = (a.bgCalls * factor(range)).toInt(),
    )
    override suspend fun home(range: Range, now: Instant): HomeOverview {
        val rows = apps.map { rowOf(it, range) }
        val total = rows.sumOf { it.usageMs }
        val top5 = rows.sortedByDescending { it.usageMs }.take(5)
            .map { TopRow(it.pkg, it.label, it.usageMs) }
        val risk = rows.filter { it.score >= 60 }
        val fromMs = range.start(now, java.time.ZoneId.systemDefault()).toEpochMilli()
        return HomeOverview(
            rangeLabel = range.label,
            totalUsageMs = total,
            appCount = rows.size,
            // 与记录页「共 N 条记录」同口径：eventLogCount（权限 + 网络 + 异常 全类型），同时间范围枚举
            permissionCalls = eventLogCount(null, fromMs, now.toEpochMilli(), null),
            backgroundCalls = 12,
            riskAppCount = risk.size,
            maxRiskScore = risk.maxOfOrNull { it.score } ?: 0,
            top5 = top5,
            recentAbnormal = abnormal.take(3),
            hourly = intArrayOf(2, 1, 0, 0, 0, 0, 0, 4, 6, 9, 11, 8, 10, 7, 12, 9, 8, 6, 5, 3, 2, 1, 1, 0),
        )
    }
    override suspend fun apps(range: Range, sort: AppSort, riskOnly: Boolean, query: String, now: Instant): List<AppRow> {
        var rows = apps.map { rowOf(it, range) }
        if (riskOnly) rows = rows.filter { it.score >= 60 }
        if (query.isNotBlank()) rows = rows.filter { it.label.contains(query) || it.pkg.contains(query) }
        return when (sort) {
            AppSort.USAGE -> rows.sortedByDescending { it.usageMs }
            AppSort.RISK -> rows.sortedByDescending { it.score }
            AppSort.NAME -> rows.sortedBy { it.label }
        }
    }
    override suspend fun allApps(range: Range, now: Instant): List<AppRow> {
        val user = apps.map { rowOf(it, range) }
        val system = listOf(
            AppRow("com.android.settings", "系统设置", 0, 0, 0, RiskLevel.NORMAL, installer = null, isSystem = true, source = AppSource.SYSTEM_PREINSTALLED),
            AppRow("com.android.browser", "浏览器", 5_400_000L, 4, 10, RiskLevel.NORMAL, installer = null, isSystem = true, source = AppSource.SYSTEM_PREINSTALLED),
            AppRow("com.android.calendar", "日历", 1_800_000L, 3, 10, RiskLevel.ATTENTION, installer = null, isSystem = true, source = AppSource.SYSTEM_PREINSTALLED),
            AppRow("com.xiaomi.shop", "小米商城", 3_600_000L, 2, 0, RiskLevel.NORMAL, installer = "com.xiaomi.market", isSystem = false, source = AppSource.APP_STORE),
        )
        return user + system
    }
    override suspend fun disabledAppPkgs(pkgs: List<String>): Set<String> =
        pkgs.filter { disabledOverrides[it] == true || it == "com.android.notes" }.toSet()
    override suspend fun uninstalledApps(range: Range, now: Instant): List<AppRow> {
        val installed = allApps(range, now).map { it.pkg }.toSet()
        val from = range.start(now, java.time.ZoneId.systemDefault()).toEpochMilli()
        return eventPkgs(from, now.toEpochMilli(), null)
            .filter { com.usageguard.ui.common.AppLabel.isPackageName(it) && it !in installed }
            .map { pkg ->
                AppRow(pkg, pkg, 0L, 0, 0, RiskLevel.NORMAL, source = AppSource.SIDELOADED)
            }
    }
    override suspend fun permissionRecords(range: Range, now: Instant): List<PermissionRecordRow> =
        permissionRecords.sortedByDescending { it.timestamp }
    override suspend fun abnormalRecords(range: Range, now: Instant): List<AbnormalRow> =
        abnormal.sortedByDescending { it.timestamp }
    private val netRecords = listOf(
        NetRecordRow("com.tencent.mm", "微信", "140.82.121.6", 443, "tcp", nowMs() - 1_200_000, nowMs() - 800_000, true),
        NetRecordRow("com.ss.android.ugc.aweme", "抖音", "104.21.44.201", 443, "tcp", nowMs() - 3_000_000, nowMs() - 2_100_000, true),
        NetRecordRow("com.unknown.app", "某陌生App", "45.155.205.233", 8443, "tcp", nowMs() - 4_000_000, nowMs() - 200_000, false),
        NetRecordRow("system:1000", "系统进程", "8.8.8.8", 53, "udp", nowMs() - 5_500_000, nowMs() - 4_900_000, false),
        NetRecordRow("com.eg.android.AlipayGphone", "支付宝", "110.242.68.66", 443, "tcp", nowMs() - 8_000_000, nowMs() - 6_600_000, true),
        NetRecordRow("com.someone.cloudalbum", "某云相册", "47.98.201.88", 443, "tcp", nowMs() - 12_000_000, nowMs() - 9_500_000, false),
        NetRecordRow("com.tencent.mm", "微信", "157.240.10.1", 443, "tcp", nowMs() - 15_000_000, nowMs() - 13_800_000, true, tracker = "Meta（脸书）"),
        NetRecordRow("com.unknown.app", "某陌生App", "142.250.0.1", 443, "tcp", nowMs() - 20_000_000, nowMs() - 18_000_000, false, tracker = "Google 数据平台"),
    )
    override suspend fun netRecords(range: Range, now: Instant): List<NetRecordRow> =
        netRecords.sortedByDescending { it.startTime }
    override suspend fun detail(pkg: String, range: Range, now: Instant): AppDetail? {
        val a = apps.firstOrNull { it.pkg == pkg } ?: return null
        val trend = listOf(18, 30, 12, 42, 8, 55, 20).mapIndexed { i, v ->
            TrendPoint("日${i + 1}", v * 60_000L * factor(range))
        }
        val breakdown = if (a.score >= 40) {
            listOf(PermCount("定位", 1, 3), PermCount("麦克风", 0, 2), PermCount("通讯录", 1, 1))
        } else {
            listOf(PermCount("定位", 3, 0), PermCount("麦克风", 1, 0))
        }
        val bill = if (a.score == 81) {
            listOf(
                RiskBillItem("后台调用定位", 3, 45, emptyList()),
                RiskBillItem("后台调用通讯录", 1, 12, emptyList()),
                RiskBillItem("深夜调用麦克风", 2, 20, emptyList()),
                RiskBillItem("申请非常用权限(短信)", 1, 5, emptyList()),
            )
        } else {
            listOf(
                RiskBillItem("基础使用", 0, 60, emptyList()),
                RiskBillItem("后台敏感调用", breakdown.sumOf { it.background }, breakdown.sumOf { it.background } * 15, emptyList()),
            )
        }
        return AppDetail(
            pkg = a.pkg, label = a.label,
            score = a.score, level = RiskLevel.of(a.score),
            usageMs = usageMs(range, a.usageMin), launches = a.launches, sensitiveCalls = breakdown.sumOf { it.foreground + it.background },
            trend = trend, permBreakdown = breakdown,
            behaviorBreakdown = listOf(
                PermCount("定位", 3, 1), PermCount("麦克风", 0, 2), PermCount("通讯录", 1, 1),
            ),
            abnormal = abnormal.filter { it.pkg == pkg },
            bill = bill,
        )
    }
    override suspend fun permissionGrants(): List<PermGrantRow> = listOf(
        PermGrantRow("com.tencent.mm", "微信", listOf("定位", "相机", "麦克风", "通讯录", "短信")),
        PermGrantRow("com.eg.android.AlipayGphone", "支付宝", listOf("定位", "相机", "存储", "身体传感器")),
        PermGrantRow("com.someone.cloudalbum", "某云相册", listOf("相机", "定位", "照片和视频", "存储")),
        PermGrantRow("com.unknown.app", "某陌生App", listOf("定位", "短信", "通话记录")),
    )
    override suspend fun refresh(): SyncResult = SyncResult.Success(0)
    override suspend fun syncInfo(): SyncInfo =
        SyncInfo(null, 6, 5, 0)
    override suspend fun attentionHeatmap(now: Instant): List<HeatmapRow> = listOf(
        HeatmapRow("com.junk.cleaner", "清理大师", intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 3, 2, 4, 1, 0, 0, 2, 3, 1, 0, 0, 0, 0, 0, 0, 0)),
        HeatmapRow("com.unknown.app", "某陌生App", intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 2, 1, 3, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)),
        HeatmapRow("com.qq", "QQ", intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 2, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0)),
    )
    override suspend fun attentionHour(hour: Int, now: Instant): List<AttentionHourRow> = when (hour) {
        10 -> listOf(
            AttentionHourRow("com.junk.cleaner", "清理大师", 2),
            AttentionHourRow("com.unknown.app", "某陌生App", 1),
        )
        11 -> listOf(
            AttentionHourRow("com.junk.cleaner", "清理大师", 4),
            AttentionHourRow("com.qq", "QQ", 1),
        )
        else -> emptyList()
    }
    override suspend fun weeklyReport(now: Instant): WeeklyReport = WeeklyReport(
        from = nowMs() - 7 * 86_400_000L,
        to = nowMs(),
        eventCount = 342,
        backgroundCount = 41,
        abnormalCount = 3,
        riskApps = 2,
        avgRisk = 24,
        topApps = listOf(
            TopRow("com.tencent.mm", "微信", 96),
            TopRow("com.unknown.app", "某陌生App", 84),
            TopRow("com.ss.android.ugc.aweme", "抖音", 52),
            TopRow("com.someone.cloudalbum", "某云相册", 41),
            TopRow("com.cleaner.master", "清理大师", 13),
        ),
        topAbnormal = listOf(
            TopRow("com.unknown.app", "某陌生App", 2),
            TopRow("com.someone.cloudalbum", "某云相册", 1),
        ),
    )
    override suspend fun nightReport(now: Instant): NightReport = NightReport(
        from = nowMs() - 8 * 3_600_000L,
        to = nowMs(),
        eventCount = 18,
        topApps = listOf(
            TopRow("com.unknown.app", "某陌生App", 7),
            TopRow("com.someone.cloudalbum", "某云相册", 4),
            TopRow("com.cleaner.master", "清理大师", 3),
        ),
    )
    // ---- v1.4.0 批次 1：Mock 演示数据 ----
    /** 停用/启用覆盖（AppDetailScreen 管理测试用；manageApp 成功后写入，appProfile/appRuntimeInfo 读取）。 */
    private val disabledOverrides = mutableMapOf<String, Boolean>()
    override suspend fun appRiskOf(pkg: String, range: Range, now: Instant): RiskScoreRow? {
        val a = apps.firstOrNull { it.pkg == pkg } ?: return null
        return RiskScoreRow(a.score, RiskLevel.of(a.score))
    }
    override suspend fun appProfile(pkg: String): AppProfileRow? {
        val row = allApps(Range.TODAY).firstOrNull { it.pkg == pkg } ?: return null
        return AppProfileRow(
            pkg = row.pkg, label = row.label, versionName = "8.0.30", versionCode = 884,
            targetSdk = 33, minSdk = 26,
            installedAt = nowMs() - 90L * 86_400_000L, updatedAt = nowMs() - 30L * 86_400_000L,
            apkBytes = 183_000_000L, installer = "com.xiaomi.market",
            preinstalled = row.source == AppSource.SYSTEM_PREINSTALLED,
            disabled = disabledOverrides[pkg] ?: row.isDisabled, suspended = false, installed = true,
            nativeLibs = listOf("arm64-v8a"),
            requestedPermissions = listOf(
                "android.permission.ACCESS_FINE_LOCATION", "android.permission.CAMERA",
                "android.permission.RECORD_AUDIO", "android.permission.READ_CONTACTS",
            ),
            source = row.source ?: AppSource.OTHER,
        )
    }
    override suspend fun appArchive(pkg: String): AppArchiveRow? {
        val row = allApps(Range.TODAY).firstOrNull { it.pkg == pkg } ?: return null
        val label = row.label
        val t = nowMs()
        return AppArchiveRow(
            label = label,
            versionName = "2.10.4",
            versionCode = 309,
            targetSdk = 36,
            minSdk = 24,
            installedAt = Instant.ofEpochMilli(t - 13L * 86_400_000L),
            updatedAt = Instant.ofEpochMilli(t - 5L * 86_400_000L),
            sourceLabel = "应用商店",
            sourcePkg = "com.xiaomi.market",
            apkBytes = 23L * 1024 * 1024,
            storageTotal = 108L * 1024 * 1024,
            storageApp = 85L * 1024 * 1024,
            storageData = 23L * 1024 * 1024,
            storageCache = 397L * 1024,
            usesCleartext = false,
            sha256 = "A3:2E:8F:41:7B:0C:D9:5E:12:90:66:CC:3A:8B:47:21:DD:5F:AA:B3:7E:08:4C:9F:51:33:6B:F0:1E:85:4A:7D",
            nativeLibs = listOf("libEncryptorP.so" to "arm64-v8a", "libcore.so" to "arm64-v8a"),
            activities = listOf(ComponentRow("${pkg}.MainActivity", exported = true, enabled = true)),
            services = listOf(ComponentRow("${pkg}.DataSyncService", exported = true, enabled = true)),
            receivers = listOf(
                ComponentRow("${pkg}.BootReceiver", exported = false, enabled = true, bootReceiver = true),
                ComponentRow("${pkg}.UpdateReceiver", exported = true, enabled = true),
            ),
            providers = listOf(ComponentRow("${pkg}.FileProvider", exported = true, enabled = true)),
            sourceDir = "/data/app/~~abc/${pkg}/base.apk",
            dataDir = "/data/user/0/$pkg",
            externalDir = "/storage/emulated/0/Android/data/$pkg",
        )
    }
    override suspend fun manageApp(pkg: String, action: String): Boolean {
        when (action) {
            "disable" -> disabledOverrides[pkg] = true
            "enable" -> disabledOverrides[pkg] = false
        }
        return true
    }
    override suspend fun backupApp(pkg: String): BackupRow? =
        apps.firstOrNull { it.pkg == pkg }?.let { a ->
            BackupRow(a.pkg, a.label, nowMs(), 183_000_000L, 1)
        }
    override suspend fun backups(): List<BackupRow> = listOf(
        BackupRow("com.tencent.mm", "微信", nowMs() - 2 * 3_600_000L, 183_000_000L, 1),
        BackupRow("com.eg.android.AlipayGphone", "支付宝", nowMs() - 26 * 3_600_000L, 112_000_000L, 1),
    )
    override suspend fun restoreBackup(pkg: String): Boolean = true
    override suspend fun deleteBackup(pkg: String): Boolean = true
    override suspend fun eventLog(pkg: String?, offset: Int, limit: Int): List<EventLogRow> {
        val all = listOf(
            EventLogRow("permission", nowMs() - 60_000L, "com.tencent.mm", "微信", "FINE_LOCATION", "定位访问", true),
            EventLogRow("network", nowMs() - 3 * 60_000L, "com.tencent.mm", "微信", "tcp", "140.82.121.6:443", true),
            EventLogRow("abnormal", nowMs() - 5 * 60_000L, "com.someone.cloudalbum", "某云相册", null, "后台调用 · 深夜", false),
            EventLogRow("permission", nowMs() - 9 * 60_000L, "com.eg.android.AlipayGphone", "支付宝", "RECORD_AUDIO", "麦克风访问", false),
            EventLogRow("network", nowMs() - 12 * 60_000L, "com.eg.android.AlipayGphone", "支付宝", "tcp", "110.242.68.66:443", false),
            EventLogRow("permission", nowMs() - 15 * 60_000L, "com.tencent.mm", "微信", "READ_CONTACTS", "通讯录访问", true),
        ).filter { pkg == null || it.pkg == pkg }
        return all.drop(offset).take(limit)
    }
    /** 2C：确定性演示事件集（相对 nowMs()，含 ≤60s 簇/跨小时/后台行，支撑卡片流与合并展示）。 */
    private fun mockEvents(): List<EventLogRow> {
        val now = nowMs()
        return listOf(
            // 微信 RECORD_AUDIO 连续 3 条（间隔 ≤60s，同小时，应合并为 ×3）
            EventLogRow("permission", now - 5_000L, "com.tencent.mm", "微信", "RECORD_AUDIO", "麦克风访问", true),
            EventLogRow("permission", now - 30_000L, "com.tencent.mm", "微信", "RECORD_AUDIO", "麦克风访问", true),
            EventLogRow("permission", now - 90_000L, "com.tencent.mm", "微信", "RECORD_AUDIO", "麦克风访问", true),
            EventLogRow("network", now - 3 * 60_000L, "com.tencent.mm", "微信", "tcp", "140.82.121.6:443", true),
            EventLogRow("abnormal", now - 5 * 60_000L, "com.someone.cloudalbum", "某云相册", null, "后台调用 · 深夜", false),
            EventLogRow("permission", now - 2 * 3_600_000L - 60_000L, "com.eg.android.AlipayGphone", "支付宝", "RECORD_AUDIO", "麦克风访问", false),
            EventLogRow("network", now - 2 * 3_600_000L, "com.eg.android.AlipayGphone", "支付宝", "tcp", "110.242.68.66:443", false),
            EventLogRow("permission", now - 26 * 3_600_000L, "com.tencent.mm", "微信", "READ_CONTACTS", "通讯录访问", true),
            EventLogRow("permission", now - 26 * 3_600_000L + 30_000L, "com.tencent.mm", "微信", "READ_CONTACTS", "通讯录访问", true),
        )
    }
    override suspend fun eventLogRange(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?, offset: Int, limit: Int): List<EventLogRow> =
        mockEvents()
            .filter { (pkg == null || it.pkg == pkg) && it.ts in fromMs..toMs && (foreground == null || it.foreground == foreground) }
            .sortedByDescending { it.ts }
            .drop(offset)
            .take(limit)
    override suspend fun eventLogCount(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?): Int =
        mockEvents()
            .filter { (pkg == null || it.pkg == pkg) && it.ts in fromMs..toMs && (foreground == null || it.foreground == foreground) }
            .size
    override suspend fun eventRows(pkg: String, type: String, fromMs: Long, toMs: Long): List<EventLogRow> =
        mockEvents().filter { it.pkg == pkg && it.type == type && it.ts in fromMs..toMs }
    override suspend fun appRuntimeInfo(pkg: String): AppRuntimeInfo =
        if (pkg.startsWith("com.") || pkg.startsWith("tv.") || pkg.startsWith("local.")) {
            AppRuntimeInfo(uid = 10_123, enabled = !(disabledOverrides[pkg] ?: false), suspended = false)
        } else {
            AppRuntimeInfo(uid = null, enabled = null, suspended = null)
        }
    override suspend fun eventPkgs(fromMs: Long, toMs: Long, foreground: Boolean?): List<String> =
        (mockEvents()
            .filter { it.ts in fromMs..toMs && (foreground == null || it.foreground == foreground) }
            .map { it.pkg } + listOf("com.removed.app"))
            .distinct()
    override suspend fun permissionEventRows(pkg: String?, fromMs: Long, toMs: Long, foreground: Boolean?): List<EventLogRow> =
        mockEvents()
            .filter { it.type == "permission" && (pkg == null || it.pkg == pkg) && it.ts in fromMs..toMs && (foreground == null || it.foreground == foreground) }
            .sortedByDescending { it.ts }
    override suspend fun riskTrend(pkg: String, now: Instant): List<RiskTrendPoint> {
        // 演示：微信 12 周分数波动（每周一 00:00，用 now 向前推）
        val zone = java.time.ZoneId.systemDefault()
        val today = now.atZone(zone).toLocalDate()
        val monday = today.with(java.time.DayOfWeek.MONDAY)
        val scores = listOf(38, 52, 41, 63, 47, 55, 72, 49, 58, 66, 51, 76)
        return scores.mapIndexed { i, s ->
            val ws = monday.minusWeeks(11L - i)
            RiskTrendPoint(
                weekStart = ws.atStartOfDay(zone).toInstant().toEpochMilli(),
                label = ws.format(java.time.format.DateTimeFormatter.ofPattern("MM-dd")),
                score = if (pkg == "com.tencent.mm") s else 0,
            )
        }
    }
    override suspend fun dailyUsage(range: Range, now: Instant): List<TrendPoint> {
        if (range == Range.TODAY) return emptyList()
        // 演示：本周 7 天 / 本月 30 天使用时长（分钟级波动）
        val days = if (range == Range.WEEK) 7 else 30
        val zone = java.time.ZoneId.systemDefault()
        val start = if (range == Range.WEEK) {
            now.atZone(zone).toLocalDate().with(java.time.DayOfWeek.MONDAY)
        } else {
            now.atZone(zone).toLocalDate().withDayOfMonth(1)
        }
        val fmt = java.time.format.DateTimeFormatter.ofPattern(if (range == Range.WEEK) "MM-dd" else "dd")
        val base = listOf(2, 5, 3, 7, 4, 6, 5, 3, 8, 4, 6, 2, 5, 7, 3, 6, 4, 5, 8, 3, 6, 4, 7, 5, 3, 6, 4, 5, 7, 3)
        return (0 until days).map { i ->
            TrendPoint(start.plusDays(i.toLong()).format(fmt), base[i % base.size] * 3_600_000L * factor(range))
        }
    }
    override suspend fun usageByHour(now: Instant): List<Int> {
        // 演示：今天 0-5 时与 8-11 时、18-22 时有前台使用
        val out = MutableList(24) { 0 }
        listOf(0 to 35, 1 to 12, 2 to 8, 8 to 45, 9 to 60, 10 to 38, 11 to 22, 18 to 55, 19 to 90, 20 to 65, 21 to 30, 22 to 15)
            .forEach { (h, m) -> out[h] = m }
        return out
    }
    // ---- 第二批：使用统计 Mock（屏幕/后台口径） ----
    private fun hourArray(vararg pairs: Pair<Int, Int>): IntArray {
        val out = IntArray(24)
        pairs.forEach { (h, v) -> out[h] = v }
        return out
    }
    private fun usageAppRows(range: Range) = apps.map { a ->
        UsageAppRow(a.pkg, a.label, usageMs(range, a.usageMin), (a.launches * factor(range)).toInt())
    }.sortedByDescending { it.usageMs }
    private fun bgAppRows(range: Range) = listOf(
        BgAppRow("com.cleaner.master", "清理大师", 4 * factor(range).toInt()),
        BgAppRow("com.unknown.app", "某陌生App", 3 * factor(range).toInt()),
        BgAppRow("com.qq", "QQ", 2 * factor(range).toInt()),
        BgAppRow("com.someone.cloudalbum", "某云相册", 1 * factor(range).toInt()),
        BgAppRow("com.tencent.mm", "微信", 1 * factor(range).toInt()),
    ).sortedByDescending { it.bgCalls }
    override suspend fun usageDaysBetween(from: String, to: String, now: Instant): List<UsageDay> {
        val fmt = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE
        val start = java.time.LocalDate.parse(from)
        val end = java.time.LocalDate.parse(to)
        val today = now.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val totalMin = apps.sumOf { it.usageMin }
        val base = listOf(120, 90, 105, 85, 135, 95, 110, 75, 125, 88, 98, 132, 92, 118, 84, 108, 96, 128, 82, 116, 100, 122, 78, 130, 94, 112, 86, 124, 102, 88)
        val days = java.time.temporal.ChronoUnit.DAYS.between(start, end).toInt()
        return (0..days).map { off ->
            val day = start.plusDays(off.toLong())
            val value = if (day == today) totalMin else base[off % base.size]
            UsageDay(day.format(fmt), value * 60_000L, 20 + (off % 7))
        }
    }
    override suspend fun usageAppsBetween(from: String, to: String, now: Instant): List<UsageAppRow> =
        usageAppRows(Range.TODAY)
    override suspend fun usageByHourOf(date: String, now: Instant): List<Int> {
        val today = now.atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        if (date != today) {
            val out = MutableList(24) { 0 }
            listOf(9 to 25, 12 to 18, 20 to 30).forEach { (h, m) -> out[h] = m }
            return out
        }
        return usageByHour(now)
    }
    override suspend fun appUsageByHourOf(pkg: String, date: String, now: Instant): List<Int> {
        val a = apps.firstOrNull { it.pkg == pkg } ?: return MutableList(24) { 0 }
        val out = MutableList(24) { 0 }
        // 演示：把该应用当日总时长分布到 3 个时段（上午/午后/晚间）
        listOf(9 to a.usageMin / 4, 14 to a.usageMin / 3, 20 to (a.usageMin - a.usageMin / 4 - a.usageMin / 3))
            .forEach { (h, m) -> out[h] = m.coerceAtLeast(0) }
        return out
    }
    override suspend fun usageByHourOfCategory(cat: FunctionalCategory, date: String, now: Instant): List<Int> =
        if (cat == FunctionalCategory.SOCIAL)
            listOf(0, 0, 0, 0, 0, 0, 0, 0, 35, 12, 8, 0, 0, 0, 5, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        else MutableList(24) { 0 }
    override suspend fun bgCallsByHourOfCategory(cat: FunctionalCategory, date: String, now: Instant): IntArray =
        if (cat == FunctionalCategory.TOOL) hourArray(9 to 2, 10 to 1, 20 to 1) else IntArray(24)
    override suspend fun bgCallsByHourOfApp(pkg: String, date: String, now: Instant): IntArray =
        if (pkg == "com.cleaner.master") hourArray(9 to 2, 10 to 1, 20 to 1) else IntArray(24)
    override suspend fun appSensitiveCallsBetween(pkg: String, from: String, to: String, now: Instant): Int = 8
    override suspend fun bgCallDaysBetween(from: String, to: String, now: Instant): List<BgCallDay> {
        val fmt = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE
        val start = java.time.LocalDate.parse(from)
        val end = java.time.LocalDate.parse(to)
        val today = now.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val base = listOf(9, 12, 7, 11, 8, 14, 6, 10, 13, 5, 9, 12, 8, 11, 7, 10, 6, 13, 9, 8, 12, 7, 10, 5, 11, 8, 9, 6, 12, 7)
        val days = java.time.temporal.ChronoUnit.DAYS.between(start, end).toInt()
        return (0..days).map { off ->
            val day = start.plusDays(off.toLong())
            val v = if (day == today) 12 else base[off % base.size]
            BgCallDay(day.format(fmt), v)
        }
    }
    override suspend fun bgCallsByHourOf(date: String, now: Instant): IntArray =
        hourArray(0 to 1, 1 to 2, 8 to 3, 9 to 5, 10 to 4, 11 to 2, 14 to 3, 15 to 4, 16 to 2, 19 to 3, 20 to 4, 21 to 2, 22 to 1)
    override suspend fun bgAppsBetween(from: String, to: String, now: Instant): List<BgAppRow> =
        bgAppRows(Range.TODAY)
    override suspend fun bgSensitiveCallsBetween(from: String, to: String, now: Instant): Int = 5
    override suspend fun counterDay(date: String): CounterDay {
        val today = java.time.LocalDate.now().toString()
        return if (date == today) {
            CounterDay(
                date = date, screenOn = 6, screenOff = 5, unlock = 8,
                firstScreenOnAt = nowMs() - 11 * 3_600_000L,
                firstUnlockAt = nowMs() - 10 * 3_600_000L + 120_000L,
            )
        } else {
            CounterDay(date, 0, 0, 0, 0L, 0L)
        }
    }
    override suspend fun unlockByHourOf(date: String, now: Instant): IntArray =
        hourArray(0 to 1, 2 to 2, 7 to 3, 8 to 2, 12 to 1, 18 to 1, 20 to 2, 22 to 1)
    override suspend fun notificationCountsBetween(from: String, to: String, now: Instant): List<NotificationCountRow> = listOf(
        NotificationCountRow("com.tencent.mm", "微信", 3),
        NotificationCountRow("com.ss.android.ugc.aweme", "抖音", 2),
        NotificationCountRow("com.eg.android.AlipayGphone", "支付宝", 1),
    )
    override suspend fun usageLimit(pkg: String): UsageLimitConfig = usageLimits[pkg] ?: UsageLimitConfig()
    override suspend fun setUsageLimit(pkg: String, config: UsageLimitConfig): Boolean {
        usageLimits[pkg] = config
        return true
    }
    // ---- 第三批：电池统计 Mock ----
    override suspend fun batteryDaysBetween(from: String, to: String, now: Instant): List<BatteryDayRow> {
        val fmt = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE
        val start = java.time.LocalDate.parse(from)
        val end = java.time.LocalDate.parse(to)
        val today = now.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        // 演示：今天 34%、昨天 32%、更早 [null(缺快照), 30, 28, 35, 26]（索引 0 = 今天）
        val drains = listOf(34, 32, null, 30, 28, 35, 26)
        val days = java.time.temporal.ChronoUnit.DAYS.between(start, end).toInt()
        return (0..days).mapNotNull { off ->
            val day = start.plusDays(off.toLong())
            if (day > today || day.isBefore(today.minusDays(6))) return@mapNotNull null
            val v = drains[(java.time.temporal.ChronoUnit.DAYS.between(day, today)).toInt()]
            BatteryDayRow(
                dayId = day.format(fmt),
                drainPercent = v,
                estimated = false,
                snapshotCount = if (v == null) 0 else 24,
                chargeTransitions = if (day == today) 1 else 0,
                firstLevel = if (v == null) null else 60,
                lastLevel = if (v == null) null else if (day == today) 45 else 38,
            )
        }
    }
    override suspend fun currentBatteryState(now: Instant): BatteryStateRow =
        BatteryStateRow(
            level = 78,
            charging = true,
            plugType = 1,
            lastFullChargeAt = null,
            capacityMah = null,
        )
    override suspend fun batteryHourRows(dayId: String, now: Instant): List<BatteryMath.HourDrain> {
        val today = now.atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        return if (dayId != today) {
            (0 until 24).map { BatteryMath.HourDrain(it, null, false, false) }
        } else {
            (0 until 24).map { h ->
                when {
                    h in 1..5 -> BatteryMath.HourDrain(h, 2, false, true)
                    h in 8..11 -> BatteryMath.HourDrain(h, 3, false, true)
                    h in 18..21 -> BatteryMath.HourDrain(h, 4, false, true)
                    h == 12 -> BatteryMath.HourDrain(h, null, true, true)
                    else -> BatteryMath.HourDrain(h, null, false, false)
                }
            }
        }
    }
    override suspend fun batteryAppsBetween(dayId: String, now: Instant): List<BatteryAppRow> {
        val today = now.atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        return listOf(
            BatteryAppRow("com.tencent.mm", "微信", 420L, 12, fgMs = 4 * 3_600_000L, bgMs = 5 * 3_600_000L, wakeLockCount = 3, wakeLockMs = 12 * 60_000L, sysTotalMah = 890L, sysTotalPercent = 26),
            BatteryAppRow("com.ss.android.ugc.aweme", "抖音", 310L, 9, fgMs = 3 * 3_600_000L, bgMs = 2 * 3_600_000L, wakeLockCount = 2, wakeLockMs = 8 * 60_000L, sysTotalMah = 640L, sysTotalPercent = 18),
            BatteryAppRow("com.unknown.app", "某陌生App", null, null, fgMs = 1 * 3_600_000L, bgMs = null, sysTotalMah = 380L, sysTotalPercent = 11),
            BatteryAppRow("com.eg.android.AlipayGphone", "支付宝", 150L, 4, fgMs = 2 * 3_600_000L, bgMs = 1 * 3_600_000L, sysTotalMah = 260L, sysTotalPercent = 8),
        ).map { if (dayId == today) it else it.copy(totalMah = null, totalPercent = null) }
    }
    override suspend fun appPowerUsage(now: Instant): List<BatteryAppRow> = listOf(
        BatteryAppRow("com.tencent.mm", "微信", 420L, 12, fgMs = 4 * 3_600_000L, bgMs = 5 * 3_600_000L, wakeLockCount = 3, wakeLockMs = 12 * 60_000L, sysTotalMah = 890L, sysTotalPercent = 26),
        BatteryAppRow("com.ss.android.ugc.aweme", "抖音", 310L, 9, fgMs = 3 * 3_600_000L, bgMs = 2 * 3_600_000L, wakeLockCount = 2, wakeLockMs = 8 * 60_000L, sysTotalMah = 640L, sysTotalPercent = 18),
        BatteryAppRow("com.unknown.app", "某陌生App", null, null, fgMs = 1 * 3_600_000L, bgMs = null, sysTotalMah = 380L, sysTotalPercent = 11),
        BatteryAppRow("com.eg.android.AlipayGphone", "支付宝", 150L, 4, fgMs = 2 * 3_600_000L, bgMs = 1 * 3_600_000L, sysTotalMah = 260L, sysTotalPercent = 8),
    )
    override suspend fun powerCaliber(): String = "full"
    override suspend fun setPowerCaliber(c: String): Boolean = true
    override suspend fun powerCaliberInfo(now: Instant): PowerCaliberInfo =
        PowerCaliberInfo(caliber = "full", lastFullChargeAt = now.toEpochMilli() - 6 * 3_600_000L, lastUnplugAt = null)
    override suspend fun powerRawBase(now: Instant): PowerRawBase? = PowerRawBase(
        raw = mapOf("10436" to 420.0, "10310" to 310.0, "10150" to 150.0),
        base = emptyMap(),
        armed = false,
        plugged = false,
        uidPkgs = mapOf(
            10436 to listOf("com.tencent.mm"),
            10310 to listOf("com.ss.android.ugc.aweme"),
            10150 to listOf("com.eg.android.AlipayGphone"),
        ),
        labels = mapOf(
            "com.tencent.mm" to "微信",
            "com.ss.android.ugc.aweme" to "抖音",
            "com.eg.android.AlipayGphone" to "支付宝",
        ),
        foreground = mapOf(
            "com.tencent.mm" to 2L * 3_600_000L,
            "com.ss.android.ugc.aweme" to 90L * 60_000L,
            "com.eg.android.AlipayGphone" to 30L * 60_000L,
        ),
    )
    override suspend fun batteryAppDaysBetween(pkg: String, from: String, to: String, now: Instant): List<BatteryAppDayRow> {
        val fmt = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE
        val start = java.time.LocalDate.parse(from)
        val end = java.time.LocalDate.parse(to)
        val today = now.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val base = listOf(390L, 440L, 370L, 420L, 360L, 410L, 420L)
        val days = java.time.temporal.ChronoUnit.DAYS.between(start, end).toInt()
        return (0..days).mapNotNull { off ->
            val day = start.plusDays(off.toLong())
            if (day > today || day.isBefore(today.minusDays(6))) return@mapNotNull null
            BatteryAppDayRow(pkg, day.format(fmt), base[(java.time.temporal.ChronoUnit.DAYS.between(day, today)).toInt()])
        }
    }
    override suspend fun batteryHealth(now: Instant): BatteryHealth? = BatteryHealth(
        cycleCount = 42,
        chargeFullMah = 4_120_000L / 1000,
        chargeFullDesignMah = 4_500_000L / 1000,
        healthText = "Good",
        tempC = 31.5,
        voltageV = 4.12,
    )
    private val usageLimits = mutableMapOf<String, UsageLimitConfig>()
}
// 供 UI/测试引用的单例仓库；应用启动时经 AppGraph.init(context) 切换为真实实现
object AppGraph {
    var repository: UsageRepository = MockUsageRepository()
    var monitor: MonitorManager? = null
    /** 应用级只读系统查询入口（电池/档案等跨模块共用，通道顺序随监控方式动态选择）。 */
    var systemQuery: com.usageguard.data.source.SystemQuery? = null
    /** 应用级协程作用域（阶段二：亮屏/息屏/解锁与通知计数等后台记录任务共用）。 */
    val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )
    /** 真实仓库的 Room 库（Mock 阶段为 null）：供接收器/监听器直接写计数表。 */
    val database: com.usageguard.data.db.AppDatabase?
        get() = (repository as? RealUsageRepository)?.database
    fun init(context: Context) {
        // 先确保 monitor 存在（真实仓库的提醒/白名单策略依赖它）。
        if (monitor == null) {
            val manager = MonitorManager(context.applicationContext)
            monitor = manager
            manager.init()
        }
        if (systemQuery == null) {
            systemQuery = com.usageguard.data.source.SystemQuery(context.applicationContext)
        }
        val m = monitor
        if (repository !is RealUsageRepository) {
            repository = RealUsageRepository(
                context.applicationContext,
                alertPolicy = { pkg, score -> m?.shouldAlert(pkg, score) ?: true },
                abnormalEnabled = { m?.captureAbnormal ?: true },
                exclusions = { m?.exclusions() ?: emptySet() },
                advanced = { m?.isAdvancedMode ?: true },
                captureAccess = { m?.captureAccess ?: true },
                quietNow = { m?.inDndWindow() ?: false },
            )
        }
        // 事件落库接线（monitor 与 repository 都可能被重建，重复接线幂等）。
        m?.eventSink = { rows -> (repository as? RealUsageRepository)?.insertMonitorEvents(rows) }
        m?.netEventSink = { rows -> (repository as? RealUsageRepository)?.insertNetEvents(rows) }
    }
}
