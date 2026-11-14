package com.example.npucourse.data.auth

import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient

/** Keep renderer recovery on the business client itself, preserving client identity checks. */
open class NwpuWebViewClient(
    onRendererGone: (WebView) -> Unit = {},
) : WebViewClient() {
    private val rendererGone = onRendererGone

    /** Cancel this client's pending work and clear its owner's references before disposal. */
    protected open fun onRendererGone(view: WebView) = rendererGone(view)

    final override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
        if (NwpuWebViewPool.isDiscarded(view)) return true
        // Cleanup must still finish if an owner has already left composition.
        runCatching { onRendererGone(view) }
        NwpuWebViewPool.discard(view)
        return true
    }
}
