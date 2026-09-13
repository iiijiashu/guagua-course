package com.example.npucourse.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
