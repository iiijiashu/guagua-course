package com.example.npucourse.ui.screens.campuslife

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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.data.repository.OfficialCardAccountRepository
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.campuslife.ECardAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 校园卡充值：经翱翔门户 SSO 免密进入一卡通聚合支付页
 * （uis CAS → berserker-auth → yktpay.nwpu.edu.cn/cashier-mobile/charge），
 * 用户在官方页面用支付宝/微信完成付款（无需一卡通交易密码），
 * 返回后 App 刷新余额。App 不接触任何支付凭据。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardRechargeScreen(onBack: () -> Unit) {
    val repository = remember { OfficialCardAccountRepository() }
    var portalView by remember { mutableStateOf<WebView?>(null) }
    var account by remember { mutableStateOf<ECardAccount?>(null) }
    var loading by remember { mutableStateOf(true) }
    var rechargeOpened by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var browserExpanded by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()

    fun loadAccount() {
        val view = portalView
        // 页面还没到门户域时不要把 loading 挂在 true 上：
        // 之前这里直接 return，界面就永远停在"正在获取校园卡信息…"，也没有登录入口。
        if (view == null || !repository.isPortalReady(view.url)) {
            loading = false
            message = "请先在下方用学号登录翱翔门户，登录后会自动读取校园卡余额"
            return
        }
        loading = true
        scope.launch {
            try {
                account = repository.cardAccount(view)
                message = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "校园卡数据加载失败"
            } finally {
                loading = false
            }
        }
    }

    // 到达聚合支付页（充值完成返回）后刷新余额
    fun onBrowserNavigated(url: String?) {
        if (rechargeOpened && url.orEmpty().startsWith("https://ecampus.nwpu.edu.cn")) {
            rechargeOpened = false
            loadAccount()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("校园卡充值") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = { browserExpanded = !browserExpanded }) {
                        Text(if (browserExpanded) "收起登录页" else "登录页")
                    }
                    TextButton(onClick = { loadAccount() }) { Text("刷新") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            CardRechargeHeader(
                account = account,
                loading = loading,
                message = message,
                onOpenRecharge = {
                    val view = portalView ?: return@CardRechargeHeader
                    val url = account?.appUrl ?: return@CardRechargeHeader
                    rechargeOpened = true
                    browserExpanded = true
                    view.loadUrl(url)
                },
            )
            CardRechargeBrowser(
                repository = repository,
                expanded = browserExpanded,
                onWebView = { portalView = it },
                onReady = { loadAccount() },
                onNavigated = { onBrowserNavigated(it) },
            )
        }
    }

    // 首次进入时若页面已就绪，加载账户数据
    LaunchedEffect(portalView) {
        val view = portalView ?: return@LaunchedEffect
        var waited = 0
        while (waited < 20000 && !repository.isPortalReady(view.url)) {
            kotlinx.coroutines.delay(500)
            waited += 500
        }
        if (repository.isPortalReady(view.url)) loadAccount()
    }
}

@Composable
private fun CardRechargeHeader(
    account: ECardAccount?,
    loading: Boolean,
    message: String?,
    onOpenRecharge: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("校园卡余额", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (loading) CircularProgressIndicator(Modifier.padding(end = 8.dp).height(18.dp), strokeWidth = 2.dp)
            }
            when {
                account != null -> {
                    Text(
                        "￥ ${account.balance}",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "卡状态 ${account.cardStatus} · 本月充值 ${account.monthBalance} 元",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (account.lastExpenditure.isNotEmpty()) {
                        Text(
                            account.lastExpenditure.take(3).joinToString("  ") {
                                "${it.time.take(5)} ${it.payWay} ${it.amount}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = onOpenRecharge, modifier = Modifier.padding(top = 4.dp)) {
                        Text("去充值（支付宝 / 微信，无需卡密码）")
                    }
                    Text(
                        "充值将进入过渡余额，在 POS 机刷卡后转入校园卡（学校官方说明）。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                message != null -> {
                    Text(message!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "登录成功后这里会自动显示卡号与余额；也可以点右上角“刷新”手动重试。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> {
                    // 只有真的在请求时才显示"正在获取"，否则永远停在这句会让人以为卡死
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text("  正在读取校园卡信息…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun CardRechargeBrowser(
    repository: OfficialCardAccountRepository,
    expanded: Boolean,
    onWebView: (WebView) -> Unit,
    onReady: () -> Unit,
    onNavigated: (String) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Box(
        Modifier
            .fillMaxWidth()
            .height(if (expanded) 360.dp else 1.dp)
    ) {
        // 常驻 WebView 池：门户登录态跨进程存活，充值/余额查询不再重复登录
        AndroidView(
            factory = {
                val reused = NwpuWebViewPool.peek(SERVICE_KEY_PORTAL) != null
                NwpuWebViewPool.obtain(context, SERVICE_KEY_PORTAL, OfficialCardAccountRepository.PORTAL_URL).also { view ->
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
                            // 本屏幕覆盖了池自带的 client，登录态落盘要自己 flush（否则进程回收后要重登）
                            CookieManager.getInstance().flush()
                            onNavigated(url)
                            if (repository.isPortalReady(url)) onReady()
                        }

                        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {}

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {}

                        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                            handler.cancel()
                        }
                    }
                    onWebView(view)
                    // 复用缓存实例时不会再有 onPageFinished：主动探一次，避免余额永远不刷新
                    if (reused) {
                        view.post {
                            val current = view.url.orEmpty()
                            onNavigated(current)
                            if (repository.isPortalReady(current)) {
                                onReady()
                            } else {
                                onReady() // 未就绪也要触发一次，让界面提示"请先登录"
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

private const val SERVICE_KEY_PORTAL = "portal"
