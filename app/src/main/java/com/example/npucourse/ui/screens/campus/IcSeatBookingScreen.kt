package com.example.npucourse.ui.screens.campus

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
import androidx.compose.ui.text.font.FontWeight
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
    var areas by remember { mutableStateOf<List<IcSpaceJson.SeatArea>>(emptyList()) }
    var selectedArea by remember { mutableStateOf<IcSpaceJson.SeatArea?>(null) }
    var selectedDate by remember { mutableStateOf(LocalDate.now(IcSpaceJson.SCHOOL_ZONE)) }
    var seats by remember { mutableStateOf<List<IcSpaceJson.Seat>?>(null) }
    var seatsError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // 提示语气：成功用主色、失败用错误色（红色会被理解成"出错了"）
    var noticeKind by remember { mutableStateOf(NoticeKind.ERROR) }
    var bookingSeat by remember { mutableStateOf<IcSpaceJson.Seat?>(null) }
    var accNo by remember { mutableStateOf<Long?>(null) }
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
        session.launchRead(scope) {
            try {
                accNo = session.readAccount(view) ?: return@launchRead
                areas = repository.seatAreas(view)
                session.accountConfirmed()
                val areaId = selectedArea?.areaId
                selectedArea = areas.firstOrNull { it.areaId == areaId }
                    ?: areas.firstOrNull { it.remain > 0 } ?: areas.firstOrNull()
                seats = null
                seats = selectedArea?.let { area -> repository.seats(view, area.areaId, selectedDate) } ?: emptyList()
                // 成功提示保留；只有非成功提示才被新的成功加载清掉
                if (noticeKind == NoticeKind.ERROR) message = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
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
                seatsError = failure.message ?: "座位查询失败"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(session.readyUrl) {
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
        Column(Modifier.padding(padding).fillMaxSize()) {
            IcBookingWebViewPane(
                serviceKey = SERVICE_KEY_SEAT, session = session,
                allowSessionRefresh = !busy && bookingSeat == null,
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
                // 报错旁边就要有出路：不要把"重新加载"放到列表最底部
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        (if (displayKind == NoticeKind.SUCCESS) "✓ " else "") + displayMessage,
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
                    // PENDING（结果未确认）必须有解除入口，否则一次误判就把
                    // 本屏所有预约按钮锁死到退出页面为止。
                    if (displayKind == NoticeKind.PENDING && noticeKind == NoticeKind.PENDING && !busy) {
                        TextButton(onClick = {
                            noticeKind = NoticeKind.SUCCESS
                            message = "已确认核对。请刷新查看最新预约结果。"
                        }) { Text("已核对") }
                    }
                }
            }
            if (busy || session.pageLoading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (!session.verificationVisible && session.needsLogin) {
                IcBookingLoginCard(session)
            } else if (session.pageReady) {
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
                    }
                    when {
                        seatsError != null -> item {
                            Text(
                                "座位查询失败。$seatsError",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                            TextButton(onClick = { refresh() }, enabled = !busy) { Text("重试座位查询") }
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
                            val times = remember(seat, selectedDate, busy) { seat.schedule.choices(selectedDate) }
                            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Column(Modifier.padding(10.dp)) {
                                    Text(seat.name, fontWeight = FontWeight.Bold)
                                    Text(
                                        "开放 " + seat.openingWindows.joinToString("、") { "${it.start}–${it.end}" } +
                                            (if (seat.maxResvMinutes > 0) " · 单次最长 ${formatSeatDuration(seat.maxResvMinutes)}" else ""),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    BookingAvailability(times)
                                    Button(
                                        onClick = { bookingSeat = seat },
                                        enabled = !busy && accNo != null && times.reason == null && noticeKind != NoticeKind.PENDING,
                                        modifier = Modifier.padding(top = 4.dp),
                                    ) {
                                        Text("选择时段")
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
            identity = IcBookingIdentity(session.browser, session.readyUrl, accNo, sessionGeneration, accountRevision),
            onDismiss = { bookingSeat = null },
            onUnconfirmed = {
                message = "学校未返回明确的座位预约结果。请先在图书馆系统查看我的预约。"
                noticeKind = NoticeKind.PENDING
                loadSeats()
            },
            onBooked = { msg ->
                bookingSeat = null
                // 服务端 message 可能已带"预约成功"，避免拼成"预约成功：预约成功…"
                message = if (msg.contains("成功")) msg else "预约成功：$msg"
                noticeKind = NoticeKind.SUCCESS
                loadSeats()
            },
        )
    }
}

/** 座位与研修间共用人工验证码，验证通过后才显示可提交状态。 */
@Composable
private fun SeatBookingDialog(
    seat: IcSpaceJson.Seat,
    date: LocalDate,
    repository: OfficialIcSpaceRepository,
    identity: IcBookingIdentity,
    onDismiss: () -> Unit,
    onUnconfirmed: () -> Unit,
    onBooked: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val currentIdentity by rememberUpdatedState(identity)
    val captcha = remember(identity) { IcManualCaptchaState(repository, identity) { currentIdentity } }
    val times = remember(seat, date) { seat.schedule.choices(date) }
    var beginTime by remember(times) { mutableStateOf(times.starts.firstOrNull().orEmpty()) }
    var endTime by remember(times) { mutableStateOf(times.ends(beginTime).firstOrNull().orEmpty()) }
    var submitting by remember { mutableStateOf(false) }
    var pendingReceipt by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf<String?>(null) }
    val editing = !submitting && !captcha.busy && !pendingReceipt

    AlertDialog(
        onDismissRequest = { if (!submitting && !captcha.busy) onDismiss() },
        title = { Text("预约座位 ${seat.name}") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("选择时段", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    "开放 " + seat.openingWindows.joinToString("、") { "${it.start}–${it.end}" } +
                        (if (seat.maxResvMinutes > 0) " · 最长 ${formatSeatDuration(seat.maxResvMinutes)}" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                BookingTimePicker(times, beginTime, endTime, editing, onStart = {
                    beginTime = it
                    endTime = times.ends(it).firstOrNull().orEmpty()
                    captcha.formChanged()
                }, onEnd = { endTime = it; captcha.formChanged() })
                if (!pendingReceipt) ManualBookingCaptcha(captcha, editing)
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(if (pendingReceipt) "提交结果待确认" else "核对本次预约", fontWeight = FontWeight.Bold)
                        Text(seat.name, style = MaterialTheme.typography.bodyMedium)
                        Text(bookingSelectionLabel(date, beginTime, endTime), style = MaterialTheme.typography.bodySmall)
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
                enabled = editing && captcha.verification != null && identity.organizer != null && endTime in times.ends(beginTime),
                onClick = {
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
                            val msg = repository.bookSeat(
                                view = view, seat = seat, date = date, beginTime = requestBegin, endTime = requestEnd,
                                captchaVerification = checked, accNo = requestIdentity.organizer!!,
                            )
                            onBooked(msg)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (unconfirmed: IcSpaceJson.BookingUnconfirmedException) {
                            pendingReceipt = true
                            resultText = "学校未返回明确的预约结果。请先在图书馆系统查看我的预约，核对前请勿重复提交。"
                            captcha.reset()
                            onUnconfirmed()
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
                Text(if (submitting) "  正在提交…" else if (pendingReceipt) "请先核对预约记录" else "确认提交预约")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting && !captcha.busy) {
                Text(if (pendingReceipt) "关闭并核对预约" else "返回")
            }
        },
    )
}

private fun formatSeatDuration(minutes: Int): String = when {
    minutes < 60 -> "$minutes 分钟"
    minutes % 60 == 0 -> "${minutes / 60} 小时"
    else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
}
