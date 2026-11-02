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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.ui.screens.importer.NwpuNativeLoginPanel
import com.example.npucourse.data.repository.OfficialIcSpaceRepository
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.campus.IcSpaceJson
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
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
    // 提示语气：成功用主色、失败用错误色（红色会被理解成"出错了"）
    var noticeKind by remember { mutableStateOf(NoticeKind.ERROR) }
    // 官方页仅作登录/会话载体：默认收起 1dp 常驻后台，主界面用原生 UI
    var browserExpanded by remember { mutableStateOf(false) }
    var needsLogin by remember { mutableStateOf(false) }
    // onReady 会被 factory 回调与 onPageFinished 双触发；首次加载只允许跑一次
    var loadStarted by remember { mutableStateOf(false) }
    // 自动跳 CAS 的次数上限：accNo 读取受 Vue 初始化时序影响，不能无限重试
    var autoLoginAttempts by remember { mutableStateOf(0) }
    // 隐藏 WebView 里是否已加载过官方登录页
    var casLoaded by remember { mutableStateOf(false) }
    var bookingSeat by remember { mutableStateOf<IcSpaceJson.Seat?>(null) }
    var accNo by remember { mutableStateOf<Long?>(null) }
    // 原生表单提交登录的时刻：15 秒没回跳就转失败态，不把"已提交"当成功
    var loginSubmittedAt by remember { mutableStateOf(0L) }
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")) }
    val appContext = LocalContext.current
    val webCapability = remember { NwpuWebViewPool.probe(appContext) }

    if (webCapability !is NwpuWebViewPool.WebCapability.Ready) {
        WebCapabilityBlocker(capability = webCapability, onBack = onBack)
        return
    }

    LaunchedEffect(needsLogin, loginSubmittedAt) {
        if (!needsLogin || loginSubmittedAt == 0L) return@LaunchedEffect
        delay(15_000)
        if (needsLogin) {
            message = "登录没有成功：可能密码不对、需要验证码，或学校服务暂时不可用。" +
                "请点下方「需要验证码？」打开学校页面看具体提示，然后再回来。"
            noticeKind = NoticeKind.ERROR
            loginSubmittedAt = 0L
        }
    }

    fun loadAreas() {
        val view = browser ?: return
        if (!pageReady) return
        busy = true
        scope.launch {
            try {
                areas = repository.seatAreas(view)
                accNo = runCatching { repository.accNo(view) }.getOrNull()
                if (accNo == null) {
                    // accNo 为空可能是真的未登录，也可能只是 Vue 还没拉完 /auth/userInfo：
                    // 先等一拍重读一次，仍为空才判定未登录并跳 CAS（避免 CAS 死循环）
                    delay(1500)
                    accNo = runCatching { repository.accNo(view) }.getOrNull()
                }
                needsLogin = accNo == null
                if (accNo == null) {
                    // 未登录：官方登录页只加载到隐藏的 WebView 里（会话载体），
                    // 界面上给原生账号密码表单，用户不必在网页里打字。
                    if (!casLoaded) {
                        casLoaded = true
                        runCatching { repository.casLoginUrl(view) }.onSuccess { view.loadUrl(it) }
                    }
                    return@launch
                }
                casLoaded = false
                autoLoginAttempts = 0
                loginSubmittedAt = 0L
                if (selectedArea == null) selectedArea = areas.firstOrNull { it.remain > 0 } ?: areas.firstOrNull()
                selectedArea?.let { area -> seats = repository.seats(view, area.areaId, selectedDate) }
                // 成功提示保留；只有非成功提示才被新的成功加载清掉
                if (noticeKind != NoticeKind.SUCCESS) message = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "座位数据加载失败"
                noticeKind = NoticeKind.ERROR
                // 不把 seats 落成空列表：那会让列表同时显示错误和"查不到座位"（自相矛盾）
            } finally {
                busy = false
            }
        }
    }

    fun loadSeats(keepNotice: Boolean = false) {
        val area = selectedArea ?: return
        val view = browser ?: return
        busy = true
        seats = null
        scope.launch {
            try {
                seats = repository.seats(view, area.areaId, selectedDate)
                if (!keepNotice) message = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "座位查询失败"
                noticeKind = NoticeKind.ERROR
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
                        Text(if (browserExpanded) "收起登录页" else "登录页")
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
                    if (!loadStarted) {
                        loadStarted = true
                        loadAreas()
                    }
                },
                onLoginDetected = {
                    // CAS 回跳完成 → 自动收起官方页；稍等 Vue 初始化后再刷新原生 UI
                    needsLogin = false
                    browserExpanded = false
                    scope.launch {
                        delay(2500)
                        loadAreas()
                    }
                },
                isAwaitingLogin = { needsLogin },
            )
            if (message != null) {
                // 报错旁边就要有出路：不要把"重新加载"放到列表最底部
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        (if (noticeKind == NoticeKind.SUCCESS) "✓ " else "") + message!!,
                        color = if (noticeKind == NoticeKind.SUCCESS) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (noticeKind == NoticeKind.SUCCESS) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.weight(1f),
                    )
                    if (noticeKind != NoticeKind.SUCCESS && !busy) {
                        TextButton(onClick = { autoLoginAttempts = 0; loadAreas() }) { Text("重试") }
                    }
                }
            }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (!browserExpanded) {
                if (needsLogin) {
                    // 未登录卡片：点按钮 → WebView 跳 authcenter CAS，登录一次后回跳并自动重载
                    Card(
                        Modifier.fillMaxWidth().padding(16.dp),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("登录学校账号后即可预约", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "账号密码只会提交到学校官方登录页，本应用不保存明文；登录一次后本机长期保持。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            NwpuNativeLoginPanel(
                                browser = browser,
                                loading = false,
                                onSubmitted = {
                                    loginSubmittedAt = System.currentTimeMillis()
                                    message = "已提交登录，最多等 15 秒…"
                                    noticeKind = NoticeKind.PENDING
                                },
                                onError = {
                                    message = it
                                    noticeKind = NoticeKind.ERROR
                                },
                                onLoginStarted = {},
                            )
                            TextButton(onClick = {
                                val view = browser ?: return@TextButton
                                browserExpanded = true
                                scope.launch {
                                    runCatching { repository.casLoginUrl(view) }.onSuccess { view.loadUrl(it) }
                                        .onFailure { message = it.message ?: "登录页打开失败"; noticeKind = NoticeKind.ERROR }
                                }
                            }) { Text("需要验证码？打开学校登录页手动登录") }
                        }
                    }
                }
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
                        seats == null && message != null -> item {
                            // 请求失败时不要落到"该区域查不到座位"（那是假话）
                            Text(
                                "座位没有加载出来，可点上方“重试”再试一次",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                        seats == null -> item {
                            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator()
                                    Text(
                                        "正在读取座位…（首次使用需要先完成学校登录）",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 10.dp),
                                    )
                                }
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
                                            "已占用 " + dayBusy.joinToString("、") { slotText(it.start, it.end) },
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
                // 服务端 message 可能已带"预约成功"，避免拼成"预约成功：预约成功…"
                message = if (msg.contains("成功")) msg else "预约成功：$msg"
                noticeKind = NoticeKind.SUCCESS
                loadSeats(keepNotice = true)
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
    // 只有用户真正手指拖动过滑块才算"以用户位置为准"（自动吸附不算，否则会把自己算的位置当用户判断）
    var userAdjusted by remember { mutableStateOf(false) }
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
        resultText = null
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
            // 大字体/小屏/横屏下必须可滚动，否则滑块和"提交预约"会被裁到屏幕外
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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
                    isError = beginTime.isNotBlank() && !isValidSeatTime(beginTime),
                    supportingText = {
                        if (beginTime.isNotBlank() && !isValidSeatTime(beginTime)) {
                            Text("请按 24 小时制填写，例如 09:00")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = endTime,
                    onValueChange = { endTime = it },
                    label = { Text("结束时间 (HH:mm)") },
                    singleLine = true,
                    isError = endTime.isNotBlank() && !isValidSeatTime(endTime),
                    supportingText = {
                        if (endTime.isNotBlank() && !isValidSeatTime(endTime)) {
                            Text("请按 24 小时制填写，例如 11:00")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (conflict) {
                    Text(
                        "⚠ 所选时段与已有预约冲突，请参考上方“已占用”时段换个时间",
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
                        onOffsetChange = { sliderX = it; userAdjusted = true },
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
                            // 校验顺序（缺一不可，否则会出现"拖对了却提示验证失败"）：
                            // 1) 用户拖动过 → 以用户对准的位置提交，不覆盖用户的判断；
                            // 2) 用户没拖 → 本地识图自动对准，并把拼图块"吸"到缺口位置，让用户看得见；
                            // 3) 失败需换一张图重来时，坐标必须按新图重算（每张图缺口位置不同）。
                            var verification: String? = null
                            var lastError: Exception? = null
                            val dragged = sliderX.roundToInt().coerceIn(0, 309)
                            val userDragged = userAdjusted && sliderX >= 8f
                            val maxAttempts = if (userDragged) 1 else 2
                            for (attempt in 0 until maxAttempts) {
                                val sheet = if (attempt == 0) {
                                    cap
                                } else {
                                    runCatching { repository.captcha(view) }.getOrNull() ?: break
                                }
                                if (attempt > 0) {
                                    // 换图后同步刷新界面上的底图，避免"显示的图"和"校验的图"不一致
                                    captcha = sheet
                                    sliderX = 0f
                                    userAdjusted = false
                                }
                                val gapX = if (attempt == 0 && userDragged) {
                                    dragged
                                } else {
                                    runCatching { sheet.detectGapX() }.getOrDefault(dragged)
                                        .also { sliderX = it.toFloat(); userAdjusted = false } // 吸附到缺口，过程可见（不算用户拖动）
                                }
                                try {
                                    verification = repository.verifyCaptcha(view, sheet, gapX)
                                    break
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    lastError = failure
                                }
                            }
                            val v = verification ?: throw lastError
                                ?: IcSpaceJson.IcSpaceException("滑块验证失败，请重新拖动后再试")
                            val msg = repository.bookSeat(
                                view = view,
                                seat = seat,
                                date = date,
                                beginTime = beginTime,
                                endTime = endTime,
                                captchaVerification = v,
                                accNo = no,
                            )
                            onBooked(msg)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            resultText = failure.message ?: "预约失败"
                            // 失败后清掉"用户已对准"的标记：下一次点提交重新识图，
                            // 不能拿上一次失败的坐标去校验新的一张验证码
                            sliderX = 0f
                            userAdjusted = false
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

@Composable
private fun IcSeatWebViewPane(
    repository: OfficialIcSpaceRepository,
    expanded: Boolean,
    onWebView: (WebView) -> Unit,
    onReady: () -> Unit,
    onLoginDetected: () -> Unit = {},
    isAwaitingLogin: () -> Boolean = { false },
) {
    val context = LocalContext.current
    var onWebVpn by remember { mutableStateOf(false) }
    // 检测 CAS 回跳：登录链完成后回到 ic 域名即回调登录完成
    fun checkLoggedIn(view: WebView, url: String) {
        if (isAwaitingLogin() && repository.isReady(url)) {
            onLoginDetected()
        }
    }
    Column(Modifier.fillMaxWidth()) {
        // 展开时给一句人话引导：普通用户看到一张缩小网页会完全不知道要做什么
        if (expanded) {
            Text(
                "① 在下方页面用学号+密码完成学校统一认证　② 登录成功后本页会自动收起",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (expanded) 300.dp else 1.dp)
        ) {
        // 常驻 WebView 池：与研修间共享 ic 登录态（Cookie 全局生效）
        AndroidView(
            factory = {
                // 校外网络被 ic 网关拦截时自动切学校 WebVPN 包裹域名
                fun handlePage(view: WebView, url: String) {
                    if (!onWebVpn && view.title?.contains("资源访问提示") == true) {
                        onWebVpn = true
                        view.loadUrl(OfficialIcSpaceRepository.WEBVPN_ENTRY_URL)
                        return
                    }
                    checkLoggedIn(view, url)
                    if (repository.isReady(url)) {
                        onReady()
                    }
                }
                val reused = NwpuWebViewPool.peek(SERVICE_KEY_SEAT) != null
                NwpuWebViewPool.obtain(context, SERVICE_KEY_SEAT, OfficialIcSpaceRepository.ENTRY_URL, desktopUserAgent = true).also { view ->
                    view.webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {}

                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                            NwpuWebViewPool.shouldInterceptNavigation(view, request)

                        override fun onPageFinished(view: WebView, url: String) {
                            if (view.url != url) return
                            if (NwpuAuthPolicy.isCasPasswordPage(url)) {
                                val guard = context.assets.open("nwpu-login-guard.js").bufferedReader().use { it.readText() }
                                view.evaluateJavascript(guard, null)
                            }
                            // 登录态落盘：本屏幕覆盖了池自带的 client，flush 要自己做
                            android.webkit.CookieManager.getInstance().flush()
                            handlePage(view, url)
                        }

                        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                            // WAF 挑战先 412 再自动重载，由 onPageFinished 兜底。
                        }

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {}

                        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                            handler.cancel()
                        }
                    }
                    onWebView(view)
                    // 复用池中实例时不会再有新的 onPageFinished：
                    // 必须主动探测一次，否则 pageReady 永远 false，"刷新"也会被 return 掉（等于死屏）
                    if (reused) {
                        view.post {
                            val current = view.url.orEmpty()
                            if (repository.isReady(current)) {
                                onReady()
                            } else {
                                view.loadUrl(OfficialIcSpaceRepository.ENTRY_URL)
                            }
                        }
                    }
                }
            },
            update = { },
            modifier = Modifier.fillMaxSize(),
        )
        }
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
