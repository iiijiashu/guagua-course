package com.example.npucourse.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.npucourse.R
import com.example.npucourse.domain.mascot.MascotBriefing
import com.example.npucourse.domain.mascot.MascotState

@Composable
fun MascotHeader(briefing: MascotBriefing, animate: Boolean = true, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 132.dp).padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 16.dp)) {
                Text(briefing.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Spacer(Modifier.height(8.dp))
                Text(briefing.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            val resource = when (briefing.state) {
                MascotState.STUDYING, MascotState.PREPARING -> R.drawable.guagua_study
                MascotState.SLEEPING -> R.drawable.guagua_sleep
                else -> R.drawable.guagua_relax
            }
            // Artwork transitions happen only on image changes, never on minute ticks.
            if (animate) {
                Crossfade(resource, animationSpec = tween(220), label = "立绘切换", modifier = Modifier.size(132.dp)) { MascotArt(it) }
            } else {
                Box(Modifier.size(132.dp)) { MascotArt(resource) }
            }
        }
    }
}

@Composable
private fun MascotArt(resource: Int) {
    Image(painterResource(resource), contentDescription = null, contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize().padding(top = 6.dp, end = 4.dp))
}
