package com.example.npucourse.data.migration

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.room.withTransaction
import com.example.npucourse.data.local.AppDatabase
import com.example.npucourse.data.local.entity.CourseEntity
import com.example.npucourse.data.local.entity.SemesterEntity
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.WeekMode

enum class LegacyV3MigrationOutcome {
    CHECKING,
    NOT_PRESENT,
    ALREADY_COMPLETED,
    IMPORTED,
    TARGET_NOT_EMPTY,
    UNSUPPORTED_SCHEMA,
    FAILED
}

data class LegacyV3MigrationStatus(
    val outcome: LegacyV3MigrationOutcome = LegacyV3MigrationOutcome.CHECKING,
    val importedSemesters: Int = 0,
    val importedCourses: Int = 0,
    val detail: String? = null
) {
    val blocksDefaultInitialization: Boolean
        get() = outcome == LegacyV3MigrationOutcome.UNSUPPORTED_SCHEMA ||
            outcome == LegacyV3MigrationOutcome.FAILED
}

/** Imports the separate Room v3 database shipped by app version 2.0.1 into the Pro database. */
object LegacyV3Importer {
    private const val TAG = "LegacyV3Importer"
    private const val LEGACY_DATABASE_NAME = "npu_course_database"
    private const val LEGACY_VERSION = 3
    private const val PREFS_NAME = "legacy_v3_import"
    private const val KEY_COMPLETED = "completed"

    suspend fun importIfNeeded(
        context: Context,
        target: AppDatabase,
        preferredActiveSemesterId: Long? = null
    ): LegacyV3MigrationStatus {
        val appContext = context.applicationContext
        val preferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (preferences.getBoolean(KEY_COMPLETED, false)) {
            return LegacyV3MigrationStatus(LegacyV3MigrationOutcome.ALREADY_COMPLETED)
        }

        val targetHasData = target.semesterDao().countSemesters() > 0 ||
            target.courseDao().countCourses() > 0
        if (targetHasData) {
            return LegacyV3MigrationStatus(
                outcome = LegacyV3MigrationOutcome.TARGET_NOT_EMPTY,
                detail = "新版数据库已有数据，未自动合并旧版数据库"
            )
        }

        val legacyFile = appContext.getDatabasePath(LEGACY_DATABASE_NAME)
        if (!legacyFile.isFile) {
            preferences.edit().putBoolean(KEY_COMPLETED, true).commit()
            return LegacyV3MigrationStatus(LegacyV3MigrationOutcome.NOT_PRESENT)
        }

        return try {
            val snapshot = SQLiteDatabase.openDatabase(
                legacyFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { legacy -> readValidatedSnapshot(legacy, preferredActiveSemesterId) }

            target.withTransaction {
                check(target.semesterDao().countSemesters() == 0) {
                    "Target semester table changed during legacy import"
                }
                check(target.courseDao().countCourses() == 0) {
                    "Target course table changed during legacy import"
                }
                snapshot.semesters.forEach { target.semesterDao().insertSemester(it) }
                if (snapshot.courses.isNotEmpty()) {
                    target.courseDao().insertCourses(snapshot.courses)
                }
            }

            val markerSaved = preferences.edit().putBoolean(KEY_COMPLETED, true).commit()
            val notes = buildList {
                if (!markerSaved) add("数据已导入，但完成标记保存失败")
                if (snapshot.preferredSemesterMissing) {
                    add("旧版当前学期标识无效，已选择最近创建的学期")
                }
                if (snapshot.skippedRows > 0) {
                    add("已跳过 ${snapshot.skippedRows} 条无法解析的旧数据记录")
                }
            }
            LegacyV3MigrationStatus(
                outcome = LegacyV3MigrationOutcome.IMPORTED,
                importedSemesters = snapshot.semesters.size,
                importedCourses = snapshot.courses.size,
                detail = notes.takeIf { it.isNotEmpty() }?.joinToString("；")
            )
        } catch (unsupported: UnsupportedLegacySchemaException) {
            Log.e(TAG, "Unsupported legacy database schema", unsupported)
            LegacyV3MigrationStatus(
                outcome = LegacyV3MigrationOutcome.UNSUPPORTED_SCHEMA,
                detail = unsupported.message
            )
        } catch (error: Exception) {
            Log.e(TAG, "Legacy database import failed", error)
            LegacyV3MigrationStatus(
                outcome = LegacyV3MigrationOutcome.FAILED,
                detail = "旧版课表迁移失败；旧数据库保持原样"
            )
        }
    }

    private fun readValidatedSnapshot(
        database: SQLiteDatabase,
        preferredActiveSemesterId: Long?
    ): LegacySnapshot {
        if (database.version != LEGACY_VERSION) {
            throw UnsupportedLegacySchemaException(
                "仅支持瓜瓜课程表 2.0.1 的数据库版本 3，检测到版本 ${database.version}"
            )
        }
        requireColumns(database, "semesters", LEGACY_SEMESTER_COLUMNS)
        requireColumns(database, "courses", LEGACY_COURSE_COLUMNS)

        val rawSemesterRows = mutableListOf<LegacySemesterRow>()
        database.rawQuery(
            "SELECT id, name, startMillis, campus, createdAt FROM semesters ORDER BY id",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                // Damaged rows are skipped so one bad record cannot block the whole upgrade.
                val row = runCatching {
                    LegacySemesterRow(
                        id = cursor.getLong(0),
                        name = cursor.requireText(1, "semester.name"),
                        startMillis = cursor.getLong(2),
                        campus = parseLegacyCampus(cursor.requireText(3, "semester.campus")),
                        createdAt = cursor.getLong(4)
                    )
                }
                row.onFailure { Log.w(TAG, "Skipped unparseable legacy semester row", it) }
                row.getOrNull()?.let(rawSemesterRows::add)
            }
        }
        val semesterRows = rawSemesterRows.filter { it.id > 0 && it.startMillis > 0 }
        if (semesterRows.isEmpty()) {
            throw UnsupportedLegacySchemaException("旧数据库没有可用的学期记录")
        }
        val semesterIds = semesterRows.mapTo(linkedSetOf(), LegacySemesterRow::id)
        val scheduleProfiles = semesterRows.associate { row ->
            row.id to legacyScheduleProfile(row.campus)
        }
        val preferredSemesterMissing = preferredActiveSemesterId != null &&
            preferredActiveSemesterId !in semesterIds
        val currentSemesterId = preferredActiveSemesterId
            ?.takeIf { it in semesterIds }
            ?: semesterRows.maxBy(LegacySemesterRow::createdAt).id
        val semesters = semesterRows.map { row ->
            SemesterEntity(
                id = row.id,
                name = row.name,
                startMillis = row.startMillis,
                campus = row.campus.name,
                scheduleProfile = checkNotNull(scheduleProfiles[row.id]).name,
                totalWeeks = 20,
                isCurrent = row.id == currentSemesterId
            )
        }

        val courses = mutableListOf<CourseEntity>()
        var skippedCourseRows = 0
        database.rawQuery(
            """
            SELECT id, name, room, teacher, day, startSection, endSection,
                   startWeek, endWeek, colorArgb, weekMode, customWeeks, semesterId
            FROM courses
            ORDER BY id
            """.trimIndent(),
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val row = runCatching {
                    readLegacyCourseRow(cursor, semesterIds, scheduleProfiles)
                }
                row.onFailure { Log.w(TAG, "Skipped unparseable legacy course row", it) }
                val entity = row.getOrNull()
                if (entity != null) courses += entity else skippedCourseRows++
            }
        }
        return LegacySnapshot(
            semesters = semesters,
            courses = courses,
            preferredSemesterMissing = preferredSemesterMissing,
            skippedRows = skippedCourseRows + (rawSemesterRows.size - semesterRows.size)
        )
    }

    private fun readLegacyCourseRow(
        cursor: Cursor,
        semesterIds: Set<Long>,
        scheduleProfiles: Map<Long, ScheduleProfile>
    ): CourseEntity {
        val semesterId = cursor.getLong(12)
        val weekday = cursor.getInt(4)
        val startSection = cursor.getInt(5)
        val endSection = cursor.getInt(6)
        val startWeek = cursor.getInt(7)
        val endWeek = cursor.getInt(8)
        require(semesterId in semesterIds) { "Legacy course references a missing semester" }
        require(weekday in 1..7) { "Invalid legacy weekday" }
        val maxSection = when (checkNotNull(scheduleProfiles[semesterId])) {
            ScheduleProfile.YOU_YI_12 -> 12
            else -> 13
        }
        require(startSection in 1..maxSection && endSection in startSection..maxSection) {
            "Invalid legacy section range"
        }
        require(startWeek in 1..30 && endWeek in startWeek..30) {
            "Invalid legacy week range"
        }
        return CourseEntity(
            id = cursor.getLong(0),
            semesterId = semesterId,
            name = cursor.requireText(1, "course.name"),
            room = cursor.requireText(2, "course.room"),
            teacher = cursor.requireText(3, "course.teacher"),
            weekday = weekday,
            startSection = startSection,
            endSection = endSection,
            startWeek = startWeek,
            endWeek = endWeek,
            weekMode = parseLegacyWeekMode(cursor.requireText(10, "course.weekMode")).code,
            customWeeks = cursor.requireText(11, "course.customWeeks"),
            colorHex = cursor.getInt(9).toLong() and 0xFFFFFFFFL
        )
    }

    private fun requireColumns(
        database: SQLiteDatabase,
        table: String,
        expected: Set<String>
    ) {
        val actual = linkedSetOf<String>()
        database.rawQuery("PRAGMA table_info(`$table`)", null).use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) actual += cursor.getString(nameIndex)
        }
        if (!actual.containsAll(expected)) {
            throw UnsupportedLegacySchemaException(
                "旧数据库表 $table 缺少必要字段：${expected - actual}"
            )
        }
    }

    private fun parseLegacyCampus(raw: String): CampusType = when (raw.uppercase()) {
        "CHANGAN", "CHANG_AN" -> CampusType.CHANG_AN
        "YOUYI", "YOU_YI" -> CampusType.YOU_YI
        "TAICANG", "TAI_CANG" -> CampusType.TAI_CANG
        "CUSTOM" -> CampusType.CUSTOM
        else -> throw UnsupportedLegacySchemaException("无法识别旧版校区编码")
    }

    /** 2.0.1 special-cased YOUYI; every other campus code used its published 13-section table. */
    private fun legacyScheduleProfile(campus: CampusType): ScheduleProfile = when (campus) {
        CampusType.YOU_YI -> ScheduleProfile.YOU_YI_12
        else -> ScheduleProfile.CHANG_AN_OFFICIAL_13
    }

    private fun parseLegacyWeekMode(raw: String): WeekMode =
        runCatching { WeekMode.valueOf(raw.uppercase()) }
            .getOrElse { throw UnsupportedLegacySchemaException("无法识别旧版周次模式") }

    private fun Cursor.requireText(index: Int, field: String): String {
        if (isNull(index)) throw UnsupportedLegacySchemaException("旧数据库字段 $field 为空")
        return getString(index)
    }

    private data class LegacySemesterRow(
        val id: Long,
        val name: String,
        val startMillis: Long,
        val campus: CampusType,
        val createdAt: Long
    )

    private data class LegacySnapshot(
        val semesters: List<SemesterEntity>,
        val courses: List<CourseEntity>,
        val preferredSemesterMissing: Boolean,
        val skippedRows: Int = 0
    )

    private class UnsupportedLegacySchemaException(message: String) : Exception(message)

    private val LEGACY_SEMESTER_COLUMNS = setOf(
        "id", "name", "startMillis", "campus", "createdAt"
    )
    private val LEGACY_COURSE_COLUMNS = setOf(
        "id", "name", "room", "teacher", "day", "startSection", "endSection",
        "startWeek", "endWeek", "colorArgb", "weekMode", "customWeeks", "semesterId"
    )
}
