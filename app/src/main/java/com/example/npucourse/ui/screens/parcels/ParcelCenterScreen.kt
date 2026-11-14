package com.example.npucourse.ui.screens.parcels

import android.content.ClipData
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocalShipping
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelStatuses
import kotlinx.coroutines.launch

/**
 * 包裹中心：统一多来源列表（菜鸟同步 + 扫码/手动录入），
 * 待取件置顶；同步诊断与手动录入兜底"有件不显示"。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParcelCenterScreen(
    viewModel: ParcelCenterViewModel,
    onBack: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenIdentityCode: () -> Unit,
    onOpenCainiaoApp: () -> Unit,
    onOpenBind: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var showManual by remember { mutableStateOf(false) }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        TopAppBar(
            title = { Text("包裹中心") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            },
            actions = {
                IconButton(onClick = onOpenScan) { Icon(Icons.Outlined.CenterFocusWeak, "扫码录入") }
                IconButton(onClick = { showManual = true }) { Icon(Icons.Outlined.Add, "手动录入") }
                IconButton(onClick = { viewModel.refresh() }, enabled = !state.busy) {
                    Icon(Icons.Outlined.Refresh, "刷新")
                }
            }
        )
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
                ) {
                    if (!state.bound) {
                        item { BindPromptCard(onBind = onOpenBind, onRecheck = { viewModel.refresh() }) }
                    }
                    state.error?.let { message ->
                        item { ErrorCard(message) { viewModel.refresh() } }
                    }
                    state.scanPrompt?.let { prompt ->
                        item {
                            Card(Modifier.fillMaxWidth()) {
                                Text(
                                    prompt,
                                    Modifier.fillMaxWidth().padding(14.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "待取件",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${state.actionable.size} 件",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (state.actionable.isEmpty()) {
                        item { EmptyCard("没有待取的包裹。柜机件或其他平台的件可点右上角扫码/手动添加。") }
                    } else {
                        items(state.actionable, key = { it.trackingNumber }) { parcel ->
                            ParcelCard(
                                parcel = parcel,
                                highlighted = true,
                                onCopy = {
                                    clipboard.setText(AnnotatedString(parcel.pickupCode.orEmpty()))
                                    scope.launch { snackbar.showSnackbar("已复制取件码 ${parcel.pickupCode}") }
                                },
                            )
                        }
                    }
                    item {
                        Text(
                            "历史与跟踪中",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    if (state.others.isEmpty()) {
                        item { EmptyCard("暂无历史记录") }
                    } else {
                        items(state.others, key = { "h" + it.trackingNumber }) { parcel ->
                            ParcelCard(parcel = parcel, highlighted = false, onCopy = {
                                parcel.pickupCode?.let {
                                    clipboard.setText(AnnotatedString(it))
                                    scope.launch { snackbar.showSnackbar("已复制取件码 $it") }
                                }
                            })
                        }
                    }
                    if (state.bound) {
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = onOpenIdentityCode) { Text("淘宝身份码") }
                                TextButton(onClick = onOpenCainiaoApp) { Text("打开菜鸟 App") }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showManual) {
        ManualEntryDialog(
            onDismiss = { showManual = false },
            onConfirm = { number ->
                showManual = false
                viewModel.recordManual(number) { entity ->
                    scope.launch {
                        snackbar.showSnackbar(
                            if (entity != null) "已添加 $number" else "未能添加该运单号"
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun BindPromptCard(onBind: () -> Unit, onRecheck: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("绑定淘宝账号后自动同步菜鸟包裹", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Text(
                "未绑定也能用：扫码或手动录入运单号即可跟踪柜机件。绑定后可自动同步菜鸟驿站的件与取件码。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onBind) { Text("去绑定淘宝账号") }
                TextButton(onClick = onRecheck) { Text("已绑定，重新检查") }
            }
        }
    }
}

@Composable
private fun ParcelCard(parcel: ParcelEntity, highlighted: Boolean, onCopy: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    if (parcel.pickupCode != null) {
                        Text("取件码", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            parcel.pickupCode,
                            fontSize = if (highlighted) 36.sp else 26.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            parcel.trackingNumber,
                            fontSize = if (highlighted) 20.sp else 16.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
                AssistChip(onClick = {}, label = { Text(parcel.status) })
            }
            Spacer(Modifier.height(6.dp))
            parcel.stationName?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(
                        parcel.carrierName.ifBlank { null },
                        maskTracking(parcel.trackingNumber),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                parcel.pickupCode?.let {
                    IconButton(onClick = onCopy) {
                        Icon(Icons.Outlined.ContentCopy, "复制取件码", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ManualEntryDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var number by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手动录入运单号") },
        text = {
            Column {
                Text(
                    "快递柜（如丰巢）与非菜鸟渠道的件不会自动同步，把面单上的运单号输入即可跟踪。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = number,
                    onValueChange = { number = it.trim().uppercase() },
                    label = { Text("运单号") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { if (number.isNotBlank()) onConfirm(number) }, enabled = number.isNotBlank()) {
                Text("添加")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun ErrorCard(message: String, onRetry: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            TextButton(onClick = onRetry) { Text("重试") }
        }
    }
}

@Composable
private fun EmptyCard(text: String) {
    Card(Modifier.fillMaxWidth()) {
        Text(
            text,
            Modifier.fillMaxWidth().padding(18.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private fun maskTracking(tracking: String): String =
    if (tracking.length <= 8) tracking else tracking.take(4) + "…" + tracking.takeLast(4)
