package com.example.npucourse.data.auth

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.domain.campus.CampusChannelState
import com.example.npucourse.domain.importer.NwpuLoginBrowser
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal class CampusProbeFailure(val state: CampusChannelState, val note: String? = null) : IllegalStateException(note)

/** A disposable main-thread browser. It never takes ownership of an interactive service view. */
@SuppressLint("SetJavaScriptEnabled")
internal class CampusStatusBrowser(
    context: Context,
    private val serviceHosts: Set<String>,
    desktop: Boolean = false,
    private val openTimeoutMillis: Long = 10_000L,
) : AutoCloseable {
    private var completedUrl: String? = null
    private var failure: CampusProbeFailure? = null
    private var wafNote: String? = null
    private var destroyed = false
    val view = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        if (desktop) settings.userAgentString = NwpuLoginBrowser.desktopUserAgent(settings.userAgentString)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        // DOM readiness checks need a viewport even when this view has no window.
        measure(View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        layout(0, 0, 960, 720)
        webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                completedUrl = null
                wafNote = null
                if (!allowed(url)) {
                    failure = blocked(android.net.Uri.parse(url).host)
                    view.stopLoading()
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame || allowed(request.url.toString())) return false
                failure = blocked(request.url.host)
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (view.url == url && allowed(url)) {
                    completedUrl = url
                    if (NwpuWebVpnRouter.host(url) in serviceHosts) CookieManager.getInstance().flush()
                }
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (!request.isForMainFrame) return
                val host = request.url.host.orEmpty()
                val code = response.statusCode
                when (code) {
                    412 -> wafNote = "HTTP 412 安全验证拦截（$host）" // The school's own page may reload after its challenge.
                    401, 403 -> failure = CampusProbeFailure(CampusChannelState.Verify, "HTTP $code 登录态失效（$host）")
                    else -> failure = CampusProbeFailure(CampusChannelState.Unavailable, "HTTP $code 校方服务异常（$host）")
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) failure = CampusProbeFailure(CampusChannelState.Unavailable,
                    CampusNetworkAdvisor.webError(error.errorCode, error.description?.toString(), request.url.host, CampusNetwork.environment.value))
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                handler.cancel()
                failure = CampusProbeFailure(CampusChannelState.Unavailable, "SSL 证书校验异常（${android.net.Uri.parse(error.url).host.orEmpty()}）")
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                failure = CampusProbeFailure(CampusChannelState.Unavailable, "网页进程中断，请重试")
                destroyed = true
                view.destroy()
                return true
            }
        }
    }

    suspend fun open(url: String, ready: (String) -> Boolean): String {
        require(allowed(url))
        if (destroyed) throw CampusProbeFailure(CampusChannelState.Unavailable)
        // The next channel can use the same host even if the previous endpoint returned an error.
        failure = null
        wafNote = null
        completedUrl = null
        view.loadUrl(CampusNetwork.routes.resolve(url))
        return await(openTimeoutMillis) {
            val current = completedUrl?.takeIf { it == view.url && wafNote == null } ?: return@await null
            when {
                NwpuWebVpnRouter.isLoginHost(current) && evaluateBoolean(LOGIN_FORM) ->
                    throw CampusProbeFailure(CampusChannelState.Verify)
                ready(current) -> current
                else -> null
            }
        } ?: throw if (wafNote != null) CampusProbeFailure(CampusChannelState.Verify,
            "$wafNote。安全验证（HTTP 412）未自动完成，请点处理完成验证")
        else CampusProbeFailure(CampusChannelState.Unavailable, CampusNetworkAdvisor.waiting(CampusNetwork.environment.value, failed = true))
    }

    suspend fun <T : Any> await(timeoutMillis: Long, check: suspend () -> T?): T? = withTimeoutOrNull(timeoutMillis) {
        var result: T? = null
        while (result == null) {
            failure?.let { throw it }
            result = check()
            if (result == null) delay(400)
        }
        result
    }

    private suspend fun evaluateBoolean(script: String): Boolean = withTimeoutOrNull(750) {
        suspendCancellableCoroutine { continuation ->
            view.evaluateJavascript(script) { value ->
                if (continuation.isActive) continuation.resume(value == "true")
            }
        }
    } ?: false

    private fun blocked(host: String?) = CampusProbeFailure(CampusChannelState.Unavailable, "拦截外部跳转（${host.orEmpty()}）")

    private fun allowed(url: String): Boolean = NwpuWebVpnRouter.host(url) in serviceHosts || NwpuWebVpnRouter.isLoginHost(url)

    override fun close() {
        CookieManager.getInstance().flush()
        if (destroyed) return
        destroyed = true
        view.stopLoading()
        view.destroy()
    }

    private companion object {
        const val LOGIN_FORM = "document.readyState !== 'loading' && !!document.querySelector('input[type=password],#fm1,#fm2')"
    }
}
