package com.example.npucourse.ui.screens.mine

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Chair
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.MeetingRoom
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.preferences.CampusLifeStore
import com.example.npucourse.domain.campus.PickupNoticeParser
import com.example.npucourse.domain.campus.CampusChannel
import com.example.npucourse.domain.campus.CampusChannelState
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.ui.screens.parcels.OfficialPickupDialog
import com.example.npucourse.ui.screens.parcels.TaobaoIdentityButton
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val STAMP = DateTimeFormatter.ofPattern("MM-dd HH:mm")

/**
 * 「我的」：账号与已连接服务的状态中心 + 常用服务宫格。
 * 数据全部来自现成的应用级状态流（渠道核验、余额缓存），不新增网络请求。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MineScreen(
    pickups: List<ParcelEntity>,
    onMarkPicked: (Long) -> Unit,
    onOpenScan: () -> Unit,
    onOpenImport: () -> Unit,
    campusStatuses: StateFlow<Map<CampusChannel, CampusChannelState>>,
    campusLifeStore: CampusLifeStore,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenParcels: () -> Unit,
    onOpenBusSchedule: () -> Unit,
    onOpenBusBooking: () -> Unit,
    onOpenIcSpace: () -> Unit,
    onOpenIcSeat: () -> Unit,
    onOpenExams: () -> Unit,
    onOpenCampusLife: () -> Unit,
) {
    val statuses by campusStatuses.collectAsState()
    val verified by NwpuSession.verifiedThisRun.collectAsState()
    val clipboard = LocalClipboardManager.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showOfficial by remember { mutableStateOf(false) }
    var showChannels by remember { mutableStateOf(false) }
    val ordered = remember(pickups) { pickups.sortedWith(PickupNoticeParser.pickupOrder) }
    // 余额是同步的 SharedPreferences 快照（后台 worker 每 6 小时刷新），组合时读一次即可。
    val electricity = remember(campusLifeStore) { campusLifeStore.electricity }
    val network = remember(campusLifeStore) { campusLifeStore.network }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        TopAppBar(
            title = { Text("我的") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            },
            actions = {
                IconButton(onClick = onOpenSettings) { Icon(Icons.Outlined.Settings, "设置") }
            }
        )
    }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
        ) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("待取快递 · ${ordered.size} 件", style = MaterialTheme.typography.titleLarge)
                        TaobaoIdentityButton { message ->
                            message?.let { scope.launch { snackbar.showSnackbar(it) } }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = onOpenScan, modifier = Modifier.heightIn(min = 48.dp)) { Text("扫码") }
                            TextButton(onClick = onOpenImport, modifier = Modifier.heightIn(min = 48.dp)) { Text("导入") }
                            TextButton(onClick = { showOfficial = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("更多取件")
                            }
                        }
                        TextButton(onClick = onOpenParcels, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("打开包裹中心")
                        }
                        if (ordered.isEmpty()) Text("没有待取包裹", style = MaterialTheme.typography.bodyMedium)
                        for (parcel in ordered.take(3)) {
                            HorizontalDivider()
                            val code = parcel.pickupCode?.takeIf(String::isNotBlank)
                            val copy = {
                                code?.let { clipboard.setText(AnnotatedString(it)) }
                                scope.launch { snackbar.showSnackbar("已复制取件码") }
                                Unit
                            }
                            val position = listOfNotNull(
                                parcel.stationName,
                                parcel.lockerNumber?.let { "${it}号柜" },
                                parcel.compartmentNumber?.let { "${it}格口" },
                            ).joinToString(" · ")
                            val copyModifier = if (code == null) Modifier else Modifier.clickable(
                                onClickLabel = "复制取件码", onClick = copy,
                            )
                            Column(Modifier.fillMaxWidth().then(copyModifier)) {
                                Text(position.ifBlank { "未填写地点" }, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    code ?: "到站，暂无取件码",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (code != null) {
                                        TextButton(onClick = copy, modifier = Modifier.heightIn(min = 48.dp)) { Text("复制") }
                                    }
                                    TextButton(
                                        onClick = { onMarkPicked(parcel.id) }, modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("标记已取") }
                                }
                            }
                        }
                    }
                }
            }
            item {
                Text("常用服务", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ServiceRow(Icons.Outlined.DirectionsBus, "校车时刻", "下一班与完整时刻表", onOpenBusSchedule)
                    ServiceRow(Icons.Outlined.DirectionsBus, "校车预约", "查余票和我的预约", onOpenBusBooking)
                    ServiceRow(Icons.Outlined.MeetingRoom, "研修间预约", "查可约时段和人数要求", onOpenIcSpace)
                    ServiceRow(Icons.Outlined.Chair, "座位预约", "自修室与静音仓", onOpenIcSeat)
                    ServiceRow(Icons.Outlined.Assignment, "考试安排", "期末考程与座位号", onOpenExams)
                    ServiceRow(Icons.Outlined.Bolt, "校园生活", "电费、网费、校园卡充值", onOpenCampusLife)
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.Person, null, tint = MaterialTheme.colorScheme.primary)
                            Text("校园账号", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            if (verified) "已完成统一身份验证" else "未登录。登录后自动核验各服务渠道。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (statuses.isNotEmpty()) {
                            val ready = statuses.count { it.value == CampusChannelState.Ready }
                            TextButton(onClick = { showChannels = !showChannels }) {
                                Text("服务渠道 $ready/${CampusChannel.entries.size} 已就绪 · ${if (showChannels) "收起" else "查看"}")
                            }
                            if (showChannels) {
                                HorizontalDivider()
                                for (channel in CampusChannel.entries) {
                                    val status = statuses[channel] ?: continue
                                    val attention = status != CampusChannelState.Ready && status != CampusChannelState.Checking
                                    val destination = when (channel) {
                                        CampusChannel.Rooms -> onOpenIcSpace
                                        CampusChannel.Seats -> onOpenIcSeat
                                        CampusChannel.Bus -> onOpenBusBooking
                                        CampusChannel.Exams -> onOpenExams
                                        CampusChannel.Parcels -> onOpenParcels
                                        CampusChannel.Card, CampusChannel.Electricity, CampusChannel.Network -> onOpenCampusLife
                                        else -> null
                                    }
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(channel.label, style = MaterialTheme.typography.bodyMedium)
                                            Text(
                                                status.label,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = when {
                                                    attention -> MaterialTheme.colorScheme.error
                                                    status == CampusChannelState.Ready -> MaterialTheme.colorScheme.primary
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                            )
                                        }
                                        if (attention && destination != null) {
                                            TextButton(onClick = destination) { Text("打开") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("余额速览", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            Column {
                                Text("宿舍电费", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    electricity?.let { "${it.amount} ${it.unit.label}" } ?: "未绑定宿舍",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                            Column {
                                Text("校园网费", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    network?.let { "${it.amount} ${it.unit.label}" } ?: "未查询",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                        }
                        val stamps = listOfNotNull(
                            electricity?.let { "电费 ${STAMP.format(Instant.ofEpochMilli(it.fetchedAt).atZone(ZoneId.systemDefault()))}" },
                            network?.let { "网费 ${STAMP.format(Instant.ofEpochMilli(it.fetchedAt).atZone(ZoneId.systemDefault()))}" },
                        )
                        if (stamps.isNotEmpty()) {
                            Text(
                                "更新于 " + stamps.joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onOpenCampusLife) { Text("打开校园生活查看与充值") }
                    }
                }
            }
        }
    }
    if (showOfficial) OfficialPickupDialog(onDismiss = { showOfficial = false }) { message ->
        message?.let { scope.launch { snackbar.showSnackbar(it) } }
    }
}

@Composable
private fun ServiceRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Column {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
