package com.example.npucourse.ui.screens.campus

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
import android.graphics.Bitmap
import android.content.ActivityNotFoundException
import android.content.Intent
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.domain.auth.CampusRoute
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.data.auth.NwpuWebViewClient
import com.example.npucourse.ui.screens.importer.NwpuNativeLoginPanel
import com.example.npucourse.data.repository.OfficialIcSpaceRepository
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.campus.IcSpaceJson
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import com.example.npucourse.data.preferences.RecentBookingCompanions
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 图书馆研修间预约：通过图书馆空间管理系统（ic.nwpu.edu.cn）官方接口，
 * 在应用内完成「房间浏览 / 我的预约 / 滑块验证 / 预约 / 取消」。
 *
 * 反爬签名与登录态都在内嵌 WebView 里完成（可折叠），提交预约时的
 * 滑块验证码用原生界面呈现：拖动拼图对准缺口后提交，与官方一致。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IcSpaceBookingScreen(onBack: () -> Unit) {
    val repository = remember { OfficialIcSpaceRepository() }
    val session = remember { IcBookingSession(repository) }
    val sessionGeneration by NwpuSession.events.collectAsState()
    val accountRevision by NwpuSession.accountChanges.collectAsState()
    val displayContext = androidx.compose.ui.platform.LocalContext.current
    val displayStore = remember(displayContext) { CampusDisplayStore(displayContext) }
    val bookingDisplayKey = CampusDisplayStore.ROOM
    val displayRevision by NwpuSession.accountChanges.collectAsState()
    var bookingDisplay by remember(displayRevision) { mutableStateOf<CampusSnapshot<List<BookingDisplay>>?>(null) }
    var bookingDisplayOwner by remember(displayRevision) { mutableStateOf<Long?>(null) }
    var directoryDisplay by remember(displayRevision) { mutableStateOf(displayStore.read<List<String>>(bookingDisplayKey + "-directory")) }
    var categories by remember { mutableStateOf<List<IcSpaceJson.Category>>(emptyList()) }
    var selectedKind by remember { mutableStateOf<Long?>(null) }
    var selectedDate by remember { mutableStateOf(LocalDate.now(IcSpaceJson.SCHOOL_ZONE)) }
    var rooms by remember { mutableStateOf<List<IcSpaceJson.Room>?>(null) }
    var reservations by remember(accountRevision) { mutableStateOf<List<IcSpaceJson.Reservation>>(emptyList()) }
    var reservationsOwner by remember(accountRevision) { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    var message by remember(accountRevision) { mutableStateOf<String?>(null) }
    // 提示语气：成功用主色、失败用错误色。之前统一红色，导致"预约成功"看起来像报错。
    var noticeKind by remember(accountRevision) { mutableStateOf(NoticeKind.ERROR) }
    // 我的预约是否成功加载过（false 时不能显示"暂无预约"，那是假话）
    var reservationsOk by remember(accountRevision) { mutableStateOf(false) }
    var reservationsError by remember(accountRevision) { mutableStateOf<String?>(null) }
    var roomsError by remember { mutableStateOf<String?>(null) }
    // 预约记录最近一次成功刷新的时间（失败保留旧数据时用户必须能看出来）
    var updatedAt by remember(accountRevision) { mutableStateOf(java.time.LocalDateTime.now()) }
    var bookingRoom by remember(accountRevision) { mutableStateOf<IcSpaceJson.Room?>(null) }
    var pendingBooking by remember(accountRevision) { mutableStateOf<IcSpaceJson.RoomBookingReceipt?>(null) }
    var cancelTarget by remember(accountRevision) { mutableStateOf<IcSpaceJson.Reservation?>(null) }
    var endEarlyTarget by remember(accountRevision) { mutableStateOf<IcSpaceJson.Reservation?>(null) }
    // 信用分明细弹窗
    var creditDetailOpen by remember(accountRevision) { mutableStateOf(false) }
    var creditRecords by remember(accountRevision) { mutableStateOf<List<IcSpaceJson.CreditRecord>?>(null) }
    var creditDetailError by remember(accountRevision) { mutableStateOf<String?>(null) }
    var accNo by remember(accountRevision) { mutableStateOf<Long?>(null) }
    var summaryRead by remember { mutableStateOf<Job?>(null) }
    var idleSummary by remember { mutableStateOf<List<IcSpaceJson.IdleSummary>>(emptyList()) }
    var credit by remember(accountRevision) { mutableStateOf<IcSpaceJson.CreditSummary?>(null) }
    val scope = rememberCoroutineScope()
    // 预约日期固定按学校所在时区算：手机时区/时间被改过时，"明天"会错一天
    val today = remember { LocalDate.now(IcSpaceJson.SCHOOL_ZONE) }
    val appContext = androidx.compose.ui.platform.LocalContext.current
    val webCapability = remember { NwpuWebViewPool.probe(appContext) }

    fun openOfficialBooking() {
        try {
            appContext.startActivity(Intent(Intent.ACTION_VIEW, OfficialIcSpaceRepository.ENTRY_URL.toUri()))
        } catch (_: ActivityNotFoundException) {
            message = "请在西工大 App 打开图书馆研修间预约"
            noticeKind = NoticeKind.ERROR
        }
    }

    // 网页组件不可用/内核过老时，所有在线服务都会静默失败 —— 提前拦住并说清楚
    if (webCapability !is NwpuWebViewPool.WebCapability.Ready) {
        WebCapabilityBlocker(capability = webCapability, onBack = onBack)
        return
    }

    fun loadAll() {
        val view = session.browser ?: return
        if (!session.pageReady || busy) return
        summaryRead?.cancel()
        busy = true
        reservationsOk = false
        reservationsError = null
        roomsError = null
        val startAcctRev = NwpuSession.accountChanges.value
        session.launchRead(scope) {
            try {
                val currentAccNo = session.readAccount(view) ?: return@launchRead
                session.accountConfirmed()
                if (NwpuSession.accountChanges.value != startAcctRev) return@launchRead
                val switched = (accNo != null && accNo != currentAccNo) ||
                    (reservationsOwner != null && reservationsOwner != currentAccNo)
                accNo = currentAccNo
                if (switched) {
                    reservations = emptyList()
                    reservationsOwner = null
                    reservationsOk = false
                    reservationsError = null
                    pendingBooking = null
                    cancelTarget = null
                    endEarlyTarget = null
                    bookingRoom = null
                    bookingDisplay = null
                    bookingDisplayOwner = null
                    credit = null
                    creditDetailOpen = false
                    creditRecords = null
                }
                displayStore.setActiveIcAccount(currentAccNo)
                if (bookingDisplayOwner != currentAccNo) {
                    bookingDisplay = displayStore.readAccountBookings(bookingDisplayKey, currentAccNo)
                    bookingDisplayOwner = currentAccNo
                }
                if (pendingBooking == null) {
                    displayStore.readPendingRoom(currentAccNo)?.let { saved ->
                        val savedDate = runCatching { LocalDate.parse(saved.date) }.getOrNull()
                        if (savedDate != null) {
                            pendingBooking = IcSpaceJson.RoomBookingReceipt(
                                saved.devId,
                                saved.roomName,
                                savedDate,
                                saved.begin,
                                saved.end,
                                saved.theme,
                                saved.memberAccounts.ifEmpty { setOf(saved.accNo) },
                            )
                            noticeKind = NoticeKind.PENDING
                            message = "检测到上次未确认的研修间预约（${saved.roomName} ${saved.begin}–${saved.end}），正在核对官方预约记录。"
                        } else {
                            displayStore.clearPendingRoom(currentAccNo)
                        }
                    }
                }
                val expected = pendingBooking
                try {
                    val fetched = repository.myReservations(view, minOf(today, expected?.date ?: today), maxOf(today.plusDays(7), expected?.date ?: today))
                        .filter { it.kind != IcSpaceJson.ReservationKind.Seat }
                    if (NwpuSession.accountChanges.value != startAcctRev || accNo != currentAccNo) return@launchRead
                    reservations = fetched
                    reservationsOwner = currentAccNo
                    val summaryRows = fetched.mapNotNull { it.toBookingDisplay() }.take(30)
                    bookingDisplay = displayStore.saveAccountBookings(bookingDisplayKey, currentAccNo, summaryRows)
                    bookingDisplayOwner = currentAccNo
                    reservationsOk = true
                    updatedAt = java.time.LocalDateTime.now(IcSpaceJson.SCHOOL_ZONE)
                    if (expected != null && expected == pendingBooking) {
                        val confirmed = expected.matchingReservation(fetched)
                        if (confirmed != null) {
                            pendingBooking = null
                            displayStore.clearPendingRoom(currentAccNo)
                            noticeKind = NoticeKind.SUCCESS
                            message = "${expected.roomName} ${expected.begin}–${expected.end} 已在官方预约记录中确认"
                        } else {
                            message = "官方记录暂未找到这笔预约，请先核对记录"
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (failure is OfficialIcSpaceRepository.VerificationRequired) throw failure
                    if (reservationsOwner != currentAccNo) {
                        reservations = emptyList()
                        reservationsOwner = null
                        reservationsOk = false
                    }
                    reservationsError = failure.message ?: "预约记录查询失败"
                    if (expected != null && expected == pendingBooking) {
                        message = "官方记录读取失败，请刷新或打开官方预约页核对"
                    }
                }
                val cats = repository.categories(view)
                categories = cats
                directoryDisplay = displayStore.save(bookingDisplayKey + "-directory", cats.map { it.kindName.take(100) }.take(30))
                val preferred = selectedKind ?: BookingPresetStore(appContext).read(CampusDisplayStore.ROOM)?.areaId
                val kind = preferred?.takeIf { id -> cats.any { it.kindId == id } } ?: cats.firstOrNull()?.kindId
                selectedKind = kind
                rooms = null
                rooms = if (kind == null) emptyList() else repository.rooms(view, kind, selectedDate)
                if (noticeKind == NoticeKind.ERROR) message = null
                summaryRead = session.launchRead(scope) {
                    try {
                        idleSummary = repository.idleSummary(view)
                        credit = repository.creditSummary(view)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Optional summaries do not replace the room list or reservations.
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (failure is OfficialIcSpaceRepository.VerificationRequired && session.browser === view) {
                    session.challengeRequired(view.url.orEmpty())
                }
                roomsError = failure.message ?: "研修间数据加载失败"
                if (!reservationsOk && reservationsError == null) {
                    reservationsError = "暂时无法查询预约记录"
                }
            } finally {
                busy = false
            }
        }
    }

    fun loadCreditRecords() {
        val view = session.browser ?: return
        creditRecords = null
        creditDetailError = null
        session.launchRead(scope) {
            try {
                creditRecords = repository.creditRecords(view)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                creditDetailError = failure.message ?: "信用分记录加载失败"
            }
        }
    }

    fun loadRooms() {
        val kind = selectedKind ?: return
        val view = session.browser ?: return
        if (busy) return
        summaryRead?.cancel()
        busy = true
        rooms = null
        roomsError = null
        session.launchRead(scope) {
            try {
                rooms = repository.rooms(view, kind, selectedDate)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (failure is OfficialIcSpaceRepository.VerificationRequired && session.browser === view) {
                    session.challengeRequired(view.url.orEmpty())
                }
                roomsError = failure.message ?: "房间查询失败"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(session.readyUrl, accountRevision) {
        if (session.pageReady) {
            snapshotFlow { busy }.first { !it }
            loadAll()
        }
    }

    fun refresh() {
        if (busy) return
        if (noticeKind == NoticeKind.ERROR) message = null
        session.retry { loadAll() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("研修间预约") },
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
            if (!reservationsOk) {
                CachedBookingDisplay(
                    if (bookingDisplayOwner != null && bookingDisplayOwner == accNo) bookingDisplay else null,
                    directoryDisplay,
                )
            }
            IcBookingWebViewPane(
                serviceKey = SERVICE_KEY_IC, session = session,
                allowSessionRefresh = !busy && bookingRoom == null && cancelTarget == null && endEarlyTarget == null,
                reading = busy,
                readError = roomsError ?: reservationsError,
                canSwitchRoute = bookingRoom == null && cancelTarget == null && endEarlyTarget == null && !cancelling,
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
                if (noticeKind == NoticeKind.PENDING && !busy && session.error == null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = ::openOfficialBooking, modifier = Modifier.heightIn(min = 48.dp)) { Text("官方预约页") }
                        if (reservationsOk) {
                            TextButton(onClick = {
                                accNo?.let { displayStore.clearPendingRoom(it) }
                                pendingBooking = null
                                message = null
                                noticeKind = NoticeKind.ERROR
                            }) { Text("已核对") }
                        }
                    }
                }
            }
            if (busy || session.pageLoading) {
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (!session.verificationVisible && session.needsLogin) {
                IcBookingLoginCard(session)
            } else if (session.pageReady) {
                IcBookingBody(
                    categories = categories,
                    selectedKind = selectedKind,
                    onSelectKind = {
                        selectedKind = it
                        loadRooms()
                    },
                    selectedDate = selectedDate,
                    onSelectDate = { offset ->
                        selectedDate = today.plusDays(offset.toLong()).coerceAtLeast(today)
                        loadRooms()
                    },
                    rooms = rooms,
                    reservations = if (reservationsOwner != null && reservationsOwner == accNo) reservations else emptyList(),
                    idleSummary = idleSummary,
                    credit = credit,
                    onBook = { summaryRead?.cancel(); bookingRoom = it },
                    onCancel = { summaryRead?.cancel(); cancelTarget = it },
                    onExpand = { res ->
                        if (busy || !session.pageReady) return@IcBookingBody
                        val view = session.browser ?: return@IcBookingBody
                        val requestOwner = accNo ?: return@IcBookingBody
                        val startAcctRev = NwpuSession.accountChanges.value
                        summaryRead?.cancel()
                        busy = true
                        session.launchRead(scope) {
                            try {
                                repository.expandReservation(view, res.resvId).onSuccess { msg ->
                                    noticeKind = NoticeKind.SUCCESS
                                    message = msg
                                    try {
                                        val fetched = repository.myReservations(view, today, today.plusDays(7))
                                            .filter { it.kind != IcSpaceJson.ReservationKind.Seat }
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
                                    message = "续时失败：${failure.message ?: "请打开官方页面操作"}"
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                noticeKind = NoticeKind.ERROR
                                message = "续时未完成：${failure.message ?: "请刷新重试"}"
                            } finally {
                                busy = false
                            }
                        }
                    },
                    onEndEarly = { res ->
                        if (!busy && session.pageReady) endEarlyTarget = res
                    },
                    onOpenOfficial = ::openOfficialBooking,
                    onReload = { loadAll() },
                    onOpenCreditDetail = { creditDetailOpen = true; loadCreditRecords() },
                    today = today,
                    loading = busy,
                    roomsError = roomsError,
                    reservationsOk = reservationsOk && reservationsOwner == accNo,
                    reservationsError = reservationsError,
                    updatedAt = updatedAt,
                    canWrite = accNo != null && reservationsOwner == accNo && noticeKind != NoticeKind.PENDING,
                )
            }
        }
    }

    bookingRoom?.let { room ->
        BookingDialog(
            room = room,
            date = selectedDate,
            repository = repository,
            identity = IcBookingIdentity(session.browser, session.readyUrl, accNo, sessionGeneration, accountRevision),
            onDismiss = { bookingRoom = null },
            onOpenOfficial = ::openOfficialBooking,
            onReconnect = { bookingRoom = null; refresh() },
            onSubmitted = { expected, accepted ->
                bookingRoom = null
                pendingBooking = if (accepted) null else expected
                message = if (accepted) "学校已受理，正在刷新官方预约记录" else "提交结果不明确，正在核对官方预约记录"
                noticeKind = if (accepted) NoticeKind.SUCCESS else NoticeKind.PENDING
                reservationsOk = false
                loadAll()
            },
        )
    }

    cancelTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { cancelTarget = null },
            // 三个位置都不要写"取消预约"：用户会把主按钮理解成"取消这个弹窗"，
            // 一点就真的取消了预约（不可撤销）。主按钮必须是"确认取消"，退出按钮是"保留预约"。
            title = { Text("确定要取消这个预约吗？") },
            text = { Text("${target.roomName} 的预约将被取消，且无法恢复。") },
            confirmButton = {
                Button(
                    enabled = !busy && reservationsOk,
                    onClick = {
                        val view = session.browser
                        cancelTarget = null
                        if (view != null) {
                            scope.launch {
                                busy = true
                                cancelling = true
                                try {
                                    message = repository.cancel(view, target)
                                    noticeKind = NoticeKind.SUCCESS
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: IcSpaceJson.BookingUnconfirmedException) {
                                    message = "学校未返回明确的取消结果，请先查看预约记录确认"
                                    noticeKind = NoticeKind.PENDING
                                } catch (failure: Exception) {
                                    message = failure.message ?: "取消失败"
                                    noticeKind = NoticeKind.ERROR
                                } finally {
                                    busy = false
                                    cancelling = false
                                }
                                loadAll()
                            }
                        }
                    }
                ) { Text("确认取消") }
            },
            dismissButton = { TextButton(onClick = { cancelTarget = null }) { Text("保留预约") } },
        )
    }

    endEarlyTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { endEarlyTarget = null },
            title = { Text("确定要提前结束使用吗？") },
            text = { Text("${target.roomName}（${formatRange(target.beginTimeMillis, target.endTimeMillis)}）将立即提前结束，无法撤销。") },
            confirmButton = {
                Button(
                    enabled = !busy && reservationsOk && session.pageReady,
                    onClick = {
                        val view = session.browser
                        val requestOwner = accNo
                        val startAcctRev = NwpuSession.accountChanges.value
                        endEarlyTarget = null
                        if (view != null && requestOwner != null) {
                            summaryRead?.cancel()
                            busy = true
                            session.launchRead(scope) {
                                try {
                                    repository.endEarly(view, target.resvId, target.uuid).onSuccess { msg ->
                                        noticeKind = NoticeKind.SUCCESS
                                        message = msg
                                        try {
                                            val fetched = repository.myReservations(view, today, today.plusDays(7))
                                                .filter { it.kind != IcSpaceJson.ReservationKind.Seat }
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
            dismissButton = { TextButton(onClick = { endEarlyTarget = null }) { Text("继续使用") } },
        )
    }

    // 信用分明细：只有分数没有明细，用户无法知道自己为什么被扣分、怎么恢复
    if (creditDetailOpen) {
        AlertDialog(
            onDismissRequest = { creditDetailOpen = false },
            title = { Text("信用分明细") },
            text = {
                Column {
                    Text(
                        "满分 500。预约未签到（违约）、超时未签离等会扣分；扣分过多会被限制预约。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = Spacing.sm),
                    )
                    when {
                        creditDetailError != null -> {
                            Text(creditDetailError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        creditRecords == null -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text("  正在读取记录…", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        creditRecords!!.isEmpty() -> {
                            Text("暂无扣分记录，保持得好 👍", style = MaterialTheme.typography.bodySmall)
                        }
                        else -> {
                            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                                items(creditRecords!!) { rec ->
                                    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
                                        Text(
                                            "${rec.kind}　-${rec.change} 分",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                        Text(
                                            listOf(formatCreditTime(rec.atMillis), rec.location, rec.memo)
                                                .filter { it.isNotBlank() }.joinToString(" · "),
                                            style = MaterialTheme.typography.labelSmall.tabularNumbers,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Row {
                    if (creditDetailError != null) {
                        TextButton(onClick = { loadCreditRecords() }) { Text("重试") }
                    }
                    TextButton(onClick = { creditDetailOpen = false }) { Text("知道了") }
                }
            },
        )
    }
}

internal fun icReservationListKey(res: IcSpaceJson.Reservation, index: Int): String = when {
    res.resvId > 0L -> "id-${res.resvId}"
    res.uuid.isNotBlank() -> "uuid-${res.uuid}"
    else -> "row-$index-${res.beginTimeMillis}-${res.endTimeMillis}"
}

@Composable
private fun IcBookingBody(
    categories: List<IcSpaceJson.Category>,
    selectedKind: Long?,
    onSelectKind: (Long) -> Unit,
    selectedDate: LocalDate,
    onSelectDate: (Int) -> Unit,
    rooms: List<IcSpaceJson.Room>?,
    reservations: List<IcSpaceJson.Reservation>,
    idleSummary: List<IcSpaceJson.IdleSummary>,
    credit: IcSpaceJson.CreditSummary?,
    onBook: (IcSpaceJson.Room) -> Unit,
    onCancel: (IcSpaceJson.Reservation) -> Unit,
    onExpand: (IcSpaceJson.Reservation) -> Unit = {},
    onEndEarly: (IcSpaceJson.Reservation) -> Unit = {},
    onOpenOfficial: () -> Unit = {},
    onReload: () -> Unit,
    onOpenCreditDetail: () -> Unit,
    today: LocalDate,
    loading: Boolean,
    roomsError: String?,
    reservationsOk: Boolean,
    reservationsError: String?,
    updatedAt: java.time.LocalDateTime,
    canWrite: Boolean,
) {
    val calendarContext = LocalContext.current
    var onlyAvailable by remember { mutableStateOf(false) }
    val timesByRoom = remember(rooms, selectedDate, loading) {
        rooms.orEmpty().associate { it.devId to it.schedule.choices(selectedDate) }
    }
    val visibleRooms = remember(rooms, timesByRoom, onlyAvailable) {
        rooms.orEmpty().filter { !onlyAvailable || (it.rulesKnown && timesByRoom[it.devId]?.reason == null) }
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = Spacing.lg)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("我的预约（本周）", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (reservationsOk) {
                    // 用户需要知道数据是"刚才刷的"还是"上次的"（尤其失败保留旧数据之后）
                    Text(
                        "更新于 " + updatedAt.format(DateTimeFormatter.ofPattern("HH:mm")),
                        style = MaterialTheme.typography.labelSmall.tabularNumbers,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (reservationsError != null || reservations.isEmpty()) {
            item {
                Text(
                    when {
                        reservationsError != null -> "预约记录查询失败。$reservationsError" +
                            if (reservations.isNotEmpty()) "（下方为上次查询结果）" else ""
                        reservationsOk -> "暂无预约"
                        else -> "正在读取预约记录…"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (reservationsError == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
            }
        }
        if (reservations.isNotEmpty()) {
            itemsIndexed(reservations, key = { idx, res -> icReservationListKey(res, idx) }) { _, res ->
                Card(Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
                    Column(Modifier.padding(Spacing.sm)) {
                        Text(res.roomName, style = MaterialTheme.typography.titleSmall)
                        Text(
                            buildString {
                                append(formatRange(res.beginTimeMillis, res.endTimeMillis))
                                append(" · ${res.theme}")
                                if (res.memberCount > 0) append(" · ${res.memberCount} 人")
                            },
                            style = MaterialTheme.typography.bodySmall.tabularNumbers,
                        )
                        Text(
                            // 不要暴露内部状态位（"状态码 16"没人看得懂，而 16 正是"违约"）
                            statusLabel(res),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (res.breached) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                        if (res.cancellable) {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                if (res.upcoming || res.ongoing) {
                                    TextButton(onClick = onOpenOfficial) { Text("去签到") }
                                }
                                TextButton(onClick = { addCampusCalendarEvent(calendarContext, "图书馆研修间预约", res.roomName,
                                    res.beginTimeMillis, res.endTimeMillis) }) { Text("添加到日历") }
                                if (res.ongoing && res.resvId > 0L) {
                                    TextButton(
                                        onClick = { onExpand(res) },
                                        enabled = !loading && reservationsOk && canWrite,
                                    ) { Text("续时") }
                                    TextButton(
                                        onClick = { onEndEarly(res) },
                                        enabled = !loading && reservationsOk && canWrite,
                                    ) { Text("提前结束") }
                                }
                                TextButton(onClick = { onCancel(res) }, enabled = !loading && reservationsOk && canWrite) { Text("取消预约") }
                            }
                        } else if (res.upcoming || res.ongoing) {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                TextButton(onClick = onOpenOfficial) { Text("去签到") }
                                TextButton(onClick = { addCampusCalendarEvent(calendarContext, "图书馆研修间预约", res.roomName,
                                    res.beginTimeMillis, res.endTimeMillis) }) { Text("添加到日历") }
                                if (res.ongoing && res.resvId > 0L) {
                                    TextButton(
                                        onClick = { onExpand(res) },
                                        enabled = !loading && reservationsOk && canWrite,
                                    ) { Text("续时") }
                                    TextButton(
                                        onClick = { onEndEarly(res) },
                                        enabled = !loading && reservationsOk && canWrite,
                                    ) { Text("提前结束") }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (idleSummary.isNotEmpty() || credit != null) {
            item {
                Card(Modifier.fillMaxWidth().padding(vertical = Spacing.sm)) {
                    Column(Modifier.padding(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        if (idleSummary.isNotEmpty()) {
                            Text("现在哪里有空闲", style = MaterialTheme.typography.titleSmall)
                            Text(
                                // "6/7" 没人看得懂哪个是空闲：显式写"空闲 x / 共 y 间"
                                idleSummary.joinToString("　") { s ->
                                    "${shortKindName(s.kindName)} 空闲 ${s.idle}/共 ${s.total} 间"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (idleSummary.any { it.idle > 0 }) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (credit != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "信用分 ${credit.total} / 500" +
                                        if (credit.total < 200) "（偏低：违约、爽约会扣分，可能被限制预约）" else "",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (credit.total < 200) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                // 光有一个数字用户无法自查：给一个明细入口
                                TextButton(onClick = onOpenCreditDetail) { Text("明细") }
                            }
                        }
                    }
                }
            }
        }
        item {
            Text("选择区域", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Spacing.md))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                categories.forEach { cat ->
                    FilterChip(
                        selected = cat.kindId == selectedKind,
                        enabled = !loading,
                        onClick = { if (cat.kindId != selectedKind) onSelectKind(cat.kindId) },
                        label = { Text(shortKindName(cat.kindName)) },
                    )
                }
            }
            BookingDateChips(today, selectedDate, !loading) { day ->
                onSelectDate(java.time.temporal.ChronoUnit.DAYS.between(today, day).toInt())
            }
        }
        item { FilterChip(onlyAvailable, { onlyAvailable = !onlyAvailable }, label = { Text("只看所选日期可约房间") }) }
        when {
            roomsError != null -> item {
                Text(
                    "房间查询失败。$roomsError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = Spacing.md),
                )
                TextButton(onClick = onReload, enabled = !loading) { Text("重试房间查询") }
            }
            rooms == null -> item {
                Box(Modifier.fillMaxWidth().padding(Spacing.xl), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Text(
                            "正在读取房间…（首次使用需要先完成学校登录）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = Spacing.sm),
                        )
                    }
                }
            }
            visibleRooms.isEmpty() -> item {
                Text(
                    "该分类下没有可用房间，或所选日期超出可预约范围",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = Spacing.lg),
                )
            }
            else -> items(visibleRooms, key = { it.devId }) { room ->
                Card(Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
                    Column(Modifier.padding(Spacing.sm)) {
                        Text(room.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            listOf(
                                room.labName,
                                "开放 " + room.openingWindows.joinToString("、") { "${it.start}–${it.end}" },
                                if (room.rulesKnown) "${room.minUsers}–${room.maxUsers} 人" else "人数规则待确认",
                                "单次最长 ${formatDuration(room.maxResvMinutes)}",
                            ).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val times = timesByRoom.getValue(room.devId)
                        BookingAvailability(times)
                        if (!room.rulesKnown) {
                            Text("学校未提供人数规则", style = MaterialTheme.typography.labelSmall)
                        }
                        Button(
                            onClick = { onBook(room) },
                            enabled = !loading && reservationsOk && canWrite && room.rulesKnown && times.reason == null,
                            modifier = Modifier.padding(top = Spacing.xs),
                        ) {
                            Text("选择时段")
                        }
                    }
                }
            }
        }
        item {
            TextButton(onClick = onReload, enabled = !loading, modifier = Modifier.padding(vertical = Spacing.sm)) { Text("重新加载") }
        }
    }
}

/** 已解析身份与验证码均绑定本次页面、账号及校园会话。 */
internal data class IcBookingIdentity(
    val browser: WebView?,
    val readyUrl: String?,
    val organizer: Long?,
    val generation: Long,
    val accountRevision: Long,
) {
    suspend fun requireAccount(repository: OfficialIcSpaceRepository): WebView {
        val view = browser
        if (view == null || readyUrl == null || organizer == null ||
            NwpuSession.events.value != generation || NwpuSession.accountChanges.value != accountRevision ||
            !repository.isReady(view.url)
        ) {
            throw IcSpaceJson.IcSpaceException("登录状态已变化，请关闭预约窗口，重新连接后核对成员")
        }
        if (repository.accNo(view) != organizer || NwpuSession.events.value != generation ||
            NwpuSession.accountChanges.value != accountRevision
        ) throw IcSpaceJson.IcSpaceException("登录账号已变化，请重新连接后核对成员")
        return view
    }
}

/** 一张图只由用户拖动并校验一次；校验与预约提交是两个独立动作。 */
internal class IcManualCaptchaState(
    private val repository: OfficialIcSpaceRepository,
    private val identity: IcBookingIdentity,
    private val currentIdentity: () -> IcBookingIdentity,
) {
    var background by mutableStateOf<Bitmap?>(null)
        private set
    var piece by mutableStateOf<Bitmap?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    var userAdjusted by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var feedback by mutableStateOf<String?>(null)
        private set
    var verification by mutableStateOf<String?>(null)
        private set
    private var captcha: OfficialIcSpaceRepository.Captcha? = null

    private suspend fun account(): WebView {
        if (identity != currentIdentity()) throw IcSpaceJson.IcSpaceException("登录状态已变化，请重新核对预约")
        val view = identity.requireAccount(repository)
        if (identity != currentIdentity()) throw IcSpaceJson.IcSpaceException("登录状态已变化，请重新核对预约")
        return view
    }

    fun reset(message: String? = null) {
        captcha = null
        background = null
        piece = null
        verification = null
        offset = 0f
        userAdjusted = false
        feedback = message
    }

    fun move(value: Float) {
        if (!busy && captcha != null && verification == null) {
            offset = value.coerceIn(0f, SLIDER_TRAVEL)
            userAdjusted = true
        }
    }

    suspend fun load(): Exception? {
        if (busy) return null
        busy = true
        reset()
        return try {
            val view = account()
            val next = repository.captcha(view)
            account()
            val nextBackground = next.decodeBackground()
            val nextPiece = next.decodePiece()
            captcha = next
            background = nextBackground
            piece = nextPiece
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            reset(failure.message ?: "验证码获取失败，请重试")
            failure
        } finally {
            busy = false
        }
    }

    suspend fun verify(): Exception? {
        val sheet = captcha ?: return null
        if (busy || !userAdjusted || verification != null) return null
        busy = true
        feedback = null
        return try {
            val view = account()
            val checked = repository.verifyCaptcha(view, sheet, offset)
            account()
            verification = checked
            feedback = "滑块验证通过，正在提交预约…"
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            reset((failure.message ?: "滑块验证未通过") + "。请获取新图后重新拖动。")
            failure
        } finally {
            busy = false
        }
    }

    /** 校验凭据只交给一次提交；结果未知时不能再次提交。 */
    fun consumeVerification(): String? {
        val checked = verification ?: return null
        reset()
        return checked
    }
}

@Composable
internal fun ManualBookingCaptcha(
    state: IcManualCaptchaState,
    enabled: Boolean,
    onVerified: () -> Unit,
    onBoundaryFailure: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val submit by rememberUpdatedState(onVerified)
    val currentFailureHandler by rememberUpdatedState(onBoundaryFailure)
    LaunchedEffect(state) {
        if (state.load() != null) currentFailureHandler()
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text("人工滑块验证", style = MaterialTheme.typography.titleSmall)
        Text(
            "拖动滑块把拼图对准缺口。松手即验证，通过后自动提交。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val background = state.background
        val piece = state.piece
        if (background != null && piece != null) {
            SliderCaptcha(
                background = background,
                piece = piece,
                offsetX = state.offset,
                onOffsetChange = state::move,
                onDragFinished = {
                    scope.launch {
                        val failure = state.verify()
                        if (state.verification != null) submit()
                        else if (failure != null && failure !is IcSpaceJson.CaptchaRejectedException) currentFailureHandler()
                    }
                },
                enabled = enabled && !state.busy && state.verification == null,
            )
        }
        if (state.busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("  正在等待学校返回验证结果…", style = MaterialTheme.typography.bodySmall)
            }
        }
        state.feedback?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.verification != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            TextButton(enabled = enabled && !state.busy, onClick = {
                scope.launch { if (state.load() != null) currentFailureHandler() }
            }) { Text(if (background == null) "获取验证码" else "换一张") }
        }
    }
}

internal fun bookingSelectionLabel(date: LocalDate, begin: String, end: String): String {
    if (IcSpaceJson.durationMinutes(begin, end) == null) return "请选择预约开始和结束时间"
    return "${date.monthValue}月${date.dayOfMonth}日 · $begin–$end · ${formatDuration(IcSpaceJson.durationMinutes(begin, end)!!)}"
}

/** 先确认时段和成员，人工验证通过后提交一次。 */
@Composable
private fun BookingDialog(
    room: IcSpaceJson.Room,
    date: LocalDate,
    repository: OfficialIcSpaceRepository,
    identity: IcBookingIdentity,
    onDismiss: () -> Unit,
    onOpenOfficial: () -> Unit,
    onReconnect: () -> Unit,
    onSubmitted: (IcSpaceJson.RoomBookingReceipt, Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val currentIdentity by rememberUpdatedState(identity)
    val captcha = remember(identity) { IcManualCaptchaState(repository, identity) { currentIdentity } }
    val presetContext = androidx.compose.ui.platform.LocalContext.current
    val presets = remember(presetContext) { BookingPresetStore(presetContext) }
    val summaries = remember(presetContext) { CampusDisplayStore(presetContext) }
    val times = remember(room, date) { room.schedule.choices(date) }
    var beginTime by remember(times) { mutableStateOf(times.starts.firstOrNull().orEmpty()) }
    var endTime by remember(times) { mutableStateOf(times.ends(beginTime).firstOrNull().orEmpty()) }
    var theme by remember { mutableStateOf("小组学习") }
    var memo by remember { mutableStateOf("") }
    var companionInput by remember(identity) { mutableStateOf("") }
    var companionError by remember(identity) { mutableStateOf<String?>(null) }
    var candidates by remember(identity) { mutableStateOf<List<IcSpaceJson.MemberIdentity>>(emptyList()) }
    var members by remember(identity) { mutableStateOf<List<IcSpaceJson.MemberIdentity>>(emptyList()) }
    val currentMembers by rememberUpdatedState(members)
    var lookingUp by remember(identity) { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf<String?>(null) }
    val participantCount = members.size + 1
    val countError = IcSpaceJson.roomMemberCountError(room, participantCount)
    var verifying by remember(identity) { mutableStateOf(false) }
    val context = LocalContext.current
    val recentStore = remember(context) { RecentBookingCompanions(context) }
    var recent by remember(identity.organizer) { mutableStateOf(recentStore.read(identity.organizer)) }
    val editing = !submitting && !captcha.busy
    val canSubmitMembers = countError == null && companionInput.isBlank()

    fun searchMember() {
        if (lookingUp || companionInput.isBlank() || identity.organizer == null) return
        val requestIdentity = identity
        val query = companionInput
        lookingUp = true
        companionError = null
        candidates = emptyList()
        scope.launch {
            try {
                val view = requestIdentity.requireAccount(repository)
                val results = repository.searchRoomCompanions(view, query)
                if (currentIdentity != requestIdentity) return@launch
                requestIdentity.requireAccount(repository)
                if (companionInput != query) return@launch
                results.singleOrNull()?.let { recent = recentStore.remember(requestIdentity.organizer, it) }
                candidates = results
                if (results.isEmpty()) companionError = "未找到该学号或姓名。请核对完整输入后重试。"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (currentIdentity == requestIdentity && companionInput == query) companionError = failure.message ?: "查询失败，请重试"
            } finally {
                if (currentIdentity == requestIdentity) lookingUp = false
            }
        }
    }

    fun addMember(candidate: IcSpaceJson.MemberIdentity) {
        companionError = IcSpaceJson.roomCompanionSelectionError(room, identity.organizer ?: 0, members, candidate)
        if (companionError != null) return
        members = members + candidate
        recent = recentStore.remember(identity.organizer, candidate)
        companionInput = ""
        candidates = emptyList()
    }

    fun submit() {
        if (submitting || captcha.verification == null) return
        val requestIdentity = identity
        val requestBegin = beginTime
        val requestEnd = endTime
        val requestTheme = theme
        val requestMemo = memo
        val requestMembers = members
        val organizer = requestIdentity.organizer ?: return
        val expected = IcSpaceJson.RoomBookingReceipt(
            room.devId, room.name, date, requestBegin, requestEnd, requestTheme,
            (requestMembers.map { it.accNo } + organizer).toSet(),
        )
        submitting = true
        resultText = null
        scope.launch {
            try {
                if (currentIdentity != requestIdentity || currentMembers != requestMembers) {
                    throw IcSpaceJson.IcSpaceException("预约信息已变化，请重新核对")
                }
                val view = requestIdentity.requireAccount(repository)
                repository.validateTime(room.schedule, date, requestBegin, requestEnd)
                IcSpaceJson.roomCompanionIdentityError(organizer, requestMembers.map { it.studentId }, requestMembers)
                    ?.let { throw IcSpaceJson.IcSpaceException(it) }
                val checked = captcha.consumeVerification() ?: throw IcSpaceJson.IcSpaceException("请先完成滑块验证")
                summaries.submitBooking(CampusDisplayStore.ROOM, organizer, expected) {
                    repository.book(
                        view = view, room = room, date = date, beginTime = requestBegin, endTime = requestEnd,
                        theme = requestTheme, memo = requestMemo, captchaVerification = checked,
                        accNo = organizer, companionAccNos = requestMembers.map { it.accNo },
                    )
                }
                presets.save(CampusDisplayStore.ROOM, room.kindId, requestBegin, requestEnd)
                val begin = campusEventTime(date, requestBegin)
                val end = campusEventTime(date, requestEnd)
                if (begin != null && end != null && end > begin) {
                    summaries.rememberAccountBooking(CampusDisplayStore.ROOM, organizer, BookingDisplay(room.name.take(100), begin, end, true))
                }
                onSubmitted(expected, true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (unconfirmed: IcSpaceJson.BookingUnconfirmedException) {
                captcha.reset()
                onSubmitted(expected, false)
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
        title = { Text("预约 ${room.name}") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).imePadding(),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text("选择时段", style = MaterialTheme.typography.titleSmall)
                Text(
                    "开放 " + room.openingWindows.joinToString("、") { "${it.start}–${it.end}" } +
                        " · 最短 ${room.minResvMinutes} 分钟 / 最长 ${formatDuration(room.maxResvMinutes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                presets.read(CampusDisplayStore.ROOM)?.applyTo(times)?.let { (start, end) ->
                    TextButton(enabled = editing, onClick = { beginTime = start; endTime = end }) { Text("套用上次时长") }
                }
                BookingTimePicker(times, beginTime, endTime, editing, onStart = {
                    beginTime = it
                    endTime = times.ends(it).firstOrNull().orEmpty()
                }, onEnd = { endTime = it })
                OutlinedTextField(
                    value = theme,
                    onValueChange = { theme = it },
                    enabled = editing,
                    label = { Text("预约主题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("核对预约成员", style = MaterialTheme.typography.titleSmall)
                Text("含本人共 $participantCount 人 · 房间要求 ${room.minUsers}–${room.maxUsers} 人", style = MaterialTheme.typography.bodySmall)
                for (member in members) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${member.trueName} · ${member.studentId}", Modifier.weight(1f))
                        TextButton(enabled = editing, onClick = {
                            members = members - member
                            companionError = null
                        }) { Text("移除") }
                    }
                }
                if (room.rulesKnown && participantCount < room.maxUsers) {
                    val availableRecents = recent.filterNot { entry -> members.any { it.accNo == entry.accNo } }
                    if (availableRecents.isNotEmpty()) {
                        Text("常用同行人", style = MaterialTheme.typography.labelMedium)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            availableRecents.forEach { recentMember ->
                                FilterChip(false, { addMember(recentMember) }, label = {
                                    Text(recentMember.trueName ?: recentMember.studentId)
                                })
                            }
                        }
                    }
                    OutlinedTextField(
                        value = companionInput,
                        onValueChange = {
                            companionInput = it.take(64)
                            companionError = null
                            candidates = emptyList()
                        },
                        enabled = editing,
                        label = { Text("完整学号或姓名") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { searchMember() }),
                        isError = companionError != null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(
                        enabled = editing && !lookingUp && companionInput.isNotBlank() && identity.organizer != null,
                        onClick = ::searchMember,
                    ) { Text(if (lookingUp) "正在查询…" else if (companionError != null) "重试查询" else "查询同行同学") }
                }
                if (candidates.isNotEmpty()) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Spacing.sm)) {
                            Text(if (candidates.size == 1) "确认要添加的同学" else "请选择正确的同学")
                            candidates.forEach { candidate ->
                                TextButton(enabled = editing, onClick = { addMember(candidate) }) {
                                    Text("添加 ${candidate.trueName} · ${candidate.studentId}")
                                }
                            }
                        }
                    }
                }
                companionError?.let { error ->
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (error.contains("登录") || error.contains("账号已变化")) {
                        TextButton(onClick = onReconnect) { Text("重新连接学校") }
                    }
                    TextButton(onClick = onOpenOfficial) { Text("打开官方预约页") }
                }
                OutlinedTextField(
                    value = memo,
                    onValueChange = { memo = it },
                    enabled = editing,
                    label = { Text("备注（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val memberHint = countError ?: "请添加查询到的同学，或清空输入框".takeIf { companionInput.isNotBlank() }
                memberHint?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text("核对本次预约", style = MaterialTheme.typography.titleSmall)
                        Text(room.name, style = MaterialTheme.typography.bodyMedium)
                        Text(bookingSelectionLabel(date, beginTime, endTime), style = MaterialTheme.typography.bodySmall.tabularNumbers)
                        Text("$participantCount 人（含本人） · $theme", style = MaterialTheme.typography.bodySmall)
                        members.forEach { member ->
                            Text("${member.trueName} · ${member.studentId}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                resultText?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onOpenOfficial) { Text("打开官方预约页") }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = editing && !lookingUp && identity.organizer != null &&
                    endTime in times.ends(beginTime) && canSubmitMembers,
                onClick = { resultText = null; verifying = true },
            ) {
                Text("提交预约")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting && !captcha.busy) {
                Text("返回")
            }
        },
    ) else BookingCaptchaDialog(captcha, submitting, resultText, onBack = {
        captcha.reset()
        verifying = false
        resultText = null
    }, onVerified = ::submit)

}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookingFormSheet(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismissRequest,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp)) {
            ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
            Box(Modifier.weight(1f, fill = false).padding(vertical = Spacing.md)) { text() }
            Row(Modifier.fillMaxWidth().padding(bottom = Spacing.md),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.End)) {
                dismissButton()
                confirmButton()
            }
        }
    }
}

@Composable
internal fun BookingCaptchaDialog(
    captcha: IcManualCaptchaState,
    submitting: Boolean,
    error: String?,
    onBack: () -> Unit,
    onVerified: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!submitting && !captcha.busy) onBack() },
        title = { Text("学校安全验证") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                ManualBookingCaptcha(captcha, enabled = !submitting, onVerified = onVerified)
                if (submitting) Text("正在提交预约，请稍候")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = onBack, enabled = !submitting && !captcha.busy) { Text("返回预约信息") } },
    )
}

/** 310 基准宽度的滑轨；拖动把拼图块水平移动，对准缺口后由上层提交校验。 */
internal const val SLIDER_TRACK_WIDTH = 310f
internal const val SLIDER_TRAVEL = SLIDER_TRACK_WIDTH - 47f

internal fun sliderOffsetAfterDrag(offset: Float, deltaPx: Float, travelPx: Float): Float =
    (offset + deltaPx * SLIDER_TRAVEL / travelPx.coerceAtLeast(1f)).coerceIn(0f, SLIDER_TRAVEL)

internal fun sliderHandleOffset(offset: Float, travelPx: Float): Int =
    (offset.coerceIn(0f, SLIDER_TRAVEL) / SLIDER_TRAVEL * travelPx.coerceAtLeast(0f)).roundToInt()

@Composable
internal fun SliderCaptcha(
    background: Bitmap,
    piece: Bitmap,
    offsetX: Float,
    onOffsetChange: (Float) -> Unit,
    onDragFinished: () -> Unit,
    enabled: Boolean = true,
) {
    // 图片坐标与手柄行程共用 263 的最大偏移。
    // 拼图块 PNG(47x155) 按底图同比例缩放（显示宽 = 47/310 × 底图显示宽），offsetX 为 310 基准坐标。
    val density = LocalDensity.current
    // 拖动手势的实时偏移：必须用 remember 挂在本次组合上（不能做成全局单例，
    // 否则同屏两个滑块/预览会互相踩状态）
    val currentOffsetRef = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val currentOffset by rememberUpdatedState(offsetX)
    val currentOnOffsetChange by rememberUpdatedState(onOffsetChange)
    val finishDrag by rememberUpdatedState(onDragFinished)
    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.extraSmall)
                .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
        ) {
            // 底图 310x155 铺满容器宽（高按比例）；piece 47x155 与底图同比例缩放后叠加
            val bgHeightDp = with(density) { (trackWidthPx / SLIDER_TRACK_WIDTH * 155f).toDp() }
            Image(
                bitmap = background.asImageBitmap(),
                contentDescription = "滑块验证码底图",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxWidth().height(bgHeightDp),
            )
            val pieceWidthDp = with(density) { (trackWidthPx / SLIDER_TRACK_WIDTH * 47f).toDp() }
            Image(
                bitmap = piece.asImageBitmap(),
                contentDescription = "拼图块",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .width(pieceWidthDp)
                    .height(bgHeightDp)
                    .offset { IntOffset((offsetX / SLIDER_TRACK_WIDTH * trackWidthPx).roundToInt(), 0) },
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(top = Spacing.sm)
                .height(36.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.large)

                .pointerInput(enabled) {
                    detectDragGestures(
                        onDragStart = {
                            currentOffsetRef.floatValue = currentOffset
                        },
                        onDragEnd = { if (enabled) finishDrag() },
                        onDrag = { change, amount ->
                            if (enabled) {
                                change.consume()
                                val next = sliderOffsetAfterDrag(currentOffsetRef.floatValue, amount.x, (size.width - 44.dp.roundToPx()).toFloat())
                                currentOffsetRef.floatValue = next
                                currentOnOffsetChange(next)
                            }
                        }
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                if (offsetX <= 0f) "按住拖动滑块，拖到缺口位置 →" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
            Box(
                Modifier
                    .offset { IntOffset(sliderHandleOffset(offsetX, trackWidthPx - 44.dp.roundToPx()), 0) }
                    .size(width = 44.dp, height = 36.dp)
                    .background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large),
                contentAlignment = Alignment.Center,
            ) {
                Text("→", color = Color.White, style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

internal class IcBookingSession(val repository: OfficialIcSpaceRepository) {
    var browser by mutableStateOf<WebView?>(null)
    var readyUrl by mutableStateOf<String?>(null)
        private set
    var pageLoading by mutableStateOf(true)
        private set
    var needsLogin by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loginSubmittedAt by mutableLongStateOf(0L)
        private set

    private var pageUrl by mutableStateOf<String?>(null)
    private var pageUnavailable by mutableStateOf(false)
    private var verificationExpanded by mutableStateOf(false)
    private var attemptedLogin = false
    private val readJobs = mutableListOf<Job>()

    /** Only read operations belong here; submitted booking/cancellation outcomes stay independent. */
    fun launchRead(scope: CoroutineScope, block: suspend CoroutineScope.() -> Unit): Job {
        readJobs.removeAll { it.isCompleted }
        return scope.launch(block = block).also(readJobs::add)
    }

    private fun cancelReads() {
        readJobs.forEach { it.cancel() }
        readJobs.clear()
    }

    fun releaseBrowser(view: WebView) {
        if (browser !== view) return
        cancelReads()
        browser = null
    }

    val pageReady: Boolean get() = readyUrl != null
    val canOpenVerification: Boolean
        get() = needsLogin && !pageReady && !pageUnavailable && NwpuAuthPolicy.isOfficialPage(pageUrl.orEmpty())
    val usesNativeLogin: Boolean get() = NwpuAuthPolicy.isCasPasswordPage(pageUrl.orEmpty())
    val verificationVisible: Boolean get() = verificationExpanded && canOpenVerification

    fun pageStarted(url: String) {
        cancelReads()
        pageUrl = url
        readyUrl = null
        pageLoading = true
        pageUnavailable = false
        error = null
    }

    fun pageFinished(url: String) {
        pageUrl = url
        pageLoading = false
        if (repository.isReady(url)) {
            readyUrl = url
        } else if (NwpuAuthPolicy.isOfficialPage(url)) {
            needsLogin = true
            if (!NwpuAuthPolicy.isCasPasswordPage(url)) openVerification()
        } else {
            reportError("学校页面未能打开，请重试")
        }
    }

    fun challengeRequired(url: String) {
        pageUrl = url
        readyUrl = null
        pageLoading = false
        needsLogin = true
        pageUnavailable = false
        reportError("请在学校页面完成安全验证，成功后将自动返回预约")
        openVerification()
    }

    fun pageFailed(message: String) {
        pageLoading = false
        readyUrl = null
        pageUnavailable = true
        reportError(message)
    }

    fun rendererGone(view: WebView) {
        if (browser !== view) return
        releaseBrowser(view)
        pageUrl = OfficialIcSpaceRepository.ENTRY_URL
        needsLogin = false
        attemptedLogin = false
        closeVerification()
        pageFailed("学校网页已停止，请重新连接。若已提交预约，请先查询预约结果")
    }

    private fun ensureCurrent(view: WebView) {
        if (browser !== view || NwpuWebViewPool.isDiscarded(view)) {
            throw CancellationException("学校网页已停止")
        }
    }

    fun reportError(message: String) {
        error = message
        loginSubmittedAt = 0L
    }

    fun loginSubmitted() {
        error = null
        loginSubmittedAt = System.currentTimeMillis()
    }

    fun openVerification() { verificationExpanded = true }
    fun closeVerification() { verificationExpanded = false }

    suspend fun readAccount(view: WebView): Long? {
        ensureCurrent(view)
        val account = withTimeoutOrNull(3_000) {
            while (true) {
                ensureCurrent(view)
                if (!pageReady || !repository.isReady(view.url)) return@withTimeoutOrNull null
                val number = repository.accNo(view)
                if (number != null && repository.pageToken(view) != null) return@withTimeoutOrNull number
                delay(350)
            }
            @Suppress("UNREACHABLE_CODE") null
        }
        ensureCurrent(view)
        if (!pageReady || !repository.isReady(view.url)) return null
        if (account != null) return account
        needsLogin = true
        if (attemptedLogin) {
            reportError("学校尚未确认图书馆登录，请重试")
            return null
        }
        val url = repository.casLoginUrl(view)
        ensureCurrent(view)
        if (!NwpuAuthPolicy.isOfficialPage(url)) {
            throw IcSpaceJson.IcSpaceException("学校返回的登录地址无法验证，请重试")
        }
        attemptedLogin = true
        pageStarted(url)
        view.loadUrl(CampusNetwork.routes.resolve(url))
        return null
    }

    fun accountConfirmed() {
        browser?.reportCampusAuthentication()
        needsLogin = false
        attemptedLogin = false
        closeVerification()
        error = null
        loginSubmittedAt = 0L
    }

    fun retry(loadService: () -> Unit) {
        val view = browser ?: return
        attemptedLogin = false
        error = null
        loginSubmittedAt = 0L
        if (pageReady) {
            loadService()
        } else {
            val url = pageUrl?.takeIf { NwpuAuthPolicy.isOfficialPage(it) } ?: OfficialIcSpaceRepository.ENTRY_URL
            pageStarted(url)
            view.loadUrl(CampusNetwork.routes.resolve(url))
        }
    }
}

@Composable
internal fun IcBookingLoginCard(session: IcBookingSession) {
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().imePadding().verticalScroll(scroll)) {
        Text("登录学校账号后即可预约", modifier = Modifier.padding(horizontal = Spacing.lg),
            style = MaterialTheme.typography.titleMedium)
        if (session.usesNativeLogin) {
            NwpuNativeLoginPanel(
                browser = session.browser,
                loading = session.pageLoading,
                onSubmitted = session::loginSubmitted,
                onError = session::reportError,
                onVerificationRequested = if (session.canOpenVerification) session::openVerification else null,
                scrollState = scroll,
            )
        } else if (session.canOpenVerification) {
            Button(onClick = session::openVerification, modifier = Modifier.padding(Spacing.lg)) { Text("打开学校验证") }
        }
    }
}

@Composable
internal fun IcBookingWebViewPane(
    serviceKey: String,
    session: IcBookingSession,
    allowSessionRefresh: Boolean,
    reading: Boolean,
    readError: String?,
    canSwitchRoute: Boolean,
) {
    val repository = session.repository
    val expanded = session.verificationVisible
    var rendererGeneration by remember(serviceKey) { mutableIntStateOf(0) }
    var rendererExits by remember(serviceKey) { mutableIntStateOf(0) }
    val generation by NwpuSession.events.collectAsState()
    LaunchedEffect(Unit) { NwpuSession.pauseChannelChecks() }
    LaunchedEffect(generation, session.browser, session.pageLoading, session.loginSubmittedAt, expanded, allowSessionRefresh) {
        val view = session.browser ?: return@LaunchedEffect
        if (!session.pageLoading && session.loginSubmittedAt == 0L && !expanded &&
            allowSessionRefresh && view.claimCampusSessionRefresh(generation)
        ) {
            val url = OfficialIcSpaceRepository.ENTRY_URL
            session.pageStarted(url)
            view.loadUrl(CampusNetwork.routes.resolve(url))
        }
    }
    LaunchedEffect(session.loginSubmittedAt) {
        if (session.loginSubmittedAt == 0L) return@LaunchedEffect
        delay(15_000)
        session.reportError("暂未收到学校登录确认。请核对账号密码，或打开学校验证查看提示")
    }
    Column(Modifier.fillMaxWidth()) {
        CampusConnectionActions(OfficialIcSpaceRepository.ENTRY_URL, session.pageLoading || reading,
            session.error != null || readError != null, onReload = { session.browser?.loadUrl(it) }, enabled = canSwitchRoute)
        if (expanded) {
            Text(
                "请完成下方的学校验证，登录确认后将自动返回预约",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = Spacing.md, vertical = Spacing.sm),
            )
        }
        key(serviceKey, rendererGeneration) {
        var releaseClient by remember { mutableStateOf<(() -> Unit)?>(null) }
        AndroidView(
            factory = { context ->
                val entry = OfficialIcSpaceRepository.ENTRY_URL
                val reused = NwpuWebViewPool.peek(serviceKey) != null
                val autoLoad = rendererExits <= 1
                val view = NwpuWebViewPool.obtain(context, serviceKey, entry, desktopUserAgent = true, loadHome = false)
                if (!reused) view.markCampusSessionCurrent()
                val guard by lazy {
                    runCatching { context.assets.open("nwpu-login-guard.js").bufferedReader().use { it.readText() } }
                        .getOrNull()
                }
                var resume: Runnable? = null
                val client = object : NwpuWebViewClient() {
                    private var onWebVpn = false
                    private var mainFrameUrl: String? = null
                    private var mainFrameFailed = false
                    private var waitingForWafReload = false
                    private val timeout = Runnable { fail("学校页面加载超时，请检查网络后重试") }

                    fun release() {
                        view.removeCallbacks(timeout)
                        resume?.let(view::removeCallbacks)
                        resume = null
                    }

                    override fun onRendererGone(view: WebView) {
                        release()
                        mainFrameFailed = true
                        if (session.browser !== view) return
                        session.rendererGone(view)
                        rendererExits++
                        rendererGeneration++
                    }

                    private fun fail(message: String) {
                        release()
                        mainFrameFailed = true
                        session.pageFailed(message)
                    }

                    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                        release()
                        mainFrameUrl = url
                        mainFrameFailed = false
                        waitingForWafReload = false
                        view.observeCampusLogin(url)
                        session.pageStarted(url)
                        view.postDelayed(timeout, CampusNetworkAdvisor.PAGE_MILLIS)
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        NwpuWebViewPool.shouldInterceptNavigation(view, request)

                    override fun onPageFinished(view: WebView, url: String) {
                        if (NwpuWebViewPool.isDiscarded(view) || view.url != url || waitingForWafReload) return
                        release()
                        if (!onWebVpn && !NwpuWebVpnRouter.isWrapped(url) && repository.isReady(url) && view.title?.contains("资源访问提示") == true) {
                            onWebVpn = true
                            CampusNetwork.routes.prefer(OfficialIcSpaceRepository.ENTRY_URL, CampusRoute.WebVpn)
                            view.loadUrl(OfficialIcSpaceRepository.WEBVPN_ENTRY_URL)
                            return
                        }
                        if (mainFrameFailed) return
                        view.observeInteractiveCampusLogin(url)
                        if (NwpuAuthPolicy.isCasPasswordPage(url)) {
                            val script = guard
                            if (script == null) {
                                fail("学校登录安全检查未能加载，请重试")
                                return
                            }
                            view.evaluateJavascript(script, null)
                        }
                        android.webkit.CookieManager.getInstance().flush()
                        session.pageFinished(url)
                    }

                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                        if (!request.isForMainFrame) return
                        if (response.statusCode == 412 && NwpuAuthPolicy.isOfficialPage(request.url.toString())) {
                            // 图书馆 WAF 的挑战页会自行重载。等待通过挑战后的新页面。
                            waitingForWafReload = true
                            release()
                            session.challengeRequired(request.url.toString())
                        } else {
                            fail("学校页面暂时无法访问，请重试")
                        }
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) fail("学校页面加载失败，请检查网络后重试")
                    }

                    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                        handler.cancel()
                        fail("学校页面的安全证书验证失败，请稍后重试")
                    }
                }
                view.webViewClient = client
                releaseClient = {
                    client.release()
                    if (!NwpuWebViewPool.isDiscarded(view) && view.webViewClient === client) {
                        view.webViewClient = NwpuWebViewClient()
                    }
                }
                session.browser = view
                if (reused) {
                    val task = Runnable {
                        if (NwpuWebViewPool.isDiscarded(view) || view.webViewClient !== client) return@Runnable
                        val current = view.url.orEmpty()
                        if (NwpuAuthPolicy.isOfficialPage(current) && view.progress == 100) {
                            client.onPageFinished(view, current)
                        } else {
                            view.loadUrl(CampusNetwork.routes.resolve(entry))
                        }
                    }
                    resume = task
                    view.post(task)
                } else if (autoLoad) {
                    val target = CampusNetwork.routes.resolve(entry)
                    client.onPageStarted(view, target, null)
                    view.loadUrl(target)
                } else {
                    session.pageFailed("学校网页连续停止，请点重试后再连接；若已提交预约，请先查询结果")
                }
                view
            },
            onReset = null,
            onRelease = { view ->
                releaseClient?.invoke()
                releaseClient = null
                session.releaseBrowser(view)
            },
            update = {},
            modifier = Modifier.fillMaxWidth().height(if (expanded) 300.dp else 1.dp),
        )
        }
    }
}

internal const val SERVICE_KEY_IC = "ic"

/** 提示语气：成功用主色、失败用错误色（零基础用户把红色等同于出错）。 */

/** 把内部状态位翻成人话：违约必须显眼，而不是"状态码 16"。 */
private fun statusLabel(res: IcSpaceJson.Reservation): String = when {
    res.breached -> "已违约（会影响信用分）"
    res.upcoming -> "未开始"
    res.ongoing -> "进行中"
    res.finished -> "已结束"
    else -> "状态待确认（" + res.statusBits + "）"
}

/** 占用时段只显示"时:分~时:分"，日期重复两遍反而难对。 */
internal fun slotText(start: String, end: String): String {    fun hhmm(s: String): String = if (s.length >= 16) s.substring(11, 16) else s
    return "${hhmm(start)}~${hhmm(end)}"
}

/** 信用分记录的日期：M月d日 HH:mm。 */
private fun formatCreditTime(millis: Long): String {
    if (millis <= 0L) return ""
    val time = java.time.LocalDateTime.ofInstant(
        java.time.Instant.ofEpochMilli(millis),
        java.time.ZoneId.systemDefault(),
    )
    return time.format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))
}
internal fun formatRange(beginMillis: Long, endMillis: Long): String {
    val zone = ZoneId.systemDefault()
    val begin = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(beginMillis), zone)
    val end = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(endMillis), zone)
    val day = DateTimeFormatter.ofPattern("M/d ")
    val time = DateTimeFormatter.ofPattern("HH:mm")
    return begin.format(day) + begin.format(time) + " ~ " + end.format(time)
}

private fun formatDuration(minutes: Int): String = when {
    minutes < 60 -> "$minutes 分钟"
    minutes % 60 == 0 -> "${minutes / 60} 小时"
    else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
}

private fun shortKindName(name: String): String = name
    .replace("校区", "")
    .replace("研修间", "")
    .replace("（", "(")
    .replace("）", ")")

@Composable
internal fun BookingDateChips(
    today: LocalDate,
    selected: LocalDate,
    enabled: Boolean,
    onSelect: (LocalDate) -> Unit,
) {
    Text("选择日期", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Spacing.sm))
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        (0L..6L).forEach { offset ->
            val day = today.plusDays(offset)
            val label = when (offset) {
                0L -> "今天"
                1L -> "明天"
                else -> "周" + "一二三四五六日"[day.dayOfWeek.value - 1]
            }
            FilterChip(
                selected = day == selected,
                enabled = enabled,
                onClick = { if (day != selected) onSelect(day) },
                label = { Text("$label ${day.monthValue}/${day.dayOfMonth}") },
            )
        }
    }
}

@Composable
internal fun BookingAvailability(times: IcSpaceJson.TimeChoices) {
    if (times.free.isNotEmpty()) {
        val tint = MaterialTheme.colorScheme.primary
        val track = MaterialTheme.colorScheme.surfaceVariant
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(6.dp).padding(top = 2.dp)) {
            drawRect(track)
            times.free.forEach { range ->
                val left = size.width * range.start / 1440f
                val width = size.width * (range.end - range.start) / 1440f
                drawRect(tint, topLeft = androidx.compose.ui.geometry.Offset(left, 0f),
                    size = androidx.compose.ui.geometry.Size(width, size.height))
            }
        }
    }
    if (times.occupied.isNotEmpty()) {
        Text(
            "已占用 " + times.occupied.joinToString("、") { it.label },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Text(
        times.reason ?: "可选时段 " + times.free.joinToString("、") { it.label },
        style = MaterialTheme.typography.labelSmall,
        color = if (times.reason == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun BookingTimePicker(
    times: IcSpaceJson.TimeChoices,
    begin: String,
    end: String,
    enabled: Boolean,
    onStart: (String) -> Unit,
    onEnd: (String) -> Unit,
) {
    BookingAvailability(times)
    val first = times.starts.firstOrNull()
    if (first != null) {
        val ends = times.ends(first)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            val earliestEnd = ends.first()
            FilterChip(begin == first && end == earliestEnd, { onStart(first); onEnd(earliestEnd) },
                enabled = enabled, label = { Text("最早 $first–$earliestEnd", style = MaterialTheme.typography.labelLarge.tabularNumbers) })
            val longest = ends.last()
            if (longest != earliestEnd) FilterChip(begin == first && end == longest, { onStart(first); onEnd(longest) },
                enabled = enabled, label = { Text("延长至 $longest", style = MaterialTheme.typography.labelLarge.tabularNumbers) })
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        BookingTimeMenu("开始", begin, times.starts, enabled, onStart)
        BookingTimeMenu("结束", end, times.ends(begin), enabled, onEnd)
    }
}

@Composable
private fun BookingTimeMenu(label: String, value: String, options: List<String>, enabled: Boolean, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled && options.isNotEmpty()) {
            Text("$label ${value.ifBlank { "选择时间" }} ▾", style = MaterialTheme.typography.labelLarge.tabularNumbers)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 240.dp),
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option, style = MaterialTheme.typography.bodyLarge.tabularNumbers) },
                    onClick = { expanded = false; onSelect(option) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WebCapabilityBlocker(capability: NwpuWebViewPool.WebCapability, onBack: () -> Unit) {
    val title: String
    val detail: String
    when (capability) {
        is NwpuWebViewPool.WebCapability.TooOld -> {
            title = "手机网页内核版本过低"
            detail = "当前版本 " + capability.version + "（需要 80 以上）。学校页面和登录都依赖它，" +
                "请到应用商店更新「Android System WebView」或「Chrome」后再试。"
        }
        else -> {
            title = "本机网页组件不可用"
            detail = "系统里的 Android System WebView 被停用或缺失。" +
                "请到 设置 → 应用 → 显示系统应用 → Android System WebView 中启用后再试。"
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("校园服务") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onBack) { Text("返回") }
        }
    }
}
