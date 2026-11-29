package com.example.npucourse.ui.screens.campuslife

import android.content.Intent
import android.webkit.WebView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.data.preferences.CampusLifeStore
import com.example.npucourse.data.repository.OfficialCampusLifeRepository
import com.example.npucourse.data.repository.OfficialCardAccountRepository
import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.domain.campuslife.CampusBalanceParser
import com.example.npucourse.domain.campuslife.NetworkCenterSummary
import com.example.npucourse.domain.campuslife.NetworkPackageOption
import com.example.npucourse.ui.components.NoticeKind
import com.example.npucourse.ui.components.StatusBanner
import com.example.npucourse.ui.components.StatusLabel
import com.example.npucourse.ui.components.StatusTone
import com.example.npucourse.ui.screens.campus.CampusConnectionActions
import com.example.npucourse.ui.screens.campus.NwpuCampusServiceBrowser
import com.example.npucourse.ui.screens.campus.campusVerificationHint
import com.example.npucourse.ui.screens.campus.claimCampusSessionRefresh
import com.example.npucourse.ui.screens.campus.hasObservedInteractiveCampusLogin
import com.example.npucourse.ui.screens.campus.reportCampusAuthentication
import com.example.npucourse.ui.screens.importer.NwpuNativeLoginPanel
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class NetMode(val label: String, val url: String, val key: String) {
    PORTAL("翱翔门户", OfficialCardAccountRepository.PORTAL_URL, "portal-netfee"),
    SELF("深澜自助", OfficialCampusLifeRepository.NETWORK_SSO_PAGE, "network-account"),
    CHANGE_PACKAGE("次月改套餐", "https://zizhu.nwpu.edu.cn:8900/?redirectUrl=/user/change-product", "network-account"),
    PAY("在线缴费", "https://wszf.nwpu.edu.cn/caslogin_zf.aspx", "network-pay"),
}

private val TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NetworkCenterScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifeRepo = remember(context) { OfficialCampusLifeRepository(context) }
    val cardRepo = remember { OfficialCardAccountRepository() }
    val store = remember(context) { lifeRepo.store }
    val accountRevision by NwpuSession.accountChanges.collectAsState()
    val sessionGeneration by NwpuSession.events.collectAsState()
    val lifeUpdates by CampusLifeStore.updates.collectAsState()

    var cachedSummary by remember(accountRevision, lifeUpdates) { mutableStateOf(store.networkCenter) }
    var cachedBalance by remember(accountRevision, lifeUpdates) { mutableStateOf(store.network) }
    var mode by remember { mutableStateOf(NetMode.PORTAL) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var pageUrl by remember { mutableStateOf(mode.url) }
    var loading by remember { mutableStateOf(true) }
    var queryBusy by remember { mutableStateOf(false) }
    var showBrowser by remember { mutableStateOf(false) }
    var pageError by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageKind by remember { mutableStateOf(NoticeKind.SUCCESS) }
    var blockedUrl by remember { mutableStateOf<String?>(null) }
    var readJob by remember { mutableStateOf<Job?>(null) }
    var sawSrunLogin by remember { mutableStateOf(false) }
    var packageOptions by remember(accountRevision, lifeUpdates) {
        mutableStateOf(store.networkCenter?.availablePackages.orEmpty())
    }
    var selectedPkgId by remember(packageOptions) {
        mutableStateOf(packageOptions.firstOrNull { it.selected }?.id ?: packageOptions.firstOrNull()?.id.orEmpty())
    }
    var submittingPkg by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val isCasLogin = NwpuAuthPolicy.isCasPasswordPage(pageUrl)
    val isSrunLogin = NwpuAuthPolicy.isNetworkLoginPage(pageUrl) || NwpuAuthPolicy.isNetworkPasswordPage(pageUrl)
    val isVerification = NwpuAuthPolicy.isSchoolVerificationPage(pageUrl)

    fun invalidateNetwork() {
        readJob?.cancel()
        queryBusy = false
        store.invalidateNetworkAccount()
        NwpuSession.networkAccountChanged()
        cachedSummary = null
        cachedBalance = null
        packageOptions = emptyList()
        selectedPkgId = ""
        message = null
    }

    fun switchMode(next: NetMode, revealWeb: Boolean = false) {
        val prevKey = mode.key
        readJob?.cancel()
        queryBusy = false
        loading = true
        pageError = null
        blockedUrl = null
        mode = next
        pageUrl = next.url
        showBrowser = revealWeb || next == NetMode.PAY
        if (prevKey == next.key) {
            browser?.loadUrl(CampusNetwork.routes.resolve(next.url))
        }
    }

    fun readCurrentMode(view: WebView) {
        readJob?.cancel()
        val requestMode = mode
        val startAcctRev = NwpuSession.accountChanges.value
        val startNetRev = store.networkAccountRevision
        val switchedAccount = view.hasObservedInteractiveCampusLogin()
        queryBusy = true
        pageError = null
        readJob = scope.launch {
            try {
                when (requestMode) {
                    NetMode.PORTAL -> {
                        val fee = cardRepo.networkFee(view)
                        if (browser !== view || mode != requestMode || NwpuSession.accountChanges.value != startAcctRev ||
                            store.networkAccountRevision != startNetRev
                        ) return@launch
                        val balance = CampusBalanceParser.networkFromPortal(fee, System.currentTimeMillis())
                        view.reportCampusAuthentication()
                        val writeRev = store.networkAccountRevision
                        store.saveNetworkIfCurrent(writeRev, balance)
                        val existing = if (switchedAccount) null else store.networkCenter
                        val merged = (existing ?: NetworkCenterSummary()).copy(
                            balance = balance.amount,
                            packageName = fee.packageName.ifBlank { existing?.packageName.orEmpty() },
                            source = "翱翔门户",
                            updatedAt = System.currentTimeMillis(),
                        )
                        store.saveNetworkCenterIfCurrent(writeRev, merged)
                        cachedSummary = merged
                        cachedBalance = balance
                        showBrowser = false
                        messageKind = NoticeKind.SUCCESS
                        message = "门户已同步：余额 ${balance.amount} 元" +
                            (if (fee.packageName.isNotBlank()) " · ${fee.packageName}" else "")
                    }
                    NetMode.SELF -> {
                        val details = lifeRepo.readNetworkCenterDetails(view)
                        val bal = lifeRepo.readNetworkBalanceWithWait(view, 2_500L)
                        if (browser !== view || mode != requestMode || NwpuSession.accountChanges.value != startAcctRev ||
                            store.networkAccountRevision != startNetRev
                        ) return@launch
                        if (details != null || bal != null) {
                            view.reportCampusAuthentication()
                            val writeRev = store.networkAccountRevision
                            bal?.let {
                                store.saveNetworkIfCurrent(writeRev, it)
                                cachedBalance = it
                            }
                            details?.let {
                                store.saveNetworkCenterIfCurrent(writeRev, it)
                                cachedSummary = it
                                if (it.availablePackages.isNotEmpty()) packageOptions = it.availablePackages
                            }
                            showBrowser = false
                            messageKind = NoticeKind.SUCCESS
                            message = if (details != null) "已从深澜自助更新详情" else "已读取网费余额：${bal!!.amount} 元"
                        }
                    }
                    NetMode.CHANGE_PACKAGE -> {
                        val opts = lifeRepo.readPackageChangeOptions(view)
                        if (browser !== view || mode != requestMode || NwpuSession.accountChanges.value != startAcctRev ||
                            store.networkAccountRevision != startNetRev
                        ) return@launch
                        if (opts.isNotEmpty()) {
                            view.reportCampusAuthentication()
                            val writeRev = store.networkAccountRevision
                            val base = if (switchedAccount) NetworkCenterSummary() else (store.networkCenter ?: NetworkCenterSummary())
                            val updated = base.copy(availablePackages = opts)
                            store.saveNetworkCenterIfCurrent(writeRev, updated)
                            cachedSummary = updated
                            packageOptions = opts
                            selectedPkgId = opts.firstOrNull { it.selected }?.id ?: opts.first().id
                            messageKind = NoticeKind.SUCCESS
                            message = "已加载 ${opts.size} 个可选次月套餐"
                        } else {
                            showBrowser = true
                        }
                    }
                    NetMode.PAY -> {
                        showBrowser = true
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: OfficialCardAccountRepository.SessionRequiredException) {
                pageError = e.message
                showBrowser = true
            } catch (e: Exception) {
                pageError = e.message ?: "读取校园网数据失败"
            } finally {
                queryBusy = false
            }
        }
    }

    LaunchedEffect(sessionGeneration, browser, mode) {
        val view = browser ?: return@LaunchedEffect
        if (!loading && !showBrowser && view.claimCampusSessionRefresh(sessionGeneration)) {
            view.loadUrl(CampusNetwork.routes.resolve(mode.url))
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("校园网中心") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                },
                actions = {
                    TextButton(
                        onClick = { browser?.let { it.loadUrl(CampusNetwork.routes.resolve(mode.url)) } },
                        enabled = !loading && !queryBusy,
                    ) { Text("刷新") }
                },
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            item("hero") {
                val balanceText = cachedSummary?.balance?.takeIf(String::isNotBlank)
                    ?: cachedBalance?.amount
                    ?: "--"
                val pkgText = cachedSummary?.packageName?.takeIf(String::isNotBlank)
                    ?: cachedBalance?.detail?.takeIf(String::isNotBlank)
                    ?: "未查询"
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("当前网费余额", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                            StatusLabel("月末统一结算")
                        }
                        Text(
                            if (balanceText == "--") "未查询" else "$balanceText 元",
                            style = MaterialTheme.typography.headlineLarge.tabularNumbers,
                            fontWeight = FontWeight.Bold,
                        )
                        Text("当前套餐：$pkgText", style = MaterialTheme.typography.bodyMedium)
                        cachedSummary?.let { summary ->
                            if (summary.nextPackageName.isNotBlank()) {
                                Text("次月预约套餐：${summary.nextPackageName}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (summary.lockedAmountText.isNotBlank() || summary.accountStatus.isNotBlank()) {
                                Text(
                                    listOfNotNull(
                                        summary.accountStatus.takeIf(String::isNotBlank)?.let { "状态：$it" },
                                        summary.lockedAmountText.takeIf(String::isNotBlank)?.let { "本月锁定：$it" },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (summary.usedFluxText.isNotBlank() || summary.remainFluxText.isNotBlank()) {
                                Text(
                                    listOfNotNull(
                                        summary.usedFluxText.takeIf(String::isNotBlank)?.let { "已用流量：$it" },
                                        summary.remainFluxText.takeIf(String::isNotBlank)?.let { "剩余流量：$it" },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers,
                                )
                            }
                            if (summary.updatedAt > 0L) {
                                Text(
                                    "上次同步：${TIME_FMT.format(Instant.ofEpochMilli(summary.updatedAt).atZone(ZoneId.systemDefault()))}",
                                    style = MaterialTheme.typography.labelSmall.tabularNumbers,
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.14f))
                        Text(
                            "计费说明：校园网按自然月（每月1日 0:00 至月末 24:00）结算，当月产生收费流量将锁定套餐费并在月底统一扣除；教学办公区免费。变更套餐后次月 1 日生效。",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }

            item("mode-actions") {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    NetMode.entries.forEach { entry ->
                        FilterChip(
                            selected = mode == entry,
                            onClick = { switchMode(entry, revealWeb = entry == NetMode.PAY) },
                            label = { Text(entry.label) },
                        )
                    }
                    FilterChip(
                        selected = showBrowser,
                        onClick = { showBrowser = !showBrowser },
                        label = { Text(if (showBrowser) "收起网页" else "展开原页") },
                    )
                }
            }

            if (loading || queryBusy || submittingPkg) {
                item("progress") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }

            message?.let { msg ->
                item("notice") { StatusBanner(messageKind.tone, msg) }
            }

            pageError?.let { err ->
                item("error") {
                    StatusBanner(
                        StatusTone.Error,
                        err,
                        action = blockedUrl?.let { blocked ->
                            com.example.npucourse.ui.components.UiAction("外部打开") {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, blocked.toUri())) }
                            }
                        },
                    )
                }
            }

            item("connection") {
                CampusConnectionActions(
                    entry = mode.url,
                    loading = loading || queryBusy,
                    failed = pageError != null,
                    onReload = { url -> browser?.loadUrl(url) },
                )
            }

            if ((isCasLogin || isSrunLogin) && !showBrowser) {
                item("native-login") {
                    val scroll = rememberScrollState()
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    ) {
                        Column(Modifier.padding(Spacing.md)) {
                            Text("需要认证登录后继续", style = MaterialTheme.typography.titleSmall)
                            NwpuNativeLoginPanel(
                                browser = browser,
                                loading = loading,
                                network = isSrunLogin,
                                onLoginStarted = ::invalidateNetwork,
                                onSubmitted = { pageError = null },
                                onError = { pageError = it },
                                onVerificationRequested = { showBrowser = true },
                                scrollState = scroll,
                            )
                        }
                    }
                }
            }

            item("package-change") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                ) {
                    Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.SwapHoriz, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(Spacing.sm))
                            Text("次月套餐变更预约", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = { switchMode(NetMode.CHANGE_PACKAGE, revealWeb = false) }) {
                                Text("读取套餐")
                            }
                        }
                        if (packageOptions.isEmpty()) {
                            Text(
                                "官方可选：10元/30GB · 20元/80GB · 30元/130GB · 50元包月不限量（超流按 1元/GB 封顶 50元）。点「读取套餐」即可在应用内提交次月预约。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                            ) {
                                for (opt in packageOptions) {
                                    FilterChip(
                                        selected = selectedPkgId == opt.id,
                                        onClick = { selectedPkgId = opt.id },
                                        label = { Text(opt.name) },
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    val view = browser ?: return@Button
                                    if (submittingPkg || selectedPkgId.isBlank()) return@Button
                                    submittingPkg = true
                                    pageError = null
                                     scope.launch {
                                        try {
                                            val res = lifeRepo.submitPackageChange(view, selectedPkgId)
                                            res.onSuccess {
                                                switchMode(NetMode.SELF, revealWeb = false)
                                                messageKind = NoticeKind.SUCCESS
                                                message = it
                                            }.onFailure {
                                                pageError = it.message ?: "提交套餐变更失败，请在原页确认"
                                                showBrowser = true
                                            }
                                        } catch (cancelled: CancellationException) {
                                            pageError = "页面连接中断，如已提交请刷新核对次月预约记录"
                                            throw cancelled
                                        } finally {
                                            submittingPkg = false
                                        }
                                    }
                                },
                                enabled = mode == NetMode.CHANGE_PACKAGE && selectedPkgId.isNotBlank() && !submittingPkg && !loading,
                            ) { Text(if (submittingPkg) "提交中…" else "确认预约次月套餐") }
                        }
                    }
                }
            }

            val devices = cachedSummary?.onlineDevices.orEmpty()
            if (devices.isNotEmpty()) {
                item("devices") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    ) {
                        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            Text("当前在线设备（${devices.size}）", style = MaterialTheme.typography.titleMedium)
                            for (dev in devices) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(dev.ip.ifBlank { dev.mac }, style = MaterialTheme.typography.bodyMedium.tabularNumbers)
                                        Text(
                                            listOfNotNull(
                                                dev.mac.takeIf(String::isNotBlank),
                                                dev.loginTime.takeIf(String::isNotBlank),
                                            ).joinToString(" · "),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (dev.trafficText.isNotBlank()) {
                                        Text(dev.trafficText, style = MaterialTheme.typography.labelMedium.tabularNumbers, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

            val webHeight = if (showBrowser || isVerification) 400.dp else 1.dp
            NwpuCampusServiceBrowser(
                serviceKey = mode.key,
                entryUrl = mode.url,
                modifier = Modifier.fillMaxWidth().height(webHeight),
                isServicePage = { url ->
                    when (mode) {
                        NetMode.PORTAL -> cardRepo.isPortalReady(url)
                        NetMode.SELF -> NwpuWebVpnRouter.host(url) == "zizhu.nwpu.edu.cn"
                        NetMode.CHANGE_PACKAGE -> NwpuWebVpnRouter.host(url) == "zizhu.nwpu.edu.cn" &&
                            url.orEmpty().contains("change-product")
                        NetMode.PAY -> NwpuWebVpnRouter.host(url) in setOf("wszf.nwpu.edu.cn", "yktpay.nwpu.edu.cn")
                    }
                },
                allowPaymentNavigation = { mode == NetMode.PAY || mode == NetMode.SELF },
                injectMobileAdaptation = true,
                onBrowser = { browser = it },
                onBlockedExternalUrl = { blockedUrl = it },
                onPageStarted = { url ->
                    pageUrl = url
                    loading = true
                    pageError = null
                    blockedUrl = null
                    if (NwpuAuthPolicy.isNetworkLoginPage(url) || NwpuAuthPolicy.isNetworkPasswordPage(url)) {
                        sawSrunLogin = true
                    }
                },
                onPageLoaded = { view, url ->
                    pageUrl = url
                    loading = false
                    val host = NwpuWebVpnRouter.host(url)
                    val srunAuthPage = NwpuAuthPolicy.isNetworkLoginPage(url) || NwpuAuthPolicy.isNetworkPasswordPage(url)
                    if (srunAuthPage) {
                        sawSrunLogin = true
                    } else if (sawSrunLogin && host == "zizhu.nwpu.edu.cn") {
                        sawSrunLogin = false
                        invalidateNetwork()
                    }
                    when {
                        NwpuAuthPolicy.isSchoolVerificationPage(url) && !NwpuAuthPolicy.isCasPasswordPage(url) -> {
                            showBrowser = true
                            pageError = campusVerificationHint(url)
                        }
                        mode == NetMode.PORTAL && cardRepo.isPortalReady(url) -> readCurrentMode(view)
                        (mode == NetMode.SELF || mode == NetMode.CHANGE_PACKAGE) &&
                            host == "zizhu.nwpu.edu.cn" &&
                            !srunAuthPage -> readCurrentMode(view)
                    }
                },
                onPageFailure = {
                    loading = false
                    pageError = it
                },
            )
        }
    }
}
