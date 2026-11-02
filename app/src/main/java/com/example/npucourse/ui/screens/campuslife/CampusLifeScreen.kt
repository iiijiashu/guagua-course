package com.example.npucourse.ui.screens.campuslife

import android.annotation.SuppressLint
import android.Manifest
import android.os.Build
import android.content.pm.PackageManager
import android.webkit.*
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.campuslife.*
import com.example.npucourse.data.repository.OfficialCampusLifeRepository
import com.example.npucourse.notification.ElectricityBalanceWorker
import com.example.npucourse.ui.screens.importer.NwpuLoginDialog
import com.example.npucourse.ui.screens.importer.NwpuNativeLoginPanel
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONTokener

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CampusLifeScreen(onBack: () -> Unit, onOpenRecharge: () -> Unit = {}) {
    val context = LocalContext.current
    val repository = remember(context) { OfficialCampusLifeRepository(context) }
    var electricity by remember { mutableStateOf(repository.store.electricity) }
    var network by remember { mutableStateOf(repository.store.network) }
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
    LaunchedEffect(Unit) { if (selection != null) refresh() }
    if (login) NwpuLoginDialog({ login = false }, { login = false; electricDialog = true })
    if (electricDialog) ElectricityServiceDialog(repository, onDismiss = {
        electricDialog = false; selection = repository.store.selection; electricity = repository.store.electricity
    }, onBalance = {
        electricity = it; selection = repository.store.selection; ElectricityBalanceWorker.notifyIfLow(context, it)
    })
    if (networkDialog) NetworkServiceDialog(repository, { networkDialog = false }, { network = it }, { network = null })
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
                        Button(onClick = { repository.store.network = null; network = null; networkDialog = true }) { Text("登录并刷新网费") }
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
    fun request(block: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try { block() } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "学校服务查询失败" }
            finally { busy = false }
        }
    }
    Dialog(onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(8.dp)) {
                Row { Text("宿舍电费服务", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge); TextButton(onDismiss) { Text("关闭") } }
                Text("下方为学校官方页面。完成登录或安全验证后，点击读取校区；这里只执行余额查询。", style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { request { options = repository.campuses(browser); level = 0; campus = null; building = null; room = null } }, enabled = !busy) { Text("读取校区") }
                    TextButton(onClick = { browser?.loadUrl(OfficialCampusLifeRepository.ELECTRIC_PAGE) }, enabled = !busy) { Text("重开验证页") }
                    Button(onClick = { request {
                        val selected = DormSelection(campus ?: error("请选择校区"), building ?: error("请选择楼栋"), room ?: error("请选择房间"))
                        if (repository.store.selection != selected) repository.store.selection = selected
                        onBalance(repository.electricity(browser))
                        error = "真实余额已更新，可关闭返回"
                    } }, enabled = !busy && campus != null && building != null && room != null) { Text("查询余额") }
                }
                Text(listOfNotNull(campus?.name, building?.name, room?.name).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (options.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 180.dp)) {
                    items(options, key = { it.value }) { option ->
                        TextButton(onClick = { request {
                            when (level) {
                                0 -> { campus = option; building = null; room = null; options = repository.buildings(option, browser); level = 1 }
                                1 -> { building = option; room = null; options = repository.rooms(campus!!, option, browser); level = 2 }
                                else -> { room = option; options = emptyList() }
                            }
                        } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(option.name) }
                    }
                }
                OfficialServiceBrowser(OfficialCampusLifeRepository.ELECTRIC_PAGE, Modifier.weight(1f), onBrowser = { browser = it },
                    onLoading = { if (it) error = null }, onError = { error = it })
            }
        }
    }
}

@Composable
private fun NetworkServiceDialog(repository: OfficialCampusLifeRepository, onDismiss: () -> Unit, onBalance: (CampusBalance) -> Unit, onLoginStarted: () -> Unit) {
    var browser by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loginPage by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var networkGeneration by remember { mutableLongStateOf(0L) }
    var mainFrameFailed by remember { mutableStateOf(false) }
    fun invalidateNetwork() { networkGeneration++; repository.store.network = null; onLoginStarted() }
    fun readBalance(view: WebView) {
        if (loading || mainFrameFailed) return
        if (!NwpuAuthPolicy.isOfficialPage(view.url.orEmpty()) || android.net.Uri.parse(view.url).host != "zizhu.nwpu.edu.cn") return
        val generation = networkGeneration
        val pageUrl = view.url
        view.evaluateJavascript("""
            (()=>{
              if(location.origin!=='https://zizhu.nwpu.edu.cn'||document.getElementById('login-form'))return JSON.stringify([]);
              const labels=['账户余额','帐户余额','钱包余额','可用余额','账号余额'];const result=[];
              for(const el of document.querySelectorAll('label,th,dt,span,p,div')){
                if(el.children.length)continue;
                const label=el.textContent.trim().replace(/[:：]$/,'').trim();if(!labels.includes(label))continue;
                const siblings=[el.nextElementSibling,el.parentElement?.nextElementSibling];
                const row=el.closest('tr');if(row)siblings.push(row.lastElementChild);
                for(const sibling of siblings){const value=sibling?.textContent.trim();if(value&&value.length<80)result.push({label,value});}
                const parent=el.parentElement?.textContent.trim().replace(el.textContent,'').trim();if(parent&&parent.length<80)result.push({label,value:parent});
              }
              return JSON.stringify(result.slice(0,30));
            })()
        """.trimIndent()) { raw ->
            if (loading || mainFrameFailed || browser !== view || networkGeneration != generation || view.url != pageUrl || NwpuAuthPolicy.isNetworkPasswordPage(view.url.orEmpty())) return@evaluateJavascript
            val pairs = runCatching { JSONArray(JSONTokener(raw).nextValue() as String) }.getOrNull()
            val balances = (0 until (pairs?.length() ?: 0)).mapNotNull { index ->
                val pair = pairs!!.getJSONObject(index)
                runCatching { CampusBalanceParser.networkVisible(pair.getString("label"), pair.getString("value"), System.currentTimeMillis()) }.getOrNull()
            }.distinctBy { it.amount }
            if (balances.size == 1) {
                repository.store.network = balances.single(); onBalance(balances.single()); error = "网费余额已更新，可关闭返回"
            } else error = "官方页面尚未提供可唯一识别的人民币余额字段；上次结果保持不变。请完成登录并进入账户余额页面后重试。"
        }
    }
    Dialog(onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(8.dp)) {
                Row { Text("网费自助服务", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge); TextButton(onDismiss) { Text("关闭") } }
                if (loginPage) NwpuNativeLoginPanel(browser, loading, onSubmitted = {}, onError = { error = it }, network = true,
                    onLoginStarted = ::invalidateNetwork)
                Text("在下方填写学校图片验证码；网络账户与门户账户可能使用不同密码。", style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { browser?.let(::readBalance) }) { Text("读取余额") }
                    TextButton(onClick = { browser?.loadUrl(OfficialCampusLifeRepository.NETWORK_PAGE) }) { Text("重开服务页") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                OfficialServiceBrowser(OfficialCampusLifeRepository.NETWORK_PAGE, Modifier.weight(1f), onBrowser = { browser = it },
                    onError = { mainFrameFailed = true; error = it }, onLoading = {
                        loading = it
                        if (it) { networkGeneration++; mainFrameFailed = false }
                    }, onLoaded = {
                    loginPage = NwpuAuthPolicy.isNetworkPasswordPage(it.url.orEmpty())
                    if (loginPage) invalidateNetwork()
                    if (!loginPage) readBalance(it)
                })
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OfficialServiceBrowser(url: String, modifier: Modifier, onBrowser: (WebView?) -> Unit, onError: (String) -> Unit,
    onLoading: (Boolean) -> Unit = {}, onLoaded: (WebView) -> Unit = {}) {
    AndroidView(factory = { context ->
        WebView(context).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            settings.allowFileAccess = false; settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.saveFormData = false
            CookieManager.getInstance().setAcceptCookie(true)
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    onLoading(true)
                    if (!NwpuAuthPolicy.isOfficialPage(url)) { view.stopLoading(); onError("已阻止未经允许的学校服务跳转") }
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.isForMainFrame && !NwpuAuthPolicy.isOfficialPage(request.url.toString())
                override fun onPageFinished(view: WebView, url: String) {
                    if (view.url != url) return
                    onLoading(false)
                    if (NwpuAuthPolicy.isCasPasswordPage(url)) {
                        val guard = context.assets.open("nwpu-login-guard.js").bufferedReader().use { it.readText() }
                        view.evaluateJavascript(guard, null)
                    }
                    CookieManager.getInstance().flush(); onLoaded(view)
                }
                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    // 不直接抛状态码：对用户来说"412"没有任何可执行信息
                    if (request.isForMainFrame) {
                        onError(
                            when (response.statusCode) {
                                403, 412 -> "学校服务需要重新登录，请在下方完成验证后再试；上次余额保持不变"
                                in 500..599 -> "学校服务器暂时故障，请稍后再试；上次余额保持不变"
                                else -> "学校服务没有正常返回（${response.statusCode}），请重试；上次余额保持不变"
                            }
                        )
                    }
                }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) { onLoading(false); onError("学校服务加载失败，请检查网络") }
                }
                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                    handler.cancel(); onLoading(false); onError("学校服务证书验证失败，已停止加载")
                }
            }
            onBrowser(this); loadUrl(url)
        }
    }, modifier = modifier.fillMaxWidth(), onRelease = { view -> onBrowser(null); view.stopLoading(); view.webViewClient = WebViewClient(); view.destroy() })
}
