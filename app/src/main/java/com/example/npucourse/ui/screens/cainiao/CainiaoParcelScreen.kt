package com.example.npucourse.ui.screens.cainiao

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.cainiao.CainiaoParcel
import com.example.npucourse.ui.components.EmptyState
import com.example.npucourse.ui.components.SectionHeader
import com.example.npucourse.ui.components.StatusBanner
import com.example.npucourse.ui.components.StatusTone
import com.example.npucourse.ui.components.UiAction
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 菜鸟包裹: binds the user's 淘宝 account inside the app (WebView login) and shows the
 * live 取件码 / 驿站信息 returned by 菜鸟's H5 mtop gateway.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CainiaoParcelScreen(viewModel: CainiaoParcelViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var confirmUnbind by remember { mutableStateOf(false) }

    fun openIdentityCode() {
        val route = Uri.Builder().scheme("taobao").authority("m.taobao.com")
            .path("/tbopen/index.html").appendQueryParameter("h5Url", TAOBAO_IDENTITY_PAGE).build()
        val deepLink = Intent(Intent.ACTION_VIEW, route).setPackage(TAOBAO_PACKAGE)
        if (tryStartOfficialApp(context, deepLink)) return
        if (openOfficialApp(context, TAOBAO_PACKAGE)) {
            scope.launch { snackbarHostState.showSnackbar("在淘宝搜索「我的驿站」，打开「身份码」") }
        } else {
            scope.launch { snackbarHostState.showSnackbar("未能打开淘宝。请安装淘宝，在「我的驿站」查看身份码") }
        }
    }

    fun openCainiao() {
        if (!openOfficialApp(context, CAINIAO_PACKAGE)) {
            scope.launch { snackbarHostState.showSnackbar("无法打开菜鸟 App，请确认已安装并启用") }
        }
    }

    // 页面在前台时静默刷新，让取件码保持“实时”；离开页面协程即被取消。
    LaunchedEffect(state.bound) {
        if (!state.bound) return@LaunchedEffect
        while (true) {
            delay(AUTO_REFRESH_INTERVAL_MS)
            viewModel.refresh(silent = true)
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }, topBar = {
        TopAppBar(
            title = { Text("菜鸟包裹") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
            },
            actions = {
                TextButton(onClick = ::openIdentityCode) { Text("淘宝身份码") }
                IconButton(onClick = { viewModel.refresh() }, enabled = !state.busy) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "刷新")
                }
            }
        )
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                !state.bound -> BindCard(
                    busy = state.busy,
                    error = state.error,
                    onBind = viewModel::openLogin,
                    onOpenCainiao = ::openCainiao
                )
                else -> ParcelList(
                    state = state,
                    onRefresh = { viewModel.refresh() },
                    onUnbind = { confirmUnbind = true },
                    onOpenIdentityCode = ::openIdentityCode,
                    onOpenCainiao = ::openCainiao
                )
            }
        }
    }

    if (state.showLogin) {
        TaobaoLoginDialog(
            onDismiss = viewModel::dismissLogin,
            onLoggedIn = viewModel::onLoginSucceeded
        )
    }

    if (confirmUnbind) {
        AlertDialog(
            onDismissRequest = { confirmUnbind = false },
            title = { Text("解绑淘宝账号") },
            text = { Text("解绑后应用内将无法读取菜鸟包裹与取件码，可随时重新绑定。") },
            confirmButton = {
                TextButton(onClick = { confirmUnbind = false; viewModel.unbind() }) { Text("解绑") }
            },
            dismissButton = { TextButton(onClick = { confirmUnbind = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun BindCard(busy: Boolean, error: String?, onBind: () -> Unit, onOpenCainiao: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.xl),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Outlined.LocalShipping,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(Spacing.lg))
        Text("绑定淘宝账号后即可查看取件码", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(Spacing.sm))
        Text(
            "用淘宝账号登录（手机号验证码或账号密码，也可切扫码）。登录信息只保存在本机应用内，用于向菜鸟查询你的包裹。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        error?.let {
            Spacer(Modifier.height(Spacing.md))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(20.dp))
        Button(onClick = onBind, enabled = !busy) { Text("绑定淘宝账号") }
        TextButton(onClick = onOpenCainiao) { Text("打开菜鸟 App") }
    }
}

@Composable
private fun ParcelList(
    state: CainiaoParcelUiState,
    onRefresh: () -> Unit,
    onUnbind: () -> Unit,
    onOpenIdentityCode: () -> Unit,
    onOpenCainiao: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = Spacing.lg)
    ) {
        item {
            AccountCard(
                nick = state.account?.nick,
                userId = state.account?.userId,
                busy = state.busy,
                onRefresh = onRefresh,
                onUnbind = onUnbind
            )
        }
        item {
            IdentityCodeCard(onOpen = onOpenIdentityCode, onOpenCainiao = onOpenCainiao)
        }
        state.error?.let { message ->
            item { StatusBanner(StatusTone.Error, message, action = UiAction("重试", onRefresh)) }
        }
        item { SectionHeader("待取包裹", trailing = "${state.pending.size} 件") }
        if (state.pending.isEmpty()) {
            item { EmptyState("近 30 天没有待取包裹") }
        } else {
            items(state.pending, key = { "p" + it.mailNo }) { parcel ->
                ParcelCard(parcel, highlighted = true) {
                    clipboard.setText(AnnotatedString(parcel.pickupCode.orEmpty()))
                    copied = parcel.pickupCode
                }
            }
        }
        item { SectionHeader("已取包裹", trailing = "${state.history.size} 件") }
        if (state.history.isEmpty()) {
            item { EmptyState("暂无历史包裹") }
        } else {
            items(state.history, key = { "h" + it.mailNo }) { parcel ->
                ParcelCard(parcel, highlighted = false) {
                    parcel.pickupCode?.let {
                        clipboard.setText(AnnotatedString(it))
                        copied = it
                    }
                }
            }
        }
        if (copied != null) {
            item {
                Text(
                    "已复制取件码 $copied",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun AccountCard(
    nick: String?,
    userId: String?,
    busy: Boolean,
    onRefresh: () -> Unit,
    onUnbind: () -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.LocalShipping, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                Text(nick ?: "淘宝账号已绑定", style = MaterialTheme.typography.titleSmall)
                Text(
                    userId?.let { "ID $it" } ?: "菜鸟包裹与取件码已可用",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onUnbind, enabled = !busy) { Text("解绑") }
        }
    }
}

@Composable
private fun IdentityCodeCard(onOpen: () -> Unit, onOpenCainiao: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.QrCode2, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(Spacing.md))
                Text("取件身份码", style = MaterialTheme.typography.titleSmall)
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(
                "在淘宝「我的驿站」出示身份码，供驿站扫码出库。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(Spacing.md))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onOpen) { Text("打开淘宝身份码") }
                TextButton(onClick = onOpenCainiao) { Text("打开菜鸟 App") }
            }
        }
    }
}

private fun openOfficialApp(context: Context, packageName: String): Boolean {
    val launcher = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
    return tryStartOfficialApp(context, launcher)
}

private fun tryStartOfficialApp(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

@Composable
private fun ParcelCard(parcel: CainiaoParcel, highlighted: Boolean, onCopyCode: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "取件码",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        parcel.pickupCode ?: "—",
                        style = if (highlighted) MaterialTheme.typography.displaySmall.tabularNumbers
                            else MaterialTheme.typography.headlineMedium.tabularNumbers,
                        color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AssistChip(onClick = {}, label = { Text(parcel.statusText) })
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(parcel.stationName ?: "未知驿站", style = MaterialTheme.typography.bodyMedium)
            Row {
                Text(
                    listOfNotNull(parcel.company, maskMailNo(parcel.mailNo)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                parcel.pickupCode?.let {
                    // IconButton 本体须保持默认 48dp 触控目标（Material minimumInteractiveComponentSize），只缩图标
                    IconButton(onClick = onCopyCode) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "复制取件码", modifier = Modifier.size(18.dp))
                    }
                }
            }
            val timeText = listOfNotNull(
                parcel.occurTime?.take(16)?.let { "更新 $it" },
                parcel.gotDate?.take(16)?.let { "取件 $it" }
            ).joinToString(" · ")
            if (timeText.isNotEmpty()) {
                Text(timeText, style = MaterialTheme.typography.labelSmall.tabularNumbers, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (highlighted && (!parcel.officeTime.isNullOrEmpty() || !parcel.deliveryAddress.isNullOrEmpty())) {
                Spacer(Modifier.height(Spacing.sm))
                HorizontalDivider()
                Spacer(Modifier.height(Spacing.sm))
                parcel.officeTime?.let {
                    Text("营业时间 $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                parcel.deliveryAddress?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun maskMailNo(mailNo: String): String =
    if (mailNo.length <= 8) mailNo else mailNo.take(4) + "…" + mailNo.takeLast(4)

private const val CAINIAO_PACKAGE = "com.cainiao.wireless"
private const val TAOBAO_PACKAGE = "com.taobao.taobao"
private const val TAOBAO_IDENTITY_PAGE =
    "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/identity-code"
private const val AUTO_REFRESH_INTERVAL_MS = 60_000L
