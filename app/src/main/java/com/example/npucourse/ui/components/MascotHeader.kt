package com.example.npucourse.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.npucourse.R
import java.util.Calendar

/** A quiet daily briefing with the approved Guagua character art. */
@Composable
fun MascotHeader(
    coursesTodayCount: Int,
    nextCourseRoom: String?,
    modifier: Modifier = Modifier
) {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val greeting = when (hour) {
        in 6..8 -> "早上好，今天也慢慢来"
        in 9..11 -> "上午好，专心上课吧"
        in 12..13 -> "中午好，先好好吃饭"
        in 14..17 -> "下午好，继续保持节奏"
        in 18..22 -> "晚上好，记得留点时间休息"
        else -> "夜深啦，明天再继续"
    }

    val subMessage = if (coursesTodayCount == 0) {
        "今天没有课，时间可以留给自己。"
    } else if (nextCourseRoom != null) {
        "下一节在 $nextCourseRoom，别忘了提前出发。"
    } else {
        "今天有 $coursesTodayCount 门课，按自己的节奏来。"
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.48f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 104.dp)
                .padding(start = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 0.dp, top = 16.dp, end = 8.dp, bottom = 16.dp)
            ) {
                Text(
                    text = greeting,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = subMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2
                )
            }

            Image(
                painter = painterResource(R.drawable.guagua_mascot_bust),
                contentDescription = "瓜瓜酱",
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier
                    .align(Alignment.Bottom)
                    .size(width = 112.dp, height = 108.dp)
                    .clip(RoundedCornerShape(topStart = 18.dp, bottomEnd = 20.dp))
            )
        }
    }
}
