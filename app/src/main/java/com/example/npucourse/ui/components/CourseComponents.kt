package com.example.npucourse.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig

/**
 * 课表网格单元格卡片（智能双语紧凑渲染）
 */
@Composable
fun CourseGridCell(
    course: Course,
    isCurrentWeek: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val cardColor = Color(course.colorHex)
    val containerColor = if (isCurrentWeek) {
        cardColor.copy(alpha = 0.88f)
    } else {
        cardColor.copy(alpha = 0.28f) // 非本周课程半透明折叠显示
    }
    val contentColor = if (isCurrentWeek) Color.White else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(1.5.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(containerColor)
            .clickable(onClick = onClick)
            .padding(4.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 课程标题
            Text(
                text = course.displayShortTitle,
                color = contentColor,
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
                fontWeight = if (isCurrentWeek) FontWeight.Bold else FontWeight.Normal,
                maxLines = if (course.sectionCount > 2) 4 else 2,
                overflow = TextOverflow.Ellipsis
            )

            // 教室位置与非本周标记
            Column {
                if (!isCurrentWeek) {
                    Text(
                        text = "[非本周]",
                        color = contentColor,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Text(
                    text = "@${course.room}",
                    color = contentColor,
                    fontSize = 10.sp,
                    maxLines = 1,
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
    campus: CampusType,
    onDismiss: () -> Unit,
    onEdit: (Course) -> Unit,
    onDelete: (Course) -> Unit
) {
    if (course == null) return

    val sheetState = rememberModalBottomSheetState()
    val timeSpan = ScheduleConfig.getCourseTimeSpanText(campus, course.startSection, course.endSection)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            // 标题与双语展示
            Text(
                text = course.name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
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

            Spacer(modifier = Modifier.height(24.dp))

            // 操作按钮 (编辑 / 删除)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = { onDelete(course); onDismiss() },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("删除课程")
                }
                Button(
                    onClick = { onEdit(course); onDismiss() },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("编辑课程")
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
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
