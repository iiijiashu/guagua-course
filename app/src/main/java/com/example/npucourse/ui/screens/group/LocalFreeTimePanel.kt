package com.example.npucourse.ui.screens.group

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.group.LocalFreeTimeCodec
import com.example.npucourse.domain.group.LocalWeekAvailability
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.SectionTime
import com.example.npucourse.domain.model.Semester
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun LocalFreeTimePanel(viewModel: GroupFreeTimeViewModel, onOpenRooms: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("同学") }
    var input by remember { mutableStateOf("") }
    var own by remember { mutableStateOf<Pair<Semester, LocalWeekAvailability>?>(null) }
    var others by remember { mutableStateOf<List<LocalWeekAvailability>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    fun load(action: (Pair<Semester, LocalWeekAvailability>) -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val result = viewModel.localWeek(name.trim())
                own = result
                others = others.filter { it.monday == result.second.monday }
                action(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: IllegalArgumentException) {
                error = failure.message ?: "请检查昵称与课表"
            } catch (_: Exception) {
                error = "本地课表读取失败，请稍后重试"
            } finally { busy = false }
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起离线互比" else "离线口令互比") }
            if (expanded) {
                Text("共享本周忙闲与昵称。复制同学的口令即可在本机比对。", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(name, { name = it.take(20) }, label = { Text("分享昵称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                TextButton(enabled = !busy && name.isNotBlank(), onClick = {
                    load { (_, week) ->
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, LocalFreeTimeCodec.encode(week))
                        runCatching { context.startActivity(Intent.createChooser(send, "分享本周忙闲口令")) }
                            .onFailure { error = "无法打开分享菜单" }
                    }
                }) { Text("分享本周口令") }
                OutlinedTextField(input, { input = it.take(460) }, modifier = Modifier.fillMaxWidth(), maxLines = 3,
                    label = { Text("粘贴同学的口令") })
                TextButton(enabled = !busy && input.isNotBlank() && others.size < 4, onClick = {
                    val incoming = LocalFreeTimeCodec.decode(input)
                    if (incoming == null) error = "口令无效，请粘贴完整文本"
                    else load { (_, week) ->
                        if (incoming.monday != week.monday) error = "口令属于 ${incoming.monday} 起的一周，请分享本周口令"
                        else { others = (others + incoming).distinct(); input = "" }
                    }
                }) { Text("加入比对") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                val current = own
                if (current != null && others.isNotEmpty()) {
                    others.forEach { participant ->
                        Row {
                            Text(participant.name, Modifier.weight(1f))
                            TextButton(onClick = { others = others - participant }) { Text("移除") }
                        }
                    }
                    val weeks = listOf(current.second) + others
                    Text("${current.second.monday} 起 · ${weeks.size} 人共同空闲", style = MaterialTheme.typography.titleSmall)
                    for (day in 0..6) {
                        val date = current.second.monday.plusDays(day.toLong())
                        val sections = ScheduleConfig.getSchedule(current.first, date).filter { section ->
                            LocalFreeTimeCodec.isFree(weeks, day, section.startMinutes, section.endMinutes)
                        }
                        Text("${date.monthValue}/${date.dayOfMonth} · ${sectionSummary(sections)}", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onOpenRooms) { Text("去约研修间") }
                }
            }
        }
    }
}

private fun sectionSummary(sections: List<SectionTime>): String =
    sections.joinToString("、") { it.section.toString() }.ifBlank { "暂无共同空闲节次" }

internal fun mondayOf(date: LocalDate): LocalDate = date.minusDays(date.dayOfWeek.value - 1L)
