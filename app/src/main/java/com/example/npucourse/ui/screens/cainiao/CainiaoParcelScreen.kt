package com.example.npucourse.ui.screens.cainiao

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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.npucourse.data.cainiao.CainiaoParcel
import kotlinx.coroutines.delay

/**
 * 菜鸟包裹: binds the user's 淘宝 account inside the app (WebView login) and shows the
 * live 取件码 / 驿站信息 returned by 菜鸟's H5 mtop gateway.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CainiaoParcelScreen(viewModel: CainiaoParcelViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsState()
    var confirmUnbind by remember { mutableStateOf(false) }

    // 页面在前台时静默刷新，让取件码保持“实时”；离开页面协程即被取消。
    LaunchedEffect(state.bound) {
        if (!state.bound) return@LaunchedEffect
        while (true) {
            delay(AUTO_REFRESH_INTERVAL_MS)
            viewModel.refresh(silent = true)
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("菜鸟包裹") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
            },
            actions = {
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
                    onBind = viewModel::openLogin
                )
                else -> ParcelList(
                    state = state,
                    onRefresh = { viewModel.refresh() },
                    onUnbind = { confirmUnbind = true }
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
private fun BindCard(busy: Boolean, error: String?, onBind: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Outlined.LocalShipping,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(16.dp))
        Text("绑定淘宝账号后即可查看取件码", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            "用淘宝账号登录（手机号验证码或账号密码，也可切扫码）。登录信息只保存在本机应用内，用于向菜鸟查询你的包裹。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        error?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(20.dp))
        Button(onClick = onBind, enabled = !busy) { Text("绑定淘宝账号") }
    }
}

@Composable
private fun ParcelList(
    state: CainiaoParcelUiState,
    onRefresh: () -> Unit,
    onUnbind: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var copied by remember { mutableStateOf<String?>(null) }
    var identityFailed by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp)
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
            IdentityCodeCard(
                failed = identityFailed,
                onOpen = { identityFailed = !openIdentityCode(context) }
            )
        }
        state.error?.let { message ->
            item { ErrorCard(message = message, onRetry = onRefresh) }
        }
        item { SectionTitle("待取包裹", "${state.pending.size} 件") }
        if (state.pending.isEmpty()) {
            item { EmptyCard("近 30 天没有待取包裹") }
        } else {
            items(state.pending, key = { "p" + it.mailNo }) { parcel ->
                ParcelCard(parcel, highlighted = true) {
                    clipboard.setText(AnnotatedString(parcel.pickupCode.orEmpty()))
                    copied = parcel.pickupCode
                }
            }
        }
        item { SectionTitle("已取包裹", "${state.history.size} 件") }
        if (state.history.isEmpty()) {
            item { EmptyCard("暂无历史包裹") }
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
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.LocalShipping, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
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

/**
 * 身份码 cannot be produced here: 菜鸟/淘宝 only issue it through their own signature-gated
 * native channel, and the offline TOTP secret behind it is delivered to the 菜鸟 App only.
 * (Verified: `mtop.cainiao.nbpickup.identitycode.get` on the H5 entrance answers with the
 * 实名 status only, and every `.cn` issuing API stays `FAIL_SYS_SESSION_EXPIRED`.)
 * So the honest offer is a jump into the official app.
 */
@Composable
private fun IdentityCodeCard(failed: Boolean, onOpen: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.QrCode2, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text("淘宝身份码", style = MaterialTheme.typography.titleSmall)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "身份码由菜鸟/淘宝 App 在本机实时生成（需要 App 内的签名接口与本地密钥），第三方应用无法读取。" +
                    "点下面的按钮会尽量直达菜鸟的身份码页面；没直达时在菜鸟里依次点「我的 → 身份码」即可。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (failed) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "未找到菜鸟或淘宝 App，请先安装后重试",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onOpen) { Text("去菜鸟 App 看身份码") }
        }
    }
}

/**
 * 身份码 lives at `guoguo://go/station_code`, declared on 菜鸟's own
 * `com.cainiao.wireless.identity_code.IdentityCodeActivity` with `exported="false"`, so it cannot
 * be launched directly. The route is reachable through the exported router
 * `cainiao://startapp` (`OpenGuoGuoUrlActivity`): it reads the `url` query parameter and hands it
 * to 菜鸟's internal `Router`, and `guoguo://go/station_code` is a registered route there (it is the
 * same URI 菜鸟's home screen icon, shortcuts and widgets use). Direct `guoguo://` and the plain
 * app launch stay as fallbacks.
 */
private fun openIdentityCode(context: Context): Boolean {
    val candidates = listOfNotNull(
        Intent(Intent.ACTION_VIEW, Uri.parse("cainiao://startapp?url=guoguo%3A%2F%2Fgo%2Fstation_code")),
        Intent(Intent.ACTION_VIEW, Uri.parse("guoguo://go/station_code")),
        context.packageManager.getLaunchIntentForPackage(CAINIAO_PACKAGE),
        context.packageManager.getLaunchIntentForPackage(TAOBAO_PACKAGE)
    )
    for (intent in candidates) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val started = runCatching { context.startActivity(intent) }.isSuccess
        if (started) return true
    }
    return false
}

@Composable
private fun ErrorCard(message: String, onRetry: () -> Unit) {    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                message,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            TextButton(onClick = onRetry) { Text("重试") }
        }
    }
}

@Composable
private fun EmptyCard(text: String) {
    Card(Modifier.fillMaxWidth()) {
        Text(
            text,
            Modifier.fillMaxWidth().padding(20.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun SectionTitle(title: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun ParcelCard(parcel: CainiaoParcel, highlighted: Boolean, onCopyCode: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "取件码",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        parcel.pickupCode ?: "—",
                        fontSize = if (highlighted) 40.sp else 28.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AssistChip(onClick = {}, label = { Text(parcel.statusText) })
            }
            Spacer(Modifier.height(8.dp))
            Text(parcel.stationName ?: "未知驿站", style = MaterialTheme.typography.bodyMedium)
            Row {
                Text(
                    listOfNotNull(parcel.company, maskMailNo(parcel.mailNo)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                parcel.pickupCode?.let {
                    IconButton(onClick = onCopyCode, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "复制取件码", modifier = Modifier.size(16.dp))
                    }
                }
            }
            val timeText = listOfNotNull(
                parcel.occurTime?.take(16)?.let { "更新 $it" },
                parcel.gotDate?.take(16)?.let { "取件 $it" }
            ).joinToString(" · ")
            if (timeText.isNotEmpty()) {
                Text(timeText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (highlighted && (!parcel.officeTime.isNullOrEmpty() || !parcel.deliveryAddress.isNullOrEmpty())) {
                Spacer(Modifier.height(8.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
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
private const val AUTO_REFRESH_INTERVAL_MS = 60_000L
private const val TAOBAO_PACKAGE = "com.taobao.taobao"
