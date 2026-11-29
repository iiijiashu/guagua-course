package com.example.npucourse.ui.screens.campuslife

import com.example.npucourse.data.preferences.CampusDisplayStore
import com.example.npucourse.data.preferences.CardDisplay
import android.net.Uri
import android.webkit.WebView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.data.preferences.CampusLifeStore
import com.example.npucourse.data.repository.OfficialCardAccountRepository
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.campuslife.CampusBalanceParser
import com.example.npucourse.ui.screens.campus.reportCampusAuthentication
import com.example.npucourse.domain.campuslife.ECardAccount
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.ui.screens.campus.CampusConnectionActions
import com.example.npucourse.ui.screens.campus.campusVerificationHint
import com.example.npucourse.ui.screens.campus.NwpuCampusServiceBrowser
import com.example.npucourse.ui.screens.campus.hasPendingCampusPayment
import com.example.npucourse.ui.screens.importer.NwpuNativeLoginPanel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import com.example.npucourse.domain.auth.NwpuSession
import kotlinx.coroutines.launch

/**
 * 校园卡充值：经翱翔门户 SSO 免密进入一卡通聚合支付页
 * （uis CAS → berserker-auth → yktpay.nwpu.edu.cn/cashier-mobile/charge），
 * 用户在官方页面用支付宝/微信完成付款（无需一卡通交易密码），
 * 返回后 App 刷新余额。App 不接触任何支付凭据。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardRechargeScreen(onBack: () -> Unit) {
    val repository = remember { OfficialCardAccountRepository() }
    val displayContext = androidx.compose.ui.platform.LocalContext.current
    val displayStore = remember(displayContext) { CampusDisplayStore(displayContext) }
    val displayRevision by NwpuSession.accountChanges.collectAsState()
    val sharedCardUpdate by CampusDisplayStore.cardUpdates.collectAsState()
    var display by remember(displayRevision) { mutableStateOf(displayStore.read<CardDisplay>(CampusDisplayStore.CARD)) }
    LaunchedEffect(sharedCardUpdate, displayRevision) {
        display = sharedCardUpdate ?: displayStore.read<CardDisplay>(CampusDisplayStore.CARD)
    }
    var portalView by remember { mutableStateOf<WebView?>(null) }
    var account by remember { mutableStateOf<ECardAccount?>(null) }
    var accountJob by remember { mutableStateOf<Job?>(null) }
    var netFeeJob by remember { mutableStateOf<Job?>(null) }
    var accountLoading by remember { mutableStateOf(false) }
    var pageGeneration by remember { mutableIntStateOf(0) }
    var pageLoading by remember { mutableStateOf(true) }
    var pageUrl by remember { mutableStateOf("") }
    var pageError by remember { mutableStateOf<String?>(null) }
    var sessionRequired by remember { mutableStateOf(false) }
    var paymentHandedOff by remember { mutableStateOf(false) }
    var rechargeOpened by remember { mutableStateOf(false) }
    var showPaymentPage by remember { mutableStateOf(false) }
    var verificationOpen by remember { mutableStateOf(false) }
    var loginSubmitted by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val isCasLogin = NwpuAuthPolicy.isCasPasswordPage(pageUrl)
    val isCasVerification = NwpuWebVpnRouter.isLoginHost(pageUrl)
    val browserExpanded = !pageLoading && pageError == null &&
        (verificationOpen || (rechargeOpened && showPaymentPage && !isCasVerification))

    fun loadAccount(view: WebView) {
        if (accountLoading || !repository.isPortalReady(view.url)) return
        netFeeJob?.cancel()
        accountLoading = true
        error = null
        val generation = pageGeneration
        val startAcctRev = NwpuSession.accountChanges.value
        accountJob = scope.launch {
            try {
                val fetched = repository.cardAccount(view)
                if (NwpuSession.accountChanges.value != startAcctRev) return@launch
                account = fetched
                sessionRequired = false
                verificationOpen = false
                view.reportCampusAuthentication()
                display = displayStore.saveCard(fetched) ?: display
                campusCardBalance.value = CampusCardBalance(NwpuSession.events.value, NwpuSession.accountChanges.value, fetched.balance)
                if (generation == pageGeneration) accountLoading = false
                val lifeStore = CampusLifeStore(displayContext)
                val netRev = lifeStore.networkAccountRevision
                val netAcctRev = NwpuSession.accountChanges.value
                netFeeJob = scope.launch {
                    // 同一门户页面后台顺带同步网费，失败或超时不阻断校园卡主流程与充值按钮。
                    runCatching {
                        val fee = repository.networkFee(view)
                        if (generation != pageGeneration || NwpuSession.accountChanges.value != netAcctRev) return@runCatching
                        val balance = CampusBalanceParser.networkFromPortal(fee, System.currentTimeMillis())
                        lifeStore.saveNetworkIfCurrent(netRev, balance)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (expired: OfficialCardAccountRepository.SessionRequiredException) {
                account = null
                campusCardBalance.value = null
                sessionRequired = true
                error = expired.message
            } catch (failure: Exception) {
                error = failure.message ?: "校园卡数据加载失败"
            } finally {
                if (generation == pageGeneration) accountLoading = false
            }
        }
    }

    fun refreshBalance() {
        val view = portalView ?: return
        // 渲染进程死亡到重组更新 portalView 之间有一帧窗口，此时 WebView 已 destroy，
        // 对其调用 loadUrl 会抛 IllegalStateException 崩溃（发生在支付流程中）。
        if (NwpuWebViewPool.isDiscarded(view)) return
        netFeeJob?.cancel()
        val returnFromRecharge = rechargeOpened
        rechargeOpened = false
        paymentHandedOff = false
        showPaymentPage = false
        view.hasPendingCampusPayment = false
        verificationOpen = false
        loginSubmitted = false
        error = null
        if (!returnFromRecharge && pageError == null && !sessionRequired && repository.isPortalReady(view.url)) {
            loadAccount(view)
        } else {
            view.loadUrl(CampusNetwork.routes.resolve(OfficialCardAccountRepository.PORTAL_URL))
        }
    }

    com.example.npucourse.ui.screens.campus.RefreshAfterCampusPayment({ paymentHandedOff }, ::refreshBalance)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("校园卡充值") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(
                        onClick = ::refreshBalance,
                        enabled = portalView != null && !accountLoading && (!pageLoading || rechargeOpened),
                    ) {
                        Text(if (rechargeOpened) "返回余额" else "刷新")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                CampusConnectionActions(OfficialCardAccountRepository.PORTAL_URL, pageLoading || accountLoading,
                    pageError != null || error != null, onReload = { portalView?.loadUrl(it) }, enabled = !rechargeOpened)
                display?.let { Text(it.label, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium) }
                CardRechargeHeader(
                    account = account ?: display?.data?.asReadOnlyAccount(),
                    loading = pageLoading || accountLoading,
                    rechargeEnabled = account != null && !pageLoading && !accountLoading && !rechargeOpened && pageError == null,
                    error = pageError ?: error,
                    status = when {
                        pageLoading -> "正在打开学校服务…"
                        accountLoading -> "正在读取校园卡信息…"
                        loginSubmitted && isCasLogin -> "登录请求已提交。如需验证或查看登录结果，请打开学校验证页。"
                        isCasLogin -> "登录学校账号后即可查询余额和充值。"
                        isCasVerification -> campusVerificationHint(pageUrl)
                        rechargeOpened -> "可继续查看学校支付页，或返回余额确认充值结果。"
                        account == null && error == null && pageError == null -> "请完成学校验证，或点“刷新”重新连接。"
                        else -> null
                    },
                    onOpenRecharge = {
                        if (rechargeOpened || accountLoading || pageLoading || pageError != null) return@CardRechargeHeader
                        val view = portalView ?: return@CardRechargeHeader
                        if (NwpuWebViewPool.isDiscarded(view)) return@CardRechargeHeader
                        val url = account?.appUrl ?: return@CardRechargeHeader
                        if (!NwpuAuthPolicy.isOfficialPage(url)) {
                            error = "校园卡服务未提供有效的充值入口，请刷新后重试"
                            return@CardRechargeHeader
                        }
                        error = null
                        verificationOpen = false
                        rechargeOpened = true
                        showPaymentPage = true
                        view.hasPendingCampusPayment = true
                        view.loadUrl(url)
                    },
                )
                if (isCasLogin && pageError == null) {
                    NwpuNativeLoginPanel(
                        browser = portalView,
                        loading = pageLoading,
                        onSubmitted = { loginSubmitted = true },
                        onError = { error = it },
                        onLoginStarted = { error = null },
                        onVerificationRequested = { verificationOpen = true },
                    )
                }
                if (!pageLoading && pageError == null &&
                    (verificationOpen || isCasVerification || (account == null && !rechargeOpened))
                ) {
                    TextButton(onClick = { verificationOpen = !verificationOpen }, modifier = Modifier.padding(horizontal = 12.dp)) {
                        Text(if (verificationOpen) "收起学校验证页" else "打开学校验证页")
                    }
                }
                if (rechargeOpened && !pageLoading && pageError == null && !isCasVerification && !showPaymentPage) {
                    TextButton(onClick = { showPaymentPage = true }, modifier = Modifier.padding(horizontal = 12.dp)) {
                        Text("继续查看学校支付页")
                    }
                }
            }
            NwpuCampusServiceBrowser(
                serviceKey = SERVICE_KEY_PORTAL,
                allowSessionRefresh = !accountLoading && !rechargeOpened && !verificationOpen && !loginSubmitted,
                entryUrl = OfficialCardAccountRepository.PORTAL_URL,
                modifier = Modifier.fillMaxWidth().then(
                    if (browserExpanded) Modifier.fillMaxHeight(0.56f) else Modifier.height(1.dp)
                ),
                isServicePage = repository::isPortalReady,
                allowPaymentNavigation = { rechargeOpened && showPaymentPage },
                onPaymentHandedOff = { paymentHandedOff = true },
                onBrowser = {
                    portalView = it
                    rechargeOpened = it.hasPendingCampusPayment
                },
                onPageStarted = { url ->
                    pageGeneration++
                    accountJob?.cancel()
                    netFeeJob?.cancel()
                    accountLoading = false
                    pageUrl = url
                    pageLoading = true
                    pageError = null
                    if (NwpuAuthPolicy.isCasPasswordPage(url)) {
                        account = null
                        campusCardBalance.value = null
                    }
                },
                onPageLoaded = { view, url ->
                    pageUrl = url
                    pageLoading = false
                    if (repository.isPortalReady(url)) {
                        rechargeOpened = false
                        paymentHandedOff = false
                        showPaymentPage = false
                        view.hasPendingCampusPayment = false
                        loginSubmitted = false
                        loadAccount(view)
                    }
                },
                onPageFailure = {
                    pageLoading = false
                    pageError = if (rechargeOpened) "$it。若已付款，请先返回余额确认。" else it
                },
            )
        }
    }
}

@Composable
private fun CardRechargeHeader(
    account: ECardAccount?,
    loading: Boolean,
    rechargeEnabled: Boolean,
    error: String?,
    status: String?,
    onOpenRecharge: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("校园卡余额", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (loading) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp)
            }
            if (account != null) {
                    Text(
                        "￥ ${account.balance}",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "卡状态 ${account.cardStatus} · 本月充值 ${account.monthBalance} 元",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (account.lastExpenditure.isNotEmpty()) {
                        Text(
                            account.lastExpenditure.take(3).joinToString("  ") {
                                "${it.time.replace(Regex("^\\d{4}[-/]"), "").take(5)} ${it.payWay} ${it.amount}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = onOpenRecharge, enabled = rechargeEnabled, modifier = Modifier.padding(top = 4.dp)) {
                        Text("去充值（支付宝 / 微信，无需卡密码）")
                    }
                    Text(
                        "充值将进入过渡余额，在 POS 机刷卡后转入校园卡（学校官方说明）。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
            }
            status?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

private const val SERVICE_KEY_PORTAL = "portal"


internal data class CampusCardBalance(val session: Long, val accountRevision: Long, val amount: String)
internal val campusCardBalance = MutableStateFlow<CampusCardBalance?>(null)
