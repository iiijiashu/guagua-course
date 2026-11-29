package com.example.npucourse.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.example.npucourse.R
import com.example.npucourse.domain.mascot.MascotState
import com.example.npucourse.ui.theme.Spacing

@Composable
internal fun MascotArtwork(state: MascotState, animate: Boolean, modifier: Modifier = Modifier) {
    val resource = when (state) {
        MascotState.STUDYING, MascotState.PREPARING -> R.drawable.guagua_study
        MascotState.SLEEPING -> R.drawable.guagua_sleep
        else -> R.drawable.guagua_relax
    }
    if (animate) {
        Crossfade(resource, animationSpec = tween(220), label = "立绘切换", modifier = modifier) { MascotArt(it) }
    } else {
        Box(modifier) { MascotArt(resource) }
    }
}

@Composable
private fun MascotArt(resource: Int) {
    Image(painterResource(resource), contentDescription = null, contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize().padding(top = Spacing.sm, end = Spacing.xs))
}
