package com.example.npucourse

import android.app.Application
import com.example.npucourse.data.local.AppDatabase
import com.example.npucourse.data.local.entity.SemesterEntity
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.model.CampusType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Calendar

class NpuCourseApp : Application() {

    lateinit var database: AppDatabase
    lateinit var courseRepository: CourseRepository
    lateinit var semesterRepository: SemesterRepository
    lateinit var settingsRepository: SettingsRepository

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getInstance(this)
        courseRepository = CourseRepository(database.courseDao())
        semesterRepository = SemesterRepository(database.semesterDao())
        settingsRepository = SettingsRepository(this)

        // 首次启动初始化默认西工大学期
        CoroutineScope(Dispatchers.IO).launch {
            val current = semesterRepository.getCurrentSemesterSync()
            if (current == null) {
                val cal = Calendar.getInstance().apply {
                    set(Calendar.MONTH, Calendar.SEPTEMBER)
                    set(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                }
                semesterRepository.insertSemester(
                    com.example.npucourse.domain.model.Semester(
                        name = "2026-2027学年秋季学期",
                        startMillis = cal.timeInMillis,
                        campus = CampusType.CHANG_AN,
                        totalWeeks = 20,
                        isCurrent = true
                    )
                )
            }
        }
    }
}
