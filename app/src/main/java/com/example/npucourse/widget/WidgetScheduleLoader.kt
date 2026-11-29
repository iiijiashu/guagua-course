package com.example.npucourse.widget

import android.content.Context
import android.util.Log
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.glance.appwidget.updateAll
import androidx.glance.color.ColorProvider
import com.example.npucourse.data.local.AppDatabase
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.data.preferences.ThemeMode
import com.example.npucourse.data.preferences.ThemeStyle
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import com.example.npucourse.domain.schedule.EffectiveCourseOccurrence
import com.example.npucourse.ui.theme.amoledColorScheme
import com.example.npucourse.ui.theme.themeColorScheme
import com.example.npucourse.ui.theme.withAccentColor
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

private val defaultSettings = AppSettings()

internal data class WidgetAppearance(
    val backgroundAlpha: Float = defaultSettings.widgetBackgroundAlpha,
    val themeStyle: ThemeStyle = defaultSettings.themeStyle,
    val themeMode: ThemeMode = defaultSettings.themeMode,
    val customAccentColor: Long = defaultSettings.customAccentColor,
    val cardCornerRadiusDp: Int = defaultSettings.cardCornerRadiusDp
)

internal fun widgetAppearance(settings: AppSettings): WidgetAppearance = WidgetAppearance(
    backgroundAlpha = settings.widgetBackgroundAlpha.coerceIn(0.55f, 1f)
        .takeUnless { it.isNaN() } ?: defaultSettings.widgetBackgroundAlpha,
    themeStyle = settings.themeStyle,
    themeMode = settings.themeMode,
    customAccentColor = settings.customAccentColor,
    cardCornerRadiusDp = settings.cardCornerRadiusDp
)

internal suspend fun loadWidgetAppearance(context: Context): WidgetAppearance = try {
    widgetAppearance(SettingsRepository(context.applicationContext).settingsFlow.first())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Log.w("WidgetAppearance", "Widget appearance read failed", failure)
    WidgetAppearance()
}

internal class WidgetPalette(appearance: WidgetAppearance) {
    private val day = appearance.colorScheme(systemDark = false)
    private val night = appearance.colorScheme(systemDark = true)

    val surface = colors { surface.copy(alpha = appearance.backgroundAlpha) }
    val innerCard = colors { surfaceContainer }
    val activeCard = colors { lerp(surfaceContainer, primaryContainer, 0.42f) }
    val accent = colors { primary }
    val onAccent = colors { onPrimary }
    val accentContainer = colors { primaryContainer }
    val onAccentContainer = colors { onPrimaryContainer }
    val title = colors { onSurface }
    val subtitle = colors { onSurfaceVariant }
    val hairline = colors { outlineVariant.copy(alpha = 0.32f) }

    fun courseStripe(colorHex: Long) = colors { courseAccentColor(colorHex) }

    private fun colors(color: ColorScheme.() -> Color) =
        ColorProvider(day = day.color(), night = night.color())
}

private fun WidgetAppearance.colorScheme(systemDark: Boolean): ColorScheme {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    val scheme = themeColorScheme(themeStyle, dark).withAccentColor(customAccentColor, dark)
    return if (themeMode == ThemeMode.AMOLED) amoledColorScheme(scheme) else scheme
}

internal fun ColorScheme.courseAccentColor(colorHex: Long): Color =
    Color(colorHex).takeIf { it.alpha > 0f } ?: primary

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
    val nextCourse: WidgetCourseOccurrence?,
    val appearance: WidgetAppearance = WidgetAppearance()
)

internal fun isCourseInProgress(occurrence: WidgetCourseOccurrence, now: ZonedDateTime): Boolean =
    !now.isBefore(occurrence.startDateTime) && occurrence.endDateTime.isAfter(now)

internal fun courseRemainingMinutes(occurrence: WidgetCourseOccurrence, now: ZonedDateTime): Long =
    Duration.between(now, occurrence.endDateTime).toMinutes().coerceAtLeast(1)

internal fun formatCourseTimeHint(occurrence: WidgetCourseOccurrence, now: ZonedDateTime): String {
    if (isCourseInProgress(occurrence, now)) {
        val remaining = courseRemainingMinutes(occurrence, now)
        return "进行中 · 剩 $remaining 分"
    }
    val untilStart = Duration.between(now, occurrence.startDateTime)
    val minutes = untilStart.toMinutes()
    if (occurrence.date == now.toLocalDate() && minutes in 1..60 && untilStart <= Duration.ofHours(1)) {
        return "$minutes 分钟后开始"
    }
    return "${occurrence.startText}–${occurrence.endText}"
}

internal fun todayCountLabel(total: Int, remaining: Int): String = when {
    total <= 0 -> "今日无课"
    remaining <= 0 -> "已完成 $total 门"
    remaining == total -> "共 $total 门"
    else -> "剩 $remaining/$total 门"
}

internal fun courseWidgetStatus(snapshot: WidgetScheduleSnapshot): String = when {
    snapshot.semester == null -> "尚未设置学期"
    snapshot.todayCourses.isEmpty() -> "今日没有课程"
    snapshot.todayCourses.any { isCourseInProgress(it, snapshot.now) } -> "课程进行中"
    snapshot.todayCourses.any { it.startDateTime.isAfter(snapshot.now) } -> "下一节课"
    else -> "今日课程已结束"
}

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
        val appearance = loadWidgetAppearance(appContext)
        val db = AppDatabase.getInstance(appContext)
        val semester = db.semesterDao().getCurrentSemesterSync()?.toDomain()
            ?: return WidgetScheduleSnapshot(
                semester = null,
                now = now,
                backgroundAlpha = appearance.backgroundAlpha,
                currentWeek = null,
                todayCourses = emptyList(),
                nextCourse = null,
                appearance = appearance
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
            backgroundAlpha = appearance.backgroundAlpha,
            currentWeek = CourseOccurrenceResolver.weekFor(semester, now.toLocalDate(), zone),
            todayCourses = todayCourses,
            nextCourse = nextCourse,
            appearance = appearance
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
        return resolution.occurrences
            .mapNotNull { it.toWidgetOccurrence(semester, date, zone) }
            .sortedBy { it.startDateTime }
    }

    private fun EffectiveCourseOccurrence.toWidgetOccurrence(
        semester: Semester,
        date: LocalDate,
        zone: ZoneId
    ): WidgetCourseOccurrence? {
            val start = timeRange(semester, date) ?: return null
            val end = start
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

internal suspend fun widgetBackgroundAlpha(context: Context): Float =
    loadWidgetAppearance(context).backgroundAlpha

internal fun widgetSurfaceColor(alpha: Float): androidx.glance.unit.ColorProvider = ColorProvider(
    day = Color(0xFFF7F8FA).copy(alpha = alpha),
    night = Color(0xFF12161A).copy(alpha = alpha)
)

/** Refreshes both providers without letting launcher-specific failures affect reminders. */
object TimetableWidgetUpdater {
    suspend fun updateAll(context: Context) {
        todayWidgetRefresh.requestReload()
        nextWidgetRefresh.requestReload()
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

object ParcelPickupWidgetUpdater {
    suspend fun updateAll(context: Context) {
        parcelWidgetRefresh.requestReload()
        try {
            ParcelPickupGlanceWidget().updateAll(context.applicationContext)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w("ParcelPickupWidgetUpdater", "Pickup widget update failed", failure)
        }
    }
}
