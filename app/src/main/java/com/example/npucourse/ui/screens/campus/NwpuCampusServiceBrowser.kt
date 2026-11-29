package com.example.npucourse.ui.screens.campus

import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebSettings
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
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.data.preferences.CampusDisplayStore
import com.example.npucourse.data.preferences.CampusLifeStore
import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.data.auth.NwpuWebViewClient
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.campus.MobileWebAdaptation
import com.example.npucourse.ui.screens.campuslife.campusCardBalance
import java.util.Collections
import java.util.WeakHashMap

// A pooled page may still be awaiting the result of an explicitly opened payment.
private val pendingPayments = Collections.newSetFromMap(WeakHashMap<WebView, Boolean>())
private val observedCas = Collections.newSetFromMap(WeakHashMap<WebView, Boolean>())
private val observedInteractiveCas = Collections.newSetFromMap(WeakHashMap<WebView, Boolean>())
private val checkedSession = WeakHashMap<WebView, Long>()
private val scopedHistories = WeakHashMap<WebView, ScopedHistory>()

private data class ScopedHistory(val serviceId: String, var needsReset: Boolean = true)

internal fun WebView.observeCampusLogin(url: String) {
    if (NwpuAuthPolicy.isSchoolVerificationPage(url)) observedCas.add(this)
}

internal fun WebView.observeInteractiveCampusLogin(url: String) {
    if (NwpuAuthPolicy.isCasPasswordPage(url) || NwpuAuthPolicy.isSchoolVerificationPage(url)) {
        observedInteractiveCas.add(this)
    }
}

internal fun WebView.hasObservedInteractiveCampusLogin(): Boolean = this in observedInteractiveCas

internal fun resetStaleCampusSnapshots(context: Context, keepWebView: WebView? = null) {
    val app = context.applicationContext
    CampusDisplayStore(app).clearDisplaySnapshots()
    CampusLifeStore(app).clearCachedBalances()
    com.example.npucourse.data.preferences.PortalCacheStore(app).clear()
    com.example.npucourse.data.preferences.GradeCacheStore(app).clear()
    com.example.npucourse.data.auth.SportsSessionStore(app).clear()
    campusCardBalance.value = null
    app.getSystemService(NotificationManager::class.java)?.cancel(410)
    NwpuWebViewPool.clearAllExcept(keepWebView)
    NwpuSession.accountSwitched()
}

/** Call only once the service has returned an authenticated result. */
internal fun WebView.reportCampusAuthentication() {
    val interactive = observedInteractiveCas.remove(this)
    val cas = observedCas.remove(this)
    if (interactive) {
        resetStaleCampusSnapshots(context.applicationContext, keepWebView = this)
    }
    NwpuSession.markVerified()
    if (interactive || cas) {
        NwpuSession.authenticated()
        markCampusSessionCurrent()
    }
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
    onPaymentHandedOff: () -> Unit = {},
    onHttpVerificationRequired: ((String) -> Unit)? = null,
    strictNavigation: Boolean = false,
    historyScope: String? = null,
    injectMobileAdaptation: Boolean = false,
    onBlockedExternalUrl: ((String) -> Unit)? = null,
) {
    val paymentHandedOff by rememberUpdatedState(onPaymentHandedOff)
    val paymentNavigation by rememberUpdatedState(allowPaymentNavigation)
    val started by rememberUpdatedState(onPageStarted)
    val loaded by rememberUpdatedState(onPageLoaded)
    val failed by rememberUpdatedState(onPageFailure)
    val httpVerificationRequired by rememberUpdatedState(onHttpVerificationRequired)
    val blockedExternalUrl by rememberUpdatedState(onBlockedExternalUrl)
    val sessionGeneration by NwpuSession.events.collectAsState()
    var attached by remember { mutableStateOf<WebView?>(null) }
    var rendererGeneration by remember(serviceKey) { mutableIntStateOf(0) }
    var rendererExits by remember(serviceKey) { mutableIntStateOf(0) }
    LaunchedEffect(sessionGeneration, attached, allowSessionRefresh) {
        val view = attached ?: return@LaunchedEffect
        if (allowSessionRefresh && !view.hasPendingCampusPayment && view.claimCampusSessionRefresh(sessionGeneration)) {
            view.loadUrl(CampusNetwork.routes.resolve(entryUrl))
        }
    }
    key(serviceKey, rendererGeneration, historyScope) {
    var release by remember { mutableStateOf<(() -> Unit)?>(null) }
    AndroidView(
        factory = { context ->
            val reused = NwpuWebViewPool.peek(serviceKey) != null
            val autoLoad = rendererExits <= 1
            val view = NwpuWebViewPool.obtain(context, serviceKey, entryUrl, loadHome = false)
            if (!reused) view.markCampusSessionCurrent()
            val scopedHistory = historyScope?.let { scope ->
                scopedHistories[view]?.takeIf { it.serviceId == scope } ?: ScopedHistory(scope).also {
                    view.stopLoading()
                    view.settings.userAgentString = WebSettings.getDefaultUserAgent(context)
                    scopedHistories[view] = it
                }
            }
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
                    fail(CampusNetworkAdvisor.waiting(CampusNetwork.environment.value, failed = true))
                    view.stopLoading()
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
                    if (!NwpuAuthPolicy.isOfficialPage(url)) {
                        val host = runCatching { android.net.Uri.parse(url).host }.getOrNull().orEmpty().ifBlank { url }
                        fail("已拦截非校方域名跳转：$host")
                        blockedExternalUrl?.invoke(url)
                        view.stopLoading()
                        return
                    }
                    NwpuWebViewPool.logoutStore.recordVisitedUrl(url)
                    release()
                    generation++
                    mainFrameUrl = url
                    mainFrameFailed = false
                    view.observeCampusLogin(url)
                    started(url)
                    view.postDelayed(timeout, CampusNetworkAdvisor.PAGE_MILLIS)
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val targetUrl = request.url.toString()
                    if (!request.isForMainFrame || NwpuAuthPolicy.isOfficialPage(targetUrl)) return false
                    if (strictNavigation || !paymentNavigation()) {
                        blockedExternalUrl?.invoke(targetUrl)
                        return true
                    }
                    return NwpuWebViewPool.shouldInterceptNavigation(view, request, allowPaymentHandoff = true) {
                        if (paymentNavigation()) paymentHandedOff()
                    }
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (NwpuWebViewPool.isDiscarded(view) || view.webViewClient !== this || view.url != url || mainFrameFailed) return
                    if (scopedHistory?.needsReset == true && (mainFrameUrl == null || !NwpuAuthPolicy.isOfficialPage(url))) return
                    val pageGeneration = generation
                    fun finish() {
                        release()
                        NwpuWebViewPool.logoutStore.recordVisitedUrl(url)
                        if (scopedHistory?.needsReset == true) {
                            view.clearHistory()
                            scopedHistory.needsReset = false
                        }
                        if (injectMobileAdaptation) {
                            MobileWebAdaptation.adaptationScript(url).takeIf(String::isNotBlank)?.let {
                                view.evaluateJavascript(it, null)
                            }
                        }
                        view.observeInteractiveCampusLogin(url)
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
                        val callback = httpVerificationRequired
                        if (response.statusCode in setOf(401, 403, 412) && callback != null) {
                            release()
                            mainFrameFailed = true
                            callback(CampusNetworkAdvisor.http(response.statusCode))
                        } else {
                            fail(CampusNetworkAdvisor.http(response.statusCode))
                        }
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame && request.url.toString() == mainFrameUrl) {
                        fail(
                            CampusNetworkAdvisor.webError(
                                error.errorCode,
                                error.description?.toString(),
                                request.url?.host,
                                CampusNetwork.environment.value,
                            )
                        )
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
            if (reused && scopedHistory?.needsReset != true) {
                val task = Runnable {
                    if (NwpuWebViewPool.isDiscarded(view) || view.webViewClient !== client) return@Runnable
                    val current = view.url.orEmpty()
                    // 保留支付过程的页面。其他未就绪页面从只读入口重新获取服务会话。
                    val desired = CampusNetwork.routes.resolve(entryUrl)
                    val sameRoute = NwpuWebVpnRouter.isWrapped(current) == NwpuWebVpnRouter.isWrapped(desired)
                    val canResume = if (scopedHistory == null) isServicePage(current)
                        else NwpuAuthPolicy.isOfficialPage(current)
                    if (view.hasPendingCampusPayment || sameRoute && canResume && view.progress == 100) {
                        if (view.progress == 100) client.onPageFinished(view, current)
                        else client.onPageStarted(view, current, null)
                    } else {
                        view.loadUrl(CampusNetwork.routes.resolve(entryUrl))
                    }
                }
                resume = task
                view.post(task)
            } else if (autoLoad) {
                val entry = CampusNetwork.routes.resolve(entryUrl)
                client.onPageStarted(view, entry, null)
                view.loadUrl(entry)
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

/** Trigger a fresh official read only after a payment handoff actually left the activity. */
@Composable
internal fun RefreshAfterCampusPayment(pending: () -> Boolean, onReturn: () -> Unit) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val shouldRefresh by rememberUpdatedState(pending)
    val returnToService by rememberUpdatedState(onReturn)
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        var left = false
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> left = shouldRefresh()
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    if (left && shouldRefresh()) returnToService()
                    left = false
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

private object DetachedCampusServiceClient : NwpuWebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        request.isForMainFrame && !NwpuAuthPolicy.isOfficialPage(request.url.toString())

    override fun onPageFinished(view: WebView, url: String) {
        if (view.url == url && NwpuAuthPolicy.isOfficialPage(url)) CookieManager.getInstance().flush()
    }
}
