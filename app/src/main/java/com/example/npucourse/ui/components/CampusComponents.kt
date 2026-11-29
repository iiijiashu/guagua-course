package com.example.npucourse.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.campus.CampusChannelState
import com.example.npucourse.ui.theme.LocalSemanticColors
import com.example.npucourse.ui.theme.SemanticColor
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers

internal enum class StatusTone { Success, Warning, Info, Error }

internal enum class NoticeKind(val tone: StatusTone) {
    SUCCESS(StatusTone.Success), PENDING(StatusTone.Info), ERROR(StatusTone.Error)
}

internal fun CampusChannelState.issueTone(): StatusTone? = when (this) {
    CampusChannelState.Verify, CampusChannelState.SeparateLogin, CampusChannelState.SelectDorm -> StatusTone.Warning
    CampusChannelState.Unavailable -> StatusTone.Error
    CampusChannelState.Queued, CampusChannelState.Checking, CampusChannelState.Deferred, CampusChannelState.Ready -> null
}

@Composable
private fun StatusTone.colors(): SemanticColor {
    val semantic = LocalSemanticColors.current
    return when (this) {
        StatusTone.Success -> semantic.success
        StatusTone.Warning -> semantic.warning
        StatusTone.Info -> semantic.info
        StatusTone.Error -> MaterialTheme.colorScheme.run { SemanticColor(error, errorContainer, onErrorContainer) }
    }
}

internal data class UiAction(val label: String, val onClick: () -> Unit)

@Composable
internal fun StatusBanner(
    tone: StatusTone,
    text: String,
    modifier: Modifier = Modifier,
    action: UiAction? = null,
) {
    val colors = tone.colors()
    val icon = when (tone) {
        StatusTone.Success -> Icons.Outlined.CheckCircle
        StatusTone.Warning -> Icons.Outlined.WarningAmber
        StatusTone.Info -> Icons.Outlined.Info
        StatusTone.Error -> Icons.Outlined.ErrorOutline
    }
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = colors.container, contentColor = colors.onContainer) {
        Row(
            Modifier.padding(horizontal = Spacing.md, vertical = if (action == null) Spacing.md else Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall.tabularNumbers)
            action?.let {
                TextButton(onClick = it.onClick, colors = ButtonDefaults.textButtonColors(contentColor = colors.onContainer)) {
                    Text(it.label)
                }
            }
        }
    }
}

@Composable
internal fun StatusLabel(text: String, modifier: Modifier = Modifier, tone: StatusTone? = null) {
    val colors = tone?.colors()
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = colors?.container ?: MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = colors?.onContainer ?: MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            text, Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            style = MaterialTheme.typography.labelMedium.tabularNumbers,
        )
    }
}

@Composable
internal fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    action: UiAction? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(Spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        body?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        action?.let { Button(onClick = it.onClick) { Text(it.label) } }
    }
}

@Composable
internal fun SectionHeader(title: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        trailing?.let { Text(it, style = MaterialTheme.typography.labelSmall.tabularNumbers, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
internal fun ServiceTile(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 84.dp)
                .padding(horizontal = Spacing.sm, vertical = Spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Surface(
                modifier = Modifier.size(38.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

internal data class ServiceEntry(
    val icon: ImageVector,
    val title: String,
    val onClick: () -> Unit,
)

@Composable
internal fun ServiceGrid(entries: List<ServiceEntry>, columns: Int = 3) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        for (row in entries.chunked(columns)) {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                for (entry in row) {
                    ServiceTile(entry.icon, entry.title, entry.onClick, Modifier.weight(1f).fillMaxHeight())
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
internal fun CompactDirectoryTile(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    starred: Boolean,
    starEnabled: Boolean,
    onClick: () -> Unit,
    onToggleStar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .padding(start = Spacing.sm, end = 2.dp, top = Spacing.sm, bottom = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                modifier = Modifier.size(28.dp),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .clickable(
                        enabled = starEnabled,
                        role = Role.Button,
                        onClickLabel = if (starred) "取消置顶 $title" else "置顶 $title",
                        onClick = onToggleStar,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (starred) Icons.Filled.Star else Icons.Outlined.StarOutline,
                    contentDescription = if (starred) "取消置顶 $title" else "置顶 $title",
                    tint = if (starred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (starEnabled) 0.6f else 0.25f),
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

internal data class MetricItem(
    val label: String,
    val value: String,
    val caption: String? = null,
    val onClick: (() -> Unit)? = null,
)

@Composable
internal fun ResponsiveMetricGrid(
    items: List<MetricItem>,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = when {
            items.size == 1 -> 1
            items.size == 2 -> 2
            items.size == 3 -> if (maxWidth < 340.dp || fontScale > 1.25f) 2 else 3
            maxWidth < 400.dp || fontScale > 1.15f -> 2
            else -> items.size.coerceAtMost(4)
        }
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            for (row in items.chunked(columns)) {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    for (item in row) {
                        MetricTile(
                            label = item.label,
                            value = item.value,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            caption = item.caption,
                            onClick = item.onClick,
                        )
                    }
                    if (!(columns == 2 && items.size == 3 && row.size == 1)) {
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    caption: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val shape = MaterialTheme.shapes.medium
    val color = MaterialTheme.colorScheme.surfaceContainerLow
    val border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    val content: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            horizontalAlignment = Alignment.Start,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                value,
                style = MaterialTheme.typography.titleMedium.tabularNumbers,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!caption.isNullOrBlank()) {
                Text(
                    caption,
                    style = MaterialTheme.typography.labelSmall.tabularNumbers,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    if (onClick == null) {
        Surface(modifier = modifier, shape = shape, color = color, border = border, content = content)
    } else {
        Surface(onClick = onClick, modifier = modifier, shape = shape, color = color, border = border, content = content)
    }
}

