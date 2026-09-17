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
import java.time.Duration
import java.time.temporal.ChronoUnit

class NextCourseGlanceWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(
            DpSize(140.dp, 110.dp),
            DpSize(220.dp, 120.dp),
            DpSize(300.dp, 150.dp)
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
            Log.w("NextCourseGlanceWidget", "Schedule load failed", error)
            WidgetScheduleLoader.fallbackSnapshot()
        }
        provideContent {
            GlanceTheme {
                NextCourseContent(snapshot)
            }
        }
    }
}

@Composable
private fun NextCourseContent(snapshot: WidgetScheduleSnapshot) {
    val size = LocalSize.current
    val occurrence = snapshot.nextCourse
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
            Text(
                text = "NEXT COURSE",
                style = TextStyle(
                    color = GlanceTheme.colors.primary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                ),
                modifier = GlanceModifier.defaultWeight()
            )
            if (occurrence != null) {
                Text(
                    text = occurrence.statusText(snapshot),
                    maxLines = 1,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 10.sp
                    )
                )
            }
        }
        Spacer(GlanceModifier.height(8.dp))

        if (occurrence == null) {
            EmptyNextCourse(hasSemester = snapshot.semester != null)
        } else {
            Row(modifier = GlanceModifier.fillMaxWidth()) {
                Box(
                    modifier = GlanceModifier
                        .width(4.dp)
                        .height(if (size.height < 135.dp) 54.dp else 70.dp)
                        .background(GlanceTheme.colors.primary)
                        .cornerRadius(2.dp)
                ) {}
                Spacer(GlanceModifier.width(10.dp))
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = occurrence.course.displayShortTitle,
                        maxLines = if (size.width < 200.dp) 1 else 2,
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurface,
                            fontSize = if (size.width < 200.dp) 14.sp else 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Spacer(GlanceModifier.height(3.dp))
                    Text(
                        text = occurrence.room,
                        maxLines = 1,
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    )
                    if (size.height >= 135.dp) {
                        Text(
                            text = "${dayName(occurrence.weekday)} · " +
                                "${occurrence.startText}-${occurrence.endText} · " +
                                "${occurrence.startSection}-${occurrence.endSection} 节",
                            maxLines = 1,
                            style = TextStyle(
                                color = GlanceTheme.colors.primary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyNextCourse(hasSemester: Boolean) {
    Column(
        modifier = GlanceModifier.fillMaxWidth().padding(top = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (hasSemester) "未来两周没有课程" else "尚未设置当前学期",
            style = TextStyle(
                color = GlanceTheme.colors.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        )
        Text(
            text = "点击打开瓜瓜课程表",
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 10.sp
            )
        )
    }
}

private fun WidgetCourseOccurrence.statusText(snapshot: WidgetScheduleSnapshot): String {
    if (!startDateTime.isAfter(snapshot.now)) {
        val remaining = Duration.between(snapshot.now, endDateTime).toMinutes().coerceAtLeast(1)
        return "进行中 · ${remaining} 分钟"
    }
    val days = ChronoUnit.DAYS.between(snapshot.now.toLocalDate(), date)
    if (days == 0L) {
        val minutes = Duration.between(snapshot.now, startDateTime).toMinutes().coerceAtLeast(1)
        return if (minutes < 60) "${minutes} 分钟后" else "今天 $startText"
    }
    return if (days == 1L) "明天 $startText" else "${dayName(weekday)} $startText"
}

/** Keeps the 2.0.1 provider identity so launcher bindings survive an in-place upgrade. */
class NextCourseWidgetProvider : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NextCourseGlanceWidget()
}
