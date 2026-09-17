package com.example.npucourse.domain.auth

import android.webkit.WebView
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener

/** Page-finished precedes school's asynchronous selectize initialization. */
object NwpuAuthContextWaiter {
    enum class ProbeState { READY, WAITING, INVALID }
    fun state(current: Boolean, sameDocument: Boolean, terminalFailure: Boolean, ready: Boolean): ProbeState =
        when {
            !current || !sameDocument || terminalFailure -> ProbeState.INVALID
            ready -> ProbeState.READY
            else -> ProbeState.WAITING
        }

    suspend fun awaitReady(view: WebView, expectedUrl: String, timeoutMillis: Long = 12_000,
        isCurrent: () -> Boolean = { true }): Boolean = withContext(Dispatchers.Main.immediate) {
        var documentToken: String? = null
        val nonce = UUID.randomUUID().toString()
        withTimeoutOrNull(timeoutMillis) {
            while (true) {
                if (!isCurrent() || view.url != expectedUrl) return@withTimeoutOrNull false
                val raw = withTimeoutOrNull(250) {
                    suspendCancellableCoroutine<String?> { continuation ->
                        view.evaluateJavascript("""
                            (()=>{
                              const token=window.__npucourseContextDocument || (window.__npucourseContextDocument=${JSONObject.quote(nonce)}+':'+Date.now()+':'+Math.random());
                              const failed=!!document.querySelector('input[type="password"],form[action*="cas/login"]') ||
                                /(?:HTTP Status (?:401|403|412|500)|412 Precondition Failed|403 Forbidden|401 Unauthorized)/i.test(document.title);
                              const ready=${NwpuAuthPolicy.AUTHENTICATED_COURSE_CONTEXT_SCRIPT.trim()};
                              return JSON.stringify({token,failed,ready});
                            })()
                        """.trimIndent()) { value ->
                            if (continuation.isActive) continuation.resume(value)
                        }
                    }
                }
                val probe = runCatching { JSONObject(JSONTokener(raw).nextValue() as String) }.getOrNull()
                if (probe != null) {
                    val token = probe.getString("token")
                    if (documentToken == null) documentToken = token
                    when (state(isCurrent() && view.url == expectedUrl, documentToken == token,
                        probe.getBoolean("failed"), probe.getBoolean("ready"))) {
                        ProbeState.READY -> return@withTimeoutOrNull true
                        ProbeState.INVALID -> return@withTimeoutOrNull false
                        ProbeState.WAITING -> Unit
                    }
                }
                delay(150)
            }
            @Suppress("UNREACHABLE_CODE") false
        } ?: false
    }
}
