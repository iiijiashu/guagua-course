package com.example.npucourse.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.data.local.entity.CourseEntity
import com.example.npucourse.data.local.entity.CourseOverrideEntity
import com.example.npucourse.data.local.entity.SemesterEntity
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.ScheduleProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScheduleProfileGuardTest {

    @Test
    fun activeSection13OverrideBlocksAtomicDowngrade() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            database.semesterDao().insertSemester(semester())
            database.courseDao().insertCourse(course())
            val overrideId = database.courseOverrideDao().setOverride(
                CourseOverrideEntity(
                    courseId = COURSE_ID,
                    week = 2,
                    targetDay = 3,
                    targetStartSection = 13,
                    targetEndSection = 13,
                    targetRoom = "教东A102"
                )
            )

            val blocked = database.semesterDao().updateScheduleProfileIfCompatible(
                semesterId = SEMESTER_ID,
                campus = CampusType.YOU_YI.name,
                scheduleProfile = ScheduleProfile.YOU_YI_12.name,
                maxSection = 12
            )

            assertEquals(1, blocked)
            assertEquals(
                ScheduleProfile.CHANG_AN_OFFICIAL_13.name,
                database.semesterDao().getSemesterById(SEMESTER_ID)?.scheduleProfile
            )

            database.courseOverrideDao().setOverride(
                CourseOverrideEntity(
                    id = overrideId,
                    courseId = COURSE_ID,
                    week = 2,
                    targetDay = 3,
                    targetStartSection = 13,
                    targetEndSection = 13,
                    targetRoom = "教东A102",
                    isCancelled = true
                )
            )
            val updated = database.semesterDao().updateScheduleProfileIfCompatible(
                semesterId = SEMESTER_ID,
                campus = CampusType.YOU_YI.name,
                scheduleProfile = ScheduleProfile.YOU_YI_12.name,
                maxSection = 12
            )

            assertEquals(0, updated)
            assertEquals(
                ScheduleProfile.YOU_YI_12.name,
                database.semesterDao().getSemesterById(SEMESTER_ID)?.scheduleProfile
            )
        } finally {
            database.close()
        }
    }

    private fun semester() = SemesterEntity(
        id = SEMESTER_ID,
        name = "测试学期",
        startMillis = 1788105600000,
        campus = CampusType.CHANG_AN.name,
        scheduleProfile = ScheduleProfile.CHANG_AN_OFFICIAL_13.name,
        totalWeeks = 20,
        isCurrent = true
    )

    private fun course() = CourseEntity(
        id = COURSE_ID,
        semesterId = SEMESTER_ID,
        name = "工程数学",
        weekday = 1,
        startSection = 1,
        endSection = 2,
        startWeek = 1,
        endWeek = 16,
        weekMode = 0,
        colorHex = 0xFF1E88E5L
    )

    private companion object {
        const val SEMESTER_ID = 1L
        const val COURSE_ID = 10L
    }
}
