package com.example.npucourse.ui.screens.settings

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.data.preferences.BackgroundTexture
import com.example.npucourse.data.preferences.ThemeMode
import com.example.npucourse.data.preferences.ThemeStyle
import com.example.npucourse.ui.components.courseGridRoomStyle
import com.example.npucourse.ui.components.courseGridTitleStyle
import com.example.npucourse.ui.theme.LocalBackgroundTexture
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.ThemeMotif
import com.example.npucourse.ui.theme.TimetableBackground
import com.example.npucourse.ui.theme.amoledColorScheme
import com.example.npucourse.ui.theme.brandShapes
import com.example.npucourse.ui.theme.themeColorScheme
import com.example.npucourse.ui.theme.withAccentColor

private val curatedAccents: List<Pair<String, Long>> = listOf(
    "主题默认" to 0L,
    "翱翔蓝" to 0xFF1A4B8CL,
    "晴空蓝" to 0xFF3A5AE8L,
    "终南青" to 0xFF1E6B52L,
    "落日橙" to 0xFFB84C1CL,
    "樱花粉" to 0xFF9C3866L,
    "暮色紫" to 0xFF60439BL,
    "冰川青" to 0xFF1D6B87L,
    "石墨灰" to 0xFF384452L,
)

private fun ThemeStyle.vibe(): String = when (this) {
    ThemeStyle.PAPER -> "清冽纸感 · 默认推荐"
    ThemeStyle.AOXIANG -> "校徽深蓝 · 沉稳学术"
    ThemeStyle.BAMBOO -> "竹林薄荷 · 护眼清新"
    ThemeStyle.SUNSET -> "暖阳赭橙 · 温暖专注"
    ThemeStyle.SAKURA -> "柔和粉樱 · 轻盈圆润"
    ThemeStyle.ICE -> "极光冰蓝 · 冷静克制"
    ThemeStyle.LAVENDER -> "丁香微醺 · 优雅浪漫"
    ThemeStyle.PASTEL -> "莫兰迪粉紫 · 温柔层次"
    ThemeStyle.NIGHT -> "深海夜航 · 夜间优选"
    ThemeStyle.GRAPHITE -> "极简石墨 · 纯粹效率"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ThemeStudioScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
) {
    val settings by viewModel.settings.collectAsState()
    val context = LocalContext.current
    val bgMessage by viewModel.backgroundMessage.collectAsState()
    val bgLoading by viewModel.backgroundLoading.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.setBackground(context, it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("外观与主题工坊", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            item("live-preview") {
                LiveThemePreviewCard(settings)
            }

            item("theme-mode") {
                StudioSection("明暗模式") {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        val modes = listOf(
                            ThemeMode.SYSTEM to "自动",
                            ThemeMode.LIGHT to "浅色",
                            ThemeMode.DARK to "深色",
                            ThemeMode.AMOLED to "纯黑",
                        )
                        modes.forEachIndexed { index, (mode, label) ->
                            SegmentedButton(
                                selected = settings.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                                label = { Text(label, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                }
            }

            item("palettes") {
                val isDark = when (settings.themeMode) {
                    ThemeMode.LIGHT -> false
                    ThemeMode.DARK, ThemeMode.AMOLED -> true
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                }
                StudioSection("精选主题配色（点按即刻生效）") {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        for (row in ThemeStyle.entries.chunked(2)) {
                            Row(
                                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                            ) {
                                for (style in row) {
                                    ThemePresetCard(
                                        style = style,
                                        dark = isDark,
                                        selected = settings.themeStyle == style && !settings.useDynamicColor,
                                        onClick = { viewModel.setThemeStyle(style) },
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                    )
                                }
                                repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }

            item("accent-and-dynamic") {
                StudioSection("强调色点缀与动态取色") {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for ((label, colorLong) in curatedAccents) {
                            val selected = !settings.useDynamicColor && settings.customAccentColor == colorLong
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable {
                                        if (settings.useDynamicColor) viewModel.setUseDynamicColor(false)
                                        viewModel.setCustomAccentColor(colorLong)
                                    }
                                    .padding(4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (colorLong == 0L) MaterialTheme.colorScheme.primaryContainer
                                            else Color(colorLong)
                                        )
                                        .border(
                                            width = if (selected) 2.5.dp else 1.dp,
                                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                                            shape = CircleShape,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (selected) {
                                        Icon(
                                            Icons.Outlined.Check,
                                            contentDescription = label,
                                            tint = if (colorLong == 0L) MaterialTheme.colorScheme.onPrimaryContainer else Color.White,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    } else if (colorLong == 0L) {
                                        Icon(
                                            Icons.Outlined.RestartAlt,
                                            contentDescription = label,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(label, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Row(
                            Modifier.fillMaxWidth().padding(top = Spacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("系统壁纸莫奈取色", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text("跟随 Android 系统壁纸自动生成主题色", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = settings.useDynamicColor, onCheckedChange = viewModel::setUseDynamicColor)
                        }
                    }
                }
            }

            item("background-texture") {
                StudioSection("背景质感与课表壁纸") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        for (texture in BackgroundTexture.entries) {
                            FilterChip(
                                selected = settings.backgroundTexture == texture,
                                onClick = { viewModel.setBackgroundTexture(texture) },
                                label = { Text(texture.label) },
                            )
                        }
                    }
                    Row(
                        Modifier.padding(top = Spacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        OutlinedButton(onClick = { picker.launch("image/*") }, enabled = !bgLoading) {
                            Icon(Icons.Outlined.Image, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (bgLoading) "读取中…" else "自定义课表壁纸")
                        }
                        if (settings.backgroundImage.isNotEmpty()) {
                            TextButton(onClick = { viewModel.setBackground(context, null) }, enabled = !bgLoading) {
                                Text("清除壁纸")
                            }
                        }
                    }
                    bgMessage?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (settings.backgroundImage.isNotEmpty()) {
                        TimetableBackground(settings, Modifier.fillMaxWidth().height(140.dp).clip(MaterialTheme.shapes.medium))
                        StudioSlider("壁纸纵向位置", settings.backgroundPosition, 0f..1f, viewModel::setBackgroundPosition)
                        StudioSlider("壁纸横向位置", settings.backgroundHorizontalPosition, 0f..1f, viewModel::setBackgroundHorizontalPosition)
                        StudioSlider("壁纸暗角遮罩", settings.backgroundDim, 0f..0.85f, viewModel::setBackgroundDim)
                    }
                }
            }

            item("geometry-and-mascot") {
                StudioSection("卡片质感与首页立绘") {
                    StudioSlider(
                        label = "卡片圆角",
                        value = settings.cardCornerRadiusDp.toFloat(),
                        range = 8f..22f,
                        save = { viewModel.setCardCornerRadiusDp(it.toInt()) },
                        detail = "${settings.cardCornerRadiusDp} dp",
                    )
                    StudioSlider(
                        label = "课表卡片不透明度",
                        value = settings.courseCardAlpha,
                        range = 0.5f..1f,
                        save = viewModel::setCourseCardAlpha,
                        detail = "${(settings.courseCardAlpha * 100).toInt()}%",
                    )
                    StudioSlider(
                        label = "课程字号",
                        value = settings.courseFontSize,
                        range = 12f..20f,
                        save = viewModel::setCourseFontSize,
                        detail = "${settings.courseFontSize.toInt()} sp",
                    )
                    StudioSlider(
                        label = "桌面组件透明度",
                        value = settings.widgetBackgroundAlpha,
                        range = 0.2f..1f,
                        save = viewModel::setWidgetAlpha,
                        detail = "${(settings.widgetBackgroundAlpha * 100).toInt()}%",
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    MascotSettings(viewModel, settings)
                }
            }
        }
    }
}

@Composable
private fun LiveThemePreviewCard(settings: AppSettings) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
    ) {
        Box(Modifier.fillMaxWidth()) {
            ThemeMotif(Modifier.matchParentSize())
            Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Icon(Icons.Outlined.Palette, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Text(
                        "实时预览 · ${settings.themeStyle.label} · ${settings.backgroundTexture.label}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Row(Modifier.fillMaxWidth().padding(Spacing.md), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("下一节", style = MaterialTheme.typography.labelSmall)
                            Text("航空航天概论", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("教东 A-302 · 14:00 开始", style = MaterialTheme.typography.bodySmall)
                        }
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ) {
                            Text("第 12 周", Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    PreviewCourseBlock("高等数学", "启真楼 204", Color(0xFF3D5AFEL), settings, Modifier.weight(1f))
                    PreviewCourseBlock("飞行器设计", "航院楼 108", Color(0xFF00838FL), settings, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PreviewCourseBlock(title: String, room: String, accent: Color, settings: AppSettings, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = settings.courseCardAlpha),
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Row(Modifier.padding(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(3.dp).height(28.dp).background(accent, CircleShape))
            Spacer(Modifier.width(8.dp))
            Column {
                Text(
                    title,
                    style = courseGridTitleStyle(settings.courseFontSize),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    room,
                    style = courseGridRoomStyle(settings.courseFontSize),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ThemePresetCard(
    style: ThemeStyle,
    dark: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = remember(style, dark) { themeColorScheme(style, dark) }
    val previewScheme = remember(scheme, dark) { scheme }
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = previewScheme.surface,
        border = BorderStroke(
            width = if (selected) 2.dp else 0.75.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else previewScheme.outlineVariant,
        ),
    ) {
        Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(14.dp).clip(CircleShape).background(previewScheme.primary))
                Box(Modifier.size(14.dp).clip(CircleShape).background(previewScheme.secondary))
                Box(Modifier.size(14.dp).clip(CircleShape).background(previewScheme.primaryContainer))
                Spacer(Modifier.weight(1f))
                if (selected) {
                    Icon(Icons.Outlined.Check, contentDescription = "已选用", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                }
            }
            Text(style.label, style = MaterialTheme.typography.titleSmall, color = previewScheme.onSurface, maxLines = 1)
            Text(style.vibe(), style = MaterialTheme.typography.labelSmall, color = previewScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun StudioSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm), content = {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            content()
        })
    }
}

@Composable
private fun StudioSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    save: (Float) -> Unit,
    detail: String? = null,
) {
    var draft by remember(value) { mutableFloatStateOf(value) }
    Column {
        Text(if (detail == null) label else "$label · $detail", style = MaterialTheme.typography.bodyMedium)
        Slider(draft, { draft = it }, valueRange = range, onValueChangeFinished = { save(draft) })
    }
}
