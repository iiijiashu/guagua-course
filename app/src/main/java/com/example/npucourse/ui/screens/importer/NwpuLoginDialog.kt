package com.example.npucourse.ui.screens.importer

import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.domain.auth.CampusRoute
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.ui.screens.campus.CampusConnectionActions
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.View
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.npucourse.data.auth.NwpuWebViewClient
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuAuthContextWaiter
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.importer.NwpuLoginBrowser
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** In-app login shares the same CookieManager as importer and official queries. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun NwpuLoginDialog(
    onDismiss: () -> Unit,
    onAuthenticated: () -> Unit,
    forceRelogin: Boolean = false,
) {
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    var browser by remember { mutableStateOf<WebView?>(null) }
    var interactiveAuthObserved by remember { mutableStateOf(false) }
    var rendererGeneration by remember { mutableIntStateOf(0) }
    var rendererExits by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var completed by remember { mutableStateOf(false) }
    var mainFrameFailed by remember { mutableStateOf(false) }
    var mainFrameGeneration by remember { mutableLongStateOf(0L) }
    var loginAttempt by remember { mutableLongStateOf(0L) }
    var needsLogin by remember { mutableStateOf(false) }
    var showVerification by remember { mutableStateOf(false) }
    var smsRequestGeneration by remember { mutableIntStateOf(0) }
    var pendingMode by remember { mutableStateOf<CasLoginModeRequest?>(null) }
    var verificationMode by remember { mutableStateOf<CasLoginMode?>(null) }
    var verificationReady by remember { mutableStateOf(false) }
    var returnedFromSso by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var contextWait by remember { mutableStateOf<Job?>(null) }
    fun restart(url: String) {
        val view = browser ?: return
        rendererExits = 0
        contextWait?.cancel()
        mainFrameGeneration++
        loginAttempt++
        returnedFromSso = false
        error = null
        loading = true
        view.loadUrl(CampusNetwork.routes.resolve(url))
    }
    fun openVerification(mode: CasLoginMode? = null) {
        if (mode != null) error = null
        verificationMode = mode
        pendingMode = mode?.let(::CasLoginModeRequest)
        showVerification = true
        browser?.let(::fitCasVerificationViewport)
        if (mode != null && !NwpuAuthPolicy.isCasPasswordPage(browser?.url.orEmpty())) {
            restart(NwpuLoginBrowser.LOGIN_URL)
        }
    }
    fun closeVerification() {
        pendingMode = null
        verificationMode = null
        showVerification = false
    }
    fun openNativeSms() {
        closeVerification()
        error = null
        smsRequestGeneration++
        // 错误横幅出现时原生面板未参与组合，计数无人消费；
        // 必须把 WebView 拉回 CAS 登录页让面板重新组合后再消费。
        if (mainFrameFailed || !NwpuAuthPolicy.isCasPasswordPage(browser?.url.orEmpty())) {
            restart(NwpuLoginBrowser.LOGIN_URL)
        }
    }
    fun retrySessionCheck() {
        closeVerification()
        restart(NwpuLoginBrowser.COURSE_TABLE_URL)
    }

    LaunchedEffect(browser, loading, loginAttempt) {
        val view = browser ?: return@LaunchedEffect
        if (!loading) return@LaunchedEffect
        delay(CampusNetworkAdvisor.PAGE_MILLIS)
        contextWait?.cancel()
        mainFrameFailed = true
        loading = false
        view.stopLoading()
        error = "教务登录检查超时，可重新检查或打开学校账号登录。"
    }
    LaunchedEffect(browser, loading, pendingMode, mainFrameGeneration) {
        val view = browser ?: return@LaunchedEffect
        val request = pendingMode ?: return@LaunchedEffect
        if (loading) return@LaunchedEffect
        val generation = mainFrameGeneration
        val switched = verificationReady && !mainFrameFailed && switchCasLoginMode(view, request.mode)
        if (browser !== view || pendingMode !== request || generation != mainFrameGeneration) return@LaunchedEffect
        pendingMode = null
        if (!switched && error == null) error = request.mode.unavailableMessage
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("西工大账号登录", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
                CampusConnectionActions(NwpuLoginBrowser.COURSE_TABLE_URL, loading, mainFrameFailed, onReload = {
                    val wrapped = NwpuWebVpnRouter.isWrapped(it)
                    CampusNetwork.routes.preferGlobal(if (wrapped) CampusRoute.WebVpn else CampusRoute.Direct)
                    showVerification = wrapped
                    restart(it)
                })
                if (showVerification) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(verificationMode?.title ?: "学校验证页", style = MaterialTheme.typography.titleMedium)
                        Text(
                            verificationMode?.instructions ?: "按学校提示完成验证码或二次验证。页面支持双指缩放，完成后会自动检查登录。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { closeVerification() }) { Text("返回账号登录") }
                            TextButton(onClick = {
                                restart(browser?.url?.takeIf(NwpuAuthPolicy::isOfficialPage) ?: NwpuLoginBrowser.LOGIN_URL)
                            }) { Text("重新加载验证页") }
                        }
                    }
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                error?.let {
                    Surface(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            if (!loading && mainFrameFailed && !showVerification) {
                                Row {
                                    TextButton(onClick = { restart(NwpuLoginBrowser.COURSE_TABLE_URL) }) { Text("重新检查") }
                                    TextButton(onClick = { restart(NwpuLoginBrowser.LOGIN_URL) }) { Text("学校账号登录") }
                                }
                                TextButton(onClick = { openNativeSms() }) { Text("短信验证码登录") }
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    key(rendererGeneration) {
                    AndroidView(factory = { context ->
                        val guard = context.assets.open("nwpu-login-guard.js").bufferedReader().use { it.readText() }
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.userAgentString = NwpuLoginBrowser.desktopUserAgent(settings.userAgentString)
                            settings.saveFormData = false
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : NwpuWebViewClient() {
                                override fun onRendererGone(view: WebView) {
                                    if (browser !== view) return
                                    contextWait?.cancel()
                                    contextWait = null
                                    browser = null
                                    mainFrameGeneration++
                                    loginAttempt++
                                    mainFrameFailed = true
                                    loading = false
                                    verificationReady = false
                                    needsLogin = false
                                    returnedFromSso = false
                                    closeVerification()
                                    error = "学校登录网页已停止，请重新检查登录。"
                                    rendererExits++
                                    rendererGeneration++
                                }

                                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                    if (view !== browser) return
                                    loading = true
                                    verificationReady = false
                                    view.visibility = View.INVISIBLE
                                    contextWait?.cancel()
                                    mainFrameFailed = false
                                    mainFrameGeneration++
                                    if (!NwpuAuthPolicy.isOfficialPage(url)) {
                                        mainFrameFailed = true
                                        loading = false
                                        view.stopLoading()
                                        error = "已阻止未经允许的登录地址"
                                    }
                                }
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    if (view !== browser) return true
                                    if (!request.isForMainFrame) return false
                                    if (NwpuAuthPolicy.isOfficialPage(request.url.toString())) return false
                                    error = "学校要求外部验证。本应用保留登录进度，请选择短信或邮箱验证方式。"
                                    return true
                                }
                                override fun onPageFinished(view: WebView, url: String) {
                                    if (browser !== view || view.url != url) return
                                    if (mainFrameFailed) { loading = false; return }
                                    if (showVerification) fitCasVerificationViewport(view)
                                    if (NwpuAuthPolicy.isCasPasswordPage(url)) {
                                        interactiveAuthObserved = true
                                        needsLogin = true
                                        val generation = mainFrameGeneration
                                        view.evaluateJavascript(guard) { result ->
                                            if (browser !== view || view.url != url || mainFrameFailed ||
                                                generation != mainFrameGeneration
                                            ) return@evaluateJavascript
                                            verificationReady = result in listOf("\"ready\"", "\"loading\"", "\"failed\"")
                                            if (!verificationReady) error = "学校加密登录表单未加载，请重新检查登录"
                                            loading = false
                                        }
                                    } else {
                                        if (NwpuAuthPolicy.isSchoolVerificationPage(url)) interactiveAuthObserved = true
                                        needsLogin = false
                                        verificationReady = NwpuAuthPolicy.isOfficialPage(url)
                                        loading = false
                                        val uri = android.net.Uri.parse(url)
                                        if (!completed && NwpuAuthPolicy.isOfficialPage(url) && NwpuWebVpnRouter.host(url) == "jwxt.nwpu.edu.cn") {
                                            if (NwpuAuthPolicy.isJwxtSsoReturn(url) && !returnedFromSso) {
                                                returnedFromSso = true
                                                view.loadUrl(CampusNetwork.routes.resolve(NwpuLoginBrowser.COURSE_TABLE_URL))
                                            } else if (uri.path == "/student/for-std/course-table") {
                                                val generation = mainFrameGeneration
                                                contextWait?.cancel()
                                                loading = true
                                                contextWait = scope.launch {
                                                    val current = { browser === view && mainFrameGeneration == generation && !mainFrameFailed && !completed }
                                                    val ready = NwpuAuthContextWaiter.awaitReady(view, url, isCurrent = current)
                                                    if (!current() || view.url != url) return@launch
                                                    loading = false
                                                    if (!ready) { error = "学校课表初始化尚未完成，请稍后重试"; return@launch }
                                                    completed = true
                                                    if (NwpuWebVpnRouter.isWrapped(url)) {
                                                        CampusNetwork.routes.preferGlobal(CampusRoute.WebVpn)
                                                    }
                                                    if (interactiveAuthObserved || forceRelogin) {
                                                        com.example.npucourse.ui.screens.campus.resetStaleCampusSnapshots(appContext)
                                                    }
                                                    CookieManager.getInstance().flush()
                                                    NwpuSession.authenticated()
                                                    onAuthenticated()
                                                }
                                            }
                                        }
                                    }
                                }
                                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                    if (view === browser && request.isForMainFrame && request.url.toString() == view.url) { mainFrameFailed = true; contextWait?.cancel(); loading = false; error = "学校登录返回 HTTP ${response.statusCode}，请稍后重试" }
                                }
                                override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
                                    if (view === browser && request.isForMainFrame && request.url.toString() == view.url) { mainFrameFailed = true; contextWait?.cancel(); loading = false; error = "学校登录网络加载失败，请检查网络" }
                                }
                                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, failure: android.net.http.SslError) {
                                    handler.cancel()
                                    if (view !== browser) return
                                    mainFrameFailed = true
                                    contextWait?.cancel()
                                    loading = false
                                    error = "学校登录证书验证失败，已停止登录"
                                }
                            }
                            browser = this
                            if (rendererExits <= 1) {
                                mainFrameFailed = false
                                loading = true
                                loadUrl(CampusNetwork.routes.resolve(NwpuLoginBrowser.COURSE_TABLE_URL))
                            } else {
                                error = "学校登录网页连续停止，请点重新检查后再试。"
                            }
                        }
                    }, modifier = Modifier.matchParentSize(), update = { view ->
                        if (NwpuWebViewPool.isDiscarded(view)) return@AndroidView
                        view.visibility = if (showVerification && verificationReady && !mainFrameFailed &&
                            !loading && pendingMode == null
                        ) View.VISIBLE else View.INVISIBLE
                    }, onRelease = { view ->
                        if (browser === view) {
                            contextWait?.cancel()
                            browser = null
                        }
                        NwpuWebViewPool.discard(view)
                    })
                    }
                    val nativeVisible = needsLogin && !showVerification && verificationReady && !mainFrameFailed
                    val nativeScroll = rememberScrollState()
                    Column(
                        if (nativeVisible) Modifier.fillMaxSize().verticalScroll(nativeScroll) else Modifier
                    ) {
                        NwpuNativeLoginPanel(
                            browser, loading,
                            onSubmitted = { error = null },
                            onError = { error = it },
                            onLoginStarted = { error = null },
                            onVerificationRequested = { openVerification() },
                            onSmsRequested = { openVerification(CasLoginMode.SMS) },
                            visible = nativeVisible,
                            smsRequestGeneration = smsRequestGeneration,
                            scrollState = nativeScroll
                        )
                        if (nativeVisible) {
                            TextButton(onClick = { retrySessionCheck() }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                                Text("重新检查登录")
                            }
                        }
                    }
                    if ((loading && !nativeVisible) || pendingMode != null) {
                        Column(
                            Modifier.align(Alignment.Center).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                            Text(
                                if (pendingMode != null) "正在打开学校登录方式…" else "正在检查教务会话…",
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else if (!showVerification && !nativeVisible && !mainFrameFailed) {
                        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (verificationReady) {
                                OutlinedButton(onClick = { openVerification() }) { Text("打开学校验证") }
                            }
                            TextButton(onClick = { restart(NwpuLoginBrowser.LOGIN_URL) }) { Text("学校账号登录") }
                        }
                    }
                }
            }
        }
    }
}

internal enum class CasLoginMode(val menu: String, val title: String, val instructions: String, val unavailableMessage: String) {
    SMS("2", "学校短信验证页", "在学校原始页面完成验证。可双指缩放，也可返回使用原生账号登录。",
        "学校短信表单未能自动打开，可在学校页选择短信登录，或重新打开登录页。"),
    QR("3", "校园 App 扫码登录", "使用校园 App 扫描学校页面中的二维码。",
        "学校扫码页面未能自动打开，可在学校页选择扫码登录，或重新打开登录页。")
}

/** Fit only the captured UIS login shell; forms, hidden fields and Vue handlers are left intact. */
internal fun fitCasVerificationViewport(webView: WebView) {
    webView.settings.useWideViewPort = true
    webView.settings.loadWithOverviewMode = true
    webView.settings.builtInZoomControls = true
    webView.settings.displayZoomControls = false
    if (!NwpuAuthPolicy.isCasPasswordPage(webView.url.orEmpty())) return
    webView.evaluateJavascript("""
        (function() {
          if (location.origin !== 'https://uis.nwpu.edu.cn' || location.pathname !== '/cas/login') return false;
          var root = document.getElementById('vue_main');
          var panel = root && root.querySelector('.sw-login-main');
          if (!root || !panel) return false;
          var viewport = document.querySelector('meta[name="viewport"]');
          if (viewport) viewport.content = 'width=device-width,initial-scale=1,maximum-scale=5,user-scalable=yes';
          var node = panel;
          while (node && node !== root) {
            node.setAttribute('data-npucourse-auth-shell', '');
            var parent = node.parentElement;
            if (parent) Array.prototype.forEach.call(parent.children, function(sibling) {
              if (sibling === node || sibling.childElementCount || sibling.textContent.trim()) return;
              // The captured desktop page contains empty car/background decorations with a fixed 480px height.
              if (sibling.classList.contains('car-cover') || getComputedStyle(sibling).backgroundImage !== 'none') {
                sibling.setAttribute('data-npucourse-auth-decoration', '');
              }
            });
            node = parent;
          }
          var style = document.getElementById('npucourse-verification-fit');
          if (!style) {
            style = document.createElement('style'); style.id = 'npucourse-verification-fit';
            document.head.appendChild(style);
          }
          style.textContent = `
            html,body{min-width:0!important;width:100%!important;overflow-x:auto!important}
            [data-npucourse-auth-shell]{box-sizing:border-box!important;width:100%!important;min-width:0!important;max-width:100%!important;min-height:0!important;height:auto!important;position:relative!important;inset:auto!important;transform:none!important;margin:0!important;overflow:visible!important}
            [data-npucourse-auth-decoration]{display:none!important}
            .sw-login-main{padding:12px!important}
            .sw-login-main-content{width:100%!important;box-sizing:border-box!important}
            .sw-login-menu .el-menu-item{margin:0!important;padding:0 12px!important}
            .sw-cloud-platform-nwpu-login>.el-row>.el-row:first-child{margin:12px!important}
            .sw-cloud-platform-nwpu-login img{max-width:100%!important;object-fit:contain}
            .el-dialog,.el-message{max-width:calc(100vw - 24px)!important;box-sizing:border-box!important}
          `;
          return true;
        })()
    """.trimIndent(), null)
}

internal class CasLoginModeRequest(val mode: CasLoginMode)

/** UIS desktop Vue owns the mode and its handlers. Selecting SMS does not send a code. */
internal suspend fun switchCasLoginMode(webView: WebView, mode: CasLoginMode): Boolean {
    if (!NwpuAuthPolicy.isCasPasswordPage(webView.url.orEmpty())) return false
    val script = """
        (function() {
          if (location.origin !== 'https://uis.nwpu.edu.cn' || location.pathname !== '/cas/login') return false;
          var root = document.getElementById('vue_main');
          var vm = root && root.__vue__;
          if (!vm || typeof vm.changeMenu !== 'function') return false;
          if ('${mode.menu}' === '2' && !document.getElementById('fm2')) return false;
          if (String(vm.currentMenu) !== '${mode.menu}') vm.changeMenu('${mode.menu}');
          return String(vm.currentMenu) === '${mode.menu}';
        })()
    """.trimIndent()
    return withTimeoutOrNull(3_000) {
        suspendCancellableCoroutine { continuation ->
            webView.evaluateJavascript(script) { result ->
                if (continuation.isActive) continuation.resume(result == "true")
            }
        }
    } ?: false
}
