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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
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
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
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
    // 提示语气：成功用主色、失败用错误色。之前统一红色，导致"预约成功"看起来像报错。
    var noticeKind by remember { mutableStateOf(NoticeKind.ERROR) }
    // 官方页仅作登录/会话载体：默认收起 1dp 常驻后台，主界面用原生 UI
    var browserExpanded by remember { mutableStateOf(false) }
    var needsLogin by remember { mutableStateOf(false) }
    // onReady 会被 factory 回调与 onPageFinished 双触发；loadAll 只允许跑一次，防止重复请求触发 ic 限流
    var loadStarted by remember { mutableStateOf(false) }
    // 自动跳 CAS 的次数上限：accNo 读取受 Vue 初始化时序影响，不能无限重试
    var autoLoginAttempts by remember { mutableStateOf(0) }
    // 隐藏的 WebView 里是否已经加载过官方登录页（避免每次刷新都重跳 CAS）
    var casLoaded by remember { mutableStateOf(false) }
    // 原生表单提交登录的时刻：15 秒还没回跳到 ic 域就转失败态，
    // 绝不能把"已提交"一直显示成绿色成功（用户会以为登录成功、只是没数据）
    var loginSubmittedAt by remember { mutableStateOf(0L) }
    // 我的预约是否成功加载过（false 时不能显示"暂无预约"，那是假话）
    var reservationsOk by remember { mutableStateOf(true) }
    // 预约记录最近一次成功刷新的时间（失败保留旧数据时用户必须能看出来）
    var updatedAt by remember { mutableStateOf(java.time.LocalDateTime.now()) }
    var bookingRoom by remember { mutableStateOf<IcSpaceJson.Room?>(null) }
    var cancelTarget by remember { mutableStateOf<IcSpaceJson.Reservation?>(null) }
    // 信用分明细弹窗
    var creditDetailOpen by remember { mutableStateOf(false) }
    var creditRecords by remember { mutableStateOf<List<IcSpaceJson.CreditRecord>?>(null) }
    var creditDetailError by remember { mutableStateOf<String?>(null) }
    var accNo by remember { mutableStateOf<Long?>(null) }
    var idleSummary by remember { mutableStateOf<List<IcSpaceJson.IdleSummary>>(emptyList()) }
    var credit by remember { mutableStateOf<IcSpaceJson.CreditSummary?>(null) }
    val scope = rememberCoroutineScope()
    // 预约日期固定按学校所在时区算：手机时区/时间被改过时，"明天"会错一天
    val today = remember { LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")) }
    val appContext = androidx.compose.ui.platform.LocalContext.current
    val webCapability = remember { NwpuWebViewPool.probe(appContext) }

    // 网页组件不可用/内核过老时，所有在线服务都会静默失败 —— 提前拦住并说清楚
    if (webCapability !is NwpuWebViewPool.WebCapability.Ready) {
        WebCapabilityBlocker(capability = webCapability, onBack = onBack)
        return
    }

    fun loadAll() {
        val view = browser ?: return
        if (!pageReady) return
        busy = true
        scope.launch {
            try {
                val cats = runCatching { repository.categories(view) }.getOrDefault(categories)
                categories = cats
                accNo = runCatching { repository.accNo(view) }.getOrNull()
                if (accNo == null) {
                    // accNo 为空可能是真的未登录，也可能只是 Vue 还没拉完 /auth/userInfo：
                    // 先等一拍重读一次，仍为空才判定未登录并跳 CAS（避免 CAS 死循环）
                    delay(1500)
                    accNo = runCatching { repository.accNo(view) }.getOrNull()
                }
                needsLogin = accNo == null
                if (accNo == null) {
                    // 未登录：把官方登录页加载到**隐藏的** WebView 里（只作会话载体），
                    // 界面上给原生账号密码表单，用户不必在官方页面里打字。
                    if (!casLoaded) {
                        casLoaded = true
                        runCatching { repository.casLoginUrl(view) }.onSuccess { view.loadUrl(it) }
                    }
                    return@launch
                }
                casLoaded = false
                autoLoginAttempts = 0
                loginSubmittedAt = 0L
                val kind = selectedKind ?: cats.firstOrNull()?.kindId
                if (kind != null) {
                    if (selectedKind == null) selectedKind = kind
                    rooms = repository.rooms(view, kind, selectedDate)
                }
                // 查询失败时**保留旧数据**并记下失败标记：
                // 之前用 getOrDefault(emptyList())，限流一次就会把"我的预约"显示成"暂无预约"，
                // 学生会以为没约上 → 重复预约 → 违约扣信用分。
                runCatching { repository.myReservations(view, today, today.plusDays(7)) }
                    .onSuccess { reservations = it; reservationsOk = true; updatedAt = java.time.LocalDateTime.now() }
                    .onFailure { reservationsOk = false }
                busy = false
                // ic 对同一接口"短窗 2 次"就限流。首屏只保留预约记录（与安全相关），
                // 空闲概览/信用分属于锦上添花，错开 3 秒再取，失败完全不影响主流程。
                scope.launch {
                    delay(3_000)
                    runCatching { repository.idleSummary(view) }.onSuccess { idleSummary = it }
                    delay(1_200)
                    runCatching { repository.creditSummary(view) }.onSuccess { credit = it }
                }
                // 成功提示（预约成功/取消成功）保留在屏幕上；只有加载类错误才被新一次成功清除
                if (noticeKind != NoticeKind.SUCCESS) message = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "研修间数据加载失败"
                noticeKind = NoticeKind.ERROR
                // 不把 rooms 落成空列表：那会让列表同时显示错误和"没有可用房间"（自相矛盾）
            } finally {
                busy = false
            }
        }
    }

    fun loadCreditRecords() {
        val view = browser ?: return
        creditRecords = null
        creditDetailError = null
        scope.launch {
            try {
                creditRecords = repository.creditRecords(view)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                creditDetailError = failure.message ?: "信用分记录加载失败"
            }
        }
    }

    // 提交登录后的兜底计时：15 秒还没拿到 accNo 就明确告诉用户"没成功"，
    // 并指向官方页（密码错误/验证码/账号锁定只有学校页面会说清楚）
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
                noticeKind = NoticeKind.ERROR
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
                        Text(if (browserExpanded) "收起登录页" else "登录页")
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
                    if (!loadStarted) {
                        loadStarted = true
                        loadAll()
                    }
                },
                onLoginDetected = {
                    // CAS 回跳完成 → 自动收起官方页；稍等 Vue 初始化后再刷新原生 UI
                    needsLogin = false
                    browserExpanded = false
                    scope.launch {
                        delay(2500)
                        loadAll()
                    }
                },
                isAwaitingLogin = { needsLogin },
            )
            if (message != null) {
                // 报错旁边就要有出路：之前"重新加载"在列表最底部，用户得滚到底才找得到
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        (if (noticeKind == NoticeKind.SUCCESS) "✓ " else "") + message!!,
                        // 三种语气：成功=主色、进行中=次要色（不要伪装成成功）、失败=错误色
                        color = when (noticeKind) {
                            NoticeKind.SUCCESS -> MaterialTheme.colorScheme.primary
                            NoticeKind.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
                            NoticeKind.ERROR -> MaterialTheme.colorScheme.error
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (noticeKind == NoticeKind.SUCCESS) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.weight(1f),
                    )
                    if (noticeKind == NoticeKind.ERROR && !busy) {
                        TextButton(onClick = { autoLoginAttempts = 0; loadAll() }) { Text("重试") }
                    }
                }
            }
            if (busy) {
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (!browserExpanded) {
                if (needsLogin) {
                    // 登录卡片：账号密码在本应用里填，注入学校官方登录页提交；
                    // 官方页只作为隐藏的会话载体，用户不必在网页里打字。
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
                                // 需要图形验证码 / 双因素 / 换账号时，把官方页展开手动处理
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
                    onOpenCreditDetail = { creditDetailOpen = true; loadCreditRecords() },
                    today = today,
                    loadFailed = message != null,
                    reservationsOk = reservationsOk,
                    updatedAt = updatedAt,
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
                noticeKind = NoticeKind.SUCCESS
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
                    onClick = {
                        val view = browser
                        cancelTarget = null
                        if (view != null) {
                            scope.launch {
                                busy = true
                                try {
                                    message = repository.cancel(view, target)
                                    noticeKind = NoticeKind.SUCCESS
                                    loadAll()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    message = failure.message ?: "取消失败"
                                    noticeKind = NoticeKind.ERROR
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    }
                ) { Text("确认取消") }
            },
            dismissButton = { TextButton(onClick = { cancelTarget = null }) { Text("保留预约") } },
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
                        modifier = Modifier.padding(bottom = 8.dp),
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
                                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                        Text(
                                            "${rec.kind}　-${rec.change} 分",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                        Text(
                                            "${formatCreditTime(rec.atMillis)}" +
                                                if (rec.location.isNotBlank()) " · ${rec.location}" else "" +
                                                    if (rec.memo.isNotBlank()) " · ${rec.memo}" else "",
                                            style = MaterialTheme.typography.labelSmall,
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
    onOpenCreditDetail: () -> Unit,
    today: LocalDate,
    loadFailed: Boolean,
    reservationsOk: Boolean,
    updatedAt: java.time.LocalDateTime,
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("我的预约（本周）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (reservationsOk) {
                    // 用户需要知道数据是"刚才刷的"还是"上次的"（尤其失败保留旧数据之后）
                    Text(
                        "更新于 " + updatedAt.format(DateTimeFormatter.ofPattern("HH:mm")),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (reservations.isEmpty()) {
            item {
                Text(
                    if (reservationsOk) {
                        "暂无预约"
                    } else {
                        // 查询失败不等于没有预约：说清楚，避免用户重复预约被判违约
                        "预约记录这次没加载出来（不代表没有预约），请点上方「重试」"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (reservationsOk) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
            }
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
                            // 不要暴露内部状态位（"状态码 16"没人看得懂，而 16 正是"违约"）
                            statusLabel(res),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (res.breached) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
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
            rooms == null && loadFailed -> item {
                // 请求失败时不要落到"该分类下没有房间"（那是假话），明确说加载失败
                Text(
                    "房间没有加载出来，可点上方“重试”再试一次",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
            rooms == null -> item {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Text(
                            "正在读取房间…（首次使用需要先完成学校登录）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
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
                                "已占用 " + dayBusy.joinToString("、") { slotText(it.start, it.end) },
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
    // 只有用户真正手指拖动过滑块才算"以用户位置为准"（自动吸附不算，否则会把自己算的位置当用户判断）
    var userAdjusted by remember { mutableStateOf(false) }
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
            // 大字体/小屏/横屏下内容会超出对话框高度：必须可滚动，否则滑块和"提交预约"
            // 会被裁到屏幕外，用户根本提交不了
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "${date.format(DateTimeFormatter.ofPattern("M月d日"))} · 开放 ${room.openStart}~${room.openEnd} · " +
                        "最短 ${room.minResvMinutes} 分钟 / 最长 ${formatDuration(room.maxResvMinutes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // 房间人数限制是硬规则（不满足会被判违约、扣信用分），
                // 本表单只能按 1 人提交，所以人数下限 >1 的房间在这里直接拦下，避免用户白交违约金
                if (room.maxUsers > 0) {
                    Text(
                        when {
                            !room.rulesKnown ->
                                "学校没有返回这个房间的人数规则（可能接口已调整），为避免违约请到学校官网预约"
                            room.minUsers > 1 ->
                                "该房间需 ${room.minUsers}-${room.maxUsers} 人同时预约，本应用暂不支持多人预约，" +
                                    "请用下方“登录页”进入学校官网预约"
                            else ->
                                "该房间限 ${room.minUsers}-${room.maxUsers} 人，本表单按 1 人提交"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (room.minUsers > 1 || !room.rulesKnown) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                OutlinedTextField(
                    value = beginTime,
                    onValueChange = { beginTime = it },
                    label = { Text("开始时间 (HH:mm)") },
                    singleLine = true,
                    isError = beginTime.isNotBlank() && !isValidTime(beginTime),
                    supportingText = {
                        if (beginTime.isNotBlank() && !isValidTime(beginTime)) {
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
                    isError = endTime.isNotBlank() && !isValidTime(endTime),
                    supportingText = {
                        if (endTime.isNotBlank() && !isValidTime(endTime)) {
                            Text("请按 24 小时制填写，例如 11:00")
                        }
                    },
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
                        "⚠ 与已有预约 ${slotText(conflict.start, conflict.end)} 冲突，请换个时间",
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
                // minUsers>1 的房间必须多人；规则未知（学校改接口）时也不能放行 —— 两者都可能造成违约
                enabled = !submitting && captcha != null && accNo != null && conflict == null &&
                    room.minUsers <= 1 && room.rulesKnown,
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
                            val outcome = repository.book(
                                view = view,
                                room = room,
                                date = date,
                                beginTime = beginTime,
                                endTime = endTime,
                                theme = theme,
                                memo = memo,
                                captchaVerification = v,
                                accNo = no,
                            )
                            onBooked(outcome)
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

/** 310 基准宽度的滑轨；拖动把拼图块水平移动，对准缺口后由上层提交校验。 */
internal const val SLIDER_TRACK_WIDTH = 310f

@Composable
internal fun SliderCaptcha(
    background: Bitmap,
    piece: Bitmap,
    offsetX: Float,
    onOffsetChange: (Float) -> Unit,
) {
    // 底图 310x155 与滑轨都按同一宽度渲染；拖动距离按 310/轨宽px 换算成基准坐标。
    // 拼图块 PNG(47x155) 按底图同比例缩放（显示宽 = 47/310 × 底图显示宽），offsetX 为 310 基准坐标。
    val density = LocalDensity.current
    // 拖动手势的实时偏移：必须用 remember 挂在本次组合上（不能做成全局单例，
    // 否则同屏两个滑块/预览会互相踩状态）
    val currentOffsetRef = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var trackWidthPx by remember { mutableStateOf(1f) }
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(Color(0xFFF2F3F5), RoundedCornerShape(6.dp))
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
                .padding(top = 8.dp)
                .height(36.dp)
                .background(Color(0xFFE9ECEF), RoundedCornerShape(18.dp))
                // 拖动直接累计到基准坐标(0..310): amount.x(px) × 310/轨宽px
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = {
                            currentOffsetRef.value = offsetX
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            val scale = SLIDER_TRACK_WIDTH / size.width.toFloat().coerceAtLeast(1f)
                            val next = (currentOffsetRef.value + amount.x * scale).coerceIn(0f, SLIDER_TRACK_WIDTH)
                            currentOffsetRef.value = next
                            onOffsetChange(next)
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
                    .offset { IntOffset((offsetX / SLIDER_TRACK_WIDTH * (trackWidthPx - 44.dp.roundToPx())).roundToInt(), 0) }
                    .size(width = 44.dp, height = 36.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text("→", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun IcBookingWebViewPane(
    repository: OfficialIcSpaceRepository,
    expanded: Boolean,
    onWebView: (WebView) -> Unit,
    onReady: () -> Unit,
    onLoginDetected: () -> Unit = {},
    isAwaitingLogin: () -> Boolean = { false },
) {
    val context = androidx.compose.ui.platform.LocalContext.current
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
        // 常驻 WebView 池：登录态跨页面/跨进程存活，不再每次进入都重新登录
        AndroidView(
            factory = {
                // 校外网络被 ic 网关拦截时自动切学校 WebVPN 包裹域名（登录一次即可）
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
                val reused = NwpuWebViewPool.peek(SERVICE_KEY_IC) != null
                NwpuWebViewPool.obtain(context, SERVICE_KEY_IC, OfficialIcSpaceRepository.ENTRY_URL, desktopUserAgent = true).also { view ->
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
                            // WAF 挑战先返回 412 再自动重载，由 onPageFinished 兜底。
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

internal const val SERVICE_KEY_IC = "ic"

/** 提示语气：成功用主色、失败用错误色（零基础用户把红色等同于出错）。 */
internal enum class NoticeKind { SUCCESS, PENDING, ERROR }
internal const val SERVICE_KEY_SEAT = "ic-seat"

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

/**
 * 网页组件不可用时的整页提示。
 *
 * 为什么需要：所有在线服务都依赖内嵌网页；内核过老或组件被停用时，
 * 之前的表现是"转圈 25 秒后什么也不发生"或直接闪退，用户会认为功能是假的。
 */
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
            Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onBack) { Text("返回") }
        }
    }
}
