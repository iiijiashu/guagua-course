package com.example.npucourse.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.ScheduleProfile
import java.time.LocalDate

internal fun courseGridTitleStyle(fontSize: Float) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold,
    fontSize = (fontSize - 0.5f).sp, lineHeight = (fontSize * 1.4f).sp
)
internal fun courseGridRoomStyle(fontSize: Float) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal,
    fontSize = (fontSize - 1.5f).sp, lineHeight = ((fontSize - 1f) * 1.4f).sp
)
internal fun courseGridSectionStyle(fontSize: Float) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium,
    fontSize = (fontSize - 2f).sp, lineHeight = ((fontSize - 2f) * 1.35f).sp
)
internal fun courseGridSectionLabel(course: Course) =
    if (course.startSection == course.endSection) "第${course.startSection}节"
    else "第${course.startSection}–${course.endSection}节"

internal const val COURSE_GRID_TITLE_LINES = 2
internal const val COURSE_GRID_ROOM_LINES = 2

private val gridWhitespace = Regex("""\s+""")
private val nwpuGridRoomCode = Regex("""(?:教东|教西|教南|教北)\s*[A-Za-z]?\d*\s*[-－–]\s*\d+[A-Za-z]?""")

internal fun courseGridTitle(name: String): String {
    val title = name.trim().replace(gridWhitespace, " ")
    return if (title.codePointCount(0, title.length) <= 4) title
    else title.substring(0, title.offsetByCodePoints(0, 4)) + "…"
}

internal fun courseGridRoom(room: String): String {
    val location = room.trim().replace(gridWhitespace, " ")
    nwpuGridRoomCode.find(location)?.let {
        return it.value.replace(gridWhitespace, "").replace('－', '-').replace('–', '-')
    }
    if ("翱翔体育馆" in location) {
        return when {
            "辅馆" in location || "副馆" in location -> "翱体副馆"
            "主馆" in location -> "翱体主馆"
            else -> "翱翔体馆"
        }
    }
    return location.ifBlank { "地点待定" }
}

/**
 * 课表网格单元格卡片（智能双语紧凑渲染）
 */
@Composable
fun CourseGridCell(
    course: Course,
    isCurrentWeek: Boolean,
    modifier: Modifier = Modifier,
    fontSize: Float = 13f,
    cardAlpha: Float = 0.94f,
    showSectionRange: Boolean = false,
    onClick: () -> Unit
) {
    val cardColor = Color(course.colorHex)
    val containerColor = if (isCurrentWeek) {
        lerp(MaterialTheme.colorScheme.surface, cardColor, 0.23f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.58f)
    }
    val contentColor = MaterialTheme.colorScheme.onSurface.copy(
        alpha = if (isCurrentWeek) 1f else 0.48f
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 1.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(containerColor.copy(alpha = cardAlpha))
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 5.dp)
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .height(2.dp)
                .fillMaxWidth()
                .background(cardColor.copy(alpha = if (isCurrentWeek) 0.82f else 0.3f))
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // 课程标题
            Text(
                text = courseGridTitle(course.name),
                color = contentColor,
                style = courseGridTitleStyle(fontSize),
                fontWeight = if (isCurrentWeek) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = COURSE_GRID_TITLE_LINES,
                overflow = TextOverflow.Ellipsis
            )

            if (showSectionRange) {
                Text(courseGridSectionLabel(course), color = contentColor,
                    style = courseGridSectionStyle(fontSize), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            // 教室位置与非本周标记
            Column {
                if (!isCurrentWeek) {
                    Text("其他周", color = contentColor, fontSize = 9.5.sp)
                }
                Text(
                    text = courseGridRoom(course.room),
                    color = contentColor,
                    style = courseGridRoomStyle(fontSize),
                    maxLines = COURSE_GRID_ROOM_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * 课程详情底部弹出抽屉 (BottomSheet)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseDetailBottomSheet(
    course: Course?,
    scheduleProfile: ScheduleProfile,
    scheduleDate: LocalDate,
    onDismiss: () -> Unit,
    onEdit: (Course) -> Unit,
    onDelete: (Course) -> Unit,
    semester: com.example.npucourse.domain.model.Semester? = null,
    attendance: @Composable () -> Unit = {}
) {
    if (course == null) return

    val sheetState = rememberModalBottomSheetState()
    var showDeleteConfirmation by remember(course.id) { mutableStateOf(false) }
    var showActions by remember(course.id) { mutableStateOf(false) }
    val timeSpan = semester?.let { ScheduleConfig.resolveTime(it, course.startSection, course.endSection,
        course.startTime, course.endTime, scheduleDate)?.durationText } ?: if (course.startTime != null && course.endTime != null) {
        "${course.startTime} - ${course.endTime}"
    } else ScheduleConfig.getCourseTimeSpanText(
        scheduleProfile,
        course.startSection,
        course.endSection,
        scheduleDate
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            // 标题与双语展示
            if (course.isLabBlock) {
                Text("实验课", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
                Spacer(Modifier.height(6.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = course.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Box {
                    IconButton(onClick = { showActions = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "更多课程操作")
                    }
                    DropdownMenu(expanded = showActions, onDismissRequest = { showActions = false }) {
                        val errorColor = MaterialTheme.colorScheme.error
                        DropdownMenuItem(
                            text = { Text("删除这门课全部周次", color = errorColor) },
                            leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = errorColor) },
                            onClick = { showActions = false; showDeleteConfirmation = true }
                        )
                    }
                }
            }
            if (!course.nameEn.isNullOrBlank()) {
                Text(
                    text = course.nameEn,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 属性详情列表
            DetailItem(icon = Icons.Outlined.LocationOn, label = "上课地点", value = course.room)
            DetailItem(icon = Icons.Outlined.Person, label = "授课教师", value = course.teacher)
            DetailItem(
                icon = Icons.Outlined.Schedule,
                label = "节次与时刻",
                value = "周${getDayName(course.weekday)} 第${course.startSection}-${course.endSection}节 ($timeSpan)"
            )
            DetailItem(
                icon = Icons.Outlined.DateRange,
                label = "上课周次",
                value = "第 ${course.startWeek}-${course.endWeek} 周 (${course.weekMode.label})"
            )
            if (course.credit > 0f) {
                DetailItem(icon = Icons.Outlined.Stars, label = "课程学分", value = "${course.credit} 学分")
            }
            if (course.note.isNotBlank()) {
                DetailItem(icon = Icons.Outlined.Notes, label = "备注信息", value = course.note)
            }

            attendance()
            Spacer(modifier = Modifier.height(24.dp))

            Button(onClick = { onEdit(course); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("编辑课程")
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }

    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            title = { Text("删除这门课的全部周次？") },
            text = {
                Text("这会删除“${course.name}”的全部周次。单周调课或停课请使用课程编辑功能。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmation = false
                        onDelete(course)
                        onDismiss()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmation = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun DetailItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(text = label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text = value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
        }
    }
}

private fun getDayName(day: Int): String {
    return listOf("", "一", "二", "三", "四", "五", "六", "日").getOrElse(day) { "$day" }
}
