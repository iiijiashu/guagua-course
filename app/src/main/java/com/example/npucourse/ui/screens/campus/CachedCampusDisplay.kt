package com.example.npucourse.ui.screens.campus

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.preferences.BookingDisplay
import com.example.npucourse.data.preferences.CampusListDisplay
import com.example.npucourse.data.preferences.CampusSnapshot
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val BOOKING_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))

@Composable
internal fun CachedCampusDisplay(snapshot: CampusSnapshot<CampusListDisplay>?) {
    if (snapshot == null) return
    CachedCampusLines(snapshot.label, snapshot.data.directory.joinToString(" · "), snapshot.data.rows)
}

@Composable
internal fun CachedBookingDisplay(snapshot: CampusSnapshot<List<BookingDisplay>>?, directory: CampusSnapshot<List<String>>?) {
    val label = snapshot?.label ?: directory?.label ?: return
    val now = System.currentTimeMillis()
    CachedCampusLines(label, directory?.data.orEmpty().joinToString(" · "),
        snapshot?.data.orEmpty().filter { it.end > now }.map { "${it.room} · ${BOOKING_TIME.format(Instant.ofEpochMilli(it.begin))}" })
}

@Composable
private fun CachedCampusLines(label: String, directory: String, rows: List<String>) {
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text("$label · 本地快照", style = MaterialTheme.typography.labelMedium)
            if (directory.isNotBlank()) Text(directory, style = MaterialTheme.typography.bodySmall)
            rows.take(5).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
