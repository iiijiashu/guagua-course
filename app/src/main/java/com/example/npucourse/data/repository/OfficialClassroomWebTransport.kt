package com.example.npucourse.data.repository

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.RenderProcessGoneDetail
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.importer.NwpuLoginBrowser
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.json.JSONTokener

/** Runs the official page normally, keeping cookies and browser verification inside WebView. */
internal class OfficialClassroomWebTransport(context: Context) : AutoCloseable {
    class VerificationRequired(message: String) : IllegalStateException(message)
    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private val closed = AtomicBoolean(false)
    private var browser: WebView? = null
    private var browserSessionGeneration = -1L
    private var navigationRejected = false
    private var loginRequired = false
    private var pageFailed = false

    suspend fun request(path: String, body: String? = null): String {
        require(allowedRequest(path, body)) { "教室查询地址无效" }
        require(body == null || body.toByteArray(Charsets.UTF_8).size <= 32_000)
        return mutex.withLock {
            withContext(Dispatchers.Main.immediate) {
                check(!closed.get()) { "查询已关闭" }
                try {
                    withTimeout(40_000) {
                        val generation = NwpuSession.events.value
                        if (browserSessionGeneration != generation) {
                            destroyBrowser()
                            browserSessionGeneration = generation
                        }
                        val view = browser ?: createBrowser().also { browser = it; it.loadUrl(ORIGIN + PAGE) }
                        val campusDeclaration = awaitPage(view)
                        if (path == PAGE) campusDeclaration else fetch(view, path, body)
                    }
                } catch (failure: Throwable) {
                    // Cancellation also aborts pending fetch/page JavaScript, without clearing shared cookies.
                    withContext(NonCancellable) { destroyBrowser() }
                    if (failure is TimeoutCancellationException) throw IllegalStateException("教务连接超时，请重新登录后重试", failure)
                    throw failure
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createBrowser(): WebView {
        navigationRejected = false
        loginRequired = false
        pageFailed = false
        return WebView(appContext).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.userAgentString = NwpuLoginBrowser.desktopUserAgent(WebSettings.getDefaultUserAgent(appContext))
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                private var returnedFromSso = false

                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    loginRequired = false
                    // 新一次主框架加载开始，上一轮的失败标记必须失效；
                    // 否则一次 ERR_ABORTED（WAF 挑战/页面自跳转）会让后续
                    // 成功加载也被当成网络故障，直到 WebView 重建。
                    pageFailed = false
                    if (!allowedNavigation(url)) {
                        navigationRejected = true
                        view.stopLoading()
                    }
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    val allowed = allowedNavigation(request.url.toString())
                    if (!allowed) navigationRejected = true
                    return !allowed
                }
                @Deprecated("Legacy WebView callback")
                override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                    val allowed = allowedNavigation(url)
                    if (!allowed) navigationRejected = true
                    return !allowed
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (browser !== view || view.url != url || navigationRejected) return
                    when {
                        NwpuAuthPolicy.isCasPasswordPage(url) -> loginRequired = true
                        allowedPage(Uri.parse(url)) -> CookieManager.getInstance().flush()
                        NwpuAuthPolicy.isJwxtSsoReturn(url) && !returnedFromSso -> {
                            returnedFromSso = true
                            view.loadUrl(ORIGIN + PAGE)
                        }
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) pageFailed = true
                }

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    if (!request.isForMainFrame) return
                    if (response.statusCode in setOf(401, 403)) loginRequired = true
                    else if (response.statusCode != 412) pageFailed = true
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    pageFailed = true
                    if (browser === view) browser = null
                    view.destroy()
                    return true
                }
            }
        }
    }

    private suspend fun awaitPage(view: WebView): String = withTimeout(20_000) {
        while (true) {
            check(!closed.get()) { "查询已关闭" }
            check(!navigationRejected) { "请先登录翱翔教务，再返回查询" }
            check(!pageFailed) { "教务页面暂不可用，请检查网络后重试" }
            if (loginRequired) throw VerificationRequired("教务需要登录，请在应用内完成验证")
            // Return only the campus declaration, never the page's account data or cookies.
            val result = evaluate(view, """
                (() => {
                  if (location.origin !== '$ORIGIN' || location.pathname !== '$PAGE') return '';
                  for (const script of document.scripts) {
                    const m = script.textContent.match(/(?:var|let|const)\s+_campusList\s*=\s*(\[[^;]*?\])\s*;/);
                    if (m && m[0].length <= 20000) return m[0];
                  }
                  return '';
                })()
            """.trimIndent())
            if (result.isNotEmpty()) return@withTimeout result
            delay(150)
        }
        @Suppress("UNREACHABLE_CODE") ""
    }

    private suspend fun fetch(view: WebView, path: String, body: String?): String {
        val key = "__npuClassroom_" + UUID.randomUUID().toString().replace("-", "")
        val options = JSONObject().put("method", if (body == null) "GET" else "POST")
            .put("credentials", "same-origin").put("mode", "same-origin").put("redirect", "error")
        if (body != null) options.put("headers", JSONObject().put("Content-Type", "application/json;charset=UTF-8")).put("body", body)
        evaluate(view, """
            (function() {
              if (location.origin !== '$ORIGIN' || location.pathname !== '$PAGE') return '';
              var slot = window['$key'] = {result:null};
              var options = $options;
              var timer = setTimeout(function(){ if (!slot.result) slot.result = {status:0, timeout:true}; }, 18000);
              fetch(${JSONObject.quote(path)}, options)
                .then(function(r){
                  r.text().then(function(t){
                    if (t && t.length > 2000000) t = t.substring(0, 2000000);
                    slot.result = (r.status === 200) ? {status:200, text:t} : {status:r.status};
                    clearTimeout(timer);
                  });
                })
                .catch(function(){ slot.result = {status:0}; clearTimeout(timer); });
              return 'started';
            })()
        """.trimIndent()).also { check(it == "started") { "请重新登录教务后查询" } }
        try {
            return withTimeout(20_000) {
                while (true) {
                    check(!closed.get()) { "查询已关闭" }
                    check(!navigationRejected && allowedPage(Uri.parse(view.url.orEmpty()))) { "请重新登录教务后查询" }
                    val raw = evaluate(view, "JSON.stringify((window['$key']?window['$key'].result:null) || null)")
                    if (raw != "null" && raw.isNotBlank()) {
                        require(raw.length <= 12_000_000) { "教务响应过大" }
                        val result = JSONObject(raw)
                        val code = result.optInt("status")
                        if (com.example.npucourse.BuildConfig.DEBUG) android.util.Log.w("NpuClassroom", "web ${path.substringBefore('?')} HTTP $code")
                        check(code !in listOf(401, 403)) { "教务登录已失效，请重新登录" }
                        check(code == 200) { "教务暂时无法响应，请稍后重试" }
                        val text = result.getString("text")
                        require(text.toByteArray(Charsets.UTF_8).size <= 2_000_000)
                        check(!text.trimStart().startsWith('<')) { "教务登录已失效，请重新登录" }
                        return@withTimeout text
                    }
                    delay(100)
                }
                @Suppress("UNREACHABLE_CODE") ""
            }
        } finally {
            // No suspended cleanup: the enclosing error path destroys the view if cancelled.
            if (!closed.get() && browser === view) view.evaluateJavascript("delete window['$key'];", null)
        }
    }

    private suspend fun evaluate(view: WebView, script: String): String = suspendCancellableCoroutine { continuation ->
        check(!closed.get() && browser === view) { "查询已关闭" }
        view.evaluateJavascript(script) { raw ->
            if (continuation.isActive) continuation.resume(runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty())
        }
    }

    override fun close() {
        closed.set(true)
        if (Looper.myLooper() == Looper.getMainLooper()) destroyBrowser()
        else Handler(Looper.getMainLooper()).post { destroyBrowser() }
    }

    private fun destroyBrowser() {
        val view = browser ?: return
        browser = null
        (view.parent as? ViewGroup)?.removeView(view)
        view.stopLoading()
        view.destroy()
    }

    private fun allowedPage(uri: Uri): Boolean = uri.scheme == "https" && uri.host == "jwxt.nwpu.edu.cn" &&
        (uri.port == -1 || uri.port == 443) && uri.userInfo == null && uri.path == PAGE

    private fun allowedNavigation(url: String): Boolean = allowedPage(Uri.parse(url)) ||
        NwpuAuthPolicy.isCasPasswordPage(url) || NwpuAuthPolicy.isJwxtSsoReturn(url)

    private fun allowedRequest(path: String, body: String?): Boolean = if (body != null) path == "/student/ws/room-borrow/free-list" else {
        path == PAGE || Regex("/student/ws/room/get-buildings\\?campusId=[1-9][0-9]*&hasDataPermission=false").matches(path) ||
            Regex("/student/ws/room-borrow/get-unit-campus\\?campusId=[1-9][0-9]*").matches(path) ||
            Regex("/student/ws/room/get-rooms\\?buildingId=[1-9][0-9]*&hasDataPermission=false&hasUsableDepartPermission=false").matches(path)
    }

    private companion object {
        const val ORIGIN = "https://jwxt.nwpu.edu.cn"
        const val PAGE = "/student/for-std/room-free"
    }
}
