package com.example.npucourse.ui.screens.campus

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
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
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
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
    var browser by remember { mutableStateOf<WebView?>(null) }
    var pageReady by remember { mutableStateOf(false) }
    var categories by remember { mutableStateOf<List<IcSpaceJson.Category>>(emptyList()) }
    var selectedKind by remember { mutableStateOf<Long?>(null) }
    var selectedDate by remember { mutableStateOf(LocalDate.now().plusDays(1)) }
    var rooms by remember { mutableStateOf<List<IcSpaceJson.Room>?>(null) }
    var reservations by remember { mutableStateOf<List<IcSpaceJson.Reservation>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var browserExpanded by remember { mutableStateOf(true) }
    var bookingRoom by remember { mutableStateOf<IcSpaceJson.Room?>(null) }
    var cancelTarget by remember { mutableStateOf<IcSpaceJson.Reservation?>(null) }
    var accNo by remember { mutableStateOf<Long?>(null) }
    var idleSummary by remember { mutableStateOf<List<IcSpaceJson.IdleSummary>>(emptyList()) }
    var credit by remember { mutableStateOf<IcSpaceJson.CreditSummary?>(null) }
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now() }

    fun loadAll() {
        val view = browser ?: return
        if (!pageReady) return
        busy = true
        scope.launch {
            try {
                val cats = runCatching { repository.categories(view) }.getOrDefault(categories)
                categories = cats
                accNo = runCatching { repository.accNo(view) }.getOrNull()
                val kind = selectedKind ?: cats.firstOrNull()?.kindId
                if (kind != null) {
                    if (selectedKind == null) selectedKind = kind
                    rooms = repository.rooms(view, kind, selectedDate)
                }
                reservations = runCatching { repository.myReservations(view, today, today.plusDays(7)) }.getOrDefault(emptyList())
                idleSummary = runCatching { repository.idleSummary(view) }.getOrDefault(emptyList())
                credit = runCatching { repository.creditSummary(view) }.getOrNull()
                message = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "研修间数据加载失败"
            } finally {
                busy = false
            }
        }
    }

    fun loadRooms() {
        val kind = selectedKind ?: return
        val view = browser ?: return
        busy = true
        rooms = null
        scope.launch {
            try {
                rooms = repository.rooms(view, kind, selectedDate)
                message = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "房间查询失败"
            } finally {
                busy = false
            }
        }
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
                    TextButton(onClick = { browserExpanded = !browserExpanded }) {
                        Text(if (browserExpanded) "收起页面" else "打开页面")
                    }
                    TextButton(onClick = { loadAll() }) { Text("刷新") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            IcBookingWebViewPane(
                repository = repository,
                expanded = browserExpanded,
                onWebView = { browser = it },
                onReady = {
                    pageReady = true
                    loadAll()
                },
            )
            if (message != null) {
                Text(
                    message!!,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            if (busy) {
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (!browserExpanded) {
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
                    reservations = reservations,
                    idleSummary = idleSummary,
                    credit = credit,
                    onBook = { bookingRoom = it },
                    onCancel = { cancelTarget = it },
                    onReload = { loadAll() },
                    today = today,
                )
            }
        }
    }

    bookingRoom?.let { room ->
        BookingDialog(
            room = room,
            date = selectedDate,
            repository = repository,
            webViewProvider = { browser },
            accNo = accNo,
            onDismiss = { bookingRoom = null },
            onBooked = { outcome ->
                bookingRoom = null
                message = "预约成功：${outcome.roomName} ${outcome.beginTime} ~ ${outcome.endTime}"
                loadAll()
            },
        )
    }

    cancelTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { cancelTarget = null },
            title = { Text("取消预约") },
            text = { Text("确定取消 ${target.roomName} 的预约吗？此操作不可撤销。") },
            confirmButton = {
                Button(
                    onClick = {
                        val view = browser
                        cancelTarget = null
                        if (view != null) {
                            scope.launch {
                                busy = true
                                try {
                                    message = repository.cancel(view, target)
                                    loadAll()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    message = failure.message ?: "取消失败"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    }
                ) { Text("取消预约") }
            },
            dismissButton = { TextButton(onClick = { cancelTarget = null }) { Text("返回") } },
        )
    }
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
    onReload: () -> Unit,
    today: LocalDate,
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text("我的预约（本周）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        }
        if (reservations.isEmpty()) {
            item { Text("暂无预约", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(reservations, key = { it.resvId }) { res ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(10.dp)) {
                        Text(res.roomName, fontWeight = FontWeight.Bold)
                        Text(
                            formatRange(res.beginTimeMillis, res.endTimeMillis) + " · " + res.theme,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            if (res.upcoming) "未开始" else "状态码 ${res.statusBits}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (res.cancellable) {
                            TextButton(onClick = { onCancel(res) }) { Text("取消预约") }
                        }
                    }
                }
            }
        }
        if (idleSummary.isNotEmpty() || credit != null) {
            item {
                Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (idleSummary.isNotEmpty()) {
                            Text("现在哪里有空闲", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Text(
                                idleSummary.joinToString("  ") { s ->
                                    "${shortKindName(s.kindName)} ${s.idle}/${s.total}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (idleSummary.any { it.idle > 0 }) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (credit != null) {
                            Text(
                                "信用分 ${credit.total}" + (if (credit.total < 200) "（偏低，可能影响预约）" else ""),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (credit.total < 200) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        item {
            Text("选择区域", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                categories.forEach { cat ->
                    FilterChip(
                        selected = cat.kindId == selectedKind,
                        onClick = { onSelectKind(cat.kindId) },
                        label = { Text(shortKindName(cat.kindName)) },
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
                        onClick = { onSelectDate(offset) },
                        label = { Text(day.format(DateTimeFormatter.ofPattern("M/d"))) },
                    )
                }
            }
        }
        when {
            rooms == null -> item {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            rooms.isEmpty() -> item {
                Text(
                    "该分类下没有可用房间，或所选日期超出可预约范围",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            }
            else -> items(rooms, key = { it.devId }) { room ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(10.dp)) {
                        Text(room.name, fontWeight = FontWeight.Bold)
                        Text(
                            "${room.labName} · ${room.openStart}~${room.openEnd} · ${room.minUsers}-${room.maxUsers}人" +
                                " · 单次最长 ${formatDuration(room.maxResvMinutes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val dayText = selectedDate.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                        val dayBusy = room.busySlots.filter { it.start.take(10) == dayText }.sortedBy { it.start }
                        if (dayBusy.isEmpty()) {
                            Text(
                                "当日暂无占用",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Text(
                                "已占用 " + dayBusy.joinToString("、") { "${it.start.take(16)}~${it.end.take(16)}" },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Button(onClick = { onBook(room) }, modifier = Modifier.padding(top = 4.dp)) {
                            Text("预约")
                        }
                    }
                }
            }
        }
        item {
            TextButton(onClick = onReload, modifier = Modifier.padding(vertical = 8.dp)) { Text("重新加载") }
        }
    }
}

/** 原生滑块验证码 + 预约确认对话框。 */
@Composable
private fun BookingDialog(
    room: IcSpaceJson.Room,
    date: LocalDate,
    repository: OfficialIcSpaceRepository,
    webViewProvider: () -> WebView?,
    accNo: Long?,
    onDismiss: () -> Unit,
    onBooked: (IcSpaceJson.BookOutcome) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var captcha by remember { mutableStateOf<OfficialIcSpaceRepository.Captcha?>(null) }
    var captchaError by remember { mutableStateOf<String?>(null) }
    var beginTime by remember { mutableStateOf(defaultBegin(room)) }
    var endTime by remember { mutableStateOf(defaultEnd(room)) }
    var theme by remember { mutableStateOf("小组学习") }
    var memo by remember { mutableStateOf("") }
    var sliderX by remember { mutableStateOf(0f) }
    var submitting by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf<String?>(null) }
    val bgBitmap = remember(captcha) { captcha?.decodeBackground() }
    val pieceBitmap = remember(captcha) { captcha?.decodePiece() }
    // 实时冲突检测：与房间已占用时段重叠时禁止提交（本地校验兜底也会再拦一次）
    val conflict = if (isValidTime(beginTime) && isValidTime(endTime)) {
        room.busySlots.firstOrNull { it.overlaps(date.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")), beginTime, endTime) }
    } else null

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

    LaunchedEffect(room) {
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
        title = { Text("预约 ${room.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${date.format(DateTimeFormatter.ofPattern("M月d日"))} · 开放 ${room.openStart}~${room.openEnd} · " +
                        "最短 ${room.minResvMinutes} 分钟 / 最长 ${formatDuration(room.maxResvMinutes)}",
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
                OutlinedTextField(
                    value = theme,
                    onValueChange = { theme = it },
                    label = { Text("预约主题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = memo,
                    onValueChange = { memo = it },
                    label = { Text("备注（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (conflict != null) {
                    Text(
                        "⚠ 所选时段与已有预约冲突（${conflict.start.take(16)}~${conflict.end.take(16)}），提交会被拒绝",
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
                enabled = !submitting && captcha != null && accNo != null && conflict == null,
                onClick = {
                    val view = webViewProvider() ?: return@Button
                    val cap = captcha ?: return@Button
                    val no = accNo ?: return@Button
                    if (!isValidTime(beginTime) || !isValidTime(endTime)) {
                        resultText = "时间格式应为 HH:mm"
                        return@Button
                    }
                    submitting = true
                    resultText = null
                    scope.launch {
                        try {
                            // sliderX 以 310dp 基准轨宽计算，与验证码底图的 310px 坐标系一一对应。
                            val normalized = (sliderX / SLIDER_TRACK_WIDTH).roundToInt().coerceIn(0, 309)
                            val verification = repository.verifyCaptcha(view, cap, normalized)
                            val outcome = repository.book(
                                view = view,
                                room = room,
                                date = date,
                                beginTime = beginTime,
                                endTime = endTime,
                                theme = theme,
                                memo = memo,
                                captchaVerification = verification,
                                accNo = no,
                            )
                            onBooked(outcome)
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

/** 310 基准宽度的滑轨；拖动把拼图块水平移动，对准缺口后由上层提交校验。 */
internal const val SLIDER_TRACK_WIDTH = 310f

@Composable
internal fun SliderCaptcha(
    background: Bitmap,
    piece: Bitmap,
    offsetX: Float,
    onOffsetChange: (Float) -> Unit,
) {
    val trackWidth = SLIDER_TRACK_WIDTH.dp
    val density = LocalDensity.current
    val trackWidthPx = with(density) { trackWidth.toPx() }
    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .background(Color(0xFFF2F3F5), RoundedCornerShape(6.dp))
        ) {
            val imageWidthPx = with(density) { maxWidth.toPx() }
            Image(
                bitmap = background.asImageBitmap(),
                contentDescription = "滑块验证码底图",
                modifier = Modifier.fillMaxWidth(),
            )
            Image(
                bitmap = piece.asImageBitmap(),
                contentDescription = "拼图块",
                modifier = Modifier
                    .fillMaxWidth()
                    .offset { IntOffset((offsetX / trackWidthPx * imageWidthPx).roundToInt(), 0) },
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .height(36.dp)
                .background(Color(0xFFE9ECEF), RoundedCornerShape(18.dp))
                .pointerInput(piece) {
                    detectDragGestures(
                        onDrag = { change, amount ->
                            change.consume()
                            onOffsetChange((offsetX + amount.x).coerceIn(0f, trackWidthPx))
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
                    .offset { IntOffset(offsetX.coerceIn(0f, trackWidthPx).roundToInt(), 0) }
                    .size(width = 44.dp, height = 36.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text("→", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun IcBookingWebViewPane(
    repository: OfficialIcSpaceRepository,
    expanded: Boolean,
    onWebView: (WebView) -> Unit,
    onReady: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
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
                    android.webkit.CookieManager.getInstance().setAcceptCookie(true)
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
                            // WAF 挑战先返回 412 再自动重载，由 onPageFinished 兜底。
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

private fun formatRange(beginMillis: Long, endMillis: Long): String {
    val zone = ZoneId.systemDefault()
    val begin = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(beginMillis), zone)
    val end = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(endMillis), zone)
    val day = DateTimeFormatter.ofPattern("M/d ")
    val time = DateTimeFormatter.ofPattern("HH:mm")
    return begin.format(day) + begin.format(time) + " ~ " + end.format(time)
}

private fun formatDuration(minutes: Int): String =
    if (minutes % 60 == 0) "${minutes / 60}小时" else "${minutes / 60}小时${minutes % 60}分"

private fun shortKindName(name: String): String = name
    .replace("校区", "")
    .replace("研修间", "")
    .replace("（", "(")
    .replace("）", ")")

private fun defaultBegin(room: IcSpaceJson.Room): String {
    val now = LocalTime.now()
    val open = runCatching { LocalTime.parse(room.openStart) }.getOrElse { return "09:00" }
    val step = room.timeIntervalMinutes.coerceAtLeast(1)
    val start = if (now.isBefore(open)) open else now.plusMinutes(30).let {
        // 按 timeInterval 向下取整对齐（官方粒度默认 5 分钟）
        LocalTime.of(it.hour, it.minute / step * step)
    }
    return start.format(DateTimeFormatter.ofPattern("HH:mm"))
}

private fun defaultEnd(room: IcSpaceJson.Room): String {
    val begin = runCatching { LocalTime.parse(defaultBegin(room)) }.getOrElse { return "10:00" }
    val end = begin.plusMinutes(room.maxResvMinutes.coerceAtMost(120).toLong())
    val close = runCatching { LocalTime.parse(room.openEnd) }.getOrElse { return end.format(DateTimeFormatter.ofPattern("HH:mm")) }
    return (if (end.isAfter(close)) close else end).format(DateTimeFormatter.ofPattern("HH:mm"))
}

private fun isValidTime(text: String): Boolean {
    val parts = text.split(":")
    if (parts.size != 2) return false
    val h = parts[0].toIntOrNull() ?: return false
    val m = parts[1].toIntOrNull() ?: return false
    return h in 0..23 && m in 0..59
}
