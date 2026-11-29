package com.example.npucourse.ui.screens.campus

import android.content.Context
import android.content.Intent
import android.view.WindowManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.EventNote
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.edit
import androidx.core.net.toUri
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.domain.auth.CampusRoute
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.domain.campus.CampusServiceCatalog
import com.example.npucourse.domain.campus.CampusServiceEntry
import com.example.npucourse.domain.campus.NwpuServiceDirectory
import com.example.npucourse.domain.campus.OfficialService
import com.example.npucourse.domain.importer.NwpuLoginBrowser
import com.example.npucourse.ui.components.CompactDirectoryTile
import com.example.npucourse.ui.components.SectionHeader
import com.example.npucourse.ui.components.StatusBanner
import com.example.npucourse.ui.components.StatusTone
import com.example.npucourse.ui.components.UiAction
import com.example.npucourse.ui.theme.Spacing

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OfficialServiceDirectory(
    searchQuery: String = "",
    onOpenNativeRoute: (String) -> Unit = {},
    onOpenSubSystem: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("official_services", Context.MODE_PRIVATE) }
    var pinned by remember {
        mutableStateOf(
            preferences.getString("stars", "").orEmpty()
                .split(',').filter(String::isNotBlank)
                .mapNotNull { NwpuServiceDirectory.find(it)?.id }
                .distinct()
        )
    }
    var recent by remember {
        mutableStateOf(
            preferences.getString("recent", "").orEmpty()
                .split(',').filter(String::isNotBlank)
                .mapNotNull { NwpuServiceDirectory.find(it)?.id }
                .distinct()
        )
    }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var expandAllCatalog by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf<OfficialService?>(null) }
    var pendingRouteChoice by remember { mutableStateOf<CampusServiceEntry?>(null) }

    fun openUrlService(service: OfficialService) {
        val target = service.takeIf { NwpuAuthPolicy.isOfficialPage(it.url) }
            ?: service.copy(url = NwpuServiceDirectory.SERVICE_CENTER_URL)
        recent = (listOf(target.id) + recent.filterNot { it == target.id }).take(4)
        preferences.edit { putString("recent", recent.joinToString(",")) }
        current = target
    }

    fun openCatalogEntry(entry: CampusServiceEntry) {
        when {
            entry.nativeRoutes.size > 1 -> pendingRouteChoice = entry
            entry.nativeRoutes.size == 1 -> onOpenNativeRoute(entry.nativeRoutes.first())
            entry.subsystem != null -> onOpenSubSystem(entry.subsystem)
            else -> openUrlService(OfficialService(entry.name, entry.name, entry.url, entry.category))
        }
    }

    val searching = searchQuery.isNotBlank() || selectedCategory != null
    val catalogMatches = remember(searchQuery, selectedCategory, expandAllCatalog) {
        if (!searching && !expandAllCatalog) emptyList()
        else CampusServiceCatalog.search(searchQuery, selectedCategory)
    }

    val shortcuts = (pinned + recent).distinct().mapNotNull(NwpuServiceDirectory::find).take(6)
    val categories = remember { listOf("学业教务", "校园生活", "办事与审批", "后勤与预约", "科研与其它") }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        if (shortcuts.isNotEmpty() && !searching) {
            SectionHeader("常用置顶", trailing = "点星标置顶（${pinned.size}/4）")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                for (service in shortcuts) {
                    AssistChip(
                        onClick = {
                            when (service.id) {
                                "lost", "leave", "repair", "market", "mail", "reservation" -> onOpenSubSystem(service.id)
                                "sports_venue" -> onOpenNativeRoute(service.id)
                                else -> openUrlService(service)
                            }
                        },
                        leadingIcon = {
                            Icon(
                                service.icon,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (service.id in pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        label = { Text(service.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }

        SectionHeader(
            if (searching || expandAllCatalog) "全校服务目录（${catalogMatches.size}）" else "全部校园服务",
            trailing = if (!searching) {
                if (expandAllCatalog) "已展开 ${CampusServiceCatalog.services.size} 项"
                else "点按分类或展开 ${CampusServiceCatalog.services.size} 项"
            } else null,
        )

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            FilterChip(
                selected = selectedCategory == null,
                onClick = { selectedCategory = null },
                label = { Text("全部") },
            )
            categories.forEach { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                    label = { Text(cat) },
                )
            }
        }

        if (searching || expandAllCatalog) {
            if (catalogMatches.isEmpty()) {
                Text("没有找到匹配「$searchQuery」的服务", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    for (row in catalogMatches.chunked(2)) {
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            for (entry in row) {
                                val badge = when {
                                    entry.nativeRoutes.isNotEmpty() -> "${entry.category} · 原生"
                                    entry.subsystem != null -> "${entry.category} · 适配"
                                    else -> entry.category
                                }
                                Surface(
                                    onClick = { openCatalogEntry(entry) },
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = androidx.compose.foundation.BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                ) {
                                    Column(Modifier.padding(Spacing.sm), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(entry.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(badge, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                            repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            if (!searching) {
                TextButton(onClick = { expandAllCatalog = false }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text("收起全部 ${CampusServiceCatalog.services.size} 项目录")
                }
            }
        } else {
            val groups = listOf(
                "学业与办公" to listOf(
                    NwpuServiceDirectory.find("jwxt"),
                    NwpuServiceDirectory.find("opac"),
                    NwpuServiceDirectory.find("hall"),
                    NwpuServiceDirectory.find("print"),
                ).filterNotNull(),
            )
            for ((title, services) in groups) {
                Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    for (row in services.chunked(2)) {
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            for (service in row) {
                                val starred = service.id in pinned
                                CompactDirectoryTile(
                                    icon = service.icon,
                                    title = service.name,
                                    subtitle = service.subtitle,
                                    starred = starred,
                                    starEnabled = starred || pinned.size < 4,
                                    onClick = { openUrlService(service) },
                                    onToggleStar = {
                                        pinned = if (starred) pinned - service.id else pinned + service.id
                                        preferences.edit { putString("stars", pinned.joinToString(",")) }
                                    },
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                            }
                            repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            TextButton(onClick = { expandAllCatalog = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("展开全部 ${CampusServiceCatalog.services.size} 项校内服务")
            }
        }
    }
    current?.let { service -> OfficialServiceDialog(service, onClose = { current = null }) }
    pendingRouteChoice?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingRouteChoice = null },
            title = { Text(entry.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(
                        "该服务包含多个原生入口，请选择要打开的功能：",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    entry.nativeRoutes.forEach { route ->
                        TextButton(
                            onClick = {
                                pendingRouteChoice = null
                                onOpenNativeRoute(route)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(nativeRouteLabel(route), modifier = Modifier.fillMaxWidth())
                        }
                    }
                    if (entry.url.isNotBlank() && NwpuAuthPolicy.isOfficialPage(entry.url)) {
                        TextButton(
                            onClick = {
                                pendingRouteChoice = null
                                openUrlService(OfficialService(entry.name, entry.name, entry.url, entry.category))
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("打开官方原页", modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingRouteChoice = null }) { Text("关闭") }
            },
        )
    }
}

private fun nativeRouteLabel(route: String): String = when (route) {
    "grades" -> "成绩与绩点"
    "exams" -> "考试安排"
    "ic_rooms" -> "研修间预约"
    "ic_seats" -> "自修室座位预约"
    "electricity" -> "宿舍电费"
    "card" -> "校园卡充值"
    "network" -> "校园网与套餐"
    "portal_announcements" -> "校园通知公告"
    "portal_books" -> "在借图书"
    "portal_calendar" -> "校历日程"
    "bus" -> "校车预约"
    "sports_venue" -> "体育场馆预约"
    "parcels" -> "包裹中心"
    "classrooms" -> "空闲教室"
    else -> route
}

private val OfficialService.icon: ImageVector
    get() = when (id) {
        "jwxt" -> Icons.Outlined.School
        "grades" -> Icons.Outlined.Assessment
        "program" -> Icons.Outlined.AccountTree
        "selection" -> Icons.Outlined.Checklist
        "opac" -> Icons.AutoMirrored.Outlined.MenuBook
        "hall" -> Icons.Outlined.Business
        "sports_venue" -> Icons.Outlined.SportsTennis
        "repair" -> Icons.Outlined.Build
        "lost" -> Icons.Outlined.Search
        "market" -> Icons.Outlined.Storefront
        "print" -> Icons.Outlined.Print
        "leave" -> Icons.Outlined.EventAvailable
        "mail" -> Icons.Outlined.MailOutline
        "network" -> Icons.Outlined.Wifi
        "reservation" -> Icons.AutoMirrored.Outlined.EventNote
        else -> Icons.Outlined.Language
    }

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun OfficialServiceDialog(service: OfficialService, onClose: () -> Unit) {
    val context = LocalContext.current
    var browser by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var blockedUrl by remember { mutableStateOf<String?>(null) }
    var verification by remember { mutableStateOf<String?>(null) }
    var history by remember { mutableStateOf(false to false) }
    var desktop by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun reload(url: String) {
        if (NwpuAuthPolicy.isOfficialPage(url)) browser?.loadUrl(url)
    }
    Dialog(onDismissRequest = onClose) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT) }
        BackHandler(enabled = history.first) { browser?.goBack() }
        Surface(Modifier.fillMaxSize()) {
            Column {
                androidx.compose.material3.TopAppBar(
                    title = { Text(service.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        androidx.compose.material3.IconButton(onClick = {
                            if (history.first) browser?.goBack() else onClose()
                        }) {
                            Icon(Icons.Outlined.Close, contentDescription = "关闭")
                        }
                    },
                    actions = {
                        Box {
                            androidx.compose.material3.IconButton(onClick = { menuOpen = true }) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = "更多操作")
                            }
                            androidx.compose.material3.DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                if (history.first) {
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text("网页后退") },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) },
                                        onClick = { menuOpen = false; browser?.goBack() },
                                    )
                                }
                                if (history.second) {
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text("网页前进") },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                                        onClick = { menuOpen = false; browser?.goForward() },
                                    )
                                }
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text("重新加载入口") },
                                    leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                                    onClick = { menuOpen = false; reload(CampusNetwork.routes.resolve(service.url)) },
                                )
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(if (desktop) "切回移动版" else "切为桌面版") },
                                    leadingIcon = { Icon(Icons.Outlined.Devices, null) },
                                    onClick = {
                                        menuOpen = false
                                        val view = browser ?: return@DropdownMenuItem
                                        desktop = !desktop
                                        val mobile = WebSettings.getDefaultUserAgent(context)
                                        view.settings.userAgentString = if (desktop) NwpuLoginBrowser.desktopUserAgent(mobile) else mobile
                                        reload(CampusNetwork.routes.resolve(service.url))
                                    },
                                )
                                val currentUrl = CampusNetwork.routes.resolve(service.url)
                                val wrapped = NwpuWebVpnRouter.isWrapped(currentUrl)
                                val alt = if (wrapped) NwpuWebVpnRouter.toDirect(service.url) else NwpuWebVpnRouter.toWebVpn(service.url)
                                if (alt != null) {
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text(if (wrapped) "切回校园网直连" else "改走学校 WebVPN") },
                                        leadingIcon = { Icon(Icons.Outlined.VpnKey, null) },
                                        onClick = {
                                            menuOpen = false
                                            CampusNetwork.routes.prefer(service.url, if (wrapped) CampusRoute.Direct else CampusRoute.WebVpn)
                                            reload(alt)
                                        },
                                    )
                                }
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text("在外部浏览器打开") },
                                    leadingIcon = { Icon(Icons.Outlined.OpenInBrowser, null) },
                                    onClick = {
                                        menuOpen = false
                                        val url = browser?.url?.takeIf(NwpuAuthPolicy::isOfficialPage) ?: currentUrl
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
                                            .onFailure { error = "系统没有可用的浏览器" }
                                    },
                                )
                            }
                        }
                    },
                )
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                CampusConnectionActions(service.url, loading, error != null, onReload = ::reload)
                (error ?: verification)?.let { msg ->
                    StatusBanner(
                        if (error != null) StatusTone.Error else StatusTone.Info,
                        msg,
                        modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
                        action = blockedUrl?.let { blocked ->
                            UiAction("外部打开") {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, blocked.toUri())) }
                            }
                        },
                    )
                }
                NwpuCampusServiceBrowser(
                    serviceKey = "official-directory",
                    historyScope = service.id,
                    entryUrl = service.url,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    isServicePage = { it == CampusNetwork.routes.resolve(service.url) },
                    allowPaymentNavigation = { false },
                    allowSessionRefresh = false,
                    strictNavigation = true,
                    injectMobileAdaptation = true,
                    onBlockedExternalUrl = { blockedUrl = it },
                    onBrowser = {
                        history = false to false
                        browser = it
                        desktop = it.settings.userAgentString == NwpuLoginBrowser.desktopUserAgent(WebSettings.getDefaultUserAgent(context))
                    },
                    onPageStarted = { loading = true; error = null; blockedUrl = null; verification = null },
                    onPageLoaded = { view, url ->
                        loading = false
                        history = view.canGoBack() to view.canGoForward()
                        if (NwpuAuthPolicy.isSchoolVerificationPage(url)) {
                            verification = campusVerificationHint(url)
                        } else if (!NwpuAuthPolicy.isCasPasswordPage(url) && view.hasObservedInteractiveCampusLogin()) {
                            val host = NwpuWebVpnRouter.host(url)
                            if (host != null) {
                                scope.launch {
                                    try {
                                        if (com.example.npucourse.data.repository.CampusSubSystemExtractor.isAuthenticatedDocument(view, host) &&
                                            browser === view
                                        ) {
                                            view.reportCampusAuthentication()
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        // Non-critical probe failure keeps current web page interactive.
                                    }
                                }
                            }
                        }
                    },
                    onPageFailure = { loading = false; error = it },
                )
            }
        }
    }
}
