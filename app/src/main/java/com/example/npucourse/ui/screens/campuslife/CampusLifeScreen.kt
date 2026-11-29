package com.example.npucourse.ui.screens.campuslife

import android.annotation.SuppressLint
import android.Manifest
import android.os.Build
import android.content.pm.PackageManager
import android.webkit.*
import android.graphics.Bitmap
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.data.preferences.CampusDisplayStore
import com.example.npucourse.data.preferences.CampusLifeStore
import com.example.npucourse.data.preferences.CardDisplay
import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.ui.screens.campus.CampusConnectionActions
import com.example.npucourse.ui.screens.campus.NwpuCampusServiceBrowser
import com.example.npucourse.ui.screens.campus.campusVerificationHint
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.data.auth.NwpuWebViewClient
import com.example.npucourse.domain.campuslife.*
import com.example.npucourse.data.repository.OfficialCampusLifeRepository
import com.example.npucourse.data.repository.OfficialCardAccountRepository
import com.example.npucourse.notification.ElectricityBalanceWorker
import com.example.npucourse.ui.components.NoticeKind
import com.example.npucourse.ui.components.StatusBanner
import com.example.npucourse.ui.screens.importer.NwpuLoginDialog
import com.example.npucourse.ui.screens.importer.NwpuNativeLoginPanel
import com.example.npucourse.ui.screens.campus.claimCampusSessionRefresh
import com.example.npucourse.ui.screens.campus.markCampusSessionCurrent
import com.example.npucourse.ui.screens.campus.observeCampusLogin
import com.example.npucourse.ui.screens.campus.observeInteractiveCampusLogin
import com.example.npucourse.ui.screens.campus.reportCampusAuthentication
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CampusLifeScreen(onBack: () -> Unit, onOpenRecharge: () -> Unit = {}, focusNetwork: Boolean = false) {
    val context = LocalContext.current
    val repository = remember(context) { OfficialCampusLifeRepository(context) }
    val displayStore = remember(context) { CampusDisplayStore(context) }
    var electricity by remember { mutableStateOf(repository.store.electricity) }
    var network by remember { mutableStateOf(repository.store.network) }
    val accountRevision by NwpuSession.accountChanges.collectAsState()
    val lifeUpdates by CampusLifeStore.updates.collectAsState()
    val sharedCardUpdate by CampusDisplayStore.cardUpdates.collectAsState()
    val latestCardBalance by campusCardBalance.collectAsState()
    var savedCardDisplay by remember(accountRevision) {
        mutableStateOf(displayStore.read<CardDisplay>(CampusDisplayStore.CARD))
    }
    LaunchedEffect(sharedCardUpdate, accountRevision) {
        savedCardDisplay = sharedCardUpdate ?: displayStore.read<CardDisplay>(CampusDisplayStore.CARD)
    }
    var selection by remember { mutableStateOf(repository.store.selection) }
    LaunchedEffect(accountRevision, lifeUpdates) {
        network = repository.store.network
        electricity = repository.store.electricity
        selection = repository.store.selection
    }
    var electricDialog by remember { mutableStateOf(false) }
    var networkDialog by remember { mutableStateOf(false) }
    var thresholdDialog by remember { mutableStateOf(false) }
    var login by remember { mutableStateOf(false) }
    var reminders by remember { mutableStateOf(repository.store.remindersEnabled) }
    var yuanThreshold by remember { mutableStateOf(repository.store.yuanThreshold) }
    var kwhThreshold by remember { mutableStateOf(repository.store.kwhThreshold) }
    var message by remember { mutableStateOf(repository.store.lastElectricityError) }
    var thresholdNotice by remember { mutableStateOf<String?>(null) }
    var thresholdNoticeIsError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var notificationAllowed by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationAllowed = granted
    }
    val scope = rememberCoroutineScope()
    fun refresh(openVerificationOnFailure: Boolean = false) {
        if (busy) return
        busy = true
        lastElectricityReadSession = NwpuSession.accountChanges.value to NwpuSession.events.value
        scope.launch {
            try {
                electricity = repository.electricity()
                message = null
                repository.store.lastElectricityError = null
                ElectricityBalanceWorker.notifyIfLow(context, electricity!!)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "电费查询失败，上次结果保持不变"
                repository.store.lastElectricityError = message
                if (failure is OfficialCampusLifeRepository.VerificationRequired && openVerificationOnFailure) {
                    electricDialog = true
                }
            } finally {
                busy = false
            }
        }
    }
    val sessionGeneration by NwpuSession.events.collectAsState()
    LaunchedEffect(sessionGeneration, accountRevision, busy, electricDialog, selection) {
        val currentKey = accountRevision to sessionGeneration
        if (sessionGeneration > 0 && !busy && !electricDialog && selection != null && lastElectricityReadSession != currentKey) {
            refresh()
        }
    }
    var autoOpenedNetwork by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(focusNetwork) {
        if (focusNetwork && !autoOpenedNetwork && network == null) {
            autoOpenedNetwork = true
            networkDialog = true
        }
    }
    if (login) NwpuLoginDialog({ login = false }, { login = false; electricDialog = true })
    if (electricDialog) ElectricityServiceDialog(repository, onDismiss = {
        electricDialog = false; selection = repository.store.selection; electricity = repository.store.electricity
    }, onBalance = {
        lastElectricityReadSession = NwpuSession.accountChanges.value to NwpuSession.events.value
        electricity = it; selection = repository.store.selection; message = null
        repository.store.lastElectricityError = null
        ElectricityBalanceWorker.notifyIfLow(context, it)
    })
    if (networkDialog) NetworkServiceDialog(repository, { networkDialog = false }, { network = it })
    if (thresholdDialog) {
        AlertDialog(
            onDismissRequest = { thresholdDialog = false },
            title = { Text("低电费提醒阈值") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    OutlinedTextField(
                        yuanThreshold,
                        { yuanThreshold = it },
                        label = { Text("人民币阈值（元）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        kwhThreshold,
                        { kwhThreshold = it },
                        label = { Text("剩余电量阈值（度）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    thresholdNotice?.let {
                        Text(
                            (if (thresholdNoticeIsError) "" else "✓ ") + it,
                            color = if (thresholdNoticeIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(
                        "后台每 6 小时尝试查询，受系统省电策略影响；持续低余额每天最多提醒一次，查询失败不会按零余额误报。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val yuan = yuanThreshold.toBigDecimalOrNull()
                    val kwh = kwhThreshold.toBigDecimalOrNull()
                    if (yuan == null || kwh == null || yuan.signum() <= 0 || kwh.signum() <= 0 ||
                        yuan > java.math.BigDecimal("100000") || kwh > java.math.BigDecimal("100000")
                    ) {
                        thresholdNotice = "提醒阈值需为大于 0 且不超过 100000 的数字"
                        thresholdNoticeIsError = true
                    } else {
                        repository.store.yuanThreshold = yuan.toPlainString()
                        repository.store.kwhThreshold = kwh.toPlainString()
                        thresholdNotice = null
                        thresholdNoticeIsError = false
                        thresholdDialog = false
                    }
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { thresholdDialog = false }) { Text("取消") }
            },
        )
    }

    val displayedCardBalance = latestCardBalance?.takeIf {
        it.accountRevision == accountRevision && it.session == sessionGeneration
    }?.amount ?: savedCardDisplay?.data?.balance
    val cardUpdateCaption = savedCardDisplay?.label

    Scaffold(topBar = {
        TopAppBar(title = { Text("校园生活与账户") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
        })
    }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            state = rememberLazyListState(initialFirstVisibleItemIndex = if (focusNetwork) 0 else 0),
            contentPadding = PaddingValues(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            if (focusNetwork) {
                item("network") {
                    NetworkBalanceCard(network) { networkDialog = true }
                }
            }
            item("electricity") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                ) {
                    Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            Icon(Icons.Outlined.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("宿舍电费", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            TextButton(onClick = { refresh(openVerificationOnFailure = true) }, enabled = selection != null && !busy) {
                                Text("刷新")
                            }
                        }
                        Text(
                            selection?.let { "${it.campus.name} · ${it.building.name} · ${it.room.name}" } ?: "尚未选择宿舍",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        BalanceText(electricity)
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            Button(onClick = { electricDialog = true }, enabled = !busy) {
                                Text(if (selection == null) "绑定宿舍" else "应用内查询 / 验证")
                            }
                            TextButton(onClick = { login = true }) { Text("登录学校账号") }
                        }
                        HorizontalDivider(Modifier.padding(top = Spacing.xs))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("低电费提醒", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "低于 ${yuanThreshold} 元或 ${kwhThreshold} 度时提醒",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { thresholdNotice = null; thresholdDialog = true }) { Text("阈值") }
                            Switch(reminders, {
                                reminders = it
                                repository.store.remindersEnabled = it
                                ElectricityBalanceWorker.schedule(context)
                                if (it && !notificationAllowed && Build.VERSION.SDK_INT >= 33) {
                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            })
                        }
                        if (reminders && !notificationAllowed) TextButton(onClick = {
                            context.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                            )
                        }) { Text("通知未允许 · 打开通知设置") }
                    }
                }
            }
            if (!focusNetwork) {
                item("network") {
                    NetworkBalanceCard(network) { networkDialog = true }
                }
            }
            item("card") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                ) {
                    Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            Icon(Icons.Outlined.CreditCard, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("校园卡", style = MaterialTheme.typography.titleMedium)
                        }
                        if (!displayedCardBalance.isNullOrBlank()) {
                            Text(
                                "$displayedCardBalance 元",
                                style = MaterialTheme.typography.headlineMedium.tabularNumbers,
                            )
                            cardUpdateCaption?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            Text("暂未查询校园卡余额", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("经翱翔门户免密进入一卡通聚合支付，支付宝/微信充值无需卡密码。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = onOpenRecharge) { Text("去充值 / 查流水") }
                    }
                }
            }
        }
    }
}

@Composable
private fun NetworkBalanceCard(network: CampusBalance?, onQuery: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Icon(Icons.Outlined.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("校园网费", style = MaterialTheme.typography.titleMedium)
            }
            BalanceText(network)
            Text(
                "优先通过翱翔门户接口读取套餐与余额；若门户暂不可用，可切换至深澜自助服务网页。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onQuery) { Text(if (network == null) "查询网费余额" else "刷新 / 自助服务") }
        }
    }
}

@Composable
private fun BalanceText(balance: CampusBalance?) {
    if (balance == null) {
        Text("暂无真实查询结果", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Text("${balance.amount} ${balance.unit.label}", style = MaterialTheme.typography.headlineMedium.tabularNumbers)
        val meta = buildList {
            if (balance.source.isNotBlank()) add("来源：${balance.source}")
            if (balance.detail.isNotBlank()) add(balance.detail)
            add("上次查询：${Instant.ofEpochMilli(balance.fetchedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))}")
        }.joinToString(" · ")
        Text(
            meta,
            style = MaterialTheme.typography.bodySmall.tabularNumbers,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ElectricityServiceDialog(repository: OfficialCampusLifeRepository, onDismiss: () -> Unit, onBalance: (CampusBalance) -> Unit) {
    var browser by remember { mutableStateOf<WebView?>(null) }
    var options by remember { mutableStateOf<List<DormOption>>(emptyList()) }
    var campus by remember { mutableStateOf<DormOption?>(null) }
    var building by remember { mutableStateOf<DormOption?>(null) }
    var choosing by remember { mutableStateOf(repository.store.selection == null) }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var serviceReady by remember { mutableStateOf(false) }
    var loginPage by remember { mutableStateOf(false) }
    var showVerification by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var success by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var requestJob by remember { mutableStateOf<Job?>(null) }
    var requestGeneration by remember { mutableLongStateOf(0L) }

    fun invalidateRequest() {
        requestGeneration++
        requestJob?.cancel()
        requestJob = null
        busy = false
    }

    fun <T> request(read: suspend (WebView) -> T, apply: (T) -> Unit) {
        if (busy || !serviceReady) return
        val view = browser ?: return
        val generation = ++requestGeneration
        busy = true
        error = null
        success = null
        requestJob = scope.launch {
            try {
                val result = read(view)
                if (generation == requestGeneration && browser === view) apply(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (generation == requestGeneration && browser === view) {
                    error = failure.message ?: "学校服务查询失败"
                    if (failure is OfficialCampusLifeRepository.VerificationRequired) showVerification = true
                }
            } finally {
                if (generation == requestGeneration) busy = false
            }
        }
    }

    fun readBalance(selection: DormSelection) {
        request({ repository.readElectricity(it, selection) }) { balance ->
            browser?.reportCampusAuthentication()
            if (repository.store.selection != selection) repository.store.selection = selection
            if (repository.store.saveElectricityIfCurrent(selection, balance)) {
                choosing = false
                options = emptyList()
                showVerification = false
                onBalance(balance)
                success = "余额已更新"
            }
        }
    }

    fun startSelection() {
        request({ repository.campuses(it) }) {
            choosing = true
            campus = null
            building = null
            options = it
            if (it.isEmpty()) error = "学校暂未返回校区，请重试"
        }
    }

    LaunchedEffect(browser, loading) {
        val view = browser ?: return@LaunchedEffect
        if (!loading) return@LaunchedEffect
        kotlinx.coroutines.delay(CampusNetworkAdvisor.PAGE_MILLIS)
        view.stopLoading()
        loading = false
        error = "连接学校电费服务超时，请重试"
    }

    Dialog(onDismiss) {
        val window = (LocalView.current.parent as DialogWindowProvider).window
        SideEffect { window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT) }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().imePadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row {
                    Text("宿舍电费", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onDismiss) { Text("关闭") }
                }
                CampusConnectionActions(OfficialCampusLifeRepository.ELECTRIC_PAGE, busy || loading, error != null,
                    onReload = { browser?.loadUrl(it) }, enabled = !busy)
                if (busy || loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                success?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

                if (loginPage && !showVerification) {
                    val scroll = rememberScrollState()
                    Column(Modifier.weight(1f).verticalScroll(scroll)) {
                        NwpuNativeLoginPanel(browser, loading, onSubmitted = { error = null }, onError = { error = it },
                            onVerificationRequested = { showVerification = true }, scrollState = scroll)
                    }
                } else if (showVerification) {
                    Text("在下方学校页面完成验证，返回服务后会自动继续。", style = MaterialTheme.typography.bodySmall)
                    if (loginPage) TextButton(onClick = { showVerification = false }) { Text("返回应用登录") }
                    TextButton(onClick = { browser?.loadUrl(CampusNetwork.routes.resolve(OfficialCampusLifeRepository.ELECTRIC_PAGE)) }) { Text("重连电费服务") }
                } else if (serviceReady) {
                    if (choosing) {
                        Text(if (campus == null) "选择校区" else if (building == null) "选择楼栋 · ${campus?.name}"
                            else "选择房间 · ${building?.name}")
                        TextButton(onClick = ::startSelection, enabled = !busy) { Text("从校区重新选择") }
                        LazyColumn(Modifier.weight(1f)) {
                            items(options, key = { it.value }) { option ->
                                TextButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                                    val selectedCampus = campus
                                    val selectedBuilding = building
                                    when {
                                        selectedCampus == null -> request({ repository.buildings(option, it) }) {
                                            campus = option
                                            options = it
                                            if (it.isEmpty()) error = "该校区暂未返回楼栋"
                                        }
                                        selectedBuilding == null -> request({ repository.rooms(selectedCampus, option, it) }) {
                                            building = option
                                            options = it
                                            if (it.isEmpty()) error = "该楼栋暂未返回房间"
                                        }
                                        else -> readBalance(DormSelection(selectedCampus, selectedBuilding, option))
                                    }
                                }) { Text(option.name) }
                            }
                        }
                    } else {
                        val selected = repository.store.selection
                        selected?.let { Text("${it.campus.name} · ${it.building.name} · ${it.room.name}") }
                        BalanceText(repository.store.electricity)
                        Row {
                            TextButton(onClick = ::startSelection, enabled = !busy) { Text("更换宿舍") }
                            TextButton(onClick = { selected?.let(::readBalance) }, enabled = !busy && selected != null) { Text("刷新余额") }
                        }
                    }
                    if (error != null) TextButton(onClick = { showVerification = true }) { Text("查看学校验证页") }
                } else if (!loading) {
                    TextButton(onClick = { browser?.loadUrl(CampusNetwork.routes.resolve(OfficialCampusLifeRepository.ELECTRIC_PAGE)) }) { Text("重新连接") }
                }

                OfficialServiceBrowser(
                    OfficialCampusLifeRepository.ELECTRIC_PAGE,
                    if (showVerification) Modifier.weight(1f) else Modifier.height(1.dp),
                    serviceKey = "electricity", visible = showVerification,
                    onBrowser = { if (browser !== it) invalidateRequest(); browser = it },
                    onLoading = {
                        loading = it
                        if (it) { invalidateRequest(); serviceReady = false; error = null }
                    },
                    onError = { error = it },
                    onVerificationRequired = { error = it; showVerification = true },
                    onLoaded = { view ->
                        val url = view.url.orEmpty()
                        loginPage = NwpuAuthPolicy.isCasPasswordPage(url)
                        serviceReady = NwpuWebVpnRouter.host(url) == "yktapp.nwpu.edu.cn"
                        if (!loginPage && NwpuAuthPolicy.isSchoolVerificationPage(url)) {
                            showVerification = true
                            error = campusVerificationHint(url)
                        }
                        showVerification = !loginPage && !serviceReady
                        if (serviceReady) {
                            val selection = repository.store.selection
                            if (choosing || selection == null) startSelection() else readBalance(selection)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun NetworkServiceDialog(repository: OfficialCampusLifeRepository, onDismiss: () -> Unit, onBalance: (CampusBalance) -> Unit) {
    val cardRepo = remember { OfficialCardAccountRepository() }
    var useSelfService by remember { mutableStateOf(false) }
    var selfServiceEntry by remember { mutableStateOf(OfficialCampusLifeRepository.NETWORK_SSO_PAGE) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var queryBusy by remember { mutableStateOf(false) }
    var loginPage by remember { mutableStateOf(false) }
    var casPage by remember { mutableStateOf(false) }
    var showVerification by remember { mutableStateOf(false) }
    var success by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var portalPackageName by remember { mutableStateOf<String?>(null) }
    var portalFallbackUrl by remember { mutableStateOf<String?>(null) }
    var networkGeneration by remember { mutableLongStateOf(0L) }
    var mainFrameFailed by remember { mutableStateOf(false) }
    var verificationRequired by remember { mutableStateOf(false) }
    var balanceRead by remember { mutableStateOf<Job?>(null) }
    val sessionGeneration by NwpuSession.events.collectAsState()
    val scope = rememberCoroutineScope()

    fun cancelRead() {
        balanceRead?.cancel()
        balanceRead = null
        queryBusy = false
        networkGeneration++
    }

    fun switchToSelfService(preferredUrl: String? = null) {
        cancelRead()
        browser = null
        loading = true
        mainFrameFailed = false
        verificationRequired = false
        loginPage = false
        casPage = false
        showVerification = false
        error = null
        success = null
        selfServiceEntry = preferredUrl?.takeIf(NwpuAuthPolicy::isOfficialPage)
            ?: portalFallbackUrl?.takeIf(NwpuAuthPolicy::isOfficialPage)
            ?: OfficialCampusLifeRepository.NETWORK_SSO_PAGE
        useSelfService = true
    }

    fun switchToPortal() {
        cancelRead()
        browser = null
        loading = true
        mainFrameFailed = false
        verificationRequired = false
        loginPage = false
        casPage = false
        showVerification = false
        error = null
        success = null
        useSelfService = false
    }

    LaunchedEffect(sessionGeneration, browser, loading, showVerification, useSelfService) {
        val view = browser ?: return@LaunchedEffect
        if (!loading && !showVerification && view.claimCampusSessionRefresh(sessionGeneration)) {
            val target = if (useSelfService) selfServiceEntry else OfficialCardAccountRepository.PORTAL_URL
            view.loadUrl(CampusNetwork.routes.resolve(target))
        }
    }
    LaunchedEffect(browser, loading, useSelfService) {
        val view = browser ?: return@LaunchedEffect
        if (!loading) return@LaunchedEffect
        kotlinx.coroutines.delay(CampusNetworkAdvisor.PAGE_MILLIS)
        mainFrameFailed = true
        loading = false
        view.stopLoading()
        error = if (useSelfService) "深澜自助检查超时，可切换 443 直连首页或门户查询。" else "翱翔门户检查超时，可切换深澜自助网页重试。"
    }
    fun invalidateNetwork() {
        cancelRead()
        repository.store.invalidateNetworkAccount()
        NwpuSession.networkAccountChanged()
    }

    fun readPortalNetworkFee(view: WebView) {
        if (loading || mainFrameFailed) return
        val generation = networkGeneration
        val startAcctRev = NwpuSession.accountChanges.value
        val accountRevision = repository.store.networkAccountRevision
        balanceRead?.cancel()
        queryBusy = true
        error = null
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val fee = cardRepo.networkFee(view)
                if (loading || mainFrameFailed || browser !== view || networkGeneration != generation ||
                    NwpuSession.accountChanges.value != startAcctRev ||
                    repository.store.networkAccountRevision != accountRevision
                ) return@launch
                portalFallbackUrl = fee.portalUrl.takeIf(NwpuAuthPolicy::isOfficialPage)
                portalPackageName = fee.packageName.ifBlank { null }
                val balance = CampusBalanceParser.networkFromPortal(fee, System.currentTimeMillis())
                view.reportCampusAuthentication()
                val writeRevision = repository.store.networkAccountRevision
                if (!repository.store.saveNetworkIfCurrent(writeRevision, balance)) return@launch
                onBalance(balance)
                showVerification = false
                error = null
                success = buildString {
                    append("网费余额：${balance.amount} 元")
                    if (balance.detail.isNotBlank()) append("（${balance.detail}）")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (sessionExpired: OfficialCardAccountRepository.SessionRequiredException) {
                if (browser === view && generation == networkGeneration) {
                    error = sessionExpired.message
                    showVerification = true
                }
            } catch (failure: Exception) {
                if (browser === view && generation == networkGeneration) {
                    error = (failure.message ?: "门户网费接口暂不可用") + "。可尝试切换「深澜自助网页」查询。"
                }
            } finally {
                if (generation == networkGeneration) queryBusy = false
            }
        }
        balanceRead = job
        job.invokeOnCompletion { if (balanceRead === job) balanceRead = null }
        job.start()
    }

    fun readSelfServiceBalance(view: WebView) {
        if (loading || mainFrameFailed) return
        val generation = networkGeneration
        val startAcctRev = NwpuSession.accountChanges.value
        val accountRevision = repository.store.networkAccountRevision
        val pageUrl = view.url
        balanceRead?.cancel()
        queryBusy = true
        error = null
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val balance = try {
                repository.readNetworkBalanceWithWait(view)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (browser === view && generation == networkGeneration) error = "网费读取中断，请重开服务页后重试"
                return@launch
            } finally {
                if (generation == networkGeneration) queryBusy = false
            }
            if (loading || mainFrameFailed || browser !== view || networkGeneration != generation ||
                NwpuSession.accountChanges.value != startAcctRev ||
                view.url != pageUrl || NwpuAuthPolicy.isNetworkLoginPage(view.url)
            ) return@launch
            if (balance != null) {
                if (!repository.store.saveNetworkIfCurrent(accountRevision, balance)) return@launch
                onBalance(balance)
                showVerification = false
                error = null
                success = "网费余额已更新：${balance.amount} 元（深澜自助）"
            } else {
                error = "页面尚未返回可唯一识别的人民币余额；上次结果保持不变。可打开学校页面确认登录后点「读取余额」。"
            }
        }
        balanceRead = job
        job.invokeOnCompletion { if (balanceRead === job) balanceRead = null }
        job.start()
    }

    Dialog(onDismiss) {
        val dialogWindow = (LocalView.current.parent as DialogWindowProvider).window
        SideEffect {
            dialogWindow.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(Spacing.md).fillMaxSize().imePadding(), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (useSelfService) "深澜自助服务" else "校园网费查询", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onDismiss) { Text("关闭") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    FilterChip(!useSelfService, onClick = { if (useSelfService) switchToPortal() }, label = { Text("翱翔门户（推荐）") })
                    FilterChip(useSelfService, onClick = { if (!useSelfService) switchToSelfService() }, label = { Text("深澜自助网页") })
                }
                val activeEntry = if (useSelfService) selfServiceEntry else OfficialCardAccountRepository.PORTAL_URL
                val nativeLoginVisible = (loginPage || casPage) && !mainFrameFailed
                val browserVisible = !loading && (!mainFrameFailed || verificationRequired) &&
                    (showVerification || (!nativeLoginVisible && useSelfService && error != null))
                val nativeScroll = rememberScrollState()
                if (nativeLoginVisible && !showVerification) Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(nativeScroll)
                ) {
                    NwpuNativeLoginPanel(
                        browser, loading, onSubmitted = { error = null }, onError = { error = it },
                        network = useSelfService && loginPage,
                        onLoginStarted = ::invalidateNetwork, onVerificationRequested = { showVerification = true },
                        scrollState = nativeScroll
                    )
                }
                CampusConnectionActions(activeEntry, loading || queryBusy, error != null, onReload = { browser?.loadUrl(it) })
                if (loading || queryBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    TextButton(
                        onClick = { browser?.let { if (useSelfService) readSelfServiceBalance(it) else readPortalNetworkFee(it) } },
                        enabled = !loading && !queryBusy && !mainFrameFailed && !loginPage && !casPage,
                    ) { Text(if (useSelfService) "读取余额" else "刷新门户网费") }
                    TextButton(onClick = {
                        browser?.loadUrl(CampusNetwork.routes.resolve(activeEntry))
                    }) { Text("重开当前页") }
                    if (useSelfService && selfServiceEntry != OfficialCampusLifeRepository.NETWORK_PAGE) {
                        TextButton(onClick = { switchToSelfService(OfficialCampusLifeRepository.NETWORK_PAGE) }) {
                            Text("改用 443 首页")
                        }
                    }
                    if (!useSelfService) {
                        TextButton(onClick = { switchToSelfService() }) { Text("自助改套餐 / 详情") }
                    }
                }
                if (!nativeLoginVisible || showVerification) {
                    TextButton(onClick = { showVerification = !showVerification }) {
                        Text(if (nativeLoginVisible) {
                            if (showVerification) "返回应用登录表单" else "打开学校验证页"
                        } else if (showVerification) "收起学校页面" else "查看学校页面 / 验证")
                    }
                }
                success?.let { StatusBanner(NoticeKind.SUCCESS.tone, it) }
                portalPackageName?.takeIf { !useSelfService }?.let { pkg ->
                    Text("当前套餐：$pkg", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                error?.let { StatusBanner(NoticeKind.ERROR.tone, it) }
                if (!browserVisible && !(nativeLoginVisible && !showVerification)) {
                    Spacer(Modifier.weight(1f))
                }
                val webModifier = if (browserVisible) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth().height(1.dp)
                if (!useSelfService) {
                    NwpuCampusServiceBrowser(
                        serviceKey = "portal-netfee",
                        entryUrl = OfficialCardAccountRepository.PORTAL_URL,
                        modifier = webModifier,
                        isServicePage = cardRepo::isPortalReady,
                        allowPaymentNavigation = { false },
                        allowSessionRefresh = !loading && !queryBusy && !showVerification,
                        onBrowser = { browser = it },
                        onPageStarted = {
                            loading = true
                            mainFrameFailed = false
                            verificationRequired = false
                            error = null
                            success = null
                            cancelRead()
                        },
                        onPageLoaded = { view, url ->
                            loading = false
                            casPage = NwpuAuthPolicy.isCasPasswordPage(url)
                            loginPage = false
                            when {
                                casPage -> invalidateNetwork()
                                NwpuAuthPolicy.isSchoolVerificationPage(url) -> {
                                    showVerification = true
                                    error = campusVerificationHint(url)
                                }
                                cardRepo.isPortalReady(url) -> readPortalNetworkFee(view)
                            }
                        },
                        onHttpVerificationRequired = {
                            mainFrameFailed = true
                            verificationRequired = true
                            loading = false
                            showVerification = true
                            error = it
                        },
                        onPageFailure = {
                            mainFrameFailed = true
                            loading = false
                            error = it
                        },
                    )
                } else {
                    OfficialServiceBrowser(
                        url = selfServiceEntry,
                        modifier = webModifier,
                        onBrowser = {
                            if (it == null) cancelRead()
                            browser = it
                        },
                        serviceKey = "network-account",
                        visible = browserVisible,
                        onVerificationRequired = {
                            mainFrameFailed = true
                            verificationRequired = true
                            loading = false
                            showVerification = true
                            error = it
                        },
                        onError = { mainFrameFailed = true; verificationRequired = false; loading = false; error = it },
                        onLoading = {
                            loading = it
                            if (it) {
                                success = null
                                cancelRead()
                                mainFrameFailed = false
                                verificationRequired = false
                                error = null
                            }
                        },
                        onLoaded = {
                            loginPage = NwpuAuthPolicy.isNetworkPasswordPage(it.url.orEmpty())
                            casPage = NwpuAuthPolicy.isCasPasswordPage(it.url.orEmpty())
                            if (loginPage || casPage) invalidateNetwork()
                            else if (NwpuAuthPolicy.isSchoolVerificationPage(it.url) || NwpuAuthPolicy.isNetworkLoginPage(it.url)) {
                                showVerification = true
                                error = campusVerificationHint(it.url)
                            } else if (!mainFrameFailed) readSelfServiceBalance(it)
                        },
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OfficialServiceBrowser(url: String, modifier: Modifier, onBrowser: (WebView?) -> Unit, onError: (String) -> Unit,
    onLoading: (Boolean) -> Unit = {}, onLoaded: (WebView) -> Unit = {},
    onVerificationRequired: (String) -> Unit = onError,
    serviceKey: String? = null, visible: Boolean = true) {
    var rendererGeneration by remember(url, serviceKey) { mutableIntStateOf(0) }
    var rendererExits by remember(url, serviceKey) { mutableIntStateOf(0) }
    val currentView = remember { arrayOfNulls<WebView>(1) }
    key(url, serviceKey, rendererGeneration) {
    AndroidView(factory = { context ->
        val autoLoad = rendererExits <= 1
        val reused = serviceKey != null && NwpuWebViewPool.peek(serviceKey) != null
        val serviceView = if (serviceKey == null) WebView(context) else NwpuWebViewPool.obtain(context, serviceKey, url, loadHome = false)
        currentView[0] = serviceView
        if (!reused) serviceView.markCampusSessionCurrent()
        serviceView.apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            settings.allowFileAccess = false; settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.saveFormData = false
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : NwpuWebViewClient(onRendererGone = onGone@{ gone ->
                if (currentView[0] !== gone) return@onGone
                currentView[0] = null
                onBrowser(null)
                onLoading(false)
                rendererExits++
                onError(if (rendererExits <= 1) "学校页面已中断，正在重新连接" else "学校页面连续停止，请重新打开服务页")
                rendererGeneration++
            }) {
                private var failed = false
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    if (currentView[0] !== view) return
                    failed = false
                    view.setTag(com.example.npucourse.R.id.campus_service_ready_url, null)
                    view.observeCampusLogin(url)
                    onLoading(true)
                    if (!NwpuAuthPolicy.isOfficialPage(url)) {
                        failed = true; view.stopLoading(); onLoading(false); onError("已阻止未经允许的学校服务跳转")
                    }
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.isForMainFrame &&
                    (currentView[0] !== view || !NwpuAuthPolicy.isOfficialPage(request.url.toString()))
                override fun onPageFinished(view: WebView, url: String) {
                    if (currentView[0] !== view || view.url != url || failed) return
                    fun loaded() {
                        if (currentView[0] !== view || view.url != url || failed) return
                        view.observeInteractiveCampusLogin(url)
                        CookieManager.getInstance().flush()
                        view.setTag(com.example.npucourse.R.id.campus_service_ready_url, url)
                        onLoading(false)
                        onLoaded(view)
                    }
                    if (NwpuAuthPolicy.isCasPasswordPage(url)) {
                        val guard = context.assets.open("nwpu-login-guard.js").bufferedReader().use { it.readText() }
                        view.evaluateJavascript(guard) { result ->
                            if (currentView[0] !== view || view.url != url || failed) return@evaluateJavascript
                            if (result in setOf("\"ready\"", "\"loading\"", "\"failed\"")) {
                                loaded()
                            } else {
                                failed = true
                                onLoading(false)
                                onError("学校加密登录表单未加载，请重开服务页")
                            }
                        }
                    } else loaded()
                }
                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    // 不直接抛状态码：对用户来说"412"没有任何可执行信息
                    if (currentView[0] === view && request.isForMainFrame && request.url.toString() == view.url) {
                        failed = true
                        onLoading(false)
                        if (response.statusCode in setOf(403, 412)) {
                            onVerificationRequired("学校限制了本次访问，请在学校页面查看原因或完成验证（${response.statusCode}）")
                        } else onError(
                            when (response.statusCode) {
                                in 500..599 -> "学校服务器暂时故障，请稍后再试；上次余额保持不变"
                                else -> "学校服务没有正常返回（${response.statusCode}），请重试；上次余额保持不变"
                            }
                        )
                    }
                }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (currentView[0] === view && request.isForMainFrame && request.url.toString() == view.url) {
                        failed = true; onLoading(false)
                        onError(
                            CampusNetworkAdvisor.webError(
                                error.errorCode,
                                error.description?.toString(),
                                request.url?.host,
                                CampusNetwork.environment.value,
                            )
                        )
                    }
                }
                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                    handler.cancel()
                    if (currentView[0] !== view) return
                    failed = true; onLoading(false); onError("学校服务证书验证失败，已停止加载")
                }
            }
            onBrowser(this)
            val cachedUrl = getTag(com.example.npucourse.R.id.campus_service_ready_url) as? String
            val desiredUrl = CampusNetwork.routes.resolve(url)
            val matchesTarget = cachedUrl != null &&
                NwpuWebVpnRouter.isWrapped(cachedUrl) == NwpuWebVpnRouter.isWrapped(desiredUrl) &&
                NwpuWebVpnRouter.toDirect(cachedUrl)?.substringBefore('?') ==
                NwpuWebVpnRouter.toDirect(desiredUrl)?.substringBefore('?')
            if (autoLoad && cachedUrl != null && matchesTarget && cachedUrl == this.url && progress == 100) {
                webViewClient.onPageFinished(this, cachedUrl)
            } else if (autoLoad) { onLoading(true); loadUrl(desiredUrl) }
        }
    }, modifier = modifier.fillMaxWidth(), update = { view ->
        view.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }, onRelease = { view ->
        if (currentView[0] === view) { currentView[0] = null; onBrowser(null) }
        if (NwpuWebViewPool.isDiscarded(view)) return@AndroidView
        view.stopLoading()
        view.webViewClient = object : NwpuWebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame
        }
        if (serviceKey == null) view.destroy()
    })
    }
}

private var lastElectricityReadSession: Pair<Long, Long>? = null
