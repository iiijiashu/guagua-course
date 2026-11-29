package com.example.npucourse.ui.screens.campus

import android.content.Intent
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.data.repository.CampusSubSystemExtractor
import com.example.npucourse.data.repository.CampusSubSystemPage
import com.example.npucourse.domain.auth.CampusRoute
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.domain.campus.CampusServiceCatalog
import com.example.npucourse.domain.campus.CampusServiceEntry
import com.example.npucourse.domain.importer.NwpuLoginBrowser
import com.example.npucourse.ui.components.StatusBanner
import com.example.npucourse.ui.components.StatusLabel
import com.example.npucourse.ui.components.StatusTone
import com.example.npucourse.ui.components.UiAction
import com.example.npucourse.ui.screens.importer.NwpuNativeLoginPanel
import com.example.npucourse.ui.theme.Spacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun resolveSubSystemEntry(serviceIdOrUrl: String): CampusServiceEntry {
    CampusServiceCatalog.services.firstOrNull { it.subsystem == serviceIdOrUrl || it.name == serviceIdOrUrl }?.let { return it }
    return when (serviceIdOrUrl) {
        "lost" -> CampusServiceEntry("失物招领", url = "https://lost-found.nwpu.edu.cn/lost-found-pc/", subsystem = "lost")
        "leave" -> CampusServiceEntry("学生请销假", url = "https://xsgl.nwpu.edu.cn/sso/login.jsp", subsystem = "leave")
        "repair" -> CampusServiceEntry("统一报修", url = "https://baoxiu.nwpu.edu.cn/sso/login.jsp", subsystem = "repair")
        "market" -> CampusServiceEntry("二手市场", url = "https://secondhand-market.nwpu.edu.cn/ui/", subsystem = "market")
        "reservation" -> CampusServiceEntry("预约中心", url = "https://art-reservation.nwpu.edu.cn/reservation-back-stage", subsystem = "reservation")
        "mail" -> CampusServiceEntry("校园邮件", url = "https://mail.nwpu.edu.cn/cmcuapi/sso/oauth2", subsystem = "mail")
        else -> CampusServiceEntry(
            name = serviceIdOrUrl.takeIf(String::isNotBlank) ?: "校园服务",
            url = if (serviceIdOrUrl.startsWith("https://")) serviceIdOrUrl else "https://ecampus.nwpu.edu.cn/main.html#/ServiceCenter",
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CampusSubSystemScreen(
    serviceId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val entry = remember(serviceId) { resolveSubSystemEntry(serviceId) }
    val supportsFeed = remember(entry) { entry.subsystem in setOf("lost", "leave", "repair", "market", "reservation") }
    var cardMode by rememberSaveable(serviceId) { mutableStateOf(supportsFeed && entry.subsystem != "reservation") }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var pageUrl by remember { mutableStateOf(entry.url) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var blockedUrl by remember { mutableStateOf<String?>(null) }
    var history by remember { mutableStateOf(false to false) }
    var desktop by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var feedPage by remember { mutableStateOf<CampusSubSystemPage?>(null) }
    var extracting by remember { mutableStateOf(false) }
    var extractJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    val isCasLogin = NwpuAuthPolicy.isCasPasswordPage(pageUrl)

    fun extract(view: WebView, host: String) {
        if (!supportsFeed) return
        extractJob?.cancel()
        extracting = true
        extractJob = scope.launch {
            try {
                // 等待 SPA 列表异步渲染稳定，明确识别登录页时立即停止重试
                var page = CampusSubSystemExtractor.extractFeed(view, host)
                for (attempt in 0 until 2) {
                    if (page.isLoginPage) break
                    if (page.items.isNotEmpty() || page.actions.isNotEmpty()) break
                    delay(650)
                    page = CampusSubSystemExtractor.extractFeed(view, host)
                }
                if (browser === view) {
                    feedPage = page
                    if (page.isAuthenticated) {
                        view.reportCampusAuthentication()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep web view usable cleanly if DOM feed extraction isn't applicable on current subpage
            } finally {
                extracting = false
            }
        }
    }

    fun reportNonFeedAuthenticationIfReady(view: WebView, host: String) {
        if (!view.hasObservedInteractiveCampusLogin()) return
        extractJob?.cancel()
        extractJob = scope.launch {
            try {
                var ok = CampusSubSystemExtractor.isAuthenticatedDocument(view, host)
                if (!ok) {
                    delay(500)
                    ok = CampusSubSystemExtractor.isAuthenticatedDocument(view, host)
                }
                if (ok && browser === view) {
                    view.reportCampusAuthentication()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep web view interactive if auth probe fails.
            }
        }
    }

    BackHandler(enabled = !cardMode && history.first) { browser?.goBack() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = {
                        if (!cardMode && history.first) browser?.goBack() else onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (supportsFeed) {
                        TextButton(onClick = { cardMode = !cardMode }) {
                            Text(if (cardMode) "网页" else "卡片")
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "更多操作")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("刷新当前页") },
                                leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                                onClick = {
                                    menuOpen = false
                                    browser?.reload() ?: Unit
                                },
                            )
                            if (history.second) {
                                DropdownMenuItem(
                                    text = { Text("前进") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                                    onClick = { menuOpen = false; browser?.goForward() },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (desktop) "切回移动版" else "切为桌面版") },
                                leadingIcon = { Icon(Icons.Outlined.Devices, null) },
                                onClick = {
                                    menuOpen = false
                                    val view = browser ?: return@DropdownMenuItem
                                    desktop = !desktop
                                    val mobile = WebSettings.getDefaultUserAgent(context)
                                    view.settings.userAgentString = if (desktop) NwpuLoginBrowser.desktopUserAgent(mobile) else mobile
                                    view.loadUrl(CampusNetwork.routes.resolve(entry.url))
                                },
                            )
                            val currentUrl = CampusNetwork.routes.resolve(entry.url)
                            val wrapped = NwpuWebVpnRouter.isWrapped(currentUrl)
                            val alt = if (wrapped) NwpuWebVpnRouter.toDirect(entry.url) else NwpuWebVpnRouter.toWebVpn(entry.url)
                            if (alt != null) {
                                DropdownMenuItem(
                                    text = { Text(if (wrapped) "切回校园网直连" else "改走学校 WebVPN") },
                                    leadingIcon = { Icon(Icons.Outlined.VpnKey, null) },
                                    onClick = {
                                        menuOpen = false
                                        CampusNetwork.routes.prefer(entry.url, if (wrapped) CampusRoute.Direct else CampusRoute.WebVpn)
                                        browser?.loadUrl(alt)
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("在外部浏览器打开") },
                                leadingIcon = { Icon(Icons.Outlined.OpenInBrowser, null) },
                                onClick = {
                                    menuOpen = false
                                    val target = browser?.url?.takeIf(NwpuAuthPolicy::isOfficialPage) ?: currentUrl
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, target.toUri())) }
                                        .onFailure { error = "未找到可用的外部浏览器" }
                                },
                            )
                        }
                    }
                },
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (loading || extracting) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            error?.let { msg ->
                StatusBanner(
                    StatusTone.Error,
                    msg,
                    modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs),
                    action = blockedUrl?.let { blocked ->
                        UiAction("外部打开") {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, blocked.toUri())) }
                        }
                    },
                )
            }
            CampusConnectionActions(
                entry = entry.url,
                loading = loading,
                failed = error != null,
                onReload = { browser?.loadUrl(it) },
            )

            val showNativeLogin = isCasLogin && cardMode
            val showCardFeed = supportsFeed && cardMode && !showNativeLogin &&
                feedPage?.let { it.items.isNotEmpty() || it.actions.isNotEmpty() } == true

            if (showNativeLogin) {
                val scroll = rememberScrollState()
                Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = Spacing.lg).verticalScroll(scroll)) {
                    Text("登录校园账号以继续使用 ${entry.name}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.md))
                    NwpuNativeLoginPanel(
                        browser = browser,
                        loading = loading,
                        onSubmitted = { error = null },
                        onError = { error = it },
                        onVerificationRequested = { cardMode = false },
                        scrollState = scroll,
                    )
                }
            } else if (showCardFeed) {
                val page = feedPage!!
                fun runCardAction(clickIndex: Int) {
                    val view = browser ?: return
                    cardMode = false
                    if (clickIndex < 0) return
                    scope.launch {
                        try {
                            val ok = CampusSubSystemExtractor.triggerAction(view, clickIndex)
                            if (!ok && browser === view) {
                                error = "页面内容已更新，请在下方网页中继续操作"
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            if (browser === view) {
                                error = "网页响应超时，请直接在下方网页中核对并操作"
                            }
                        }
                    }
                }
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    if (page.actions.isNotEmpty()) {
                        item("actions") {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                            ) {
                                page.actions.forEach { act ->
                                    FilledTonalButton(onClick = { runCardAction(act.clickIndex) }) { Text(act.label) }
                                }
                            }
                        }
                    }
                    items(page.items) { item ->
                        Surface(
                            onClick = { runCardAction(item.clickIndex) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                        ) {
                            Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                    Text(item.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (item.statusTag.isNotBlank()) {
                                        StatusLabel(item.statusTag, tone = StatusTone.Info)
                                    }
                                }
                                if (item.subtitle.isNotBlank()) {
                                    Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                val meta = listOfNotNull(
                                    item.locationText.takeIf(String::isNotBlank),
                                    item.timeText.takeIf(String::isNotBlank),
                                ).joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            NwpuCampusServiceBrowser(
                serviceKey = "subsystem-${entry.subsystem ?: entry.name.hashCode()}",
                entryUrl = entry.url,
                modifier = Modifier.fillMaxWidth().let {
                    if (showNativeLogin || showCardFeed) it.height(1.dp) else it.weight(1f)
                },
                isServicePage = { url -> NwpuWebVpnRouter.host(url) == NwpuWebVpnRouter.host(entry.url) },
                allowPaymentNavigation = { entry.subsystem == "reservation" },
                allowSessionRefresh = true,
                injectMobileAdaptation = true,
                onBrowser = { view ->
                    history = false to false
                    browser = view
                    desktop = view.settings.userAgentString == NwpuLoginBrowser.desktopUserAgent(WebSettings.getDefaultUserAgent(context))
                },
                onBlockedExternalUrl = { blockedUrl = it },
                onPageStarted = { url ->
                    extractJob?.cancel()
                    extracting = false
                    feedPage = null
                    pageUrl = url
                    loading = true
                    error = null
                    blockedUrl = null
                },
                onPageLoaded = { view, url ->
                    pageUrl = url
                    loading = false
                    history = view.canGoBack() to view.canGoForward()
                    val expectedHost = NwpuWebVpnRouter.host(entry.url)
                    val actualHost = NwpuWebVpnRouter.host(url)
                    if (NwpuAuthPolicy.isSchoolVerificationPage(url) && !NwpuAuthPolicy.isCasPasswordPage(url)) {
                        cardMode = false
                        error = campusVerificationHint(url)
                    } else if (expectedHost != null && actualHost == expectedHost && !NwpuAuthPolicy.isCasPasswordPage(url)) {
                        if (supportsFeed) extract(view, expectedHost)
                        else reportNonFeedAuthenticationIfReady(view, actualHost)
                    }
                },
                onPageFailure = {
                    loading = false
                    error = it
                },
            )
        }
    }
}
