package com.example.npucourse.ui.screens.timetable

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.Semester
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.Calendar

@Immutable
data class TimetableUiState(
    val currentSemester: Semester? = null,
    val selectedWeek: Int = 1,
    val currentRealWeek: Int = 1,
    val courses: List<Course> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val selectedCourseForDetail: Course? = null,
    val isLoading: Boolean = true
)

class TimetableViewModel(
    private val courseRepository: CourseRepository,
    private val semesterRepository: SemesterRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(TimetableUiState())
    val uiState: StateFlow<TimetableUiState> = _uiState.asStateFlow()

    init {
        loadData()
    }

    private fun loadData() {
        viewModelScope.launch {
            // 监听当前学期
            combine(
                semesterRepository.currentSemester,
                settingsRepository.settingsFlow
            ) { semester, settings ->
                Pair(semester, settings)
            }.collect { (semester, settings) ->
                if (semester != null) {
                    val now = System.currentTimeMillis()
                    val realWeek = if (now >= semester.startMillis) {
                        ((now - semester.startMillis) / (7L * 24 * 3600 * 1000)).toInt() + 1
                    } else 1

                    _uiState.update {
                        it.copy(
                            currentSemester = semester,
                            settings = settings,
                            selectedWeek = realWeek.coerceIn(1, semester.totalWeeks),
                            currentRealWeek = realWeek.coerceIn(1, semester.totalWeeks)
                        )
                    }

                    // 监听当前学期的课程列表
                    courseRepository.getCoursesBySemester(semester.id).collect { courseList ->
                        _uiState.update {
                            it.copy(courses = courseList, isLoading = false)
                        }
                    }
                } else {
                    _uiState.update { it.copy(isLoading = false) }
                }
            }
        }
    }

    fun selectWeek(week: Int) {
        _uiState.update { it.copy(selectedWeek = week) }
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
