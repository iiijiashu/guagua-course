package com.example.npucourse.ui.screens.campus

import android.graphics.Bitmap
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
import kotlinx.coroutines.delay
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
    var categories by remember { mutableStateOf<List<IcSpaceJson.Category>>(emptyList()) }
    var selectedKind by remember { mutableStateOf<Long?>(null) }
    var selectedDate by remember { mutableStateOf(LocalDate.now(IcSpaceJson.SCHOOL_ZONE)) }
    var rooms by remember { mutableStateOf<List<IcSpaceJson.Room>?>(null) }
    var reservations by remember { mutableStateOf<List<IcSpaceJson.Reservation>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // 提示语气：成功用主色、失败用错误色。之前统一红色，导致"预约成功"看起来像报错。
    var noticeKind by remember { mutableStateOf(NoticeKind.ERROR) }
    // 我的预约是否成功加载过（false 时不能显示"暂无预约"，那是假话）
    var reservationsOk by remember { mutableStateOf(false) }
    var reservationsError by remember { mutableStateOf<String?>(null) }
    var roomsError by remember { mutableStateOf<String?>(null) }
    // 预约记录最近一次成功刷新的时间（失败保留旧数据时用户必须能看出来）
    var updatedAt by remember { mutableStateOf(java.time.LocalDateTime.now()) }
    var bookingRoom by remember { mutableStateOf<IcSpaceJson.Room?>(null) }
    var pendingBooking by remember(accountRevision) { mutableStateOf<IcSpaceJson.RoomBookingReceipt?>(null) }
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
    val today = remember { LocalDate.now(IcSpaceJson.SCHOOL_ZONE) }
    val appContext = androidx.compose.ui.platform.LocalContext.current
    val webCapability = remember { NwpuWebViewPool.probe(appContext) }

    fun openOfficialBooking() {
        try {
            appContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(OfficialIcSpaceRepository.ENTRY_URL)))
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
        busy = true
        reservationsOk = false
        reservationsError = null
        roomsError = null
        session.launchRead(scope) {
            try {
                accNo = session.readAccount(view) ?: return@launchRead
                val expected = pendingBooking
                try {
                    reservations = repository.myReservations(view, today, maxOf(today.plusDays(7), expected?.date ?: today))
                    reservationsOk = true
                    updatedAt = java.time.LocalDateTime.now(IcSpaceJson.SCHOOL_ZONE)
                    if (expected != null && expected == pendingBooking) {
                        val confirmed = expected.matchingReservation(reservations)
                        if (confirmed != null) {
                            pendingBooking = null
                            noticeKind = NoticeKind.SUCCESS
                            message = "${expected.roomName} ${expected.begin}–${expected.end} 已在官方预约记录中确认"
                        } else {
                            message = "官方记录暂未找到这笔预约，请先核对记录"
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    reservationsError = failure.message ?: "预约记录查询失败"
                    if (expected != null && expected == pendingBooking) {
                        message = "官方记录读取失败，请刷新或打开官方预约页核对"
                    }
                }
                val cats = repository.categories(view)
                categories = cats
                session.accountConfirmed()
                val kind = selectedKind?.takeIf { id -> cats.any { it.kindId == id } } ?: cats.firstOrNull()?.kindId
                selectedKind = kind
                rooms = null
                rooms = if (kind == null) emptyList() else repository.rooms(view, kind, selectedDate)
                if (noticeKind == NoticeKind.ERROR) message = null
                session.launchRead(scope) {
                    delay(3_000)
                    runCatching { repository.idleSummary(view) }.onSuccess { idleSummary = it }
                    delay(1_200)
                    runCatching { repository.creditSummary(view) }.onSuccess { credit = it }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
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
        busy = true
        rooms = null
        roomsError = null
        session.launchRead(scope) {
            try {
                rooms = repository.rooms(view, kind, selectedDate)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                roomsError = failure.message ?: "房间查询失败"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(session.readyUrl) {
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
        Column(Modifier.padding(padding).fillMaxSize()) {
            IcBookingWebViewPane(
                serviceKey = SERVICE_KEY_IC, session = session,
                allowSessionRefresh = !busy && bookingRoom == null && cancelTarget == null,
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
                // 报错旁边就要有出路：之前"重新加载"在列表最底部，用户得滚到底才找得到
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        (if (displayKind == NoticeKind.SUCCESS) "✓ " else "") + displayMessage,
                        // 三种语气：成功=主色、进行中=次要色（不要伪装成成功）、失败=错误色
                        color = when (displayKind) {
                            NoticeKind.SUCCESS -> MaterialTheme.colorScheme.primary
                            NoticeKind.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
                            NoticeKind.ERROR -> MaterialTheme.colorScheme.error
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (displayKind == NoticeKind.SUCCESS) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.weight(1f),
                    )
                    if (displayKind == NoticeKind.ERROR && !busy && !session.pageLoading) {
                        TextButton(onClick = { refresh() }) { Text("重试") }
                    }
                    if (noticeKind == NoticeKind.PENDING && !busy && session.error == null) {
                        TextButton(onClick = ::openOfficialBooking, modifier = Modifier.heightIn(min = 48.dp)) { Text("官方预约页") }
                        if (reservationsOk) {
                            TextButton(onClick = {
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
                    reservations = reservations,
                    idleSummary = idleSummary,
                    credit = credit,
                    onBook = { bookingRoom = it },
                    onCancel = { cancelTarget = it },
                    onReload = { loadAll() },
                    onOpenCreditDetail = { creditDetailOpen = true; loadCreditRecords() },
                    today = today,
                    loading = busy,
                    roomsError = roomsError,
                    reservationsOk = reservationsOk,
                    reservationsError = reservationsError,
                    updatedAt = updatedAt,
                    canWrite = accNo != null && noticeKind != NoticeKind.PENDING,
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
                pendingBooking = expected
                message = if (accepted) "学校已受理，正在核对官方预约记录" else "提交结果不明确，正在核对官方预约记录"
                noticeKind = NoticeKind.PENDING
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
                                try {
                                    message = repository.cancel(view, target)
                                    noticeKind = NoticeKind.SUCCESS
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (unconfirmed: IcSpaceJson.BookingUnconfirmedException) {
                                    message = "学校未返回明确的取消结果，请先查看预约记录确认"
                                    noticeKind = NoticeKind.PENDING
                                } catch (failure: Exception) {
                                    message = failure.message ?: "取消失败"
                                    noticeKind = NoticeKind.ERROR
                                } finally {
                                    busy = false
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
                                            listOf(formatCreditTime(rec.atMillis), rec.location, rec.memo)
                                                .filter { it.isNotBlank() }.joinToString(" · "),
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
    loading: Boolean,
    roomsError: String?,
    reservationsOk: Boolean,
    reservationsError: String?,
    updatedAt: java.time.LocalDateTime,
    canWrite: Boolean,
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
            items(reservations, key = { it.resvId }) { res ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(10.dp)) {
                        Text(res.roomName, fontWeight = FontWeight.Bold)
                        Text(
                            buildString {
                                append(formatRange(res.beginTimeMillis, res.endTimeMillis))
                                append(" · ${res.theme}")
                                if (res.memberCount > 0) append(" · ${res.memberCount} 人")
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            // 不要暴露内部状态位（"状态码 16"没人看得懂，而 16 正是"违约"）
                            statusLabel(res),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (res.breached) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                        if (res.cancellable) {
                            TextButton(onClick = { onCancel(res) }, enabled = !loading && reservationsOk && canWrite) { Text("取消预约") }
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
        when {
            roomsError != null -> item {
                Text(
                    "房间查询失败。$roomsError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                TextButton(onClick = onReload, enabled = !loading) { Text("重试房间查询") }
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
                            listOf(
                                room.labName,
                                "开放 " + room.openingWindows.joinToString("、") { "${it.start}–${it.end}" },
                                if (room.rulesKnown) "${room.minUsers}–${room.maxUsers} 人" else "人数规则待确认",
                                "单次最长 ${formatDuration(room.maxResvMinutes)}",
                            ).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val times = remember(room, selectedDate, loading) { room.schedule.choices(selectedDate) }
                        BookingAvailability(times)
                        if (!room.rulesKnown) {
                            Text("学校未提供人数规则", style = MaterialTheme.typography.labelSmall)
                        }
                        Button(
                            onClick = { onBook(room) },
                            enabled = !loading && reservationsOk && canWrite && room.rulesKnown && times.reason == null,
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Text("选择时段")
                        }
                    }
                }
            }
        }
        item {
            TextButton(onClick = onReload, enabled = !loading, modifier = Modifier.padding(vertical = 8.dp)) { Text("重新加载") }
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
    var offset by mutableStateOf(0f)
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

    fun formChanged() {
        if (verification != null) reset("预约信息已更改，请重新获取图片并拖动验证")
    }

    fun move(value: Float) {
        if (!busy && captcha != null && verification == null) {
            offset = value.coerceIn(0f, SLIDER_TRACK_WIDTH)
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
            feedback = "滑块验证通过。请核对下方预约信息，再确认提交。"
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
    onBoundaryFailure: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val currentFailureHandler by rememberUpdatedState(onBoundaryFailure)
    LaunchedEffect(state) {
        if (state.load() != null) currentFailureHandler()
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("人工滑块验证", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text(
            "请亲手拖动下方滑块，让拼图块对准这张图片的缺口，再点「验证滑块」。",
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
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                enabled = enabled && !state.busy && state.userAdjusted && state.verification == null && background != null,
                onClick = {
                    scope.launch {
                        val failure = state.verify()
                        if (failure != null && failure !is IcSpaceJson.CaptchaRejectedException) currentFailureHandler()
                    }
                },
            ) { Text(if (state.verification != null) "已验证" else "验证滑块") }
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

/** 先核对时段和成员，再人工验证，最后单独确认提交。 */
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
    val editing = !submitting && !lookingUp && !captcha.busy
    val canSubmitMembers = countError == null && companionInput.isBlank()

    fun searchMember() {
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
                candidates = results
                if (results.isEmpty()) companionError = "未找到该学号或姓名。请核对完整输入后重试。"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (currentIdentity == requestIdentity) companionError = failure.message ?: "查询失败，请重试"
            } finally {
                if (currentIdentity == requestIdentity) lookingUp = false
            }
        }
    }

    fun addMember(candidate: IcSpaceJson.MemberIdentity) {
        companionError = IcSpaceJson.roomCompanionSelectionError(room, identity.organizer ?: 0, members, candidate)
        if (companionError != null) return
        members = members + candidate
        companionInput = ""
        candidates = emptyList()
        captcha.formChanged()
    }

    AlertDialog(
        onDismissRequest = { if (!submitting && !lookingUp && !captcha.busy) onDismiss() },
        title = { Text("预约 ${room.name}") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("选择时段", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    "开放 " + room.openingWindows.joinToString("、") { "${it.start}–${it.end}" } +
                        " · 最短 ${room.minResvMinutes} 分钟 / 最长 ${formatDuration(room.maxResvMinutes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                BookingTimePicker(times, beginTime, endTime, editing, onStart = {
                    beginTime = it
                    endTime = times.ends(it).firstOrNull().orEmpty()
                    captcha.formChanged()
                }, onEnd = { endTime = it; captcha.formChanged() })
                OutlinedTextField(
                    value = theme,
                    onValueChange = { theme = it; captcha.formChanged() },
                    enabled = editing,
                    label = { Text("预约主题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("核对预约成员", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text("含本人共 $participantCount 人 · 房间要求 ${room.minUsers}–${room.maxUsers} 人", style = MaterialTheme.typography.bodySmall)
                for (member in members) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${member.trueName} · ${member.studentId}", Modifier.weight(1f))
                        TextButton(enabled = editing, onClick = {
                            members = members - member
                            companionError = null
                            captcha.formChanged()
                        }) { Text("移除") }
                    }
                }
                if (room.rulesKnown && participantCount < room.maxUsers) {
                    OutlinedTextField(
                        value = companionInput,
                        onValueChange = {
                            companionInput = it.take(64)
                            companionError = null
                            candidates = emptyList()
                            captcha.formChanged()
                        },
                        enabled = editing,
                        label = { Text("完整学号或姓名") },
                        isError = companionError != null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(
                        enabled = editing && companionInput.isNotBlank() && identity.organizer != null,
                        onClick = ::searchMember,
                    ) { Text(if (lookingUp) "正在查询…" else if (companionError != null) "重试查询" else "查询同行同学") }
                }
                if (candidates.isNotEmpty()) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(8.dp)) {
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
                    onValueChange = { memo = it; captcha.formChanged() },
                    enabled = editing,
                    label = { Text("备注（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                ManualBookingCaptcha(captcha, enabled = editing && canSubmitMembers, onBoundaryFailure = {
                    if (currentIdentity != identity) members = emptyList()
                })
                val memberHint = countError ?: "请添加查询到的同学，或清空输入框".takeIf { companionInput.isNotBlank() }
                memberHint?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("核对本次预约", fontWeight = FontWeight.Bold)
                        Text(room.name, style = MaterialTheme.typography.bodyMedium)
                        Text(bookingSelectionLabel(date, beginTime, endTime), style = MaterialTheme.typography.bodySmall)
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
                enabled = editing && captcha.verification != null && identity.organizer != null &&
                    endTime in times.ends(beginTime) && canSubmitMembers,
                onClick = {
                    val requestIdentity = identity
                    val requestBegin = beginTime
                    val requestEnd = endTime
                    val requestTheme = theme
                    val requestMemo = memo
                    val requestMembers = members
                    val organizer = requestIdentity.organizer ?: return@Button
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
                            repository.book(
                                view = view, room = room, date = date, beginTime = requestBegin, endTime = requestEnd,
                                theme = requestTheme, memo = requestMemo, captchaVerification = checked,
                                accNo = organizer, companionAccNos = requestMembers.map { it.accNo },
                            )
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
                },
            ) {
                if (submitting) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(if (submitting) "  正在提交…" else "确认提交预约")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting && !lookingUp && !captcha.busy) {
                Text("返回")
            }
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
    enabled: Boolean = true,
) {
    // 底图 310x155 与滑轨都按同一宽度渲染；拖动距离按 310/轨宽px 换算成基准坐标。
    // 拼图块 PNG(47x155) 按底图同比例缩放（显示宽 = 47/310 × 底图显示宽），offsetX 为 310 基准坐标。
    val density = LocalDensity.current
    // 拖动手势的实时偏移：必须用 remember 挂在本次组合上（不能做成全局单例，
    // 否则同屏两个滑块/预览会互相踩状态）
    val currentOffsetRef = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val currentOffset by rememberUpdatedState(offsetX)
    val currentOnOffsetChange by rememberUpdatedState(onOffsetChange)
    var trackWidthPx by remember { mutableStateOf(1f) }
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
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
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(18.dp))
                // 拖动直接累计到基准坐标(0..310): amount.x(px) × 310/轨宽px
                .pointerInput(enabled) {
                    detectDragGestures(
                        onDragStart = {
                            currentOffsetRef.value = currentOffset
                        },
                        onDrag = { change, amount ->
                            if (enabled) {
                                change.consume()
                                val scale = SLIDER_TRACK_WIDTH / size.width.toFloat().coerceAtLeast(1f)
                                val next = (currentOffsetRef.value + amount.x * scale).coerceIn(0f, SLIDER_TRACK_WIDTH - 47f)
                                currentOffsetRef.value = next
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
    var loginSubmittedAt by mutableStateOf(0L)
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
    val verificationVisible: Boolean get() = verificationExpanded && canOpenVerification

    fun pageStarted(url: String) {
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
        } else {
            reportError("学校页面未能打开，请重试")
        }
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
        // 学校登录回跳与 Vue 账号信息初始化是两个阶段。
        if (needsLogin) delay(2_500)
        ensureCurrent(view)
        if (!pageReady || !repository.isReady(view.url)) return null
        val account = repository.accNo(view) ?: run {
            delay(1_500)
            ensureCurrent(view)
            if (!pageReady || !repository.isReady(view.url)) return null
            repository.accNo(view)
        }
        ensureCurrent(view)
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
        view.loadUrl(url)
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
            view.loadUrl(url)
        }
    }
}

@Composable
internal fun IcBookingLoginCard(session: IcBookingSession) {
    Card(Modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "登录学校账号后即可预约",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            NwpuNativeLoginPanel(
                browser = session.browser,
                loading = session.pageLoading || session.pageReady,
                onSubmitted = session::loginSubmitted,
                onError = session::reportError,
                onVerificationRequested = if (session.canOpenVerification) session::openVerification else null,
            )
        }
    }
}

@Composable
internal fun IcBookingWebViewPane(serviceKey: String, session: IcBookingSession, allowSessionRefresh: Boolean) {
    val repository = session.repository
    val expanded = session.verificationVisible
    var rendererGeneration by remember(serviceKey) { mutableIntStateOf(0) }
    var rendererExits by remember(serviceKey) { mutableIntStateOf(0) }
    val generation by NwpuSession.events.collectAsState()
    LaunchedEffect(generation, session.browser, session.pageLoading, session.loginSubmittedAt, expanded, allowSessionRefresh) {
        val view = session.browser ?: return@LaunchedEffect
        if (!session.pageLoading && session.loginSubmittedAt == 0L && !expanded &&
            allowSessionRefresh && view.claimCampusSessionRefresh(generation)
        ) {
            val url = OfficialIcSpaceRepository.ENTRY_URL
            session.pageStarted(url)
            view.loadUrl(url)
        }
    }
    LaunchedEffect(session.loginSubmittedAt) {
        if (session.loginSubmittedAt == 0L) return@LaunchedEffect
        delay(15_000)
        session.reportError("暂未收到学校登录确认。请核对账号密码，或打开学校验证查看提示")
    }
    Column(Modifier.fillMaxWidth()) {
        if (expanded) {
            Text(
                "请完成下方的学校验证，登录确认后将自动返回预约",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        key(serviceKey, rendererGeneration) {
        var releaseClient by remember { mutableStateOf<(() -> Unit)?>(null) }
        AndroidView(
            factory = { context ->
                val entry = OfficialIcSpaceRepository.ENTRY_URL
                val reused = NwpuWebViewPool.peek(serviceKey) != null
                val autoLoad = rendererExits <= 1
                val view = NwpuWebViewPool.obtain(context, serviceKey, entry, desktopUserAgent = true, loadHome = autoLoad)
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
                        view.postDelayed(timeout, 20_000)
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        NwpuWebViewPool.shouldInterceptNavigation(view, request)

                    override fun onPageFinished(view: WebView, url: String) {
                        if (NwpuWebViewPool.isDiscarded(view) || view.url != url || waitingForWafReload) return
                        release()
                        if (!onWebVpn && repository.isReady(url) && view.title?.contains("资源访问提示") == true) {
                            onWebVpn = true
                            view.loadUrl(OfficialIcSpaceRepository.WEBVPN_ENTRY_URL)
                            return
                        }
                        if (mainFrameFailed) return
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
                        if (response.statusCode == 412 && repository.isReady(request.url.toString())) {
                            // 图书馆 WAF 的挑战页会自行重载。等待通过挑战后的新页面。
                            waitingForWafReload = true
                        } else {
                            fail("学校页面暂时无法访问，请重试")
                        }
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) fail("学校页面加载失败，请检查网络后重试")
                    }

                    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                        handler.cancel()
                        if (error.url == mainFrameUrl) fail("学校页面的安全证书验证失败，请稍后重试")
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
                        if (repository.isReady(current) && view.progress == 100) {
                            client.onPageFinished(view, current)
                        } else {
                            view.loadUrl(entry)
                        }
                    }
                    resume = task
                    view.post(task)
                } else if (autoLoad) {
                    client.onPageStarted(view, entry, null)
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
    Text("选择日期", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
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
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BookingTimeMenu("开始", begin, times.starts, enabled, onStart)
        BookingTimeMenu("结束", end, times.ends(begin), enabled, onEnd)
    }
}

@Composable
private fun BookingTimeMenu(label: String, value: String, options: List<String>, enabled: Boolean, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled && options.isNotEmpty()) {
            Text("$label ${value.ifBlank { "选择时间" }} ▾")
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 240.dp),
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option) },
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
            Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onBack) { Text("返回") }
        }
    }
}
