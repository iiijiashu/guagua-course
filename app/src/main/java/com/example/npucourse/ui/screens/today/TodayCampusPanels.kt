package com.example.npucourse.ui.screens.today

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.preferences.BookingDisplay
import com.example.npucourse.data.preferences.BusDayPreferences
import com.example.npucourse.data.preferences.CampusDisplayStore
import com.example.npucourse.data.preferences.CampusLifeStore
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.campus.CampusClass
import com.example.npucourse.domain.campus.CrossCampusBusPlanner
import com.example.npucourse.domain.campus.NpuBusSchedule
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Exam
import com.example.npucourse.ui.components.SCHOOL_ZONE
import com.example.npucourse.ui.components.campusEventTime
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import com.example.npucourse.domain.campuslife.BalanceUnit
import com.example.npucourse.domain.campuslife.CampusBalance
import com.example.npucourse.ui.components.StatusBanner
import com.example.npucourse.ui.components.StatusTone
import com.example.npucourse.ui.components.UiAction
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Composable
internal fun TodayCampusTrip(
    state: TodayUiState,
    defaultCampus: CampusType,
    onSchedule: () -> Unit,
    onBooking: () -> Unit,
) {
    val context = LocalContext.current
    val semester = state.currentSemester ?: return
    val now = state.todayDate.atStartOfDay().plusMinutes(state.nowMinutes.toLong())
    val classes = state.todayCourses.mapNotNull { occurrence ->
        occurrence.timeRange(semester, state.todayDate)?.let { CampusClass(occurrence.room, it.startMinutes, it.endMinutes) }
    }
    val trip = CrossCampusBusPlanner.next(now, classes, defaultCampus) ?: return
    val preferences = remember(context) { BusDayPreferences(context) }
    val departure = NpuBusSchedule.nextDepartures(trip.earliest, trip.direction, 1, preferences::dayType).firstOrNull()
        ?.takeIf { it.day.atTime(it.time) < trip.classStart }
    val source = if (preferences.override(now.toLocalDate()) == null) "按星期判定" else "按今日手动校准"
    val message = if (departure == null) "下一节课前暂无离线时刻中的班次"
        else "${departure.time} 发车 · 约 ${Duration.between(now, LocalDateTime.of(departure.day, departure.time)).toMinutes()} 分钟后"
    Card(Modifier.fillMaxWidth().padding(bottom = Spacing.sm)) {
        Column(Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm)) {
            Text("跨校区上课 · ${trip.direction.label}", style = MaterialTheme.typography.titleSmall)
            Text("$message · $source", style = MaterialTheme.typography.bodySmall.tabularNumbers)
            Row {
                TextButton(onClick = onSchedule) { Text("校车时刻") }
                TextButton(onClick = onBooking) { Text("校车预约") }
            }
        }
    }
}

@Composable
internal fun CampusLocalReminders(
    onRooms: () -> Unit,
    onSeats: () -> Unit,
    onElectricity: () -> Unit,
    showBookings: Boolean = true,
    showElectricity: Boolean = true,
) {
    if (!showBookings && !showElectricity) return
    val context = LocalContext.current.applicationContext
    val revision by NwpuSession.accountChanges.collectAsState()
    val lifeUpdates by CampusLifeStore.updates.collectAsState()
    val bookingUpdates by CampusDisplayStore.bookingUpdates.collectAsState()
    val minute by remember {
        minuteTicks().map { it.toInstant().truncatedTo(ChronoUnit.MINUTES) }
    }.collectAsState(initial = Instant.now().truncatedTo(ChronoUnit.MINUTES))
    val reminders = key(revision, lifeUpdates, bookingUpdates, showBookings, showElectricity) {
        val result by produceState<LocalReminders?>(null, context, minute, showBookings, showElectricity) {
            value = withContext(Dispatchers.IO) {
                val booking = if (showBookings) {
                    val store = CampusDisplayStore(context)
                    val activeAccNo = store.activeIcAccount()
                    if (activeAccNo == null) null else {
                        val today = minute.atZone(SCHOOL_ZONE).toLocalDate()
                        listOf(CampusDisplayStore.ROOM, CampusDisplayStore.SEAT)
                            .flatMap { source ->
                                store.readAccountBookings(source, activeAccNo)?.data.orEmpty().map { source to it }
                            }.filter { (_, booking) ->
                                val start = Instant.ofEpochMilli(booking.begin)
                                booking.pending && start.atZone(SCHOOL_ZONE).toLocalDate() == today &&
                                    !start.isBefore(minute.minusSeconds(10 * 60)) &&
                                    !start.isAfter(minute.plusSeconds(3 * 60 * 60))
                            }.minByOrNull { it.second.begin }
                    }
                } else null
                val lowBalance = if (showElectricity) {
                    val life = CampusLifeStore(context)
                    life.electricity?.takeIf { balance ->
                        val threshold = if (balance.unit == BalanceUnit.KWH) life.kwhThreshold else life.yuanThreshold
                        val limit = threshold.toBigDecimalOrNull()
                        limit != null && balance.amount.toBigDecimalOrNull()?.let { it < limit } == true
                    }
                } else null
                LocalReminders(booking, lowBalance)
            }
        }
        result
    } ?: return
    if (reminders.booking == null && reminders.lowBalance == null) return

    Column {
        reminders.booking?.let { (source, booking) ->
            val time = Instant.ofEpochMilli(booking.begin).atZone(SCHOOL_ZONE).format(ReminderTime)
            StatusBanner(
                StatusTone.Info,
                "图书馆预约 · ${booking.room} $time",
                modifier = Modifier.padding(bottom = Spacing.sm),
                action = UiAction("查看签到", if (source == CampusDisplayStore.ROOM) onRooms else onSeats),
            )
        }
        reminders.lowBalance?.let { balance ->
            StatusBanner(
                StatusTone.Warning,
                "宿舍电费偏低 · ${balance.amount} ${balance.unit.label}（缓存）",
                modifier = Modifier.padding(bottom = Spacing.sm),
                action = UiAction("去交电费", onElectricity),
            )
        }
    }
}

private val ReminderTime = DateTimeFormatter.ofPattern("HH:mm")

private data class LocalReminders(
    val booking: Pair<String, BookingDisplay>?,
    val lowBalance: CampusBalance?,
)

@Composable
internal fun CachedPortalOverviewStrip(onOpenPortalHub: (Int) -> Unit) {
    val context = LocalContext.current.applicationContext
    val revision by NwpuSession.accountChanges.collectAsState()
    val updates by com.example.npucourse.data.preferences.PortalCacheStore.updates.collectAsState()
    val snapshot = remember(revision, updates) {
        com.example.npucourse.data.preferences.PortalCacheStore(context).read()
    } ?: return
    val dueBook = snapshot.borrowedBooks.firstOrNull { it.isOverdue || it.isDueSoon }
    val latestNews = snapshot.announcements.firstOrNull()
    val week = snapshot.teachingWeek
    if (dueBook == null && latestNews == null && week == null) return

    androidx.compose.material3.Surface(
        onClick = { onOpenPortalHub(if (dueBook != null) 1 else 0) },
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("校园速览", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (week != null) {
                    Text("门户第 ${week.weekNumber} 周", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            if (dueBook != null) {
                Text(
                    "借阅提醒：${dueBook.title} · ${if (dueBook.isOverdue) "已超期" else "应还 ${dueBook.dueDate}"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (dueBook.isOverdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            } else if (latestNews != null) {
                Text(
                    "最新公告：${latestNews.title}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun ComingExam(exams: List<Exam>, now: LocalDateTime, onOpen: () -> Unit) {
    val nowInstant = now.atZone(SCHOOL_ZONE).toInstant()
    val today = now.toLocalDate()
    val candidate = exams.mapNotNull { exam ->
        val day = runCatching { LocalDate.parse(exam.examDate) }.getOrNull() ?: return@mapNotNull null
        val begin = campusEventTime(day, exam.startTime)?.let(Instant::ofEpochMilli) ?: return@mapNotNull null
        val end = campusEventTime(day, exam.endTime)?.let(Instant::ofEpochMilli)
            ?.takeIf { it.isAfter(begin) }
            ?: begin.plus(90, ChronoUnit.MINUTES)
        when {
            !nowInstant.isBefore(begin) && nowInstant.isBefore(end) -> Triple(exam, begin, end)
            !begin.isBefore(nowInstant) && !day.isAfter(today.plusDays(7)) -> Triple(exam, begin, end)
            else -> null
        }
    }.minByOrNull { (_, begin, end) ->
        val ongoing = !nowInstant.isBefore(begin) && nowInstant.isBefore(end)
        if (ongoing) Long.MIN_VALUE / 2 + begin.toEpochMilli() else begin.toEpochMilli()
    } ?: return

    val (exam, begin, end) = candidate
    val ongoing = !nowInstant.isBefore(begin) && nowInstant.isBefore(end)
    val place = listOf(exam.room.trim(), exam.seatNumber.trim().takeIf { it.isNotEmpty() }?.let { "座位 $it" }.orEmpty())
        .filter { it.isNotEmpty() }
        .joinToString(" · ")
    val placeSuffix = if (place.isNotEmpty()) "（$place）" else ""
    val label: String
    val tone: StatusTone
    if (ongoing) {
        val remainMin = ChronoUnit.MINUTES.between(nowInstant, end).coerceAtLeast(1)
        label = "正在考试：${exam.courseName} · 剩余 ${remainMin} 分$placeSuffix"
        tone = StatusTone.Warning
    } else {
        val days = ChronoUnit.DAYS.between(today, begin.atZone(SCHOOL_ZONE).toLocalDate())
        val minutesUntil = ChronoUnit.MINUTES.between(nowInstant, begin)
        val whenText = when {
            days == 0L && minutesUntil in 0..120 -> "${minutesUntil.coerceAtLeast(1)} 分钟后（${exam.startTime}）"
            days == 0L -> "今天 ${exam.startTime}"
            else -> "$days 天后（${exam.examDate.takeLast(5)}）"
        }
        label = "${exam.courseName}考试 · $whenText$placeSuffix"
        tone = if (days == 0L && minutesUntil <= 120) StatusTone.Warning else StatusTone.Info
    }
    StatusBanner(
        tone,
        label,
        modifier = Modifier.padding(bottom = Spacing.sm),
        action = UiAction("考试安排", onOpen),
    )
}
