package com.example.npucourse.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.example.npucourse.MainActivity
import com.example.npucourse.data.local.AppDatabase
import com.example.npucourse.domain.model.ScheduleConfig
import java.util.Calendar

class TodayScheduleGlanceWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val db = AppDatabase.getInstance(context)
        val semester = db.semesterDao().getCurrentSemesterSync()?.toDomain()
        val allCourses = if (semester != null) {
            db.courseDao().getCoursesBySemesterSync(semester.id).map { it.toDomain() }
        } else emptyList()

        val cal = Calendar.getInstance()
        val nowMillis = cal.timeInMillis
        val currentDay = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            Calendar.SUNDAY -> 7
            else -> 1
        }

        val currentWeek = if (semester != null && nowMillis >= semester.startMillis) {
            ((nowMillis - semester.startMillis) / (7L * 24 * 3600 * 1000)).toInt() + 1
        } else 1

        val todayCourses = allCourses.filter {
            it.weekday == currentDay && it.isActiveInWeek(currentWeek)
        }.sortedBy { it.startSection }

        val schedule = if (semester != null) ScheduleConfig.getSchedule(semester.campus) else ScheduleConfig.changAnSchedule

        provideContent {
            GlanceTheme {
                TodayWidgetContent(
                    weekNumber = currentWeek,
                    dayOfWeek = currentDay,
                    courses = todayCourses,
                    schedule = schedule
                )
            }
        }
    }

    @Composable
    private fun TodayWidgetContent(
        weekNumber: Int,
        dayOfWeek: Int,
        courses: List<com.example.npucourse.domain.model.Course>,
        schedule: List<com.example.npucourse.domain.model.SectionTime>
    ) {
        val dayNames = listOf("", "周一", "周二", "周三", "周四", "周五", "周六", "周日")
        val dayLabel = dayNames.getOrElse(dayOfWeek) { "今日" }

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(GlanceTheme.colors.surface)
                .cornerRadius(24.dp)
                .padding(14.dp)
                .clickable(actionStartActivity<MainActivity>())
        ) {
            // Header
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "第 $weekNumber 周 · $dayLabel",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = GlanceModifier.defaultWeight()
                )
                Text(
                    text = "${courses.size} 节课",
                    style = TextStyle(
                        color = GlanceTheme.colors.primary,
                        fontSize = 12.sp
                    )
                )
            }

            Spacer(modifier = GlanceModifier.height(8.dp))

            if (courses.isEmpty()) {
                Box(
                    modifier = GlanceModifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "🎉 今日无课，享受充实的一天！",
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 13.sp
                        )
                    )
                }
            } else {
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    courses.take(3).forEach { c ->
                        val startSec = schedule.firstOrNull { it.section == c.startSection }?.startTime ?: "--:--"
                        val endSec = schedule.firstOrNull { it.section == c.endSection }?.endTime ?: "--:--"

                        Row(
                            modifier = GlanceModifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "$startSec-$endSec",
                                style = TextStyle(
                                    color = GlanceTheme.colors.primary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                modifier = GlanceModifier.width(72.dp)
                            )
                            Column(modifier = GlanceModifier.defaultWeight()) {
                                Text(
                                    text = c.displayShortTitle,
                                    maxLines = 1,
                                    style = TextStyle(
                                        color = GlanceTheme.colors.onSurface,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                )
                                Text(
                                    text = "📍 ${c.room}",
                                    maxLines = 1,
                                    style = TextStyle(
                                        color = GlanceTheme.colors.onSurfaceVariant,
                                        fontSize = 11.sp
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

class TodayScheduleGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayScheduleGlanceWidget()
}

class NextCourseGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayScheduleGlanceWidget()
}
