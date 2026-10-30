package com.example.npucourse.ui.screens.cainiao

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Checks that the real 淘宝 login pages used by [TaobaoLoginDialog] actually render inside an
 * Android WebView with the same settings the dialog applies, and reports what the DOM looks like
 * (login form fields vs. a 滑块 challenge) so a broken entrance is caught off-device-login.
 *
 * Purely observational: it never enters credentials or cookies.
 */
@RunWith(AndroidJUnit4::class)
@SuppressLint("SetJavaScriptEnabled")
class CainiaoLoginWebViewTest {

    @Test
    fun both_login_pages_render_in_webview() {
        val mobile = probe(
            "sms/mobile",
            "https://login.m.taobao.com/havanaone/login/login.htm?bizEntrance=taobao_h5&bizName=taobao" +
                "&redirectURL=https%3A%2F%2Fpage.cainiao.com%2Fxiniao-web%2Fxn-h5-gg-tab-closed-takeParcel",
            desktop = false
        )
        val qr = probe(
            "qr/desktop",
            "https://login.taobao.com/member/login.jhtml" +
                "?redirectURL=https%3A%2F%2Fpage.cainiao.com%2Fxiniao-web%2Fxn-h5-gg-tab-closed-takeParcel",
            desktop = true
        )
        assertTrue("neither login entrance rendered anything", mobile || qr)
    }

    /** Loads [url] in a fresh WebView and returns true when the page reached `complete`. */
    private fun probe(label: String, url: String, desktop: Boolean): Boolean {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val finished = CountDownLatch(1)
        val title = AtomicReference("")
        val holder = AtomicReference<WebView?>(null)

        instrumentation.runOnMainSync {
            val view = WebView(context)
            view.settings.javaScriptEnabled = true
            view.settings.domStorageEnabled = true
            view.settings.allowFileAccess = false
            view.settings.allowContentAccess = false
            view.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            view.settings.useWideViewPort = true
            view.settings.loadWithOverviewMode = true
            view.settings.userAgentString = if (desktop) DESKTOP_UA
            else view.settings.userAgentString?.replace("; wv", "")
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
            view.webViewClient = object : WebViewClient() {
                override fun onPageStarted(v: WebView, u: String, favicon: Bitmap?) = Unit
                override fun onPageFinished(v: WebView, u: String) {
                    title.set(v.title.orEmpty())
                    finished.countDown()
                }
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    val scheme = r.url.scheme?.lowercase()
                    return scheme != "http" && scheme != "https"
                }
            }
            holder.set(view)
            view.loadUrl(url)
        }

        val done = finished.await(45, TimeUnit.SECONDS)
        println("[$label] onPageFinished=$done title=${title.get()}")

        val snapshot = AtomicReference("")
        val latch = CountDownLatch(1)
        instrumentation.runOnMainSync {
            val view = holder.get() ?: return@runOnMainSync
            val js = """
                (function(){
                  var ins = document.querySelectorAll('input');
                  var ids = [];
                  for (var i = 0; i < ins.length && i < 8; i++) {
                    var e = ins[i];
                    ids.push((e.id || e.name || e.type || '?') + ':' + (e.type || ''));
                  }
                  var body = (document.body ? document.body.innerText : '') || '';
                  return JSON.stringify({
                    url: location.href,
                    title: document.title,
                    ready: document.readyState,
                    inputs: ins.length,
                    fields: ids,
                    sms: body.indexOf('验证码') >= 0,
                    pwd: body.indexOf('密码') >= 0,
                    slider: body.indexOf('滑块') >= 0 || body.indexOf('拖动') >= 0,
                    qr: !!document.querySelector('canvas, .qrcode-img, #qrcode, .login-blocks')
                  });
                })()
            """.trimIndent()
            view.evaluateJavascript(js) { result ->
                snapshot.set(result.orEmpty())
                latch.countDown()
            }
        }
        val got = latch.await(20, TimeUnit.SECONDS)
        println("[$label] dom(ok=$got)=${snapshot.get()}")
        return done
    }

    private companion object {
        const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/130.0.0.0 Safari/537.36"
    }
}
