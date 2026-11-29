package com.example.npucourse.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.appwidget.action.actionStartActivity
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
        nextWidgetRefresh.provide(load = { loadSnapshot(context) }) { snapshots ->
            provideContent {
                val snapshot by snapshots.collectAsState()
                val palette = remember(snapshot.appearance) { WidgetPalette(snapshot.appearance) }
                NextCourseContent(context, snapshot, palette)
            }
        }
    }

    private suspend fun loadSnapshot(context: Context): WidgetScheduleSnapshot =
        // A failed load must still render content, otherwise the widget stays on its
        // initial loading layout until the next successful update.
        try {
            WidgetScheduleLoader.load(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("NextCourseGlanceWidget", "Schedule load failed", error)
            WidgetScheduleLoader.fallbackSnapshot()
        }
}

@OptIn(ExperimentalGlanceApi::class)
@Composable
private fun NextCourseContent(context: Context, snapshot: WidgetScheduleSnapshot, palette: WidgetPalette) {
    val size = LocalSize.current
    val occurrence = snapshot.nextCourse
    val tomorrow = occurrence?.date == snapshot.now.toLocalDate().plusDays(1)
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(palette.surface)
            .cornerRadius(20.dp)
            .clickable(actionStartActivity(widgetDestination(context, if (tomorrow) "timetable" else "today")))
            .padding(14.dp)
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = (snapshot.currentWeek?.let { "第 $it 周 · " } ?: "") + dayName(snapshot.now.dayOfWeek.value),
                style = TextStyle(
                    color = palette.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                ),
                modifier = GlanceModifier.defaultWeight()
            )
            if (occurrence != null) {
                WidgetPill(
                    text = if (tomorrow) "明日首课" else occurrence.statusText(snapshot),
                    background = palette.accentContainer,
                    foreground = palette.onAccentContainer,
                )
            }
        }
        Spacer(GlanceModifier.height(8.dp))

        if (courseWidgetStatus(snapshot) == "今日课程已结束") {
            Text("今日课程已结束", style = TextStyle(color = palette.subtitle, fontSize = 11.sp))
        }
        if (occurrence == null) {
            EmptyNextCourse(hasSemester = snapshot.semester != null, palette = palette)
        } else {
            Row(
                modifier = GlanceModifier.fillMaxWidth()
                    .background(palette.innerCard)
                    .cornerRadius(snapshot.appearance.cardCornerRadiusDp.dp)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = GlanceModifier
                        .width(4.dp)
                        .height(if (size.height < 135.dp) 48.dp else 64.dp)
                        .background(palette.courseStripe(occurrence.course.colorHex))
                        .cornerRadius(2.dp)
                ) {}
                Spacer(GlanceModifier.width(10.dp))
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = occurrence.course.displayShortTitle,
                        maxLines = if (size.width < 200.dp) 1 else 2,
                        style = TextStyle(
                            color = palette.title,
                            fontSize = if (size.width < 200.dp) 14.sp else 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Spacer(GlanceModifier.height(3.dp))
                    Text(
                        text = occurrence.room,
                        maxLines = 1,
                        style = TextStyle(
                            color = palette.subtitle,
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
                                color = palette.accent,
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
private fun EmptyNextCourse(hasSemester: Boolean, palette: WidgetPalette) {
    Column(
        modifier = GlanceModifier.fillMaxWidth().padding(top = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (hasSemester) "未来两周没有课程" else "尚未设置当前学期",
            style = TextStyle(
                color = palette.title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        )
        Text(
            text = "点击打开瓜瓜课程表",
            style = TextStyle(
                color = palette.subtitle,
                fontSize = 11.sp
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

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        nextWidgetRefresh.requestReload()
        super.onUpdate(context, appWidgetManager, appWidgetIds)
    }
}
