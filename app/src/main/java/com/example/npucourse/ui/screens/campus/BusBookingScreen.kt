package com.example.npucourse.ui.screens.campus

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.viewinterop.AndroidView
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.data.repository.OfficialBusBookingRepository
import com.example.npucourse.data.repository.OfficialBusBookingRepository.BookResult
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.campus.BusBookingJson
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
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
    var appointments by remember { mutableStateOf<List<BusBookingJson.Appointment>>(emptyList()) }
    var routes by remember { mutableStateOf<List<BusBookingJson.Route>>(emptyList()) }
    var advanceDays by remember { mutableStateOf(2) }
    var selectedRoute by remember { mutableStateOf<BusBookingJson.Route?>(null) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var rides by remember { mutableStateOf<List<BusBookingJson.Ride>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // 提示语气：成功用主色、失败用错误色（红色会被理解成"出错了"）
    var noticeKind by remember { mutableStateOf(NoticeKind.ERROR) }
    // 官方页只自动收起一次，避免用户登录/付款时页面被中途收缩
    var autoCollapseDone by remember { mutableStateOf(false) }
    var browserExpanded by remember { mutableStateOf(true) }
    var pendingRide by remember { mutableStateOf<BusBookingJson.Ride?>(null) }
    var cancelTarget by remember { mutableStateOf<BusBookingJson.Appointment?>(null) }
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now() }

    fun loadAppointments() {
        val no = studentNo ?: return
        val view = browser ?: return
        busy = true
        scope.launch {
            try {
                appointments = repository.myAppointments(view, no)
                message = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "我的预约查询失败"
                noticeKind = NoticeKind.ERROR
            } finally {
                busy = false
            }
        }
    }

    fun loadRides() {
        val no = studentNo ?: return
        val route = selectedRoute ?: return
        val view = browser ?: return
        busy = true
        rides = null
        scope.launch {
            try {
                rides = repository.rides(view, no, selectedDate, route)
                message = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "班次查询失败"
                noticeKind = NoticeKind.ERROR
            } finally {
                busy = false
            }
        }
    }

    fun onReady(view: WebView) {
        if (!repository.isReady(view.url)) {
            browserExpanded = true
            return
        }
        scope.launch {
            val no = runCatching { repository.studentNo(view) }.getOrNull()
            if (no.isNullOrBlank()) {
                browserExpanded = true
                return@launch
            }
            studentNo = no
            try {
                appointments = repository.myAppointments(view, no)
                val routeQuery = repository.routes(view, no)
                routes = routeQuery.routes
                advanceDays = routeQuery.advanceDays
                if (selectedRoute == null) selectedRoute = routeQuery.routes.firstOrNull()
                // 只自动收起一次：官方页里每次跳转（登录、付款）都会回调 onReady，
                // 若无条件收起，用户正在操作/付款的页面会突然缩成 1dp —— "点着点着东西没了"。
                if (!autoCollapseDone) {
                    autoCollapseDone = true
                    browserExpanded = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "校车服务初始化失败"
                noticeKind = NoticeKind.ERROR
                browserExpanded = true
            }
        }
    }

    fun confirmBooking(ride: BusBookingJson.Ride) {
        val no = studentNo ?: return
        val view = browser ?: return
        pendingRide = null
        busy = true
        scope.launch {
            try {
                when (repository.book(view, no, selectedDate, ride)) {
                    is BookResult.Confirmed -> { message = "预约成功，请按时乘车"; noticeKind = NoticeKind.SUCCESS }
                    is BookResult.Pending -> { message = "订单已提交，请在“我的预约”中确认支付状态"; noticeKind = NoticeKind.SUCCESS }
                    is BookResult.NeedsPayment -> {
                        message = "订单已创建，需要支付；请在下方官方页面完成支付"
                        browserExpanded = true
                    }
                }
                appointments = repository.myAppointments(view, no)
                selectedRoute?.let { route -> rides = repository.rides(view, no, selectedDate, route) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "预约失败"
                noticeKind = NoticeKind.ERROR
            } finally {
                busy = false
            }
        }
    }

    fun confirmCancel(appointment: BusBookingJson.Appointment) {
        val no = studentNo ?: return
        val view = browser ?: return
        cancelTarget = null
        busy = true
        scope.launch {
            try {
                message = repository.cancel(view, no, appointment)
                noticeKind = NoticeKind.SUCCESS
                appointments = repository.myAppointments(view, no)
                selectedRoute?.let { route -> rides = repository.rides(view, no, selectedDate, route) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "取消预约失败"
                noticeKind = NoticeKind.ERROR
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(selectedDate, selectedRoute, studentNo) {
        if (studentNo != null && selectedRoute != null && browser != null) loadRides()
    }

    Box(Modifier.fillMaxSize()) {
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
            LazyColumn(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row {
                            Text(
                                if (studentNo != null) "已连接校车预约服务（$studentNo）" else "校车预约服务（翱翔门户）",
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = {
                                // 只切换显隐，不要顺手重新加载页面：
                                // 用户可能刚刚在页面里登录/付款，重载会把流程打断
                                browserExpanded = !browserExpanded
                            }) { Text(if (browserExpanded) "收起登录页" else "登录页") }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        message?.let {
                            Text(
                                (if (noticeKind == NoticeKind.SUCCESS) "✓ " else "") + it,
                                color = if (noticeKind == NoticeKind.SUCCESS) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                                fontWeight = if (noticeKind == NoticeKind.SUCCESS) FontWeight.Bold else FontWeight.Normal,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("我的预约", style = MaterialTheme.typography.titleMedium)
                            if (appointments.isEmpty()) {
                                Text(
                                    if (studentNo == null) "连接服务后显示" else "暂无预约",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            appointments.forEach { appointment ->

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
                                            TextButton(onClick = { cancelTarget = appointment }, enabled = !busy) { Text("取消预约") }
                                        } else {
                                            TextButton(onClick = {
                                                browserExpanded = true
                                                browser?.loadUrl(OfficialBusBookingRepository.ENTRY_URL)
                                            }) { Text("去支付") }
                                        }
                                    }
                                }
                            }
                            if (studentNo != null) {
                                TextButton(onClick = ::loadAppointments, enabled = !busy) { Text("刷新") }
                            }
                        }
                    }
                }

                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("预约班次", style = MaterialTheme.typography.titleMedium)
                            if (studentNo == null) {
                                Text(
                                    "请先在下方完成登录/验证。预约开放时间以学校为准（每日 11:30 后开放后天车次）。",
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
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    routes.forEach { route ->
                                        FilterChip(
                                            selected = selectedRoute?.id == route.id,
                                            onClick = { selectedRoute = route },
                                            label = { Text(route.name) }
                                        )
                                    }
                                }
                                val currentRides = rides
                                if (currentRides == null) {
                                    Text("正在查询班次…", style = MaterialTheme.typography.bodySmall)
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
                                                ride.departTime,
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                listOfNotNull(
                                                    ride.cutoff.ifBlank { null },
                                                    ride.note.ifBlank { null }
                                                ).joinToString(" · "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (ride.open) {
                                            Button(onClick = { pendingRide = ride }, enabled = !busy) { Text("预约") }
                                        } else {
                                            Text(
                                                "不可预约",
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
        }

        // 官方页面 WebView：常驻（高度可折叠）供登录、验证与支付；折叠时仍保留页面以执行接口请求。
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            BusBookingBrowser(
                url = OfficialBusBookingRepository.ENTRY_URL,
                expanded = browserExpanded,
                onBrowser = { browser = it },
                onLoaded = { view ->
                    CookieManager.getInstance().flush()
                    onReady(view)
                }
            )
        }
    }

    pendingRide?.let { ride ->
        AlertDialog(
            onDismissRequest = { pendingRide = null },
            title = { Text("确认预约") },
            text = {
                Text(
                    "${selectedRoute?.name ?: ""} · ${ride.departTime}\n" +
                        "${selectedDate} 费用 ${selectedRoute?.studentCharge ?: ""} 元，确认提交预约？"
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmBooking(ride) }) { Text("预约") }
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
            confirmButton = { TextButton(onClick = { confirmCancel(appointment) }) { Text("确认取消") } },
            dismissButton = { TextButton(onClick = { cancelTarget = null }) { Text("保留") } }
        )
    }
}

@Composable
private fun BusBookingBrowser(
    url: String,
    expanded: Boolean,
    onBrowser: (WebView?) -> Unit,
    onLoaded: (WebView) -> Unit,
) {
    val height = if (expanded) 420.dp else 1.dp
    Column(Modifier.fillMaxWidth()) {
        // 展开的官方页对新手就是"一张挤在一起的网页"：说清它是什么、要做什么
        if (expanded) {
            Text(
                "这里是学校官方页面：请用学号+密码完成登录，登录成功后本页会自动收起",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        AndroidView(
        factory = { context ->
            // 常驻 WebView 池：校车 CAS 会话跨进程存活，避免重复登录
            val reused = NwpuWebViewPool.peek(SERVICE_KEY_BUS) != null
            NwpuWebViewPool.obtain(context, SERVICE_KEY_BUS, url).also { view ->
                view.webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    }
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        NwpuWebViewPool.shouldInterceptNavigation(view, request)
                    override fun onPageFinished(view: WebView, url: String) {
                        if (view.url != url) return
                        if (NwpuAuthPolicy.isCasPasswordPage(url)) {
                            val guard = context.assets.open("nwpu-login-guard.js").bufferedReader().use { it.readText() }
                            view.evaluateJavascript(guard, null)
                        }
                        CookieManager.getInstance().flush()
                        onLoaded(view)
                    }
                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                        // WAF 挑战会先返回 412 再自动重载；页面状态由 onLoaded 兜底刷新。
                    }
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    }
                    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                        handler.cancel()
                    }
                }
                onBrowser(view)
                // 复用缓存实例时没有新的 onPageFinished：主动补一次，避免会话状态永远不刷新
                if (reused) {
                    view.post {
                        CookieManager.getInstance().flush()
                        onLoaded(view)
                    }
                }
            }
            },
            modifier = Modifier.fillMaxWidth().height(height).heightIn(min = 1.dp),
        )
    }
}

private const val SERVICE_KEY_BUS = "bus"
