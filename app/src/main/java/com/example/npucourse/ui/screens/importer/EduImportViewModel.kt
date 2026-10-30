package com.example.npucourse.ui.screens.importer

import android.webkit.WebView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.data.preferences.SpreadsheetMappingStore
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.data.repository.TimetableArchiveRepository
import com.example.npucourse.data.repository.TimetableReplacementPreview
import com.example.npucourse.domain.importer.*
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.Semester
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class ImportUiState(
    val selectedTab: Int = 0,
    val selectedSchoolId: String? = null,
    val isExtracting: Boolean = false,
    val isReadingFile: Boolean = false,
    val isImporting: Boolean = false,
    val previewCourses: List<Course> = emptyList(),
    val importDiff: CourseImportDiff? = null,
    val previewSemesterId: Long? = null,
    val previewComplete: Boolean = false,
    val icsIssues: List<IcsParseIssue> = emptyList(),
    val jwxtIssues: List<NwpuExtractIssue> = emptyList(),
    val spreadsheetIssues: List<SpreadsheetParseIssue> = emptyList(),
    val spreadsheetWorksheetNumbers: List<Int> = emptyList(),
    val spreadsheetSelectedWorksheet: Int? = null,
    val spreadsheetTotalWeeks: Int = 0,
    val spreadsheetNeedsWorksheet: Boolean = false,
    val spreadsheetNeedsWeeks: Boolean = false,
    val spreadsheetSelectedWeeks: Set<Int> = emptySet(),
    val records: List<ImportedRecord> = emptyList(),
    val availableClasses: List<String> = emptyList(),
    val availableDepartments: List<String> = emptyList(),
    val selectedClass: String? = null,
    val selectedClasses: Set<String> = emptySet(),
    val courseSelection: Boolean = false,
    val selectedDepartment: String? = null,
    val needsClass: Boolean = false,
    val needsMapping: Boolean = false,
    val inspection: SpreadsheetInspection? = null,
    val sourceWarnings: List<String> = emptyList(),
    val partialReplacementAcknowledged: Boolean = false,
    val errorMessage: String? = null,
    val importSuccess: Boolean = false
) {
    val busy get() = isExtracting || isReadingFile || isImporting
    val hasPreview get() = importDiff != null
    val canConfirm get() = hasPreview && !busy &&
        (previewComplete || partialReplacementAcknowledged) &&
        !needsClass && !needsMapping && !spreadsheetNeedsWorksheet && !spreadsheetNeedsWeeks
}

class EduImportViewModel(
    private val semesterRepository: SemesterRepository,
    private val settingsRepository: SettingsRepository,
    private val archiveRepository: TimetableArchiveRepository,
    private val mappingStore: SpreadsheetMappingStore
) : ViewModel() {
    val semesters = semesterRepository.allSemesters.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val targetSemester = semesterRepository.currentSemester.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    private val mutableUiState = MutableStateFlow(ImportUiState())
    val uiState = mutableUiState.asStateFlow()
    private var operation: Job? = null
    private var generation = 0L
    private var source: SpreadsheetSource? = null
    private var replacement: TimetableReplacementPreview? = null
    private var mapping: SpreadsheetColumnMapping? = null
    private var warnings: List<String> = emptyList()
    private data class SpreadsheetSource(val bytes: ByteArray, val semester: Semester)

    private fun runOperation(reading: Boolean = false, extracting: Boolean = false, block: suspend () -> Unit) {
        if (mutableUiState.value.busy) return
        val token = ++generation
        mutableUiState.update { it.copy(isReadingFile = reading, isExtracting = extracting, errorMessage = null) }
        operation = viewModelScope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (token == generation) mutableUiState.update { it.copy(errorMessage = error.message?.take(250) ?: "操作失败，请重试") }
            } finally {
                if (token == generation) mutableUiState.update { it.copy(isReadingFile = false, isExtracting = false, isImporting = false) }
            }
        }
    }

    fun selectTargetSemester(id: Long) {
        if (mutableUiState.value.busy) return
        clearPreview()
        mutableUiState.update { it.copy(selectedSchoolId = null) }
        runOperation(reading = true) {
            semesterRepository.setActiveSemester(id)
            settingsRepository.setBrowsingSemester(id)
        }
    }

    /** 新建学期并立即设为导入目标，供导入页在没有任何学期时引导用户。 */
    fun createTargetSemester(
        name: String,
        startMillis: Long,
        totalWeeks: Int,
        campus: CampusType,
        scheduleProfile: ScheduleProfile,
        schoolId: String,
        className: String
    ) {
        runOperation {
            val id = semesterRepository.insertSemester(
                Semester(
                    name = name.trim().take(60).ifBlank { "新学期" },
                    startMillis = startMillis,
                    campus = campus,
                    scheduleProfile = scheduleProfile,
                    customSchedule = if (scheduleProfile == ScheduleProfile.CUSTOM)
                        ScheduleConfig.customScheduleTemplate else emptyList(),
                    totalWeeks = totalWeeks.coerceIn(1, 30),
                    isCurrent = false,
                    schoolId = schoolId,
                    className = className.trim().take(120)
                )
            )
            semesterRepository.setActiveSemester(id)
            settingsRepository.setBrowsingSemester(id)
        }
    }

    fun selectSchool(schoolId: String) {
        if (mutableUiState.value.busy) return
        clearPreview()
        mutableUiState.update { it.copy(selectedSchoolId = schoolId) }
    }

    suspend fun saveTargetClock(id: Long, clock: List<com.example.npucourse.domain.model.SectionTime>) {
        semesterRepository.updateCustomSchedule(id, clock)
        clearPreview()
    }

    fun selectTab(index: Int) {
        if (mutableUiState.value.busy) return
        clearPreview()
        mutableUiState.update { it.copy(selectedTab = index.coerceIn(0, 1)) }
    }

    fun extractFromWebView(webView: WebView) {
        if (mutableUiState.value.busy) return
        clearPreview()
        runOperation(extracting = true) {
            val semester = requireNotNull(semesterRepository.getCurrentSemesterSync()) { "请先创建课表" }
            val schoolId = mutableUiState.value.selectedSchoolId ?: semester.schoolId
            if (schoolId == "nwpu") {
                val result = NwpuJwxtExtractor.extractFromWebView(webView, semester.id, semester.startMillis,
                    semester.totalWeeks, semester.scheduleProfile)
                preparePreview(semester, result.courses, result.issues.isEmpty())
                mutableUiState.update { it.copy(jwxtIssues = result.issues,
                    records = normalizedImportRecords(result.courses, "翱翔教务") + result.issues.mapIndexed { index, issue ->
                        diagnosticImportRecord(result.courses.size + index + 1, "翱翔教务", issue.recordNumber, issue.courseName, issue.message)
                    }) }
            } else {
                val result = SchoolWebTableExtractor.extract(webView, schoolId).getOrThrow()
                warnings = result.issues + if (!result.isComplete) listOf("网页可能分页；当前读取范围未经完整性确认") else emptyList()
                source = SpreadsheetSource(result.csv.toByteArray(Charsets.UTF_8), semester)
                parseSpreadsheetSelection(null, null)
            }
        }
    }

    fun importIcsStream(openStream: () -> InputStream?) {
        if (mutableUiState.value.busy) return
        clearPreview()
        runOperation(reading = true) {
            val semester = requireNotNull(semesterRepository.getCurrentSemesterSync()) { "请先创建课表" }
            val content = withContext(Dispatchers.IO) {
                (openStream() ?: throw IOException("无法打开日历文件")).use(IcsTextReader::read)
            }
            val parsed = withContext(Dispatchers.Default) {
                IcsTimetableParser.parse(content, semester.id, semester.startMillis, semester.totalWeeks,
                    semester.scheduleProfile, customSchedule = semester.customSchedule)
            }
            // 记录规范化涉及大列表映射，避免在主线程执行造成 ANR。
            val records = withContext(Dispatchers.Default) {
                normalizedImportRecords(parsed.courses, "ICS日历") + parsed.issues.mapIndexed { index, issue ->
                    diagnosticImportRecord(parsed.courses.size + index + 1, "ICS日历", issue.eventNumber, issue.summary, issue.message)
                }
            }
            preparePreview(semester, parsed.courses, parsed.issues.isEmpty())
            mutableUiState.update { it.copy(icsIssues = parsed.issues, records = records) }
        }
    }

    fun importSpreadsheetStream(openStream: () -> InputStream?) {
        if (mutableUiState.value.busy) return
        clearPreview()
        runOperation(reading = true) {
            val semester = requireNotNull(semesterRepository.getCurrentSemesterSync()) { "请先创建课表" }
            val bytes = withContext(Dispatchers.IO) {
                (openStream() ?: throw IOException("无法打开表格")).use(SpreadsheetTimetableParser::readInputBytes)
            }
            source = SpreadsheetSource(bytes, semester)
            parseSpreadsheetSelection(null, null)
        }
    }

    fun selectSpreadsheetWorksheet(number: Int) {
        if (mutableUiState.value.busy || number !in mutableUiState.value.spreadsheetWorksheetNumbers) return
        mapping = null
        mutableUiState.update { it.copy(selectedClass = null, selectedClasses = emptySet(), selectedDepartment = null) }
        runOperation(reading = true) { parseSpreadsheetSelection(number, null) }
    }
    fun selectSpreadsheetWeeks(weeks: Set<Int>) = runOperation(reading = true) {
        parseSpreadsheetSelection(mutableUiState.value.spreadsheetSelectedWorksheet, weeks)
    }
    fun selectSpreadsheetClass(name: String, department: String?) {
        if (mutableUiState.value.busy) return
        mutableUiState.update { it.copy(selectedClass = name, selectedDepartment = department) }
        runOperation(reading = true) {
            parseSpreadsheetSelection(mutableUiState.value.spreadsheetSelectedWorksheet, mutableUiState.value.spreadsheetSelectedWeeks.takeIf { it.isNotEmpty() })
        }
    }
    fun selectSpreadsheetCourses(names: Set<String>) {
        if (mutableUiState.value.busy || names.isEmpty()) return
        mutableUiState.update { it.copy(selectedClasses = names, selectedClass = null, selectedDepartment = null) }
        runOperation(reading = true) {
            parseSpreadsheetSelection(mutableUiState.value.spreadsheetSelectedWorksheet,
                mutableUiState.value.spreadsheetSelectedWeeks.takeIf { it.isNotEmpty() })
        }
    }
    fun applyMapping(value: SpreadsheetColumnMapping) = runOperation(reading = true) {
        mapping = value
        val signature = mutableUiState.value.inspection?.headerSignature
        parseSpreadsheetSelection(mutableUiState.value.spreadsheetSelectedWorksheet, mutableUiState.value.spreadsheetSelectedWeeks.takeIf { it.isNotEmpty() })
        if (signature != null && !mutableUiState.value.needsMapping) mappingStore.save(signature, value)
    }
    fun requestMapping() { if (!mutableUiState.value.busy) mutableUiState.update { it.copy(needsMapping = true) } }
    fun dismissMapping() { mutableUiState.update { it.copy(needsMapping = false) } }
    fun acknowledgePartial(value: Boolean) { mutableUiState.update { it.copy(partialReplacementAcknowledged = value) } }

    private suspend fun parseSpreadsheetSelection(worksheet: Int?, weeks: Set<Int>?) {
        val input = requireNotNull(source)
        val semester = requireNotNull(semesterRepository.getCurrentSemesterSync())
        check(semester == input.semester) { "课表、学期或作息已变化，请重新选择来源" }
        val state = mutableUiState.value
        suspend fun parse() = withContext(Dispatchers.Default) {
            SpreadsheetTimetableParser.parse(ByteArrayInputStream(input.bytes), semester.id, semester.totalWeeks,
                ScheduleConfig.getSchedule(semester).maxOf { it.section }, weeks, worksheet,
                options = SpreadsheetParseOptions(semesterStartMillis = semester.startMillis,
                    selectedClassNames = state.selectedClasses,
                    selectedClassName = state.selectedClass, selectedDepartment = state.selectedDepartment, columnMapping = mapping))
        }
        var parsed = parse()
        if (mapping == null && parsed.inspection != null) {
            val inspection = requireNotNull(parsed.inspection)
            mapping = mappingStore.read(inspection.headerSignature)?.copy(headerRowNumber = inspection.headerRowNumber)
            if (mapping != null) parsed = parse()
        }
        val detectedSchool = parsed.sourceSchoolId
        check(detectedSchool == null || state.selectedSchoolId == null || state.selectedSchoolId == detectedSchool) {
            "文件识别为${com.example.npucourse.domain.school.SchoolCatalog.find(detectedSchool.orEmpty())?.name ?: detectedSchool}，与所选学校不同；请先选择对应学校后重新导入"
        }
        val selecting = parsed.requiresWorksheetSelection || parsed.requiresWeekSelection || parsed.requiresClassSelection || parsed.requiresMapping
        replacement = null
        mutableUiState.update { it.copy(importDiff = null, previewCourses = emptyList(), partialReplacementAcknowledged = false) }
        val selectionWarnings = warnings + if (parsed.requiresCourseSelection)
            listOf("这是选课清单，仅包含你勾选的教学班；请核对本人全部已选课程后再替换课表。") else emptyList()
        if (!selecting) preparePreview(semester, parsed.courses, parsed.issues.isEmpty() && selectionWarnings.isEmpty() &&
            parsed.records.all { it.status == ImportedRecordStatus.SCHEDULED })
        val retainedRecords = withContext(Dispatchers.Default) {
            if (parsed.records.isNotEmpty() || selecting) retainSpreadsheetIssues(parsed.records, parsed.issues) else
                normalizedImportRecords(parsed.courses, "表格") + parsed.issues.mapIndexed { index, issue ->
                    diagnosticImportRecord(parsed.courses.size + index + 1, "表格", issue.rowNumber, issue.courseName, issue.message)
                }
        }
        mutableUiState.update { it.copy(
            selectedSchoolId = detectedSchool ?: it.selectedSchoolId,
            selectedClass = if (parsed.requiresCourseSelection) null else it.selectedClass ?: parsed.availableClasses.singleOrNull(),
            previewSemesterId = semester.id, records = retainedRecords,
            spreadsheetIssues = parsed.issues, spreadsheetWorksheetNumbers = parsed.availableWorksheetNumbers,
            spreadsheetSelectedWorksheet = worksheet ?: parsed.availableWorksheetNumbers.singleOrNull(),
            spreadsheetNeedsWorksheet = parsed.requiresWorksheetSelection, spreadsheetNeedsWeeks = parsed.requiresWeekSelection,
            spreadsheetTotalWeeks = semester.totalWeeks, spreadsheetSelectedWeeks = weeks.orEmpty(),
            availableClasses = parsed.availableClasses, availableDepartments = parsed.availableDepartments,
            needsClass = parsed.requiresClassSelection, needsMapping = parsed.requiresMapping,
            inspection = parsed.inspection, sourceWarnings = selectionWarnings, courseSelection = parsed.requiresCourseSelection
        ) }
    }

    private suspend fun preparePreview(semester: Semester, courses: List<Course>, complete: Boolean) {
        check(semesterRepository.getCurrentSemesterSync() == semester) { "目标课表已变化，请重新读取" }
        val preview = archiveRepository.previewReplacement(semester.id, courses)
        check(preview.semester == semester) { "目标课表已变化，请重新读取" }
        replacement = preview
        val conflicts = withContext(Dispatchers.Default) {
            CourseImportPlanner.plan(emptyList(), courses, semester.id).conflicts
        }
        mutableUiState.update { it.copy(previewCourses = courses, previewSemesterId = semester.id,
            previewComplete = complete, partialReplacementAcknowledged = false,
            importDiff = CourseImportDiff(preview.existingCourses.size, courses.size, courses.size, 0, 0,
                preview.existingCourses.size, conflicts.size, conflicts)) }
    }

    fun confirmImport() {
        val state = mutableUiState.value
        val preview = replacement ?: return
        if (!state.canConfirm) return
        mutableUiState.update { it.copy(isImporting = true, errorMessage = null) }
        operation = viewModelScope.launch {
            try {
                check(semesterRepository.getCurrentSemesterSync()?.id == preview.semester.id) { "目标课表已切换，请重新预览" }
                // 大记录列表的 JSON 序列化放后台线程，避免主线程 ANR。
                val recordsJson = withContext(Dispatchers.Default) { Json.encodeToString(state.records) }
                archiveRepository.replaceSemester(preview.semester.id, state.previewCourses,
                    recordsJson, preview, className = state.selectedClass, schoolId = state.selectedSchoolId)
                mutableUiState.update { it.copy(importSuccess = true) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                mutableUiState.update { it.copy(errorMessage = error.message ?: "保存失败，原课表未修改；请重新预览") }
            } finally { mutableUiState.update { it.copy(isImporting = false) } }
        }
    }

    fun clearPreview() {
        if (mutableUiState.value.isImporting) return
        generation++
        operation?.cancel()
        source = null; replacement = null; mapping = null; warnings = emptyList()
        mutableUiState.update { ImportUiState(selectedTab = it.selectedTab, selectedSchoolId = it.selectedSchoolId) }
    }
}
