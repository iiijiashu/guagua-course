package com.example.npucourse.notification

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.NpuCourseApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exact, opt-in recovery after an interrupted acceptance run; never restores settings. */
@RunWith(AndroidJUnit4::class)
class AcceptanceFixtureCleanupTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun status(text: String) = instrumentation.sendStatus(0, Bundle().apply {
        putString("stream", "ACCEPTANCE_FIXTURE_CLEANUP $text\n")
    })
    private fun <T> bounded(label: String, block: suspend () -> T): T {
        status("BEGIN $label")
        return runBlocking(Dispatchers.IO) { withTimeout(10_000) { block() } }.also { status("END $label") }
    }

    @Test(timeout = 60_000)
    fun removeOnlyExplicitlyAuthorizedFixture() {
        val args = InstrumentationRegistry.getArguments()
        val tag = args.getString("cleanupFixtureTag")
        assumeTrue("Explicit cleanupFixtureTag is required", tag != null)
        require(requireNotNull(tag).matches(Regex("NPU-BG-ACCEPT-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))) {
            "Invalid acceptance fixture tag"
        }
        val expected = args.getString("expectedCourseCount")?.toIntOrNull()
        require(expected != null && expected >= 0) { "Explicit expectedCourseCount is required" }
        val app = instrumentation.targetContext.applicationContext as NpuCourseApp
        val semester = bounded("READ_SEMESTER") { requireNotNull(app.semesterRepository.getCurrentSemesterSync()) }
        val before = bounded("READ_COURSES") { app.courseRepository.getCoursesBySemesterSync(semester.id) }
        val matching = before.filter { it.name == tag && it.note == tag }
        assertTrue("Fixture is not unique; no deletion performed", matching.size <= 1)
        assertTrue("Course baseline mismatch; no deletion performed", before.size == expected + matching.size)
        val untouched = before.filterNot { row -> matching.any { it.id == row.id } }
        matching.singleOrNull()?.let { fixture ->
            bounded("DELETE_EXACT_FIXTURE") {
                val current = app.courseRepository.getCourseById(fixture.id)
                check(current != null && current.name == tag && current.note == tag && current.semesterId == semester.id) {
                    "Fixture identity changed; refusing deletion"
                }
                app.courseRepository.deleteCourse(current)
            }
        }
        status("BEGIN REQUEST_RECONCILE")
        app.reminderCoordinator.requestReconcile(ReminderReconcileTrigger.APP_DATA_CHANGE)
        status("END REQUEST_RECONCILE")
        val after = bounded("VERIFY_COURSES") { app.courseRepository.getCoursesBySemesterSync(semester.id) }
        assertTrue("Fixture remains", after.none { it.name == tag && it.note == tag })
        assertTrue("Unexpected course count after cleanup", after.size == expected)
        assertTrue("Unrelated course changed", after.sortedBy { it.id } == untouched.sortedBy { it.id })
        status("CLEANUP PASS: exact fixture absent; expected course count and unrelated rows verified; no settings or cookies changed")
    }
}
