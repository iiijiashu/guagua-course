package com.example.npucourse.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.data.local.entity.CourseEntity
import com.example.npucourse.data.local.entity.CourseOverrideEntity
import com.example.npucourse.data.local.entity.ExamEntity
import com.example.npucourse.data.local.entity.SemesterEntity
import com.example.npucourse.data.local.entity.TimetableImportRecordEntity
import com.example.npucourse.data.repository.TimetableArchiveRepository
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.SectionTime
import com.example.npucourse.domain.model.Semester
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TimetableArchiveRepositoryTest {
    @Test
    fun wholeReplacementArchivesManualStateAndRestoresIndependentCopy() = runBlocking {
        withDatabase { db ->
            val now = 1_000L
            val repository = TimetableArchiveRepository(db, { now }, { "replace-archive" })
            val semesterId = db.semesterDao().insertSemester(
                SemesterEntity.fromDomain(semester(id = 0, name = "医学课表"))
            )
            db.courseDao().insertCourse(course(semesterId, id = 10, name = "手工课程"))
            db.courseOverrideDao().setOverride(
                CourseOverrideEntity(
                    id = 20,
                    courseId = 10,
                    week = 3,
                    targetDay = 4,
                    targetStartSection = 5,
                    targetEndSection = 6,
                    targetRoom = "新教室"
                )
            )
            db.examDao().insertExam(
                ExamEntity(
                    id = 30,
                    semesterId = semesterId,
                    courseName = "手工课程",
                    room = "考场",
                    examDate = "2027-01-10",
                    startTime = "09:00",
                    endTime = "11:00"
                )
            )
            db.timetableArchiveDao().upsertImportRecord(
                TimetableImportRecordEntity(semesterId, "[{\"raw\":\"old\"}]", 500L)
            )
            val otherSemesterId = db.semesterDao().insertSemester(
                SemesterEntity(name = "其他学期", startMillis = 1, isCurrent = false)
            )
            db.courseDao().insertCourse(course(otherSemesterId, id = 40, name = "其他课程"))

            val incoming = listOf(course(semesterId, name = "新导入课程").toDomain())
            val preview = repository.previewReplacement(semesterId, incoming)
            assertEquals(1, preview.addedCount)
            assertEquals(1, preview.removedCount)
            val archiveId = repository.replaceSemester(
                semesterId,
                incoming,
                "[{\"raw\":\"new\"}]",
                preview,
                className = "新导入班级",
                schoolId = "xust"
            )

            assertEquals("replace-archive", archiveId)
            assertEquals("xust", db.semesterDao().getSemesterById(semesterId)?.schoolId)
            assertEquals("新导入班级", db.semesterDao().getSemesterById(semesterId)?.className)
            assertEquals(listOf("新导入课程"), db.courseDao().getCoursesBySemesterSync(semesterId).map { it.name })
            assertTrue(db.courseOverrideDao().getOverridesForSemesterSync(semesterId).isEmpty())
            assertEquals(1, db.examDao().getExamsBySemesterSync(semesterId).size)
            assertEquals("[{\"raw\":\"new\"}]", repository.observeImportRecords(semesterId).first())
            assertEquals(listOf("其他课程"), db.courseDao().getCoursesBySemesterSync(otherSemesterId).map { it.name })

            val restoredSemesterId = repository.restoreArchive(archiveId)
            assertNotEquals(semesterId, restoredSemesterId)
            assertEquals(restoredSemesterId, repository.restoreArchive(archiveId))
            val restoredSemester = requireNotNull(db.semesterDao().getSemesterById(restoredSemesterId)).toDomain()
            assertEquals("gmu", restoredSemester.schoolId)
            assertEquals("24级智能医学工程1班", restoredSemester.className)
            assertEquals(listOf(SectionTime(1, "08:00", "08:45")), restoredSemester.customSchedule)
            assertFalse(restoredSemester.isCurrent)
            val restoredCourse = db.courseDao().getCoursesBySemesterSync(restoredSemesterId).single()
            assertEquals("手工课程", restoredCourse.name)
            assertTrue(restoredCourse.isLocallyModified)
            val restoredOverride = db.courseOverrideDao().getOverridesForSemesterSync(restoredSemesterId).single()
            assertEquals(restoredCourse.id, restoredOverride.courseId)
            assertNotEquals(10L, restoredCourse.id)
            assertEquals(restoredSemesterId, db.examDao().getExamsBySemesterSync(restoredSemesterId).single().semesterId)
            assertEquals("[{\"raw\":\"old\"}]", repository.observeImportRecords(restoredSemesterId).first())
        }
    }

    @Test
    fun stalePreviewRejectsReplacementWithoutCreatingBackup() = runBlocking {
        withDatabase { db ->
            val repository = TimetableArchiveRepository(db, { 1_000L }, { "stale" })
            val semesterId = db.semesterDao().insertSemester(SemesterEntity(name = "当前", startMillis = 0))
            db.courseDao().insertCourse(course(semesterId, id = 10, name = "原课程"))
            val incoming = listOf(course(semesterId, name = "新课程").toDomain())
            val preview = repository.previewReplacement(semesterId, incoming)
            db.courseDao().insertCourse(course(semesterId, id = 11, name = "后来新增"))

            var rejected = false
            try {
                repository.replaceSemester(semesterId, incoming, "[]", preview)
            } catch (_: IllegalStateException) {
                rejected = true
            }

            assertTrue(rejected)
            assertEquals(
                setOf("原课程", "后来新增"),
                db.courseDao().getCoursesBySemesterSync(semesterId).map { it.name }.toSet()
            )
            assertTrue(repository.observeArchives().first().isEmpty())
        }
    }

    @Test
    fun archiveInsertFailureRollsBackReplacement() = runBlocking {
        withDatabase { db ->
            val repository = TimetableArchiveRepository(db, { 1_000L }, { "collision" })
            val semesterId = db.semesterDao().insertSemester(SemesterEntity(name = "当前", startMillis = 0))
            db.courseDao().insertCourse(course(semesterId, id = 10, name = "第一版"))
            val second = listOf(course(semesterId, name = "第二版").toDomain())
            repository.replaceSemester(
                semesterId,
                second,
                "[]",
                repository.previewReplacement(semesterId, second)
            )
            val third = listOf(course(semesterId, name = "第三版").toDomain())

            var rejected = false
            try {
                repository.replaceSemester(
                    semesterId,
                    third,
                    "[]",
                    repository.previewReplacement(semesterId, third)
                )
            } catch (_: Exception) {
                rejected = true
            }

            assertTrue(rejected)
            assertEquals(listOf("第二版"), db.courseDao().getCoursesBySemesterSync(semesterId).map { it.name })
            assertEquals(1, repository.observeArchives().first().size)
        }
    }

    @Test
    fun deletingActiveSemesterSelectsAlternateAndLastSemesterCanBeRestored() = runBlocking {
        withDatabase { db ->
            var nextId = 0
            val repository = TimetableArchiveRepository(db, { 1_000L }) { "delete-${nextId++}" }
            val activeId = db.semesterDao().insertSemester(SemesterEntity(name = "当前", startMillis = 0))
            val alternateId = db.semesterDao().insertSemester(
                SemesterEntity(name = "候选", startMillis = 1, isCurrent = false)
            )

            repository.deleteSemester(activeId)
            assertEquals(alternateId, db.semesterDao().getCurrentSemesterSync()?.id)
            val lastArchive = repository.deleteSemester(alternateId)
            assertNull(db.semesterDao().getCurrentSemesterSync())
            assertEquals(0, db.semesterDao().countSemesters())

            val restoredId = repository.restoreArchive(lastArchive)
            assertEquals(restoredId, db.semesterDao().getCurrentSemesterSync()?.id)
            assertEquals(1, db.semesterDao().countSemesters())
            repository.permanentlyDeleteArchive(lastArchive)
            assertTrue(repository.observeArchives().first().none { it.id == lastArchive })
        }
    }

    @Test
    fun expiredArchivesArePermanentlyErased() = runBlocking {
        withDatabase { db ->
            var now = 1_000L
            val repository = TimetableArchiveRepository(db, { now }, { "expiring" })
            val semesterId = db.semesterDao().insertSemester(SemesterEntity(name = "过期", startMillis = 0))
            repository.deleteSemester(semesterId)
            now += TimetableArchiveRepository.RETENTION_MILLIS

            assertEquals(1, repository.cleanupExpiredArchives())
            assertTrue(repository.observeArchives().first().isEmpty())
        }
    }

    private suspend fun withDatabase(block: suspend (AppDatabase) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            block(database)
        } finally {
            database.close()
        }
    }

    private fun semester(id: Long, name: String) = Semester(
        id = id,
        name = name,
        startMillis = 1788105600000,
        campus = CampusType.CUSTOM,
        scheduleProfile = ScheduleProfile.CUSTOM,
        totalWeeks = 18,
        isCurrent = true,
        customSchedule = listOf(SectionTime(1, "08:00", "08:45")),
        schoolId = "gmu",
        className = "24级智能医学工程1班"
    )

    private fun course(
        semesterId: Long,
        id: Long = 0,
        name: String
    ) = CourseEntity(
        id = id,
        semesterId = semesterId,
        name = name,
        weekday = 1,
        startSection = 1,
        endSection = 2,
        startWeek = 1,
        endWeek = 16,
        weekMode = 0,
        colorHex = 0xFF1E88E5L,
        isLocallyModified = true
    )
}
