package com.example.npucourse.ui.screens.sports

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.auth.SportsSessionStore
import com.example.npucourse.data.location.SportsLocationSource
import com.example.npucourse.data.repository.SportsAttendanceRepository
import com.example.npucourse.data.repository.SportsTerm
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.schedule.EffectiveCourseOccurrence
import com.example.npucourse.domain.sports.*
import java.time.LocalDate
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class AttendanceUiState(
    val occurrence: EffectiveCourseOccurrence? = null,
    val date: LocalDate? = null,
    val terms: List<SportsTerm> = emptyList(),
    val term: SportsTerm? = null,
    val courses: List<SportsCourse> = emptyList(),
    val course: SportsCourse? = null,
    val settings: SportsSettings? = null,
    val positions: List<AttendancePosition> = emptyList(),
    val records: List<MyRecord>? = null,
    val busy: Boolean = false,
    val loginRequired: Boolean = false,
    val message: String? = null
)

class SportsAttendanceViewModel(
    private val store: SportsSessionStore,
    private val repo: SportsAttendanceRepository,
    val location: SportsLocationSource
) : ViewModel() {
    private val mutable = MutableStateFlow(AttendanceUiState())
    val state = mutable.asStateFlow()
    private var job: Job? = null
    private var revision = NwpuSession.accountChanges.value

    init {
        viewModelScope.launch {
            NwpuSession.accountChanges.collect { value ->
                if (value != revision) {
                    revision = value
                    close()
                }
            }
        }
    }

    fun open(occurrence: EffectiveCourseOccurrence, date: LocalDate) {
        job?.cancel()
        mutable.value = AttendanceUiState(occurrence, date)
        refresh()
    }

    fun close() {
        job?.cancel()
        mutable.value = AttendanceUiState()
    }

    fun switchSportsAccount() {
        job?.cancel()
        store.clear()
        mutable.update { AttendanceUiState(it.occurrence, it.date, loginRequired = true) }
    }

    private fun perform(action: suspend () -> Unit) {
        job?.cancel()
        job = viewModelScope.launch {
            mutable.update { it.copy(busy = true, message = null) }
            try {
                action()
                mutable.update { it.copy(busy = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SportsLoginRequired) {
                mutable.update { AttendanceUiState(it.occurrence, it.date, loginRequired = true, message = e.message) }
            } catch (e: Exception) {
                val message = if (e is SportsDataError) e.message else "暂时无法读取体育服务，请重试或打开官方 App"
                mutable.update { it.copy(busy = false, message = message) }
            }
        }
    }

    fun login(user: String, password: String, province: String, code: String) = perform {
        val accountRevision = NwpuSession.accountChanges.value
        val session = repo.login(user, password, province, code)
        currentCoroutineContext().ensureActive()
        if (accountRevision != NwpuSession.accountChanges.value) return@perform
        store.saveVerified(session)
        mutable.update { AttendanceUiState(it.occurrence, it.date, busy = true) }
        loadTerms()
    }

    fun refresh() {
        if (mutable.value.occurrence == null) return
        perform {
            val selected = mutable.value.course
            val term = mutable.value.term
            when {
                selected != null -> loadCourse(selected)
                term != null -> loadCourses(term)
                else -> loadTerms()
            }
        }
    }

    private suspend fun loadTerms() {
        val terms = repo.terms()
        mutable.update { it.copy(terms = terms, message = if (terms.isEmpty()) "体育系统未返回学期" else null) }
        terms.singleOrNull()?.let { loadCourses(it) }
    }

    fun selectTerm(term: SportsTerm) = perform { loadCourses(term) }
    private suspend fun loadCourses(term: SportsTerm) {
        val occurrence = mutable.value.occurrence ?: return
        mutable.update { AttendanceUiState(occurrence, it.date, it.terms, term, busy = true) }
        val courses = repo.courses(term)
        val matches = SportsAttendance.matchCourse(occurrence, courses)
        mutable.update { it.copy(courses = matches.ifEmpty { courses },
            message = if (courses.isEmpty()) "该学期没有体育课程" else null) }
        SportsAttendance.uniqueMatch(occurrence, matches)?.let { loadCourse(it) }
    }

    fun selectCourse(course: SportsCourse) = perform { loadCourse(course) }
    private suspend fun loadCourse(course: SportsCourse) {
        mutable.update { it.copy(course = course, settings = null, positions = emptyList(), records = null) }
        val settings = repo.settings(course)
        val positions = repo.positions(course)
        mutable.update { it.copy(settings = settings, positions = positions) }
        val records = repo.myRecords(course)
        mutable.update { it.copy(records = records) }
    }
}
