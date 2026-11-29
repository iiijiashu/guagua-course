package com.example.npucourse.ui.screens.campus

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.EventSeat
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.npucourse.data.preferences.BusDayPreferences
import com.example.npucourse.domain.campus.BusDayType
import com.example.npucourse.domain.campus.BusDirection
import com.example.npucourse.domain.campus.NpuBusSchedule
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val HOUR_MINUTE = DateTimeFormatter.ofPattern("HH:mm")

/**
 * 校车时刻（友谊校区 ⇄ 长安校区）：下一班倒计时 + 全部班次。
 * 数据为人工转录的官方时刻表，以 [NpuBusSchedule.SOURCE_URL] 为准。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BusScheduleScreen(onBack: () -> Unit, onOpenBusBooking: () -> Unit = {}) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = LocalDateTime.now()
        }
    }
    // “今天是法定节假日”修正：默认按星期判断，节假日由用户手动切换。
    val preferences = remember(context) { BusDayPreferences(context) }
    val date = now.toLocalDate()
    var dayTypeOverride by remember(date) { mutableStateOf(preferences.override(date)) }
    val todayType = dayTypeOverride ?: NpuBusSchedule.defaultDayTypeOf(now.toLocalDate())

    Scaffold(
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = { Text("校车时刻") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                NextDepartureCard(now, BusDirection.YOUYI_TO_CHANGAN, todayType)
            }
            item {
                NextDepartureCard(now, BusDirection.CHANGAN_TO_YOUYI, todayType)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BusDayType.entries.forEach { type ->
                        FilterChip(
                            selected = todayType == type,
                            onClick = { dayTypeOverride = type; preferences.set(date, type) },
                            label = { Text(type.label) }
                        )
                    }
                }
                Text(
                    if (dayTypeOverride == null) "按星期判定 · 节假日或调休可手动校准" else "按 ${date} 的手动设置",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (dayTypeOverride != null) item {
                TextButton(onClick = { dayTypeOverride = null; preferences.set(date, null) }) { Text("恢复按星期判定") }
            }
            item { TimetableCard(now, todayType) }
            item { NotesCard(onOpenBusBooking) }
            item {
                TextButton(onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, NpuBusSchedule.SOURCE_URL.toUri()))
                }) { Text("查看官方公告（${NpuBusSchedule.SOURCE_URL}）") }
            }
        }
    }
}

@Composable
private fun NextDepartureCard(
    now: LocalDateTime,
    direction: BusDirection,
    todayType: BusDayType
) {
    val next = NpuBusSchedule.nextDepartures(now, direction, 3) { date ->
        if (date == now.toLocalDate()) todayType else NpuBusSchedule.defaultDayTypeOf(date)
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(direction.label, style = MaterialTheme.typography.titleMedium)
            if (next.isEmpty()) {
                Text("近几日暂无班次")
            } else {
                val head = next.first()
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "${head.time.format(HOUR_MINUTE)}",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "  ${describeGap(now, head.day.atTime(head.time))}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                Text(
                    next.drop(1).joinToString(" · ") {
                        it.time.format(HOUR_MINUTE) + if (it.studentOnly) "（学生）" else ""
                    }.ifEmpty { "今日班次已结束" }.let { "之后 $it" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                when (direction) {
                    BusDirection.YOUYI_TO_CHANGAN -> "候车：校车候车厅（七号学生公寓西侧）"
                    BusDirection.CHANGAN_TO_YOUYI -> "候车：校车候车厅（翱翔学生活动中心西北侧）"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun describeGap(now: LocalDateTime, departure: LocalDateTime): String {
    val minutes = java.time.Duration.between(now, departure).toMinutes()
    val dayPrefix = if (departure.toLocalDate() == now.toLocalDate()) "" else "明日 "
    return when {
        minutes <= 0 -> "已发车"
        minutes < 60 -> "$dayPrefix${minutes} 分钟后"
        else -> "$dayPrefix${minutes / 60} 小时${if (minutes % 60 != 0L) " ${minutes % 60} 分" else ""}后"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimetableCard(now: LocalDateTime, dayType: BusDayType) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "${dayType.label}班次",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            BusDirection.entries.forEach { direction ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(direction.label, style = MaterialTheme.typography.labelLarge)
                    val nextTimes = NpuBusSchedule.nextDepartures(now, direction, 32) { date ->
                        if (date == now.toLocalDate()) dayType else NpuBusSchedule.defaultDayTypeOf(date)
                    }.filter { it.day == now.toLocalDate() }.map { it.time }.toSet()
                    // 一天最多 17 班：必须换行，否则晚班被屏幕边缘裁掉且无法滑动，
                    // 用户会误以为末班车在下午。
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        NpuBusSchedule.departures(dayType, direction).forEach { time ->
                            val upcoming = nextTimes.contains(time)
                            Text(
                                time.format(HOUR_MINUTE) +
                                    if (NpuBusSchedule.isStudentOnly(dayType, direction, time)) "*" else "",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (upcoming) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = if (upcoming) FontWeight.Bold else null
                            )
                        }
                    }
                }
            }
            Text(
                "加粗为尚未发出的班次；带 * 的为学生校车班次（周末及节假日，友谊 → 长安 16:00）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun NotesCard(onOpenBusBooking: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    Icons.Outlined.EventSeat,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text("乘车须知", style = MaterialTheme.typography.titleMedium)
            }
            val notes = listOf(
                "学生请通过翱翔门户「校车预约系统」预约乘车，每日 11:30 后开放后天车次预约。",
                "节假日学生校车：友谊 → 长安 16:00 至 18:00、20:00 及 21:00；长安 → 友谊 8:00 至 9:10；校车数量有限，发完为止。",
                "寒暑假期间班次另行通知。",
                "咨询电话：${NpuBusSchedule.SERVICE_PHONE}"
            )
            notes.forEach { note ->
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onOpenBusBooking) { Text("去预约（查询班次余票 / 预约 / 取消）") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    Icons.Outlined.Info,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "时刻表自 ${NpuBusSchedule.EFFECTIVE_DATE} 起实行，由官方图片人工转录，可能随学校安排调整，以官方发布为准。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
