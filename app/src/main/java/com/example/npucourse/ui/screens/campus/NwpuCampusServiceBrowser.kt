package com.example.npucourse.ui.screens.campus

import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.data.auth.NwpuWebViewClient
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSession
import java.util.Collections
import java.util.WeakHashMap

// A pooled page may still be awaiting the result of an explicitly opened payment.
private val pendingPayments = Collections.newSetFromMap(WeakHashMap<WebView, Boolean>())
private val observedCas = Collections.newSetFromMap(WeakHashMap<WebView, Boolean>())
private val checkedSession = WeakHashMap<WebView, Long>()

internal fun WebView.observeCampusLogin(url: String) {
    if (NwpuAuthPolicy.isCasPasswordPage(url)) observedCas.add(this)
}

/** Call only once the service has returned an authenticated result. */
internal fun WebView.reportCampusAuthentication() {
    if (!observedCas.remove(this)) return
    NwpuSession.authenticated()
    markCampusSessionCurrent()
}

internal fun WebView.markCampusSessionCurrent() {
    checkedSession[this] = NwpuSession.events.value
}

internal fun WebView.claimCampusSessionRefresh(generation: Long): Boolean {
    val previous = checkedSession[this]
    if (previous == null || generation > previous) checkedSession[this] = generation
    return previous != null && generation > previous
}

internal var WebView.hasPendingCampusPayment: Boolean
    get() = this in pendingPayments
    set(pending) {
        if (pending) pendingPayments.add(this) else pendingPayments.remove(this)
    }

@Composable
internal fun NwpuCampusServiceBrowser(
    serviceKey: String,
    entryUrl: String,
    modifier: Modifier,
    isServicePage: (String?) -> Boolean,
    allowPaymentNavigation: () -> Boolean,
    onBrowser: (WebView) -> Unit,
    onPageStarted: (String) -> Unit,
    onPageLoaded: (WebView, String) -> Unit,
    onPageFailure: (String) -> Unit,
    allowSessionRefresh: Boolean = true,
) {
    val paymentNavigation by rememberUpdatedState(allowPaymentNavigation)
    val started by rememberUpdatedState(onPageStarted)
    val loaded by rememberUpdatedState(onPageLoaded)
    val failed by rememberUpdatedState(onPageFailure)
    val sessionGeneration by NwpuSession.events.collectAsState()
    var attached by remember { mutableStateOf<WebView?>(null) }
    var rendererGeneration by remember(serviceKey) { mutableIntStateOf(0) }
    var rendererExits by remember(serviceKey) { mutableIntStateOf(0) }
    LaunchedEffect(sessionGeneration, attached, allowSessionRefresh) {
        val view = attached ?: return@LaunchedEffect
        if (allowSessionRefresh && !view.hasPendingCampusPayment && view.claimCampusSessionRefresh(sessionGeneration)) {
            view.loadUrl(entryUrl)
        }
    }
    key(serviceKey, rendererGeneration) {
    var release by remember { mutableStateOf<(() -> Unit)?>(null) }
    AndroidView(
        factory = { context ->
            val reused = NwpuWebViewPool.peek(serviceKey) != null
            val autoLoad = rendererExits <= 1
            val view = NwpuWebViewPool.obtain(context, serviceKey, entryUrl, loadHome = autoLoad)
            if (!reused) view.markCampusSessionCurrent()
            val guard by lazy {
                runCatching {
                    context.assets.open("nwpu-login-guard.js").bufferedReader().use { it.readText() }
                }.getOrNull()
            }
            var resume: Runnable? = null
            val client = object : NwpuWebViewClient() {
                private var mainFrameUrl: String? = null
                private var mainFrameFailed = false
                private var generation = 0
                private val timeout = Runnable {
                    fail("学校页面加载超时，请检查网络后重试")
                }

                fun release() {
                    view.removeCallbacks(timeout)
                    resume?.let(view::removeCallbacks)
                    resume = null
                }

                override fun onRendererGone(view: WebView) {
                    release()
                    generation++
                    mainFrameFailed = true
                    if (attached !== view) return
                    attached = null
                    // Invalidate the owner's read jobs even when no new page will be loaded.
                    started(entryUrl)
                    rendererExits++
                    rendererGeneration++
                    failed("学校页面已停止，已退出当前网页。请重新连接；如已提交预约或付款，请先查询结果")
                }

                private fun fail(message: String) {
                    release()
                    mainFrameFailed = true
                    failed(message)
                }

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    if (NwpuWebViewPool.isDiscarded(view)) return
                    release()
                    generation++
                    mainFrameUrl = url
                    mainFrameFailed = false
                    view.observeCampusLogin(url)
                    started(url)
                    view.postDelayed(timeout, 20_000)
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame || NwpuAuthPolicy.isOfficialPage(request.url.toString())) return false
                    if (!paymentNavigation() && !request.hasGesture()) return true
                    return NwpuWebViewPool.shouldInterceptNavigation(view, request)
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (NwpuWebViewPool.isDiscarded(view) || view.url != url || mainFrameFailed) return
                    val pageGeneration = generation
                    fun finish() {
                        release()
                        CookieManager.getInstance().flush()
                        loaded(view, url)
                    }
                    if (NwpuAuthPolicy.isCasPasswordPage(url)) {
                        val script = guard
                        if (script == null) {
                            fail("学校登录安全检查未能加载，请重试")
                            return
                        }
                        view.evaluateJavascript(script) { result ->
                            if (NwpuWebViewPool.isDiscarded(view) || view.webViewClient !== this || view.url != url ||
                                pageGeneration != generation || mainFrameFailed
                            ) return@evaluateJavascript
                            if (result in listOf("\"ready\"", "\"loading\"", "\"failed\"")) {
                                finish()
                            } else {
                                fail("学校加密登录表单未加载，请重新连接")
                            }
                        }
                    } else {
                        finish()
                    }
                }

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    if (request.isForMainFrame && request.url.toString() == mainFrameUrl) {
                        fail("学校页面暂时无法访问（状态 ${response.statusCode}），请重试")
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame && request.url.toString() == mainFrameUrl) {
                        fail("学校页面加载失败，请检查网络后重试")
                    }
                }

                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                    handler.cancel()
                    // 加载已被切断，必然不会成功；SslError.url 多数内核只给 host，
                    // 与完整 URL 比较基本不命中，会静默等到 20s 看门狗才报错。
                    fail("学校页面的安全证书验证失败，请稍后重试")
                }
            }
            view.webViewClient = client
            release = {
                client.release()
                if (!NwpuWebViewPool.isDiscarded(view) && view.webViewClient === client) {
                    view.webViewClient = DetachedCampusServiceClient
                }
            }
            onBrowser(view)
            attached = view
            if (reused) {
                val task = Runnable {
                    if (NwpuWebViewPool.isDiscarded(view) || view.webViewClient !== client) return@Runnable
                    val current = view.url.orEmpty()
                    // 保留支付过程的页面。其他未就绪页面从只读入口重新获取服务会话。
                    if (view.hasPendingCampusPayment || isServicePage(current) && view.progress == 100) {
                        if (view.progress == 100) client.onPageFinished(view, current)
                        else client.onPageStarted(view, current, null)
                    } else {
                        view.loadUrl(entryUrl)
                    }
                }
                resume = task
                view.post(task)
            } else if (autoLoad) {
                client.onPageStarted(view, entryUrl, null)
            } else {
                failed("学校网页组件连续停止，请点重新连接后再试；如已提交预约或付款，请先查询结果")
            }
            view
        },
        onReset = null,
        onRelease = { view ->
            // WebView 留在池中，避免页面离开后仍调用旧屏幕的状态和协程。
            release?.invoke()
            release = null
            if (attached === view) attached = null
        },
        update = {},
        modifier = modifier,
    )
    }
}

private object DetachedCampusServiceClient : NwpuWebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        request.isForMainFrame && !NwpuAuthPolicy.isOfficialPage(request.url.toString())

    override fun onPageFinished(view: WebView, url: String) {
        if (view.url == url && NwpuAuthPolicy.isOfficialPage(url)) CookieManager.getInstance().flush()
    }
}
