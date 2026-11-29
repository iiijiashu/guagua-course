package com.example.npucourse.ui.screens.campus

import android.content.Intent
import android.text.Html
import android.webkit.WebView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.data.preferences.PortalCacheStore
import com.example.npucourse.data.repository.OfficialCardAccountRepository
import com.example.npucourse.data.repository.OfficialPortalRepository
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.campus.*
import com.example.npucourse.ui.components.StatusBanner
import com.example.npucourse.ui.components.StatusLabel
import com.example.npucourse.ui.components.StatusTone
import com.example.npucourse.ui.components.UiAction
import com.example.npucourse.ui.screens.importer.NwpuNativeLoginPanel
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val PORTAL_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CampusPortalHubScreen(
    initialTab: Int = 0,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val portalRepo = remember { OfficialPortalRepository() }
    val cardRepo = remember { OfficialCardAccountRepository() }
    val cacheStore = remember(context) { PortalCacheStore(context) }
    val accountRevision by NwpuSession.accountChanges.collectAsState()
    val cacheUpdates by PortalCacheStore.updates.collectAsState()

    var snapshot by remember(accountRevision, cacheUpdates) { mutableStateOf(cacheStore.read()) }
    var activeTab by rememberSaveable { mutableIntStateOf(initialTab.coerceIn(0, 3)) }
    var selectedColumnId by rememberSaveable { mutableStateOf<String?>(null) }
    var searchKeyword by rememberSaveable { mutableStateOf("") }
    var readingAnnouncement by remember { mutableStateOf<PortalAnnouncement?>(null) }

    var browser by remember { mutableStateOf<WebView?>(null) }
    var pageUrl by remember { mutableStateOf(OfficialCardAccountRepository.PORTAL_URL) }
    var pageLoading by remember { mutableStateOf(true) }
    var fetching by remember { mutableStateOf(false) }
    var showBrowser by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var blockedUrl by remember { mutableStateOf<String?>(null) }
    var tabErrorsState by remember { mutableStateOf(accountRevision to emptyMap<Int, String>()) }
    val tabErrors = if (tabErrorsState.first == accountRevision) tabErrorsState.second else emptyMap()
    var fetchJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    val isCasLogin = NwpuAuthPolicy.isCasPasswordPage(pageUrl)

    fun persistedSectionTime(snap: PortalHubSnapshot?, tab: Int): Long? {
        if (snap == null) return null
        val specific = when (tab) {
            0 -> snap.announcementsUpdatedAt
            1 -> snap.booksUpdatedAt
            2 -> snap.calendarUpdatedAt
            else -> snap.todosUpdatedAt
        }
        if (specific > 0L) return specific
        return if (snap.hasSectionTimestamps) null else snap.updatedAt.takeIf { it > 0L }
    }

    suspend fun <T> fetchSection(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (t: Throwable) {
        Result.failure(t)
    }

    fun refreshAll(view: WebView, columnOverride: String? = selectedColumnId, keywordOverride: String = searchKeyword) {
        if (!cardRepo.isPortalReady(view.url)) return
        fetchJob?.cancel()
        fetching = true
        error = null
        val startAcctRev = NwpuSession.accountChanges.value
        val startRev = cacheStore.revision
        val switchedAccount = view.hasObservedInteractiveCampusLogin()
        fetchJob = scope.launch {
            try {
                val base = if (switchedAccount) PortalHubSnapshot() else (snapshot ?: PortalHubSnapshot())
                val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
                val startStr = today.toString()
                val endStr = today.plusDays(30).toString()

                var columns = base.columns
                var announcements = base.announcements
                var teachingWeek = base.teachingWeek
                var events = base.calendarEvents
                var books = base.borrowedBooks
                var todos = base.todos
                var services = base.services
                var anySuccess = false
                var authErr: String? = null
                var colsErr: String? = null
                var newsErr: String? = null
                var weekErr: String? = null
                var eventsErr: String? = null
                var booksErr: String? = null
                var todosErr: String? = null

                fun recordFailure(err: Throwable): String {
                    if (err is OfficialCardAccountRepository.SessionRequiredException && authErr == null) {
                        authErr = err.message
                    }
                    return err.message?.takeIf(String::isNotBlank) ?: "请求失败"
                }

                supervisorScope {
                    launch {
                        fetchSection { portalRepo.fetchColumns(view) }
                            .onSuccess { columns = it; anySuccess = true }
                            .onFailure { colsErr = recordFailure(it) }
                    }
                    launch {
                        fetchSection { portalRepo.fetchAnnouncements(view, columnId = columnOverride, keyword = keywordOverride) }
                            .onSuccess { announcements = it; anySuccess = true }
                            .onFailure { newsErr = recordFailure(it) }
                    }
                    launch {
                        fetchSection { portalRepo.fetchTeachingWeek(view, startStr) }
                            .onSuccess { if (it != null) teachingWeek = it; anySuccess = true }
                            .onFailure { weekErr = recordFailure(it) }
                    }
                    launch {
                        fetchSection { portalRepo.fetchCalendarEvents(view, startStr, endStr) }
                            .onSuccess { events = it; anySuccess = true }
                            .onFailure { eventsErr = recordFailure(it) }
                    }
                    launch {
                        fetchSection { portalRepo.fetchMyBooks(view) }
                            .onSuccess { books = it; anySuccess = true }
                            .onFailure { booksErr = recordFailure(it) }
                    }
                    launch {
                        fetchSection { portalRepo.fetchTodos(view) }
                            .onSuccess { todos = it; anySuccess = true }
                            .onFailure { todosErr = recordFailure(it) }
                    }
                    launch {
                        fetchSection { portalRepo.fetchAllServices(view) }
                            .onSuccess { services = it; anySuccess = true }
                    }
                }

                if (browser !== view || NwpuSession.accountChanges.value != startAcctRev || cacheStore.revision != startRev) {
                    return@launch
                }

                val nextErrors = buildMap {
                    (newsErr ?: colsErr)?.let { put(0, it) }
                    booksErr?.let { put(1, it) }
                    (eventsErr ?: weekErr)?.let { put(2, it) }
                    todosErr?.let { put(3, it) }
                }

                if (anySuccess) {
                    val now = System.currentTimeMillis()
                    view.reportCampusAuthentication()
                    val writeRev = cacheStore.revision
                    tabErrorsState = NwpuSession.accountChanges.value to nextErrors
                    val merged = PortalHubSnapshot(
                        announcements = announcements,
                        columns = columns,
                        teachingWeek = teachingWeek,
                        calendarEvents = events,
                        borrowedBooks = books,
                        todos = todos,
                        services = services,
                        updatedAt = now,
                        announcementsUpdatedAt = if (newsErr == null && colsErr == null) now else (persistedSectionTime(base, 0) ?: 0L),
                        booksUpdatedAt = if (booksErr == null) now else (persistedSectionTime(base, 1) ?: 0L),
                        calendarUpdatedAt = if (eventsErr == null && weekErr == null) now else (persistedSectionTime(base, 2) ?: 0L),
                        todosUpdatedAt = if (todosErr == null) now else (persistedSectionTime(base, 3) ?: 0L),
                        hasSectionTimestamps = true,
                    )
                    if (cacheStore.save(merged, writeRev)) {
                        snapshot = merged
                    }
                    if (authErr != null) {
                        error = authErr
                    } else {
                        showBrowser = false
                    }
                } else {
                    tabErrorsState = NwpuSession.accountChanges.value to nextErrors
                    error = authErr
                        ?: listOfNotNull(newsErr, booksErr, eventsErr, todosErr, colsErr).firstOrNull()
                        ?: "门户暂未返回资讯数据，可点击展开门户网页查看"
                    if (authErr != null) {
                        showBrowser = !NwpuAuthPolicy.isCasPasswordPage(view.url.orEmpty())
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: OfficialCardAccountRepository.SessionRequiredException) {
                error = e.message
                showBrowser = !isCasLogin
            } catch (e: Exception) {
                error = e.message ?: "门户数据获取失败"
            } finally {
                fetching = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("校园资讯与服务") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                },
                actions = {
                    TextButton(onClick = { showBrowser = !showBrowser }) {
                        Text(if (showBrowser) "收起网页" else "门户原页")
                    }
                    IconButton(
                        onClick = {
                            browser?.let { view ->
                                if (cardRepo.isPortalReady(view.url)) refreshAll(view)
                                else view.loadUrl(CampusNetwork.routes.resolve(OfficialCardAccountRepository.PORTAL_URL))
                            }
                        },
                        enabled = !fetching,
                    ) {
                        Icon(Icons.Outlined.Refresh, "刷新门户")
                    }
                },
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            val tabTitles = listOf("公告", "借阅", "校历", "待办")
            PrimaryTabRow(selectedTabIndex = activeTab) {
                tabTitles.forEachIndexed { index, title ->
                    Tab(
                        selected = activeTab == index,
                        onClick = { activeTab = index },
                        text = { Text(title, maxLines = 1) },
                    )
                }
            }
            if (pageLoading || fetching) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            error?.let { msg ->
                StatusBanner(
                    StatusTone.Error,
                    msg,
                    modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs),
                    action = blockedUrl?.let { blocked ->
                        UiAction("外部打开") {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, blocked.toUri())) }
                        }
                    },
                )
            }
            CampusConnectionActions(
                entry = OfficialCardAccountRepository.PORTAL_URL,
                loading = pageLoading || fetching,
                failed = error != null,
                onReload = { url -> browser?.loadUrl(url) },
            )
            if (isCasLogin && !showBrowser) {
                val scroll = rememberScrollState()
                Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg).verticalScroll(scroll)) {
                    NwpuNativeLoginPanel(
                        browser = browser,
                        loading = pageLoading,
                        onSubmitted = { error = null },
                        onError = { error = it },
                        onVerificationRequested = { showBrowser = true },
                        scrollState = scroll,
                    )
                }
            }

            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                val activeError = tabErrors[activeTab]
                val hasActiveCachedItems = when (activeTab) {
                    0 -> snapshot?.announcements.orEmpty().isNotEmpty()
                    1 -> snapshot?.borrowedBooks.orEmpty().isNotEmpty()
                    2 -> snapshot?.teachingWeek != null || snapshot?.calendarEvents.orEmpty().isNotEmpty()
                    else -> snapshot?.todos.orEmpty().isNotEmpty()
                }
                if (!activeError.isNullOrBlank() && hasActiveCachedItems) {
                    item("section-warning") {
                        val lastSync = persistedSectionTime(snapshot, activeTab)?.let { ts ->
                            "（上次成功：${PORTAL_TIME.format(Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()))}）"
                        }.orEmpty()
                        StatusBanner(StatusTone.Warning, "刷新失败，当前显示上次结果：$activeError$lastSync")
                    }
                }
                when (activeTab) {
                    0 -> {
                        val columns = snapshot?.columns.orEmpty()
                        if (columns.isNotEmpty()) {
                            item("columns") {
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                                ) {
                                    FilterChip(
                                        selected = selectedColumnId == null,
                                        onClick = {
                                            selectedColumnId = null
                                            browser?.let { if (cardRepo.isPortalReady(it.url)) refreshAll(it, columnOverride = null) }
                                        },
                                        label = { Text("全部栏目") },
                                    )
                                    for (col in columns) {
                                        FilterChip(
                                            selected = selectedColumnId == col.id,
                                            onClick = {
                                                selectedColumnId = col.id
                                                browser?.let { if (cardRepo.isPortalReady(it.url)) refreshAll(it, columnOverride = col.id) }
                                            },
                                            label = { Text(col.name) },
                                        )
                                    }
                                }
                            }
                        }
                        item("search") {
                            OutlinedTextField(
                                value = searchKeyword,
                                onValueChange = { searchKeyword = it },
                                placeholder = { Text("筛选通知标题或来源") },
                                singleLine = true,
                                trailingIcon = {
                                    if (searchKeyword.isNotBlank()) {
                                        TextButton(onClick = {
                                            browser?.let { if (cardRepo.isPortalReady(it.url)) refreshAll(it) }
                                        }) { Text("搜全校") }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        val items = snapshot?.announcements.orEmpty().filter {
                            val q = searchKeyword.trim()
                            q.isEmpty() || it.title.contains(q, true) || it.columnName.contains(q, true) || it.source.contains(q, true)
                        }
                        if (items.isEmpty()) {
                            item("empty-news") { EmptyHubText(fetching || pageLoading, "暂无校内公告", persistedSectionTime(snapshot, 0), tabErrors[0]) }
                        } else {
                            items(items) { article ->
                                Surface(
                                    onClick = { readingAnnouncement = article },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                ) {
                                    Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(article.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        val meta = listOfNotNull(
                                            article.columnName.takeIf(String::isNotBlank),
                                            article.source.takeIf(String::isNotBlank),
                                            article.publishTime.takeIf(String::isNotBlank),
                                        ).joinToString(" · ")
                                        if (meta.isNotBlank()) {
                                            Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (article.summary.isNotBlank()) {
                                            Text(article.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        val books = snapshot?.borrowedBooks.orEmpty()
                        item("books-header") {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("当前借阅（${books.size} 本）", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                TextButton(onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, "https://opac.nwpu.edu.cn/space/reader/readerHome".toUri()))
                                    }
                                }) { Text("去图书馆续借") }
                            }
                        }
                        if (books.isEmpty()) {
                            item("empty-books") { EmptyHubText(fetching || pageLoading, "当前没有在借图书", persistedSectionTime(snapshot, 1), tabErrors[1]) }
                        } else {
                            items(books) { book ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                ) {
                                    Row(Modifier.padding(Spacing.md), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                                        Icon(Icons.AutoMirrored.Outlined.MenuBook, null, tint = MaterialTheme.colorScheme.primary)
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            val meta = listOfNotNull(
                                                book.author.takeIf(String::isNotBlank),
                                                book.location.takeIf(String::isNotBlank),
                                                book.callNo.takeIf(String::isNotBlank),
                                            ).joinToString(" · ")
                                            if (meta.isNotBlank()) {
                                                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            if (book.dueDate.isNotBlank()) {
                                                Text("应还：${book.dueDate}", style = MaterialTheme.typography.bodySmall.tabularNumbers)
                                            }
                                        }
                                        val tone = when {
                                            book.isOverdue -> StatusTone.Error
                                            book.isDueSoon -> StatusTone.Warning
                                            else -> StatusTone.Success
                                        }
                                        StatusLabel(
                                            when {
                                                book.isOverdue -> "已超期"
                                                book.isDueSoon -> "即将到期"
                                                else -> book.statusText.ifBlank { "借阅中" }
                                            },
                                            tone = tone,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    2 -> {
                        val week = snapshot?.teachingWeek
                        if (week != null) {
                            item("teaching-week") {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ) {
                                    Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(week.semesterName.ifBlank { "当前教学周" }, style = MaterialTheme.typography.labelMedium)
                                        Text("第 ${week.weekNumber} 周", style = MaterialTheme.typography.headlineMedium.tabularNumbers, fontWeight = FontWeight.Bold)
                                        val span = listOfNotNull(week.startDate.takeIf(String::isNotBlank), week.endDate.takeIf(String::isNotBlank)).joinToString(" 至 ")
                                        if (span.isNotBlank()) Text(span, style = MaterialTheme.typography.bodySmall.tabularNumbers)
                                    }
                                }
                            }
                        }
                        val events = snapshot?.calendarEvents.orEmpty()
                        if (events.isEmpty()) {
                            item("empty-cal") { EmptyHubText(fetching || pageLoading, "近 30 天暂无校历日程", persistedSectionTime(snapshot, 2), tabErrors[2]) }
                        } else {
                            items(events) { ev ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                ) {
                                    Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(ev.title, style = MaterialTheme.typography.titleSmall)
                                        val detail = listOfNotNull(
                                            listOf(ev.startDate, ev.endDate).filter(String::isNotBlank).distinct().joinToString(" ~ ").takeIf(String::isNotBlank),
                                            ev.location.takeIf(String::isNotBlank),
                                            ev.type.takeIf(String::isNotBlank),
                                        ).joinToString(" · ")
                                        if (detail.isNotBlank()) {
                                            Text(detail, style = MaterialTheme.typography.bodySmall.tabularNumbers, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    3 -> {
                        val todos = snapshot?.todos.orEmpty()
                        if (todos.isEmpty()) {
                            item("empty-todos") { EmptyHubText(fetching || pageLoading, "当前没有待办事项", persistedSectionTime(snapshot, 3), tabErrors[3]) }
                        } else {
                            items(todos) { todo ->
                                Surface(
                                    onClick = {
                                        if (todo.url.isNotBlank() && NwpuAuthPolicy.isOfficialPage(todo.url)) {
                                            showBrowser = true
                                            browser?.loadUrl(CampusNetwork.routes.resolve(todo.url))
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                ) {
                                    Row(Modifier.padding(Spacing.md), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(todo.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            if (todo.timeText.isNotBlank()) {
                                                Text(todo.timeText, style = MaterialTheme.typography.labelSmall.tabularNumbers, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        if (todo.status.isNotBlank()) StatusLabel(todo.status, tone = StatusTone.Info)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            NwpuCampusServiceBrowser(
                serviceKey = "portal",
                entryUrl = OfficialCardAccountRepository.PORTAL_URL,
                modifier = Modifier.fillMaxWidth().height(if (showBrowser) 380.dp else 1.dp),
                isServicePage = cardRepo::isPortalReady,
                allowPaymentNavigation = { false },
                injectMobileAdaptation = true,
                onBrowser = { browser = it },
                onBlockedExternalUrl = { blockedUrl = it },
                onPageStarted = { url ->
                    pageUrl = url
                    pageLoading = true
                    error = null
                    blockedUrl = null
                },
                onPageLoaded = { view, url ->
                    pageUrl = url
                    pageLoading = false
                    when {
                        NwpuAuthPolicy.isCasPasswordPage(url) -> Unit
                        NwpuAuthPolicy.isSchoolVerificationPage(url) -> {
                            showBrowser = true
                            error = campusVerificationHint(url)
                        }
                        cardRepo.isPortalReady(url) -> refreshAll(view)
                    }
                },
                onPageFailure = {
                    pageLoading = false
                    error = it
                },
            )
        }
    }

    readingAnnouncement?.let { article ->
        ModalBottomSheet(onDismissRequest = { readingAnnouncement = null }) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.lg, vertical = Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text(article.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                val meta = listOfNotNull(
                    article.columnName.takeIf(String::isNotBlank),
                    article.source.takeIf(String::isNotBlank),
                    article.publishTime.takeIf(String::isNotBlank),
                ).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
                val readableBody = remember(article.htmlContent, article.summary) {
                    val src = article.htmlContent.ifBlank { article.summary }
                    Html.fromHtml(src, Html.FROM_HTML_MODE_COMPACT).toString().trim()
                }
                Text(readableBody.ifBlank { "校方未附带正文文本，可点击下方在网页查看。" }, style = MaterialTheme.typography.bodyMedium)
                if (article.url.isNotBlank() && NwpuAuthPolicy.isOfficialPage(article.url)) {
                    Button(
                        onClick = {
                            readingAnnouncement = null
                            showBrowser = true
                            browser?.loadUrl(CampusNetwork.routes.resolve(article.url))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("在校园网页打开原文") }
                }
                Spacer(Modifier.height(Spacing.lg))
            }
        }
    }
}

@Composable
private fun EmptyHubText(loading: Boolean, message: String, updatedAt: Long?, sectionError: String? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = when {
                loading -> "正在同步翱翔门户…"
                !sectionError.isNullOrBlank() -> "加载失败：$sectionError"
                else -> message
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (!loading && !sectionError.isNullOrBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (updatedAt != null && updatedAt > 0L && sectionError.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text("上次同步：${PORTAL_TIME.format(Instant.ofEpochMilli(updatedAt).atZone(ZoneId.systemDefault()))}", style = MaterialTheme.typography.labelSmall)
        }
    }
}
