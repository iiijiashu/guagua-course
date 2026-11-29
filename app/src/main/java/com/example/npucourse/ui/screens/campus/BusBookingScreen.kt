package com.example.npucourse.ui.screens.campus

import com.example.npucourse.ui.components.NoticeKind
import com.example.npucourse.ui.components.StatusBanner
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.data.preferences.CampusDisplayStore
import com.example.npucourse.data.preferences.CampusListDisplay
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.repository.OfficialBusBookingRepository
import com.example.npucourse.data.repository.OfficialBusBookingRepository.BookResult
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.campus.BusBookingJson
import com.example.npucourse.ui.screens.importer.NwpuNativeLoginPanel
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job

/**
 * 校车预约：通过翱翔门户官方 H5 的接口，在应用内完成
 * 「我的预约查询 / 班次余票查询 / 预约 / 取消预约」。
 *
 * 学校服务的反爬签名由官方页面内的 JS 完成，因此页面内嵌了
 * 官方 WebView（可折叠），所有接口都在该页面上下文里执行。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BusBookingScreen(onBack: () -> Unit, onOpenSchedule: () -> Unit) {
    val repository = remember { OfficialBusBookingRepository() }
    val displayContext = LocalContext.current
    val displayStore = remember(displayContext) { CampusDisplayStore(displayContext) }
    val displayRevision by NwpuSession.accountChanges.collectAsState()
    var bookingDisplay by remember(displayRevision) { mutableStateOf(displayStore.read<CampusListDisplay>(CampusDisplayStore.BUS)) }
    val todayKey = "bus-rides-" + java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
    var ridesDisplay by remember(displayRevision, todayKey) { mutableStateOf(displayStore.read<CampusListDisplay>("bus-rides")
        ?.takeIf { it.data.directory.firstOrNull() == todayKey }) }
    fun saveAppointments(rows: List<BusBookingJson.Appointment>) {
        bookingDisplay = displayStore.save(CampusDisplayStore.BUS, CampusListDisplay(emptyList(),
            rows.take(12).map { "${it.routeName.take(40)} · ${it.departText.take(45)} · ${it.status.take(12)}" }))
    }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var studentNo by remember { mutableStateOf<String?>(null) }
    var appointments by remember(displayRevision) { mutableStateOf<List<BusBookingJson.Appointment>?>(null) }
    var appointmentError by remember { mutableStateOf<String?>(null) }
    var ridesError by remember { mutableStateOf<String?>(null) }
    var routes by remember { mutableStateOf<List<BusBookingJson.Route>>(emptyList()) }
    var advanceDays by remember { mutableIntStateOf(2) }
    var selectedRoute by remember { mutableStateOf<BusBookingJson.Route?>(null) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var rides by remember { mutableStateOf<List<BusBookingJson.Ride>?>(null) }
    var ridesReload by remember { mutableIntStateOf(0) }
    var writing by remember { mutableStateOf(false) }
    var appointmentsLoading by remember { mutableStateOf(false) }
    var appointmentJob by remember { mutableStateOf<Job?>(null) }
    var ridesLoading by remember { mutableStateOf(false) }
    var initializing by remember { mutableStateOf(false) }
    var initializationJob by remember { mutableStateOf<Job?>(null) }
    var pageGeneration by remember { mutableIntStateOf(0) }
    var pageLoading by remember { mutableStateOf(true) }
    var pageUrl by remember { mutableStateOf("") }
    var pageError by remember { mutableStateOf<String?>(null) }
    var webMode by remember { mutableStateOf(BusWebMode.NONE) }
    var boardingTarget by remember { mutableStateOf<BusBookingJson.Appointment?>(null) }
    var boostBrightness by remember { mutableStateOf(true) }
    var paymentHandedOff by remember { mutableStateOf(false) }
    var loginSubmitted by remember { mutableStateOf(false) }
    val paymentOpen = webMode == BusWebMode.PAYMENT
    val boardingOpen = webMode == BusWebMode.BOARDING_CODE
    fun isBusy() = writing || appointmentsLoading || ridesLoading || initializing || pageLoading
    val busy = isBusy()
    var message by remember { mutableStateOf<String?>(null) }
    // 提示语气：成功用主色、失败用错误色（红色会被理解成"出错了"）
    var noticeKind by remember { mutableStateOf(NoticeKind.ERROR) }
    var pendingRide by remember { mutableStateOf<BusBookingJson.Ride?>(null) }
    var cancelTarget by remember { mutableStateOf<BusBookingJson.Appointment?>(null) }
    val scope = rememberCoroutineScope()
    val bookingListState = rememberLazyListState()
    val today = remember { LocalDate.now() }
    val isCasLogin = NwpuAuthPolicy.isCasPasswordPage(pageUrl)
    val isCasVerification = NwpuWebVpnRouter.isLoginHost(pageUrl)
    val browserExpanded = when (webMode) {
        BusWebMode.VERIFY -> !pageLoading && pageError == null
        BusWebMode.PAYMENT -> !isCasVerification
        BusWebMode.BOARDING_CODE -> true
        BusWebMode.NONE -> false
    }

    fun clearSession() {
        studentNo = null
        appointments = null
        routes = emptyList()
        selectedRoute = null
        rides = null
        pendingRide = null
        cancelTarget = null
    }

    fun showFailure(failure: Exception, fallback: String, mutation: Boolean = false) {
        if (failure is OfficialBusBookingRepository.SessionRequiredException) clearSession()
        val reason = failure.message ?: fallback
        message = if (mutation && failure is IllegalStateException) {
            "$reason。请先刷新“我的预约”确认状态。"
        } else {
            reason
        }
        noticeKind = if (mutation && failure is IllegalStateException) NoticeKind.PENDING else NoticeKind.ERROR
    }

    fun showAppointmentFailure(failure: Exception) {
        if (failure is OfficialBusBookingRepository.SessionRequiredException) clearSession()
        appointmentError = failure.message ?: "我的预约查询失败"
    }

    fun reconnect() {
        val view = browser ?: return
        webMode = BusWebMode.NONE
        boardingTarget = null
        paymentHandedOff = false
        view.hasPendingCampusPayment = false
        loginSubmitted = false
        message = null
        view.loadUrl(CampusNetwork.routes.resolve(OfficialBusBookingRepository.ENTRY_URL))
    }

    fun loadAppointments() {
        val no = studentNo ?: return
        val view = browser ?: return
        if (isBusy() || pageError != null) return
        appointmentsLoading = true
        appointmentError = null
        val generation = pageGeneration
        appointmentJob = scope.launch {
            try {
                appointments = repository.myAppointments(view, no).also(::saveAppointments)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                showAppointmentFailure(failure)
            } finally {
                if (generation == pageGeneration) appointmentsLoading = false
            }
        }
    }

    fun closePayment() {
        val view = browser ?: return
        if (NwpuWebVpnRouter.host(view.url) != "hq-bus.nwpu.edu.cn") {
            reconnect()
            return
        }
        webMode = BusWebMode.NONE
        paymentHandedOff = false
        view.hasPendingCampusPayment = false
        if (repository.isReady(view.url)) {
            loadAppointments()
            ridesReload++
        } else {
            clearSession()
        }
    }

    RefreshAfterCampusPayment({ paymentHandedOff }, ::closePayment)

    fun openBoarding(appointment: BusBookingJson.Appointment) {
        val view = browser ?: return
        if (isBusy() || pageError != null || paymentOpen) return
        boardingTarget = appointment
        webMode = BusWebMode.BOARDING_CODE
        if (!repository.isReady(view.url)) view.loadUrl(CampusNetwork.routes.resolve(OfficialBusBookingRepository.ENTRY_URL))
    }

    fun closeBoarding() {
        webMode = BusWebMode.NONE
        boardingTarget = null
    }

    val activity = remember(displayContext) { displayContext.findBusHostActivity() }
    DisposableEffect(webMode == BusWebMode.BOARDING_CODE, boostBrightness, activity) {
        val window = activity?.window?.takeIf { boardingOpen && boostBrightness }
        val originalBrightness = window?.attributes?.screenBrightness
        if (window != null) window.attributes = window.attributes.apply { screenBrightness = 1f }
        onDispose {
            if (window != null && originalBrightness != null) {
                window.attributes = window.attributes.apply { screenBrightness = originalBrightness }
            }
        }
    }

    BackHandler(enabled = boardingOpen, onBack = ::closeBoarding)
    var boardingAssistDone by remember(boardingOpen) { mutableStateOf(false) }
    LaunchedEffect(boardingOpen, browser, pageUrl, pageLoading, pageError, boardingTarget?.orderNo) {
        val view = browser ?: return@LaunchedEffect
        if (!boardingOpen || boardingAssistDone || pageLoading || pageError != null || !repository.isReady(view.url)) return@LaunchedEffect
        boardingAssistDone = true
        view.evaluateJavascript(busBoardingAssistScript(boardingTarget?.orderNo.orEmpty()), null)
    }

    fun onReady(view: WebView) {
        if (initializing || !repository.isReady(view.url)) return
        initializing = true
        appointmentError = null
        val generation = pageGeneration
        initializationJob = scope.launch {
            try {
                val no = withTimeoutOrNull(2_500) {
                    var found = repository.studentNo(view)
                    while (found == null) {
                        delay(350)
                        found = repository.studentNo(view)
                    }
                    found
                } ?: throw OfficialBusBookingRepository.SessionRequiredException()
                if (studentNo != null && studentNo != no) clearSession()
                studentNo = no
                if (studentNo != null && !paymentOpen && webMode != BusWebMode.BOARDING_CODE && repository.isReady(view.url)) {
                    view.reportCampusAuthentication()
                }
                if (!paymentOpen && webMode != BusWebMode.BOARDING_CODE) webMode = BusWebMode.NONE
                // The route and appointment calls have independent responses. A failure in one
                // keeps the other usable, and selected routes can start rendering before both finish.
                var verifiedBusinessRead = false
                var fetchedAppointments: List<BusBookingJson.Appointment>? = null
                kotlinx.coroutines.coroutineScope {
                    launch {
                        try {
                            fetchedAppointments = repository.myAppointments(view, no)
                            appointments = fetchedAppointments
                            verifiedBusinessRead = true
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            appointmentError = failure.message ?: "我的预约查询失败"
                        }
                    }
                    try {
                        val routeQuery = repository.routes(view, no)
                        routes = routeQuery.routes
                        advanceDays = routeQuery.advanceDays
                        selectedRoute = routes.firstOrNull { it.id == selectedRoute?.id } ?: routes.firstOrNull()
                        if (noticeKind == NoticeKind.ERROR) message = null
                        verifiedBusinessRead = true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        message = failure.message ?: "校车线路查询失败"
                        noticeKind = NoticeKind.ERROR
                    }
                }
                if (verifiedBusinessRead) view.reportCampusAuthentication()
                fetchedAppointments?.let(::saveAppointments)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (appointments == null || failure is OfficialBusBookingRepository.SessionRequiredException) {
                    showAppointmentFailure(failure)
                } else {
                    showFailure(failure, "校车线路查询失败")
                }
            } finally {
                if (generation == pageGeneration) initializing = false
            }
        }
    }

    fun confirmBooking(ride: BusBookingJson.Ride) {
        if (isBusy() || pageError != null || appointmentError != null || appointments == null) return
        val no = studentNo ?: return
        val view = browser ?: return
        pendingRide = null
        writing = true
        scope.launch {
            try {
                when (repository.book(view, no, selectedDate, ride)) {
                    is BookResult.Confirmed -> { message = "预约成功，请按时乘车"; noticeKind = NoticeKind.SUCCESS }
                    is BookResult.Pending -> { message = "订单已提交，请在“我的预约”中确认支付状态"; noticeKind = NoticeKind.PENDING }
                    is BookResult.NeedsPayment -> {
                        message = "订单已创建，请在下方官方订单页完成支付"
                        noticeKind = NoticeKind.SUCCESS
                        webMode = BusWebMode.PAYMENT
                        view.hasPendingCampusPayment = true
                        view.loadUrl(CampusNetwork.routes.resolve(OfficialBusBookingRepository.ENTRY_URL))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                showFailure(failure, "预约失败", mutation = true)
            } finally {
                writing = false
                if (studentNo != null && repository.isReady(view.url)) {
                    loadAppointments()
                    ridesReload++
                }
            }
        }
    }

    fun confirmCancel(appointment: BusBookingJson.Appointment) {
        if (isBusy() || pageError != null || appointmentError != null || appointments == null) return
        val no = studentNo ?: return
        val view = browser ?: return
        cancelTarget = null
        writing = true
        scope.launch {
            try {
                message = repository.cancel(view, no, appointment)
                noticeKind = NoticeKind.SUCCESS
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                showFailure(failure, "取消预约失败", mutation = true)
            } finally {
                writing = false
                if (studentNo != null && repository.isReady(view.url)) {
                    loadAppointments()
                    ridesReload++
                }
            }
        }
    }

    LaunchedEffect(selectedDate, selectedRoute, studentNo, pageLoading, pageError, ridesReload) {
        val no = studentNo ?: return@LaunchedEffect
        val route = selectedRoute ?: return@LaunchedEffect
        val view = browser ?: return@LaunchedEffect
        if (pageLoading || pageError != null || !repository.isReady(view.url)) return@LaunchedEffect
        ridesLoading = true
        ridesError = null
        rides = null
        try {
            rides = repository.rides(view, no, selectedDate, route).also { rows ->
                if (selectedDate == LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))) {
                    val catalog = CampusListDisplay(listOf(todayKey, route.name.take(40)),
                        rows.take(24).map { "${it.departTime.take(12)} · 余 ${it.remaining} 座" })
                    ridesDisplay = displayStore.save("bus-rides", catalog)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ridesError = failure.message ?: "班次查询失败"
        } finally {
            ridesLoading = false
        }
    }

    Scaffold(
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = { Text("校车预约") },
                navigationIcon = {
                    IconButton(onClick = { if (boardingOpen) closeBoarding() else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                },
                actions = {
                    if (boardingOpen) {
                        TextButton(onClick = ::closeBoarding) { Text("返回预约") }
                    } else {
                        TextButton(onClick = onOpenSchedule) { Text("离线时刻表") }
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            if (boardingOpen) {
                boardingTarget?.let {
                    BusBoardingHeader(it, boostBrightness, { boostBrightness = !boostBrightness }, ::closeBoarding)
                }
                if (pageLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                pageError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = Spacing.lg))
                }
            }
            if (!boardingOpen) LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = Spacing.lg),
                state = bookingListState,
                verticalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                when {
                                    pageLoading -> "正在打开校车预约服务…"
                                    initializing -> "正在读取校车预约信息…"
                                    pageError != null -> "校车预约服务未连接"
                                    studentNo != null -> "已连接校车预约服务"
                                    loginSubmitted && isCasLogin -> "登录请求已提交。如需验证或查看登录结果，请打开学校验证页。"
                                    isCasLogin -> "登录学校账号后即可查询和预约校车"
                                    isCasVerification -> campusVerificationHint(pageUrl)
                                    else -> "请完成学校验证，或重新连接校车预约服务。"
                                },
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (paymentOpen) {
                                TextButton(onClick = ::closePayment, enabled = !writing) { Text("返回预约") }
                            } else if (studentNo == null || pageError != null || (routes.isEmpty() && noticeKind == NoticeKind.ERROR)) {
                                TextButton(onClick = ::reconnect, enabled = !busy) { Text("重新连接") }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        pageError?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        message?.let {
                            StatusBanner(noticeKind.tone, it)
                        }
                        if (isCasLogin && pageError == null) {
                            NwpuNativeLoginPanel(
                                browser = browser,
                                loading = pageLoading,
                                onSubmitted = { loginSubmitted = true },
                                onError = { message = it; noticeKind = NoticeKind.ERROR },
                                onLoginStarted = { message = null },
                                onVerificationRequested = { webMode = BusWebMode.VERIFY },
                            )
                        }
                        if (!pageLoading && pageError == null &&
                            (webMode == BusWebMode.VERIFY || (studentNo == null && (!paymentOpen || isCasVerification)))
                        ) {
                            TextButton(onClick = {
                                webMode = if (webMode == BusWebMode.VERIFY) BusWebMode.NONE else BusWebMode.VERIFY
                            }) {
                                Text(if (webMode == BusWebMode.VERIFY) "收起学校验证页" else "打开学校验证页")
                            }
                        }
                    }
                }

                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("我的预约", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                appointments?.firstOrNull { it.cancellable }?.let { appointment ->
                                    BusBoardingButton("快捷出示乘车码", !busy && !paymentOpen && pageError == null) {
                                        openBoarding(appointment)
                                    }
                                }
                            }
                            if (appointments == null) CachedCampusDisplay(bookingDisplay)
                            val currentAppointments = appointments
                            val appointmentStatus = when {
                                pageLoading || initializing || appointmentsLoading -> "正在查询预约…"
                                appointmentError != null -> "预约查询失败。$appointmentError" +
                                    if (!currentAppointments.isNullOrEmpty()) "（下方为上次查询结果）" else ""
                                pageError != null -> "学校服务未连接，暂时无法查询预约"
                                currentAppointments == null -> "连接服务后显示"
                                currentAppointments.isEmpty() -> "暂无预约"
                                else -> null
                            }
                            if (appointmentStatus != null) {
                                Text(
                                    appointmentStatus,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (appointmentError != null) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            currentAppointments.orEmpty().forEach { appointment ->

                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "${appointment.origin} → ${appointment.destination}",
                                        style = MaterialTheme.typography.titleMedium.tabularNumbers
                                    )
                                    Text(
                                        "${appointment.departText} · ${appointment.status} · 费用 ${appointment.fee} 元" +
                                            if (!appointment.cancellable && appointment.voidsInMinutes > 0) {
                                                "（剩余 ${appointment.voidsInMinutes} 分钟自动作废）"
                                            } else "",
                                        style = MaterialTheme.typography.bodyMedium.tabularNumbers,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(appointment.boardingPoint, style = MaterialTheme.typography.bodySmall)
                                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                        if (appointment.cancellable) {
                                            BusBoardingButton("出示乘车码", !busy && !paymentOpen && pageError == null) {
                                                openBoarding(appointment)
                                            }
                                            TextButton(onClick = { cancelTarget = appointment }, enabled = !busy && pageError == null && appointmentError == null) { Text("取消预约") }
                                        } else {
                                            TextButton(
                                                enabled = !busy && !paymentOpen && pageError == null,
                                                onClick = {
                                                    val view = browser
                                                    if (view != null && !isBusy() && !paymentOpen) {
                                                        webMode = BusWebMode.PAYMENT
                                                        view.hasPendingCampusPayment = true
                                                        view.loadUrl(CampusNetwork.routes.resolve(OfficialBusBookingRepository.ENTRY_URL))
                                                    }
                                                },
                                            ) { Text("去支付") }
                                        }
                                    }
                                }
                            }
                            if (studentNo != null) {
                                TextButton(onClick = ::loadAppointments, enabled = !busy && pageError == null) { Text("刷新预约") }
                            } else if (appointmentError != null) {
                                TextButton(onClick = ::reconnect, enabled = !busy) { Text("重新连接查询") }
                            }
                        }
                    }
                }

                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            Text("预约班次", style = MaterialTheme.typography.titleMedium)
                            ridesError?.let { error ->
                                Text("班次查询失败。$error", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            if (studentNo == null) {
                                Text(
                                    "连接学校服务后可查询班次。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Row(
                                    Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                                ) {
                                    (0 until advanceDays.coerceIn(1, 7)).forEach { offset ->
                                        val date = today.plusDays(offset.toLong())
                                        FilterChip(
                                            selected = selectedDate == date,
                                            onClick = { selectedDate = date },
                                            enabled = !writing && pageError == null,
                                            label = {
                                                Text(
                                                    when (offset) {
                                                        0 -> "今天"
                                                        1 -> "明天"
                                                        else -> "${date.monthValue}/${date.dayOfMonth}"
                                                    }
                                                )
                                            }
                                        )
                                    }
                                }
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                                ) {
                                    routes.forEach { route ->
                                        FilterChip(
                                            selected = selectedRoute?.id == route.id,
                                            onClick = { selectedRoute = route },
                                            enabled = !writing && pageError == null,
                                            label = { Text(route.name) }
                                        )
                                    }
                                }
                                Text(
                                    "${selectedDate.monthValue}月${selectedDate.dayOfMonth}日 · ${selectedRoute?.name ?: "请选择线路"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                val currentRides = rides
                                if (currentRides == null) {
                                    if (ridesLoading || pageLoading) {
                                        Text("正在查询班次…", style = MaterialTheme.typography.bodySmall)
                                    } else if (selectedRoute != null) {
                                        TextButton(onClick = { ridesReload++ }, enabled = !busy && pageError == null) {
                                            Text("刷新班次")
                                        }
                                    }
                                } else if (currentRides.isEmpty()) {
                                    Text(
                                        "该日期暂无可预约班次（未到开放时间的班次不会显示）",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                currentRides?.forEach { ride ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "${ride.departTime} 出发",
                                                style = MaterialTheme.typography.titleMedium.tabularNumbers
                                            )
                                            Text(
                                                if (ride.capacity > 0) "余位 ${ride.remaining} / 共 ${ride.capacity} 座" else "学校未返回座位数量",
                                                style = MaterialTheme.typography.bodySmall.tabularNumbers,
                                                color = if (ride.open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            Text(
                                                listOfNotNull(
                                                    ride.tip.ifBlank { null },
                                                    ride.cutoff.ifBlank { null },
                                                    ride.note.ifBlank { null }
                                                ).joinToString(" · "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (ride.open) {
                                            Button(onClick = { pendingRide = ride }, enabled = !busy && pageError == null && appointmentError == null) { Text("预约") }
                                        } else {
                                            Text(
                                                "暂不可约",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (!boardingOpen) CampusConnectionActions(
                OfficialBusBookingRepository.ENTRY_URL, pageLoading || initializing || ridesLoading || appointmentsLoading, pageError != null || ridesError != null || appointmentError != null,
                onReload = { browser?.loadUrl(it) }, enabled = !paymentOpen && !writing,
            )
            if (!boardingOpen && rides == null && selectedDate == LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))) {
                CachedCampusDisplay(ridesDisplay?.let { it.copy(data = it.data.copy(directory = it.data.directory.drop(1))) })
            }
            if (paymentOpen) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "请在下方学校页面「我的预约」完成支付",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        TextButton(onClick = ::closePayment, enabled = !writing) {
                            Text("完成并刷新")
                        }
                    }
                }
            }
            NwpuCampusServiceBrowser(
                serviceKey = SERVICE_KEY_BUS,
                entryUrl = OfficialBusBookingRepository.ENTRY_URL,
                modifier = Modifier.fillMaxWidth().then(
                    when {
                        boardingOpen -> Modifier.weight(1f)
                        browserExpanded -> Modifier.fillMaxHeight(0.56f)
                        else -> Modifier.height(1.dp)
                    }
                ),
                isServicePage = repository::isReady,
                allowPaymentNavigation = { paymentOpen },
                onPaymentHandedOff = { paymentHandedOff = true },
                allowSessionRefresh = !busy && pendingRide == null && cancelTarget == null && webMode == BusWebMode.NONE,
                onBrowser = {
                    browser = it
                    if (it.hasPendingCampusPayment) webMode = BusWebMode.PAYMENT
                },
                onPageStarted = { url ->
                    pageGeneration++
                    initializationJob?.cancel()
                    appointmentJob?.cancel()
                    initializing = false
                    appointmentsLoading = false
                    pageUrl = url
                    pageLoading = true
                    pageError = null
                    if (!repository.isReady(url) && !paymentOpen && webMode != BusWebMode.BOARDING_CODE) {
                        clearSession()
                        appointmentError = null
                        ridesError = null
                    }
                },
                onPageLoaded = { view, url ->
                    pageUrl = url
                    pageLoading = false
                    if (repository.isReady(url)) {
                        loginSubmitted = false
                        if (webMode == BusWebMode.VERIFY) webMode = BusWebMode.NONE
                        if (webMode != BusWebMode.PAYMENT && webMode != BusWebMode.BOARDING_CODE) {
                            paymentHandedOff = false
                            view.hasPendingCampusPayment = false
                        }
                        onReady(view)
                    }
                },
                onPageFailure = {
                    pageLoading = false
                    pageError = if (paymentOpen) "$it。若已付款，请先返回预约列表确认。" else it
                },
            )
        }
    }

    pendingRide?.let { ride ->
        AlertDialog(
            onDismissRequest = { pendingRide = null },
            title = { Text("核对校车预约") },
            text = {
                Text(
                    "${selectedRoute?.name ?: ""}\n${selectedDate} · ${ride.departTime} 出发\n" +
                        "费用 ${selectedRoute?.studentCharge ?: ""} 元，确认后提交此班次。"
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmBooking(ride) }, enabled = !busy && pageError == null) { Text("确认提交预约") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRide = null }) { Text("取消") }
            }
        )
    }

    cancelTarget?.let { appointment ->
        AlertDialog(
            onDismissRequest = { cancelTarget = null },
            title = { Text("取消预约") },
            text = { Text("确认取消 ${appointment.origin} → ${appointment.destination}（${appointment.departText}）的预约？") },
            confirmButton = {
                TextButton(onClick = { confirmCancel(appointment) }, enabled = !busy && pageError == null) { Text("确认取消") }
            },
            dismissButton = { TextButton(onClick = { cancelTarget = null }) { Text("保留") } }
        )
    }
}

private enum class BusWebMode { NONE, VERIFY, PAYMENT, BOARDING_CODE }

@Composable
private fun BusBoardingButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, enabled = enabled) {
        Icon(Icons.Outlined.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(label, modifier = Modifier.padding(start = Spacing.xs))
    }
}

@Composable
private fun BusBoardingHeader(
    appointment: BusBookingJson.Appointment,
    boosted: Boolean,
    onToggleBrightness: () -> Unit,
    onClose: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.xs),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text("${appointment.origin} → ${appointment.destination}", style = MaterialTheme.typography.titleMedium)
            Text(listOf(appointment.departText, appointment.boardingPoint).filter(String::isNotBlank).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium)
            if (appointment.orderNo.isNotBlank()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("预约单号 ${appointment.orderNo}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { clipboard.setText(AnnotatedString(appointment.orderNo)) }) { Text("复制单号") }
                }
            }
            Text("请在下方官方页点「我的预约」出示动态乘车码", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                FilledTonalButton(onClick = onToggleBrightness) { Text(if (boosted) "恢复亮度" else "保持高亮") }
                TextButton(onClick = onClose) { Text("收起") }
            }
        }
    }
}

private tailrec fun Context.findBusHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findBusHostActivity()
    else -> null
}

private fun busBoardingAssistScript(orderNo: String): String {
    val quotedOrder = org.json.JSONObject.quote(orderNo.trim())
    return """
        (function(){
            if(!${NwpuWebVpnRouter.originGuard("hq-bus.nwpu.edu.cn")}) return;
            var targetOrder = $quotedOrder;
            var controls = Array.from(document.querySelectorAll('a,button,[role="tab"],[role="button"],input[type="button"]'));
            function clickable(el) {
                if(!el.getClientRects().length ||
                    el.closest('[hidden],[aria-hidden="true"],[disabled],[aria-disabled="true"],[type="submit"],[type="reset"]') ||
                    el.tagName === 'BUTTON' && el.form && el.type === 'submit') return false;
                for(var node = el; node; node = node.parentElement) {
                    var style = getComputedStyle(node);
                    if(style.visibility !== 'visible' || style.opacity === '0' || style.pointerEvents === 'none') return false;
                }
                return true;
            }
            function hasLabel(el, label) {
                return (el.innerText || el.value || '').trim() === label && clickable(el);
            }
            var tab = controls.find(function(el){return hasLabel(el, '我的预约');});
            if(tab) { tab.click(); return; }
            if(!targetOrder) return;
            var codes = controls.filter(function(el){return hasLabel(el, '乘车码');});
            var matched = codes.filter(function(el){
                var cur = el.parentElement;
                for(var depth = 0; cur && depth < 6; depth++, cur = cur.parentElement) {
                    var txt = (cur.innerText || '');
                    if(txt.indexOf(targetOrder) >= 0) return true;
                }
                return false;
            });
            if(matched.length === 1) matched[0].click();
        })();
    """.trimIndent()
}

private const val SERVICE_KEY_BUS = "bus"
