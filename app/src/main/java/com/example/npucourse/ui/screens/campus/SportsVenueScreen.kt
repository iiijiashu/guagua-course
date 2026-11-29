package com.example.npucourse.ui.screens.campus

import android.content.Intent
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.data.repository.OfficialCardAccountRepository
import com.example.npucourse.data.repository.OfficialPortalRepository
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.domain.campus.CampusServiceEntry
import com.example.npucourse.domain.campus.NwpuServiceDirectory
import com.example.npucourse.domain.campus.filterSportsVenueServices
import com.example.npucourse.domain.campus.isPortalDirectoryLanding
import com.example.npucourse.ui.screens.importer.NwpuNativeLoginPanel
import com.example.npucourse.ui.theme.Spacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

private const val SERVICE_CENTER = NwpuServiceDirectory.SERVICE_CENTER_URL
private const val NO_BOOKING_ENTRY = "未在 PC 门户目录中发现独立网址：学校「体育场馆个人预约平台」目前主要在翱翔门户 App 移动端开放，暂未获得直接下单 API。可通过下方官方门户服务大厅搜索“体育场馆”或前往体育部页面确认。"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SportsVenueScreen(onBack: () -> Unit, onOpenSubSystem: (String) -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val repository = remember { OfficialPortalRepository() }
    val accountRevision by NwpuSession.accountChanges.collectAsState()
    var changAn by rememberSaveable { mutableStateOf(true) }
    var showBrowser by remember { mutableStateOf(false) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var pageUrl by remember { mutableStateOf("") }
    var pageLoading by remember { mutableStateOf(true) }
    var pageError by remember { mutableStateOf<String?>(null) }
    var queryError by remember(accountRevision) { mutableStateOf<String?>(null) }
    var sessionExpired by remember(accountRevision) { mutableStateOf(false) }
    var discovered by remember(accountRevision) { mutableStateOf<List<CampusServiceEntry>?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var browserAttempt by remember { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    val isCasLogin = NwpuAuthPolicy.isCasPasswordPage(pageUrl)

    LaunchedEffect(browser, pageUrl, pageLoading, pageError, retry, accountRevision) {
        val view = browser ?: return@LaunchedEffect
        if (pageLoading || pageError != null || NwpuWebVpnRouter.host(view.url) != "ecampus.nwpu.edu.cn") return@LaunchedEffect
        searching = true
        queryError = null
        sessionExpired = false
        discovered = null
        try {
            val entries = repository.discoverSportsVenues(view)
            if (view === browser && NwpuWebVpnRouter.host(view.url) == "ecampus.nwpu.edu.cn") {
                view.reportCampusAuthentication()
                discovered = entries
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OfficialCardAccountRepository.SessionRequiredException) {
            sessionExpired = true
            queryError = "门户会话需要重新登录，请重试探测或打开门户服务大厅。"
        } catch (_: Exception) {
            queryError = "暂时无法读取门户服务目录，请重试探测或打开门户服务大厅。"
        } finally {
            searching = false
        }
    }

    fun retryDiscovery() {
        val view = browser ?: return
        queryError = null
        discovered = null
        if (NwpuWebViewPool.isDiscarded(view)) {
            browserAttempt++
        } else if (pageError != null || sessionExpired || NwpuWebVpnRouter.host(view.url) != "ecampus.nwpu.edu.cn") {
            view.loadUrl(CampusNetwork.routes.resolve(SERVICE_CENTER))
        } else {
            retry++
        }
    }

    val back = { if (showBrowser) showBrowser = false else onBack() }
    BackHandler(enabled = showBrowser, onBack = back)
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("体育场馆预约") },
            navigationIcon = {
                IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            },
            actions = {
                TextButton(onClick = { showBrowser = !showBrowser }) {
                    Text(if (showBrowser) "场馆信息" else "门户网页")
                }
            },
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            if (pageLoading || searching) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!showBrowser) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(Spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    VenueOverview(changAn, onCampusSelected = { changAn = it })
                    VenueBookingRules()
                    if (isCasLogin) {
                        NwpuNativeLoginPanel(
                            browser = browser,
                            loading = pageLoading,
                            onSubmitted = { queryError = null },
                            onError = { queryError = it },
                            onLoginStarted = { queryError = null },
                            onVerificationRequested = { showBrowser = true },
                        )
                    }
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            val entries = discovered
                            Text(
                                if (entries.isNullOrEmpty()) "学校官方场馆入口" else "已发现学校官方场馆入口",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            val status = when {
                                pageError != null -> pageError
                                queryError != null -> queryError
                                pageLoading -> "正在打开翱翔门户…"
                                isCasLogin -> "请登录学校账号以查询场馆入口。"
                                NwpuAuthPolicy.isSchoolVerificationPage(pageUrl) -> campusVerificationHint(pageUrl)
                                searching -> "正在查询翱翔门户服务目录…"
                                entries?.isEmpty() == true -> NO_BOOKING_ENTRY
                                else -> null
                            }
                            status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            entries.orEmpty().forEach { entry ->
                                Text(entry.name, style = MaterialTheme.typography.titleSmall)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                    Button(onClick = { onOpenSubSystem(entry.url) }) { Text("打开官方入口") }
                                    TextButton(onClick = { clipboard.setText(AnnotatedString(entry.url)) }) { Text("复制网址") }
                                    TextButton(onClick = {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, entry.url.toUri()))
                                        }.onFailure { queryError = "无法打开浏览器，请复制网址后打开。" }
                                    }) { Text("外部打开") }
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                FilledTonalButton(onClick = { onOpenSubSystem(SERVICE_CENTER) }) { Text("打开门户服务大厅") }
                                TextButton(onClick = { onOpenSubSystem("reservation") }) { Text("艺术/活动预约中心") }
                                TextButton(onClick = ::retryDiscovery, enabled = !pageLoading && !searching) { Text("重试探测") }
                            }
                        }
                    }
                    CampusConnectionActions(
                        SERVICE_CENTER, pageLoading || searching, pageError != null || queryError != null,
                        onReload = { browser?.takeUnless(NwpuWebViewPool::isDiscarded)?.loadUrl(it) },
                    )
                }
            } else {
                pageError?.let { Text(it, modifier = Modifier.padding(Spacing.md), color = MaterialTheme.colorScheme.error) }
            }
            key(browserAttempt) {
                NwpuCampusServiceBrowser(
                    serviceKey = "portal",
                    entryUrl = SERVICE_CENTER,
                    modifier = Modifier.fillMaxWidth().then(if (showBrowser) Modifier.weight(1f) else Modifier.height(1.dp)),
                    isServicePage = { url ->
                        NwpuWebVpnRouter.host(url) == "ecampus.nwpu.edu.cn" &&
                            NwpuWebVpnRouter.httpsUri(url)?.rawFragment?.substringBefore('?') == "/ServiceCenter"
                    },
                    allowPaymentNavigation = { false },
                    strictNavigation = true,
                    injectMobileAdaptation = true,
                    onBrowser = { browser = it },
                    onPageStarted = { url ->
                        pageUrl = url
                        pageLoading = true
                        pageError = null
                        queryError = null
                        discovered = null
                    },
                    onPageLoaded = { _, url ->
                        pageUrl = url
                        pageLoading = false
                        if (NwpuAuthPolicy.isSchoolVerificationPage(url) && !NwpuAuthPolicy.isCasPasswordPage(url)) {
                            showBrowser = true
                        }
                    },
                    onPageFailure = {
                        pageError = it
                        pageLoading = false
                    },
                )
            }
        }
    }
}

@Composable
private fun VenueOverview(changAn: Boolean, onCampusSelected: (Boolean) -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                FilterChip(selected = changAn, onClick = { onCampusSelected(true) }, label = { Text("长安校区") })
                FilterChip(selected = !changAn, onClick = { onCampusSelected(false) }, label = { Text("友谊校区") })
            }
            if (changAn) {
                Text("翱翔体育馆 · 羽毛球", style = MaterialTheme.typography.titleLarge)
                Text("综合训练馆 · 乒乓球", style = MaterialTheme.typography.bodyMedium)
            } else {
                Text("翱翔训练馆 · 乒乓球 / 羽毛球", style = MaterialTheme.typography.titleMedium)
                Text("综合训练馆 · 网球 / 羽毛球", style = MaterialTheme.typography.bodyMedium)
                Text("西苑体育馆 · 乒乓球 / 羽毛球", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun VenueBookingRules() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text("学校预约规则", style = MaterialTheme.typography.titleMedium)
            Text("提前 3 天可约。羽毛球、乒乓球每次不少于 2 人。")
            Text("迟到超过 15 分钟自动取消，记爽约 1 次。")
            Text("30 天内累计 3 次爽约，封禁预约 30 天。")
            Text("官方反馈 QQ 群 729051109", style = MaterialTheme.typography.labelLarge)
        }
    }
}

private fun bookingEntries(services: List<CampusServiceEntry>): List<CampusServiceEntry> =
    filterSportsVenueServices(services)
        .filterNot { isPortalDirectoryLanding(it.url) || NwpuAuthPolicy.isSchoolVerificationPage(it.url) }
        .distinctBy { NwpuWebVpnRouter.toDirect(it.url) }

private suspend fun OfficialPortalRepository.discoverSportsVenues(view: WebView): List<CampusServiceEntry> = coroutineScope {
    suspend fun search(keyword: String): List<CampusServiceEntry> = try {
        searchServices(view, keyword)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptyList()
    }

    val sports = async { search("体育") }
    val venues = async { search("场馆") }
    bookingEntries(sports.await() + venues.await()).ifEmpty { bookingEntries(fetchAllServices(view)) }
}
