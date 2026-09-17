package com.example.npucourse.data.repository

import androidx.room.withTransaction
import com.example.npucourse.data.local.AppDatabase
import com.example.npucourse.data.local.entity.CourseEntity
import com.example.npucourse.data.local.entity.CourseOverrideEntity
import com.example.npucourse.data.local.entity.ExamEntity
import com.example.npucourse.data.local.entity.SemesterEntity
import com.example.npucourse.data.local.entity.TimetableArchiveEntity
import com.example.npucourse.data.local.entity.TimetableImportRecordEntity
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.Exam
import com.example.npucourse.domain.model.Semester
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class TimetableArchive(
    val id: String,
    val semesterName: String,
    val reason: String,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
    val restoredSemesterId: Long?
)

data class TimetableReplacementPreview(
    val semester: Semester,
    val incomingCourses: List<Course>,
    val existingCourses: List<Course>,
    val existingOverrides: List<CourseOverride>,
    val addedCount: Int,
    val removedCount: Int,
    val expectedStateToken: String
)

/**
 * Owns destructive timetable mutations that need a recoverable, full-semester snapshot.
 * The archive row and mutation are committed in one Room transaction.
 */
class TimetableArchiveRepository(
    private val database: AppDatabase,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val idFactory: () -> String = { UUID.randomUUID().toString() }
) {
    private val semesterDao = database.semesterDao()
    private val courseDao = database.courseDao()
    private val examDao = database.examDao()
    private val overrideDao = database.courseOverrideDao()
    private val archiveDao = database.timetableArchiveDao()

    fun observeImportRecords(semesterId: Long): Flow<String> =
        archiveDao.observeImportRecord(semesterId).map { it?.payloadJson ?: EMPTY_RECORDS_JSON }

    fun observeArchives(): Flow<List<TimetableArchive>> =
        archiveDao.observeArchives().map { rows -> rows.map { it.toDomain() } }

    suspend fun previewReplacement(
        semesterId: Long,
        incomingCourses: List<Course>
    ): TimetableReplacementPreview = database.withTransaction {
        val snapshot = readSnapshot(semesterId)
        val normalizedIncoming = incomingCourses.map { it.forSemester(semesterId) }
        TimetableReplacementPreview(
            semester = snapshot.semester,
            incomingCourses = normalizedIncoming,
            existingCourses = snapshot.courses,
            existingOverrides = snapshot.overrides,
            addedCount = normalizedIncoming.size,
            removedCount = snapshot.courses.size,
            expectedStateToken = snapshot.stateToken()
        )
    }

    suspend fun replaceSemester(
        semesterId: Long,
        courses: List<Course>,
        recordsJson: String,
        preview: TimetableReplacementPreview,
        className: String? = null,
        schoolId: String? = null
    ): String {
        require(preview.semester.id == semesterId) { "预览不属于所选学期" }
        val normalizedIncoming = courses.map { it.forSemester(semesterId) }
        require(normalizedIncoming == preview.incomingCourses) { "导入内容已变化，请重新预览后导入" }
        val archiveId = idFactory()
        database.withTransaction {
            val current = readSnapshot(semesterId)
            check(current.stateToken() == preview.expectedStateToken) {
                "课表、学期信息、考试、调课或导入记录已变化，请重新预览后导入"
            }
            insertArchive(archiveId, REASON_IMPORT_REPLACE, current)
            courseDao.deleteCoursesBySemester(semesterId)
            if (normalizedIncoming.isNotEmpty()) {
                courseDao.insertCourses(normalizedIncoming.map(CourseEntity::fromDomain))
            }
            archiveDao.upsertImportRecord(
                TimetableImportRecordEntity(
                    semesterId = semesterId,
                    payloadJson = recordsJson,
                    updatedAtMillis = nowMillis()
                )
            )
            if (className != null || schoolId != null) semesterDao.updateSemester(
                SemesterEntity.fromDomain(current.semester.copy(className = className?.trim()?.take(120) ?: current.semester.className,
                    schoolId = schoolId ?: current.semester.schoolId))
            )
        }
        return archiveId
    }

    suspend fun deleteSemester(semesterId: Long): String {
        val archiveId = idFactory()
        database.withTransaction {
            val snapshot = readSnapshot(semesterId)
            insertArchive(archiveId, REASON_SEMESTER_DELETE, snapshot)
            semesterDao.deleteSemester(SemesterEntity.fromDomain(snapshot.semester))
            if (snapshot.semester.isCurrent) {
                val alternate = semesterDao.getLatestSemesterSync()
                if (alternate == null) {
                    check(semesterDao.getCurrentSemesterSync() == null) { "删除后当前课表状态无效" }
                } else {
                    semesterDao.setActiveSemester(alternate.id)
                    check(semesterDao.getCurrentSemesterSync()?.id == alternate.id) {
                        "无法切换到候选课表"
                    }
                }
            }
        }
        return archiveId
    }

    /**
     * Restores to a newly generated semester id. A restored archive is consumed logically:
     * repeated calls return the first restored id and never create another copy.
     */
    suspend fun restoreArchive(archiveId: String): Long = database.withTransaction {
        val archive = requireNotNull(archiveDao.getArchive(archiveId)) { "恢复记录不存在" }
        archive.restoredSemesterId?.let { return@withTransaction it }
        check(archive.expiresAtMillis > nowMillis()) { "恢复记录已过期" }
        val snapshot = snapshotJson.decodeFromString<TimetableSnapshot>(archive.snapshotJson)
        check(snapshot.schemaVersion == SNAPSHOT_SCHEMA_VERSION) { "恢复记录版本不受支持" }
        val hasCurrentSemester = semesterDao.getCurrentSemesterSync() != null
        val restoredSemesterId = semesterDao.insertSemester(
            SemesterEntity.fromDomain(
                snapshot.semester.copy(
                    id = 0,
                    isCurrent = !hasCurrentSemester
                )
            )
        )

        val restoredCourseIds = buildMap<Long, Long> {
            snapshot.courses.forEach { course ->
                check(course.id != 0L) { "恢复记录中的课程标识无效" }
                put(
                    course.id,
                    courseDao.insertCourse(
                        CourseEntity.fromDomain(course.copy(id = 0, semesterId = restoredSemesterId))
                    )
                )
            }
        }
        snapshot.overrides.forEach { override ->
            val restoredCourseId = requireNotNull(restoredCourseIds[override.courseId]) {
                "恢复记录中的调课未找到对应课程"
            }
            overrideDao.setOverride(
                CourseOverrideEntity.fromDomain(
                    override.copy(id = 0, courseId = restoredCourseId)
                )
            )
        }
        if (snapshot.exams.isNotEmpty()) {
            examDao.insertExams(
                snapshot.exams.map { exam ->
                    ExamEntity.fromDomain(exam.copy(id = 0, semesterId = restoredSemesterId))
                }
            )
        }
        snapshot.importRecord?.let { record ->
            archiveDao.upsertImportRecord(
                TimetableImportRecordEntity(
                    semesterId = restoredSemesterId,
                    payloadJson = record.payloadJson,
                    updatedAtMillis = record.updatedAtMillis
                )
            )
        }
        check(archiveDao.markRestored(archiveId, restoredSemesterId) == 1) {
            "恢复记录状态已变化"
        }
        val currentSemester = semesterDao.getCurrentSemesterSync()
        if (hasCurrentSemester) {
            check(currentSemester?.id != restoredSemesterId) { "恢复不应替换当前课表" }
        } else {
            check(currentSemester?.id == restoredSemesterId) { "恢复后当前课表状态无效" }
        }
        restoredSemesterId
    }

    suspend fun permanentlyDeleteArchive(archiveId: String) {
        archiveDao.deleteArchive(archiveId)
    }

    suspend fun cleanupExpiredArchives(nowMillis: Long = this.nowMillis()): Int =
        archiveDao.deleteExpiredArchives(nowMillis)

    private suspend fun readSnapshot(semesterId: Long): TimetableSnapshot {
        val semester = requireNotNull(semesterDao.getSemesterById(semesterId)) { "学期不存在" }
        val importRecord = archiveDao.getImportRecord(semesterId)
        return TimetableSnapshot(
            semester = semester.toDomain(),
            courses = courseDao.getCoursesBySemesterSync(semesterId)
                .sortedBy { it.id }
                .map(CourseEntity::toDomain),
            overrides = overrideDao.getOverridesForSemesterSync(semesterId)
                .sortedBy { it.id }
                .map(CourseOverrideEntity::toDomain),
            exams = examDao.getExamsBySemesterSync(semesterId)
                .sortedBy { it.id }
                .map(ExamEntity::toDomain),
            importRecord = importRecord?.let {
                ImportRecordSnapshot(it.payloadJson, it.updatedAtMillis)
            }
        )
    }

    private suspend fun insertArchive(
        archiveId: String,
        reason: String,
        snapshot: TimetableSnapshot
    ) {
        require(archiveId.isNotBlank()) { "恢复记录标识不能为空" }
        val createdAt = nowMillis()
        archiveDao.insertArchive(
            TimetableArchiveEntity(
                id = archiveId,
                semesterName = snapshot.semester.name,
                reason = reason,
                createdAtMillis = createdAt,
                expiresAtMillis = createdAt + RETENTION_MILLIS,
                snapshotJson = snapshotJson.encodeToString(snapshot)
            )
        )
    }

    private fun Course.forSemester(semesterId: Long): Course = copy(id = 0, semesterId = semesterId)

    private fun TimetableSnapshot.stateToken(): String {
        val bytes = snapshotJson.encodeToString(this).toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    }

    private fun com.example.npucourse.data.local.entity.TimetableArchiveSummary.toDomain() = TimetableArchive(
        id = id,
        semesterName = semesterName,
        reason = reason,
        createdAtMillis = createdAtMillis,
        expiresAtMillis = expiresAtMillis,
        restoredSemesterId = restoredSemesterId
    )

    companion object {
        const val REASON_IMPORT_REPLACE = "IMPORT_REPLACE"
        const val REASON_SEMESTER_DELETE = "SEMESTER_DELETE"
        const val RETENTION_MILLIS = 30L * 24L * 60L * 60L * 1_000L
        private const val EMPTY_RECORDS_JSON = "[]"
        private const val SNAPSHOT_SCHEMA_VERSION = 1
        private val snapshotJson = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }
}

@Serializable
private data class TimetableSnapshot(
    val schemaVersion: Int = 1,
    val semester: Semester,
    val courses: List<Course>,
    val overrides: List<CourseOverride>,
    val exams: List<Exam>,
    val importRecord: ImportRecordSnapshot? = null
)

@Serializable
private data class ImportRecordSnapshot(
    val payloadJson: String,
    val updatedAtMillis: Long
)
