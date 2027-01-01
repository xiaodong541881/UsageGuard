package com.usageguard.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "app_daily_usage", primaryKeys = ["pkg", "date"])
data class AppDailyUsage(
    val pkg: String,
    val date: String,          // yyyy-MM-dd（本地时区）
    val foregroundMs: Long,
    val launches: Int,
    /** 当日后台调用次数（UsageEvents 统计；阶段二新增，历史数据为 0）。 */
    val bgCalls: Int = 0,
    /** 当日后台使用毫秒（UsageStats 估算；null=未知/估算）。 */
    val bgMs: Long? = null,
)

@Entity(
    tableName = "permission_event",
    indices = [Index(value = ["pkg", "op", "timestamp", "foreground"], unique = true)]
)
data class PermissionEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pkg: String,
    val op: String,            // OPSTR 简写，如 FINE_LOCATION
    val timestamp: Long,
    val foreground: Boolean,
)

@Entity(tableName = "abnormal_event")
data class AbnormalEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pkg: String,
    val type: String,          // BACKGROUND / NIGHT / HIGH_FREQUENCY
    val timestamp: Long,
    val detail: String,
)

/**
 * 网络连接会话（探针 kind:"net" 事件）：某应用 uid 与某远端 IP:port 的一段连接。
 * 唯一索引 (pkg, remoteAddr, port, proto, startTime) + REPLACE：探针会以相同 start 多次
 * 补写同一会话（end/时长增长），REPLACE 保留最新 end，同时天然防重复插入。
 * 注：探针只报 uid 无 pkg，入库前由 app 侧解析（uid<10000 的系统进程标为 "system:<uid>"）。
 */
@Entity(
    tableName = "net_event",
    indices = [Index(value = ["pkg", "remoteAddr", "port", "proto", "startTime"], unique = true)]
)
data class NetEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pkg: String,
    val remoteAddr: String,
    val port: Int,
    val proto: String,         // tcp / udp
    val startTime: Long,
    val endTime: Long,
    val foreground: Boolean,   // 会话开始时该 uid 是否前台
)

@Entity(tableName = "risk_snapshot", primaryKeys = ["pkg", "date"])
data class RiskSnapshot(
    val pkg: String,
    val date: String,
    val score: Int,
    val level: String,
)

@Entity(tableName = "sync_state")
data class SyncStateRow(
    @PrimaryKey val key: String,
    val value: Long,
)

/**
 * 系统级/应用级按日计数（亮屏/息屏/解锁等）。复合主键 (date, type, pkg)：
 * 无包名的系统级事件统一用非空占位符 pkg="_system"（保证 NOT NULL、不产生主键空值/冲突）。
 */
@Entity(tableName = "daily_counter", primaryKeys = ["date", "type", "pkg"])
data class DailyCounter(
    val date: String,          // yyyy-MM-dd
    val type: String,          // screen_on / screen_off / unlock
    val pkg: String,           // 系统级计数统一用 "_system"
    val count: Int,
    @ColumnInfo(name = "first_ts")
    val firstTs: Long,         // 当日该事件首次发生时间（无则 0）
)

/** 电池状态快照（ACTION_BATTERY_CHANGED 逐次追加；充电/插电状态随行记录，供放电段算法判断）。 */
@Entity(tableName = "battery_snapshot")
data class BatterySnapshot(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "day_id")
    val dayId: String,         // yyyy-MM-dd（本地时区）
    @ColumnInfo(name = "hour_id")
    val hourId: Int,           // 0-23
    val ts: Long,
    val level: Int,            // 0-100（EXTRA_LEVEL / EXTRA_SCALE 换算）
    val charging: Boolean,     // 充电中 / 充满仍插电
    @ColumnInfo(name = "plug_type")
    val plugType: Int,         // EXTRA_PLUGGED（0=未插电 1=AC 2=USB 4=无线）
    /** 放电毫安时（严格保持毫安时口径；容量不可得时留 null=未知/估算，禁止写入百分比差值）。 */
    @ColumnInfo(name = "computed_mah")
    val computedMah: Long? = null,
)

/** 按应用每日电池估算（预留表：阶段二拿不到值留 null，供第三批电池统计填充）。 */
@Entity(
    tableName = "app_battery_snapshot",
    indices = [Index(value = ["day_id", "pkg"], unique = true)]
)
data class AppBatterySnapshot(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "day_id")
    val dayId: String,
    val pkg: String,
    @ColumnInfo(name = "fg_mah")
    val fgMah: Long? = null,
    @ColumnInfo(name = "bg_mah")
    val bgMah: Long? = null,
    @ColumnInfo(name = "total_mah")
    val totalMah: Long? = null,
)

/** 通知按日计数（隐私约束：仅日期/包名/次数/最近时间戳，绝不保存标题/正文/内容）。 */
@Entity(tableName = "notification_daily", primaryKeys = ["date", "pkg"])
data class NotificationDaily(
    val date: String,          // yyyy-MM-dd
    val pkg: String,
    val count: Int,
    @ColumnInfo(name = "last_seen_at")
    val lastSeenAt: Long,
)

/** 应用安装历史：记录曾安装过的包与卸载时间（用于「已卸载」列表在卸载后仍可追溯）。 */
@Entity(tableName = "app_install_history")
data class AppInstallHistory(
    @PrimaryKey val pkg: String,
    val label: String,
    val source: String? = null,
    @ColumnInfo(name = "installed_at") val installedAt: Long,
    @ColumnInfo(name = "uninstalled_at") val uninstalledAt: Long? = null,
    @ColumnInfo(name = "last_seen_at") val lastSeenAt: Long,
)

data class UsageAgg(
    val pkg: String,
    val foregroundMs: Long,
    val launches: Long,
)

/** v2.3.0 应用分类（预置 + 自定义，未分类为系统兜底项）。 */
@Entity(tableName = "app_category")
data class AppCategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    /** ARGB 颜色值。 */
    val color: Int,
    val isPreset: Boolean,
    val sortOrder: Int,
    val createdAt: Long,
)

/** 应用与分类的归属（pkg 主键，一个应用只属一个分类；source=USER / SYSTEM_AUTO / BUILTIN_AUTO）。 */
@Entity(tableName = "app_category_assignment")
data class AppCategoryAssignment(
    @PrimaryKey val pkg: String,
    val categoryId: Int,
    val source: String,
    val updatedAt: Long,
)

/** 安装 / 卸载 / 更新事件时间线（真实广播记录）。 */
@Entity(tableName = "install_event", indices = [Index(value = ["ts"])])
data class InstallEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pkg: String,
    val label: String,
    /** INSTALL / UNINSTALL / UPDATE */
    val type: String,
    val ts: Long,
    val source: String? = null,
    val versionName: String? = null,
)

/** 待机耗电监测记录（熄屏/手动开始，亮屏/手动结束）。 */
@Entity(tableName = "standby_record")
data class StandbyRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startAt: Long,
    val endAt: Long? = null,
    val startLevel: Int? = null,
    val endLevel: Int? = null,
    /** 1=自动（熄屏未充电触发），0=手动。 */
    val auto: Boolean = true,
    /** 开始时的逐 UID 耗电快照（JSON：uid → mAh；无 root/读取失败为 null）。 */
    val startSnapshot: String? = null,
    /** 结束时的逐 UID 耗电快照（JSON），与开始快照做差得到该时段各应用耗电。 */
    val endSnapshot: String? = null,
)

@Dao
interface UsageDao {
    @Upsert suspend fun upsertDailyUsage(rows: List<AppDailyUsage>)
    @Upsert suspend fun upsertDailyUsage(row: AppDailyUsage)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPermissionEvents(events: List<PermissionEvent>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAbnormalEvents(events: List<AbnormalEvent>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNetEvents(events: List<NetEvent>): List<Long>

    @Upsert suspend fun upsertRiskSnapshots(rows: List<RiskSnapshot>)
    @Upsert suspend fun upsertSyncState(row: SyncStateRow)

    @Query("SELECT value FROM sync_state WHERE key = :key")
    suspend fun syncValue(key: String): Long?

    @Query("SELECT pkg, SUM(foregroundMs) AS foregroundMs, SUM(launches) AS launches " +
        "FROM app_daily_usage WHERE date >= :from AND date <= :to GROUP BY pkg")
    suspend fun usageBetween(from: String, to: String): List<UsageAgg>

    @Query("SELECT * FROM permission_event WHERE timestamp >= :from AND timestamp <= :to ORDER BY timestamp")
    suspend fun permissionEventsBetween(from: Long, to: Long): List<PermissionEvent>

    @Query("SELECT * FROM abnormal_event WHERE timestamp >= :from AND timestamp <= :to ORDER BY timestamp DESC")
    suspend fun abnormalEventsBetween(from: Long, to: Long): List<AbnormalEvent>

    @Query("SELECT * FROM net_event WHERE startTime >= :from AND startTime <= :to ORDER BY startTime DESC")
    suspend fun netEventsBetween(from: Long, to: Long): List<NetEvent>

    // ---- 2C：窗口 + 包/前台过滤 + 分页/计数（统一卡片流懒加载） ----

    @Query("SELECT * FROM permission_event WHERE timestamp >= :from AND timestamp <= :to " +
        "AND (:pkg IS NULL OR pkg = :pkg) AND (:fg IS NULL OR foreground = :fg) " +
        "ORDER BY timestamp DESC LIMIT :limit OFFSET :offset")
    suspend fun permissionEventsPage(from: Long, to: Long, fg: Boolean?, pkg: String?, limit: Int, offset: Int): List<PermissionEvent>

    @Query("SELECT COUNT(*) FROM permission_event WHERE timestamp >= :from AND timestamp <= :to " +
        "AND (:pkg IS NULL OR pkg = :pkg) AND (:fg IS NULL OR foreground = :fg)")
    suspend fun permissionEventsCount(from: Long, to: Long, fg: Boolean?, pkg: String?): Long

    @Query("SELECT COUNT(*) FROM permission_event WHERE timestamp >= :from AND timestamp <= :to AND foreground = 0")
    suspend fun permissionEventsBackgroundCount(from: Long, to: Long): Long

    @Query("SELECT * FROM net_event WHERE startTime >= :from AND startTime <= :to " +
        "AND (:pkg IS NULL OR pkg = :pkg) AND (:fg IS NULL OR foreground = :fg) " +
        "ORDER BY startTime DESC LIMIT :limit OFFSET :offset")
    suspend fun netEventsPage(from: Long, to: Long, fg: Boolean?, pkg: String?, limit: Int, offset: Int): List<NetEvent>

    @Query("SELECT COUNT(*) FROM net_event WHERE startTime >= :from AND startTime <= :to " +
        "AND (:pkg IS NULL OR pkg = :pkg) AND (:fg IS NULL OR foreground = :fg)")
    suspend fun netEventsCount(from: Long, to: Long, fg: Boolean?, pkg: String?): Long

    @Query("SELECT COUNT(*) FROM abnormal_event WHERE timestamp >= :from AND timestamp <= :to " +
        "AND (:pkg IS NULL OR pkg = :pkg)")
    suspend fun abnormalEventsCount(from: Long, to: Long, pkg: String?): Long

    @Query("SELECT * FROM abnormal_event ORDER BY timestamp DESC")
    suspend fun allAbnormalEvents(): List<AbnormalEvent>

    @Query("DELETE FROM abnormal_event WHERE pkg = :pkg AND timestamp >= :from AND timestamp <= :to")
    suspend fun deleteAbnormalFor(pkg: String, from: Long, to: Long)

    @Query("DELETE FROM abnormal_event")
    suspend fun clearAbnormalEvents()

    @Query("DELETE FROM risk_snapshot")
    suspend fun clearRiskSnapshots()

    @Query("SELECT COUNT(*) FROM permission_event")
    suspend fun permissionEventCount(): Long

    @Query("SELECT MAX(timestamp) FROM permission_event")
    suspend fun latestPermissionEventTs(): Long?

    @Query("SELECT COUNT(*) FROM net_event")
    suspend fun netEventCount(): Long

    @Query("SELECT COUNT(*) FROM abnormal_event")
    suspend fun abnormalEventCount(): Long

    @Query("SELECT * FROM app_daily_usage ORDER BY date")
    suspend fun allDailyUsage(): List<AppDailyUsage>

    @Query("SELECT * FROM app_daily_usage WHERE date >= :from AND date <= :to ORDER BY pkg, date")
    suspend fun dailyUsageBetween(from: String, to: String): List<AppDailyUsage>

    /** 重算某个日期区间前清空旧行，避免系统已不再返回的应用（如误算的前一日应用）残留在列表里。 */
    @Query("DELETE FROM app_daily_usage WHERE date >= :from AND date <= :to")
    suspend fun deleteDailyUsageBetween(from: String, to: String)

    // ---- 数据保留策略与一键清空 ----

    @Query("DELETE FROM permission_event WHERE timestamp < :cutoff")
    suspend fun deletePermissionEventsOlderThan(cutoff: Long)

    @Query("DELETE FROM net_event WHERE startTime < :cutoff")
    suspend fun deleteNetEventsOlderThan(cutoff: Long)

    @Query("DELETE FROM abnormal_event WHERE timestamp < :cutoff")
    suspend fun deleteAbnormalEventsOlderThan(cutoff: Long)

    @Query("DELETE FROM app_daily_usage WHERE date < :cutoffDate")
    suspend fun deleteDailyUsageOlderThan(cutoffDate: String)

    @Query("DELETE FROM risk_snapshot WHERE date < :cutoffDate")
    suspend fun deleteRiskSnapshotsOlderThan(cutoffDate: String)

    @Query("DELETE FROM permission_event")
    suspend fun clearPermissionEvents()

    @Query("DELETE FROM app_daily_usage")
    suspend fun clearDailyUsage()


    @Query("DELETE FROM net_event")
    suspend fun clearNetEvents()

    // ---- 周报 / 深夜报告聚合 ----

    @Query("SELECT * FROM risk_snapshot WHERE date >= :from AND date <= :to ORDER BY score DESC")
    suspend fun riskSnapshotsBetween(from: String, to: String): List<RiskSnapshot>

    // ---- 阶段二：系统级/应用级按日计数（亮屏/息屏/解锁；通知） ----

    /** 原子累加 daily_counter：首次插入记 first_ts（INSERT OR IGNORE），之后仅累加 count。 */
    @Transaction
    suspend fun bumpDailyCounter(date: String, type: String, pkg: String, inc: Int = 1, ts: Long): Long {
        initDailyCounter(date, type, pkg, ts)
        incrementDailyCounter(date, type, pkg, inc)
        return 1L
    }

    @Query(
        "INSERT OR IGNORE INTO daily_counter (date, type, pkg, count, first_ts) " +
            "VALUES (:date, :type, :pkg, 0, :ts)"
    )
    suspend fun initDailyCounter(date: String, type: String, pkg: String, ts: Long)

    @Query(
        "UPDATE daily_counter SET count = count + :inc " +
            "WHERE date = :date AND type = :type AND pkg = :pkg"
    )
    suspend fun incrementDailyCounter(date: String, type: String, pkg: String, inc: Int)

    @Query("SELECT * FROM daily_counter WHERE date >= :from AND date <= :to ORDER BY date, type, pkg")
    suspend fun dailyCountersBetween(from: String, to: String): List<DailyCounter>

    @Query("DELETE FROM daily_counter WHERE date < :cutoffDate")
    suspend fun deleteDailyCounterOlderThan(cutoffDate: String)

    // ---- 阶段二：电池快照 ----

    @Insert suspend fun insertBatterySnapshots(snapshots: List<BatterySnapshot>)
    @Insert suspend fun insertBatterySnapshot(snapshot: BatterySnapshot): Long

    @Query("SELECT * FROM battery_snapshot WHERE day_id = :dayId ORDER BY ts")
    suspend fun batterySnapshotsOfDay(dayId: String): List<BatterySnapshot>

    @Query("SELECT * FROM battery_snapshot WHERE day_id = :dayId AND hour_id = :hourId ORDER BY ts")
    suspend fun batterySnapshotsOfHour(dayId: String, hourId: Int): List<BatterySnapshot>

    @Query("SELECT * FROM battery_snapshot WHERE day_id >= :from AND day_id <= :to ORDER BY day_id, ts")
    suspend fun batterySnapshotsBetween(from: String, to: String): List<BatterySnapshot>

    @Query("SELECT COUNT(*) FROM battery_snapshot WHERE day_id = :dayId")
    suspend fun batterySnapshotCount(dayId: String): Long

    @Query("DELETE FROM battery_snapshot WHERE day_id < :cutoffDate")
    suspend fun deleteBatterySnapshotsOlderThan(cutoffDate: String)

    @Query("DELETE FROM app_battery_snapshot WHERE day_id < :cutoffDate")
    suspend fun deleteAppBatterySnapshotsOlderThan(cutoffDate: String)

    /** 指定日全部应用电池估算（当日差值口径；按 total_mah 降序，null 排后）。 */
    @Query("SELECT * FROM app_battery_snapshot WHERE day_id = :dayId ORDER BY total_mah DESC")
    suspend fun appBatterySnapshotsOfDay(dayId: String): List<AppBatterySnapshot>

    /** 区间内某应用的逐日电池估算（按日期升序）。 */
    @Query("SELECT * FROM app_battery_snapshot WHERE day_id >= :from AND day_id <= :to ORDER BY day_id")
    suspend fun appBatterySnapshotsBetween(from: String, to: String): List<AppBatterySnapshot>

    /** 按应用每日电池估算 upsert（唯一索引 (day_id, pkg)；COALESCE 保留已有非空值）。 */
    @Query(
        "INSERT INTO app_battery_snapshot (day_id, pkg, fg_mah, bg_mah, total_mah) " +
            "VALUES (:dayId, :pkg, :fgMah, :bgMah, :totalMah) " +
            "ON CONFLICT(day_id, pkg) DO UPDATE SET " +
            "fg_mah = COALESCE(excluded.fg_mah, fg_mah), " +
            "bg_mah = COALESCE(excluded.bg_mah, bg_mah), " +
            "total_mah = COALESCE(excluded.total_mah, total_mah)"
    )
    suspend fun upsertAppBatterySnapshot(
        dayId: String, pkg: String, fgMah: Long?, bgMah: Long?, totalMah: Long?
    )

    // ---- 阶段二：通知计数 ----

    /** 原子累加 notification_daily：首次插入 0（INSERT OR IGNORE），之后 count+1 并刷新最近时间戳。 */
    @Transaction
    suspend fun bumpNotificationDaily(date: String, pkg: String, ts: Long) {
        initNotificationDaily(date, pkg, ts)
        incrementNotificationDaily(date, pkg, ts)
    }

    @Query(
        "INSERT OR IGNORE INTO notification_daily (date, pkg, count, last_seen_at) " +
            "VALUES (:date, :pkg, 0, :ts)"
    )
    suspend fun initNotificationDaily(date: String, pkg: String, ts: Long)

    @Query(
        "UPDATE notification_daily SET count = count + 1, last_seen_at = :ts " +
            "WHERE date = :date AND pkg = :pkg"
    )
    suspend fun incrementNotificationDaily(date: String, pkg: String, ts: Long)

    @Query("SELECT * FROM notification_daily WHERE date >= :from AND date <= :to ORDER BY date, pkg")
    suspend fun notificationCountsBetween(from: String, to: String): List<NotificationDaily>

    @Query("SELECT COALESCE(SUM(count), 0) FROM notification_daily WHERE date >= :from AND date <= :to")
    suspend fun notificationTotalBetween(from: String, to: String): Long

    @Query("DELETE FROM notification_daily WHERE date < :cutoffDate")
    suspend fun deleteNotificationDailyOlderThan(cutoffDate: String)

    // ---- 应用安装历史（已卸载追踪） ----

    @Query("SELECT * FROM app_install_history")
    suspend fun allInstallHistory(): List<AppInstallHistory>

    @Upsert suspend fun upsertInstallHistory(row: AppInstallHistory)

    @Query("UPDATE app_install_history SET uninstalled_at = :ts, last_seen_at = :ts WHERE pkg = :pkg")
    suspend fun markUninstalled(pkg: String, ts: Long)

    @Query("SELECT DISTINCT pkg FROM permission_event UNION SELECT DISTINCT pkg FROM net_event UNION SELECT DISTINCT pkg FROM abnormal_event")
    suspend fun allEventPkgs(): List<String>

    // ---- v2.3.0 应用分类 ----

    @Query("SELECT * FROM app_category ORDER BY sortOrder ASC, id ASC")
    suspend fun allAppCategories(): List<AppCategoryEntity>

    @Query("SELECT * FROM app_category WHERE id = :id")
    suspend fun appCategoryById(id: Int): AppCategoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAppCategory(category: AppCategoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAppCategories(categories: List<AppCategoryEntity>)

    @Query("DELETE FROM app_category WHERE id = :id AND isPreset = 0")
    suspend fun deleteCustomCategory(id: Int)

    @Query("SELECT * FROM app_category_assignment")
    suspend fun allCategoryAssignments(): List<AppCategoryAssignment>

    @Query("SELECT * FROM app_category_assignment WHERE pkg = :pkg")
    suspend fun categoryAssignmentOf(pkg: String): AppCategoryAssignment?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCategoryAssignment(assignment: AppCategoryAssignment)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCategoryAssignments(assignments: List<AppCategoryAssignment>)

    @Query("DELETE FROM app_category_assignment WHERE pkg = :pkg")
    suspend fun deleteCategoryAssignment(pkg: String)

    @Query("DELETE FROM app_category_assignment WHERE categoryId = :categoryId")
    suspend fun clearCategoryAssignments(categoryId: Int)

    // ---- v2.3.0 安装/卸载/更新时间线 ----

    @Insert suspend fun insertInstallEvent(event: InstallEventEntity): Long

    @Query("SELECT * FROM install_event ORDER BY ts DESC LIMIT :limit")
    suspend fun recentInstallEvents(limit: Int): List<InstallEventEntity>

    @Query("SELECT * FROM install_event WHERE pkg = :pkg ORDER BY ts DESC LIMIT :limit")
    suspend fun installEventsOf(pkg: String, limit: Int): List<InstallEventEntity>

    @Query("DELETE FROM install_event WHERE ts < :cutoffTs")
    suspend fun deleteInstallEventsBefore(cutoffTs: Long)

    // ---- v2.3.0 待机监测 ----

    @Insert suspend fun insertStandbyRecord(record: StandbyRecordEntity): Long

    @Query("SELECT * FROM standby_record ORDER BY startAt DESC LIMIT :limit")
    suspend fun recentStandbyRecords(limit: Int): List<StandbyRecordEntity>

    @Query("SELECT * FROM standby_record WHERE endAt IS NULL ORDER BY startAt DESC LIMIT 1")
    suspend fun latestOpenStandbyRecord(): StandbyRecordEntity?

    /** 开始快照写入（开始时先建记录，再补齐逐 UID mAh 快照）。 */
    @Query("UPDATE standby_record SET startSnapshot = :json WHERE id = :id")
    suspend fun updateStandbyStartSnapshot(id: Long, json: String?)

    /** 结束快照 + 结束时间/电量一次写入。 */
    @Query("UPDATE standby_record SET endAt = :endAt, endLevel = :endLevel, endSnapshot = :json WHERE id = :id")
    suspend fun closeStandbyRecordWithSnapshot(id: Long, endAt: Long, endLevel: Int?, json: String?)

    /** 按开始时刻取记录（详情页据此读两端的逐 UID 快照）。 */
    @Query("SELECT * FROM standby_record WHERE startAt = :startAt ORDER BY id DESC LIMIT 1")
    suspend fun standbyRecordAt(startAt: Long): StandbyRecordEntity?

    @Query("UPDATE standby_record SET endAt = :endAt, endLevel = :endLevel WHERE id = :id")
    suspend fun closeStandbyRecord(id: Long, endAt: Long, endLevel: Int?)

    @Query("DELETE FROM standby_record WHERE startAt < :cutoffTs")
    suspend fun deleteStandbyRecordsBefore(cutoffTs: Long)

    @Query("DELETE FROM standby_record WHERE id = :id")
    suspend fun deleteStandbyRecord(id: Long)

    // ---- v2.3.0 数据管理 ----

    @Query("SELECT COUNT(*) FROM app_daily_usage")
    suspend fun dailyUsageCount(): Long

    @Query("SELECT COUNT(*) FROM daily_counter")
    suspend fun dailyCounterCount(): Long

    @Query("SELECT COUNT(*) FROM battery_snapshot")
    suspend fun batterySnapshotTotal(): Long

    @Query("SELECT COUNT(*) FROM app_battery_snapshot")
    suspend fun appBatterySnapshotCount(): Long

    @Query("SELECT COUNT(*) FROM notification_daily")
    suspend fun notificationDailyCount(): Long

    @Query("SELECT COUNT(*) FROM app_install_history")
    suspend fun installHistoryCount(): Long

    @Query("SELECT COUNT(*) FROM install_event")
    suspend fun installEventCount(): Long

    @Query("DELETE FROM daily_counter")
    suspend fun clearDailyCounter()

    @Query("DELETE FROM battery_snapshot")
    suspend fun clearBatterySnapshots()

    @Query("DELETE FROM app_battery_snapshot")
    suspend fun clearAppBatterySnapshots()

    @Query("DELETE FROM notification_daily")
    suspend fun clearNotificationDaily()

    @Query("DELETE FROM app_install_history")
    suspend fun clearInstallHistory()

    @Query("DELETE FROM install_event")
    suspend fun clearInstallEvents()
}

@Database(
    entities = [
        AppDailyUsage::class, PermissionEvent::class, AbnormalEvent::class,
        NetEvent::class, RiskSnapshot::class, SyncStateRow::class,
        DailyCounter::class, BatterySnapshot::class, AppBatterySnapshot::class,
        NotificationDaily::class, AppInstallHistory::class,
        AppCategoryEntity::class, AppCategoryAssignment::class, InstallEventEntity::class,
        StandbyRecordEntity::class
    ],
    version = 6,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun usageDao(): UsageDao

    companion object {
        /** v1 → v2：新增网络连接表 net_event（老数据不动，纯加表）。 */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `net_event` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`pkg` TEXT NOT NULL, `remoteAddr` TEXT NOT NULL, `port` INTEGER NOT NULL, " +
                        "`proto` TEXT NOT NULL, `startTime` INTEGER NOT NULL, `endTime` INTEGER NOT NULL, " +
                        "`foreground` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_net_event_pkg_remoteAddr_port_proto_startTime` " +
                        "ON `net_event` (`pkg`, `remoteAddr`, `port`, `proto`, `startTime`)"
                )
            }
        }

        /** v2 → v3：阶段二新增 后台列 + 按日计数 + 电池快照 + 通知计数（老数据不动，纯加列加表）。 */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 列名必须与实体字段名一致（无 @ColumnInfo）：bgCalls / bgMs
                db.execSQL("ALTER TABLE `app_daily_usage` ADD COLUMN `bgCalls` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `app_daily_usage` ADD COLUMN `bgMs` INTEGER")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `daily_counter` (" +
                        "`date` TEXT NOT NULL, `type` TEXT NOT NULL, `pkg` TEXT NOT NULL, " +
                        "`count` INTEGER NOT NULL, `first_ts` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`date`, `type`, `pkg`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `battery_snapshot` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`day_id` TEXT NOT NULL, `hour_id` INTEGER NOT NULL, `ts` INTEGER NOT NULL, " +
                        "`level` INTEGER NOT NULL, `charging` INTEGER NOT NULL, `plug_type` INTEGER NOT NULL, " +
                        "`computed_mah` INTEGER)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `app_battery_snapshot` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`day_id` TEXT NOT NULL, `pkg` TEXT NOT NULL, " +
                        "`fg_mah` INTEGER, `bg_mah` INTEGER, `total_mah` INTEGER)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_app_battery_snapshot_day_id_pkg` " +
                        "ON `app_battery_snapshot` (`day_id`, `pkg`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `notification_daily` (" +
                        "`date` TEXT NOT NULL, `pkg` TEXT NOT NULL, " +
                        "`count` INTEGER NOT NULL, `last_seen_at` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`date`, `pkg`))"
                )
            }
        }

        /** v3 → v4：新增应用安装历史表（已卸载应用追溯，老数据不动）。 */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `app_install_history` (" +
                        "`pkg` TEXT NOT NULL, `label` TEXT NOT NULL, `source` TEXT, " +
                        "`installed_at` INTEGER NOT NULL, `uninstalled_at` INTEGER, `last_seen_at` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`pkg`))"
                )
            }
        }

        /** v4 → v5：新增应用分类及归属、安装/卸载/更新事件时间线、待机监测记录（老数据不动）。 */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `app_category` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, `color` INTEGER NOT NULL, " +
                        "`isPreset` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `app_category_assignment` (" +
                        "`pkg` TEXT NOT NULL, `categoryId` INTEGER NOT NULL, " +
                        "`source` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`pkg`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `install_event` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`pkg` TEXT NOT NULL, `label` TEXT NOT NULL, `type` TEXT NOT NULL, " +
                        "`ts` INTEGER NOT NULL, `source` TEXT, `versionName` TEXT)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_install_event_ts` ON `install_event` (`ts`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `standby_record` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`startAt` INTEGER NOT NULL, `endAt` INTEGER, " +
                        "`startLevel` INTEGER, `endLevel` INTEGER, `auto` INTEGER NOT NULL)"
                )
            }
        }

        /** v5 → v6：待机记录新增起止逐 UID 耗电快照（旧记录保持 null，详情按「无快照」如实说明）。 */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `standby_record` ADD COLUMN `startSnapshot` TEXT")
                db.execSQL("ALTER TABLE `standby_record` ADD COLUMN `endSnapshot` TEXT")
            }
        }
    }
}
