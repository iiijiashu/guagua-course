package com.example.npucourse.data.auth

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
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
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.campus.CampusChannelState
import com.example.npucourse.domain.importer.NwpuLoginBrowser
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal class CampusProbeFailure(val state: CampusChannelState) : IllegalStateException()

/** A disposable main-thread browser. It never takes ownership of an interactive service view. */
@SuppressLint("SetJavaScriptEnabled")
internal class CampusStatusBrowser(
    context: Context,
    private val serviceHosts: Set<String>,
    desktop: Boolean = false,
) : AutoCloseable {
    private var completedUrl: String? = null
    private var failure: CampusChannelState? = null
    private var waitingForWaf = false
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
                waitingForWaf = false
                if (!allowed(url)) {
                    failure = CampusChannelState.Unavailable
                    view.stopLoading()
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame || allowed(request.url.toString())) return false
                failure = CampusChannelState.Unavailable
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (view.url == url && allowed(url)) completedUrl = url
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (!request.isForMainFrame) return
                when (response.statusCode) {
                    412 -> waitingForWaf = true // The school's own page may reload after its challenge.
                    401, 403 -> failure = CampusChannelState.Verify
                    else -> failure = CampusChannelState.Unavailable
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) failure = CampusChannelState.Unavailable
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                handler.cancel()
                failure = CampusChannelState.Unavailable
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                failure = CampusChannelState.Unavailable
                destroyed = true
                view.destroy()
                return true
            }
        }
    }

    suspend fun open(url: String, ready: (String) -> Boolean): String {
        require(allowed(url))
        failure?.let { throw CampusProbeFailure(it) }
        completedUrl = null
        view.loadUrl(url)
        return await(12_000) {
            val current = completedUrl?.takeIf { it == view.url && !waitingForWaf } ?: return@await null
            when {
                Uri.parse(current).host in loginHosts && evaluateBoolean(LOGIN_FORM) ->
                    throw CampusProbeFailure(CampusChannelState.Verify)
                ready(current) -> current
                else -> null
            }
        } ?: throw CampusProbeFailure(if (waitingForWaf) CampusChannelState.Verify else CampusChannelState.Unavailable)
    }

    suspend fun <T : Any> await(timeoutMillis: Long, check: suspend () -> T?): T? = withTimeoutOrNull(timeoutMillis) {
        var result: T? = null
        while (result == null) {
            failure?.let { throw CampusProbeFailure(it) }
            result = check()
            if (result == null) delay(150)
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

    private fun allowed(url: String): Boolean = NwpuAuthPolicy.isOfficialPage(url) &&
        Uri.parse(url).host.let { it in serviceHosts || it in loginHosts }

    override fun close() {
        if (destroyed) return
        destroyed = true
        view.stopLoading()
        view.destroy()
    }

    private companion object {
        val loginHosts = setOf("uis.nwpu.edu.cn", "authcenter.nwpu.edu.cn", "webvpn.nwpu.edu.cn")
        const val LOGIN_FORM = "document.readyState !== 'loading' && !!document.querySelector('input[type=password],#fm1,#fm2')"
    }
}
