package com.example.npucourse.ui.screens.campus

import android.content.ActivityNotFoundException
import android.content.Intent
import android.webkit.WebView
import androidx.core.net.toUri
import com.example.npucourse.ui.components.NoticeKind
import com.example.npucourse.ui.components.StatusBanner
import com.example.npucourse.ui.components.UiAction
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import com.example.npucourse.data.preferences.CampusDisplayStore
import com.example.npucourse.data.preferences.CampusSnapshot
import com.example.npucourse.data.preferences.BookingPresetStore
import com.example.npucourse.ui.components.addCampusCalendarEvent
import com.example.npucourse.ui.components.campusEventTime
import com.example.npucourse.data.preferences.BookingDisplay
import com.example.npucourse.data.preferences.toBookingDisplay
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.data.repository.OfficialIcSpaceRepository
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.campus.IcSpaceJson
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 自修室/静音仓座位预约：与研修间同一套官方接口（ic.nwpu.edu.cn），
 * 区域来自 seatMenu 树，座位列表与占用时段来自 GET /reserve?sysKind=8，
 * 提交走 POST /reserve/quickResv（sysKind=32），滑块验证码与研修间一致。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IcSeatBookingScreen(onBack: () -> Unit) {
    val repository = remember { OfficialIcSpaceRepository() }
    val session = remember { IcBookingSession(repository) }
    val sessionGeneration by NwpuSession.events.collectAsState()
    val accountRevision by NwpuSession.accountChanges.collectAsState()
    val displayContext = androidx.compose.ui.platform.LocalContext.current
    val displayStore = remember(displayContext) { CampusDisplayStore(displayContext) }
    val bookingDisplayKey = CampusDisplayStore.SEAT
    val displayRevision by NwpuSession.accountChanges.collectAsState()
    var bookingDisplay by remember(displayRevision) { mutableStateOf<CampusSnapshot<List<BookingDisplay>>?>(null) }
    var bookingDisplayOwner by remember(displayRevision) { mutableStateOf<Long?>(null) }
    var directoryDisplay by remember(displayRevision) { mutableStateOf(displayStore.read<List<String>>(bookingDisplayKey + "-directory")) }
    var areas by remember { mutableStateOf<List<IcSpaceJson.SeatArea>>(emptyList()) }
    var selectedArea by remember { mutableStateOf<IcSpaceJson.SeatArea?>(null) }
    var selectedDate by remember { mutableStateOf(LocalDate.now(IcSpaceJson.SCHOOL_ZONE)) }
    var seats by remember { mutableStateOf<List<IcSpaceJson.Seat>?>(null) }
    var reservations by remember(accountRevision) { mutableStateOf<List<IcSpaceJson.Reservation>?>(null) }
    var reservationsOwner by remember(accountRevision) { mutableStateOf<Long?>(null) }
    var reservationsError by remember(accountRevision) { mutableStateOf<String?>(null) }
    var pendingBooking by remember(accountRevision) { mutableStateOf<IcSpaceJson.RoomBookingReceipt?>(null) }
    var pendingCheckedAfterSubmit by remember(accountRevision) { mutableStateOf(false) }
    var cancelTarget by remember(accountRevision) { mutableStateOf<IcSpaceJson.Reservation?>(null) }
    var endEarlyTarget by remember(accountRevision) { mutableStateOf<IcSpaceJson.Reservation?>(null) }
    var seatQuery by remember { mutableStateOf("") }
    var onlyAvailable by remember { mutableStateOf(false) }
    var seatsError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    var message by remember(accountRevision) { mutableStateOf<String?>(null) }
    // 提示语气：成功用主色、失败用错误色（红色会被理解成"出错了"）
    var noticeKind by remember(accountRevision) { mutableStateOf(NoticeKind.ERROR) }
    var bookingSeat by remember(accountRevision) { mutableStateOf<IcSpaceJson.Seat?>(null) }
    var accNo by remember(accountRevision) { mutableStateOf<Long?>(null) }
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now(IcSpaceJson.SCHOOL_ZONE) }
    val appContext = LocalContext.current
    val webCapability = remember { NwpuWebViewPool.probe(appContext) }

    if (webCapability !is NwpuWebViewPool.WebCapability.Ready) {
        WebCapabilityBlocker(capability = webCapability, onBack = onBack)
        return
    }

    fun loadAreas() {
        val view = session.browser ?: return
        if (!session.pageReady || busy) return
        busy = true
        seatsError = null
        val startAcctRev = NwpuSession.accountChanges.value
        session.launchRead(scope) {
            try {
                val currentAccNo = session.readAccount(view) ?: return@launchRead
                session.accountConfirmed()
                if (NwpuSession.accountChanges.value != startAcctRev) return@launchRead
                val switched = (accNo != null && accNo != currentAccNo) ||
                    (reservationsOwner != null && reservationsOwner != currentAccNo)
                if (switched) {
                    reservations = null
                    reservationsOwner = null
                    reservationsError = null
                    pendingBooking = null
                    cancelTarget = null
                    endEarlyTarget = null
                    bookingSeat = null
                    bookingDisplay = null
                    bookingDisplayOwner = null
                }
                accNo = currentAccNo
                displayStore.setActiveIcAccount(currentAccNo)
                if (bookingDisplayOwner != currentAccNo) {
                    bookingDisplay = displayStore.readAccountBookings(bookingDisplayKey, currentAccNo)
                    bookingDisplayOwner = currentAccNo
                }
                if (pendingBooking == null) {
                    displayStore.readPendingSeat(currentAccNo)?.let { saved ->
                        val savedDate = runCatching { LocalDate.parse(saved.date) }.getOrNull()
                        if (savedDate != null) {
                            pendingBooking = IcSpaceJson.RoomBookingReceipt(
                                saved.devId, saved.roomName, savedDate, saved.begin, saved.end, "", setOf(saved.accNo),
                            )
                            pendingCheckedAfterSubmit = false
                            noticeKind = NoticeKind.PENDING
                            message = "检测到上次未确认的座位预约（${saved.roomName} ${saved.begin}–${saved.end}），正在核对官方预约记录。"
                        } else {
                            displayStore.clearPendingSeat(currentAccNo)
                        }
                    }
                }
                val expected = pendingBooking
                try {
                    val fetchedReservations = repository.myReservations(view, minOf(today, expected?.date ?: today), maxOf(today.plusDays(7), expected?.date ?: today))
                        .filter { it.kind != IcSpaceJson.ReservationKind.Room }
                    if (NwpuSession.accountChanges.value != startAcctRev || accNo != currentAccNo) return@launchRead
                    reservations = fetchedReservations
                    reservationsOwner = currentAccNo
                    val summaryRows = fetchedReservations.mapNotNull { it.toBookingDisplay() }.take(30)
                    bookingDisplay = displayStore.saveAccountBookings(bookingDisplayKey, currentAccNo, summaryRows)
                    bookingDisplayOwner = currentAccNo
                    reservationsError = null
                    if (expected != null && expected == pendingBooking) {
                        val confirmed = expected.matchingReservation(fetchedReservations)
                        if (confirmed != null) {
                            pendingBooking = null
                            pendingCheckedAfterSubmit = false
                            displayStore.clearPendingSeat(currentAccNo)
                            noticeKind = NoticeKind.SUCCESS
                            message = "${expected.roomName} ${expected.begin}–${expected.end} 已在官方预约记录中确认"
                        } else {
                            pendingCheckedAfterSubmit = true
                            noticeKind = NoticeKind.PENDING
                            message = "官方记录中暂未查到该座位预约；请核对上方记录后再解锁继续"
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (failure is OfficialIcSpaceRepository.VerificationRequired) throw failure
                    reservationsError = failure.message ?: "预约记录读取失败"
                    if (expected != null && expected == pendingBooking) {
                        pendingCheckedAfterSubmit = false
                        noticeKind = NoticeKind.PENDING
                        message = "官方预约记录读取失败，请先刷新核对后再试"
                    }
                }
                areas = repository.seatAreas(view)
                directoryDisplay = displayStore.save(bookingDisplayKey + "-directory", areas.map { it.name.take(100) }.take(30))
                val areaId = selectedArea?.areaId
                selectedArea = areas.firstOrNull { it.areaId == (areaId ?: BookingPresetStore(appContext).read(CampusDisplayStore.SEAT)?.areaId) }
                    ?: areas.firstOrNull { it.remain > 0 } ?: areas.firstOrNull()
                seats = null
                seats = selectedArea?.let { area -> repository.seats(view, area.areaId, selectedDate) } ?: emptyList()
                // 成功提示保留；只有非成功提示才被新的成功加载清掉
                if (noticeKind == NoticeKind.ERROR) message = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (failure is OfficialIcSpaceRepository.VerificationRequired && session.browser === view) {
                    session.challengeRequired(view.url.orEmpty())
                }
                seatsError = failure.message ?: "座位数据加载失败"
            } finally {
                busy = false
            }
        }
    }

    fun loadSeats() {
        val area = selectedArea ?: return
        val view = session.browser ?: return
        if (busy) return
        busy = true
        seats = null
        seatsError = null
        session.launchRead(scope) {
            try {
                seats = repository.seats(view, area.areaId, selectedDate)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (failure is OfficialIcSpaceRepository.VerificationRequired && session.browser === view) {
                    session.challengeRequired(view.url.orEmpty())
                }
                seatsError = failure.message ?: "座位查询失败"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(session.readyUrl, accountRevision) {
        if (session.pageReady) {
            snapshotFlow { busy }.first { !it }
            loadAreas()
        }
    }

    fun refresh() {
        if (busy) return
        if (noticeKind == NoticeKind.ERROR) message = null
        session.retry { loadAreas() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("座位预约") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (session.verificationVisible) {
                        TextButton(onClick = session::closeVerification) { Text("返回应用登录") }
                    }
                    TextButton(onClick = { refresh() }, enabled = !busy && !session.pageLoading) {
                        Text("刷新")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
            val activeReservations = if (reservationsOwner != null && reservationsOwner == accNo) reservations else null
            if (activeReservations == null || reservationsError != null) {
                CachedBookingDisplay(
                    if (bookingDisplayOwner != null && bookingDisplayOwner == accNo) bookingDisplay else null,
                    directoryDisplay,
                )
            }
            IcBookingWebViewPane(
                serviceKey = SERVICE_KEY_IC, session = session,
                allowSessionRefresh = !busy && bookingSeat == null && cancelTarget == null && endEarlyTarget == null,
                reading = busy,
                readError = seatsError ?: reservationsError,
                canSwitchRoute = bookingSeat == null && cancelTarget == null && endEarlyTarget == null && !cancelling,
            )
            val displayMessage = session.error ?: if (session.loginSubmittedAt != 0L) {
                "正在等学校确认登录…"
            } else {
                message
            }
            val displayKind = when {
                session.error != null -> NoticeKind.ERROR
                session.loginSubmittedAt != 0L -> NoticeKind.PENDING
                else -> noticeKind
            }
            if (displayMessage != null) {
                val retry = if (displayKind == NoticeKind.ERROR && !busy && !session.pageLoading) {
                    UiAction("重试") { refresh() }
                } else null
                StatusBanner(
                    displayKind.tone, displayMessage,
                    modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs),
                    action = retry,
                )
            }
            val activePending = pendingBooking
            if (activePending != null && session.error == null && session.loginSubmittedAt == 0L) {
                if (displayMessage == null || displayKind != NoticeKind.PENDING) {
                    StatusBanner(
                        NoticeKind.PENDING.tone,
                        "有未确认的座位预约（${activePending.roomName} ${activePending.begin}–${activePending.end}），核对预约记录后再继续预约。",
                        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs),
                    )
                }
                if (!busy) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg), horizontalArrangement = Arrangement.End) {
                        if (pendingCheckedAfterSubmit && reservations != null && reservationsError == null) {
                            TextButton(onClick = {
                                accNo?.let { displayStore.clearPendingSeat(it) }
                                pendingBooking = null
                                pendingCheckedAfterSubmit = false
                                noticeKind = NoticeKind.SUCCESS
                                message = "已核对最新预约记录，可继续选择座位。"
                            }) { Text("已核对未占用") }
                        } else {
                            TextButton(onClick = { refresh() }) { Text("刷新核对记录") }
                        }
                    }
                }
            }
            if (busy || session.pageLoading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (!session.verificationVisible && session.needsLogin) {
                IcBookingLoginCard(session)
            } else if (session.pageReady) {
                val filteredSeats = remember(seats, seatQuery, onlyAvailable, selectedDate) {
                    seats?.filter { it.name.contains(seatQuery.trim(), ignoreCase = true) &&
                        (!onlyAvailable || it.schedule.choices(selectedDate).reason == null) }
                }
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = Spacing.lg)) {
                    item {
                        Text("我的座位预约", style = MaterialTheme.typography.titleSmall)
                        Text(reservationsError ?: when {
                            reservations == null -> "正在读取预约记录…"
                            reservations.orEmpty().isEmpty() -> "未来 7 天暂无座位预约"
                            reservations.orEmpty().any { it.kind == IcSpaceJson.ReservationKind.Unknown } -> "含学校未标明类型的预约，请核对位置名称"
                            else -> "未来 7 天 · ${reservations.orEmpty().size} 笔"
                        }, style = MaterialTheme.typography.bodySmall)
                    }
                    itemsIndexed(
                        if (reservationsOwner != null && reservationsOwner == accNo) reservations.orEmpty() else emptyList(),
                        key = { idx, res -> icReservationListKey(res, idx) },
                    ) { _, reservation ->
                        fun performSeatQuickAction(label: String, action: suspend (WebView) -> Result<String>) {
                            val view = session.browser ?: return
                            val requestOwner = accNo ?: return
                            val startAcctRev = NwpuSession.accountChanges.value
                            if (busy || !session.pageReady) return
                            busy = true
                            session.launchRead(scope) {
                                try {
                                    action(view).onSuccess { msg ->
                                        noticeKind = NoticeKind.SUCCESS
                                        message = msg
                                        try {
                                            val fetched = repository.myReservations(view, today, today.plusDays(7))
                                                .filter { it.kind != IcSpaceJson.ReservationKind.Room }
                                            if (NwpuSession.accountChanges.value == startAcctRev && accNo == requestOwner) {
                                                reservations = fetched
                                                reservationsOwner = requestOwner
                                                val summaryRows = fetched.mapNotNull { it.toBookingDisplay() }.take(30)
                                                bookingDisplay = displayStore.saveAccountBookings(bookingDisplayKey, requestOwner, summaryRows)
                                                bookingDisplayOwner = requestOwner
                                            }
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            reservationsError = "操作已受理，预约列表刷新失败，请点击刷新核对"
                                            message = "$msg（预约列表刷新失败，请点击刷新核对）"
                                        }
                                    }.onFailure { failure ->
                                        noticeKind = NoticeKind.ERROR
                                        message = "${label}失败：${failure.message ?: "请打开官方页面操作"}"
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    noticeKind = NoticeKind.ERROR
                                    message = "${label}未完成：${failure.message ?: "请刷新重试"}"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                        Card(Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
                            Column(Modifier.padding(Spacing.sm)) {
                                Text(reservation.roomName.ifBlank { reservation.theme }, style = MaterialTheme.typography.titleSmall)
                                Text(formatRange(reservation.beginTimeMillis, reservation.endTimeMillis), style = MaterialTheme.typography.bodySmall.tabularNumbers)
                                if (reservation.kind == IcSpaceJson.ReservationKind.Unknown) {
                                    Text("类型未注明", style = MaterialTheme.typography.labelSmall)
                                }
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                    if (reservation.upcoming || reservation.ongoing) {
                                        TextButton(onClick = {
                                            try {
                                                appContext.startActivity(Intent(Intent.ACTION_VIEW, OfficialIcSpaceRepository.ENTRY_URL.toUri()))
                                            } catch (_: ActivityNotFoundException) {
                                                noticeKind = NoticeKind.ERROR
                                                message = "请在西工大 App 或浏览器打开图书馆座位签到"
                                            }
                                        }) { Text("去签到") }
                                    }
                                    TextButton(onClick = { addCampusCalendarEvent(appContext, "图书馆座位预约", reservation.roomName,
                                        reservation.beginTimeMillis, reservation.endTimeMillis) }) { Text("添加到日历") }
                                    if (reservation.kind == IcSpaceJson.ReservationKind.Seat && reservation.ongoing && reservation.resvId > 0L) {
                                        TextButton(
                                            onClick = { performSeatQuickAction("续时") { v -> repository.expandReservation(v, reservation.resvId) } },
                                            enabled = !busy && reservationsError == null,
                                        ) { Text("续时") }
                                        TextButton(
                                            onClick = { performSeatQuickAction("暂离") { v -> repository.tempLeave(v, reservation.resvId) } },
                                            enabled = !busy && reservationsError == null,
                                        ) { Text("暂离") }
                                        TextButton(
                                            onClick = { endEarlyTarget = reservation },
                                            enabled = !busy && reservationsError == null,
                                        ) { Text("提前结束") }
                                    }
                                    if (reservation.cancellable && reservation.uuid.isNotBlank() && reservation.beginTimeMillis > System.currentTimeMillis()) {
                                        TextButton(onClick = { cancelTarget = reservation }, enabled = !busy && reservationsError == null) { Text("取消预约") }
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Text("选择区域", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Spacing.sm))
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            areas.forEach { area ->
                                FilterChip(
                                    selected = area.areaId == selectedArea?.areaId,
                                    enabled = !busy,
                                    onClick = {
                                        if (selectedArea?.areaId != area.areaId) {
                                            selectedArea = area
                                            loadSeats()
                                        }
                                    },
                                    label = { Text(area.name) },
                                )
                            }
                        }
                        BookingDateChips(today, selectedDate, !busy) { day ->
                            selectedDate = day
                            loadSeats()
                        }
                        OutlinedTextField(seatQuery, { seatQuery = it }, label = { Text("按座位号筛选") },
                            singleLine = true, modifier = Modifier.fillMaxWidth())
                        FilterChip(onlyAvailable, { onlyAvailable = !onlyAvailable }, label = { Text("只看可约座位") })
                    }
                    when {
                        seatsError != null -> item {
                            Text(
                                "座位查询失败。$seatsError",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(vertical = Spacing.md),
                            )
                            TextButton(onClick = { refresh() }, enabled = !busy) { Text("重试座位查询") }
                        }
                        seats == null -> item {
                            Box(Modifier.fillMaxWidth().padding(Spacing.xl), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator()
                                    Text(
                                        "正在读取座位…（首次使用需要先完成学校登录）",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = Spacing.sm),
                                    )
                                }
                            }
                        }
                        filteredSeats.isNullOrEmpty() -> item {
                            Text(
                                "没有符合条件的座位",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = Spacing.lg),
                            )
                        }
                        else -> items(filteredSeats.orEmpty(), key = { it.devId }) { seat ->
                            val times = remember(seat, selectedDate, busy) { seat.schedule.choices(selectedDate) }
                            Card(Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
                                Column(Modifier.padding(Spacing.sm)) {
                                    Text(seat.name, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "开放 " + seat.openingWindows.joinToString("、") { "${it.start}–${it.end}" } +
                                            (if (seat.maxResvMinutes > 0) " · 单次最长 ${formatSeatDuration(seat.maxResvMinutes)}" else ""),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    BookingAvailability(times)
                                    Button(
                                        onClick = { bookingSeat = seat },
                                        enabled = !busy && accNo != null && times.reason == null && pendingBooking == null,
                                        modifier = Modifier.padding(top = Spacing.xs),
                                    ) {
                                        Text("选择时段")
                                    }
                                }
                            }
                        }
                    }
                    item {
                        TextButton(onClick = { loadAreas() }, modifier = Modifier.padding(vertical = Spacing.sm)) { Text("重新加载") }
                    }
                }
            }
        }
    }

    cancelTarget?.let { reservation ->
        AlertDialog(
            onDismissRequest = { cancelTarget = null },
            title = { Text("取消这笔预约？") },
            text = { Text("${reservation.roomName} · ${formatRange(reservation.beginTimeMillis, reservation.endTimeMillis)}", style = MaterialTheme.typography.bodyMedium.tabularNumbers) },
            dismissButton = { TextButton(onClick = { cancelTarget = null }) { Text("保留预约") } },
            confirmButton = {
                Button(enabled = !busy && session.pageReady, onClick = {
                    val identity = IcBookingIdentity(session.browser, session.readyUrl, accNo, sessionGeneration, accountRevision)
                    cancelTarget = null
                    busy = true
                    cancelling = true
                    scope.launch {
                        try {
                            message = repository.cancel(identity.requireAccount(repository), reservation)
                            noticeKind = NoticeKind.SUCCESS
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            message = failure.message ?: "取消结果未确认，请查看我的预约"
                            noticeKind = NoticeKind.ERROR
                        } finally {
                            busy = false
                            cancelling = false
                        }
                        loadAreas()
                    }
                }) { Text("确认取消") }
            },
        )
    }

    endEarlyTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { endEarlyTarget = null },
            title = { Text("确定要提前结束座位使用吗？") },
            text = { Text("${target.roomName.ifBlank { target.theme }}（${formatRange(target.beginTimeMillis, target.endTimeMillis)}）将立即释放，无法撤销。") },
            dismissButton = { TextButton(onClick = { endEarlyTarget = null }) { Text("继续使用") } },
            confirmButton = {
                Button(
                    enabled = !busy && session.pageReady,
                    onClick = {
                        val view = session.browser
                        val requestOwner = accNo
                        val startAcctRev = NwpuSession.accountChanges.value
                        endEarlyTarget = null
                        if (view != null && requestOwner != null) {
                            busy = true
                            session.launchRead(scope) {
                                try {
                                    repository.endEarly(view, target.resvId, target.uuid).onSuccess { msg ->
                                        noticeKind = NoticeKind.SUCCESS
                                        message = msg
                                        try {
                                            val fetched = repository.myReservations(view, today, today.plusDays(7))
                                                .filter { it.kind != IcSpaceJson.ReservationKind.Room }
                                            if (NwpuSession.accountChanges.value == startAcctRev && accNo == requestOwner) {
                                                reservations = fetched
                                                reservationsOwner = requestOwner
                                                val summaryRows = fetched.mapNotNull { it.toBookingDisplay() }.take(30)
                                                bookingDisplay = displayStore.saveAccountBookings(bookingDisplayKey, requestOwner, summaryRows)
                                                bookingDisplayOwner = requestOwner
                                            }
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            reservationsError = "操作已受理，预约列表刷新失败，请点击刷新核对"
                                            message = "$msg（预约列表刷新失败，请点击刷新核对）"
                                        }
                                    }.onFailure { failure ->
                                        noticeKind = NoticeKind.ERROR
                                        message = "提前结束失败：${failure.message ?: "请打开官方页面操作"}"
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    noticeKind = NoticeKind.ERROR
                                    message = "提前结束未完成：${failure.message ?: "请刷新重试"}"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                ) { Text("确认结束") }
            },
        )
    }

    bookingSeat?.let { seat ->
        SeatBookingDialog(
            seat = seat,
            areaId = selectedArea?.areaId ?: 0L,
            date = selectedDate,
            repository = repository,
            identity = IcBookingIdentity(session.browser, session.readyUrl, accNo, sessionGeneration, accountRevision),
            onDismiss = { bookingSeat = null },
            onUnconfirmed = { expected ->
                pendingBooking = expected
                pendingCheckedAfterSubmit = false
                message = "学校未返回明确的座位预约结果，正在核对官方预约记录。"
                noticeKind = NoticeKind.PENDING
                loadAreas()
            },
            onBooked = { msg ->
                bookingSeat = null
                pendingBooking = null
                pendingCheckedAfterSubmit = false
                // 服务端 message 可能已带"预约成功"，避免拼成"预约成功：预约成功…"
                message = if (msg.contains("成功")) msg else "预约成功：$msg"
                noticeKind = NoticeKind.SUCCESS
                loadAreas()
            },
        )
    }
}

/** 座位与研修间共用人工验证码，验证通过后才显示可提交状态。 */
@Composable
private fun SeatBookingDialog(
    seat: IcSpaceJson.Seat,
    areaId: Long,
    date: LocalDate,
    repository: OfficialIcSpaceRepository,
    identity: IcBookingIdentity,
    onDismiss: () -> Unit,
    onUnconfirmed: (IcSpaceJson.RoomBookingReceipt) -> Unit,
    onBooked: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val currentIdentity by rememberUpdatedState(identity)
    val captcha = remember(identity) { IcManualCaptchaState(repository, identity) { currentIdentity } }
    val presetContext = androidx.compose.ui.platform.LocalContext.current
    val presets = remember(presetContext) { BookingPresetStore(presetContext) }
    val summaries = remember(presetContext) { CampusDisplayStore(presetContext) }
    val times = remember(seat, date) { seat.schedule.choices(date) }
    var beginTime by remember(times) { mutableStateOf(times.starts.firstOrNull().orEmpty()) }
    var endTime by remember(times) { mutableStateOf(times.ends(beginTime).firstOrNull().orEmpty()) }
    var submitting by remember { mutableStateOf(false) }
    var verifying by remember(identity) { mutableStateOf(false) }
    var pendingReceipt by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf<String?>(null) }
    val editing = !submitting && !captcha.busy && !pendingReceipt

    fun submit() {
        if (submitting || captcha.verification == null) return
        val requestIdentity = identity
        val requestBegin = beginTime
        val requestEnd = endTime
        submitting = true
        resultText = null
        scope.launch {
            try {
                if (currentIdentity != requestIdentity) throw IcSpaceJson.IcSpaceException("登录状态已变化，请重新核对")
                val view = requestIdentity.requireAccount(repository)
                repository.validateTime(seat.schedule, date, requestBegin, requestEnd)
                val checked = captcha.consumeVerification() ?: throw IcSpaceJson.IcSpaceException("请先完成滑块验证")
                val organizer = requestIdentity.organizer!!
                val expected = IcSpaceJson.RoomBookingReceipt(
                    seat.devId, seat.name, date, requestBegin, requestEnd, "", setOf(organizer),
                )
                val msg = summaries.submitBooking(CampusDisplayStore.SEAT, organizer, expected) {
                    repository.bookSeat(
                        view = view, seat = seat, date = date, beginTime = requestBegin, endTime = requestEnd,
                        captchaVerification = checked, accNo = organizer,
                    )
                }
                presets.save(CampusDisplayStore.SEAT, areaId, requestBegin, requestEnd)
                val begin = campusEventTime(date, requestBegin)
                val end = campusEventTime(date, requestEnd)
                if (begin != null && end != null && end > begin) {
                    summaries.rememberAccountBooking(CampusDisplayStore.SEAT, organizer, BookingDisplay(seat.name.take(100), begin, end, true))
                }
                onBooked(msg)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (unconfirmed: IcSpaceJson.BookingUnconfirmedException) {
                pendingReceipt = true
                verifying = false
                resultText = "学校未返回明确的预约结果。请先在图书馆系统查看我的预约，核对前请勿重复提交。"
                captcha.reset()
                val organizer = requestIdentity.organizer ?: return@launch
                onUnconfirmed(
                    IcSpaceJson.RoomBookingReceipt(seat.devId, seat.name, date, requestBegin, requestEnd, "", setOf(organizer)),
                )
            } catch (failure: Exception) {
                resultText = failure.message ?: "预约未完成，请重新核对后再试"
                captcha.reset("本次验证已失效，请获取新图后重新拖动")
            } finally {
                submitting = false
            }
        }
    }

    if (!verifying) BookingFormSheet(
        onDismissRequest = { if (!submitting && !captcha.busy) onDismiss() },
        title = { Text("预约座位 ${seat.name}") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).imePadding(),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text("选择时段", style = MaterialTheme.typography.titleSmall)
                Text(
                    "开放 " + seat.openingWindows.joinToString("、") { "${it.start}–${it.end}" } +
                        (if (seat.maxResvMinutes > 0) " · 最长 ${formatSeatDuration(seat.maxResvMinutes)}" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                presets.read(CampusDisplayStore.SEAT)?.applyTo(times)?.let { (start, end) ->
                    TextButton(enabled = editing, onClick = { beginTime = start; endTime = end }) { Text("套用上次时长") }
                }
                BookingTimePicker(times, beginTime, endTime, editing, onStart = {
                    beginTime = it
                    endTime = times.ends(it).firstOrNull().orEmpty()
                }, onEnd = { endTime = it })
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(if (pendingReceipt) "提交结果待确认" else "核对本次预约", style = MaterialTheme.typography.titleSmall)
                        Text(seat.name, style = MaterialTheme.typography.bodyMedium)
                        Text(bookingSelectionLabel(date, beginTime, endTime), style = MaterialTheme.typography.bodySmall.tabularNumbers)
                        Text("本人 · 1 个座位", style = MaterialTheme.typography.bodySmall)
                    }
                }
                resultText?.let {
                    Text(it, color = if (pendingReceipt) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = editing && identity.organizer != null && endTime in times.ends(beginTime),
                onClick = { resultText = null; verifying = true },
            ) {
                Text(if (pendingReceipt) "请先核对预约记录" else "提交预约")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting && !captcha.busy) {
                Text(if (pendingReceipt) "关闭并核对预约" else "返回")
            }
        },
    ) else BookingCaptchaDialog(captcha, submitting, resultText, onBack = {
        captcha.reset()
        verifying = false
        resultText = null
    }, onVerified = ::submit)

}

private fun formatSeatDuration(minutes: Int): String = when {
    minutes < 60 -> "$minutes 分钟"
    minutes % 60 == 0 -> "${minutes / 60} 小时"
    else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
}
