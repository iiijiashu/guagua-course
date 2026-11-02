package com.example.npucourse.data.auth

import android.annotation.SuppressLint
import android.content.Intent
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.npucourse.domain.auth.NwpuAuthPolicy

/**
 * 长驻 WebView 池：每个学校服务域一个独立 WebView 实例，应用生命周期内复用。
 *
 * 目的：登录态常驻。Cookie/Session 存活在 WebView 实例与全局 CookieManager 中，
 * 只要进程不退出，用户在任意一次会话中完成的 CAS 登录对后续所有页面复用，
 * 不再每次进入功能页都重新登录。
 *
 * 各业务的 WebView 不再自行 new/destroy，而是向池中索取：
 *   - [obtain]: 取出该 serviceKey 对应的常驻 WebView（首次调用时创建并加载首页）
 *   - 屏幕自己挂 WebViewClient 处理 onPageFinished
 *
 * Cookie 持久化：CookieManager 的 Cookie 写入应用私有目录并随 install 保留；
 * 覆盖了池 client 的屏幕需要在自己的 onPageFinished 里 flush()，进程被系统回收后重启才能恢复登录态。
 */
object NwpuWebViewPool {

    private val webViews = mutableMapOf<String, WebView>()

    /**
     * 取出（或创建）一个常驻 WebView。
     *
     * @param context 任意应用上下文（用于创建 WebView）
     * @param serviceKey 服务标识（如 "ic", "bus", "portal"），同一 key 复用同一实例
     * @param homeUrl 首次创建时加载的首页
     * @param desktopUserAgent 只有图书馆系统(ic)需要桌面 UA；支付类页面必须用设备默认 UA
     *
     * 注意：命中缓存时**不会**重新加载页面，因此也不会触发 onPageFinished。
     * 调用方必须先用 [cached]/[peek] 判断"这次是复用还是新建"，复用时要主动探测当前 URL：
     * 已就绪就直接跑加载逻辑，否则显式 loadUrl(入口)，否则会一直等不到回调（表现为死屏）。
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun obtain(
        context: Context,
        serviceKey: String,
        homeUrl: String,
        desktopUserAgent: Boolean = false,
    ): WebView {
        webViews[serviceKey]?.let { existing ->
            // 复用实例：先从旧父容器里摘下来，否则重新挂到新的 AndroidView 会抛
            // "The specified child already has a parent"
            (existing.parent as? ViewGroup)?.removeView(existing)
            return existing
        }
        return createWebView(context.applicationContext, homeUrl, desktopUserAgent).also { created ->
            webViews[serviceKey] = created
        }
    }

    /** 池中是否已有该服务的实例（用于判断"这次是复用还是新建"）。 */
    fun cached(serviceKey: String): WebView? = webViews[serviceKey]

    /**
     * 非学校域名的主框架跳转：支付 scheme（alipays://、weixin://）和第三方收银台页面
     * 交给系统打开（唤起支付宝/微信或浏览器）。
     *
     * 之前是"一律 return true 拦掉且不做任何处理"，结果用户点了支付**毫无反应**，
     * 只能认为 App 坏了。
     *
     * @return true 表示已由外部 App 接管；false 表示没有可用应用，交给 WebView 自己加载。
     */
    fun openExternally(view: WebView, uri: Uri): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        view.context.startActivity(intent)
        true
    }.getOrDefault(false)

    /**
     * 统一的主框架跳转策略：学校域名放行；其它域名先尝试外部打开，
     * 没有可用应用时返回 false 让 WebView 自己渲染（绝不静默丢弃）。
     */
    fun shouldInterceptNavigation(view: WebView, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame) return false
        if (NwpuAuthPolicy.isOfficialPage(request.url.toString())) return false
        return openExternally(view, request.url)
    }

    private fun createWebView(
        context: Context,
        homeUrl: String,
        desktopUserAgent: Boolean,
    ): WebView = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.javaScriptCanOpenWindowsAutomatically = true
        // 不要开多窗口：开了却没实现 onCreateWindow 时，target=_blank / window.open
        // （收银台常见）会被静默丢弃，用户点了没反应。关闭后新窗口在本 WebView 内打开。
        settings.setSupportMultipleWindows(false)
        settings.mediaPlaybackRequiresUserGesture = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.saveFormData = false
        // 手机屏适配：按桌面宽度渲染再整体缩放
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.textZoom = 100
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        // 桌面 UA 只给 ic（图书馆系统）：它的移动版在 Android WebView 上有 fetch 兼容 bug。
        // 校车支付页 / 校园卡支付 H5 对桌面 UA 敏感，必须保持手机默认 UA。
        if (desktopUserAgent) {
            settings.userAgentString =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {}

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                shouldInterceptNavigation(view, request)

            override fun onPageFinished(view: WebView, url: String) {
                if (view.url != url) return
                if (NwpuAuthPolicy.isCasPasswordPage(url)) {
                    runCatching {
                        context.assets.open("nwpu-login-guard.js").bufferedReader().use { it.readText() }
                    }.getOrNull()?.let { guard -> view.evaluateJavascript(guard, null) }
                }
                // 登录态落盘：CAS 登录完成后 Cookie 持久化，进程重启仍有效
                CookieManager.getInstance().flush()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                // WAF 挑战先 412 再自动重载，由 onPageFinished 兜底。
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {}

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                handler.cancel()
            }
        }
        loadUrl(homeUrl)
    }

    /** 该服务 WebView 是否存在（不新建）。 */
    fun peek(serviceKey: String): WebView? = webViews[serviceKey]

    /** 仅在退出账号等明确操作时清理单个服务会话；常规使用不调用。 */
    fun clearService(serviceKey: String) {
        webViews.remove(serviceKey)?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
    }
}
