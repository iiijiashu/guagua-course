package com.example.npucourse.widget

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.example.npucourse.MainActivity
import kotlinx.coroutines.CancellationException

class TodayScheduleGlanceWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(
            DpSize(180.dp, 110.dp),
            DpSize(250.dp, 160.dp),
            DpSize(320.dp, 220.dp)
        )
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // A failed load must still render content, otherwise the widget stays on its
        // initial loading layout until the next successful update.
        val snapshot = try {
            WidgetScheduleLoader.load(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("TodayScheduleGlanceWidget", "Schedule load failed", error)
            WidgetScheduleLoader.fallbackSnapshot()
        }
        provideContent {
            GlanceTheme {
                TodayWidgetContent(snapshot)
            }
        }
    }
}

@Composable
private fun TodayWidgetContent(snapshot: WidgetScheduleSnapshot) {
    val size = LocalSize.current
    val maxRows = when {
        size.height < 145.dp -> 1
        size.height < 195.dp -> 2
        else -> 4
    }
    val dayLabel = dayName(snapshot.now.dayOfWeek.value)
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(widgetSurfaceColor(snapshot.backgroundAlpha))
            .cornerRadius(20.dp)
            .clickable(actionStartActivity<MainActivity>())
            .padding(14.dp)
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = GlanceModifier
                    .width(4.dp)
                    .height(34.dp)
                    .background(GlanceTheme.colors.primary)
                    .cornerRadius(2.dp)
            ) {}
            Spacer(GlanceModifier.width(9.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(
                    text = "TODAY / $dayLabel",
                    style = TextStyle(
                        color = GlanceTheme.colors.primary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
                Text(
                    text = snapshot.currentWeek?.let { "第 $it 周" } ?: "非教学周",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
            Text(
                text = "${snapshot.todayCourses.size} 门",
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 12.sp
                )
            )
        }

        Spacer(GlanceModifier.height(9.dp))
        Box(
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(1.dp)
                .background(GlanceTheme.colors.onSurfaceVariant)
        ) {}
        Spacer(GlanceModifier.height(7.dp))

        if (snapshot.todayCourses.isEmpty()) {
            EmptyTodayContent(hasSemester = snapshot.semester != null)
        } else {
            snapshot.todayCourses.take(maxRows).forEach { occurrence ->
                TodayCourseRow(occurrence)
            }
            val hiddenCount = snapshot.todayCourses.size - maxRows
            if (hiddenCount > 0) {
                Text(
                    text = "还有 $hiddenCount 门课程",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 10.sp
                    ),
                    modifier = GlanceModifier.padding(top = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun TodayCourseRow(occurrence: WidgetCourseOccurrence) {
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = occurrence.startText,
            style = TextStyle(
                color = GlanceTheme.colors.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            ),
            modifier = GlanceModifier.width(50.dp)
        )
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = occurrence.course.displayShortTitle,
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            )
            Text(
                text = "${occurrence.room} · ${occurrence.startSection}-${occurrence.endSection} 节",
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 10.sp
                )
            )
        }
    }
}

@Composable
private fun EmptyTodayContent(hasSemester: Boolean) {
    Column(
        modifier = GlanceModifier.fillMaxWidth().padding(top = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (hasSemester) "今日没有课程" else "尚未设置当前学期",
            style = TextStyle(
                color = GlanceTheme.colors.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        )
        Text(
            text = if (hasSemester) "点击查看本周课表" else "点击进入应用完成设置",
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 10.sp
            )
        )
    }
}

internal fun dayName(day: Int): String =
    listOf("", "周一", "周二", "周三", "周四", "周五", "周六", "周日")
        .getOrElse(day) { "今日" }

/** Keeps the 2.0.1 provider identity so launcher bindings survive an in-place upgrade. */
class TodayScheduleWidgetProvider : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayScheduleGlanceWidget()
}
