package com.example.npucourse.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.npucourse.data.migration.CourseColorRepair

/** The initial Pro scaffold shipped as schema v4 without exported history. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE semesters ADD COLUMN scheduleProfile TEXT NOT NULL " +
                "DEFAULT 'CHANG_AN_LEGACY_12'"
        )
        database.execSQL(
            """
            UPDATE semesters
            SET scheduleProfile = CASE campus
                WHEN 'YOU_YI' THEN 'YOU_YI_12'
                WHEN 'TAI_CANG' THEN 'TAI_CANG_12'
                WHEN 'CUSTOM' THEN 'CUSTOM'
                ELSE 'CHANG_AN_LEGACY_12'
            END
            """.trimIndent()
        )
    }
}

/** Adds offline-first classroom inventory, immutable successful snapshots, and sync state. */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `classroom_inventory` (
                `roomKey` TEXT NOT NULL,
                `campus` TEXT NOT NULL,
                `buildingCode` TEXT NOT NULL,
                `buildingName` TEXT NOT NULL,
                `roomCode` TEXT NOT NULL,
                `roomName` TEXT NOT NULL,
                `sourceKind` TEXT NOT NULL,
                `lastSeenAtMillis` INTEGER NOT NULL,
                PRIMARY KEY(`roomKey`)
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_classroom_inventory_campus_buildingName` " +
                "ON `classroom_inventory` (`campus`, `buildingName`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_classroom_inventory_campus_roomName` " +
                "ON `classroom_inventory` (`campus`, `roomName`)"
        )

        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `classroom_occupancy_snapshots` (
                `snapshotId` TEXT NOT NULL,
                `semesterKey` TEXT NOT NULL,
                `semesterLabel` TEXT NOT NULL,
                `campus` TEXT NOT NULL,
                `sourceKind` TEXT NOT NULL,
                `coverageKind` TEXT NOT NULL,
                `coverageBuilding` TEXT,
                `isComplete` INTEGER NOT NULL,
                `fetchedAtMillis` INTEGER NOT NULL,
                `roomCount` INTEGER NOT NULL,
                `occupancyCount` INTEGER NOT NULL,
                PRIMARY KEY(`snapshotId`)
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_classroom_occupancy_snapshots_semesterKey_campus_fetchedAtMillis` " +
                "ON `classroom_occupancy_snapshots` (`semesterKey`, `campus`, `fetchedAtMillis`)"
        )

        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `classroom_snapshot_rooms` (
                `snapshotId` TEXT NOT NULL,
                `roomKey` TEXT NOT NULL,
                PRIMARY KEY(`snapshotId`, `roomKey`),
                FOREIGN KEY(`snapshotId`) REFERENCES `classroom_occupancy_snapshots`(`snapshotId`)
                    ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(`roomKey`) REFERENCES `classroom_inventory`(`roomKey`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_classroom_snapshot_rooms_roomKey` " +
                "ON `classroom_snapshot_rooms` (`roomKey`)"
        )

        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `classroom_occupancies` (
                `snapshotId` TEXT NOT NULL,
                `roomKey` TEXT NOT NULL,
                `week` INTEGER NOT NULL,
                `weekday` INTEGER NOT NULL,
                `occupiedSectionsMask` INTEGER NOT NULL,
                `occupiedDetailsJson` TEXT NOT NULL,
                PRIMARY KEY(`snapshotId`, `roomKey`, `week`, `weekday`),
                FOREIGN KEY(`snapshotId`) REFERENCES `classroom_occupancy_snapshots`(`snapshotId`)
                    ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(`roomKey`) REFERENCES `classroom_inventory`(`roomKey`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_classroom_occupancies_snapshotId_week_weekday` " +
                "ON `classroom_occupancies` (`snapshotId`, `week`, `weekday`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_classroom_occupancies_roomKey_week_weekday` " +
                "ON `classroom_occupancies` (`roomKey`, `week`, `weekday`)"
        )

        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `classroom_sync_metadata` (
                `semesterKey` TEXT NOT NULL,
                `campus` TEXT NOT NULL,
                `lastAttemptAtMillis` INTEGER NOT NULL,
                `lastSuccessAtMillis` INTEGER,
                `lastSuccessfulSnapshotId` TEXT,
                `lastSourceKind` TEXT,
                `authState` TEXT NOT NULL,
                `lastErrorCode` TEXT,
                `lastErrorMessage` TEXT,
                PRIMARY KEY(`semesterKey`, `campus`)
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_classroom_sync_metadata_lastSuccessAtMillis` " +
                "ON `classroom_sync_metadata` (`lastSuccessAtMillis`)"
        )
    }
}

/**
 * 数据修复：历史版本导入/迁移给课程写入过统一的遗留色（默认蓝、旧哈希调色板等），
 * 一次性重排到共享调色板；用户在色板中主动挑选的颜色保持不变。仅改数据，不改表结构。
 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(database: SupportSQLiteDatabase) {
        val rows = mutableListOf<CourseColorRepair.CourseColorRow>()
        database.query("SELECT id, name, colorHex FROM courses ORDER BY id").use { cursor ->
            while (cursor.moveToNext()) {
                rows += CourseColorRepair.CourseColorRow(
                    id = cursor.getLong(0),
                    name = cursor.getString(1) ?: "",
                    colorHex = cursor.getLong(2)
                )
            }
        }
        CourseColorRepair.computeRecolors(rows).forEach { (id, colorHex) ->
            database.execSQL(
                "UPDATE courses SET colorHex = ? WHERE id = ?",
                arrayOf<Any>(colorHex, id)
            )
        }
    }
}

/** Adds school metadata plus durable, local timetable import and recovery records. */
val MIGRATION_8_9 = object : Migration(8, 9) {    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "UPDATE semesters SET isCurrent = 0 WHERE isCurrent = 1 AND id != " +
                "(SELECT id FROM semesters WHERE isCurrent = 1 ORDER BY id DESC LIMIT 1)"
        )
        database.execSQL(
            "ALTER TABLE semesters ADD COLUMN schoolId TEXT NOT NULL DEFAULT 'nwpu'"
        )
        database.execSQL(
            "ALTER TABLE semesters ADD COLUMN className TEXT NOT NULL DEFAULT ''"
        )
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `timetable_import_records` (
                `semesterId` INTEGER NOT NULL,
                `payloadJson` TEXT NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL,
                PRIMARY KEY(`semesterId`),
                FOREIGN KEY(`semesterId`) REFERENCES `semesters`(`id`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `timetable_archives` (
                `id` TEXT NOT NULL,
                `semesterName` TEXT NOT NULL,
                `reason` TEXT NOT NULL,
                `createdAtMillis` INTEGER NOT NULL,
                `expiresAtMillis` INTEGER NOT NULL,
                `snapshotJson` TEXT NOT NULL,
                `restoredSemesterId` INTEGER,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_timetable_archives_createdAtMillis` " +
                "ON `timetable_archives` (`createdAtMillis`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_timetable_archives_expiresAtMillis` " +
                "ON `timetable_archives` (`expiresAtMillis`)"
        )
    }
}

/**
 * 包裹中心：统一包裹表 + 轨迹表。只新增表，不改任何旧表——
 * 回滚只需 DROP 这两张表并把版本号还原（用户课表数据不受影响）。
 */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `parcels` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `trackingNumber` TEXT NOT NULL,
                `carrierCode` TEXT NOT NULL DEFAULT 'UNKNOWN',
                `carrierName` TEXT NOT NULL DEFAULT '',
                `orderNumber` TEXT,
                `source` TEXT NOT NULL,
                `lastSource` TEXT NOT NULL,
                `status` TEXT NOT NULL DEFAULT '未知',
                `pickupCode` TEXT,
                `stationName` TEXT,
                `stationId` TEXT,
                `arrivedAtMillis` INTEGER NOT NULL DEFAULT 0,
                `pickedAtMillis` INTEGER NOT NULL DEFAULT 0,
                `updatedAtMillis` INTEGER NOT NULL DEFAULT 0,
                `latestRemark` TEXT,
                `isArchived` INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_parcels_trackingNumber` ON `parcels` (`trackingNumber`)"
        )
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `parcel_events` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `trackingNumber` TEXT NOT NULL,
                `happenedAtMillis` INTEGER NOT NULL,
                `remark` TEXT NOT NULL,
                `source` TEXT NOT NULL
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_parcel_events_trackingNumber_happenedAtMillis` " +
                "ON `parcel_events` (`trackingNumber`, `happenedAtMillis`)"
        )
    }
}

val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE parcels_new (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                trackingNumber TEXT,
                carrierCode TEXT NOT NULL,
                carrierName TEXT NOT NULL,
                orderNumber TEXT,
                source TEXT NOT NULL,
                lastSource TEXT NOT NULL,
                status TEXT NOT NULL,
                pickupCode TEXT,
                stationName TEXT,
                stationId TEXT,
                lockerNumber TEXT,
                compartmentNumber TEXT,
                pickupObservedAtMillis INTEGER,
                arrivedAtMillis INTEGER NOT NULL,
                pickedAtMillis INTEGER NOT NULL,
                updatedAtMillis INTEGER NOT NULL,
                latestRemark TEXT,
                isArchived INTEGER NOT NULL
            )
            """.trimIndent()
        )
        val columns = "id, trackingNumber, carrierCode, carrierName, orderNumber, source, lastSource, " +
            "status, pickupCode, stationName, stationId, arrivedAtMillis, pickedAtMillis, " +
            "updatedAtMillis, latestRemark, isArchived"
        database.execSQL("INSERT INTO parcels_new ($columns) SELECT $columns FROM parcels")
        database.execSQL("DROP TABLE parcels")
        database.execSQL("ALTER TABLE parcels_new RENAME TO parcels")
        database.execSQL("CREATE UNIQUE INDEX index_parcels_trackingNumber ON parcels (trackingNumber)")
    }
}
