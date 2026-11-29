package com.example.npucourse.ui.screens.parcels

import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelEventEntity
import com.example.npucourse.data.local.entity.ParcelStatuses
import com.example.npucourse.data.preferences.PickupClipboardStore
import com.example.npucourse.data.repository.ParcelAggregationRepository
import com.example.npucourse.domain.campus.PickupNotice
import com.example.npucourse.domain.campus.PickupNoticeParser
import com.example.npucourse.ui.theme.Spacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

internal suspend fun markPickedWithUndo(repository: ParcelAggregationRepository, id: Long, snackbar: SnackbarHostState) {
    try {
        val pickedAt = repository.markPicked(id) ?: return
        if (snackbar.showSnackbar("已标记取件", actionLabel = "撤销", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
            if (!repository.restorePickup(id, pickedAt)) snackbar.showSnackbar("包裹状态已变化，请在详情中查看")
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        snackbar.showSnackbar("无法更新包裹状态，请重试")
    }
}

@Composable
internal fun PickupClipboardBanner(
    enabled: Boolean = true,
    knownCodes: Set<String> = emptySet(),
    existingParcels: List<ParcelEntity> = emptyList(),
    onAdd: (List<PickupNotice>, markDismissed: () -> Unit) -> Unit,
) {
    if (!enabled) return
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val view = LocalView.current
    val store = remember(context) { PickupClipboardStore(context) }
    var rawText by remember { mutableStateOf("") }
    var notices by remember { mutableStateOf<List<PickupNotice>>(emptyList()) }
    var dismissedInSession by remember { mutableStateOf(false) }

    val filtered = remember(notices, knownCodes, existingParcels) {
        notices.filter { notice ->
            val code = PickupNoticeParser.validCode(notice.code) ?: notice.code.trim().uppercase()
            val legacyMatch = existingParcels.isEmpty() && knownCodes.isNotEmpty() && code in knownCodes
            !legacyMatch && !ParcelAggregationRepository.isDuplicatePickupNotice(notice, existingParcels)
        }
    }

    DisposableEffect(view, clipboard, store, enabled) {
        fun readClipboard() {
            if (!view.hasWindowFocus()) return
            val text = runCatching { clipboard.getText()?.text?.take(12_000) }.getOrNull().orEmpty()
            if (text.isBlank() || store.isDismissed(text)) {
                rawText = ""
                notices = emptyList()
                return
            }
            if (text != rawText) dismissedInSession = false
            rawText = text
            notices = PickupNoticeParser.parse(text)
        }
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { focused -> if (focused) readClipboard() }
        val observer = view.viewTreeObserver
        observer.addOnWindowFocusChangeListener(listener)
        readClipboard()
        onDispose { if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener) }
    }

    if (filtered.isNotEmpty() && !dismissedInSession) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shape = MaterialTheme.shapes.medium,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = Spacing.md, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Icon(Icons.Outlined.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                Column(Modifier.weight(1f)) {
                    val more = if (filtered.size > 1) " 等 ${filtered.size} 件" else ""
                    Text(
                        "剪贴板检测到取件码：${filtered.first().code}$more",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    filtered.first().place.takeIf(String::isNotBlank)?.let { place ->
                        Text(place, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                TextButton(
                    onClick = {
                        val snapshotRaw = rawText
                        val appContext = context.applicationContext
                        onAdd(filtered) {
                            if (snapshotRaw.isNotBlank()) PickupClipboardStore(appContext).dismiss(snapshotRaw)
                            dismissedInSession = true
                        }
                    },
                    contentPadding = PaddingValues(horizontal = Spacing.sm),
                ) { Text("添加") }
                TextButton(
                    onClick = {
                        store.dismiss(rawText)
                        dismissedInSession = true
                    },
                    contentPadding = PaddingValues(horizontal = Spacing.sm),
                ) { Text("忽略") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ParcelDetailsSheet(id: Long, repository: ParcelAggregationRepository, onDismiss: () -> Unit) {
    val parcel by remember(id, repository) { repository.dao.observeById(id) }.collectAsState(null)
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val tracking = parcel?.trackingNumber
    val events by remember(repository, tracking) {
        tracking?.let(repository.dao::observeEvents) ?: flowOf(emptyList<ParcelEventEntity>())
    }.collectAsState(emptyList())
    var working by remember(id) { mutableStateOf(false) }
    var loadingEvents by remember(id) { mutableStateOf(false) }
    var deleteConfirm by remember(id) { mutableStateOf(false) }
    var message by remember(id) { mutableStateOf<String?>(null) }
    var hasError by remember(id) { mutableStateOf(false) }
    var remark by remember(id, parcel?.latestRemark) { mutableStateOf(parcel?.latestRemark.orEmpty()) }
    var code by remember(id, parcel?.pickupCode) { mutableStateOf(parcel?.pickupCode.orEmpty()) }
    var station by remember(id, parcel?.stationName) { mutableStateOf(parcel?.stationName.orEmpty()) }

    fun update(success: String, action: suspend () -> Boolean) {
        if (working) return
        working = true
        message = null
        scope.launch {
            try {
                hasError = !action()
                message = if (hasError) "包裹已变化，请重新打开详情" else success
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: IllegalArgumentException) {
                hasError = true
                message = failure.message
            } catch (_: Exception) {
                hasError = true
                message = "保存失败，请重试"
            } finally {
                working = false
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("包裹详情", style = MaterialTheme.typography.titleLarge)
            val item = parcel
            if (item == null) {
                Text("正在读取包裹详情…")
            } else {
                Text(if (item.isArchived) "已归档 · ${item.status}" else item.status)
                Text(tracking ?: "未记录运单号", fontWeight = FontWeight.Bold)
                if (tracking != null) {
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(tracking))
                        message = "已复制运单号"
                        hasError = false
                    }) { Text("复制运单号") }
                }
                OutlinedTextField(remark, { remark = it.take(300) }, Modifier.fillMaxWidth(), label = { Text("物品备注") }, maxLines = 3)
                OutlinedTextField(code, { code = it.take(24) }, Modifier.fillMaxWidth(), label = { Text("取件码") }, singleLine = true)
                OutlinedTextField(station, { station = it.take(120) }, Modifier.fillMaxWidth(), label = { Text("站点") }, singleLine = true)
                Button(enabled = !working && (remark != item.latestRemark.orEmpty() || code != item.pickupCode.orEmpty() ||
                    station != item.stationName.orEmpty()), onClick = {
                    val edit = Triple(remark, code, station)
                    update("已保存包裹信息") { repository.updateDetails(id, edit.first, edit.second, edit.third) }
                }) { Text("保存信息") }
                message?.let { Text(it, color = if (hasError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }

                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("物流轨迹", style = MaterialTheme.typography.titleMedium)
                    TextButton(enabled = tracking != null && !loadingEvents, onClick = {
                        if (tracking == null || loadingEvents) return@TextButton
                        loadingEvents = true
                        scope.launch {
                            try {
                                val result = repository.refreshEvents(tracking)
                                hasError = false
                                message = if (result.isEmpty()) "菜鸟暂未返回物流轨迹" else "物流轨迹已更新"
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                hasError = true
                                message = "无法获取新轨迹，请检查淘宝绑定与网络"
                            } finally {
                                loadingEvents = false
                            }
                        }
                    }) { Text(if (loadingEvents) "正在获取…" else "获取轨迹") }
                }
                if (events.isEmpty()) Text("本地暂无轨迹", style = MaterialTheme.typography.bodySmall)
                events.forEach { event ->
                    val timestamp = event.happenedAtMillis.takeIf { it > 0 }?.let {
                        EVENT_TIME.format(Instant.ofEpochMilli(it).atZone(ZoneId.of("Asia/Shanghai")))
                    }
                    Text(listOfNotNull(timestamp, event.remark).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }

                if (item.status != ParcelStatuses.IN_STATION || item.isArchived) {
                    HorizontalDivider()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(enabled = !working, onClick = { update("已标回待取") { repository.restorePickup(id) } }) { Text("标回待取") }
                        if (!item.isArchived) TextButton(enabled = !working, onClick = { update("包裹已归档") { repository.archive(id) } }) { Text("归档") }
                        TextButton(enabled = !working, onClick = { deleteConfirm = true }) {
                            Text("删除", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
    if (deleteConfirm) AlertDialog(
        onDismissRequest = { deleteConfirm = false },
        title = { Text("删除这条包裹记录？") },
        dismissButton = { TextButton(onClick = { deleteConfirm = false }) { Text("保留") } },
        confirmButton = {
            TextButton(enabled = !working, onClick = {
                deleteConfirm = false
                update("已删除") { repository.delete(id); onDismiss(); true }
            }) { Text("删除记录") }
        },
    )
}

private val EVENT_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
