package com.example.npucourse.ui.screens.importer

import android.webkit.WebView
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.importer.CourseImportDiff
import com.example.npucourse.domain.importer.IcsInputTooLargeException
import com.example.npucourse.domain.importer.IcsParseIssue
import com.example.npucourse.domain.importer.IcsTextReader
import com.example.npucourse.domain.importer.IcsTimetableParser
import com.example.npucourse.domain.importer.NwpuExtractIssue
import com.example.npucourse.domain.importer.NwpuJwxtExtractor
import com.example.npucourse.domain.importer.SpreadsheetFormatException
import com.example.npucourse.domain.importer.SpreadsheetInputTooLargeException
import com.example.npucourse.domain.importer.SpreadsheetParseIssue
import com.example.npucourse.domain.importer.SpreadsheetTimetableParser
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import java.io.IOException
import java.io.InputStream
import java.io.ByteArrayInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class ImportUiState(
    val selectedTab: Int = 0,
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
    val errorMessage: String? = null,
    val importSuccess: Boolean = false
)

class EduImportViewModel(
    private val courseRepository: CourseRepository,
    private val semesterRepository: SemesterRepository
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(ImportUiState())
    val uiState: StateFlow<ImportUiState> = mutableUiState.asStateFlow()
    private data class SpreadsheetSource(val bytes: ByteArray, val semesterId: Long, val totalWeeks: Int, val maxSection: Int)
    private var spreadsheetSource: SpreadsheetSource? = null

    fun selectTab(index: Int) {
        mutableUiState.update {
            it.copy(
                selectedTab = index,
                errorMessage = null,
                icsIssues = emptyList(),
                jwxtIssues = emptyList(),
                spreadsheetIssues = emptyList()
            )
        }
    }

    fun extractFromWebView(webView: WebView) {
        if (mutableUiState.value.isExtracting) return
        mutableUiState.update {
            it.copy(isExtracting = true, errorMessage = null, jwxtIssues = emptyList())
        }
        viewModelScope.launch {
            try {
                val semester = semesterRepository.getCurrentSemesterSync()
                if (semester == null) {
                    mutableUiState.update {
                        it.copy(isExtracting = false, errorMessage = "请先创建或选择一个当前学期")
                    }
                    return@launch
                }
                val extraction = NwpuJwxtExtractor.extractFromWebView(
                    webView = webView,
                    semesterId = semester.id,
                    semesterStartMillis = semester.startMillis,
                    semesterTotalWeeks = semester.totalWeeks,
                    scheduleProfile = semester.scheduleProfile
                )
                val courses = extraction.courses
                val diff = courseRepository.previewSemesterImport(semester.id, courses)
                mutableUiState.update {
                    it.copy(
                        isExtracting = false,
                        previewCourses = courses,
                        importDiff = diff,
                        previewSemesterId = semester.id,
                        previewComplete = extraction.issues.isEmpty(),
                        jwxtIssues = extraction.issues,
                        errorMessage = null
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableUiState.update {
                    it.copy(
                        isExtracting = false,
                        errorMessage = error.localizedMessage?.takeIf(String::isNotBlank)
                            ?: "课表预览失败，请稍后重试；本地课表未修改"
                    )
                }
            }
        }
    }

    fun importIcsStream(openStream: () -> InputStream?) {
        if (mutableUiState.value.isReadingFile) return
        mutableUiState.update { it.copy(isReadingFile = true, errorMessage = null) }
        viewModelScope.launch {
            val content = try {
                withContext(Dispatchers.IO) {
                    val input = openStream() ?: throw IOException("Calendar file could not be opened")
                    input.use { IcsTextReader.read(it) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IcsInputTooLargeException) {
                mutableUiState.update {
                    it.copy(
                        isReadingFile = false,
                        errorMessage = "ICS 文件超过 2,000,000 字符的安全上限"
                    )
                }
                return@launch
            } catch (_: Exception) {
                mutableUiState.update {
                    it.copy(
                        isReadingFile = false,
                        errorMessage = "无法读取该日历文件，请检查文件权限或重新选择"
                    )
                }
                return@launch
            }
            parseIcsContent(content)
            mutableUiState.update { it.copy(isReadingFile = false) }
        }
    }

    fun importSpreadsheetStream(openStream: () -> InputStream?) {
        if (mutableUiState.value.isReadingFile) return
        spreadsheetSource = null
        mutableUiState.update {
            it.copy(
                isReadingFile = true,
                errorMessage = null,
                previewCourses = emptyList(),
                importDiff = null,
                previewSemesterId = null,
                previewComplete = false,
                spreadsheetNeedsWorksheet = false,
                spreadsheetNeedsWeeks = false,
                spreadsheetWorksheetNumbers = emptyList(),
                spreadsheetSelectedWorksheet = null,
                spreadsheetSelectedWeeks = emptySet(),
                icsIssues = emptyList(),
                spreadsheetIssues = emptyList()
            )
        }
        viewModelScope.launch {
            try {
                val semester = semesterRepository.getCurrentSemesterSync()
                if (semester == null) {
                    mutableUiState.update {
                        it.copy(isReadingFile = false, errorMessage = "当前学期不可用，请先在设置中创建或选择学期")
                    }
                    return@launch
                }
                val bytes = withContext(Dispatchers.IO) {
                    val input = openStream() ?: throw IOException("Spreadsheet could not be opened")
                    input.use(SpreadsheetTimetableParser::readInputBytes)
                }
                spreadsheetSource = SpreadsheetSource(bytes, semester.id, semester.totalWeeks,
                    ScheduleConfig.getSchedule(semester.scheduleProfile).maxOf { it.section })
                parseSpreadsheetSelection(null, null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SpreadsheetInputTooLargeException) {
                mutableUiState.update {
                    it.copy(isReadingFile = false, errorMessage = "Excel / CSV 文件超过安全大小上限")
                }
            } catch (error: SpreadsheetFormatException) {
                mutableUiState.update {
                    it.copy(isReadingFile = false, errorMessage = "无法识别课表：${error.message ?: "表格格式不支持"}")
                }
            } catch (_: Exception) {
                mutableUiState.update {
                    it.copy(isReadingFile = false, errorMessage = "无法读取 Excel / CSV 文件，请检查文件格式后重试")
                }
            }
        }
    }

    fun selectSpreadsheetWorksheet(number: Int) {
        val state = mutableUiState.value
        if (state.isReadingFile || number !in state.spreadsheetWorksheetNumbers) return
        reparseSpreadsheet(number, null)
    }

    fun selectSpreadsheetWeeks(weeks: Set<Int>) {
        val state = mutableUiState.value
        if (state.isReadingFile || weeks.isEmpty() || weeks.any { it !in 1..state.spreadsheetTotalWeeks }) return
        reparseSpreadsheet(state.spreadsheetSelectedWorksheet, weeks.toSet())
    }

    private fun reparseSpreadsheet(worksheet: Int?, weeks: Set<Int>?) {
        if (spreadsheetSource == null) return
        mutableUiState.update { it.copy(isReadingFile = true, previewCourses = emptyList(), importDiff = null,
            previewComplete = false, errorMessage = null) }
        viewModelScope.launch {
            try {
                parseSpreadsheetSelection(worksheet, weeks)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableUiState.update { it.copy(isReadingFile = false,
                    errorMessage = (error as? SpreadsheetFormatException)?.message ?: "无法重新解析表格，请重新选择文件") }
            }
        }
    }

    private suspend fun parseSpreadsheetSelection(worksheet: Int?, weeks: Set<Int>?) {
        val source = spreadsheetSource ?: return
        val current = semesterRepository.getCurrentSemesterSync()
        if (current == null || current.id != source.semesterId || current.totalWeeks != source.totalWeeks ||
            ScheduleConfig.getSchedule(current.scheduleProfile).maxOf { it.section } != source.maxSection) {
            throw SpreadsheetFormatException("学期或作息已变化，请重新选择文件")
        }
        val parsed = withContext(Dispatchers.Default) {
            SpreadsheetTimetableParser.parse(ByteArrayInputStream(source.bytes), source.semesterId,
                source.totalWeeks, source.maxSection, weeks, worksheet)
        }
        val needsSelection = parsed.requiresWeekSelection || parsed.requiresWorksheetSelection
        val courses = if (needsSelection) emptyList() else parsed.courses
        val diff = if (courses.isNotEmpty()) courseRepository.previewSemesterImport(source.semesterId, courses) else null
        mutableUiState.update { it.copy(
            isReadingFile = false,
            previewCourses = courses,
            importDiff = diff,
            previewSemesterId = source.semesterId,
            previewComplete = !needsSelection && parsed.issues.isEmpty(),
            spreadsheetIssues = parsed.issues,
            spreadsheetWorksheetNumbers = parsed.availableWorksheetNumbers,
            spreadsheetSelectedWorksheet = worksheet ?: parsed.availableWorksheetNumbers.singleOrNull(),
            spreadsheetTotalWeeks = source.totalWeeks,
            spreadsheetNeedsWorksheet = parsed.requiresWorksheetSelection,
            spreadsheetNeedsWeeks = parsed.requiresWeekSelection,
            spreadsheetSelectedWeeks = weeks.orEmpty(),
            errorMessage = null
        ) }
    }

    private suspend fun parseIcsContent(content: String) {
        // Missing-semester is an app-state problem, not a bad calendar file; surface it
        // as its own message instead of the generic format-error branch.
        val semester = semesterRepository.getCurrentSemesterSync()
        if (semester == null) {
            mutableUiState.update {
                it.copy(errorMessage = "当前学期不可用，请在设置页检查数据迁移状态后再试")
            }
            return
        }
        try {
            val parseResult = withContext(Dispatchers.Default) {
                IcsTimetableParser.parse(
                    icsContent = content,
                    semesterId = semester.id,
                    semesterStartMillis = semester.startMillis,
                    semesterTotalWeeks = semester.totalWeeks,
                    scheduleProfile = semester.scheduleProfile
                )
            }
            val courses = parseResult.courses
            val diff = courses.takeIf(List<Course>::isNotEmpty)?.let {
                courseRepository.previewSemesterImport(semester.id, it)
            }
            mutableUiState.update {
                it.copy(
                    previewCourses = courses,
                    importDiff = diff,
                    previewSemesterId = semester.id,
                    previewComplete = parseResult.issues.isEmpty(),
                    icsIssues = parseResult.issues,
                    errorMessage = if (courses.isEmpty() && parseResult.issues.isEmpty()) {
                        "ICS 中没有 VEVENT 课程事件"
                    } else null
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            mutableUiState.update {
                it.copy(errorMessage = "无法读取该日历文件，请检查格式后重试")
            }
        }
    }

    fun confirmImport() {
        val snapshot = mutableUiState.value
        val courses = snapshot.previewCourses
        if (courses.isEmpty() || snapshot.isImporting) return
        if (!snapshot.previewComplete) {
            mutableUiState.update {
                it.copy(errorMessage = "当前来源有跳过/不完整记录，为避免误删原课程，不能按完整课表替换。请修正来源后重新预览。")
            }
            return
        }
        val destinationSemesterId = snapshot.previewSemesterId ?: run {
            mutableUiState.update { it.copy(errorMessage = "预览缺少目标学期，请重新导入后再确认") }
            return
        }
        mutableUiState.update { it.copy(isImporting = true, errorMessage = null) }
        viewModelScope.launch {
            try {
                val latestDiff = courseRepository.previewSemesterImport(destinationSemesterId, courses)
                if (latestDiff != snapshot.importDiff) {
                    mutableUiState.update {
                        it.copy(
                            isImporting = false,
                            importDiff = latestDiff,
                            errorMessage = "预览后本地课表发生了变化，已刷新差异；请重新核对后再确认。"
                        )
                    }
                    return@launch
                }
                courseRepository.replaceSemesterCourses(destinationSemesterId, courses)
                mutableUiState.update { it.copy(isImporting = false, importSuccess = true) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableUiState.update {
                    it.copy(
                        isImporting = false,
                        errorMessage = "保存失败，原课表未被修改，请重试"
                    )
                }
            }
        }
    }

    fun clearPreview() {
        spreadsheetSource = null
        mutableUiState.update {
            it.copy(
                previewCourses = emptyList(),
                importDiff = null,
                previewSemesterId = null,
                previewComplete = false,
                icsIssues = emptyList(),
                jwxtIssues = emptyList(),
                spreadsheetIssues = emptyList(),
                spreadsheetWorksheetNumbers = emptyList(),
                spreadsheetSelectedWorksheet = null,
                spreadsheetTotalWeeks = 0,
                spreadsheetNeedsWorksheet = false,
                spreadsheetNeedsWeeks = false,
                spreadsheetSelectedWeeks = emptySet(),
                importSuccess = false,
                errorMessage = null
            )
        }
    }
}
