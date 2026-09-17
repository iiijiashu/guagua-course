package com.example.npucourse.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.scheduler.AlarmDeliveryMode
import com.example.npucourse.notification.ReminderReconcileFailure
import com.example.npucourse.notification.ReminderReconcileOutcome
import com.example.npucourse.notification.ReminderReconcileState
import com.example.npucourse.notification.ReminderReconcileTrigger
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ReminderStatusCard(state: ReminderReconcileState) {
    val hasFailure = state.outcome == ReminderReconcileOutcome.PARTIAL_FAILURE ||
        state.outcome == ReminderReconcileOutcome.FAILURE ||
        !state.statusPersisted
    val accent = if (hasFailure) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    val windowText = state.windowStartMillis?.let { start ->
        state.windowEndMillis?.let { end ->
            "${formatTimestamp(start, WINDOW_FORMATTER)} → " +
                formatTimestamp(end, WINDOW_FORMATTER)
        }
    }
    val lastAttemptText = state.lastAttemptMillis?.let {
        formatTimestamp(it, TIME_FORMATTER)
    }
    val lastReportText = state.lastReportMillis?.let {
        formatTimestamp(it, TIME_FORMATTER)
    }
    val isStalePlan = state.lastReportMillis != null &&
        state.lastReportMillis != state.lastAttemptMillis

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Schedule, contentDescription = null, tint = accent)
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "提醒调度状态",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = statusHeadline(state),
                color = accent,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            if (state.lastReportMillis != null) {
                Text(
                    text = if (isStalePlan) {
                        "上次有效计划：${state.scheduledCount}/${state.plannedCount} 个提醒 · " +
                            deliveryLabel(state.deliveryMode)
                    } else {
                        "未来 48 小时：${state.scheduledCount}/${state.plannedCount} 个提醒 · " +
                            deliveryLabel(state.deliveryMode)
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = if (state.remindersEnabled) {
                        if (isStalePlan) {
                            "上次有效计划的午夜续排：${if (state.rolloverScheduled) "正常" else "异常"}"
                        } else {
                            "午夜自动续排：${if (state.rolloverScheduled) "正常" else "异常"}"
                        }
                    } else {
                        "课程提醒已关闭"
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                if (windowText != null) {
                    Text(
                        text = if (isStalePlan) {
                            "上次有效滚动窗口：$windowText"
                        } else {
                            "当前滚动窗口：$windowText"
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (state.problemCount > 0) {
                    Text(
                        text = "发现 ${state.problemCount} 个课程数据、系统调度或状态保存问题",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            if (lastAttemptText != null) {
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = "最近重算：$lastAttemptText · ${triggerLabel(state.lastTrigger)}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            if (lastReportText != null && isStalePlan) {
                Text(
                    text = "上次有效计划生成于：$lastReportText",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            if (state.lastSuccessMillis != null || state.lastFailureMillis != null) {
                Text(
                    text = "最近成功：${formatOptionalTimestamp(state.lastSuccessMillis)} · " +
                        "最近失败：${formatOptionalTimestamp(state.lastFailureMillis)}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

private fun statusHeadline(state: ReminderReconcileState): String = when {
    !state.statusPersisted -> "本次调度状态未能持久保存"
    state.failure == ReminderReconcileFailure.REGISTRY_CANCEL_FAILED ->
        "最近一次关闭提醒未能完整清理系统计划"
    state.failure == ReminderReconcileFailure.SCHEDULING_FAILED ->
        "最近一次重算失败，上一次有效计划会尽量保留"
    !state.hasCurrentSemester -> "等待当前学期与课程数据"
    state.outcome == ReminderReconcileOutcome.WAITING -> "正在准备提醒计划"
    state.outcome == ReminderReconcileOutcome.PARTIAL_FAILURE -> "最近一次重算部分失败"
    state.outcome == ReminderReconcileOutcome.FAILURE -> "最近一次重算失败"
    else -> "最近一次重算成功"
}

private fun deliveryLabel(mode: AlarmDeliveryMode): String = when (mode) {
    AlarmDeliveryMode.EXACT -> "精准模式"
    AlarmDeliveryMode.INEXACT -> "省电兼容模式"
    AlarmDeliveryMode.PRESERVED_UNKNOWN -> "保留上次计划（模式待确认）"
    AlarmDeliveryMode.NONE -> "当前无需注册"
}

private fun triggerLabel(trigger: ReminderReconcileTrigger): String = when (trigger) {
    ReminderReconcileTrigger.APP_DATA_CHANGE -> "课程或设置变化"
    ReminderReconcileTrigger.COURSE_ALARM -> "课程提醒触发"
    ReminderReconcileTrigger.MIDNIGHT_ROLLOVER -> "午夜自动续排"
    ReminderReconcileTrigger.BOOT -> "设备开机"
    ReminderReconcileTrigger.CLOCK_CHANGE -> "系统时间变化"
    ReminderReconcileTrigger.TIMEZONE_CHANGE -> "时区变化"
    ReminderReconcileTrigger.DATE_CHANGE -> "日期变化"
    ReminderReconcileTrigger.EXACT_PERMISSION_CHANGE -> "精准提醒权限变化"
    ReminderReconcileTrigger.PERIODIC_PATROL -> "后台定时巡检"
}

private fun formatOptionalTimestamp(timestamp: Long?): String =
    timestamp?.let { formatTimestamp(it, TIME_FORMATTER) } ?: "无"

private fun formatTimestamp(timestamp: Long, formatter: DateTimeFormatter): String =
    Instant.ofEpochMilli(timestamp)
        .atZone(ZoneId.systemDefault())
        .format(formatter)

private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
private val WINDOW_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
