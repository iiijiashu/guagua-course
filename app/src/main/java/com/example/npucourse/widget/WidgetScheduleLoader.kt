package com.example.npucourse.widget

import android.content.Context
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.glance.appwidget.updateAll
import androidx.glance.color.ColorProvider
import com.example.npucourse.data.local.AppDatabase
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import com.example.npucourse.domain.schedule.EffectiveCourseOccurrence
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException

internal data class WidgetCourseOccurrence(
    val course: Course,
    val date: LocalDate,
    val week: Int,
    val weekday: Int,
    val startSection: Int,
    val endSection: Int,
    val room: String,
    val startText: String,
    val endText: String,
    val startDateTime: ZonedDateTime,
    val endDateTime: ZonedDateTime
)

internal data class WidgetScheduleSnapshot(
    val semester: Semester?,
    val now: ZonedDateTime,
    val backgroundAlpha: Float,
    val currentWeek: Int?,
    val todayCourses: List<WidgetCourseOccurrence>,
    val nextCourse: WidgetCourseOccurrence?
)

internal object WidgetScheduleLoader {
    private const val NEXT_LOOKAHEAD_DAYS = 14L

    /** Rendered when loading throws so the widget never sticks on its loading layout. */
    fun fallbackSnapshot(now: ZonedDateTime = ZonedDateTime.now()): WidgetScheduleSnapshot =
        WidgetScheduleSnapshot(
            semester = null,
            now = now,
            backgroundAlpha = 1f,
            currentWeek = null,
            todayCourses = emptyList(),
            nextCourse = null
        )

    suspend fun load(
        context: Context,
        now: ZonedDateTime = ZonedDateTime.now()
    ): WidgetScheduleSnapshot {
        val appContext = context.applicationContext
        val backgroundAlpha = SettingsRepository(appContext).settingsFlow.first()
            .widgetBackgroundAlpha
            .coerceIn(0.55f, 1f)
        val db = AppDatabase.getInstance(appContext)
        val semester = db.semesterDao().getCurrentSemesterSync()?.toDomain()
            ?: return WidgetScheduleSnapshot(
                semester = null,
                now = now,
                backgroundAlpha = backgroundAlpha,
                currentWeek = null,
                todayCourses = emptyList(),
                nextCourse = null
            )
        val courses = db.courseDao().getCoursesBySemesterSync(semester.id).map { it.toDomain() }
        val overrides = db.courseOverrideDao()
            .getOverridesForSemesterSync(semester.id)
            .map { it.toDomain() }
        val zone = now.zone
        val todayCourses = occurrencesForDate(semester, courses, overrides, now.toLocalDate(), zone)
        val nextCourse = (0L..NEXT_LOOKAHEAD_DAYS)
            .asSequence()
            .flatMap { dayOffset ->
                occurrencesForDate(
                    semester,
                    courses,
                    overrides,
                    now.toLocalDate().plusDays(dayOffset),
                    zone
                ).asSequence()
            }
            .firstOrNull { occurrence ->
                occurrence.endDateTime.isAfter(now)
            }
        return WidgetScheduleSnapshot(
            semester = semester,
            now = now,
            backgroundAlpha = backgroundAlpha,
            currentWeek = CourseOccurrenceResolver.weekFor(semester, now.toLocalDate(), zone),
            todayCourses = todayCourses,
            nextCourse = nextCourse
        )
    }

    private fun occurrencesForDate(
        semester: Semester,
        courses: List<Course>,
        overrides: List<CourseOverride>,
        date: LocalDate,
        zone: ZoneId
    ): List<WidgetCourseOccurrence> {
        val resolution = CourseOccurrenceResolver.forDate(
            semester = semester,
            courses = courses,
            overrides = overrides,
            date = date,
            zone = zone
        )
        if (resolution.issues.isNotEmpty()) {
            Log.w(TAG, "Ignored ${resolution.issues.size} invalid timetable occurrences")
        }
        val schedule = ScheduleConfig.getSchedule(semester.scheduleProfile, date)
        return resolution.occurrences.mapNotNull { occurrence ->
            occurrence.toWidgetOccurrence(schedule, date, zone)
        }
    }

    private fun EffectiveCourseOccurrence.toWidgetOccurrence(
        schedule: List<com.example.npucourse.domain.model.SectionTime>,
        date: LocalDate,
        zone: ZoneId
    ): WidgetCourseOccurrence? {
            val start = schedule.firstOrNull { it.section == startSection } ?: return null
            val end = schedule.firstOrNull { it.section == endSection } ?: return null
            val startTime = LocalTime.of(start.startMinutes / 60, start.startMinutes % 60)
            val endTime = LocalTime.of(end.endMinutes / 60, end.endMinutes % 60)
            return WidgetCourseOccurrence(
                course = course,
                date = date,
                week = week,
                weekday = weekday,
                startSection = startSection,
                endSection = endSection,
                room = room,
                startText = start.startTime,
                endText = end.endTime,
                startDateTime = date.atTime(startTime).atZone(zone),
                endDateTime = date.atTime(endTime).atZone(zone)
            )
    }

    private const val TAG = "WidgetScheduleLoader"
}

internal fun widgetSurfaceColor(alpha: Float): androidx.glance.unit.ColorProvider = ColorProvider(
    day = Color(0xFFF7F8FA).copy(alpha = alpha),
    night = Color(0xFF12161A).copy(alpha = alpha)
)

/** Refreshes both providers without letting launcher-specific failures affect reminders. */
object TimetableWidgetUpdater {
    suspend fun updateAll(context: Context) {
        try {
            TodayScheduleGlanceWidget().updateAll(context.applicationContext)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Today widget update failed", error)
        }
        try {
            NextCourseGlanceWidget().updateAll(context.applicationContext)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Next-course widget update failed", error)
        }
    }

    private const val TAG = "TimetableWidgetUpdater"
}
