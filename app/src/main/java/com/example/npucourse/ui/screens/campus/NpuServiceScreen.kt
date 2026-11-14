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
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.campus.BusDirection
import com.example.npucourse.domain.campus.CampusChannel
import com.example.npucourse.domain.campus.CampusChannelState
import com.example.npucourse.domain.campus.NpuBusSchedule
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.school.SchoolFeatures
import com.example.npucourse.ui.screens.importer.NwpuLoginDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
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
    campusStatuses: StateFlow<Map<CampusChannel, CampusChannelState>>,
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
    var showLogin by remember { mutableStateOf(false) }
    var showStatuses by remember { mutableStateOf(false) }
    val verifiedThisRun by NwpuSession.verifiedThisRun.collectAsState()
    val statuses by campusStatuses.collectAsState()
    if (showLogin) NwpuLoginDialog(onDismiss = { showLogin = false }, onAuthenticated = { showLogin = false })
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = LocalDateTime.now()
        }
    }

    Scaffold(
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = { Text("校园服务") },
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
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("西工大统一身份认证", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            if (verifiedThisRun) "已完成统一身份验证。各渠道在后台核验连接。"
                            else "登录后在后台核验所有校园渠道。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (verifiedThisRun && statuses.isNotEmpty()) {
                            val checked = statuses.count { it.value != CampusChannelState.Checking }
                            val ready = statuses.count { it.value == CampusChannelState.Ready }
                            Text("已核验 $checked/${CampusChannel.entries.size} 个渠道", style = MaterialTheme.typography.titleSmall)
                            Text("可用 $ready · 待处理 ${checked - ready}", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { showStatuses = !showStatuses }) {
                                    Text(if (showStatuses) "收起渠道状态" else "查看渠道状态")
                                }
                                TextButton(onClick = NwpuSession::recheckChannels, enabled = checked == statuses.size) {
                                    Text("刷新渠道")
                                }
                            }
                            if (showStatuses) {
                                for (channel in CampusChannel.entries) {
                                    val status = statuses[channel] ?: continue
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(channel.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                        Text(status.label, style = MaterialTheme.typography.bodySmall,
                                            color = if (status == CampusChannelState.Ready) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        Button(onClick = { showLogin = true }) { Text(if (verifiedThisRun) "重新检查登录" else "登录校园账号") }
                    }
                }
            }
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
                        "查余票和我的预约",
                        onOpenBusBooking
                    )
                    ServiceRow(
                        Icons.Outlined.MeetingRoom,
                        "研修间预约",
                        "查可约时段和人数要求",
                        onOpenIcSpace
                    )
                    ServiceRow(
                        Icons.Outlined.Chair,
                        "座位预约",
                        "按位置和时段查自修室、静音仓",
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
                    // 与设置页的"校园生活"保持一致：入口既然存在就不能被隐藏（否则是死入口）
                    ServiceRow(
                        Icons.Outlined.Bolt,
                        "校园生活",
                        "宿舍电费、网费、校园卡充值",
                        onOpenCampusLife
                    )
                    ServiceRow(
                        Icons.Outlined.LocalShipping,
                        "菜鸟裹裹",
                        "取件码、驿站信息与淘宝身份码",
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
