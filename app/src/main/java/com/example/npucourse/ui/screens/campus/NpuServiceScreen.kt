package com.example.npucourse.ui.screens.campus

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Chair
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.MeetingRoom
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.campus.BusDirection
import com.example.npucourse.domain.campus.NpuBusSchedule
import com.example.npucourse.domain.school.SchoolFeatures
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val HOUR_MINUTE = DateTimeFormatter.ofPattern("HH:mm")

/**
 * 西工大服务面板：校园高频服务的统一入口，
 * 并在顶部直接给出校车下一班倒计时。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NpuServiceScreen(
    features: SchoolFeatures,
    onBack: () -> Unit,
    onOpenBusSchedule: () -> Unit,
    onOpenBusBooking: () -> Unit,
    onOpenIcSpace: () -> Unit = {},
    onOpenIcSeat: () -> Unit = {},
    onOpenClassrooms: () -> Unit,
    onOpenExams: () -> Unit,
    onOpenCampusLife: () -> Unit,
    onOpenParcels: () -> Unit,
) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = LocalDateTime.now()
        }
    }

    Scaffold(
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = { Text("西工大服务") },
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
                Card(Modifier.fillMaxWidth().clickable(onClick = onOpenBusSchedule)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(
                                Icons.Outlined.DirectionsBus,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text("校车时刻", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        BusDirection.entries.forEach { direction ->
                            val next = NpuBusSchedule.nextDepartures(now, direction, 1).firstOrNull()
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    "${direction.label}  ",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (next == null) {
                                    Text("暂无班次", style = MaterialTheme.typography.titleMedium)
                                } else {
                                    Text(
                                        next.time.format(HOUR_MINUTE),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        "  ${describeGap(now, next.day.atTime(next.time))}",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                        Text(
                            "点按查看完整时刻表与乘车须知",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ServiceRow(
                        Icons.Outlined.DirectionsBus,
                        "校车预约",
                        "登录翱翔门户 · 查询班次余票 · 预约与取消",
                        onOpenBusBooking
                    )
                    ServiceRow(
                        Icons.Outlined.MeetingRoom,
                        "研修间预约",
                        "图书馆研讨间 · 滑块验证 · 预约与取消",
                        onOpenIcSpace
                    )
                    ServiceRow(
                        Icons.Outlined.Chair,
                        "座位预约",
                        "自修室/静音仓余位 · 滑块验证 · 预约",
                        onOpenIcSeat
                    )
                    if (features.officialClassrooms) {
                        ServiceRow(
                            Icons.Outlined.MeetingRoom,
                            "空教室",
                            "空闲自习教室查询",
                            onOpenClassrooms
                        )
                    }
                    ServiceRow(
                        Icons.Outlined.Assignment,
                        "考试安排",
                        "期末考程与座位号",
                        onOpenExams
                    )
                    if (features.campusLife) {
                        ServiceRow(
                            Icons.Outlined.Bolt,
                            "校园生活",
                            "宿舍电费 / 网费余额",
                            onOpenCampusLife
                        )
                    }
                    ServiceRow(
                        Icons.Outlined.LocalShipping,
                        "菜鸟裹裹",
                        "取件码与驿站信息",
                        onOpenParcels
                    )
                }
            }
        }
    }
}

@Composable
private fun ServiceRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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
