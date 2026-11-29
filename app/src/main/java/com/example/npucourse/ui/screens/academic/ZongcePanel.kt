package com.example.npucourse.ui.screens.academic

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.preferences.ZongceStore
import com.example.npucourse.domain.academic.AcademicScoreSource
import com.example.npucourse.domain.academic.BonusStatus
import com.example.npucourse.domain.academic.GradeItem
import com.example.npucourse.domain.academic.ZongceBonusItem
import com.example.npucourse.domain.academic.ZongceCalculator
import com.example.npucourse.domain.academic.ZongceDraft
import com.example.npucourse.domain.academic.ZongcePreset
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.ui.components.StatusBanner
import com.example.npucourse.ui.components.StatusLabel
import com.example.npucourse.ui.components.StatusTone
import com.example.npucourse.ui.components.UiAction
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun ZongcePanel(
    allItems: List<GradeItem>,
    accountKey: String,
    onOpenXgpt: () -> Unit,
    onRefreshIdentity: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val store = remember(context) { ZongceStore(context) }
    val accountRevision by NwpuSession.accountChanges.collectAsState()
    var resetCounter by remember(accountRevision, accountKey) { mutableIntStateOf(0) }
    val initialState = remember(accountRevision, accountKey) {
        if (accountKey.isNotBlank()) {
            store.confirmAccount(accountKey)
        }
        store.revision to store.readForAccount(accountKey)
    }
    var storeRevision by remember(accountRevision, accountKey) { mutableLongStateOf(initialState.first) }
    var draft by remember(accountRevision, accountKey) { mutableStateOf(initialState.second) }
    val reauthPending = accountKey.isBlank() && store.isIdentityRequired()

    var invalidScoreDims by remember(accountRevision, accountKey, resetCounter) { mutableStateOf(emptySet<String>()) }
    var invalidWeightDims by remember(accountRevision, accountKey, resetCounter) { mutableStateOf(emptySet<String>()) }
    var showAddBonus by remember { mutableStateOf(false) }
    var showAddDimension by remember { mutableStateOf(false) }
    var capCategory by remember { mutableStateOf("") }
    var capValueText by remember { mutableStateOf("") }
    var capError by remember { mutableStateOf<String?>(null) }

    fun updateDraft(transform: (ZongceDraft) -> ZongceDraft) {
        if (reauthPending) return
        val next = transform(draft)
        if (store.saveForAccount(accountKey, next, storeRevision)) {
            draft = next
        } else {
            storeRevision = store.revision
            draft = store.readForAccount(accountKey)
        }
    }

    val terms = remember(allItems) {
        allItems.map { it.term }.filter { it.isNotBlank() }.distinct()
    }
    val baseWeights = remember(draft.weights, draft.preset) {
        draft.weights.ifEmpty { ZongceCalculator.defaultWeights(draft.preset) }
    }
    // Feed invalid input state into evaluation without truncating or dropping user keystrokes.
    val evalDraft = remember(draft, baseWeights, invalidScoreDims, invalidWeightDims) {
        if (invalidScoreDims.isEmpty() && invalidWeightDims.isEmpty()) draft
        else {
            val nextWeights = if (invalidWeightDims.isEmpty()) draft.weights else baseWeights.toMutableMap().apply {
                invalidWeightDims.forEach { put(it, -1.0) }
            }
            val nextScores = if (invalidScoreDims.isEmpty()) draft.manualScores else draft.manualScores.toMutableMap().apply {
                invalidScoreDims.forEach { put(it, null) }
            }
            draft.copy(weights = nextWeights, manualScores = nextScores)
        }
    }
    val weightSum = baseWeights.entries.sumOf { (dim, w) -> if (dim in invalidWeightDims) 0.0 else w }
    val weightsValid = invalidWeightDims.isEmpty() && baseWeights.values.all { it in 0.0..100.0 } && abs(weightSum - 100.0) < 0.000001
    val result = remember(evalDraft, allItems) { ZongceCalculator.evaluate(evalDraft, allItems) }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        if (reauthPending) {
            item("zongce-reauth-pending") {
                StatusBanner(
                    StatusTone.Info,
                    "检测到重新登录或账号切换，原账号的综测草稿已安全保留；请刷新教务成绩单确认当前账号后自动恢复对应草稿。",
                    action = UiAction("刷新成绩确认", onRefreshIdentity),
                )
            }
            item("zongce-xgpt-pending") {
                OutlinedButton(onClick = onOpenXgpt, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null)
                    Spacer(Modifier.width(Spacing.xs))
                    Text("去学工平台 (xgpt) 核对")
                }
            }
            return@LazyColumn
        }

        item("zongce-hero") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            draft.preset.label,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f),
                        )
                        if (draft.preset == ZongcePreset.FIVE_EDUCATION) {
                            val gateTone = when (result.moralPassed) {
                                true -> StatusTone.Success
                                false -> StatusTone.Error
                                null -> StatusTone.Info
                            }
                            val gateLabel = when (result.moralPassed) {
                                true -> "德育达标"
                                false -> "德育未达标"
                                null -> "德育待填"
                            }
                            StatusLabel(gateLabel, tone = gateTone)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Column {
                            Text("综测/推免测算总分", style = MaterialTheme.typography.labelSmall)
                            Text(
                                result.total?.let { String.format(Locale.US, "%.2f", it) } ?: "待补全",
                                style = MaterialTheme.typography.headlineLarge.tabularNumbers,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Column {
                            Text("学业基准分", style = MaterialTheme.typography.labelSmall)
                            Text(
                                result.academicScore?.let { String.format(Locale.US, "%.2f", it) } ?: "--",
                                style = MaterialTheme.typography.titleLarge.tabularNumbers,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Column {
                            Text("已认定加分", style = MaterialTheme.typography.labelSmall)
                            Text(
                                "+${formatZcNumber(result.bonusTotal)}",
                                style = MaterialTheme.typography.titleLarge.tabularNumbers,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Text(
                        result.formula,
                        style = MaterialTheme.typography.labelSmall.tabularNumbers,
                    )
                    if (result.notes.isNotEmpty()) {
                        Text(
                            result.notes.joinToString("；"),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }

        item("zongce-disclaimer") {
            StatusBanner(
                StatusTone.Info,
                "依据校学字〔2022〕239号架构；各学院德/体/美/劳权重与保研加分上限不同，此处均为可编辑示例。",
            )
        }

        item("zongce-xgpt") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OutlinedButton(onClick = onOpenXgpt, modifier = Modifier.weight(1f)) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null)
                    Spacer(Modifier.width(Spacing.xs))
                    Text("去学工平台 (xgpt) 核对")
                }
                TextButton(onClick = {
                    store.clearAccount(accountKey)
                    storeRevision = store.revision
                    draft = ZongceDraft()
                    invalidScoreDims = emptySet()
                    invalidWeightDims = emptySet()
                    resetCounter++
                }) {
                    Text("重置草稿")
                }
            }
        }

        item("zongce-presets") {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text("测算模板", style = MaterialTheme.typography.titleSmall)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    ZongcePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = draft.preset == preset,
                            onClick = {
                                invalidWeightDims = emptySet()
                                updateDraft {
                                    it.copy(
                                        preset = preset,
                                        weights = ZongceCalculator.defaultWeights(preset),
                                    )
                                }
                            },
                            label = { Text(preset.label) },
                        )
                    }
                }
                Text("学业分换算口径", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    AcademicScoreSource.entries.forEach { source ->
                        FilterChip(
                            selected = draft.academicSource == source,
                            onClick = { updateDraft { it.copy(academicSource = source) } },
                            label = { Text(source.label) },
                        )
                    }
                }
            }
        }

        if (terms.isNotEmpty()) {
            item("zongce-terms") {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text("参与统计的学期（不选即全部）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        FilterChip(
                            selected = draft.selectedTerms.isEmpty(),
                            onClick = { updateDraft { it.copy(selectedTerms = emptySet(), academicYear = null) } },
                            label = { Text("全部学期") },
                        )
                        terms.forEach { term ->
                            val selected = term in draft.selectedTerms
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    updateDraft { cur ->
                                        val nextTerms = if (selected) cur.selectedTerms - term else cur.selectedTerms + term
                                        cur.copy(selectedTerms = nextTerms, academicYear = null)
                                    }
                                },
                                label = { Text(term) },
                            )
                        }
                    }
                }
            }
        }

        item("zongce-dimensions-header") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("维度分值与权重", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "权重合计：${formatZcNumber(weightSum)}%${if (weightsValid) "" else "（须填写有效权重且合计 100%）"}",
                        style = MaterialTheme.typography.labelSmall.tabularNumbers,
                        color = if (weightsValid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
                if (draft.preset == ZongcePreset.CUSTOM) {
                    TextButton(onClick = { showAddDimension = true }) { Text("新增维度") }
                }
            }
        }

        baseWeights.entries.toList().forEach { (dim, weight) ->
            item("dim-$dim") {
                val isAutoAcademic = dim == "智" || dim == "学业"
                var scoreInput by remember(dim, accountRevision, accountKey, resetCounter) {
                    mutableStateOf(draft.manualScores[dim]?.let(::formatZcEditable).orEmpty())
                }
                var weightInput by remember(dim, draft.preset, accountRevision, accountKey, resetCounter) {
                    mutableStateOf(formatZcEditable(weight))
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                ) {
                    Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                            Text(dim, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if (draft.preset == ZongcePreset.CUSTOM && !isAutoAcademic && baseWeights.size > 1) {
                                TextButton(onClick = {
                                    invalidScoreDims = invalidScoreDims - dim
                                    invalidWeightDims = invalidWeightDims - dim
                                    updateDraft { cur ->
                                        val nextWeights = (cur.weights.ifEmpty { baseWeights }).toMutableMap().apply { remove(dim) }
                                        val nextScores = cur.manualScores.toMutableMap().apply { remove(dim) }
                                        cur.copy(weights = nextWeights, manualScores = nextScores)
                                    }
                                }) { Text("删除") }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            if (isAutoAcademic) {
                                OutlinedTextField(
                                    value = result.academicScore?.let(::formatZcNumber) ?: "暂无成绩",
                                    onValueChange = {},
                                    readOnly = true,
                                    label = { Text("自动学业分") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1.3f),
                                )
                            } else {
                                val scoreInvalid = dim in invalidScoreDims
                                OutlinedTextField(
                                    value = scoreInput,
                                    onValueChange = { raw ->
                                        val capped = raw.take(8)
                                        scoreInput = capped
                                        val trimmed = capped.trim()
                                        if (trimmed.isEmpty()) {
                                            invalidScoreDims = invalidScoreDims - dim
                                            updateDraft { cur ->
                                                val next = cur.manualScores.toMutableMap()
                                                next[dim] = null
                                                cur.copy(manualScores = next)
                                            }
                                        } else {
                                            val parsed = trimmed.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..100.0 }
                                            if (parsed != null) {
                                                invalidScoreDims = invalidScoreDims - dim
                                                updateDraft { cur ->
                                                    val next = cur.manualScores.toMutableMap()
                                                    next[dim] = parsed
                                                    cur.copy(manualScores = next)
                                                }
                                            } else {
                                                invalidScoreDims = invalidScoreDims + dim
                                            }
                                        }
                                    },
                                    label = { Text("分数（空=待补）") },
                                    placeholder = { Text("待补") },
                                    isError = scoreInvalid,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    modifier = Modifier.weight(1.3f),
                                )
                            }
                            val weightInvalid = dim in invalidWeightDims
                            OutlinedTextField(
                                value = weightInput,
                                onValueChange = { raw ->
                                    val capped = raw.take(6)
                                    weightInput = capped
                                    val parsed = capped.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..100.0 }
                                    if (parsed != null) {
                                        invalidWeightDims = invalidWeightDims - dim
                                        updateDraft { cur ->
                                            val updatedWeights = (cur.weights.ifEmpty { baseWeights }).toMutableMap()
                                            updatedWeights[dim] = parsed
                                            cur.copy(weights = updatedWeights)
                                        }
                                    } else {
                                        invalidWeightDims = invalidWeightDims + dim
                                    }
                                },
                                label = { Text("权重 %") },
                                isError = weightInvalid,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        if (draft.preset == ZongcePreset.FIVE_EDUCATION) {
            item("moral-gate") {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("德育门槛：", style = MaterialTheme.typography.labelMedium)
                    FilterChip(
                        selected = draft.moralPassed == null,
                        onClick = { updateDraft { it.copy(moralPassed = null) } },
                        label = { Text("按分数 ≥${formatZcNumber(draft.moralThreshold)}") },
                    )
                    FilterChip(
                        selected = draft.moralPassed == true,
                        onClick = { updateDraft { it.copy(moralPassed = true) } },
                        label = { Text("已合格") },
                    )
                    FilterChip(
                        selected = draft.moralPassed == false,
                        onClick = { updateDraft { it.copy(moralPassed = false) } },
                        label = { Text("未达标") },
                    )
                }
            }
        }

        item("zongce-bonus-header") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("加分项明细（${draft.bonusItems.size}）", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "同组仅取最高分计入；类别可设封顶分。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { showAddBonus = true }) {
                    Icon(Icons.Outlined.Add, contentDescription = null)
                    Text("新增")
                }
            }
        }

        if (draft.bonusItems.isEmpty()) {
            item("zongce-bonus-empty") {
                Text(
                    "暂无加分项；可点击右上角「新增」录入竞赛、科研论文、社会工作等加分，核对“已认定 / 待认定”状态。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(result.bonusContributions.indices.toList(), key = { idx ->
                val item = result.bonusContributions[idx].item
                "bonus-$idx-${item.title}-${item.category}-${item.groupKey}"
            }) { index ->
                val contrib = result.bonusContributions[index]
                val item = contrib.item
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(item.title.ifBlank { "加分项" }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val meta = listOfNotNull(
                                item.category.takeIf(String::isNotBlank)?.let { "类别:$it" },
                                item.groupKey.takeIf(String::isNotBlank)?.let { "组:$it" },
                                "申报 +${formatZcNumber(item.points)}",
                                "计入 +${formatZcNumber(contrib.counted)}（${contrib.reason}）",
                            ).joinToString(" · ")
                            Text(meta, style = MaterialTheme.typography.labelSmall.tabularNumbers, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                            ) {
                                BonusStatus.entries.forEach { st ->
                                    FilterChip(
                                        selected = item.status == st,
                                        onClick = {
                                            updateDraft { cur ->
                                                val list = cur.bonusItems.toMutableList()
                                                if (index in list.indices) list[index] = list[index].copy(status = st)
                                                cur.copy(bonusItems = list)
                                            }
                                        },
                                        label = { Text(st.label) },
                                    )
                                }
                            }
                        }
                        IconButton(onClick = {
                            updateDraft { cur ->
                                val list = cur.bonusItems.toMutableList()
                                if (index in list.indices) list.removeAt(index)
                                cur.copy(bonusItems = list)
                            }
                        }) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除")
                        }
                    }
                }
            }
        }

        item("zongce-caps") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            ) {
                Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text("类别封顶设置", style = MaterialTheme.typography.titleSmall)
                    if (draft.categoryCaps.isNotEmpty()) {
                        draft.categoryCaps.forEach { (cat, cap) ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${cat.ifBlank { "默认类别" }}：上限 ${formatZcNumber(cap)} 分",
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = {
                                    updateDraft { cur ->
                                        val nextCaps = cur.categoryCaps.toMutableMap().apply { remove(cat) }
                                        cur.copy(categoryCaps = nextCaps)
                                    }
                                }) { Text("移除") }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = capCategory,
                            onValueChange = { capCategory = it.take(24); capError = null },
                            label = { Text("类别名") },
                            placeholder = { Text("竞赛/论文") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = capValueText,
                            onValueChange = { capValueText = it.take(6); capError = null },
                            label = { Text("上限分") },
                            isError = capError != null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(0.8f),
                        )
                        TextButton(onClick = {
                            val cap = capValueText.trim().toDoubleOrNull()
                            if (cap == null || !cap.isFinite() || cap < 0.0 || cap > 1000.0) {
                                capError = "请输入 0 到 1000 之间的有限封顶分"
                                return@TextButton
                            }
                            val cat = capCategory.trim()
                            updateDraft { cur ->
                                val nextCaps = cur.categoryCaps.toMutableMap()
                                nextCaps[cat] = cap
                                cur.copy(categoryCaps = nextCaps)
                            }
                            capCategory = ""
                            capValueText = ""
                            capError = null
                        }) { Text("设定") }
                    }
                    capError?.let { msg ->
                        Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }

    if (showAddBonus) {
        AddZongceBonusDialog(
            onDismiss = { showAddBonus = false },
            onConfirm = { bonus ->
                showAddBonus = false
                updateDraft { it.copy(bonusItems = it.bonusItems + bonus) }
            },
        )
    }

    if (showAddDimension) {
        var newDim by remember { mutableStateOf("") }
        var newWeight by remember { mutableStateOf("10") }
        var dimError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showAddDimension = false },
            title = { Text("新增自定义维度") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    OutlinedTextField(
                        value = newDim,
                        onValueChange = { newDim = it.take(16); dimError = null },
                        label = { Text("维度名称") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = newWeight,
                        onValueChange = { newWeight = it.take(6); dimError = null },
                        label = { Text("权重 %") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                    )
                    dimError?.let { msg ->
                        Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val name = newDim.trim()
                    val w = newWeight.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..100.0 }
                    if (name.isEmpty()) {
                        dimError = "请输入维度名称"
                        return@Button
                    }
                    if (w == null) {
                        dimError = "请输入 0 到 100 之间的有效权重"
                        return@Button
                    }
                    updateDraft { cur ->
                        val nextWeights = (cur.weights.ifEmpty { baseWeights }).toMutableMap()
                        nextWeights[name] = w
                        cur.copy(weights = nextWeights)
                    }
                    showAddDimension = false
                }) { Text("添加") }
            },
            dismissButton = { TextButton(onClick = { showAddDimension = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun AddZongceBonusDialog(
    onDismiss: () -> Unit,
    onConfirm: (ZongceBonusItem) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var groupKey by remember { mutableStateOf("") }
    var pointsText by remember { mutableStateOf("2.0") }
    var status by remember { mutableStateOf(BonusStatus.APPROVED) }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加加分项") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(40); err = null },
                    label = { Text("项目名称") },
                    placeholder = { Text("如：数学建模国赛省一") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it.take(20) },
                    label = { Text("类别（用于封顶，可选）") },
                    placeholder = { Text("如：学科竞赛") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = groupKey,
                    onValueChange = { groupKey = it.take(20) },
                    label = { Text("互斥组名（同组取最高，可选）") },
                    placeholder = { Text("如：美赛同项") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = pointsText,
                    onValueChange = { pointsText = it.take(6); err = null },
                    label = { Text("申报加分") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    BonusStatus.entries.forEach { st ->
                        FilterChip(
                            selected = status == st,
                            onClick = { status = st },
                            label = { Text(st.label) },
                        )
                    }
                }
                if (err != null) {
                    Text(err!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val pts = pointsText.trim().toDoubleOrNull()
                if (title.trim().isEmpty()) {
                    err = "请填写项目名称"
                    return@Button
                }
                if (pts == null || !pts.isFinite() || pts < 0.0 || pts > 1000.0) {
                    err = "请输入 0 到 1000 之间的有效加分"
                    return@Button
                }
                onConfirm(ZongceBonusItem(title.trim(), category.trim(), groupKey.trim(), pts, status))
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun formatZcEditable(value: Double): String =
    if (!value.isFinite()) "" else java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

private fun formatZcNumber(value: Double): String =
    if (!value.isFinite()) "" else String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
