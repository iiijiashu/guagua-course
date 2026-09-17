package com.example.npucourse.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.migration.LegacyAlarmCleanupOutcome
import com.example.npucourse.data.migration.LegacySettingsMigrationOutcome
import com.example.npucourse.data.migration.LegacyUpgradeStatus
import com.example.npucourse.data.migration.LegacyV3MigrationOutcome

@Composable
internal fun LegacyMigrationStatusCard(status: LegacyUpgradeStatus) {
    val isFailure = status.database.outcome in setOf(
        LegacyV3MigrationOutcome.UNSUPPORTED_SCHEMA,
        LegacyV3MigrationOutcome.FAILED,
        LegacyV3MigrationOutcome.TARGET_NOT_EMPTY
    ) || status.settings.outcome in setOf(
        LegacySettingsMigrationOutcome.FAILED
    ) || status.alarms.outcome in setOf(
        LegacyAlarmCleanupOutcome.PARTIAL_FAILURE,
        LegacyAlarmCleanupOutcome.SERVICE_UNAVAILABLE
    )
    if (!isFailure) return
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isFailure) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("旧版 2.0.1 升级状态", style = MaterialTheme.typography.titleSmall)
            StatusLine("课表数据库", databaseMessage(status))
            StatusLine("偏好设置", settingsMessage(status))
            StatusLine("遗留闹钟", alarmMessage(status))
            listOf(status.database.detail, status.settings.detail, status.alarms.detail)
                .filterNotNull()
                .forEach { detail ->
                    Text(detail, style = MaterialTheme.typography.labelSmall)
                }
        }
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
    Text("$label：$value", style = MaterialTheme.typography.bodySmall)
}

private fun databaseMessage(status: LegacyUpgradeStatus): String = when (status.database.outcome) {
    LegacyV3MigrationOutcome.CHECKING -> "检查中"
    LegacyV3MigrationOutcome.NOT_PRESENT -> "未发现旧库"
    LegacyV3MigrationOutcome.ALREADY_COMPLETED -> "已完成"
    LegacyV3MigrationOutcome.IMPORTED ->
        "已保留 ${status.database.importedSemesters} 个学期、${status.database.importedCourses} 门课程"
    LegacyV3MigrationOutcome.TARGET_NOT_EMPTY -> "新版已有数据，未自动合并"
    LegacyV3MigrationOutcome.UNSUPPORTED_SCHEMA -> "结构不受支持"
    LegacyV3MigrationOutcome.FAILED -> "失败，旧库未修改"
}

private fun settingsMessage(status: LegacyUpgradeStatus): String = when (status.settings.outcome) {
    LegacySettingsMigrationOutcome.CHECKING -> "检查中"
    LegacySettingsMigrationOutcome.NOT_PRESENT -> "未发现旧设置"
    LegacySettingsMigrationOutcome.ALREADY_COMPLETED -> "已完成"
    LegacySettingsMigrationOutcome.IMPORTED -> "兼容设置已迁移"
    LegacySettingsMigrationOutcome.FAILED -> "读取失败，旧设置未修改"
}

private fun alarmMessage(status: LegacyUpgradeStatus): String = when (status.alarms.outcome) {
    LegacyAlarmCleanupOutcome.CHECKING -> "检查中"
    LegacyAlarmCleanupOutcome.NOT_PRESENT -> "未发现遗留注册表"
    LegacyAlarmCleanupOutcome.CLEANED ->
        "已取消 ${status.alarms.cancelledCount} 个，确认不存在 ${status.alarms.alreadyAbsentCount} 个"
    LegacyAlarmCleanupOutcome.PARTIAL_FAILURE -> "仍有 ${status.alarms.remainingCount} 个待重试"
    LegacyAlarmCleanupOutcome.SERVICE_UNAVAILABLE -> "系统服务暂不可用"
}
