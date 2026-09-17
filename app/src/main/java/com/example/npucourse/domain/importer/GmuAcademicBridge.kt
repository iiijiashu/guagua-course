package com.example.npucourse.domain.importer

import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import kotlin.coroutines.resume

/** Follows the account portal's own school card without returning its session URL to the app. */
object GmuAcademicBridge {
    suspend fun followCard(webView: WebView): String = withContext(Dispatchers.Main) {
        val raw = withTimeoutOrNull(5_000L) {
            suspendCancellableCoroutine<String> { continuation ->
                webView.evaluateJavascript(SCRIPT) { value ->
                    if (continuation.isActive) continuation.resume(value ?: "null")
                }
            }
        } ?: return@withContext "timeout"
        runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: "missing"
    }

    internal const val SCRIPT = """
        (function() {
            var page = new URL(location.href);
            if (page.origin !== 'https://i.chaoxing.com' || page.username || page.password || page.pathname !== '/base') return 'wrong-page';
            var cards = Array.from(document.querySelectorAll('li[name="教务系统"][dataurl]')).filter(function(node) {
                var style = getComputedStyle(node);
                return node.getClientRects().length && style.display !== 'none' && style.visibility !== 'hidden';
            });
            if (!cards.length) return 'missing';
            if (cards.length !== 1) return 'ambiguous';
            var card = cards[0], target;
            try { target = new URL(card.getAttribute('dataurl'), page.href); } catch (_) { return 'untrusted'; }
            if (target.origin !== 'https://gmu.jw.chaoxing.com' || target.username || target.password || target.pathname !== '/admin/scanLogin') return 'untrusted';
            // The site's own handler supplies the live account handoff; never persist or return it.
            card.click();
            return 'clicked';
        })()
    """
}
