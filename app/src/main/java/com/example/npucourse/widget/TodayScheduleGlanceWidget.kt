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
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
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
import java.time.ZonedDateTime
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
        todayWidgetRefresh.provide(load = { loadSnapshot(context) }) { snapshots ->
            provideContent {
                val snapshot by snapshots.collectAsState()
                val palette = remember(snapshot.appearance) { WidgetPalette(snapshot.appearance) }
                TodayWidgetContent(context, snapshot, palette)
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
            Log.w("TodayScheduleGlanceWidget", "Schedule load failed", error)
            WidgetScheduleLoader.fallbackSnapshot()
        }
}

@OptIn(ExperimentalGlanceApi::class)
@Composable
private fun TodayWidgetContent(context: Context, snapshot: WidgetScheduleSnapshot, palette: WidgetPalette) {
    val compact = LocalSize.current.height < 145.dp
    val upcoming = snapshot.todayCourses.filter { it.endDateTime.isAfter(snapshot.now) }
    val tomorrow = snapshot.nextCourse?.takeIf { it.date == snapshot.now.toLocalDate().plusDays(1) }
    val destination = actionStartActivity(widgetDestination(context, if (upcoming.isEmpty()) "timetable" else "today"))
    val cardModifier = GlanceModifier.fillMaxWidth().cornerRadius(snapshot.appearance.cardCornerRadiusDp.dp)
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(palette.surface)
            .cornerRadius(20.dp)
            .padding(if (compact) 6.dp else 10.dp)
    ) {
        TodayHeader(snapshot, upcoming.size, palette, compact, destination)
        Spacer(GlanceModifier.height(if (compact) 3.dp else 7.dp))
        when {
            upcoming.isEmpty() -> EmptyTodayContent(snapshot, tomorrow, palette, cardModifier.clickable(destination))
            compact -> {
                val focused = upcoming.firstOrNull { isCourseInProgress(it, snapshot.now) } ?: upcoming.first()
                TodayCourseCard(focused, snapshot.now, palette, compact = true, cardModifier.clickable(destination))
                if (upcoming.size > 1) {
                    Text(
                        "还有 ${upcoming.size - 1} 门",
                        modifier = GlanceModifier.padding(start = 5.dp).clickable(destination),
                        style = TextStyle(color = palette.subtitle, fontSize = 11.sp),
                        maxLines = 1
                    )
                }
            }
            else -> LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                items(upcoming, itemId = { it.course.id * 100L + it.startSection }) { occurrence ->
                    Box(GlanceModifier.fillMaxWidth().padding(bottom = 5.dp)) {
                        TodayCourseCard(occurrence, snapshot.now, palette, compact = false, cardModifier.clickable(destination))
                    }
                }
            }
        }
    }
}

@Composable
private fun TodayHeader(
    snapshot: WidgetScheduleSnapshot,
    remaining: Int,
    palette: WidgetPalette,
    compact: Boolean,
    destination: Action
) {
    val week = snapshot.currentWeek?.let { "第 $it 周" } ?: "非教学周"
    val day = "$week · ${dayName(snapshot.now.dayOfWeek.value)}"
    val status = courseWidgetStatus(snapshot)
    val count = todayCountLabel(snapshot.todayCourses.size, remaining)
    val dateStyle = TextStyle(color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    val titleStyle = TextStyle(color = palette.title, fontSize = if (compact) 14.sp else 15.sp, fontWeight = FontWeight.Bold)
    val refresh = actionRunCallback<RefreshTodayWidgetAction>()
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(GlanceModifier.width(4.dp).height(30.dp).background(palette.accent).cornerRadius(2.dp)) {}
        Spacer(GlanceModifier.width(if (compact) 4.dp else 7.dp))
        if (compact) {
            Column(GlanceModifier.defaultWeight()) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(day, GlanceModifier.defaultWeight().clickable(destination), style = dateStyle, maxLines = 1)
                    WidgetPill("刷新", palette.innerCard, palette.accent, refresh)
                }
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(status, GlanceModifier.defaultWeight().clickable(destination), style = titleStyle, maxLines = 1)
                    WidgetPill(count, palette.accentContainer, palette.onAccentContainer)
                }
            }
        } else {
            Column(GlanceModifier.defaultWeight().clickable(destination)) {
                Text(day, style = dateStyle, maxLines = 1)
                Text(status, style = titleStyle, maxLines = 1)
            }
            WidgetPill(count, palette.accentContainer, palette.onAccentContainer)
            Spacer(GlanceModifier.width(5.dp))
            WidgetPill("刷新", palette.innerCard, palette.accent, refresh)
        }
    }
}

@Composable
private fun TodayCourseCard(
    occurrence: WidgetCourseOccurrence,
    now: ZonedDateTime,
    palette: WidgetPalette,
    compact: Boolean,
    modifier: GlanceModifier
) {
    val active = isCourseInProgress(occurrence, now)
    val time = formatCourseTimeHint(occurrence, now)
    val roomAndSections = "${occurrence.room} · ${occurrence.startSection}-${occurrence.endSection} 节"
    val titleStyle = TextStyle(color = palette.title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    val detailStyle = TextStyle(color = palette.subtitle, fontSize = 12.sp)
    Row(
        modifier = modifier.background(if (active) palette.activeCard else palette.innerCard)
            .padding(horizontal = if (compact) 5.dp else 8.dp, vertical = if (compact) 2.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            GlanceModifier.width(4.dp).height(if (compact) 28.dp else 34.dp)
                .background(palette.courseStripe(occurrence.course.colorHex)).cornerRadius(2.dp)
        ) {}
        Spacer(GlanceModifier.width(if (compact) 4.dp else 7.dp))
        Column(GlanceModifier.defaultWeight()) {
            if (compact) {
                Text(occurrence.course.displayShortTitle, style = titleStyle, maxLines = 1)
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(roomAndSections, GlanceModifier.defaultWeight(), style = detailStyle, maxLines = 1)
                    WidgetPill(time, palette.accentContainer, palette.onAccentContainer)
                }
            } else {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(occurrence.course.displayShortTitle, GlanceModifier.defaultWeight(), style = titleStyle, maxLines = 1)
                    Spacer(GlanceModifier.width(4.dp))
                    WidgetPill(if (active) "进行中" else time, palette.accentContainer, palette.onAccentContainer, fontSize = 12.sp)
                }
                val detail = if (active) "$roomAndSections · 剩 ${courseRemainingMinutes(occurrence, now)} 分" else roomAndSections
                Text(detail, style = detailStyle, maxLines = 1)
            }
        }
    }
}

@Composable
private fun EmptyTodayContent(
    snapshot: WidgetScheduleSnapshot,
    tomorrow: WidgetCourseOccurrence?,
    palette: WidgetPalette,
    modifier: GlanceModifier
) {
    val message = when {
        tomorrow != null -> "明日首课 ${tomorrow.startText} · ${tomorrow.course.displayShortTitle}"
        snapshot.semester == null -> "尚未设置当前学期，点击导入课表"
        snapshot.todayCourses.isEmpty() -> "点击查看本周课表"
        else -> "今日课程已全部结束，点击查看本周课表"
    }
    Column(modifier.background(palette.innerCard).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(
            message,
            style = TextStyle(color = palette.title, fontSize = 14.sp, fontWeight = FontWeight.Medium),
            maxLines = 2
        )
        if (tomorrow != null) {
            Text(
                tomorrow.room,
                style = TextStyle(color = palette.subtitle, fontSize = 12.sp),
                maxLines = 1,
            )
        }
    }
}

class RefreshTodayWidgetAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        todayWidgetRefresh.requestReload()
        TodayScheduleGlanceWidget().updateAll(context)
    }
}

internal fun dayName(day: Int): String =
    listOf("", "周一", "周二", "周三", "周四", "周五", "周六", "周日")
        .getOrElse(day) { "今日" }

/** Keeps the 2.0.1 provider identity so launcher bindings survive an in-place upgrade. */
class TodayScheduleWidgetProvider : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayScheduleGlanceWidget()

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        todayWidgetRefresh.requestReload()
        super.onUpdate(context, appWidgetManager, appWidgetIds)
    }
}
