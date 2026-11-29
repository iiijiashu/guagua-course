package com.example.npucourse.ui.screens.parcels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.ui.Alignment
import com.example.npucourse.domain.campus.pickupGroups
import com.example.npucourse.domain.campus.pickupStation
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.domain.campus.PickupNotice
import com.example.npucourse.domain.campus.PickupNoticeParser
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParcelCenterScreen(
    viewModel: ParcelCenterViewModel,
    onBack: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenBind: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val settingsRepo = remember(context) { com.example.npucourse.data.preferences.SettingsRepository(context) }
    val appSettings by settingsRepo.settingsFlow.collectAsState(initial = null)
    val recentParcelsForDedup by androidx.compose.runtime.produceState(emptyList<com.example.npucourse.data.local.entity.ParcelEntity>(), state.parcels) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            viewModel.aggregation.recentParcelsForClipboardDedup()
        }
    }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var showOfficial by rememberSaveable { mutableStateOf(false) }

    fun showMessage(message: String?) {
        message?.let { scope.launch { snackbar.showSnackbar(it) } }
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.importImage(context.applicationContext, it) }
    }
    val pickups = remember(state.parcels) { state.actionable }
    val others = remember(state.parcels) { state.others }
    var grouped by rememberSaveable { mutableStateOf(true) }
    var selectedStation by rememberSaveable { mutableStateOf<String?>(null) }
    val stations = remember(pickups) { pickups.map(::pickupStation).distinct().sorted() }
    val effectiveStation = selectedStation?.takeIf { it in stations }
    val pickupRows = remember(pickups, grouped, effectiveStation) { pickupGroups(pickups, grouped, effectiveStation) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("包裹中心") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                actions = {
                    IconButton(onClick = { viewModel.refresh() }, enabled = !state.busy) {
                        Icon(Icons.Outlined.Refresh, "刷新菜鸟")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                PickupClipboardBanner(
                    enabled = appSettings?.clipboardPickupAutoDetect == true,
                    existingParcels = recentParcelsForDedup,
                ) { notices, markDismissed ->
                    viewModel.addClipboardPickups(notices, onDismissed = markDismissed) { showMessage("已添加取件信息") }
                }
            }
            item { TaobaoIdentityButton(::showMessage) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onOpenScan, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("扫码") }
                    OutlinedButton(
                        onClick = { viewModel.showImportOptions(true) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        enabled = !state.importBusy
                    ) { Text("导入取件信息") }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { showOfficial = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("官方取件入口")
                    }
                    TextButton(onClick = onOpenBind, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(when {
                            state.bound -> "淘宝已绑定 · 管理"
                            state.busy -> "淘宝状态核验中"
                            else -> "淘宝未绑定 · 登录"
                        })
                    }
                }
            }
            if (state.busy || state.importBusy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            state.error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            state.scanPrompt?.let { prompt ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(prompt)
                            state.lockerUrl?.let { url ->
                                TextButton(onClick = { showMessage(ParcelServiceLinks.locker(context, url)) }) {
                                    Text("打开丰巢")
                                }
                            }
                        }
                    }
                }
            }
            item {
                Text("待取件 · ${pickups.size} 件", style = MaterialTheme.typography.titleMedium)
                if (pickups.isEmpty()) {
                    val emptyText = when {
                        state.busy -> "正在查询待取包裹"
                        state.error != null -> "同步失败，请刷新重试"
                        !state.bound -> "登录淘宝后可同步菜鸟，也可直接导入取件信息"
                        state.lastSyncAtMillis > 0 -> "菜鸟同步成功，当前没有待取包裹"
                        else -> "刷新后查看菜鸟待取包裹"
                    }
                    Text(emptyText, Modifier.padding(vertical = 12.dp))
                }
            }
            if (pickups.isNotEmpty()) {
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(grouped, { grouped = true }, label = { Text("按站点分组") })
                        FilterChip(!grouped, { grouped = false }, label = { Text("按取件码升序") })
                    }
                    if (stations.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(effectiveStation == null, { selectedStation = null }, label = { Text("全部站点") })
                        stations.forEach { station ->
                            FilterChip(effectiveStation == station, { selectedStation = station }, label = { Text(station) })
                        }
                    }
                }
                for ((station, parcels) in pickupRows) {
                    if (station != null) item { Text(station, style = MaterialTheme.typography.titleSmall) }
                    items(parcels, key = { it.id }) { parcel ->
                        ParcelCard(
                            parcel = parcel,
                            pending = true,
                            onCopy = {
                                parcel.pickupCode?.takeIf(String::isNotBlank)?.let {
                                    clipboard.setText(AnnotatedString(it))
                                    showMessage("已复制取件码")
                                }
                            },
                            onDetail = { viewModel.showDetail(parcel.id) },
                            onPicked = { scope.launch { markPickedWithUndo(viewModel.aggregation, parcel.id, snackbar) } },
                        )
                    }
                }
            }
            if (others.isNotEmpty()) {
                item {
                    Text("运输中与历史", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                }
                items(others, key = { it.id }) { parcel ->
                    ParcelCard(parcel, pending = false, onCopy = {}, onPicked = {}, onDetail = { viewModel.showDetail(parcel.id) })
                }
            }
            item {
                HorizontalDivider(Modifier.padding(top = 8.dp))
                Text("菜鸟同步", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
                state.diagnostics?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (!state.bound && !state.busy) {
                    Text("绑定淘宝账号后，可同步该账号的菜鸟包裹。")
                }
                TextButton(onClick = { viewModel.showManualEntry(true) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("仅录入运单号")
                }
            }
        }
    }

    state.detailId?.let { id -> ParcelDetailsSheet(id, viewModel.aggregation) { viewModel.showDetail(null) } }

    if (state.showImportOptions) {
        var input by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { viewModel.showImportOptions(false) },
            title = { Text("导入取件信息") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = input, onValueChange = { input = it.take(12_000) },
                        label = { Text("粘贴丰巢、邮政或驿站消息") },
                        minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(onClick = {
                        viewModel.showImportOptions(false)
                        photoPicker.launch("image/*")
                    }, modifier = Modifier.heightIn(min = 48.dp)) { Text("选择截图") }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.showImportOptions(false)
                    viewModel.startImport(input)
                }) { Text(if (input.isBlank()) "手动填写" else "识别文本") }
            },
            dismissButton = { TextButton(onClick = { viewModel.showImportOptions(false) }) { Text("取消") } }
        )
    }

    state.pickupDraft?.let { draft ->
        PickupReviewDialog(
            draft, state.importBusy, state.importMessage, viewModel::editDraft, viewModel::removeDraft,
            viewModel::cancelImport,
            onSave = { viewModel.saveDraft { showMessage("已保存取件信息") } }
        )
    }

    if (state.showManualEntry) {
        var number by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { viewModel.showManualEntry(false) },
            title = { Text("录入运单号") },
            text = { OutlinedTextField(number, { number = it.take(30) }, label = { Text("运单号") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.recordManual(number) { entity ->
                        if (entity != null) { viewModel.showManualEntry(false); viewModel.showDetail(entity.id) }
                        showMessage(if (entity != null) "已保存运单号" else "请检查运单号")
                    }
                }, enabled = number.isNotBlank()) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { viewModel.showManualEntry(false) }) { Text("取消") } }
        )
    }

    if (showOfficial) {
        OfficialPickupDialog(
            onDismiss = { showOfficial = false },
            showMessage = ::showMessage
        )
    }
}

@Composable
internal fun TaobaoIdentityButton(showMessage: (String?) -> Unit) {
    val context = LocalContext.current
    Button(
        onClick = { showMessage(ParcelServiceLinks.taobaoIdentity(context)) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text("出示驿站身份码") }
}

@Composable
fun OfficialPickupDialog(onDismiss: () -> Unit, showMessage: (String?) -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("官方取件入口") },
        text = {
            Column {
                for ((label, action) in listOf<Pair<String, () -> String?>>(
                    "拼多多身份码" to { ParcelServiceLinks.pinduoduo(context, identity = true) },
                    "拼多多待取快递" to { ParcelServiceLinks.pinduoduo(context, identity = false) },
                    "丰巢收件" to { ParcelServiceLinks.fengchao(context) },
                    "打开菜鸟" to { ParcelServiceLinks.cainiao(context) }
                )) {
                    TextButton(onClick = { onDismiss(); showMessage(action()) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(label)
                    }
                }
                Text("丰巢柜也可用微信或支付宝扫一扫柜机码。", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

@Composable
private fun ParcelCard(parcel: ParcelEntity, pending: Boolean, onCopy: () -> Unit, onPicked: () -> Unit, onDetail: () -> Unit) {
    val code = parcel.pickupCode?.takeIf(String::isNotBlank)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable(
                    onClickLabel = if (pending && code != null) "复制取件码" else "查看包裹详情",
                    onClick = if (pending && code != null) onCopy else onDetail
                )) {
                    Text(code ?: parcel.trackingNumber?.let(::maskTracking) ?: parcel.status,
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    val details = listOfNotNull(
                        parcel.stationName, parcel.lockerNumber?.let { "${it}号柜" },
                        parcel.compartmentNumber?.let { "${it}格口" }, parcel.carrierName.ifBlank { null },
                        parcel.status.takeUnless { pending }, "已归档".takeIf { parcel.isArchived },
                    )
                    if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = onDetail) { Text("详情") }
            }
            if (pending) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    if (code != null) FilledTonalButton(onClick = onCopy) { Text("复制取件码") }
                    TextButton(onClick = onPicked) { Text("标记已取") }
                }
            }
        }
    }
}

@Composable
private fun PickupReviewDialog(
    draft: List<PickupNotice>,
    busy: Boolean,
    message: String?,
    onEdit: (Int, PickupNotice) -> Unit,
    onRemove: (Int) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确认取件信息") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                for ((index, notice) in draft.withIndex()) {
                    if (index > 0) HorizontalDivider()
                    OutlinedTextField(
                        notice.code, { onEdit(index, notice.copy(code = it.take(24))) }, label = { Text("取件码") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !busy
                    )
                    OutlinedTextField(
                        notice.place, { onEdit(index, notice.copy(place = it.take(120))) }, label = { Text("取件地点") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !busy
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            notice.locker, { onEdit(index, notice.copy(locker = it.take(24))) }, label = { Text("柜号") },
                            singleLine = true, modifier = Modifier.weight(1f), enabled = !busy
                        )
                        OutlinedTextField(
                            notice.compartment, { onEdit(index, notice.copy(compartment = it.take(24))) },
                            label = { Text("格口") }, singleLine = true, modifier = Modifier.weight(1f), enabled = !busy
                        )
                    }
                    OutlinedTextField(
                        notice.tracking, { onEdit(index, notice.copy(tracking = it.take(30))) }, label = { Text("运单号（选填）") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !busy
                    )
                    if (draft.size > 1) TextButton(onClick = { onRemove(index) }, enabled = !busy) { Text("移除此条") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onSave, enabled = !busy && draft.all { PickupNoticeParser.validCode(it.code) != null }) {
                Text("保存")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } }
    )
}

private fun maskTracking(tracking: String): String =
    if (tracking.length <= 8) tracking else tracking.take(4) + "…" + tracking.takeLast(4)
