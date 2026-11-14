package com.example.npucourse.ui.screens.importer

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.graphics.Bitmap
import android.view.ViewGroup
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.layout.*
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.npucourse.data.auth.NwpuWebViewClient
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.domain.school.SchoolCatalog
import com.example.npucourse.domain.school.SchoolOnlineStatus
import com.example.npucourse.ui.components.ImportActionBar
import com.example.npucourse.domain.importer.SchoolTimetableNavigation
import com.example.npucourse.domain.importer.SchoolTimetableLink
import com.example.npucourse.domain.importer.GmuAcademicBridge
import com.example.npucourse.domain.school.GmuAcademicSession
import com.example.npucourse.domain.importer.WduAcademicBridge
import com.example.npucourse.domain.school.WduAcademicSession
import com.example.npucourse.domain.school.WduLogin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SchoolBrowserPanel(schoolId: String, busy: Boolean, onExtract: (WebView) -> Unit, onFiles: () -> Unit,
                       onNavigate: () -> Unit = {}) {
    val context = LocalContext.current
    val school = SchoolCatalog.find(schoolId)
    var browser by remember(schoolId) { mutableStateOf<WebView?>(null) }
    var rendererGeneration by remember(schoolId) { mutableIntStateOf(0) }
    var rendererExits by remember(schoolId) { mutableIntStateOf(0) }
    var linksJob by remember(schoolId) { mutableStateOf<Job?>(null) }
    var bridgeJob by remember(schoolId) { mutableStateOf<Job?>(null) }
    var message by remember(schoolId) { mutableStateOf<String?>(null) }
    var currentUrl by remember(schoolId) { mutableStateOf<String?>(null) }
    var loading by remember(schoolId) { mutableStateOf(true) }
    var pageFailed by remember(schoolId) { mutableStateOf(false) }
    var canGoBack by remember(schoolId) { mutableStateOf(false) }
    var menuExpanded by remember(schoolId) { mutableStateOf(false) }
    var showHelp by remember(schoolId) { mutableStateOf(false) }
    var selectedEntryUrl by remember(schoolId) { mutableStateOf(school?.loginUrl.orEmpty()) }
    var resetEntryHistory by remember(schoolId) { mutableStateOf(true) }
    var findingLinks by remember(schoolId) { mutableStateOf(false) }
    var timetableLinks by remember(schoolId) { mutableStateOf(emptyList<SchoolTimetableLink>()) }
    val academicSession = remember(schoolId) { GmuAcademicSession() }
    val wduSession = remember(schoolId) { WduAcademicSession() }
    var showWduVerification by remember(schoolId) { mutableStateOf(false) }
    var wduRequestTimetable by remember(schoolId) { mutableStateOf(true) }
    var sessionGeneration by remember(schoolId) { mutableIntStateOf(0) }
    var sessionNotice by remember(schoolId) { mutableStateOf<String?>(null) }
    var bridgingAccount by remember(schoolId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val mobileUserAgent = remember(context) { WebSettings.getDefaultUserAgent(context) }
    val embedded = school != null && !school.externalOnly && school.onlineStatus != SchoolOnlineStatus.UNVERIFIED
    fun allowsNavigation(url: String?): Boolean = if (schoolId == "wdu") wduSession.allowsNavigation(url)
        else school?.allowsNavigation(url) == true
    fun allowsTimetableRead(url: String?): Boolean = if (schoolId == "wdu") wduSession.allowsTimetableRead(url)
        else school?.allowsTimetableRead(url) == true
    fun allowsTimetableNavigation(url: String?): Boolean = if (schoolId == "wdu") allowsTimetableRead(url)
        else school?.allowsTimetableNavigation(url) == true
    fun cancelAcademicSession() {
        academicSession.cancel()
        wduSession.cancel()
        sessionGeneration++
        sessionNotice = null
        bridgingAccount = false
    }
    fun navigate(url: String, resetLoginEntry: Boolean = false, continueSession: Boolean = false) {
        if (!allowsNavigation(url) || busy || findingLinks) return
        if (!continueSession) cancelAcademicSession()
        rendererExits = 0
        onNavigate()
        if (resetLoginEntry) {
            selectedEntryUrl = url
            if (schoolId == "wdu") {
                wduSession.clear()
                wduSession.start(null)
                showWduVerification = false
            }
        }
        resetEntryHistory = resetLoginEntry
        message = null
        pageFailed = false
        loading = true
        currentUrl = null
        browser?.apply {
            if (schoolId == "gmu") settings.userAgentString = com.example.npucourse.domain.school.ChaoxingGmuLogin.userAgentFor(url, mobileUserAgent)
            loadUrl(url)
        }
    }
    fun findTimetable() {
        val view = browser ?: return
        val pageUrl = view.url
        if (busy || findingLinks || loading || pageFailed) return
        findingLinks = true
        message = null
        linksJob = scope.launch {
            try {
                val result = SchoolTimetableNavigation.findLinks(view, schoolId)
                if (browser !== view || view.url != pageUrl) return@launch
                result.onSuccess { links ->
                    timetableLinks = links
                    if (links.isEmpty()) message = if (schoolId == "wdu") "当前页面没有提供直接课表链接。请点“打开课表”，或使用教务网页中的“个人课表查询”菜单。"
                        else "当前页面没有提供可直接打开的课表入口。请查看网页中的教务菜单；选课期间若学校暂未开放课表查询，可在学习通 App 的“上课啦”查看课表，或稍后重试。已有本地课表和课程提醒不受影响。"
                }.onFailure { message = it.message ?: "查找失败，请稍后重试。" }
            } finally { if (browser === view) findingLinks = false }
        }
    }
    fun applyAcademicAction(action: GmuAcademicSession.Action) {
        when (action) {
            is GmuAcademicSession.Action.Navigate -> {
                sessionNotice = "正在通过学习通进入学校教务…"
                navigate(action.url, continueSession = true)
            }
            GmuAcademicSession.Action.AwaitLogin -> {
                sessionNotice = "请用学习通手机号和密码登录，完成后会自动进入学校教务。"
            }
            GmuAcademicSession.Action.FollowAccountCard -> {
                val view = browser ?: return
                val generation = sessionGeneration
                bridgingAccount = true
                sessionNotice = "正在通过学习通的“教务系统”进入学校…"
                bridgeJob = scope.launch {
                    try {
                        val result = GmuAcademicBridge.followCard(view)
                        if (browser !== view || generation != sessionGeneration) return@launch
                        if (result != "clicked") {
                            cancelAcademicSession()
                            message = "未能自动进入学习通的“教务系统”。请在当前个人空间点击该卡片，再点“打开课表”；这里不需要学校教务账号密码。"
                        } else {
                            delay(20_000)
                            if (browser === view && generation == sessionGeneration && academicSession.active) {
                                cancelAcademicSession()
                                message = "学校教务暂未完成跳转，请稍后再点“打开课表”。无需在学校账号页尝试学习通密码。"
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (browser === view && generation == sessionGeneration) {
                            cancelAcademicSession()
                            message = "学习通页面未完成跳转，请稍后重试，或在个人空间手动点击“教务系统”。"
                        }
                    } finally {
                        if (generation == sessionGeneration) bridgingAccount = false
                    }
                }
            }
            GmuAcademicSession.Action.Complete -> {
                sessionNotice = null
                bridgingAccount = false
                CookieManager.getInstance().flush()
            }
            GmuAcademicSession.Action.Failed -> {
                cancelAcademicSession()
                message = "学习通未能建立学校教务会话。请重新登录学习通后重试，或从个人空间点击“教务系统”；不要在此尝试学习通密码。"
            }
            GmuAcademicSession.Action.Unavailable -> {
                cancelAcademicSession()
                message = "学校未打开个人课表，已停止自动跳转。请查看当前网页提示，或稍后重试。"
            }
            GmuAcademicSession.Action.None -> Unit
        }
    }
    fun openAcademic(target: GmuAcademicSession.Destination) {
        if (busy || findingLinks || loading || bridgingAccount) return
        cancelAcademicSession()
        onNavigate()
        message = null
        applyAcademicAction(academicSession.start(target, browser?.url))
    }
    fun applyWduAction(action: WduAcademicSession.Action) {
        when (action) {
            is WduAcademicSession.Action.Navigate -> {
                sessionNotice = "正在打开学校智慧校园…"
                navigate(action.url, continueSession = true)
            }
            WduAcademicSession.Action.AwaitLogin -> sessionNotice = "请完成学校统一身份登录，完成后会通过“教务系统”进入课表。"
            WduAcademicSession.Action.FollowPortalCard -> {
                val view = browser ?: return
                val generation = sessionGeneration
                bridgingAccount = true
                sessionNotice = "正在通过学校门户的“教务系统”进入教务…"
                scope.launch {
                    try {
                        var result = "missing"
                        // The authenticated portal renders its service cards after onPageFinished.
                        for (attempt in 0 until 20) {
                            if (browser !== view || generation != sessionGeneration || !wduSession.active) return@launch
                            result = WduAcademicBridge.followCard(view)
                            if (result != "missing") break
                            delay(400)
                        }
                        if (browser !== view || generation != sessionGeneration) return@launch
                        when (result) {
                            "clicked" -> {
                                delay(20_000)
                                if (browser === view && generation == sessionGeneration && wduSession.active) {
                                    cancelAcademicSession()
                                    message = "学校教务尚未完成跳转，请查看当前网页提示后重新进入教务。"
                                }
                            }
                            "login-clicked", "navigated" -> Unit
                            else -> {
                                cancelAcademicSession()
                                message = when (result) {
                                    "insecure-target", "untrusted" -> "学校教务入口未能通过安全地址核对，已停止自动跳转。请保留当前页面并反馈，或导出课表文件后导入。"
                                    "ambiguous" -> "学校门户提供了多个“教务系统”，请先在网页中选择正确入口，再重新读取。"
                                    else -> "未能自动打开学校的“教务系统”。请在当前门户点击该卡片，或重新进入教务。"
                                }
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (browser === view && generation == sessionGeneration) {
                            cancelAcademicSession()
                            message = "学校门户未完成跳转，请查看网页提示后重试。"
                        }
                    } finally { if (generation == sessionGeneration) bridgingAccount = false }
                }
            }
            WduAcademicSession.Action.Complete -> {
                bridgingAccount = false
                sessionNotice = null
                CookieManager.getInstance().flush()
                if (wduRequestTimetable) {
                    val view = browser ?: return
                    val generation = sessionGeneration
                    bridgingAccount = true
                    scope.launch {
                        try {
                            val result = WduAcademicBridge.openTimetable(view)
                            if (browser !== view || generation != sessionGeneration) return@launch
                            sessionNotice = if (result in setOf("clicked", "opened")) "请选择需要的学年学期，显示本人课表后点“读取课表”。"
                                else "请在教务网页中打开“个人课表查询”，选择学年学期后点“读取课表”。"
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            if (browser === view && generation == sessionGeneration)
                                message = "课表菜单尚未响应，请在教务网页中打开“个人课表查询”后读取。"
                        } finally { if (generation == sessionGeneration) bridgingAccount = false }
                    }
                }
            }
            WduAcademicSession.Action.Failed -> {
                cancelAcademicSession()
                message = "学校登录未能建立已核对的教务会话，请从智慧校园重新进入。"
            }
            WduAcademicSession.Action.None -> Unit
        }
    }
    fun openWduAcademic(timetable: Boolean) {
        if (busy || findingLinks || loading || bridgingAccount) return
        cancelAcademicSession()
        onNavigate()
        message = null
        wduRequestTimetable = timetable
        applyWduAction(wduSession.start(browser?.url))
    }
    fun openBrowser(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { message = "无法打开系统浏览器" }
    }
    DisposableEffect(schoolId) {
        onDispose {
            academicSession.cancel()
            linksJob?.cancel()
            bridgeJob?.cancel()
            wduSession.clear()
            val oldBrowser = browser
            browser = null
            oldBrowser?.let { WduAcademicBridge.detach(it); NwpuWebViewPool.discard(it) }
        }
    }
    BackHandler(enabled = embedded && canGoBack && !busy) { cancelAcademicSession(); browser?.goBack() }
    if (timetableLinks.isNotEmpty()) AlertDialog(
        onDismissRequest = { timetableLinks = emptyList() },
        title = { Text("页面提供的课表入口") },
        text = { Column { timetableLinks.forEach { link ->
            TextButton(onClick = { timetableLinks = emptyList(); navigate(link.url) }, modifier = Modifier.fillMaxWidth()) { Text(link.label) }
        } } },
        confirmButton = { TextButton(onClick = { timetableLinks = emptyList() }) { Text("取消") } }
    )
    Column(Modifier.fillMaxSize()) {
        if (!embedded) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("从文件导入", style = MaterialTheme.typography.titleMedium)
                Text(school?.guidance ?: "选择 Excel、CSV 或日历课表文件，预览后再保存。",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onFiles, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.medium) { Text("选择课表文件") }
                if (school != null) OutlinedButton(onClick = { openBrowser(school.loginUrl) }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) { Text("打开学校网站") }
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        } else {
            val selectedSchool = requireNotNull(school)
            val selectedMethod = selectedSchool.loginMethods.firstOrNull { it.url == selectedEntryUrl }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (schoolId == "gmu") {
                    TextButton(onClick = { openAcademic(GmuAcademicSession.Destination.HOME) }, enabled = !busy && !findingLinks && !loading && !bridgingAccount) {
                        Text(if (selectedSchool.allowsTimetableNavigation(currentUrl)) "教务首页" else "进入教务")
                    }
                    TextButton(onClick = { openAcademic(GmuAcademicSession.Destination.TIMETABLE) },
                        enabled = !busy && !findingLinks && !loading && !bridgingAccount) {
                        Text("打开课表")
                    }
                    Spacer(Modifier.weight(1f))
                } else if (schoolId == "wdu") {
                    TextButton(onClick = { openWduAcademic(false) }, enabled = !busy && !findingLinks && !loading && !bridgingAccount) { Text("进入教务") }
                    TextButton(onClick = { openWduAcademic(true) }, enabled = !busy && !findingLinks && !loading && !bridgingAccount) { Text("打开课表") }
                    Spacer(Modifier.weight(1f))
                } else {
                    Text(selectedMethod?.label ?: "学校教务", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                }
                TextButton(onClick = { showHelp = !showHelp }) { Text(if (showHelp) "收起说明" else "使用说明") }
            }
            if (showHelp) Text(
                (if (schoolId == "gmu") "请点“打开课表”，使用学习通手机号和密码登录；应用会通过个人空间的“教务系统”进入学校课表。教务网页使用电脑版以保留完整功能；可双指缩放。\n" else "") +
                    selectedSchool.guidance + "\n网页读取仅覆盖当前明细，完整性需要核对。系统浏览器的登录状态不会自动带回应用。",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (schoolId == "gmu" && com.example.npucourse.domain.school.ChaoxingGmuLogin.isSelectionPage(currentUrl)) {
                Text("当前是移动选课页，请点“打开课表”读取个人课表。", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
            sessionNotice?.let {
                Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
            }
            message?.let {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(it, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                        if (schoolId == "wdu") TextButton(
                            onClick = { navigate(selectedEntryUrl, resetLoginEntry = true) },
                            enabled = !busy && !findingLinks
                        ) { Text("重新打开登录页") }
                    }
                }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            Box(Modifier.weight(1f).fillMaxWidth()) {
                key(selectedSchool.id, rendererGeneration) {
                    AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
                        WebView(ctx).apply {
                            // WebView treats WRAP_CONTENT as content-sized even inside a measured
                            // Compose holder; the school's html/body height:100% then collapses.
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.setSupportMultipleWindows(false)
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, selectedSchool.authenticationHosts.isNotEmpty())
                            webChromeClient = WebChromeClient()
                            webViewClient = object : NwpuWebViewClient() {
                                override fun onRendererGone(view: WebView) {
                                    if (browser !== view) return
                                    linksJob?.cancel()
                                    bridgeJob?.cancel()
                                    cancelAcademicSession()
                                    wduSession.clear()
                                    WduAcademicBridge.detach(view)
                                    showWduVerification = false
                                    onNavigate()
                                    browser = null
                                    findingLinks = false
                                    timetableLinks = emptyList()
                                    canGoBack = false
                                    currentUrl = null
                                    resetEntryHistory = true
                                    pageFailed = true
                                    loading = false
                                    message = "学校网页已停止，请重新打开登录页。"
                                    rendererExits++
                                    rendererGeneration++
                                }

                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    if (!request.isForMainFrame) return false
                                    if (schoolId == "gmu") {
                                        val securePortal = com.example.npucourse.domain.school.ChaoxingAccountLogin.securePortalRedirect(request.url.toString())
                                        if (securePortal != null) {
                                            view.settings.userAgentString = mobileUserAgent
                                            view.loadUrl(securePortal)
                                            return true
                                        }
                                    }
                                    if (schoolId == "wdu") {
                                        val secureAcademic = WduLogin.secureAcademicRedirect(request.url.toString())
                                        if (secureAcademic != null) {
                                            view.loadUrl(secureAcademic)
                                            return true
                                        }
                                    }
                                    return if (allowsNavigation(request.url.toString())) {
                                        if (schoolId == "gmu") {
                                            val agent = com.example.npucourse.domain.school.ChaoxingGmuLogin.userAgentFor(request.url.toString(), mobileUserAgent)
                                            if (view.settings.userAgentString != agent) {
                                                view.settings.userAgentString = agent
                                                view.loadUrl(request.url.toString())
                                                return true
                                            }
                                        }
                                        false
                                    } else {
                                        cancelAcademicSession()
                                        message = "此链接不在学校登录范围内。请重新打开登录页，或在系统浏览器中继续。"
                                        true
                                    }
                                }
                                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                    if (browser !== view) return
                                    currentUrl = null; loading = true; pageFailed = false; message = null; timetableLinks = emptyList()
                                    if (!allowsNavigation(url)) {
                                        cancelAcademicSession()
                                        view.stopLoading(); pageFailed = true; loading = false
                                        message = "已停止打开未核对的登录地址，请重新打开登录页。"
                                    }
                                }
                                override fun onPageFinished(view: WebView, url: String) {
                                    if (browser !== view || view.url != url) return
                                    // Different account systems must not share a Back history that
                                    // silently returns to a form for the previously selected identity.
                                    if (resetEntryHistory) {
                                        view.clearHistory()
                                        resetEntryHistory = false
                                    }
                                    loading = false; canGoBack = view.canGoBack()
                                    currentUrl = if (!pageFailed && allowsNavigation(url)) url else null
                                    if (schoolId == "gmu" && !pageFailed) applyAcademicAction(academicSession.onPageFinished(url))
                                    if (schoolId == "wdu" && !pageFailed) {
                                        if (!WduLogin.isCasLogin(url)) showWduVerification = false
                                        applyWduAction(wduSession.onPageFinished(url))
                                    }
                                }
                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                    if (browser !== view || !request.isForMainFrame) return
                                    cancelAcademicSession()
                                    pageFailed = true; loading = false; currentUrl = null
                                    message = "网页加载失败，请检查网络后重新打开登录页。"
                                }
                                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                    if (browser !== view) return
                                    if (!request.isForMainFrame) {
                                        val path = request.url.path.orEmpty().trimStart('/')
                                        if (schoolId == "wdu" && !pageFailed && WduLogin.isPortal(view.url) &&
                                            request.url.host.equals("portal.wdu.edu.cn", true) &&
                                            path.startsWith("js/") && path.endsWith(".js", true) &&
                                            response.statusCode in setOf(403, 412)) {
                                            cancelAcademicSession()
                                            pageFailed = true; loading = false; currentUrl = null
                                            message = "学校门户暂时限制了必要页面的加载，请稍后重新打开登录页。已有本地课表不受影响，也可从文件导入。"
                                        }
                                        return
                                    }
                                    cancelAcademicSession()
                                    pageFailed = true; loading = false; currentUrl = null
                                    message = "学校页面暂不可用（${response.statusCode}），请稍后重试。"
                                }
                                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                                    handler.cancel()
                                    if (browser !== view) return
                                    cancelAcademicSession()
                                    pageFailed = true; loading = false; currentUrl = null
                                    message = "无法确认网页的安全连接，已停止加载。请稍后重试。"
                                }
                            }
                            setDownloadListener { _, _, _, _, _ ->
                                message = "请在系统浏览器中导出课表，再切换到文件导入选择下载的文件。"
                            }
                            browser = this
                            if (schoolId == "wdu") {
                                WduAcademicBridge.attach(this, wduSession)
                                wduSession.start(null)
                            }
                            if (rendererExits <= 1 && allowsNavigation(selectedEntryUrl)) {
                                loadUrl(selectedEntryUrl)
                            } else {
                                message = "学校网页连续停止，请重新打开登录页后再试。"
                            }
                        }
                    }, onRelease = { view ->
                        if (browser === view) browser = null
                        WduAcademicBridge.detach(view)
                        NwpuWebViewPool.discard(view)
                    })
                }
                if (schoolId == "wdu" && WduLogin.isCasLogin(currentUrl) && !showWduVerification && !pageFailed) {
                    WduNativeLoginPanel(browser, loading,
                        onSubmitted = {
                            if (!wduSession.active) applyWduAction(wduSession.start(browser?.url))
                            sessionNotice = "等待学校确认登录…"
                        },
                        onSchoolVerification = { showWduVerification = true },
                        onError = { message = it })
                }
                if (busy) Surface(onClick = {}, modifier = Modifier.matchParentSize(), color = MaterialTheme.colorScheme.surface.copy(alpha = .7f)) {
                    Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
            }
            ImportActionBar(label = if (busy) "正在读取" else "读取课表",
                onClick = { browser?.takeIf { !loading && !pageFailed && allowsTimetableRead(it.url) }?.let(onExtract) },
                enabled = !loading && !pageFailed && !findingLinks && allowsTimetableRead(currentUrl), busy = busy) {
                IconButton(onClick = { cancelAcademicSession(); browser?.goBack() }, enabled = canGoBack && !busy) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回上一网页")
                }
                Box {
                    TextButton(onClick = { menuExpanded = true }, enabled = !busy) { Text("登录选项") }
                    DropdownMenu(menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        selectedSchool.loginMethods.forEach { method ->
                            DropdownMenuItem(text = { Text(method.label) }, onClick = { menuExpanded = false; navigate(method.url, resetLoginEntry = true) })
                        }
                        DropdownMenuItem(text = { Text("重新打开登录页") }, onClick = { menuExpanded = false; navigate(selectedEntryUrl, resetLoginEntry = true) })
                        if (schoolId == "wdu" && WduLogin.isCasLogin(currentUrl)) DropdownMenuItem(
                            text = { Text(if (showWduVerification) "使用应用登录表单" else "打开学校验证页") },
                            onClick = { menuExpanded = false; showWduVerification = !showWduVerification })
                        DropdownMenuItem(text = { Text("查找页面课表入口") }, enabled = !loading && !pageFailed && allowsTimetableNavigation(currentUrl),
                            onClick = { menuExpanded = false; findTimetable() })
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text("在浏览器中打开") }, onClick = { menuExpanded = false; openBrowser(selectedEntryUrl) })
                        DropdownMenuItem(text = { Text("从文件导入") }, onClick = { menuExpanded = false; onFiles() })
                    }
                }
            }
        }
    }
}
