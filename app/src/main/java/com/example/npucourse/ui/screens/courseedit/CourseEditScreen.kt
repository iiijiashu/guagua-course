package com.example.npucourse.ui.screens.courseedit

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.model.CourseColorPalette
import com.example.npucourse.domain.model.WeekMode
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseEditScreen(
    viewModel: CourseEditViewModel,
    onBack: () -> Unit,
    onSaved: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    // 保存成功后页面会立刻退出，什么都不说用户只能靠"课表上多了一格"自己推断
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(state.isSaved) {
        if (state.isSaved) {
            viewModel.consumeSaved()
            android.widget.Toast
                .makeText(context, "课程已保存", android.widget.Toast.LENGTH_SHORT)
                .show()
            onSaved()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (state.courseId == 0L) "添加课程" else "编辑课程") },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !state.isSaving) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        when {
            state.isLoading -> LoadingEditor(Modifier.padding(padding))
            !state.canEdit -> UnavailableEditor(
                message = state.errorMessage ?: "无法读取课程",
                modifier = Modifier.padding(padding)
            )
            else -> CourseEditForm(
                state = state,
                onIntent = viewModel::onIntent,
                modifier = Modifier.padding(padding)
            )
        }
    }
}

@Composable
private fun LoadingEditor(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator()
        androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
        Text(
            "正在准备编辑器…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun UnavailableEditor(message: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("无法编辑这门课程", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            message,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun CourseEditForm(
    state: CourseEditUiState,
    onIntent: (CourseEditIntent) -> Unit,
    modifier: Modifier = Modifier
) {
    // 保存按钮在列表最底部，而校验错误横幅是第 0 项：
    // 不自动滚回顶部的话，用户点"保存"屏幕毫无反应，会以为按钮坏了。
    val listState = rememberLazyListState()
    LaunchedEffect(state.errorMessage) {
        if (state.errorMessage != null) listState.animateScrollToItem(0)
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(16.dp)
    ) {
        if (state.errorMessage != null) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = state.errorMessage,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        item { EditorTextField("课程名称", state.name, CourseField.NAME, onIntent) }
        item { EditorTextField("英文名称（可选）", state.nameEn, CourseField.NAME_EN, onIntent) }
        item { CourseColorEditor(state.colorHex, enabled = !state.isSaving, onColor = { onIntent(CourseEditIntent.ChangeColor(it)) }) }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EditorTextField("教师", state.teacher, CourseField.TEACHER, onIntent, Modifier.weight(1f))
                EditorTextField("教室", state.room, CourseField.ROOM, onIntent, Modifier.weight(1f))
            }
        }

        item {
            Text("星期", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WEEKDAY_LABELS.forEachIndexed { index, label ->
                    FilterChip(
                        selected = state.weekday == index + 1,
                        onClick = { onIntent(CourseEditIntent.ChangeWeekday(index + 1)) },
                        label = { Text(label) }
                    )
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EditorNumberField("开始节", state.startSection, CourseField.START_SECTION, onIntent, Modifier.weight(1f))
                EditorNumberField("结束节", state.endSection, CourseField.END_SECTION, onIntent, Modifier.weight(1f))
            }
        }

        item {
            Text("具体上课时间", style = MaterialTheme.typography.labelLarge)
            Text("留空时跟随学期作息；填写后按此时间显示和提醒。节次用于课表网格位置。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EditorTextField("开始 HH:mm", state.startTime, CourseField.START_TIME, onIntent, Modifier.weight(1f))
                EditorTextField("结束 HH:mm", state.endTime, CourseField.END_TIME, onIntent, Modifier.weight(1f))
            }
        }

        if (state.courseId > 0) item {
            Text("安排修改范围", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.example.npucourse.domain.schedule.CourseEditScope.entries.forEach { scope ->
                    FilterChip(selected = state.scope == scope,
                        onClick = { onIntent(CourseEditIntent.ChangeScope(scope)) }, label = { Text(scope.label) })
                }
            }
            if (state.scope != com.example.npucourse.domain.schedule.CourseEditScope.ALL) {
                EditorNumberField("从第几周开始 / 本次周次", state.editWeek, CourseField.EDIT_WEEK, onIntent)
                Text("范围用于星期、节次、具体时间与教室；名称、教师和备注对整门课生效。",
                    style = MaterialTheme.typography.bodySmall)
            }
            Text("保存会替换所选范围内已有的调课安排。", style = MaterialTheme.typography.bodySmall)
        }

        item {
            Text("重复方式", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WeekMode.entries.forEach { mode ->
                    FilterChip(
                        selected = state.weekMode == mode,
                        onClick = { onIntent(CourseEditIntent.ChangeWeekMode(mode)) },
                        label = { Text(mode.label) }
                    )
                }
            }
        }

        if (state.weekMode == WeekMode.CUSTOM) {
            item {
                EditorTextField(
                    label = "自定义周次",
                    value = state.customWeeks,
                    field = CourseField.CUSTOM_WEEKS,
                    onIntent = onIntent,
                    supportingText = "例如：1-4, 7-10, 14"
                )
            }
        } else {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    EditorNumberField("开始周", state.startWeek, CourseField.START_WEEK, onIntent, Modifier.weight(1f))
                    EditorNumberField("结束周", state.endWeek, CourseField.END_WEEK, onIntent, Modifier.weight(1f))
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("实验课", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "在课程详情中标记为实验课",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.isLabBlock,
                    onCheckedChange = { onIntent(CourseEditIntent.ChangeLabBlock(it)) }
                )
            }
        }

        item {
            EditorTextField(
                label = "学分（可选）",
                value = state.credit,
                field = CourseField.CREDIT,
                onIntent = onIntent,
                keyboardType = KeyboardType.Decimal
            )
        }
        item {
            EditorTextField(
                label = "备注（可选）",
                value = state.note,
                field = CourseField.NOTE,
                onIntent = onIntent,
                singleLine = false
            )
        }
        item {
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = { onIntent(CourseEditIntent.Save) },
                enabled = !state.isSaving,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (state.isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("保存中")
                } else {
                    Text("保存课程")
                }
            }
        }
    }
}

@Composable
private fun EditorNumberField(
    label: String,
    value: String,
    field: CourseField,
    onIntent: (CourseEditIntent) -> Unit,
    modifier: Modifier = Modifier
) = EditorTextField(
    label = label,
    value = value,
    field = field,
    onIntent = onIntent,
    modifier = modifier,
    keyboardType = KeyboardType.Number
)

@Composable
private fun EditorTextField(
    label: String,
    value: String,
    field: CourseField,
    onIntent: (CourseEditIntent) -> Unit,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    supportingText: String? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onIntent(CourseEditIntent.ChangeText(field, it)) },
        label = { Text(label) },
        supportingText = if (supportingText == null) null else {
            { Text(supportingText) }
        },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = modifier.fillMaxWidth()
    )
}

private val WEEKDAY_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

private val COURSE_PALETTE_LABELS = listOf("天空蓝", "湖水青", "薄荷绿", "薰衣紫", "樱花粉", "蜜桃橙", "珊瑚红", "雾霭灰")

@Composable
private fun CourseColorEditor(colorHex: Long, enabled: Boolean, onColor: (Long) -> Unit) {
    val palette = COURSE_PALETTE_LABELS.zip(CourseColorPalette.colors)
    var hexText by rememberSaveable(colorHex) {
        mutableStateOf(String.format(Locale.ROOT, "%06X", colorHex and 0xFFFFFFL))
    }
    val normalized = hexText.trim().removePrefix("#")
    val valid = Regex("[0-9A-Fa-f]{6}").matches(normalized)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val selectedName = palette.firstOrNull { it.second == colorHex }?.first ?: "自定义颜色"
        Text("课程颜色 · $selectedName", style = MaterialTheme.typography.titleSmall)
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            palette.forEach { (name, color) ->
                val selected = colorHex == color
                val swatch = lerp(MaterialTheme.colorScheme.surface, Color(color), 0.48f)
                Column(
                    modifier = Modifier
                        .widthIn(min = 64.dp)
                        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = { onColor(color) })
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(Modifier.size(32.dp)
                        .background(swatch, CircleShape)
                        .border(if (selected) 3.dp else 1.dp,
                            if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant, CircleShape))
                    Text(name, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = hexText,
                onValueChange = { hexText = it.uppercase(Locale.ROOT).take(7) },
                label = { Text("自定义 HEX") },
                placeholder = { Text("3D5AFE") },
                supportingText = { Text(if (valid) "点应用后，再保存课程" else "请输入六位 HEX，例如 3D5AFE") },
                isError = !valid,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = { if (valid) onColor(0xFF000000L or normalized.toLong(16)) },
                enabled = enabled && valid,
                modifier = Modifier.heightIn(min = 48.dp)) { Text("应用") }
        }
    }
}
