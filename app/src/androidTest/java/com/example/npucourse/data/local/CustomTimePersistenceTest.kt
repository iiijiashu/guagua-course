package com.example.npucourse.data.local

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.data.local.entity.CourseEntity
import com.example.npucourse.data.local.entity.SemesterEntity
import com.example.npucourse.domain.model.*
import com.example.npucourse.domain.schedule.CourseEditScope
import com.example.npucourse.domain.importer.CourseImportResolution
import com.example.npucourse.data.repository.CourseRepository
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CustomTimePersistenceTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory())

    @Test fun upgradeFromInstalledSchemaPreservesDataAndExistingOverrides() {
        val name = "custom-time-migration-test"
        helper.createDatabase(name, 7).apply {
            execSQL("INSERT INTO semesters(id,name,startMillis,campus,scheduleProfile,totalWeeks,isCurrent) VALUES(1,'Original',0,'CHANG_AN','CHANG_AN_OFFICIAL_13',20,1)")
            execSQL("INSERT INTO courses(id,semesterId,name,nameEn,room,teacher,weekday,startSection,endSection,startWeek,endWeek,weekMode,customWeeks,colorHex,isLabBlock,credit,note) VALUES(10,1,'Math',NULL,'A','Teacher',1,1,2,1,20,0,'',4280391411,0,3.0,'preserve me')")
            execSQL("INSERT INTO course_overrides(id,courseId,week,targetDay,targetStartSection,targetEndSection,targetRoom,isCancelled) VALUES(30,10,2,3,3,4,'B',0)")
            close()
        }
        helper.runMigrationsAndValidate(name, 8, true, MIGRATION_7_8).use { db ->
            db.query("SELECT note,isLocallyModified,startTime FROM courses WHERE id=10").use {
                assertTrue(it.moveToFirst()); assertEquals("preserve me", it.getString(0)); assertEquals(1, it.getInt(1)); assertTrue(it.isNull(2))
            }
            db.query("SELECT customSchedule FROM semesters WHERE id=1").use { assertTrue(it.moveToFirst()); assertEquals("[]", it.getString(0)) }
            db.query("SELECT targetRoom FROM course_overrides WHERE id=30").use { assertTrue(it.moveToFirst()); assertEquals("B", it.getString(0)) }
        }
    }

    @Test fun scopedWritesAndReimportAreAtomicAndPreserveExplicitTimes() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val semesterId = db.semesterDao().insertSemester(SemesterEntity(name = "Test", startMillis = 0))
            db.semesterDao().updateCustomSchedule(semesterId, listOf(SectionTime(1,"07:40","08:25"), SectionTime(2,"08:35","09:20")))
            val repo = CourseRepository(db.courseDao())
            val imported = Course(semesterId=semesterId,name="Math",weekday=1,startSection=1,endSection=2)
            repo.replaceSemesterCourses(semesterId,listOf(imported))
            val original = repo.getCoursesBySemesterSync(semesterId).single()
            repo.applyScopedEdit(original,original.copy(startTime="10:00",endTime="11:20"),CourseEditScope.ONCE,8,20)
            assertEquals("10:00", repo.getCourseOverrides(original.id).single().startTime)
            repo.replaceSemesterCourses(semesterId,listOf(imported))
            assertEquals("10:00",repo.getCourseOverrides(original.id).single().startTime)
            val remote = imported.copy(room="New school room")
            val choices = mapOf(original.id to CourseImportResolution.USE_REMOTE)
            val preview = repo.previewSemesterImport(semesterId,listOf(remote),choices)
            val changedBase = repo.getCourseById(original.id)!!
            repo.applyScopedEdit(changedBase,changedBase.copy(startTime="12:00",endTime="13:00"),CourseEditScope.ONCE,8,20)
            var rejected = false
            try { repo.replaceSemesterCourses(semesterId,listOf(remote),choices,preview) } catch (_: IllegalStateException) { rejected = true }
            assertTrue("stale consent must be rejected in the transaction",rejected)
            assertEquals("12:00",repo.getCourseOverrides(original.id).single().startTime)
            val refreshed = repo.previewSemesterImport(semesterId,listOf(remote),choices)
            repo.replaceSemesterCourses(semesterId,listOf(remote),choices,refreshed)
            assertTrue(repo.getCourseOverrides(original.id).isEmpty())
            assertEquals("New school room",repo.getCourseById(original.id)?.room)
            assertEquals("07:40",db.semesterDao().getSemesterById(semesterId)?.toDomain()?.customSchedule?.first()?.startTime)
        } finally { db.close() }
    }
}
