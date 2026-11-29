package com.example.npucourse.widget

import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.example.npucourse.MainActivity
import com.example.npucourse.data.local.AppDatabase
import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelStatuses
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal data class PickupWidgetSummary(val count: Int, val id: Long?, val station: String, val code: String?, val detail: String)

internal data class PickupWidgetItem(val id: Long, val station: String, val code: String?, val detail: String)

private fun ParcelEntity.isAwaitingPickup(): Boolean = !isArchived && status == ParcelStatuses.IN_STATION

internal fun pickupWidgetSummary(parcels: List<ParcelEntity>): PickupWidgetSummary {
    val ready = parcels.filter(ParcelEntity::isAwaitingPickup)
    val first = ready.firstOrNull { !it.pickupCode.isNullOrBlank() } ?: ready.firstOrNull()
    val detail = first?.latestRemark?.takeIf(String::isNotBlank)?.take(36)
        ?: first?.trackingNumber?.takeLast(4)?.let { "尾号 $it" }.orEmpty()
    return PickupWidgetSummary(ready.size, first?.id, first?.stationName?.takeIf(String::isNotBlank)?.take(30) ?: "取件站点待补充",
        first?.pickupCode?.trim()?.takeIf(String::isNotEmpty), detail)
}

internal fun pickupWidgetItems(parcels: List<ParcelEntity>): List<PickupWidgetItem> {
    val (withCode, withoutCode) = parcels.filter(ParcelEntity::isAwaitingPickup).map { parcel ->
        PickupWidgetItem(
            id = parcel.id,
            station = parcel.stationName?.trim()?.takeIf(String::isNotEmpty)?.take(30) ?: "取件站点待补充",
            code = parcel.pickupCode?.trim()?.takeIf(String::isNotEmpty),
            detail = parcel.latestRemark?.trim()?.takeIf(String::isNotEmpty)?.take(36)
                ?: parcel.trackingNumber?.trim()?.takeIf(String::isNotEmpty)?.takeLast(4)?.let { "尾号 $it" }.orEmpty()
        )
    }.partition { it.code != null }
    return withCode + withoutCode
}

internal fun widgetDestination(context: Context, path: String) =
    Intent(Intent.ACTION_VIEW, "npucourse://$path".toUri(), context, MainActivity::class.java)

private val PickupCompactSize = DpSize(140.dp, 68.dp)
private val PickupStandardSize = DpSize(180.dp, 110.dp)
private val PickupExpandedSize = DpSize(250.dp, 180.dp)

private data class PickupWidgetContent(val items: List<PickupWidgetItem>?, val appearance: WidgetAppearance)

class ParcelPickupGlanceWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Responsive(setOf(PickupCompactSize, PickupStandardSize, PickupExpandedSize))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        parcelWidgetRefresh.provide(load = { loadContent(context) }) { contents ->
            provideContent {
                val content by contents.collectAsState()
                val appearance = content.appearance
                val palette = remember(appearance) { WidgetPalette(appearance) }
                PickupContent(context, content.items, appearance, palette)
            }
        }
    }

    private suspend fun loadContent(context: Context): PickupWidgetContent {
        val items = try {
            pickupWidgetItems(AppDatabase.getInstance(context).parcelDao().observeActionable().first())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w("ParcelPickupWidget", "Local parcel read failed", failure)
            null
        }
        return PickupWidgetContent(items, loadWidgetAppearance(context))
    }
}

@OptIn(ExperimentalGlanceApi::class)
@Composable
private fun PickupContent(
    context: Context,
    items: List<PickupWidgetItem>?,
    appearance: WidgetAppearance,
    palette: WidgetPalette
) {
    val size = LocalSize.current
    val compact = size.width < PickupStandardSize.width || size.height < PickupStandardSize.height
    val expanded = size.height >= PickupExpandedSize.height
    val openParcels = actionStartActivity(widgetDestination(context, "parcels"))
    val scan = actionStartActivity(widgetDestination(context, "parcel-scan"))
    val refresh = actionRunCallback<RefreshPickupWidget>()
    val cardModifier = GlanceModifier.fillMaxWidth().background(palette.innerCard)
        .cornerRadius(appearance.cardCornerRadiusDp.dp)
    Column(
        GlanceModifier.fillMaxSize().background(palette.surface).cornerRadius(20.dp)
            .padding(if (expanded) 9.dp else 6.dp)
    ) {
        when {
            items.isNullOrEmpty() -> EmptyPickupCard(items == null, compact, cardModifier, palette, scan, refresh)
            compact -> CompactPickup(items.first(), items.size, cardModifier, palette, openParcels)
            else -> {
                PickupHeader(items.first(), items.size, expanded, palette, openParcels, refresh, scan)
                Spacer(GlanceModifier.height(if (expanded) 5.dp else 2.dp))
                if (expanded) {
                    LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                        items(items, itemId = { it.id }) { item ->
                            Box(GlanceModifier.fillMaxWidth().padding(bottom = 5.dp)) {
                                ExpandedPickupCard(item, cardModifier, palette, openParcels)
                            }
                        }
                    }
                } else {
                    StandardPickupCard(items.first(), cardModifier, palette, openParcels, scan)
                }
            }
        }
    }
}

@Composable
private fun CompactPickup(
    item: PickupWidgetItem,
    count: Int,
    modifier: GlanceModifier,
    palette: WidgetPalette,
    openParcels: Action
) {
    // Longer locker codes need the full width of the compact card.
    val copyInHeader = item.code != null && item.code.length > 7
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "待取 $count 件", GlanceModifier.clickable(openParcels),
            style = TextStyle(color = palette.title, fontSize = 12.sp, fontWeight = FontWeight.Bold), maxLines = 1
        )
        Spacer(GlanceModifier.width(5.dp))
        Text(
            item.station, GlanceModifier.defaultWeight().clickable(openParcels),
            style = TextStyle(color = palette.subtitle, fontSize = 11.sp), maxLines = 1
        )
        if (copyInHeader) CopyCodePill(item.id, "复制", palette)
    }
    Spacer(GlanceModifier.height(3.dp))
    Row(modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        PickupCode(item.code, GlanceModifier.defaultWeight().clickable(openParcels), palette, 20.sp)
        if (item.code != null && !copyInHeader) {
            CopyCodePill(item.id, "复制", palette)
        }
    }
}

@Composable
private fun PickupHeader(
    first: PickupWidgetItem,
    count: Int,
    expanded: Boolean,
    palette: WidgetPalette,
    openParcels: Action,
    refresh: Action,
    scan: Action
) {
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (expanded) {
            Text(
                "待取快递 · $count 件",
                GlanceModifier.defaultWeight().clickable(openParcels),
                style = TextStyle(color = palette.title, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
        } else {
            WidgetPill("待取 $count 件", palette.accentContainer, palette.onAccentContainer, openParcels)
            Spacer(GlanceModifier.width(3.dp))
            Text(
                first.station,
                GlanceModifier.defaultWeight().clickable(openParcels),
                style = TextStyle(color = palette.subtitle, fontSize = 11.sp),
                maxLines = 1
            )
        }
        Spacer(GlanceModifier.width(3.dp))
        WidgetPill("刷新", palette.innerCard, palette.accent, refresh)
        Spacer(GlanceModifier.width(3.dp))
        WidgetPill(if (expanded) "扫码/录入" else "扫码", palette.accentContainer, palette.onAccentContainer, scan)
    }
}

@Composable
private fun StandardPickupCard(
    item: PickupWidgetItem,
    modifier: GlanceModifier,
    palette: WidgetPalette,
    openParcels: Action,
    scan: Action
) {
    Column(modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
        PickupCode(item.code, GlanceModifier.clickable(openParcels), palette, 24.sp)
        if (item.detail.isNotEmpty()) {
            Text(item.detail, GlanceModifier.clickable(openParcels), style = TextStyle(color = palette.subtitle, fontSize = 11.sp), maxLines = 1)
        }
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (item.code != null) {
                CopyCodePill(item.id, "复制取件码", palette)
                Spacer(GlanceModifier.width(2.dp))
            }
            MarkPickedPill(item.id, palette)
            Spacer(GlanceModifier.width(2.dp))
            WidgetPill("扫码/录入", palette.accentContainer, palette.onAccentContainer, scan)
        }
    }
}

@Composable
private fun ExpandedPickupCard(item: PickupWidgetItem, modifier: GlanceModifier, palette: WidgetPalette, openParcels: Action) {
    Column(modifier.padding(horizontal = 7.dp, vertical = 4.dp)) {
        Text(
            item.station,
            GlanceModifier.clickable(openParcels),
            style = TextStyle(color = palette.title, fontSize = 12.sp, fontWeight = FontWeight.Medium),
            maxLines = 1
        )
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PickupCode(item.code, GlanceModifier.defaultWeight().clickable(openParcels), palette, 24.sp)
            if (item.code != null) {
                CopyCodePill(item.id, "复制", palette)
                Spacer(GlanceModifier.width(3.dp))
            }
            MarkPickedPill(item.id, palette)
        }
        if (item.detail.isNotEmpty()) {
            Text(item.detail, style = TextStyle(color = palette.subtitle, fontSize = 11.sp), maxLines = 1)
        }
    }
}

@Composable
private fun EmptyPickupCard(
    loadFailed: Boolean,
    compact: Boolean,
    modifier: GlanceModifier,
    palette: WidgetPalette,
    scan: Action,
    refresh: Action
) {
    Column(modifier.padding(horizontal = if (compact) 4.dp else 8.dp, vertical = if (compact) 1.dp else 6.dp)) {
        Text(
            if (loadFailed) "包裹暂不可用" else "暂无待取包裹",
            style = TextStyle(color = palette.title, fontSize = if (compact) 12.sp else 14.sp, fontWeight = FontWeight.Bold),
            maxLines = 1
        )
        Text(
            if (loadFailed) "点击刷新重试" else "点击录入或扫码核对",
            GlanceModifier.clickable(if (loadFailed) refresh else scan),
            style = TextStyle(color = palette.subtitle, fontSize = 11.sp),
            maxLines = 1
        )
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WidgetPill("扫码/录入", palette.accent, palette.onAccent, scan)
            Spacer(GlanceModifier.width(4.dp))
            WidgetPill("刷新", palette.accentContainer, palette.onAccentContainer, refresh)
        }
    }
}

@Composable
private fun PickupCode(code: String?, modifier: GlanceModifier, palette: WidgetPalette, codeSize: TextUnit) {
    Text(
        code ?: "待补充取件码",
        modifier,
        style = if (code == null) TextStyle(color = palette.subtitle, fontSize = 12.sp) else TextStyle(
            color = palette.accent, fontSize = codeSize, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace
        ),
        maxLines = 1
    )
}

@Composable
private fun CopyCodePill(id: Long, label: String, palette: WidgetPalette) {
    WidgetPill(label, palette.accent, palette.onAccent, actionRunCallback<CopyPickupCode>(actionParametersOf(ParcelId to id)))
}

@Composable
private fun MarkPickedPill(id: Long, palette: WidgetPalette) {
    WidgetPill("已取", palette.accentContainer, palette.onAccentContainer, actionRunCallback<MarkParcelPicked>(actionParametersOf(ParcelId to id)))
}

private val ParcelId = ActionParameters.Key<Long>("parcel")

class MarkParcelPicked : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[ParcelId]?.takeIf { it > 0 } ?: return
        val updated = withContext(Dispatchers.IO) {
            AppDatabase.getInstance(context).parcelDao().markPicked(id, System.currentTimeMillis())
        }
        ParcelPickupWidgetUpdater.updateAll(context)
        if (updated > 0) withContext(Dispatchers.Main) {
            Toast.makeText(context, "已标记取件", Toast.LENGTH_SHORT).show()
        }
    }
}

class RefreshPickupWidget : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        ParcelPickupWidgetUpdater.updateAll(context)
    }
}

class CopyPickupCode : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[ParcelId] ?: return
        val code = AppDatabase.getInstance(context).parcelDao().observeById(id).first()
            ?.takeIf { !it.isArchived && it.status == ParcelStatuses.IN_STATION }
            ?.pickupCode?.trim()?.takeIf(String::isNotEmpty) ?: return
        withContext(Dispatchers.Main) {
            val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return@withContext
            val clip = ClipData.newPlainText("取件码", code)
            val sensitiveKey = if (Build.VERSION.SDK_INT >= 33) {
                ClipDescription.EXTRA_IS_SENSITIVE
            } else {
                "android.content.extra.IS_SENSITIVE"
            }
            clip.description.extras = (clip.description.extras ?: PersistableBundle()).apply {
                putBoolean(sensitiveKey, true)
            }
            clipboard.setPrimaryClip(clip)
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "已复制取件码", Toast.LENGTH_SHORT).show()
        }
    }
}

class ParcelPickupWidgetProvider : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ParcelPickupGlanceWidget()

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        parcelWidgetRefresh.requestReload()
        super.onUpdate(context, appWidgetManager, appWidgetIds)
    }
}
