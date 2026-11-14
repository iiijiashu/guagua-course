package com.example.npucourse.ui.screens.campus

import android.net.Uri
import android.webkit.WebView
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.repository.OfficialBusBookingRepository
import com.example.npucourse.data.repository.OfficialBusBookingRepository.BookResult
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.campus.BusBookingJson
import com.example.npucourse.ui.screens.importer.NwpuNativeLoginPanel
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 校车预约：通过翱翔门户官方 H5 的接口，在应用内完成
 * 「我的预约查询 / 班次余票查询 / 预约 / 取消预约」。
 *
 * 学校服务的反爬签名由官方页面内的 JS 完成，因此页面内嵌了
 * 官方 WebView（可折叠），所有接口都在该页面上下文里执行。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BusBookingScreen(onBack: () -> Unit) {
    val repository = remember { OfficialBusBookingRepository() }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var studentNo by remember { mutableStateOf<String?>(null) }
    var appointments by remember { mutableStateOf<List<BusBookingJson.Appointment>?>(null) }
    var appointmentError by remember { mutableStateOf<String?>(null) }
    var ridesError by remember { mutableStateOf<String?>(null) }
    var routes by remember { mutableStateOf<List<BusBookingJson.Route>>(emptyList()) }
    var advanceDays by remember { mutableStateOf(2) }
    var selectedRoute by remember { mutableStateOf<BusBookingJson.Route?>(null) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var rides by remember { mutableStateOf<List<BusBookingJson.Ride>?>(null) }
    var ridesReload by remember { mutableStateOf(0) }
    var writing by remember { mutableStateOf(false) }
    var appointmentsLoading by remember { mutableStateOf(false) }
    var appointmentJob by remember { mutableStateOf<Job?>(null) }
    var ridesLoading by remember { mutableStateOf(false) }
    var initializing by remember { mutableStateOf(false) }
    var initializationJob by remember { mutableStateOf<Job?>(null) }
    var pageGeneration by remember { mutableStateOf(0) }
    var pageLoading by remember { mutableStateOf(true) }
    var pageUrl by remember { mutableStateOf("") }
    var pageError by remember { mutableStateOf<String?>(null) }
    var verificationOpen by remember { mutableStateOf(false) }
    var paymentOpen by remember { mutableStateOf(false) }
    var showPaymentPage by remember { mutableStateOf(false) }
    var loginSubmitted by remember { mutableStateOf(false) }
    fun isBusy() = writing || appointmentsLoading || ridesLoading || initializing || pageLoading
    val busy = isBusy()
    var message by remember { mutableStateOf<String?>(null) }
    // 提示语气：成功用主色、失败用错误色（红色会被理解成"出错了"）
    var noticeKind by remember { mutableStateOf(NoticeKind.ERROR) }
    var pendingRide by remember { mutableStateOf<BusBookingJson.Ride?>(null) }
    var cancelTarget by remember { mutableStateOf<BusBookingJson.Appointment?>(null) }
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now() }
    val isCasLogin = NwpuAuthPolicy.isCasPasswordPage(pageUrl)
    val isCasVerification = NwpuAuthPolicy.isOfficialPage(pageUrl) &&
        Uri.parse(pageUrl).host == "uis.nwpu.edu.cn"
    val browserExpanded = !pageLoading && pageError == null &&
        (verificationOpen || (paymentOpen && showPaymentPage && !isCasVerification))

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
        verificationOpen = false
        paymentOpen = false
        showPaymentPage = false
        view.hasPendingCampusPayment = false
        loginSubmitted = false
        message = null
        view.loadUrl(OfficialBusBookingRepository.ENTRY_URL)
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
                appointments = repository.myAppointments(view, no)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                showAppointmentFailure(failure)
            } finally {
                if (generation == pageGeneration) appointmentsLoading = false
            }
        }
    }

    fun onReady(view: WebView) {
        if (initializing || !repository.isReady(view.url)) return
        initializing = true
        appointmentError = null
        val generation = pageGeneration
        initializationJob = scope.launch {
            try {
                val no = repository.studentNo(view) ?: throw OfficialBusBookingRepository.SessionRequiredException()
                appointments = repository.myAppointments(view, no)
                studentNo = no
                view.reportCampusAuthentication()
                val routeQuery = repository.routes(view, no)
                routes = routeQuery.routes
                advanceDays = routeQuery.advanceDays
                selectedRoute = routes.firstOrNull { it.id == selectedRoute?.id } ?: routes.firstOrNull()
                if (noticeKind == NoticeKind.ERROR) message = null
                if (!paymentOpen) verificationOpen = false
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
                        message = "订单已创建，请在“我的预约”中打开学校支付页"
                        noticeKind = NoticeKind.SUCCESS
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
            rides = repository.rides(view, no, selectedDate, route)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (failure is OfficialBusBookingRepository.SessionRequiredException) clearSession()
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
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                when {
                                    pageLoading -> "正在打开校车预约服务…"
                                    initializing -> "正在读取校车预约信息…"
                                    pageError != null -> "校车预约服务未连接"
                                    studentNo != null -> "已连接校车预约服务（$studentNo）"
                                    loginSubmitted && isCasLogin -> "登录请求已提交。如需验证或查看登录结果，请打开学校验证页。"
                                    isCasLogin -> "登录学校账号后即可查询和预约校车"
                                    else -> "请完成学校验证，或重新连接校车预约服务。"
                                },
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (paymentOpen) {
                                TextButton(onClick = ::reconnect, enabled = !writing) { Text("返回预约") }
                            } else if (studentNo == null || pageError != null || (routes.isEmpty() && noticeKind == NoticeKind.ERROR)) {
                                TextButton(onClick = ::reconnect, enabled = !busy) { Text("重新连接") }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        pageError?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        message?.let {
                            Text(
                                (if (noticeKind == NoticeKind.SUCCESS) "✓ " else "") + it,
                                color = when (noticeKind) {
                                    NoticeKind.SUCCESS -> MaterialTheme.colorScheme.primary
                                    NoticeKind.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
                                    NoticeKind.ERROR -> MaterialTheme.colorScheme.error
                                },
                                fontWeight = if (noticeKind == NoticeKind.SUCCESS) FontWeight.Bold else FontWeight.Normal,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (isCasLogin && pageError == null) {
                            NwpuNativeLoginPanel(
                                browser = browser,
                                loading = pageLoading,
                                onSubmitted = { loginSubmitted = true },
                                onError = { message = it; noticeKind = NoticeKind.ERROR },
                                onLoginStarted = { message = null },
                                onVerificationRequested = { verificationOpen = true },
                            )
                        }
                        if (!pageLoading && pageError == null &&
                            (verificationOpen || (studentNo == null && (!paymentOpen || isCasVerification)))
                        ) {
                            TextButton(onClick = { verificationOpen = !verificationOpen }) {
                                Text(if (verificationOpen) "收起学校验证页" else "打开学校验证页")
                            }
                        }
                        if (paymentOpen && !pageLoading && pageError == null && !isCasVerification && !showPaymentPage) {
                            TextButton(onClick = { showPaymentPage = true }) { Text("继续查看学校支付页") }
                        }
                    }
                }

                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("我的预约", style = MaterialTheme.typography.titleMedium)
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
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        "${appointment.departText} · ${appointment.status} · 费用 ${appointment.fee} 元" +
                                            if (!appointment.cancellable && appointment.voidsInMinutes > 0) {
                                                "（剩余 ${appointment.voidsInMinutes} 分钟自动作废）"
                                            } else ""
                                    )
                                    Text(appointment.boardingPoint, style = MaterialTheme.typography.bodySmall)
                                    Row {
                                        if (appointment.cancellable) {
                                            TextButton(onClick = { cancelTarget = appointment }, enabled = !busy && pageError == null && appointmentError == null) { Text("取消预约") }
                                        } else {
                                            TextButton(
                                                enabled = !busy && !paymentOpen && pageError == null,
                                                onClick = {
                                                    val view = browser
                                                    if (view != null && !isBusy() && !paymentOpen) {
                                                        paymentOpen = true
                                                        showPaymentPage = true
                                                        view.hasPendingCampusPayment = true
                                                        view.loadUrl(OfficialBusBookingRepository.ENTRY_URL)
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
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "${ride.departTime} 出发",
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                if (ride.capacity > 0) "余位 ${ride.remaining} / 共 ${ride.capacity} 座" else "学校未返回座位数量",
                                                style = MaterialTheme.typography.bodySmall,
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
            NwpuCampusServiceBrowser(
                serviceKey = SERVICE_KEY_BUS,
                entryUrl = OfficialBusBookingRepository.ENTRY_URL,
                modifier = Modifier.fillMaxWidth().then(
                    if (browserExpanded) Modifier.fillMaxHeight(0.56f) else Modifier.height(1.dp)
                ),
                isServicePage = repository::isReady,
                allowPaymentNavigation = { paymentOpen && showPaymentPage },
                allowSessionRefresh = !busy && pendingRide == null && cancelTarget == null && !verificationOpen && !paymentOpen,
                onBrowser = {
                    browser = it
                    paymentOpen = it.hasPendingCampusPayment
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
                    if (!repository.isReady(url)) {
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

private const val SERVICE_KEY_BUS = "bus"
