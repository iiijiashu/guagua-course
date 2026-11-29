package com.example.npucourse.data.auth

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebViewClient
import android.webkit.ValueCallback
import android.webkit.WebView
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import com.example.npucourse.data.preferences.CampusLifeStore
import com.example.npucourse.data.preferences.CampusDisplayStore
import com.example.npucourse.data.preferences.RecentBookingCompanions
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import java.util.Collections
import java.util.WeakHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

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

    internal lateinit var logoutStore: CampusLogoutStore
        private set

    internal fun initializeLogoutStore(app: Context) {
        logoutStore = CampusLogoutStore(app.getSharedPreferences(NwpuCredentialStore.FILE, Context.MODE_PRIVATE))
    }

    private val webViews = mutableMapOf<String, WebView>()
    private val discardedViews = Collections.newSetFromMap(WeakHashMap<WebView, Boolean>())

    private val externalSchemes = setOf("https", "alipay", "alipays", "weixin")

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
        loadHome: Boolean = true,
    ): WebView {
        logoutStore.recordVisitedUrl(homeUrl)
        webViews[serviceKey]?.let { existing ->
            // 复用实例：先从旧父容器里摘下来，否则重新挂到新的 AndroidView 会抛
            // "The specified child already has a parent"
            (existing.parent as? ViewGroup)?.removeView(existing)
            return existing
        }
        return createWebView(context.applicationContext, homeUrl, desktopUserAgent, loadHome).also { created ->
            webViews[serviceKey] = created
        }
    }

    /** 池中是否已有该服务的实例（用于判断"这次是复用还是新建"）。 */
    fun cached(serviceKey: String): WebView? = webViews[serviceKey]

    private fun openExternally(view: WebView, uri: Uri): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        view.context.startActivity(intent)
        true
    }.getOrDefault(false)

    /** Official pages remain inside the WebView. Payment handoffs are initiated by the payment screens. */
    fun shouldInterceptNavigation(
        view: WebView,
        request: WebResourceRequest,
        allowPaymentHandoff: Boolean = false,
        onExternalOpened: () -> Unit = {},
    ): Boolean {
        if (!request.isForMainFrame) return false
        val target = request.url.toString()
        if (NwpuAuthPolicy.isOfficialPage(target)) {
            logoutStore.recordVisitedUrl(target)
            return false
        }
        val uri = request.url.normalizeScheme()
        if (allowPaymentHandoff && uri.scheme in externalSchemes && openExternally(view, uri)) onExternalOpened()
        return true
    }

    private fun createWebView(
        context: Context,
        homeUrl: String,
        desktopUserAgent: Boolean,
        loadHome: Boolean,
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
        applyDarkModePolicy(this)
        // 桌面 UA 只给 ic（图书馆系统）：它的移动版在 Android WebView 上有 fetch 兼容 bug。
        // 校车支付页 / 校园卡支付 H5 对桌面 UA 敏感，必须保持手机默认 UA。
        if (desktopUserAgent) {
            settings.userAgentString = desktopUserAgent(context)
        }
        CookieManager.getInstance().setAcceptCookie(true)
        // 学校门户/认证中心大量使用 iframe 做静默登录，禁止第三方 cookie 会让会话读不到（401）
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient = object : NwpuWebViewClient() {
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
        // WebChromeClient 必须有：没有它时网页里的 alert/confirm 一律按"取消"处理 ——
        // 收银台"确认支付?"点确定等于取消，用户会以为支付失败了；文件选择/下载也全哑。
        webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                val activity = attachedWebActivity(view)?.takeUnless { it.isFinishing || it.isDestroyed }
                if (activity == null) {
                    result.cancel()
                    return true
                }
                android.app.AlertDialog.Builder(activity)
                    .setMessage(message)
                    .setPositiveButton("知道了") { _, _ -> result.confirm() }
                    .setOnCancelListener { result.cancel() }
                    .show()
                return true
            }

            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                val activity = attachedWebActivity(view)?.takeUnless { it.isFinishing || it.isDestroyed }
                if (activity == null) {
                    result.cancel()
                    return true
                }
                android.app.AlertDialog.Builder(activity)
                    .setMessage(message)
                    .setPositiveButton("确定") { _, _ -> result.confirm() }
                    .setNegativeButton("取消") { _, _ -> result.cancel() }
                    .setOnCancelListener { result.cancel() }
                    .show()
                return true
            }

            override fun onShowFileChooser(
                view: WebView,
                filePathCallback: ValueCallback<Array<android.net.Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean = (attachedWebActivity(view) as? NwpuWebFileChooserHost)
                ?.chooseWebFiles(view, filePathCallback, fileChooserParams) ?: false
        }
        // 受保护文件由当前页面的 Activity 下载并交给系统文档选择器保存。
        setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (url != null) {
                (attachedWebActivity(this) as? NwpuWebDownloadHost)
                    ?.downloadCampusDocument(this, url, userAgent, contentDisposition, mimeType)
            }
        }
        if (loadHome) loadUrl(homeUrl)
    }

    /** 该服务 WebView 是否存在（不新建）。 */
    fun peek(serviceKey: String): WebView? = webViews[serviceKey]

    /** Idempotent for pooled and standalone views, including AndroidView's later onRelease. */
    fun discard(view: WebView) {
        if (!discardedViews.add(view)) return
        webViews.entries.removeAll { it.value === view }
        runCatching { (attachedWebActivity(view) as? NwpuWebFileChooserHost)?.cancelWebFileSelection(view) }
        runCatching { (view.parent as? ViewGroup)?.removeView(view) }
        // A dead renderer cannot be reloaded or have its history queried.
        runCatching { view.destroy() }
    }

    fun isDiscarded(view: WebView): Boolean = view in discardedViews

    /** 仅在退出账号等明确操作时清理单个服务会话；常规使用不调用。 */
    fun clearService(serviceKey: String) {
        webViews[serviceKey]?.let(::discard)
    }

    /** 清理全部服务会话（用于"退出登录"或内存紧张时释放渲染进程）。 */
    fun clearAll() {
        webViews.keys.toList().forEach { clearService(it) }
    }

    /** Clears pooled service sessions except the active WebView being retained. */
    fun clearAllExcept(keep: WebView?) {
        webViews.entries.toList().forEach { (key, view) ->
            if (view !== keep) clearService(key)
        }
    }

    /** Clears school sessions. Independent parcel services share the cookie jar. */
    fun logoutAll(context: Context, onComplete: (() -> Unit)? = null) {
        val app = context.applicationContext
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Handler(Looper.getMainLooper()).post { logoutAll(app, onComplete) }
            return
        }
        pendingLogout?.let { callbacks ->
            if (onComplete != null) callbacks += onComplete
            return
        }
        val callbacks = listOfNotNull(onComplete).toMutableList()
        pendingLogout = callbacks
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                val origins = logoutStore.begin()
                NwpuSession.signedOut()
                app.getSystemService(android.app.NotificationManager::class.java)?.cancel(410)
                clearAll()
                CampusDisplayStore(app).clear()
                CampusLifeStore(app).clearAllCampusData()
                RecentBookingCompanions(app).clearAll()
                NwpuCredentialStore(app, "cas").clear()
                NwpuCredentialStore(app, "network").clear()
                SportsSessionStore(app).clear()
                expireSchoolCookiesAndStorage(origins)
                withTimeout(30_000L) { clearSchoolDomStorage(app, origins) }
                logoutStore.complete(origins)
            } catch (_: Exception) {
                android.widget.Toast.makeText(app, "校园网页数据清理未完成，请重试退出", android.widget.Toast.LENGTH_LONG).show()
                return@launch
            } finally {
                pendingLogout = null
            }
            callbacks.forEach { it() }
        }
    }

    private var pendingLogout: MutableList<() -> Unit>? = null

    private fun expireSchoolCookiesAndStorage(origins: Set<String>) {
        val cookies = CookieManager.getInstance()
        val storage = WebStorage.getInstance()
        for (origin in origins) {
            storage.deleteOrigin(origin)
            val host = Uri.parse(origin).host ?: continue
            val domains = buildSet {
                add("")
                var domain = host
                while (domain.endsWith(".nwpu.edu.cn")) {
                    add("; Domain=$domain")
                    domain = domain.substringAfter('.')
                }
                add("; Domain=nwpu.edu.cn")
            }
            // CAS and the business applications can also set cookies scoped below the origin root.
            val paths = schoolCookiePaths(origin)
            for (path in paths) {
                val url = origin + path
                for (name in schoolCookieNames(cookies.getCookie(url))) {
                    for (domain in domains) cookies.setCookie(url, "$name=; Max-Age=0; Path=$path; Secure; HttpOnly$domain")
                }
            }
        }
        cookies.flush()
        check(origins.none { origin -> schoolCookiePaths(origin).any { path ->
            schoolCookieNames(cookies.getCookie(origin + path)).isNotEmpty()
        } }) { "校园网页 Cookie 未清理" }
    }

    internal fun schoolCookiePaths(origin: String): List<String> =
        when (NwpuWebVpnRouter.host(origin)) {
            "uis.nwpu.edu.cn" -> listOf("/", "/cas", "/cas/", "/cas/login")
            "jwxt.nwpu.edu.cn" -> listOf("/", "/student", "/student/")
            "hq-bus.nwpu.edu.cn" -> listOf("/", "/bs", "/bs/")
            "zizhu.nwpu.edu.cn" -> listOf("/", "/sso", "/sso/ids", "/sso/ids/")
            "yktapp.nwpu.edu.cn" -> listOf("/", "/jfdt", "/jfdt/", "/jfdt/charge", "/berserker-auth", "/berserker-auth/")
            "yktpay.nwpu.edu.cn" -> listOf("/", "/cashier-mobile", "/cashier-mobile/")
            "ic.nwpu.edu.cn" -> listOf("/", "/ic-web", "/ic-web/")
            "ecampus.nwpu.edu.cn" -> listOf("/", "/portal-api", "/portal-api/")
            "mail.nwpu.edu.cn" -> listOf("/", "/coremail", "/coremail/", "/cmcuapi/sso", "/cmcuapi/sso/", "/cmcuapi/sso/oauth2")
            else -> listOf("/")
        } + listOf("/cmcuapi", "/cmcuapi/")

    // WebStorage.deleteOrigin alone does not clear HTML5 localStorage on all WebView versions.
    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun clearSchoolDomStorage(context: Context, origins: Set<String>) {
        val cleaner = WebView(context)
        cleaner.settings.javaScriptEnabled = true
        cleaner.settings.domStorageEnabled = true
        cleaner.settings.blockNetworkLoads = true
        cleaner.settings.allowFileAccess = false
        cleaner.settings.allowContentAccess = false
        try {
            for (origin in origins) {
                val base = "$origin/"
                suspendCancellableCoroutine<Unit> { done ->
                    cleaner.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) {
                            if (!done.isActive || url != base) return
                            view.evaluateJavascript("location.origin === '$origin' && (localStorage.clear(), localStorage.length === 0)") { result ->
                                if (done.isActive) {
                                    if (result == "true") done.resume(Unit)
                                    else done.resumeWithException(IllegalStateException("校园网页存储未清理"))
                                }
                            }
                        }
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            if (done.isActive) done.resumeWithException(IllegalStateException("网页组件已退出"))
                            return true
                        }
                    }
                    cleaner.loadDataWithBaseURL(base, "<!doctype html><title></title>", "text/html", "UTF-8", base)
                }
            }
        } finally {
            cleaner.destroy()
        }
    }

    /**
     * 网页组件是否可用 + 版本是否够用。
     *
     * 老内核（Chrome<80）不支持可选链，注入脚本会直接语法错误 → 所有接口静默超时；
     * 被 MDM/系统设置停用时 `WebView(context)` 会抛异常 → 直接闪退。
     * 两种情况都必须在这里挡住并给出人话提示，而不是让用户面对"转圈然后没反应"。
     */
    fun probe(context: Context): WebCapability {
        capability?.let { return it }
        val created = runCatching { WebView(context.applicationContext).apply { destroy() } }
        if (created.isFailure) {
            return WebCapability.Unavailable.also { capability = it }
        }
        val version = runCatching {
            context.packageManager.getPackageInfo(WebView.getCurrentWebViewPackage()?.packageName ?: "", 0)
                .versionName
        }.getOrNull()
        val major = version?.substringBefore('.')?.toIntOrNull() ?: 0
        val result = if (major in 1 until MIN_CHROMIUM_MAJOR) {
            WebCapability.TooOld(version ?: major.toString())
        } else {
            WebCapability.Ready
        }
        capability = result
        return result
    }

    private var capability: WebCapability? = null

    /** 网页组件能力判定结果。 */
    sealed interface WebCapability {
        data object Ready : WebCapability
        data object Unavailable : WebCapability
        data class TooOld(val version: String) : WebCapability
    }

    /** 注入脚本只用 ES5 语法，但如果内核低于此版本，学校页面本身也会崩，直接拦。 */
    private const val MIN_CHROMIUM_MAJOR = 80

    internal fun schoolCookieNames(header: String?): Set<String> = header.orEmpty().split(';').mapNotNull {
        val name = it.substringBefore('=', "").trim()
        name.takeIf { cookieName.matches(it) }
    }.toSet()

    private val cookieName = Regex("""[!#$%&'*+.^_`|~0-9A-Za-z-]+""")

    /**
     * 桌面 UA：从设备真实 UA 里抠出 Chrome/版本号再拼桌面串。
     * 写死一个 "Chrome/120" 会让老内核收到它跑不动的现代代码，也容易触发风控。
     */
    private fun desktopUserAgent(context: Context): String {
        val deviceUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
        val chrome = Regex("Chrome/(\\d+(?:\\.\\d+)*)").find(deviceUa)?.groupValues?.getOrNull(1)
        val chromeToken = if (chrome != null) "Chrome/$chrome" else "Chrome/80.0.0.0"
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "$chromeToken Safari/537.36"
    }

    /** 关闭网页的暗色算法：学校页面（尤其 CAS 二维码）被反色后无法使用。 */
    private fun applyDarkModePolicy(view: WebView) {
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                view.settings.isAlgorithmicDarkeningAllowed = false
            } else if (android.os.Build.VERSION.SDK_INT >= 29) {
                view.settings.forceDark = WebSettings.FORCE_DARK_OFF
            }
        }
    }
}
