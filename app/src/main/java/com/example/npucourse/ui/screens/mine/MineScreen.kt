package com.example.npucourse.ui.screens.mine

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelSources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.npucourse.data.preferences.CardDisplay
import com.example.npucourse.data.preferences.CampusDisplayStore
import com.example.npucourse.data.preferences.CampusLifeStore
import com.example.npucourse.data.repository.ParcelAggregationRepository
import com.example.npucourse.domain.auth.CampusRoute
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.campus.CampusChannel
import com.example.npucourse.domain.campus.CampusChannelDetail
import com.example.npucourse.domain.campus.CampusChannelState
import com.example.npucourse.domain.campus.PickupNotice
import com.example.npucourse.domain.campus.PickupNoticeParser
import com.example.npucourse.domain.school.SchoolFeatures
import com.example.npucourse.ui.screens.campus.CampusConnectionActions
import com.example.npucourse.ui.screens.importer.NwpuLoginDialog
import com.example.npucourse.ui.screens.parcels.ParcelDetailsSheet
import com.example.npucourse.ui.screens.parcels.ParcelServiceLinks
import com.example.npucourse.ui.screens.parcels.PickupClipboardBanner
import com.example.npucourse.ui.screens.parcels.markPickedWithUndo
import kotlinx.coroutines.CancellationException
import com.example.npucourse.ui.components.*
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val CHANNEL_CHECK_TIME = DateTimeFormatter.ofPattern("HH:mm")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MineScreen(
    features: SchoolFeatures,
    campusDetails: StateFlow<Map<CampusChannel, CampusChannelDetail>>,
    pickups: List<ParcelEntity>,
    parcelRepository: ParcelAggregationRepository,
    campusLifeStore: CampusLifeStore,
    onOpenScan: () -> Unit,
    onOpenImport: (List<PickupNotice>?, (() -> Unit)?) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenThemeStudio: () -> Unit = {},
    clipboardAutoDetect: Boolean = true,
    onOpenCainiao: () -> Unit,
    onOpenParcels: () -> Unit,
    onOpenTimetable: () -> Unit,
    onOpenBusBooking: () -> Unit,
    onOpenIcSpace: () -> Unit,
    onOpenIcSeat: () -> Unit,
    onOpenExams: () -> Unit,
    onOpenCampusLife: () -> Unit,
    onOpenNetwork: () -> Unit,
    onOpenClassrooms: () -> Unit,
    onOpenRecharge: () -> Unit,
    campusChannelsPaused: StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false),
) {
    val verified by NwpuSession.verifiedThisRun.collectAsState()
    val logoutPending by NwpuWebViewPool.logoutStore.pending.collectAsState()
    val revision by NwpuSession.accountChanges.collectAsState()
    val cardUpdate by CampusDisplayStore.cardUpdates.collectAsState()
    val lifeUpdates by CampusLifeStore.updates.collectAsState()
    val hasPausedWork by campusChannelsPaused.collectAsState()
    val networkEnv by CampusNetwork.environment.collectAsState()
    val details by campusDetails.collectAsState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var detailId by remember { mutableStateOf<Long?>(null) }
    var showLogin by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    var showAllChannels by rememberSaveable { mutableStateOf(false) }
    var routeChoice by remember { mutableStateOf<CampusRoute?>(null) }
    val firstPickup = remember(pickups) { pickups.minWithOrNull(PickupNoticeParser.pickupOrder) }
    val recentParcelsForDedup by produceState(emptyList<ParcelEntity>(), pickups, parcelRepository) {
        value = withContext(Dispatchers.IO) { parcelRepository.recentParcelsForClipboardDedup() }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    DisposableEffect(Unit) {
        onDispose { NwpuSession.pauseChannelChecks() }
    }

    val metrics = key(revision, cardUpdate, lifeUpdates) {
        val state by produceState(MineBalances(), context, campusLifeStore, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                value = withContext(Dispatchers.IO) {
                    val card = cardUpdate ?: CampusDisplayStore(context).read<CardDisplay>(CampusDisplayStore.CARD)
                    MineBalances(
                        electricity = campusLifeStore.electricity?.let { "${it.amount} ${it.unit.label}" }
                            ?: if (campusLifeStore.selection == null) "未绑定" else "未查询",
                        network = campusLifeStore.network?.let { "${it.amount} ${it.unit.label}" } ?: "未查询",
                        card = card?.data?.balance?.let { if (it.endsWith("元")) it else "$it 元" } ?: "未查询",
                    )
                }
            }
        }
        state
    }

    fun showMessage(message: String?) {
        message?.let { scope.launch { snackbar.showSnackbar(it) } }
    }

    fun openChannelTarget(channel: CampusChannel) {
        when (channel) {
            CampusChannel.Timetable -> onOpenTimetable()
            CampusChannel.Exams -> onOpenExams()
            CampusChannel.Classrooms -> onOpenClassrooms()
            CampusChannel.Bus -> onOpenBusBooking()
            CampusChannel.Rooms -> onOpenIcSpace()
            CampusChannel.Seats -> onOpenIcSeat()
            CampusChannel.Card -> onOpenRecharge()
            CampusChannel.Electricity -> onOpenCampusLife()
            CampusChannel.Network -> onOpenNetwork()
            CampusChannel.Parcels -> onOpenParcels()
        }
    }

    if (showLogin) NwpuLoginDialog(
        onDismiss = { showLogin = false },
        onAuthenticated = { showLogin = false },
        forceRelogin = verified,
    )
    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出校园账号登录？") },
            text = { Text("将清除所有西工大服务会话、Cookie、本地缓存与记住的账密（保留淘宝/菜鸟绑定和本地课表）。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    NwpuWebViewPool.logoutAll(context) { showMessage("已退出校园账号登录") }
                }) { Text("确认退出") }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("取消") } },
        )
    }
    detailId?.let { id -> ParcelDetailsSheet(id, parcelRepository) { detailId = null } }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        TopAppBar(title = { Text("我的") }, actions = {
            IconButton(onClick = onOpenThemeStudio) { Icon(Icons.Outlined.Palette, "外观与主题") }
            IconButton(onClick = onOpenSettings) { Icon(Icons.Outlined.Settings, "设置") }
        })
    }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
            contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
        ) {
            if (features.nwpuServices) {
                item("account-and-channels") {
                    val total = CampusChannel.entries.size
                    val readyCount = details.values.count { it.state == CampusChannelState.Ready }
                    val issueCount = details.values.count { it.state.issueTone() != null }
                    val deferredCount = details.values.count { it.state == CampusChannelState.Deferred }
                    val activeCount = details.values.count {
                        it.state == CampusChannelState.Checking || it.state == CampusChannelState.Queued
                    }
                    val pausedIncomplete = hasPausedWork && activeCount == 0

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    ) {
                        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.Person, null, tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f)) {
                                    Text("校园账号", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        if (verified) "当前进程已确认校园会话" else "使用西工大统一身份认证",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                StatusLabel(
                                    if (verified) "已验证" else "待验证",
                                    tone = if (verified) StatusTone.Success else StatusTone.Warning,
                                )
                            }
                            FlowRow(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                            ) {
                                Button(
                                    onClick = { showLogin = true },
                                    contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
                                ) {
                                    Text(if (verified) "重新登录" else "登录校园账号", maxLines = 1, softWrap = false)
                                }
                                val hasCachedAccountData = verified ||
                                    metrics.card != "未查询" ||
                                    metrics.network != "未查询" ||
                                    metrics.electricity !in setOf("未查询", "未绑定") ||
                                    campusLifeStore.selection != null
                                if (hasCachedAccountData || logoutPending) {
                                    OutlinedButton(
                                        onClick = { confirmLogout = true },
                                        contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
                                    ) {
                                        Text(if (logoutPending) "重试退出" else "退出", maxLines = 1, softWrap = false)
                                    }
                                }
                                TextButton(
                                    onClick = {
                                        showDiagnostics = !showDiagnostics
                                        if (showDiagnostics && verified && details.isEmpty()) {
                                            if (hasPausedWork) NwpuSession.resumeChannelChecks() else NwpuSession.recheckChannels()
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = Spacing.sm, vertical = Spacing.xs),
                                ) {
                                    Text(if (showDiagnostics) "收起诊断" else "渠道诊断", maxLines = 1, softWrap = false)
                                }
                            }

                            val summaryText = when {
                                details.isEmpty() && pausedIncomplete -> "已暂停 · 尚未完成核验"
                                details.isEmpty() -> "未探测 · 仅在展开或刷新时按主机并发核验"
                                activeCount > 0 -> "核验中 · 可用 $readyCount / $total（运行/排队 $activeCount）"
                                pausedIncomplete -> "已暂停 · 可用 $readyCount / $total"
                                readyCount == total -> "全部 $readyCount / $total 渠道已就绪"
                                issueCount > 0 -> "可用 $readyCount / $total · $issueCount 项需处理"
                                deferredCount > 0 -> "可用 $readyCount / $total · $deferredCount 项使用中稍后核验"
                                else -> "可用 $readyCount / $total · 其余待核验"
                            }
                            Text(
                                summaryText,
                                style = MaterialTheme.typography.bodySmall.tabularNumbers,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            if (showDiagnostics) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(
                                        onClick = { NwpuSession.recheckChannels(force = true) },
                                        enabled = activeCount == 0,
                                    ) { Text("刷新全部") }
                                    if (pausedIncomplete) {
                                        TextButton(onClick = NwpuSession::resumeChannelChecks) { Text("继续") }
                                    }
                                    Spacer(Modifier.weight(1f))
                                    TextButton(onClick = { showAllChannels = !showAllChannels }) {
                                        Text(if (showAllChannels) "仅看异常" else "全部($total)")
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                    Text("全局线路", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Row(
                                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        FilterChip(
                                            selected = routeChoice == null,
                                            onClick = {
                                                routeChoice = null
                                                CampusNetwork.routes.preferGlobal(null)
                                                if (verified) NwpuSession.recheckChannels(force = true)
                                            },
                                            label = { Text("自动") },
                                        )
                                        FilterChip(
                                            selected = routeChoice == CampusRoute.Direct,
                                            onClick = {
                                                routeChoice = CampusRoute.Direct
                                                CampusNetwork.routes.preferGlobal(CampusRoute.Direct)
                                                if (verified) NwpuSession.recheckChannels(force = true)
                                            },
                                            label = { Text("校园网直连") },
                                        )
                                        FilterChip(
                                            selected = routeChoice == CampusRoute.WebVpn,
                                            onClick = {
                                                routeChoice = CampusRoute.WebVpn
                                                CampusNetwork.routes.preferGlobal(CampusRoute.WebVpn)
                                                if (verified) NwpuSession.recheckChannels(force = true)
                                            },
                                            label = { Text("WebVPN") },
                                        )
                                    }
                                }
                                if (networkEnv.vpn && (issueCount > 0 || activeCount > 0)) {
                                    CampusConnectionActions(
                                        entry = "https://jwxt.nwpu.edu.cn/student/for-std/course-table",
                                        loading = activeCount > 0,
                                        failed = issueCount > 0,
                                        onReload = { NwpuSession.recheckChannels(force = true) },
                                    )
                                }
                                val visibleChannels = CampusChannel.entries.filter { channel ->
                                    if (showAllChannels || details.isEmpty()) true
                                    else {
                                        val st = details[channel]?.state
                                        st == null || st.issueTone() != null || st == CampusChannelState.Checking || st == CampusChannelState.Queued
                                    }
                                }
                                for (channel in visibleChannels) {
                                    val detail = details[channel]
                                    val state = detail?.state
                                    val tone = state?.issueTone()
                                    val timeLabel = detail?.checkedAtMillis?.takeIf { it > 0L }?.let { millis ->
                                        CHANNEL_CHECK_TIME.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
                                    }
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(channel.label, style = MaterialTheme.typography.bodyMedium)
                                            val subtitle = listOfNotNull(state?.label ?: "未探测", timeLabel).joinToString(" · ")
                                            Text(
                                                subtitle,
                                                style = MaterialTheme.typography.labelSmall.tabularNumbers,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            detail?.note?.takeIf(String::isNotBlank)?.let { note ->
                                                Text(
                                                    note,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (tone == StatusTone.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (state != null) {
                                            StatusLabel(
                                                state.label,
                                                tone = tone ?: if (state == CampusChannelState.Ready) StatusTone.Success else StatusTone.Info,
                                            )
                                        }
                                        if (tone != null) {
                                            TextButton(
                                                onClick = { openChannelTarget(channel) },
                                                contentPadding = PaddingValues(horizontal = Spacing.sm),
                                            ) { Text("处理") }
                                        }
                                        TextButton(
                                            onClick = { NwpuSession.recheckChannel(channel) },
                                            enabled = state != CampusChannelState.Checking && state != CampusChannelState.Queued,
                                            contentPadding = PaddingValues(horizontal = Spacing.sm),
                                        ) { Text("重试") }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item("metrics") {
                val metricItems = buildList {
                    if (features.campusLife) {
                        add(MetricItem("宿舍电费", metrics.electricity, onClick = onOpenCampusLife))
                        add(MetricItem("校园网费", metrics.network, onClick = onOpenNetwork))
                        add(MetricItem("校园卡余额", metrics.card, onClick = onOpenRecharge))
                    }
                    add(MetricItem("待取件数", "${pickups.size} 件", onClick = onOpenParcels))
                }
                ResponsiveMetricGrid(metricItems)
            }

            item("pickup-clipboard") {
                PickupClipboardBanner(enabled = clipboardAutoDetect, existingParcels = recentParcelsForDedup) { notices, markDismissed ->
                    if (notices.any { it.place.isBlank() && it.tracking.isBlank() }) onOpenImport(notices, markDismissed)
                    else scope.launch {
                        try {
                            parcelRepository.recordPickups(notices, ParcelSources.IMPORT)
                            markDismissed()
                            showMessage("已添加 ${notices.size} 件待取信息")
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            showMessage("无法保存取件信息，请打开包裹中心重试")
                        }
                    }
                }
            }

            item("pickups") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                ) {
                    Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("待取包裹", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            IconButton(onClick = onOpenScan) { Icon(Icons.Outlined.QrCodeScanner, "扫描快递条码") }
                            IconButton(onClick = { onOpenImport(null, null) }) { Icon(Icons.Outlined.ContentPaste, "导入取件信息") }
                        }
                        val parcel = firstPickup
                        if (parcel != null) {
                            val code = parcel.pickupCode?.takeIf(String::isNotBlank)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(code ?: "暂无取件码", style = MaterialTheme.typography.headlineSmall.tabularNumbers)
                                    Text(
                                        parcel.stationName ?: "未填写站点",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (code != null) {
                                    TextButton(onClick = {
                                        clipboard.setText(AnnotatedString(code))
                                        showMessage("已复制取件码")
                                    }) { Text("复制") }
                                } else {
                                    TextButton(onClick = { detailId = parcel.id }) { Text("详情") }
                                }
                                TextButton(onClick = { scope.launch { markPickedWithUndo(parcelRepository, parcel.id, snackbar) } }) {
                                    Text("已取")
                                }
                            }
                        } else {
                            Text(
                                "暂无待取快递，可扫码或导入取件短信。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                            TextButton(onClick = onOpenParcels, contentPadding = PaddingValues(horizontal = Spacing.sm)) {
                                Text("全部包裹", style = MaterialTheme.typography.labelMedium)
                            }
                            TextButton(
                                onClick = { showMessage(ParcelServiceLinks.taobaoIdentity(context)) },
                                contentPadding = PaddingValues(horizontal = Spacing.sm),
                            ) {
                                Text("驿站身份码", style = MaterialTheme.typography.labelMedium)
                            }
                            TextButton(
                                onClick = { showMessage(ParcelServiceLinks.pinduoduo(context, identity = true)) },
                                contentPadding = PaddingValues(horizontal = Spacing.sm),
                            ) {
                                Text("拼多多身份码", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            item("bindings-and-settings") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                ) {
                    Column {
                        ListItem(
                            headlineContent = { Text("外观与主题工坊") },
                            supportingContent = { Text("10 套主题配色、纹理背景、自定义强调色与立绘") },
                            leadingContent = { Icon(Icons.Outlined.Palette, null, tint = MaterialTheme.colorScheme.primary) },
                            trailingContent = { Icon(Icons.Outlined.ChevronRight, null) },
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            modifier = Modifier.clickable(onClick = onOpenThemeStudio),
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                        ListItem(
                            headlineContent = { Text("淘宝 / 菜鸟绑定管理") },
                            supportingContent = { Text("独立登录态，同步菜鸟包裹与驿站信息") },
                            leadingContent = { Icon(Icons.Outlined.LocalShipping, null, tint = MaterialTheme.colorScheme.primary) },
                            trailingContent = { Icon(Icons.Outlined.ChevronRight, null) },
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            modifier = Modifier.clickable(onClick = onOpenCainiao),
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                        ListItem(
                            headlineContent = { Text("应用设置") },
                            supportingContent = { Text("课前提醒、作息时间、剪贴板识别与导出") },
                            leadingContent = { Icon(Icons.Outlined.Settings, null, tint = MaterialTheme.colorScheme.primary) },
                            trailingContent = { Icon(Icons.Outlined.ChevronRight, null) },
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            modifier = Modifier.clickable(onClick = onOpenSettings),
                        )
                    }
                }
            }
        }
    }
}

private data class MineBalances(
    val electricity: String = "未查询",
    val network: String = "未查询",
    val card: String = "未查询",
)
