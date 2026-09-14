package com.example.npucourse.ui.screens.timetable

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.data.repository.CourseOverrideRepository
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.Semester
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

@Immutable
data class TimetableUiState(
    val currentSemester: Semester? = null,
    val activeSemesterId: Long? = null,
    val selectedWeek: Int = 1,
    val currentRealWeek: Int = 1,
    val courses: List<Course> = emptyList(),
    val overrides: List<CourseOverride> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val selectedCourseForDetail: Course? = null,
    val isLoading: Boolean = true
)

class TimetableViewModel(
    private val courseRepository: CourseRepository,
    private val courseOverrideRepository: CourseOverrideRepository,
    private val semesterRepository: SemesterRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(TimetableUiState())
    val uiState: StateFlow<TimetableUiState> = _uiState.asStateFlow()

    /** 全部学期（按开学时间倒序），供顶栏学期切换菜单使用。 */
    val semesters: StateFlow<List<Semester>> = semesterRepository.allSemesters
        .map { list -> list.sortedByDescending(Semester::startMillis) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        loadData()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun loadData() {
        viewModelScope.launch {
            combine(
                semesterRepository.allSemesters,
                settingsRepository.browsingSemesterId,
                settingsRepository.settingsFlow
            ) { all, browsingId, settings ->
                Triple(all.firstOrNull { it.id == browsingId } ?: all.firstOrNull { it.isCurrent } ?: all.firstOrNull(),
                    all.firstOrNull { it.isCurrent }?.id, settings)
            }.flatMapLatest { (semester, activeId, settings) ->
                if (semester == null) {
                    flowOf(TimetableData(semester = null, settings = settings))
                } else {
                    combine(
                        courseRepository.getCoursesBySemester(semester.id),
                        courseOverrideRepository.getOverridesBySemester(semester.id)
                    ) { courses, overrides ->
                        TimetableData(
                            semester = semester,
                            activeSemesterId = activeId,
                            settings = settings,
                            courses = courses,
                            overrides = overrides
                        )
                    }
                }
            }.collect { data ->
                _uiState.update { previous ->
                    val semester = data.semester
                    if (semester == null) {
                        TimetableUiState(
                            settings = data.settings,
                            isLoading = false
                        )
                    } else {
                        val realWeek = calculateCurrentWeek(semester)
                        val semesterChanged = previous.currentSemester?.id != semester.id
                        previous.copy(
                            currentSemester = semester,
                            activeSemesterId = data.activeSemesterId,
                            selectedWeek = if (semesterChanged) {
                                realWeek
                            } else {
                                previous.selectedWeek.coerceIn(1, semester.totalWeeks)
                            },
                            currentRealWeek = realWeek,
                            courses = data.courses,
                            overrides = data.overrides,
                            settings = data.settings,
                            selectedCourseForDetail = previous.selectedCourseForDetail?.let { selected ->
                                selected.takeIf { data.courses.any { it.id == selected.id } }
                            },
                            isLoading = false
                        )
                    }
                }
            }
        }
    }

    fun selectWeek(week: Int) {
        _uiState.update { state ->
            val maxWeek = state.currentSemester?.totalWeeks ?: 20
            state.copy(selectedWeek = week.coerceIn(1, maxWeek))
        }
    }

    /** Browsing is deliberately independent of the semester used by reminders/widgets. */
    fun switchSemester(id: Long) {
        viewModelScope.launch {
            settingsRepository.setBrowsingSemester(id)
        }
    }

    fun makeViewedSemesterActive() {
        val id = _uiState.value.currentSemester?.id ?: return
        viewModelScope.launch { semesterRepository.setActiveSemester(id) }
    }

    suspend fun saveCustomSchedule(clock: List<com.example.npucourse.domain.model.SectionTime>) {
        val id = requireNotNull(_uiState.value.currentSemester?.id)
        semesterRepository.updateCustomSchedule(id, clock)
    }

    /** 新建学期并立即切换为当前学期。 */
    fun createSemester(
        name: String,
        startMillis: Long,
        totalWeeks: Int,
        campus: CampusType,
        scheduleProfile: ScheduleProfile
    ) {
        viewModelScope.launch {
            val id = semesterRepository.insertSemester(
                Semester(
                    name = name.trim().take(60).ifBlank { "新学期" },
                    startMillis = startMillis,
                    campus = campus,
                    scheduleProfile = scheduleProfile,
                    totalWeeks = totalWeeks.coerceIn(1, 30),
                    isCurrent = false
                )
            )
            if (semesterRepository.getCurrentSemesterSync() == null) semesterRepository.setActiveSemester(id)
            settingsRepository.setBrowsingSemester(id)
        }
    }

    fun showCourseDetail(course: Course?) {
        _uiState.update { it.copy(selectedCourseForDetail = course) }
    }

    fun deleteCourse(course: Course) {
        viewModelScope.launch {
            courseRepository.deleteCourse(course)
        }
    }
}

private data class TimetableData(
    val semester: Semester?,
    val settings: AppSettings,
    val activeSemesterId: Long? = null,
    val courses: List<Course> = emptyList(),
    val overrides: List<CourseOverride> = emptyList()
)

private fun calculateCurrentWeek(
    semester: Semester,
    nowMillis: Long = System.currentTimeMillis()
): Int {
    val rawWeek = if (nowMillis >= semester.startMillis) {
        ((nowMillis - semester.startMillis) / MILLIS_PER_WEEK).toInt() + 1
    } else {
        1
    }
    return rawWeek.coerceIn(1, semester.totalWeeks)
}

private const val MILLIS_PER_WEEK = 7L * 24 * 60 * 60 * 1000
