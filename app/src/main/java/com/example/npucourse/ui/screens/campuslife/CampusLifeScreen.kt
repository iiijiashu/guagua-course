package com.example.npucourse.ui.screens.campuslife

import android.annotation.SuppressLint
import android.Manifest
import android.os.Build
import android.content.pm.PackageManager
import android.webkit.*
import android.graphics.Bitmap
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.data.auth.NwpuWebViewClient
import com.example.npucourse.domain.campuslife.*
import com.example.npucourse.data.repository.OfficialCampusLifeRepository
import com.example.npucourse.notification.ElectricityBalanceWorker
import com.example.npucourse.ui.screens.importer.NwpuLoginDialog
import com.example.npucourse.ui.screens.importer.NwpuNativeLoginPanel
import com.example.npucourse.ui.screens.campus.claimCampusSessionRefresh
import com.example.npucourse.ui.screens.campus.markCampusSessionCurrent
import com.example.npucourse.ui.screens.campus.observeCampusLogin
import com.example.npucourse.ui.screens.campus.reportCampusAuthentication
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CampusLifeScreen(onBack: () -> Unit, onOpenRecharge: () -> Unit = {}) {
    val context = LocalContext.current
    val repository = remember(context) { OfficialCampusLifeRepository(context) }
    var electricity by remember { mutableStateOf(repository.store.electricity) }
    var network by remember { mutableStateOf(repository.store.network) }
    val accountRevision by NwpuSession.accountChanges.collectAsState()
    LaunchedEffect(accountRevision) { network = repository.store.network }
    var selection by remember { mutableStateOf(repository.store.selection) }
    var electricDialog by remember { mutableStateOf(false) }
    var networkDialog by remember { mutableStateOf(false) }
    var login by remember { mutableStateOf(false) }
    var reminders by remember { mutableStateOf(repository.store.remindersEnabled) }
    var yuanThreshold by remember { mutableStateOf(repository.store.yuanThreshold) }
    var kwhThreshold by remember { mutableStateOf(repository.store.kwhThreshold) }
    var message by remember { mutableStateOf(repository.store.lastElectricityError) }
    // 阈值保存的提示要显示在阈值卡片里：之前塞进第一张卡，用户在页面底部点保存，
    // 结果出现在头顶屏幕外，只会觉得"没反应"
    var thresholdNotice by remember { mutableStateOf<String?>(null) }
    var thresholdNoticeIsError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var notificationAllowed by remember { mutableStateOf(Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> notificationAllowed = granted }
    val scope = rememberCoroutineScope()
    fun refresh() {
        if (busy) return
        busy = true
        scope.launch {
            try {
                electricity = repository.electricity()
                message = null
                repository.store.lastElectricityError = null
                ElectricityBalanceWorker.notifyIfLow(context, electricity!!)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { message = failure.message ?: "电费查询失败，上次结果保持不变"; repository.store.lastElectricityError = message }
            finally { busy = false }
        }
    }
    val sessionGeneration by NwpuSession.events.collectAsState()
    var electricityGeneration by remember { mutableLongStateOf(-1L) }
    LaunchedEffect(sessionGeneration, busy, electricDialog) {
        if (!busy && !electricDialog && selection != null && electricityGeneration < sessionGeneration) {
            electricityGeneration = sessionGeneration
            refresh()
        }
    }
    if (login) NwpuLoginDialog({ login = false }, { login = false; electricDialog = true })
    if (electricDialog) ElectricityServiceDialog(repository, onDismiss = {
        electricDialog = false; selection = repository.store.selection; electricity = repository.store.electricity
    }, onBalance = {
        electricity = it; selection = repository.store.selection; ElectricityBalanceWorker.notifyIfLow(context, it)
    })
    if (networkDialog) NetworkServiceDialog(repository, { networkDialog = false }, { network = it })
    Scaffold(topBar = {
        TopAppBar(title = { Text("校园生活") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
        })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("宿舍电费", style = MaterialTheme.typography.titleLarge)
                        Text(selection?.let { "${it.campus.name} · ${it.building.name} · ${it.room.name}" } ?: "尚未选择宿舍")
                        BalanceText(electricity)
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        Row {
                            TextButton(onClick = { electricDialog = true }) { Text("选择宿舍 / 应用内验证") }
                            TextButton(onClick = ::refresh, enabled = selection != null && !busy) { Text("刷新") }
                        }
                        TextButton(onClick = { login = true }) { Text("账号密码登录门户") }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("校园卡", style = MaterialTheme.typography.titleLarge)
                        Text("经翱翔门户免密进入一卡通聚合支付，支付宝/微信充值无需卡密码。", style = MaterialTheme.typography.bodySmall)
                        Button(onClick = onOpenRecharge) { Text("去充值 / 查余额") }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("网费余额", style = MaterialTheme.typography.titleLarge)
                        BalanceText(network)
                        Text("连接学校深澜自助服务，网络账户可能使用独立密码。", style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { networkDialog = true }) { Text("查询网费余额") }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row {
                            Text("低电费提醒", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            Switch(reminders, {
                                reminders = it; repository.store.remindersEnabled = it; ElectricityBalanceWorker.schedule(context)
                                if (it && !notificationAllowed && Build.VERSION.SDK_INT >= 33) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            })
                        }
                        if (reminders && !notificationAllowed) TextButton(onClick = {
                            context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
                        }) { Text("通知未允许 · 打开通知设置") }
                        OutlinedTextField(yuanThreshold, { yuanThreshold = it }, label = { Text("人民币阈值（元）") }, singleLine = true)
                        OutlinedTextField(kwhThreshold, { kwhThreshold = it }, label = { Text("剩余电量阈值（度）") }, singleLine = true)
                        TextButton(onClick = {
                            val yuan = yuanThreshold.toBigDecimalOrNull(); val kwh = kwhThreshold.toBigDecimalOrNull()
                            if (yuan == null || kwh == null || yuan.signum() <= 0 || kwh.signum() <= 0 || yuan > java.math.BigDecimal("100000") || kwh > java.math.BigDecimal("100000")) {
                                thresholdNotice = "提醒阈值需为大于 0 且不超过 100000 的数字"
                                thresholdNoticeIsError = true
                            } else {
                                repository.store.yuanThreshold = yuan.toPlainString(); repository.store.kwhThreshold = kwh.toPlainString()
                                thresholdNotice = "提醒阈值已保存"
                                thresholdNoticeIsError = false
                            }
                        }) { Text("保存阈值") }
                        thresholdNotice?.let {
                            Text(
                                (if (thresholdNoticeIsError) "" else "✓ ") + it,
                                color = if (thresholdNoticeIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text("后台每 6 小时尝试查询，受手机后台调度影响；持续低余额每天最多提醒一次。查询失败保留旧结果，不按零余额提醒。请允许通知。", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun BalanceText(balance: CampusBalance?) {
    if (balance == null) Text("暂无真实查询结果") else {
        Text("${balance.amount} ${balance.unit.label}", style = MaterialTheme.typography.headlineMedium)
        Text("上次查询：${Instant.ofEpochMilli(balance.fetchedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))} · 以刷新结果为准", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ElectricityServiceDialog(repository: OfficialCampusLifeRepository, onDismiss: () -> Unit, onBalance: (CampusBalance) -> Unit) {
    var browser by remember { mutableStateOf<WebView?>(null) }
    var options by remember { mutableStateOf<List<DormOption>>(emptyList()) }
    var campus by remember { mutableStateOf(repository.store.selection?.campus) }
    var building by remember { mutableStateOf(repository.store.selection?.building) }
    var room by remember { mutableStateOf(repository.store.selection?.room) }
    var level by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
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
        if (busy) return
        val view = browser ?: run { error = "请先打开学校服务页"; return }
        val generation = ++requestGeneration
        busy = true; error = null
        requestJob = scope.launch {
            try {
                val result = read(view)
                if (generation == requestGeneration && browser === view) apply(result)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (generation == requestGeneration && browser === view) error = failure.message ?: "学校服务查询失败"
            } finally { if (generation == requestGeneration) busy = false }
        }
    }
    Dialog(onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(8.dp)) {
                Row { Text("宿舍电费服务", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge); TextButton(onDismiss) { Text("关闭") } }
                Text("下方为学校官方页面。完成登录或安全验证后，点击读取校区；这里只执行余额查询。", style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { request({ repository.campuses(it) }) {
                        options = it; level = 0; campus = null; building = null; room = null
                    } }, enabled = !busy) { Text("读取校区") }
                    TextButton(onClick = { browser?.loadUrl(OfficialCampusLifeRepository.ELECTRIC_PAGE) }, enabled = !busy) { Text("重开验证页") }
                    Button(onClick = { request({ view ->
                        val selected = DormSelection(campus ?: error("请选择校区"), building ?: error("请选择楼栋"), room ?: error("请选择房间"))
                        if (repository.store.selection != selected) repository.store.selection = selected
                        repository.electricity(view)
                    }) {
                        onBalance(it)
                        error = "真实余额已更新，可关闭返回"
                    } }, enabled = !busy && campus != null && building != null && room != null) { Text("查询余额") }
                }
                Text(listOfNotNull(campus?.name, building?.name, room?.name).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (options.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 180.dp)) {
                    items(options, key = { it.value }) { option ->
                        TextButton(onClick = {
                            when (level) {
                                0 -> request({ repository.buildings(option, it) }) {
                                    campus = option; building = null; room = null; options = it; level = 1
                                }
                                1 -> request({ repository.rooms(campus ?: error("请选择校区"), option, it) }) {
                                    building = option; room = null; options = it; level = 2
                                }
                                else -> { room = option; options = emptyList() }
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(option.name) }
                    }
                }
                OfficialServiceBrowser(OfficialCampusLifeRepository.ELECTRIC_PAGE, Modifier.weight(1f), onBrowser = {
                    if (browser !== it) invalidateRequest()
                    browser = it
                }, onLoading = { if (it) { invalidateRequest(); error = null } }, onError = { error = it })
            }
        }
    }
}

@Composable
private fun NetworkServiceDialog(repository: OfficialCampusLifeRepository, onDismiss: () -> Unit, onBalance: (CampusBalance) -> Unit) {
    var browser by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loginPage by remember { mutableStateOf(false) }
    var casPage by remember { mutableStateOf(false) }
    var showVerification by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var networkGeneration by remember { mutableLongStateOf(0L) }
    var mainFrameFailed by remember { mutableStateOf(false) }
    var verificationRequired by remember { mutableStateOf(false) }
    var balanceRead by remember { mutableStateOf<Job?>(null) }
    val sessionGeneration by NwpuSession.events.collectAsState()
    LaunchedEffect(sessionGeneration, browser, loading, showVerification) {
        val view = browser ?: return@LaunchedEffect
        if (!loading && !showVerification && view.claimCampusSessionRefresh(sessionGeneration)) {
            view.loadUrl(OfficialCampusLifeRepository.NETWORK_PAGE)
        }
    }
    LaunchedEffect(browser, loading) {
        val view = browser ?: return@LaunchedEffect
        if (!loading) return@LaunchedEffect
        kotlinx.coroutines.delay(20_000)
        mainFrameFailed = true
        loading = false
        view.stopLoading()
        error = "网费登录检查超时，请重开服务页。上次余额仍可查看。"
    }
    fun invalidateNetwork() {
        balanceRead?.cancel()
        networkGeneration++
        repository.store.invalidateNetworkAccount()
        NwpuSession.networkAccountChanged()
    }
    val scope = rememberCoroutineScope()
    fun readBalance(view: WebView) {
        if (loading || mainFrameFailed) return
        val generation = networkGeneration
        val accountRevision = repository.store.networkAccountRevision
        val pageUrl = view.url
        balanceRead?.cancel()
        balanceRead = scope.launch {
            val balance = try {
                repository.readNetworkBalance(view)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (browser === view && generation == networkGeneration) error = "网费读取中断，请重开服务页后重试"
                return@launch
            }
            if (loading || mainFrameFailed || browser !== view || networkGeneration != generation ||
                view.url != pageUrl || NwpuAuthPolicy.isNetworkPasswordPage(view.url.orEmpty())
            ) return@launch
            if (balance != null) {
                if (!repository.store.saveNetworkIfCurrent(accountRevision, balance)) return@launch
                onBalance(balance)
                view.reportCampusAuthentication()
                showVerification = false
                error = "网费余额已更新，可关闭返回"
            } else error = "官方页面尚未提供可唯一识别的人民币余额字段；上次结果保持不变。请完成登录并进入账户余额页面后重试。"
        }
    }
    Dialog(onDismiss) {
        val dialogWindow = (LocalView.current.parent as DialogWindowProvider).window
        SideEffect {
            // Compose 1.7.6 ignores the available height when platform width is disabled.
            // Keep platform measurement and request a full-size window within system bounds.
            dialogWindow.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(8.dp).fillMaxSize()) {
                Row { Text("网费自助服务", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge); TextButton(onDismiss) { Text("关闭") } }
                val nativeLoginVisible = (loginPage || casPage) && !mainFrameFailed
                val nativeScroll = rememberScrollState()
                if (nativeLoginVisible && !showVerification) Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(nativeScroll)
                ) {
                    NwpuNativeLoginPanel(
                        browser, loading, onSubmitted = { error = null }, onError = { error = it }, network = loginPage,
                        onLoginStarted = ::invalidateNetwork, onVerificationRequested = { showVerification = true },
                        scrollState = nativeScroll
                    )
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row {
                    TextButton(onClick = { browser?.let(::readBalance) },
                        enabled = !loading && !mainFrameFailed && !loginPage && !casPage) { Text("读取余额") }
                    TextButton(onClick = { browser?.loadUrl(OfficialCampusLifeRepository.NETWORK_PAGE) }) { Text("重开服务页") }
                }
                if (!nativeLoginVisible || showVerification) TextButton(onClick = { showVerification = !showVerification }) {
                    Text(if (nativeLoginVisible) {
                        if (showVerification) "返回应用登录表单" else "打开学校验证页"
                    } else if (showVerification) "收起学校页面" else "查看学校验证或账户页")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                OfficialServiceBrowser(OfficialCampusLifeRepository.NETWORK_PAGE,
                    if (nativeLoginVisible && !showVerification) Modifier.height(1.dp) else Modifier.weight(1f), onBrowser = {
                    if (it == null) { balanceRead?.cancel(); networkGeneration++ }
                    browser = it
                },
                    serviceKey = "network-account", visible = showVerification && !loading && (!mainFrameFailed || verificationRequired),
                    onVerificationRequired = {
                        mainFrameFailed = true
                        verificationRequired = true
                        loading = false
                        showVerification = true
                        error = it
                    },
                    onError = { mainFrameFailed = true; verificationRequired = false; loading = false; error = it }, onLoading = {
                        loading = it
                        if (it) { balanceRead?.cancel(); networkGeneration++; mainFrameFailed = false; verificationRequired = false; error = null }
                    }, onLoaded = {
                    loginPage = NwpuAuthPolicy.isNetworkPasswordPage(it.url.orEmpty())
                    casPage = NwpuAuthPolicy.isCasPasswordPage(it.url.orEmpty())
                    if (loginPage || casPage) invalidateNetwork()
                    else if (!mainFrameFailed) readBalance(it)
                })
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
        val serviceView = if (serviceKey == null) WebView(context) else NwpuWebViewPool.obtain(context, serviceKey, url, loadHome = false)
        currentView[0] = serviceView
        serviceView.markCampusSessionCurrent()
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
                        CookieManager.getInstance().flush()
                        onLoading(false)
                        onLoaded(view)
                    }
                    if (NwpuAuthPolicy.isCasPasswordPage(url)) {
                        val guard = context.assets.open("nwpu-login-guard.js").bufferedReader().use { it.readText() }
                        view.evaluateJavascript(guard) { result ->
                            if (currentView[0] !== view || view.url != url || failed) return@evaluateJavascript
                            if (result in setOf("\"ready\"", "\"loading\"", "\"failed\"")) loaded()
                            else {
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
                        failed = true; onLoading(false); onError("学校服务加载失败，请检查网络")
                    }
                }
                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                    handler.cancel()
                    if (currentView[0] !== view) return
                    failed = true; onLoading(false); onError("学校服务证书验证失败，已停止加载")
                }
            }
            onBrowser(this)
            // Recheck the safe entry rather than timestamping a retained balance as freshly read.
            if (autoLoad) loadUrl(url)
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
