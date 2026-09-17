package com.example.npucourse.data.repository

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private val closed = AtomicBoolean(false)
    private var browser: WebView? = null
    private var navigationRejected = false

    suspend fun request(path: String, body: String? = null): String {
        require(allowedRequest(path, body)) { "教室查询地址无效" }
        require(body == null || body.toByteArray(Charsets.UTF_8).size <= 32_000)
        return mutex.withLock {
            withContext(Dispatchers.Main.immediate) {
                check(!closed.get()) { "查询已关闭" }
                try {
                    withTimeout(40_000) {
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
        return WebView(appContext).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.userAgentString = NwpuLoginBrowser.desktopUserAgent(WebSettings.getDefaultUserAgent(appContext))
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    if (!allowedPage(Uri.parse(url))) {
                        navigationRejected = true
                        view.stopLoading()
                    }
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    val allowed = allowedPage(request.url)
                    if (!allowed) navigationRejected = true
                    return !allowed
                }
                @Deprecated("Legacy WebView callback")
                override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                    val allowed = allowedPage(Uri.parse(url))
                    if (!allowed) navigationRejected = true
                    return !allowed
                }
            }
        }
    }

    private suspend fun awaitPage(view: WebView): String = withTimeout(20_000) {
        while (true) {
            check(!closed.get()) { "查询已关闭" }
            check(!navigationRejected) { "请先登录翱翔教务，再返回查询" }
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
            (() => {
              if (location.origin !== '$ORIGIN' || location.pathname !== '$PAGE') return '';
              const slot = window['$key'] = {result:null, controller:new AbortController()};
              const options = $options; options.signal = slot.controller.signal;
              const timer = setTimeout(() => slot.controller.abort(), 18000);
              (async () => {
                try {
                  const r = await fetch(${JSONObject.quote(path)}, options);
                  if (r.status !== 200) { slot.result = {status:r.status}; return; }
                  const reader = r.body.getReader(); const decoder = new TextDecoder('utf-8');
                  let size = 0, text = '';
                  while (true) {
                    const part = await reader.read(); if (part.done) break;
                    size += part.value.byteLength;
                    if (size > 2000000) { await reader.cancel(); throw new Error('size'); }
                    text += decoder.decode(part.value, {stream:true});
                  }
                  text += decoder.decode();
                  slot.result = {status:200, text};
                } catch (_) { slot.result = {status:0}; }
                finally { clearTimeout(timer); }
              })();
              return 'started';
            })()
        """.trimIndent()).also { check(it == "started") { "请重新登录教务后查询" } }
        try {
            return withTimeout(20_000) {
                while (true) {
                    check(!closed.get()) { "查询已关闭" }
                    check(!navigationRejected && allowedPage(Uri.parse(view.url.orEmpty()))) { "请重新登录教务后查询" }
                    val raw = evaluate(view, "JSON.stringify(window['$key']?.result || null)")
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
            if (!closed.get() && browser === view) view.evaluateJavascript("window['$key']?.controller.abort(); delete window['$key'];", null)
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
