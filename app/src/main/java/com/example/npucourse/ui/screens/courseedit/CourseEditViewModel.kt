package com.example.npucourse.ui.screens.courseedit

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.importer.ParsedWeekRule
import com.example.npucourse.domain.importer.WeekRuleParser
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseColorPalette
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.WeekMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.LocalDate
import com.example.npucourse.domain.schedule.CourseEditScope
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver

private const val DEFAULT_COURSE_COLOR = CourseColorPalette.DEFAULT_COLOR_HEX

/** Editable fields persisted via SavedStateHandle so process death cannot lose a draft. */
@Serializable
private data class CourseEditDraft(
    val courseId: Long,
    val semesterId: Long,
    val name: String,
    val nameEn: String,
    val room: String,
    val teacher: String,
    val weekday: Int,
    val startSection: String,
    val endSection: String,
    val startWeek: String,
    val endWeek: String,
    val weekMode: WeekMode,
    val customWeeks: String,
    val isLabBlock: Boolean,
    val credit: String,
    val note: String,
    val colorHex: Long,
    val startTime: String = "",
    val endTime: String = "",
    val editWeek: String = "1",
    val scope: CourseEditScope = CourseEditScope.ALL
)

@Immutable
data class CourseEditUiState(
    val courseId: Long,
    val semesterId: Long,
    val semesterWeekCount: Int = 20,
    val semesterSectionCount: Int = 13,
    val name: String = "",
    val nameEn: String = "",
    val room: String = "",
    val teacher: String = "",
    val weekday: Int = 1,
    val startSection: String = "1",
    val endSection: String = "2",
    val startWeek: String = "1",
    val endWeek: String = "20",
    val weekMode: WeekMode = WeekMode.EVERY,
    val customWeeks: String = "",
    val isLabBlock: Boolean = false,
    val credit: String = "",
    val note: String = "",
    val colorHex: Long = DEFAULT_COURSE_COLOR,
    val startTime: String = "",
    val endTime: String = "",
    val editWeek: String = "1",
    val scope: CourseEditScope = CourseEditScope.ALL,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val canEdit: Boolean = true,
    val errorMessage: String? = null
)

enum class CourseField {
    NAME,
    NAME_EN,
    ROOM,
    TEACHER,
    START_SECTION,
    END_SECTION,
    START_TIME,
    END_TIME,
    EDIT_WEEK,
    START_WEEK,
    END_WEEK,
    CUSTOM_WEEKS,
    CREDIT,
    NOTE
}

sealed interface CourseEditIntent {
    data class ChangeScope(val scope: CourseEditScope) : CourseEditIntent
    data class ChangeColor(val colorHex: Long) : CourseEditIntent
    data class ChangeText(val field: CourseField, val value: String) : CourseEditIntent
    data class ChangeWeekday(val weekday: Int) : CourseEditIntent
    data class ChangeWeekMode(val weekMode: WeekMode) : CourseEditIntent
    data class ChangeLabBlock(val enabled: Boolean) : CourseEditIntent
    data object Save : CourseEditIntent
}

class CourseEditViewModel(
    private val courseRepository: CourseRepository,
    private val semesterRepository: SemesterRepository,
    courseId: Long,
    semesterId: Long,
    private val savedStateHandle: SavedStateHandle,
    private val requestedWeek: Int? = null
) : ViewModel() {

    private val draftJson = Json { ignoreUnknownKeys = true }
    private var loadedCourse: Course? = null

    private val _uiState = MutableStateFlow(
        CourseEditUiState(courseId = courseId, semesterId = semesterId)
    )
    val uiState: StateFlow<CourseEditUiState> = _uiState.asStateFlow()

    init {
        loadCourse()
    }

    fun onIntent(intent: CourseEditIntent) {
        when (intent) {
            is CourseEditIntent.ChangeScope -> updateEditableState { it.copy(scope = intent.scope) }
            is CourseEditIntent.ChangeColor -> {
                if (intent.colorHex in 0xFF000000L..0xFFFFFFFFL) {
                    updateEditableState { it.copy(colorHex = intent.colorHex) }
                } else if (!_uiState.value.isLoading && !_uiState.value.isSaving && _uiState.value.canEdit) {
                    _uiState.update { it.copy(errorMessage = "请选择不透明颜色，或输入六位 HEX 色值") }
                }
            }
            is CourseEditIntent.ChangeText -> changeText(intent.field, intent.value)
            is CourseEditIntent.ChangeWeekday -> updateEditableState {
                it.copy(weekday = intent.weekday.coerceIn(1, 7))
            }
            is CourseEditIntent.ChangeWeekMode -> updateEditableState {
                it.copy(weekMode = intent.weekMode)
            }
            is CourseEditIntent.ChangeLabBlock -> updateEditableState {
                it.copy(isLabBlock = intent.enabled)
            }
            CourseEditIntent.Save -> saveCourse()
        }
    }

    private fun loadCourse() {
        viewModelScope.launch {
            try {
                val state = _uiState.value
                val semester = semesterRepository.getSemesterById(state.semesterId)
                    ?: throw IllegalStateException("学期不存在或已被删除")
                val maxWeeks = semester.totalWeeks.coerceIn(1, 30)
                val scheduleDate = Instant.ofEpochMilli(semester.startMillis)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDate()
                val maxSections = ScheduleConfig.getSchedule(
                    semester,
                    scheduleDate
                ).size

                if (state.courseId == 0L) {
                    _uiState.update {
                        applyDraftIfPresent(
                            it.copy(
                                semesterWeekCount = maxWeeks,
                                semesterSectionCount = maxSections,
                                endWeek = maxWeeks.toString(),
                                isLoading = false
                            )
                        )
                    }
                    return@launch
                }

                var course = courseRepository.getCourseById(state.courseId)
                    ?: throw IllegalStateException("课程不存在或已被删除")
                if (course.semesterId != state.semesterId) {
                    throw IllegalStateException("课程与当前学期不匹配")
                }
                loadedCourse = course
                val editingWeek = (requestedWeek ?: CourseOccurrenceResolver.weekFor(semester, LocalDate.now()) ?: 1).coerceIn(1, maxWeeks)
                val occurrence = courseRepository.getCourseOverrides(course.id).lastOrNull { it.week == editingWeek }
                if (occurrence != null && !occurrence.isCancelled) course = course.copy(
                    weekday = occurrence.targetDay, startSection = occurrence.targetStartSection,
                    endSection = occurrence.targetEndSection, room = occurrence.targetRoom ?: course.room,
                    startTime = occurrence.startTime, endTime = occurrence.endTime)

                _uiState.value = applyDraftIfPresent(
                    CourseEditUiState(
                        courseId = course.id,
                        semesterId = course.semesterId,
                        semesterWeekCount = maxWeeks,
                        semesterSectionCount = maxSections,
                        name = course.name,
                        nameEn = course.nameEn.orEmpty(),
                        room = course.room,
                        teacher = course.teacher,
                        weekday = course.weekday,
                        startSection = course.startSection.toString(),
                        endSection = course.endSection.toString(),
                        startWeek = course.startWeek.toString(),
                        endWeek = course.endWeek.toString(),
                        weekMode = course.weekMode,
                        customWeeks = WeekRuleParser.formatCustomWeeks(course.customWeeks),
                        isLabBlock = course.isLabBlock,
                        credit = course.credit.takeIf { it > 0f }?.toString().orEmpty(),
                        note = course.note,
                        colorHex = course.colorHex,
                        startTime = course.startTime.orEmpty(),
                        endTime = course.endTime.orEmpty(),
                        editWeek = editingWeek.toString(),
                        scope = if (requestedWeek != null) CourseEditScope.ONCE else CourseEditScope.ALL,
                        isLoading = false
                    )
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        canEdit = false,
                        errorMessage = error.message ?: "无法读取课程"
                    )
                }
            }
        }
    }

    private fun changeText(field: CourseField, rawValue: String) {
        updateEditableState { state ->
            when (field) {
                CourseField.NAME -> state.copy(name = rawValue)
                CourseField.NAME_EN -> state.copy(nameEn = rawValue)
                CourseField.ROOM -> state.copy(room = rawValue)
                CourseField.TEACHER -> state.copy(teacher = rawValue)
                CourseField.START_SECTION -> state.copy(startSection = rawValue.onlyDigits(2))
                CourseField.END_SECTION -> state.copy(endSection = rawValue.onlyDigits(2))
                CourseField.START_TIME -> state.copy(startTime = rawValue.take(5))
                CourseField.END_TIME -> state.copy(endTime = rawValue.take(5))
                CourseField.EDIT_WEEK -> state.copy(editWeek = rawValue.onlyDigits(2))
                CourseField.START_WEEK -> state.copy(startWeek = rawValue.onlyDigits(2))
                CourseField.END_WEEK -> state.copy(endWeek = rawValue.onlyDigits(2))
                CourseField.CUSTOM_WEEKS -> state.copy(customWeeks = rawValue.take(120))
                CourseField.CREDIT -> state.copy(credit = rawValue.decimalNumber(5))
                CourseField.NOTE -> state.copy(note = rawValue.take(500))
            }
        }
    }

    private fun updateEditableState(transform: (CourseEditUiState) -> CourseEditUiState) {
        val state = _uiState.value
        if (state.isLoading || state.isSaving || !state.canEdit) return
        _uiState.update {
            val next = transform(it).copy(errorMessage = null)
            persistDraft(next)
            next
        }
    }

    private fun persistDraft(state: CourseEditUiState) {
        val draft = CourseEditDraft(
            courseId = state.courseId,
            semesterId = state.semesterId,
            name = state.name,
            nameEn = state.nameEn,
            room = state.room,
            teacher = state.teacher,
            weekday = state.weekday,
            startSection = state.startSection,
            endSection = state.endSection,
            startWeek = state.startWeek,
            endWeek = state.endWeek,
            weekMode = state.weekMode,
            customWeeks = state.customWeeks,
            isLabBlock = state.isLabBlock,
            credit = state.credit,
            note = state.note,
            colorHex = state.colorHex,
            startTime = state.startTime,
            endTime = state.endTime,
            editWeek = state.editWeek,
            scope = state.scope
        )
        savedStateHandle[KEY_DRAFT] = runCatching { draftJson.encodeToString(draft) }
            .getOrNull() ?: return
    }

    /** Restores an unsaved draft after process death; transient flags are never restored. */
    private fun applyDraftIfPresent(state: CourseEditUiState): CourseEditUiState {
        val raw = savedStateHandle.get<String>(KEY_DRAFT) ?: return state
        val draft = runCatching { draftJson.decodeFromString<CourseEditDraft>(raw) }
            .getOrNull() ?: return state
        if (draft.courseId != state.courseId || draft.semesterId != state.semesterId) return state
        return state.copy(
            name = draft.name,
            nameEn = draft.nameEn,
            room = draft.room,
            teacher = draft.teacher,
            weekday = draft.weekday,
            startSection = draft.startSection,
            endSection = draft.endSection,
            startWeek = draft.startWeek,
            endWeek = draft.endWeek,
            weekMode = draft.weekMode,
            customWeeks = draft.customWeeks,
            isLabBlock = draft.isLabBlock,
            credit = draft.credit,
            note = draft.note,
            colorHex = draft.colorHex,
            startTime = draft.startTime,
            endTime = draft.endTime,
            editWeek = draft.editWeek,
            scope = draft.scope
        )
    }

    private fun saveCourse() {
        val state = _uiState.value
        if (state.isLoading || state.isSaving || !state.canEdit) return
        val course = buildValidatedCourse() ?: return

        _uiState.update { it.copy(isSaving = true, errorMessage = null) }
        viewModelScope.launch {
            try {
                if (course.id == 0L) {
                    courseRepository.insertCourse(course.copy(isLocallyModified = true))
                } else {
                    courseRepository.applyScopedEdit(requireNotNull(loadedCourse), course, state.scope,
                        state.editWeek.toInt(), state.semesterWeekCount)
                }
                savedStateHandle.remove<String>(KEY_DRAFT)
                _uiState.update { it.copy(isSaving = false, isSaved = true) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(isSaving = false, errorMessage = if (error is IllegalStateException || error is IllegalArgumentException)
                        error.message ?: "保存失败，请重新打开课程" else "保存失败，请稍后重试")
                }
            }
        }
    }

    private fun buildValidatedCourse(): Course? {
        val state = _uiState.value
        val name = state.name.trim()
        if (name.isEmpty()) return validationFailure("请填写课程名称")
        val startTime = state.startTime.trim().ifEmpty { null }
        val endTime = state.endTime.trim().ifEmpty { null }
        ScheduleConfig.validateTimeRange(startTime, endTime)?.let { return validationFailure(it) }
        if (state.editWeek.toIntOrNull() !in 1..state.semesterWeekCount) return validationFailure("调课周次超出学期范围")

        val startSection = state.startSection.toIntOrNull()
        val endSection = state.endSection.toIntOrNull()
        val maxSections = state.semesterSectionCount
        if (startSection == null || endSection == null ||
            startSection !in 1..maxSections || endSection !in 1..maxSections
        ) {
            return validationFailure("节次必须在 1 到 $maxSections 之间")
        }
        if (startSection > endSection) return validationFailure("结束节次不能早于开始节次")

        val maxWeeks = state.semesterWeekCount
        val declaredStartWeek = state.startWeek.toIntOrNull()
        val declaredEndWeek = state.endWeek.toIntOrNull()
        if (declaredStartWeek == null || declaredEndWeek == null ||
            declaredStartWeek !in 1..maxWeeks || declaredEndWeek !in 1..maxWeeks
        ) {
            return validationFailure("周次必须在 1 到 $maxWeeks 之间")
        }
        if (declaredStartWeek > declaredEndWeek) return validationFailure("结束周不能早于开始周")

        val customRule = if (state.weekMode == WeekMode.CUSTOM) {
            WeekRuleParser.parse(state.customWeeks)
                ?: return validationFailure("自定义周次格式无效，例如：1-4, 7-10, 14")
        } else null
        val activeCustomWeeks = customRule?.activeWeeks().orEmpty()
        if (activeCustomWeeks.any { it !in 1..maxWeeks }) {
            return validationFailure("自定义周次不能超过第 $maxWeeks 周")
        }

        val parsedCredit = state.credit.takeIf(String::isNotBlank)?.toFloatOrNull()
        if (state.credit.isNotBlank() && parsedCredit == null) {
            return validationFailure("学分格式无效")
        }
        val credit = parsedCredit ?: 0f
        if (credit !in 0f..30f) return validationFailure("学分必须在 0 到 30 之间")

        return Course(
            id = state.courseId,
            semesterId = state.semesterId,
            name = name,
            nameEn = state.nameEn.trim().takeIf(String::isNotEmpty),
            room = state.room.trim().ifEmpty { "未填写" },
            teacher = state.teacher.trim().ifEmpty { "未填写" },
            weekday = state.weekday,
            startSection = startSection,
            endSection = endSection,
            startWeek = customRule?.startWeek ?: declaredStartWeek,
            endWeek = customRule?.endWeek ?: declaredEndWeek,
            weekMode = state.weekMode,
            customWeeks = activeCustomWeeks,
            colorHex = state.colorHex,
            isLabBlock = state.isLabBlock,
            credit = credit,
            note = state.note.trim(),
            startTime = startTime,
            endTime = endTime,
            sourceSnapshot = loadedCourse?.sourceSnapshot,
            isLocallyModified = loadedCourse?.isLocallyModified ?: true
        )
    }

    private fun validationFailure(message: String): Course? {
        _uiState.update { it.copy(errorMessage = message) }
        return null
    }

    /** One-shot event: consuming it prevents a replayed pop-back on activity recreation. */
    fun consumeSaved() {
        if (_uiState.value.isSaved) {
            _uiState.update { it.copy(isSaved = false) }
        }
    }

    companion object {
        private const val KEY_DRAFT = "course_edit_draft"

        fun factory(
            courseRepository: CourseRepository,
            semesterRepository: SemesterRepository,
            courseId: Long,
            semesterId: Long,
            requestedWeek: Int? = null
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                CourseEditViewModel(
                    courseRepository = courseRepository,
                    semesterRepository = semesterRepository,
                    courseId = courseId,
                    semesterId = semesterId,
                    savedStateHandle = createSavedStateHandle(),
                    requestedWeek = requestedWeek
                )
            }
        }
    }
}

private fun String.onlyDigits(maxLength: Int): String = filter(Char::isDigit).take(maxLength)

private fun String.decimalNumber(maxLength: Int): String {
    val filtered = filter { it.isDigit() || it == '.' }.take(maxLength)
    val firstDot = filtered.indexOf('.')
    return if (firstDot < 0) filtered else filtered.take(firstDot + 1) +
        filtered.drop(firstDot + 1).replace(".", "")
}

private fun ParsedWeekRule.activeWeeks(): Set<Int> = when (weekMode) {
    WeekMode.EVERY -> (startWeek..endWeek).toSet()
    WeekMode.ODD -> (startWeek..endWeek).filterTo(linkedSetOf()) { it % 2 != 0 }
    WeekMode.EVEN -> (startWeek..endWeek).filterTo(linkedSetOf()) { it % 2 == 0 }
    WeekMode.CUSTOM -> customWeeks
}
