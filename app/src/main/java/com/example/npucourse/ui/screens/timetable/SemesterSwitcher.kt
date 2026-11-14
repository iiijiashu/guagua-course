package com.example.npucourse.ui.screens.timetable

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.Semester
import java.time.Instant
import java.time.LocalDate
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** 顶栏学期名锚点：显示当前学期并提示可点开切换菜单。 */
@Composable
fun SemesterSwitcherAnchor(semesterName: String, weekLabel: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "选择周次或课表", onClick = onClick),
        verticalArrangement = Arrangement.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(weekLabel, modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(20.dp))
        }
        Text(
            text = semesterName,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 学期下拉菜单：列出现有学期（当前项打勾）+ 新建学期入口。 */
@Composable
fun SemesterDropdownMenu(
    expanded: Boolean,
    semesters: List<Semester>,
    activeSemesterId: Long?,
    onDismiss: () -> Unit,
    onSelect: (Long) -> Unit,
    onCreate: () -> Unit,
    onManage: () -> Unit = {},
    onChooseWeek: (() -> Unit)? = null
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (onChooseWeek != null) {
            DropdownMenuItem(text = { Text("选择周次") },
                leadingIcon = { Icon(Icons.Outlined.DateRange, contentDescription = null) },
                onClick = { onDismiss(); onChooseWeek() })
            HorizontalDivider()
        }
        semesters.forEach { semester ->
            DropdownMenuItem(
                text = {
                    Text(
                        text = semester.name + if (semester.isCurrent) " · 生效" else "",
                        fontWeight = if (semester.id == activeSemesterId) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                trailingIcon = {
                    if (semester.id == activeSemesterId) {
                        Icon(Icons.Default.Check, contentDescription = "正在查看")
                    }
                },
                onClick = {
                    onSelect(semester.id)
                    onDismiss()
                }
            )
        }
        HorizontalDivider()
        DropdownMenuItem(text = { Text("管理课表 / 恢复记录") }, onClick = { onManage(); onDismiss() })
        DropdownMenuItem(
            text = { Text("新建课表") },
            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
            onClick = {
                onCreate()
                onDismiss()
            }
        )
    }
}

/** 新建学期对话框：名称、开学日期、总周数、校区作息。确认后立即切换到新学期。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateSemesterDialog(
    onDismiss: () -> Unit,
    onCreate: (name: String, startMillis: Long, totalWeeks: Int, campus: CampusType, profile: ScheduleProfile, schoolId: String, className: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var schoolId by remember { mutableStateOf("nwpu") }
    var className by remember { mutableStateOf("") }
    var startDate by remember { mutableStateOf(LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))) }
    var totalWeeks by remember { mutableIntStateOf(20) }
    var profile by remember(schoolId) {
        mutableStateOf(if (schoolId == "nwpu") ScheduleProfile.CHANG_AN_OFFICIAL_13 else ScheduleProfile.CUSTOM)
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var profileMenuExpanded by remember { mutableStateOf(false) }
    val nameEmpty = name.isBlank()
    val dateText = DateTimeFormatter.ofPattern("yyyy年M月d日").format(startDate)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建独立课表") },
        text = {
            Column(Modifier.heightIn(max = 470.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                com.example.npucourse.ui.screens.importer.SchoolPicker(schoolId, onSelect = { schoolId = it })
                OutlinedTextField(className, { className = it.take(120) }, label = { Text("班级（可选）") }, singleLine = true)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60) },
                    label = { Text("学期名称") },
                    placeholder = { Text("例如：2026-2027学年春季学期") },
                    isError = nameEmpty,
                    supportingText = { if (nameEmpty) Text("请填写学期名称") },
                    singleLine = true
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("第一周周一", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { showDatePicker = true }) {
                        Text(dateText, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("总周数", style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedIconButton(
                            onClick = { if (totalWeeks > 1) totalWeeks-- },
                            // 视觉 32dp 但保住 48dp 最小触控目标
                            modifier = Modifier.size(32.dp, 32.dp).minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "减少周数")
                        }
                        Text(
                            text = "$totalWeeks",
                            modifier = Modifier.padding(horizontal = 14.dp),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        OutlinedIconButton(
                            onClick = { if (totalWeeks < 30) totalWeeks++ },
                            modifier = Modifier.size(32.dp, 32.dp).minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "增加周数")
                        }
                    }
                }
                if (schoolId != "nwpu") {
                    Text("自定义作息（创建后请核对）", style = MaterialTheme.typography.bodyMedium)
                    Text("先使用可编辑的 13 节模板。创建后请打开“作息时间”，按学校实际时刻调整；课前提醒和日历导出会使用这些时刻。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else Box {
                    OutlinedButton(
                        onClick = { profileMenuExpanded = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(profile.displayName, color = MaterialTheme.colorScheme.onSurface)
                    }
                    DropdownMenu(
                        expanded = profileMenuExpanded,
                        onDismissRequest = { profileMenuExpanded = false }
                    ) {
                        ScheduleProfile.entries.forEach { candidate ->
                            DropdownMenuItem(
                                text = { Text(candidate.displayName) },
                                trailingIcon = {
                                    if (candidate == profile) {
                                        Icon(Icons.Default.Check, contentDescription = null)
                                    }
                                },
                                onClick = {
                                    profile = candidate
                                    profileMenuExpanded = false
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !nameEmpty,
                onClick = {
                    val startMillis = startDate
                        .atStartOfDay(ZoneId.systemDefault())
                        .toInstant()
                        .toEpochMilli()
                    onCreate(name, startMillis, totalWeeks, profile.campus, profile, schoolId, className)
                }
            ) { Text("创建并切换") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        properties = DialogProperties(usePlatformDefaultWidth = true)
    )

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = startDate
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        startDate = Instant.ofEpochMilli(millis)
                            .atZone(ZoneOffset.UTC)
                            .toLocalDate()
                            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                    }
                    showDatePicker = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }
}
