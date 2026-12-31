package com.usageguard.data.db

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 阶段二：v2 → v3 迁移——旧数据保留、新列/新表就位、无 destructive 回退。
 *
 * 手写等价路径（不依赖 MigrationTestHelper 的 asset 装载）：先用原生 SQLite 按 v2 精确 schema
 * 建库并写入旧数据，再让 Room 打开该库触发 MIGRATION_2_3，最后校验。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Migration23Test {

    @Test
    fun v2ToV3_preservesOldData_andAddsNewSchema() {
        val context: Context = RuntimeEnvironment.getApplication()
        createV2Database(context)

        // Room 打开 v2 库 → 自动执行 MIGRATION_2_3 升到 v3
        val roomDb = Room.databaseBuilder(context, AppDatabase::class.java, DB_NAME)
            .addMigrations(
                AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5,
                AppDatabase.MIGRATION_5_6,
            )
            .build()
        val db = roomDb.openHelper.writableDatabase
        assertEquals(6, db.version)
        try {
            // 1) 旧数据完整保留
            db.query("SELECT pkg, date, foregroundMs, launches FROM app_daily_usage ORDER BY pkg").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("com.a", c.getString(0))
                assertEquals("2024-05-06", c.getString(1))
                assertEquals(7200000L, c.getLong(2))
                assertEquals(4, c.getInt(3))
                assertTrue(c.moveToNext())
                assertEquals("com.b", c.getString(0))
                assertEquals("2024-05-07", c.getString(1))
            }
            db.query("SELECT pkg, score, level FROM risk_snapshot").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("com.a", c.getString(0))
                assertEquals(76, c.getInt(1))
                assertEquals("HIGH", c.getString(2))
            }
            db.query("SELECT `value` FROM sync_state WHERE `key` = 'last_event_ts'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1710000000000L, c.getLong(0))
            }
            db.query("SELECT COUNT(*) FROM permission_event").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1L, c.getLong(0))
            }

            // 2) app_daily_usage 新增后台列（bg_calls NOT NULL DEFAULT 0，bg_ms 可空）
            db.query("PRAGMA table_info(app_daily_usage)").use { c ->
                val cols = HashMap<String, Pair<String, String>>() // name -> (notnull, dflt)
                while (c.moveToNext()) {
                    cols[c.getString(1)] = c.getString(3) to (c.getString(4) ?: "")
                }
                assertTrue("bgCalls 应存在", cols.containsKey("bgCalls"))
                assertEquals("1", cols["bgCalls"]?.first) // NOT NULL
                assertEquals("0", cols["bgCalls"]?.second) // DEFAULT 0
                assertTrue("bgMs 应存在", cols.containsKey("bgMs"))
                assertEquals("0", cols["bgMs"]?.first) // 可空
            }
            db.query("SELECT bgCalls, bgMs FROM app_daily_usage LIMIT 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
                assertTrue(c.isNull(1))
            }

            // 3) 新表全部就位
            for (table in listOf(
                "daily_counter", "battery_snapshot", "app_battery_snapshot", "notification_daily",
                "app_install_history", "app_category", "app_category_assignment", "install_event", "standby_record",
            )) {
                db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = '$table'").use { c ->
                    assertTrue("表 $table 应存在", c.moveToFirst())
                }
            }

            // 4) app_battery_snapshot 唯一索引 (day_id, pkg)
            db.query(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND name = 'index_app_battery_snapshot_day_id_pkg'"
            ).use { c ->
                assertTrue("唯一索引应存在", c.moveToFirst())
            }

            // 5) v5 → v6：standby_record 新增起止快照列（可空）
            db.query("PRAGMA table_info(standby_record)").use { c ->
                val cols = HashMap<String, String>()
                while (c.moveToNext()) cols[c.getString(1)] = c.getString(3) // name -> notnull
                assertTrue("startSnapshot 应存在", cols.containsKey("startSnapshot"))
                assertTrue("endSnapshot 应存在", cols.containsKey("endSnapshot"))
            }
        } finally {
            db.close()
            roomDb.close()
        }
    }

    /** 按 v2 精确 schema 建库（6 张旧表 + 2 个旧唯一索引），写入示例旧数据。 */
    private fun createV2Database(context: Context) {
        context.deleteDatabase(DB_NAME)
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(DB_NAME)
            .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onConfigure(db: SupportSQLiteDatabase) {
                    db.execSQL("PRAGMA foreign_keys = ON")
                }

                override fun onCreate(db: SupportSQLiteDatabase) {
                    V2_CREATE_SQL.forEach { db.execSQL(it) }
                    db.execSQL(
                        "INSERT INTO app_daily_usage (pkg, date, foregroundMs, launches) " +
                            "VALUES ('com.a', '2024-05-06', 7200000, 4)"
                    )
                    db.execSQL(
                        "INSERT INTO app_daily_usage (pkg, date, foregroundMs, launches) " +
                            "VALUES ('com.b', '2024-05-07', 1800000, 2)"
                    )
                    db.execSQL(
                        "INSERT INTO risk_snapshot (pkg, date, score, level) VALUES ('com.a', '2024-05-06', 76, 'HIGH')"
                    )
                    db.execSQL("INSERT INTO sync_state (`key`, `value`) VALUES ('last_event_ts', 1710000000000)")
                    db.execSQL(
                        "INSERT INTO permission_event (pkg, op, timestamp, foreground) " +
                            "VALUES ('com.a', 'FINE_LOCATION', 1710000000000, 0)"
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        helper.writableDatabase.use { it.execSQL("PRAGMA user_version = 2") }
        helper.close()
    }

    private companion object {
        const val DB_NAME = "migration23_test.db"

        /** v2 精确 schema（与已提交的 v2 Db.kt 一致：无 bgCalls/bgMs、无 4 张新表）。 */
        val V2_CREATE_SQL = listOf(
            "CREATE TABLE IF NOT EXISTS `app_daily_usage` (`pkg` TEXT NOT NULL, `date` TEXT NOT NULL, " +
                "`foregroundMs` INTEGER NOT NULL, `launches` INTEGER NOT NULL, PRIMARY KEY(`pkg`, `date`))",
            "CREATE TABLE IF NOT EXISTS `permission_event` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`pkg` TEXT NOT NULL, `op` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `foreground` INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `abnormal_event` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`pkg` TEXT NOT NULL, `type` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `detail` TEXT NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `net_event` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`pkg` TEXT NOT NULL, `remoteAddr` TEXT NOT NULL, `port` INTEGER NOT NULL, `proto` TEXT NOT NULL, " +
                "`startTime` INTEGER NOT NULL, `endTime` INTEGER NOT NULL, `foreground` INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `risk_snapshot` (`pkg` TEXT NOT NULL, `date` TEXT NOT NULL, " +
                "`score` INTEGER NOT NULL, `level` TEXT NOT NULL, PRIMARY KEY(`pkg`, `date`))",
            "CREATE TABLE IF NOT EXISTS `sync_state` (`key` TEXT NOT NULL, `value` INTEGER NOT NULL, PRIMARY KEY(`key`))",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_permission_event_pkg_op_timestamp_foreground` " +
                "ON `permission_event` (`pkg`, `op`, `timestamp`, `foreground`)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_net_event_pkg_remoteAddr_port_proto_startTime` " +
                "ON `net_event` (`pkg`, `remoteAddr`, `port`, `proto`, `startTime`)",
        )
    }
}

