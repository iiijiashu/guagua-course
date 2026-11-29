package com.example.npucourse.ui.screens.campus

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.npucourse.data.preferences.CampusDisplayStore
import com.example.npucourse.data.preferences.CampusLifeStore
import com.example.npucourse.data.preferences.CardDisplay
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.campus.BusDirection
import com.example.npucourse.domain.campus.CampusServiceCatalog
import com.example.npucourse.domain.campus.NpuBusSchedule
import com.example.npucourse.domain.school.SchoolFeatures
import com.example.npucourse.ui.components.MetricItem
import com.example.npucourse.ui.components.ResponsiveMetricGrid
import com.example.npucourse.ui.components.SectionHeader
import com.example.npucourse.ui.components.ServiceEntry
import com.example.npucourse.ui.components.ServiceGrid
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val HOUR_MINUTE = DateTimeFormatter.ofPattern("HH:mm")
private val BALANCE_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private data class CampusBalancesOverview(
    val cardValue: String = "未查询",
    val cardCaption: String = "点击充值",
    val electricityValue: String = "未查询",
    val electricityCaption: String = "点击查询",
    val networkValue: String = "未查询",
    val networkCaption: String = "点击查询",
)

/**
 * 校园页（Tab 3）：唯一的校内服务大厅。
 * 包含账户余额概览、下一班校车、核心高频服务与官方直达目录；
 * 账号认证与 10 渠道健康诊断已收敛至「我的」页，消除重复。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NpuServiceScreen(
    features: SchoolFeatures,
    onBack: (() -> Unit)?,
    onOpenBusSchedule: () -> Unit,
    onOpenBusBooking: () -> Unit,
    onOpenIcSpace: () -> Unit = {},
    onOpenIcSeat: () -> Unit = {},
    onOpenClassrooms: () -> Unit,
    onOpenCampusLife: () -> Unit,
    onOpenNetwork: () -> Unit = onOpenCampusLife,
    onOpenParcels: () -> Unit,
    onOpenRecharge: () -> Unit = onOpenCampusLife,
    onOpenGrades: () -> Unit = {},
    onOpenExams: () -> Unit = {},
    onOpenPortalHub: (Int) -> Unit = {},
    onOpenSubSystem: (String) -> Unit = {},
    onOpenSportsVenue: () -> Unit = {},
) {
    val context = LocalContext.current
    val dayPreferences = remember(context) { com.example.npucourse.data.preferences.BusDayPreferences(context) }
    val lifeStore = remember(context) { CampusLifeStore(context) }
    val displayStore = remember(context) { CampusDisplayStore(context) }
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val revision by NwpuSession.accountChanges.collectAsState()
    val cardUpdate by CampusDisplayStore.cardUpdates.collectAsState()
    val lifeUpdates by CampusLifeStore.updates.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    val overview = key(revision, cardUpdate, lifeUpdates) {
        val state by produceState(CampusBalancesOverview(), context, lifeStore, displayStore, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                value = withContext(Dispatchers.IO) {
                    val card = cardUpdate ?: displayStore.read<CardDisplay>(CampusDisplayStore.CARD)
                    val elec = lifeStore.electricity
                    val net = lifeStore.network
                    val netCenter = lifeStore.networkCenter
                    val netVal = netCenter?.balance?.takeIf(String::isNotBlank)?.let { "$it 元" }
                        ?: net?.let { "${it.amount} ${it.unit.label}" }
                        ?: "未查询"
                    val netCap = netCenter?.packageName?.takeIf(String::isNotBlank)
                        ?: net?.let { listOfNotNull(it.source.ifBlank { null }, BALANCE_TIME.format(Instant.ofEpochMilli(it.fetchedAt).atZone(ZoneId.systemDefault()))).joinToString(" · ") }
                        ?: "月末结算 · 改套餐"
                    CampusBalancesOverview(
                        cardValue = card?.data?.balance?.let { if (it.endsWith("元")) it else "$it 元" } ?: "未查询",
                        cardCaption = card?.let { "更新 ${BALANCE_TIME.format(Instant.ofEpochMilli(it.updatedAt).atZone(ZoneId.systemDefault()))}" } ?: "点此充值 / 查询",
                        electricityValue = elec?.let { "${it.amount} ${it.unit.label}" }
                            ?: if (lifeStore.selection == null) "未绑定" else "未查询",
                        electricityCaption = elec?.let { "更新 ${BALANCE_TIME.format(Instant.ofEpochMilli(it.fetchedAt).atZone(ZoneId.systemDefault()))}" } ?: "宿舍电费",
                        networkValue = netVal,
                        networkCaption = netCap,
                    )
                }
            }
        }
        state
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = LocalDateTime.now()
        }
    }

    val coreEntries = buildList {
        add(ServiceEntry(Icons.Outlined.Assessment, "成绩绩点", onOpenGrades))
        add(ServiceEntry(Icons.AutoMirrored.Outlined.Assignment, "考试安排", onOpenExams))
        add(ServiceEntry(Icons.Outlined.Campaign, "校园资讯") { onOpenPortalHub(0) })
        if (features.campusLife) add(ServiceEntry(Icons.Outlined.Wifi, "校园网", onOpenNetwork))
        if (features.officialClassrooms) add(ServiceEntry(Icons.Outlined.Class, "空教室", onOpenClassrooms))
        add(ServiceEntry(Icons.Outlined.MeetingRoom, "研修间", onOpenIcSpace))
        add(ServiceEntry(Icons.Outlined.Chair, "座位预约", onOpenIcSeat))
        add(ServiceEntry(Icons.Outlined.ConfirmationNumber, "校车预约", onOpenBusBooking))
        if (features.campusLife) add(ServiceEntry(Icons.Outlined.Bolt, "宿舍电费", onOpenCampusLife))
        add(ServiceEntry(Icons.Outlined.LocalShipping, "包裹中心", onOpenParcels))
        add(ServiceEntry(Icons.Outlined.SportsTennis, "体育场馆", onOpenSportsVenue))
        if (features.campusLife) add(ServiceEntry(Icons.Outlined.CreditCard, "校园卡", onOpenRecharge))
    }

    val lifeAppEntries = listOf(
        ServiceEntry(Icons.Outlined.EventAvailable, "学生请销假") { onOpenSubSystem("leave") },
        ServiceEntry(Icons.Outlined.Search, "失物招领") { onOpenSubSystem("lost") },
        ServiceEntry(Icons.Outlined.Build, "统一报修") { onOpenSubSystem("repair") },
        ServiceEntry(Icons.Outlined.Storefront, "二手市场") { onOpenSubSystem("market") },
        ServiceEntry(Icons.Outlined.MailOutline, "校园邮件") { onOpenSubSystem("mail") },
        ServiceEntry(Icons.Outlined.EventNote, "预约中心") { onOpenSubSystem("reservation") },
    )

    fun dispatchNativeRoute(route: String) {
        when (route) {
            "grades" -> onOpenGrades()
            "exams" -> onOpenExams()
            "network" -> onOpenNetwork()
            "portal_announcements" -> onOpenPortalHub(0)
            "portal_books" -> onOpenPortalHub(1)
            "portal_calendar" -> onOpenPortalHub(2)
            "ic_rooms" -> onOpenIcSpace()
            "ic_seats" -> onOpenIcSeat()
            "bus" -> onOpenBusBooking()
            "sports_venue" -> onOpenSportsVenue()
            "parcels" -> onOpenParcels()
            "classrooms" -> onOpenClassrooms()
            "electricity" -> onOpenCampusLife()
            "card" -> onOpenRecharge()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (onBack == null) "校园" else "校园服务") },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                },
                actions = {
                    IconButton(onClick = { onOpenPortalHub(1) }) {
                        Icon(Icons.Outlined.MenuBook, contentDescription = "在借图书")
                    }
                    IconButton(onClick = { onOpenPortalHub(2) }) {
                        Icon(Icons.Outlined.CalendarMonth, contentDescription = "校历日程")
                    }
                },
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            item("service-search") {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索 ${CampusServiceCatalog.services.size} 项校园服务…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Outlined.Close, "清空")
                            }
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (searchQuery.isNotBlank()) {
                item("search-results") {
                    OfficialServiceDirectory(
                        searchQuery = searchQuery,
                        onOpenNativeRoute = ::dispatchNativeRoute,
                        onOpenSubSystem = onOpenSubSystem,
                    )
                }
            }
            if (searchQuery.isBlank() && features.campusLife) {
                item("balances") {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        SectionHeader("账户余额")
                        ResponsiveMetricGrid(
                            listOf(
                                MetricItem("校园卡余额", overview.cardValue, overview.cardCaption, onOpenRecharge),
                                MetricItem("宿舍电费", overview.electricityValue, overview.electricityCaption, onOpenCampusLife),
                                MetricItem("校园网费", overview.networkValue, overview.networkCaption, onOpenNetwork),
                            )
                        )
                    }
                }
            }
            if (searchQuery.isBlank()) {
                item("bus-schedule") {
                Surface(
                    onClick = onOpenBusSchedule,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                ) {
                    Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            Icon(
                                Icons.Outlined.DirectionsBus,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text("下一班校车", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = onOpenBusSchedule, contentPadding = PaddingValues(horizontal = Spacing.sm)) {
                                Text("时刻表")
                            }
                            TextButton(onClick = onOpenBusBooking, contentPadding = PaddingValues(horizontal = Spacing.sm)) {
                                Text("预约")
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                        BusDirection.entries.forEach { direction ->
                            val next = NpuBusSchedule.nextDepartures(now, direction, 1, dayPreferences::dayType).firstOrNull()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    direction.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (next == null) {
                                    Text("暂无班次", style = MaterialTheme.typography.titleSmall)
                                } else {
                                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                                        Text(
                                            next.time.format(HOUR_MINUTE),
                                            style = MaterialTheme.typography.titleMedium.tabularNumbers,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            describeGap(now, next.day.atTime(next.time)),
                                            style = MaterialTheme.typography.bodySmall.tabularNumbers,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item("core-services") {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        SectionHeader("核心原生服务")
                        ServiceGrid(coreEntries, columns = 3)
                    }
                }
                item("life-subsystems") {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        SectionHeader("校园生活与办事", trailing = "卡片 + 移动适配")
                        ServiceGrid(lifeAppEntries, columns = 3)
                    }
                }
                item("official-directory") {
                    OfficialServiceDirectory(
                        searchQuery = "",
                        onOpenNativeRoute = ::dispatchNativeRoute,
                        onOpenSubSystem = onOpenSubSystem,
                    )
                }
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
