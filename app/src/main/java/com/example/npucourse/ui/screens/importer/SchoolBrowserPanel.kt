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
import android.webkit.WebViewClient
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
import com.example.npucourse.domain.school.SchoolCatalog
import com.example.npucourse.domain.school.SchoolOnlineStatus
import com.example.npucourse.ui.components.ImportActionBar
import com.example.npucourse.domain.importer.SchoolTimetableNavigation
import com.example.npucourse.domain.importer.SchoolTimetableLink
import com.example.npucourse.domain.importer.GmuAcademicBridge
import com.example.npucourse.domain.school.GmuAcademicSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SchoolBrowserPanel(schoolId: String, busy: Boolean, onExtract: (WebView) -> Unit, onFiles: () -> Unit,
                       onNavigate: () -> Unit = {}) {
    val context = LocalContext.current
    val school = SchoolCatalog.find(schoolId)
    var browser by remember(schoolId) { mutableStateOf<WebView?>(null) }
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
    var sessionGeneration by remember(schoolId) { mutableIntStateOf(0) }
    var sessionNotice by remember(schoolId) { mutableStateOf<String?>(null) }
    var bridgingAccount by remember(schoolId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val mobileUserAgent = remember(context) { WebSettings.getDefaultUserAgent(context) }
    val embedded = school != null && !school.externalOnly && school.onlineStatus != SchoolOnlineStatus.UNVERIFIED
    fun cancelAcademicSession() {
        academicSession.cancel()
        sessionGeneration++
        sessionNotice = null
        bridgingAccount = false
    }
    fun navigate(url: String, resetLoginEntry: Boolean = false, continueSession: Boolean = false) {
        if (school?.allowsNavigation(url) != true || busy || findingLinks) return
        if (!continueSession) cancelAcademicSession()
        onNavigate()
        if (resetLoginEntry) selectedEntryUrl = url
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
        scope.launch {
            try {
                val result = SchoolTimetableNavigation.findLinks(view, schoolId)
                if (browser !== view || view.url != pageUrl) return@launch
                result.onSuccess { links ->
                    timetableLinks = links
                    if (links.isEmpty()) message = "当前页面没有提供可直接打开的课表入口。请查看网页中的教务菜单；选课期间若学校暂未开放课表查询，可在学习通 App 的“上课啦”查看课表，或稍后重试。已有本地课表和课程提醒不受影响。"
                }.onFailure { message = it.message ?: "查找失败，请稍后重试。" }
            } finally { findingLinks = false }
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
                scope.launch {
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
    fun openBrowser(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { message = "无法打开系统浏览器" }
    }
    DisposableEffect(schoolId) {
        onDispose {
            academicSession.cancel()
            val oldBrowser = browser
            browser = null
            oldBrowser?.apply {
                stopLoading(); webViewClient = WebViewClient(); webChromeClient = null
                clearFormData(); removeAllViews(); destroy()
            }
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
                    Text(it, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            Box(Modifier.weight(1f).fillMaxWidth()) {
                key(selectedSchool.id) {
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
                            webViewClient = object : WebViewClient() {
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
                                    return if (selectedSchool.allowsNavigation(request.url.toString())) {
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
                                    if (!selectedSchool.allowsNavigation(url)) {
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
                                    currentUrl = if (!pageFailed && selectedSchool.allowsNavigation(url)) url else null
                                    if (schoolId == "gmu" && !pageFailed) applyAcademicAction(academicSession.onPageFinished(url))
                                }
                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                    if (browser !== view || !request.isForMainFrame) return
                                    cancelAcademicSession()
                                    pageFailed = true; loading = false; currentUrl = null
                                    message = "网页加载失败，请检查网络后重新打开登录页。"
                                }
                                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                    if (browser !== view || !request.isForMainFrame) return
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
                            if (selectedSchool.allowsNavigation(selectedSchool.loginUrl)) loadUrl(selectedSchool.loginUrl)
                        }
                    })
                }
                if (busy) Surface(onClick = {}, modifier = Modifier.matchParentSize(), color = MaterialTheme.colorScheme.surface.copy(alpha = .7f)) {
                    Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
            }
            ImportActionBar(label = if (busy) "正在读取" else "读取课表",
                onClick = { browser?.takeIf { !loading && !pageFailed && selectedSchool.allowsTimetableRead(it.url) }?.let(onExtract) },
                enabled = !loading && !pageFailed && !findingLinks && selectedSchool.allowsTimetableRead(currentUrl), busy = busy) {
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
                        DropdownMenuItem(text = { Text("查找页面课表入口") }, enabled = !loading && !pageFailed && selectedSchool.allowsTimetableNavigation(currentUrl),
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
