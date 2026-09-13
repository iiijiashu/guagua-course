package com.example.npucourse.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.model.ScheduleProfile

@Composable
internal fun CampusScheduleDialog(
    selected: ScheduleProfile,
    onSelect: (ScheduleProfile) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择校区与作息标准") },
        text = {
            Column {
                ScheduleProfile.entries.forEach { profile ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(profile) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selected == profile, onClick = null)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(profile.displayName)
                            if (profile == ScheduleProfile.CUSTOM) {
                                Text("当前以官方 13 节模板为初始值")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
internal fun ProfileChangeBlockedDialog(
    incompatibleItemCount: Int,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("无法切换到 12 节作息") },
        text = {
            Text("当前学期有 $incompatibleItemCount 门课程或单次调课使用第 13 节。请先调整这些安排，再切换作息，避免课程和提醒静默消失。")
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } }
    )
}
