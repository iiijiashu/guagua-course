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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.academic.GradeItem
import com.example.npucourse.domain.academic.GradeRulePreset
import com.example.npucourse.domain.academic.GradeRules
import com.example.npucourse.domain.academic.NwpuGradeCalculator
import com.example.npucourse.domain.academic.SimulatedCourse
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import java.util.Locale

@Composable
internal fun GradeSimulationPanel(
    baseItems: List<GradeItem>,
    rules: GradeRules,
    termLabel: String?,
    modifier: Modifier = Modifier,
) {
    val simulatedCourses = remember { mutableStateListOf<SimulatedCourse>() }
    var excludedIndices by remember(baseItems) { mutableStateOf(emptySet<Int>()) }
    var courseName by remember { mutableStateOf("") }
    var creditsText by remember { mutableStateOf("2.0") }
    var scoreText by remember { mutableStateOf("90") }
    var courseType by remember(rules) { mutableStateOf(rules.includedCourseTypes.firstOrNull() ?: "必修") }
    var formError by remember { mutableStateOf<String?>(null) }

    val baseline = remember(baseItems, rules) {
        NwpuGradeCalculator.evaluate(baseItems, rules)
    }
    val activeBase = remember(baseItems, excludedIndices) {
        if (excludedIndices.isEmpty()) baseItems
        else baseItems.filterIndexed { index, _ -> index !in excludedIndices }
    }
    val simResult = remember(activeBase, simulatedCourses.toList(), rules) {
        NwpuGradeCalculator.evaluateWithSimulation(activeBase, simulatedCourses.toList(), rules)
    }
    val projected = simResult.projected
    val gpaDelta = baseline.gpa?.let { b -> projected.gpa?.minus(b) } ?: simResult.gpaDelta
    val pctDelta = baseline.weightedPercentage?.let { b -> projected.weightedPercentage?.minus(b) }
        ?: simResult.percentageDelta

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        item("sim-hero") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${termLabel ?: "全部学期"} · 绩点 What-If 模拟",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f),
                        )
                        if (simulatedCourses.isNotEmpty() || excludedIndices.isNotEmpty()) {
                            TextButton(onClick = {
                                simulatedCourses.clear()
                                excludedIndices = emptySet()
                            }) { Text("重置") }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("模拟后 4.1 GPA", style = MaterialTheme.typography.labelSmall)
                            Text(
                                projected.gpa?.let { String.format(Locale.US, "%.3f", it) } ?: "--",
                                style = MaterialTheme.typography.headlineLarge.tabularNumbers,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                buildDeltaLabel("较当前", gpaDelta, 3),
                                style = MaterialTheme.typography.labelSmall.tabularNumbers,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text("加权百分制", style = MaterialTheme.typography.labelSmall)
                            Text(
                                projected.weightedPercentage?.let { String.format(Locale.US, "%.2f", it) } ?: "--",
                                style = MaterialTheme.typography.headlineSmall.tabularNumbers,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                buildDeltaLabel("变化", pctDelta, 2),
                                style = MaterialTheme.typography.labelSmall.tabularNumbers,
                            )
                        }
                        Column {
                            Text("计绩学分", style = MaterialTheme.typography.labelSmall)
                            Text(
                                trimNumber(projected.gpaCredits),
                                style = MaterialTheme.typography.titleLarge.tabularNumbers,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        item("sim-add") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            ) {
                Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Text("添加假设课程", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = courseName,
                        onValueChange = { courseName = it.take(48); formError = null },
                        label = { Text("课程名称") },
                        placeholder = { Text("例如：毕业设计 / 深度学习") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        OutlinedTextField(
                            value = creditsText,
                            onValueChange = { creditsText = it.take(8); formError = null },
                            label = { Text("学分") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = scoreText,
                            onValueChange = { scoreText = it.take(12); formError = null },
                            label = { Text("预计成绩") },
                            placeholder = { Text("92 / A / 优秀") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("课程类别：", style = MaterialTheme.typography.labelMedium)
                        val typeOptions = (listOf("必修", "限选", "选修") + rules.includedCourseTypes).distinct()
                        typeOptions.forEach { kind ->
                            FilterChip(
                                selected = courseType == kind,
                                onClick = { courseType = kind },
                                label = { Text(kind) },
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        listOf("95", "90", "85", "80", "75", "优秀", "良好").forEach { quick ->
                            SuggestionChip(
                                onClick = { scoreText = quick; formError = null },
                                label = { Text(quick) },
                            )
                        }
                    }
                    if (formError != null) {
                        Text(formError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        onClick = {
                            val name = courseName.trim().ifBlank { "模拟课程 ${simulatedCourses.size + 1}" }
                            val credits = creditsText.trim().toDoubleOrNull()
                            if (credits == null || !credits.isFinite() || credits <= 0.0 || credits > 30.0) {
                                formError = "请输入有效学分（大于 0 且不超过 30）"
                                return@Button
                            }
                            if (scoreText.trim().isEmpty()) {
                                formError = "请输入预计成绩（如 90、A-、优秀）"
                                return@Button
                            }
                            simulatedCourses += SimulatedCourse(
                                courseName = name,
                                credits = credits,
                                score = scoreText.trim(),
                                courseType = courseType,
                            )
                            courseName = ""
                            formError = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null)
                        Spacer(Modifier.width(Spacing.xs))
                        Text("加入模拟测算")
                    }
                }
            }
        }

        if (simulatedCourses.isNotEmpty()) {
            item("sim-added-header") {
                Text("已加入的假设课程（${simulatedCourses.size}）", style = MaterialTheme.typography.titleSmall)
            }
            itemsIndexed(simulatedCourses) { index, course ->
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
                        Column(Modifier.weight(1f)) {
                            Text(course.courseName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val excludedNote = if (!countsForRules(course, rules)) " · 当前规则未计入" else ""
                            Text(
                                "${trimNumber(course.credits)} 学分 · 预计 ${course.score} · ${course.courseType.ifBlank { "未设类别" }}$excludedNote",
                                style = MaterialTheme.typography.labelSmall.tabularNumbers,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { simulatedCourses.removeAt(index) }) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "移除")
                        }
                    }
                }
            }
        }

        if (baseItems.isNotEmpty()) {
            item("sim-existing-header") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("现有成绩开关", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "关闭某门已有课程可查看剔除它后的 GPA 影响（仅本地试算，不修改教务数据）。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            itemsIndexed(baseItems) { index, item ->
                val included = index !in excludedIndices
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(item.courseName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val desc = listOfNotNull(
                            item.score.takeIf(String::isNotBlank),
                            item.credits?.let { "${trimNumber(it)}学分" },
                            item.term.takeIf(String::isNotBlank),
                        ).joinToString(" · ")
                        if (desc.isNotBlank()) {
                            Text(desc, style = MaterialTheme.typography.labelSmall.tabularNumbers, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Switch(
                        checked = included,
                        onCheckedChange = { on ->
                            excludedIndices = if (on) excludedIndices - index else excludedIndices + index
                        },
                    )
                }
            }
        }
    }
}

private fun buildDeltaLabel(prefix: String, delta: Double?, decimals: Int): String {
    if (delta == null) return "$prefix --"
    val fmt = "%.${decimals}f"
    val sign = if (delta >= 0) "+" else ""
    return "$prefix $sign${String.format(Locale.US, fmt, delta)}"
}

private fun countsForRules(course: SimulatedCourse, rules: GradeRules): Boolean =
    NwpuGradeCalculator.evaluate(
        listOf(GradeItem(courseName = course.courseName, credits = course.credits, score = course.score, courseType = course.courseType, moduleName = course.moduleName)),
        rules,
    ).gpaCredits > 0.0

private fun trimNumber(value: Double): String =
    String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
