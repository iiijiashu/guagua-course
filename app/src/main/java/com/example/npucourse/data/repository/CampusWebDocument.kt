package com.example.npucourse.data.repository

import android.webkit.WebView
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

/** Executes a synchronous DOM read/action in the expected document, including the official WebVPN origin. */
internal suspend fun WebView.campusDocument(host: String, body: String): JSONObject? = withContext(Dispatchers.Main.immediate) {
    if (NwpuWebViewPool.isDiscarded(this@campusDocument)) throw CancellationException("校园页面已关闭")
    if (NwpuWebVpnRouter.host(url) != host) return@withContext null
    val guard = NwpuWebVpnRouter.originGuardForUrl(url, host) ?: return@withContext null
    val script = "(function(){if (!($guard)) return null;\n$body\n})()"
    val raw = withTimeoutOrNull(CampusNetworkAdvisor.API_MILLIS) {
        suspendCancellableCoroutine<String> { continuation ->
            evaluateJavascript(script) { if (continuation.isActive) continuation.resume(it ?: "null") }
        }
    } ?: throw IllegalStateException("学校网页读取超时")
    if (raw == "null" || raw.isBlank()) null else JSONObject(raw)
}

internal suspend fun <T> campusAction(action: suspend () -> T): Result<T> = try {
    Result.success(action())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}
