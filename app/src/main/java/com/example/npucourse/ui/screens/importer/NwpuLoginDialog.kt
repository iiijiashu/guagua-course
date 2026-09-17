package com.example.npucourse.ui.screens.importer

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuAuthContextWaiter
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.importer.NwpuLoginBrowser
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** In-app login shares the same CookieManager as importer and official queries. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun NwpuLoginDialog(onDismiss: () -> Unit, onAuthenticated: () -> Unit) {
    var browser by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var completed by remember { mutableStateOf(false) }
    var mainFrameFailed by remember { mutableStateOf(false) }
    var mainFrameGeneration by remember { mutableLongStateOf(0L) }
    var showForm by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    var contextWait by remember { mutableStateOf<Job?>(null) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                Row(Modifier.fillMaxWidth().padding(8.dp)) {
                    Text("翱翔门户登录", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
                if (showForm) NwpuNativeLoginPanel(browser, loading,
                    onSubmitted = { showForm = false }, onError = { error = it })
                error?.let { Text(it, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
                Row {
                    TextButton(onClick = { showForm = true }) { Text("账号密码") }
                    TextButton(onClick = { error = null; browser?.loadUrl(NwpuLoginBrowser.LOGIN_URL) }) { Text("重开登录页") }
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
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
                        CookieManager.getInstance().setAcceptCookie(true)
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                loading = true
                                contextWait?.cancel()
                                mainFrameFailed = false
                                mainFrameGeneration++
                                if (!NwpuAuthPolicy.isOfficialPage(url)) { mainFrameFailed = true; view.stopLoading(); error = "已阻止未经允许的登录地址" }
                            }
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (!request.isForMainFrame) return false
                                if (NwpuAuthPolicy.isOfficialPage(request.url.toString())) return false
                                error = "学校要求外部验证。本应用保留登录进度，请选择短信或邮箱验证方式。"
                                return true
                            }
                            override fun onPageFinished(view: WebView, url: String) {
                                if (view.url != url) return
                                if (mainFrameFailed) { loading = false; return }
                                if (NwpuAuthPolicy.isCasPasswordPage(url)) {
                                    view.evaluateJavascript(guard) { result ->
                                        if (result !in listOf("\"ready\"", "\"loading\"", "\"failed\"")) error = "学校加密登录表单未加载，请重开登录页"
                                        loading = false
                                    }
                                } else {
                                    loading = false
                                    val uri = android.net.Uri.parse(url)
                                    if (!completed && NwpuAuthPolicy.isOfficialPage(url) && uri.host == "jwxt.nwpu.edu.cn") {
                                        if (uri.path == "/student/home") {
                                            view.loadUrl(NwpuLoginBrowser.COURSE_TABLE_URL)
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
                                                CookieManager.getInstance().flush()
                                                NwpuSession.authenticated()
                                                onAuthenticated()
                                            }
                                        }
                                    }
                                }
                            }
                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                if (request.isForMainFrame && request.url.toString() == view.url) { mainFrameFailed = true; contextWait?.cancel(); loading = false; error = "学校登录返回 HTTP ${response.statusCode}，请稍后重试" }
                            }
                            override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
                                if (request.isForMainFrame && request.url.toString() == view.url) { mainFrameFailed = true; contextWait?.cancel(); loading = false; error = "学校登录网络加载失败，请检查网络" }
                            }
                            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, failure: android.net.http.SslError) {
                                handler.cancel(); mainFrameFailed = true; contextWait?.cancel(); loading = false; error = "学校登录证书验证失败，已停止登录"
                            }
                        }
                        browser = this
                        loadUrl(NwpuLoginBrowser.LOGIN_URL)
                    }
                }, modifier = Modifier.weight(1f).fillMaxWidth(), onRelease = { view ->
                    contextWait?.cancel(); browser = null; view.stopLoading(); view.webViewClient = WebViewClient(); view.destroy()
                })
            }
        }
    }
}
