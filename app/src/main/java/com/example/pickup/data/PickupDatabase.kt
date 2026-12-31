package com.example.pickup.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [PickupItem::class], version = 9, exportSchema = true)
abstract class PickupDatabase : RoomDatabase() {

    abstract fun pickupDao(): PickupDao

    companion object {
        @Volatile
        private var instance: PickupDatabase? = null

        /**
         * v1 → v2：新增 deadline 列（取件截止时间毫秒）。
         * v2 发布时使用了 fallbackToDestructiveMigration，未提供显式迁移；
         * 已禁用 destructive 后必须补上，否则仍停留在 v1 的老用户升级时会抛 IllegalStateException。
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pickup_items ADD COLUMN deadline INTEGER")
            }
        }

        /**
         * v2 → v3：移除死字段 address（全链路从未写入，无数据丢失风险）。
         * SQLite 在 Android 12 以下不支持 ALTER TABLE DROP COLUMN，
         * 因此用 "建不带 address 的新表 → 数据复制 → 删旧表 → 重命名" 的方式。
         */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS pickup_items_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        code TEXT NOT NULL,
                        station TEXT NOT NULL,
                        cabinet TEXT,
                        trackingTail TEXT,
                        courier TEXT,
                        sourcePkg TEXT NOT NULL,
                        receivedAt INTEGER NOT NULL,
                        status INTEGER NOT NULL DEFAULT 0,
                        confidence REAL NOT NULL DEFAULT 1.0,
                        dedupeKey TEXT NOT NULL,
                        rawHash TEXT NOT NULL,
                        deadline INTEGER,
                        note TEXT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO pickup_items_new
                        (id, code, station, cabinet, trackingTail, courier,
                         sourcePkg, receivedAt, status, confidence,
                         dedupeKey, rawHash, deadline, note)
                    SELECT
                        id, code, station, cabinet, trackingTail, courier,
                        sourcePkg, receivedAt, status, confidence,
                        dedupeKey, rawHash, deadline, note
                    FROM pickup_items
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE IF EXISTS pickup_items")
                db.execSQL("ALTER TABLE pickup_items_new RENAME TO pickup_items")
                db.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS index_pickup_items_dedupeKey
                    ON pickup_items(dedupeKey)
                    """.trimIndent()
                )
            }
        }

        /**
         * v3 → v4：新增 takenAt / archivedAt 两列。
         * 用于"标记已取 N 天后归档、归档 N 天后清理"的准确计时（修正原按 receivedAt 的 B-12）。
         * 老记录两列均为 NULL，不受影响；新入库/更新的记录才会有值。
         */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pickup_items ADD COLUMN takenAt INTEGER")
                db.execSQL("ALTER TABLE pickup_items ADD COLUMN archivedAt INTEGER")
            }
        }

        /**
         * v4 → v5：新增 codeNorm（trim + lowercase）列与 (codeNorm, receivedAt) 复合索引，
         * 同码查询走索引不再全表扫描；历史数据按 LOWER(TRIM(code)) 回填。
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pickup_items ADD COLUMN codeNorm TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE pickup_items SET codeNorm = LOWER(TRIM(code))")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_pickup_items_codeNorm_receivedAt " +
                        "ON pickup_items(codeNorm, receivedAt)"
                )
            }
        }

        /**
         * v5 → v6：新增 pickupHint 列（软提示时间：门店营业/建议取件时间，不参与逾期判定）。
         */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pickup_items ADD COLUMN pickupHint INTEGER")
            }
        }

        /**
         * v6 → v7：仅数据回填，不改表结构。
         * 1) codeNorm 统一为 CodeNorm 口径（trim + lowercase 且去除三种横线与空格），
         *    使历史数据与新的 dedupeKey/findByCodeWithin 查询同源；
         * 2) 历史已取但 takenAt 为 NULL 的行回填 takenAt = receivedAt，避免永不归档。
         */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "UPDATE pickup_items SET codeNorm = " +
                        "REPLACE(REPLACE(REPLACE(REPLACE(LOWER(TRIM(code)), '-', ''), '–', ''), '—', ''), ' ', '')"
                )
                db.execSQL(
                    "UPDATE pickup_items SET takenAt = receivedAt WHERE status = 1 AND takenAt IS NULL"
                )
            }
        }

        /** v7 → v8：新增 iconId 列（包裹类型图标 key，NULL = 默认） */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pickup_items ADD COLUMN iconId TEXT")
            }
        }

        /**
         * v8 → v9：
         * 1) 新增 editedMask 列（用户手动编辑字段位掩码，默认 0），合并时保护手工值；
         * 2) 回填历史归档行缺失的 archivedAt（P2-3）：原 MIGRATION_6_7 只回填了 takenAt，
         *    导致 status=2 且 archivedAt IS NULL 的旧归档永远不会被自动清理；
         *    优先取 takenAt，缺失时退化为 receivedAt。
         */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pickup_items ADD COLUMN editedMask INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "UPDATE pickup_items SET archivedAt = COALESCE(takenAt, receivedAt) " +
                        "WHERE status = 2 AND archivedAt IS NULL"
                )
            }
        }

        fun get(context: Context): PickupDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PickupDatabase::class.java,
                    "pickup.db"
                )
                    .addMigrations(
                        MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4,
                        MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
                        MIGRATION_8_9
                    )
                    // 不再静默 destructive migration：schema 不匹配时抛 IllegalStateException，
                    // 避免升级时悄无声息丢数据。注意：数据库打不开时设置页的计数/清空同样依赖打开数据库，
                    // 无法作为迁移失败的恢复入口，需通过系统「清除应用数据」恢复。
                    .build().also { instance = it }
            }
    }
}
