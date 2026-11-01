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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.npucourse.data.repository.OfficialIcSpaceRepository
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.campus.IcSpaceJson
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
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
    var browser by remember { mutableStateOf<WebView?>(null) }
    var pageReady by remember { mutableStateOf(false) }
    var areas by remember { mutableStateOf<List<IcSpaceJson.SeatArea>>(emptyList()) }
    var selectedArea by remember { mutableStateOf<IcSpaceJson.SeatArea?>(null) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var seats by remember { mutableStateOf<List<IcSpaceJson.Seat>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var browserExpanded by remember { mutableStateOf(true) }
    var bookingSeat by remember { mutableStateOf<IcSpaceJson.Seat?>(null) }
    var accNo by remember { mutableStateOf<Long?>(null) }
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now() }

    fun loadAreas() {
        val view = browser ?: return
        if (!pageReady) return
        busy = true
        scope.launch {
            try {
                areas = repository.seatAreas(view)
                accNo = runCatching { repository.accNo(view) }.getOrNull()
                if (selectedArea == null) selectedArea = areas.firstOrNull { it.remain > 0 } ?: areas.firstOrNull()
                selectedArea?.let { area -> seats = repository.seats(view, area.areaId, selectedDate) }
                message = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "座位数据加载失败"
            } finally {
                busy = false
            }
        }
    }

    fun loadSeats() {
        val area = selectedArea ?: return
        val view = browser ?: return
        busy = true
        seats = null
        scope.launch {
            try {
                seats = repository.seats(view, area.areaId, selectedDate)
                message = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "座位查询失败"
            } finally {
                busy = false
            }
        }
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
                    TextButton(onClick = { browserExpanded = !browserExpanded }) {
                        Text(if (browserExpanded) "收起页面" else "打开页面")
                    }
                    TextButton(onClick = { loadAreas() }) { Text("刷新") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            IcSeatWebViewPane(
                repository = repository,
                expanded = browserExpanded,
                onWebView = { browser = it },
                onReady = {
                    pageReady = true
                    loadAreas()
                },
            )
            if (message != null) {
                Text(
                    message!!,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (!browserExpanded) {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    item {
                        Text("选择区域", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            areas.forEach { area ->
                                FilterChip(
                                    selected = area.areaId == selectedArea?.areaId,
                                    onClick = {
                                        selectedArea = area
                                        loadSeats()
                                    },
                                    label = { Text("${area.name} ${area.remain}/${area.total}") },
                                )
                            }
                        }
                        Text("选择日期", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            (0..6).forEach { offset ->
                                val day = today.plusDays(offset.toLong())
                                FilterChip(
                                    selected = day == selectedDate,
                                    onClick = {
                                        selectedDate = day
                                        loadSeats()
                                    },
                                    label = { Text(day.format(DateTimeFormatter.ofPattern("M/d"))) },
                                )
                            }
                        }
                    }
                    when {
                        seats == null -> item {
                            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        seats!!.isEmpty() -> item {
                            Text(
                                "该区域暂时查不到座位",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 16.dp),
                            )
                        }
                        else -> items(seats!!, key = { it.devId }) { seat ->
                            val dayText = selectedDate.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                            val dayBusy = seat.busySlots.filter { it.start.take(10) == dayText }.sortedBy { it.start }
                            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Column(Modifier.padding(10.dp)) {
                                    Text(seat.name, fontWeight = FontWeight.Bold)
                                    Text(
                                        "${seat.openStart}~${seat.openEnd}" +
                                            (if (seat.maxResvMinutes > 0) " · 单次最长 ${formatSeatDuration(seat.maxResvMinutes)}" else ""),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (dayBusy.isEmpty()) {
                                        Text("当日暂无占用", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    } else {
                                        Text(
                                            "已占用 " + dayBusy.joinToString("、") { "${it.start.take(16)}~${it.end.take(16)}" },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                    Button(onClick = { bookingSeat = seat }, modifier = Modifier.padding(top = 4.dp)) {
                                        Text("预约")
                                    }
                                }
                            }
                        }
                    }
                    item {
                        TextButton(onClick = { loadAreas() }, modifier = Modifier.padding(vertical = 8.dp)) { Text("重新加载") }
                    }
                }
            }
        }
    }

    bookingSeat?.let { seat ->
        SeatBookingDialog(
            seat = seat,
            date = selectedDate,
            repository = repository,
            webViewProvider = { browser },
            accNo = accNo,
            onDismiss = { bookingSeat = null },
            onBooked = { msg ->
                bookingSeat = null
                message = msg
                loadSeats()
            },
        )
    }
}

/** 座位预约对话框：时间输入 + 原生滑块验证码（与研修间一致）。 */
@Composable
private fun SeatBookingDialog(
    seat: IcSpaceJson.Seat,
    date: LocalDate,
    repository: OfficialIcSpaceRepository,
    webViewProvider: () -> WebView?,
    accNo: Long?,
    onDismiss: () -> Unit,
    onBooked: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var captcha by remember { mutableStateOf<OfficialIcSpaceRepository.Captcha?>(null) }
    var captchaError by remember { mutableStateOf<String?>(null) }
    var beginTime by remember { mutableStateOf(defaultSeatBegin(seat)) }
    var endTime by remember { mutableStateOf(defaultSeatEnd(seat)) }
    var sliderX by remember { mutableStateOf(0f) }
    var submitting by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf<String?>(null) }
    val bgBitmap = remember(captcha) { captcha?.decodeBackground() }
    val pieceBitmap = remember(captcha) { captcha?.decodePiece() }
    val conflict = if (isValidSeatTime(beginTime) && isValidSeatTime(endTime)) {
        seat.conflicts(date.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")), beginTime, endTime)
    } else false

    fun refreshCaptcha() {
        val view = webViewProvider() ?: return
        captchaError = null
        scope.launch {
            try {
                sliderX = 0f
                captcha = repository.captcha(view)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                captchaError = failure.message ?: "验证码获取失败"
            }
        }
    }

    LaunchedEffect(seat) {
        val view = webViewProvider() ?: return@LaunchedEffect
        try {
            captcha = repository.captcha(view)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            captchaError = failure.message ?: "验证码获取失败"
        }
    }

    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        title = { Text("预约座位 ${seat.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${date.format(DateTimeFormatter.ofPattern("M月d日"))} · 开放 ${seat.openStart}~${seat.openEnd}" +
                        (if (seat.maxResvMinutes > 0) " · 最长 ${formatSeatDuration(seat.maxResvMinutes)}" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = beginTime,
                    onValueChange = { beginTime = it },
                    label = { Text("开始时间 (HH:mm)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = endTime,
                    onValueChange = { endTime = it },
                    label = { Text("结束时间 (HH:mm)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (conflict) {
                    Text(
                        "⚠ 所选时段与已有预约冲突，请调整时间",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                when {
                    captchaError != null -> {
                        Text(captchaError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { refreshCaptcha() }) { Text("重新获取验证码") }
                    }
                    captcha == null || bgBitmap == null || pieceBitmap == null -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("  正在加载滑块验证…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    else -> SliderCaptcha(
                        background = bgBitmap,
                        piece = pieceBitmap,
                        offsetX = sliderX,
                        onOffsetChange = { sliderX = it },
                    )
                }
                if (resultText != null) {
                    Text(resultText!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { refreshCaptcha() }) { Text("换一张重试") }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !submitting && captcha != null && accNo != null && !conflict,
                onClick = {
                    val view = webViewProvider() ?: return@Button
                    val cap = captcha ?: return@Button
                    val no = accNo ?: return@Button
                    if (!isValidSeatTime(beginTime) || !isValidSeatTime(endTime)) {
                        resultText = "时间格式应为 HH:mm"
                        return@Button
                    }
                    submitting = true
                    resultText = null
                    scope.launch {
                        try {
                            val normalized = (sliderX / SLIDER_TRACK_WIDTH).roundToInt().coerceIn(0, 309)
                            val verification = repository.verifyCaptcha(view, cap, normalized)
                            val msg = repository.bookSeat(
                                view = view,
                                seat = seat,
                                date = date,
                                beginTime = beginTime,
                                endTime = endTime,
                                captchaVerification = verification,
                                accNo = no,
                            )
                            onBooked(msg)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            resultText = failure.message ?: "预约失败"
                        } finally {
                            submitting = false
                        }
                    }
                }
            ) {
                if (submitting) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("  提交中")
                } else {
                    Text("提交预约")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting) { Text("取消") }
        },
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun IcSeatWebViewPane(
    repository: OfficialIcSpaceRepository,
    expanded: Boolean,
    onWebView: (WebView) -> Unit,
    onReady: () -> Unit,
) {
    val context = LocalContext.current
    Box(
        Modifier
            .fillMaxWidth()
            .height(if (expanded) 300.dp else 1.dp)
    ) {
        AndroidView(
            factory = {
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.javaScriptCanOpenWindowsAutomatically = true
                    settings.setSupportMultipleWindows(true)
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.saveFormData = false
                    CookieManager.getInstance().setAcceptCookie(true)
                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {}

                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                            request.isForMainFrame && !NwpuAuthPolicy.isOfficialPage(request.url.toString())

                        override fun onPageFinished(view: WebView, url: String) {
                            if (view.url != url) return
                            if (NwpuAuthPolicy.isCasPasswordPage(url)) {
                                val guard = context.assets.open("nwpu-login-guard.js").bufferedReader().use { it.readText() }
                                view.evaluateJavascript(guard, null)
                            }
                            if (repository.isReady(url)) {
                                onReady()
                            }
                        }

                        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                            // WAF 挑战先 412 再自动重载，由 onPageFinished 兜底。
                        }

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {}

                        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                            handler.cancel()
                        }
                    }
                    loadUrl(OfficialIcSpaceRepository.ENTRY_URL)
                    onWebView(this)
                }
            },
            update = { },
            modifier = Modifier.fillMaxSize(),
            onRelease = { view ->
                view.stopLoading()
                view.webViewClient = WebViewClient()
                view.destroy()
            },
        )
    }
}

private fun formatSeatDuration(minutes: Int): String =
    if (minutes % 60 == 0) "${minutes / 60}小时" else "${minutes / 60}小时${minutes % 60}分"

private fun defaultSeatBegin(seat: IcSpaceJson.Seat): String {
    val now = LocalTime.now()
    val open = runCatching { LocalTime.parse(seat.openStart) }.getOrElse { return "09:00" }
    val step = seat.timeIntervalMinutes.coerceAtLeast(1)
    val start = if (now.isBefore(open)) open else now.plusMinutes(30).let {
        LocalTime.of(it.hour, it.minute / step * step)
    }
    return start.format(DateTimeFormatter.ofPattern("HH:mm"))
}

private fun defaultSeatEnd(seat: IcSpaceJson.Seat): String {
    val begin = runCatching { LocalTime.parse(defaultSeatBegin(seat)) }.getOrElse { return "10:00" }
    val cap = if (seat.maxResvMinutes > 0) seat.maxResvMinutes else 120
    val end = begin.plusMinutes(cap.coerceAtMost(240).toLong())
    val close = runCatching { LocalTime.parse(seat.openEnd) }.getOrElse { return end.format(DateTimeFormatter.ofPattern("HH:mm")) }
    return (if (end.isAfter(close)) close else end).format(DateTimeFormatter.ofPattern("HH:mm"))
}

private fun isValidSeatTime(text: String): Boolean {
    val parts = text.split(":")
    if (parts.size != 2) return false
    val h = parts[0].toIntOrNull() ?: return false
    val m = parts[1].toIntOrNull() ?: return false
    return h in 0..23 && m in 0..59
}
