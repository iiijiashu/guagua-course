package com.example.npucourse.ui.screens.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.SectionTime
import com.example.npucourse.domain.model.Semester
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun CustomScheduleDialog(semester: Semester, onDismiss: () -> Unit, onSave: suspend (List<SectionTime>) -> Unit) {
    var clock by remember(semester.id) { mutableStateOf(ScheduleConfig.getSchedule(semester)) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("${semester.name} · 作息时间") },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("按学校作息填写每节的时刻。所有跟随作息的课程和提醒会同步调整，单门课程的独立时间保持不变。",
                    style = MaterialTheme.typography.bodySmall)
                clock.forEachIndexed { index, section ->
                    Text("第 ${index + 1} 节", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(section.startTime, { text -> clock = clock.toMutableList().also { it[index] = section.copy(startTime = text.take(5)) } },
                            label = { Text("开始 HH:mm") }, singleLine = true, enabled = !saving, modifier = Modifier.weight(1f))
                        OutlinedTextField(section.endTime, { text -> clock = clock.toMutableList().also { it[index] = section.copy(endTime = text.take(5)) } },
                            label = { Text("结束 HH:mm") }, singleLine = true, enabled = !saving, modifier = Modifier.weight(1f))
                    }
                }
                Row {
                    TextButton(onClick = { clock = clock + SectionTime(clock.size + 1, "", "") }, enabled = clock.size < 24 && !saving) { Text("增加一节") }
                    TextButton(onClick = { clock = clock.dropLast(1) }, enabled = clock.size > 1 && !saving) { Text("减少一节") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !saving, onClick = {
                val validation = ScheduleConfig.validateCustomSchedule(clock)
                if (validation != null) error = validation else {
                    saving = true
                    scope.launch {
                        try { onSave(clock); onDismiss() }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { error = if (failure is IllegalArgumentException) failure.message else "保存失败，请重试" }
                        finally { saving = false }
                    }
                }
            }) { Text(if (saving) "保存中" else "保存作息") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text("取消") } }
    )
}
