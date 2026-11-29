package com.example.npucourse.ui.screens.academic

import android.content.ActivityNotFoundException
import android.content.Intent
import android.webkit.WebView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.data.preferences.GradeCacheStore
import com.example.npucourse.data.repository.OfficialGradeRepository
import com.example.npucourse.domain.academic.GradeItem
import com.example.npucourse.domain.academic.GradeRulePreset
import com.example.npucourse.domain.academic.GradeRules
import com.example.npucourse.domain.academic.NwpuGradeCalculator
import com.example.npucourse.domain.academic.RetakePolicy
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.ui.components.StatusBanner
import com.example.npucourse.ui.components.StatusLabel
import com.example.npucourse.ui.components.StatusTone
import com.example.npucourse.ui.components.UiAction
import com.example.npucourse.ui.screens.campus.CampusConnectionActions
import com.example.npucourse.ui.screens.campus.NwpuCampusServiceBrowser
import com.example.npucourse.ui.screens.campus.campusVerificationHint
import com.example.npucourse.ui.screens.campus.reportCampusAuthentication
import com.example.npucourse.ui.screens.importer.NwpuNativeLoginPanel
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val GRADE_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private const val XGPT_URL = "https://xgpt.nwpu.edu.cn"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GradesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { OfficialGradeRepository() }
    val store = remember(context) { GradeCacheStore(context) }
    val accountRevision by NwpuSession.accountChanges.collectAsState()
    val storeUpdates by GradeCacheStore.updates.collectAsState()

    var snapshot by remember(accountRevision, storeUpdates) { mutableStateOf(store.read()) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedTerm by rememberSaveable(accountRevision) { mutableStateOf<String?>(null) }
    var selectedPreset by rememberSaveable { mutableStateOf(GradeRulePreset.NWPU_2019_ALL) }
    var selectedRetake by rememberSaveable { mutableStateOf(RetakePolicy.FINAL_CAP_1) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var pageUrl by remember { mutableStateOf(OfficialGradeRepository.SHEET_URL) }
    var pageLoading by remember { mutableStateOf(true) }
    var fetching by remember { mutableStateOf(false) }
    var showBrowser by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var blockedUrl by remember { mutableStateOf<String?>(null) }
    var fetchJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    val isCasLogin = NwpuAuthPolicy.isCasPasswordPage(pageUrl)

    fun refreshGrades(view: WebView) {
        if (fetching) return
        fetchJob?.cancel()
        fetching = true
        error = null
        val startAcctRev = NwpuSession.accountChanges.value
        val startRev = store.revision
        fetchJob = scope.launch {
            try {
                val result = repo.fetchGrades(view)
                if (browser !== view || NwpuSession.accountChanges.value != startAcctRev || store.revision != startRev) {
                    return@launch
                }
                view.reportCampusAuthentication()
                val writeRev = store.revision
                if (store.save(result, writeRev)) {
                    snapshot = result
                }
                showBrowser = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: OfficialGradeRepository.LoginRequired) {
                error = "请完成校园统一身份认证后自动读取成绩"
                showBrowser = !isCasLogin
            } catch (e: Exception) {
                error = e.message ?: "成绩读取失败，请打开原页核对"
            } finally {
                fetching = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("成绩、绩点与综测") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                },
                actions = {
                    TextButton(onClick = { showBrowser = !showBrowser }) {
                        Text(if (showBrowser) "收起网页" else "教务原页")
                    }
                    IconButton(
                        onClick = {
                            browser?.let { view ->
                                if (OfficialGradeRepository.isSheet(view.url.orEmpty()) || NwpuAuthPolicy.isJwxtSsoReturn(view.url.orEmpty())) {
                                    refreshGrades(view)
                                } else {
                                    view.loadUrl(CampusNetwork.routes.resolve(OfficialGradeRepository.SHEET_URL))
                                }
                            }
                        },
                        enabled = !fetching,
                    ) {
                        Icon(Icons.Outlined.Refresh, "刷新成绩")
                    }
                },
            )
        }
    ) { padding ->
        val allItems = snapshot?.items.orEmpty()
        val terms = remember(snapshot) {
            snapshot?.terms.orEmpty().map { it.term }.filter { it.isNotBlank() }.distinct()
                .ifEmpty { allItems.map { it.term }.filter { it.isNotBlank() }.distinct() }
        }
        val effectiveTerm = selectedTerm?.takeIf { it in terms }
        val activeRules = remember(selectedPreset, selectedRetake) {
            GradeRules(preset = selectedPreset, retakePolicy = selectedRetake)
        }
        val termItems = remember(allItems, effectiveTerm) {
            if (effectiveTerm == null) allItems else allItems.filter { it.term == effectiveTerm }
        }
        // Hero GPA & credits strictly reflect term/rule selection; search only filters the list below.
        val summary = remember(termItems, activeRules) {
            NwpuGradeCalculator.evaluate(termItems, activeRules)
        }
        val filteredItems = remember(termItems, searchQuery) {
            val q = searchQuery.trim()
            if (q.isEmpty()) termItems else termItems.filter {
                it.courseName.contains(q, ignoreCase = true) || it.courseCode.contains(q, ignoreCase = true)
            }
        }

        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                listOf("成绩单", "绩点模拟", "综测测算").forEachIndexed { idx, label ->
                    Tab(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        text = { Text(label) },
                    )
                }
            }

            if (pageLoading || fetching) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            when (selectedTab) {
                1 -> GradeSimulationPanel(
                    baseItems = termItems,
                    rules = activeRules,
                    termLabel = effectiveTerm,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
                2 -> ZongcePanel(
                    allItems = allItems,
                    accountKey = snapshot?.accountKey.orEmpty(),
                    onOpenXgpt = {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, XGPT_URL.toUri()))
                        } catch (_: ActivityNotFoundException) {
                            error = "系统没有可用的浏览器打开学工平台"
                        }
                    },
                    onRefreshIdentity = {
                        selectedTab = 0
                        browser?.let { view ->
                            if (OfficialGradeRepository.isSheet(view.url.orEmpty()) || NwpuAuthPolicy.isJwxtSsoReturn(view.url.orEmpty())) {
                                refreshGrades(view)
                            } else {
                                view.loadUrl(CampusNetwork.routes.resolve(OfficialGradeRepository.SHEET_URL))
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
                else -> LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    item("gpa-hero") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ) {
                            Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.School, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(Spacing.xs))
                                    Text(
                                        "${effectiveTerm ?: "全部学期"} · ${presetLabel(selectedPreset)}",
                                        style = MaterialTheme.typography.labelLarge,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    snapshot?.updatedAt?.takeIf { it > 0L }?.let { ts ->
                                        Text(
                                            GRADE_TIME.format(Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault())),
                                            style = MaterialTheme.typography.labelSmall.tabularNumbers,
                                        )
                                    }
                                }
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
                                    verticalAlignment = Alignment.Bottom,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("4.1 制核算 GPA", style = MaterialTheme.typography.labelSmall)
                                        Text(
                                            summary.gpa?.let { String.format(Locale.US, "%.3f", it) } ?: "--",
                                            style = MaterialTheme.typography.headlineLarge.tabularNumbers,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text("加权百分制", style = MaterialTheme.typography.labelSmall)
                                        Text(
                                            summary.weightedPercentage?.let { String.format(Locale.US, "%.2f", it) } ?: "--",
                                            style = MaterialTheme.typography.headlineSmall.tabularNumbers,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    Column {
                                        Text("已获/计绩学分", style = MaterialTheme.typography.labelSmall)
                                        Text(
                                            if (termItems.isEmpty()) "--"
                                            else "${formatNumber(summary.earnedCredits)}/${formatNumber(summary.gpaCredits)}",
                                            style = MaterialTheme.typography.titleLarge.tabularNumbers,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                val official = snapshot?.officialGpa
                                val coverage = snapshot?.coverageNote.orEmpty()
                                val detailNote = buildList {
                                    if (official != null && effectiveTerm == null) {
                                        add("教务原值 GPA：${String.format(Locale.US, "%.3f", official)}")
                                    }
                                    if (coverage.isNotBlank()) add(coverage)
                                }.joinToString(" · ")
                                if (detailNote.isNotBlank()) {
                                    Text(
                                        detailNote,
                                        style = MaterialTheme.typography.labelSmall.tabularNumbers,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    error?.let { msg ->
                        item("error") {
                            StatusBanner(
                                StatusTone.Error,
                                msg,
                                action = blockedUrl?.let { blocked ->
                                    UiAction("外部打开") {
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, blocked.toUri())) }
                                    }
                                },
                            )
                        }
                    }

                    item("connection") {
                        CampusConnectionActions(
                            entry = OfficialGradeRepository.SHEET_URL,
                            loading = pageLoading || fetching,
                            failed = error != null,
                            onReload = { url -> browser?.loadUrl(url) },
                        )
                    }

                    if (isCasLogin && !showBrowser) {
                        item("native-login") {
                            val scroll = rememberScrollState()
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                            ) {
                                Column(Modifier.padding(Spacing.md)) {
                                    Text("登录翱翔教务查看成绩", style = MaterialTheme.typography.titleSmall)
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
                        }
                    }

                    if (snapshot != null) {
                        item("filters") {
                            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                                if (terms.isNotEmpty()) {
                                    Row(
                                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                    ) {
                                        FilterChip(
                                            selected = effectiveTerm == null,
                                            onClick = { selectedTerm = null },
                                            label = { Text("全部学期") },
                                        )
                                        terms.forEach { term ->
                                            FilterChip(
                                                selected = effectiveTerm == term,
                                                onClick = { selectedTerm = term },
                                                label = { Text(term) },
                                            )
                                        }
                                    }
                                }
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                ) {
                                    listOf(
                                        GradeRulePreset.NWPU_2019_ALL,
                                        GradeRulePreset.REQUIRED_AND_LIMITED,
                                        GradeRulePreset.EXCLUDE_PUBLIC_AND_PE,
                                    ).forEach { preset ->
                                        FilterChip(
                                            selected = selectedPreset == preset,
                                            onClick = { selectedPreset = preset },
                                            label = { Text(presetLabel(preset)) },
                                        )
                                    }
                                }
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                ) {
                                    RetakePolicy.entries.forEach { policy ->
                                        FilterChip(
                                            selected = selectedRetake == policy,
                                            onClick = { selectedRetake = policy },
                                            label = { Text(retakeLabel(policy)) },
                                        )
                                    }
                                }
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text("搜索课程名或课程代码（仅筛选下方列表）") },
                                    supportingText = if (searchQuery.isNotBlank()) {
                                        { Text("匹配 ${filteredItems.size} / ${termItems.size} 门") }
                                    } else null,
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }

                        if (filteredItems.isEmpty()) {
                            item("empty") {
                                Text(
                                    "暂无匹配的成绩记录",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = Spacing.md),
                                )
                            }
                        } else {
                            items(filteredItems) { item ->
                                GradeItemCard(item)
                            }
                        }
                    }
                }
            }

            NwpuCampusServiceBrowser(
                serviceKey = "jwxt",
                entryUrl = OfficialGradeRepository.SHEET_URL,
                modifier = Modifier.fillMaxWidth().height(if (showBrowser) 400.dp else 1.dp),
                isServicePage = { url -> url != null && (OfficialGradeRepository.isSheet(url) || NwpuAuthPolicy.isJwxtSsoReturn(url)) },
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
                        OfficialGradeRepository.isSheet(url) || NwpuAuthPolicy.isJwxtSsoReturn(url) -> refreshGrades(view)
                    }
                },
                onPageFailure = {
                    pageLoading = false
                    error = it
                },
            )
        }
    }
}

@Composable
private fun GradeItemCard(item: GradeItem) {
    val failed = NwpuGradeCalculator.isFailing(item)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    item.courseName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(
                    item.term.takeIf(String::isNotBlank),
                    item.courseType.takeIf(String::isNotBlank),
                    item.examType.takeIf(String::isNotBlank),
                    item.credits?.let { "${formatNumber(it)} 学分" },
                    item.gradePoint?.let { "绩点 ${formatNumber(it)}" },
                ).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        meta,
                        style = MaterialTheme.typography.labelSmall.tabularNumbers,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            StatusLabel(
                text = item.score.ifBlank { "--" },
                tone = if (failed) StatusTone.Error else StatusTone.Success,
            )
        }
    }
}

private fun presetLabel(preset: GradeRulePreset): String = when (preset) {
    GradeRulePreset.NWPU_2019_ALL -> "全部课程"
    GradeRulePreset.REQUIRED_AND_LIMITED -> "必修/限选"
    GradeRulePreset.EXCLUDE_PUBLIC_AND_PE -> "去公选体育"
    GradeRulePreset.CUSTOM -> "自定义"
}

private fun retakeLabel(policy: RetakePolicy): String = when (policy) {
    RetakePolicy.FINAL_CAP_1 -> "重修及格按 1.0"
    RetakePolicy.FIRST_ATTEMPT_ONLY -> "仅计首次修读"
    RetakePolicy.HIGHEST_SCORE -> "按最高成绩"
}

private fun formatNumber(value: Double): String {
    val formatted = String.format(Locale.US, "%.2f", value)
    return formatted.trimEnd('0').trimEnd('.')
}
