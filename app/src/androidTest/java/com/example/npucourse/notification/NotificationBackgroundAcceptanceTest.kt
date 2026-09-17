package com.example.npucourse.notification

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicReference
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.MainActivity
import com.example.npucourse.NpuCourseApp
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.WeekMode
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in real-package acceptance: -e runNotificationBackground true.
 * Preserves existing courses/settings and never reads or changes school cookies.
 * Proves actual posted notification survival after HOME and the exact owned activity finishing;
 * does not claim swipe-away, force-stop, process death, Doze or reboot acceptance.
 */
@RunWith(AndroidJUnit4::class)
class NotificationBackgroundAcceptanceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app get() = context.applicationContext as NpuCourseApp
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    private fun status(message: String) {
        instrumentation.sendStatus(0, Bundle().apply {
            putString("stream", "NOTIFICATION_BACKGROUND_ACCEPTANCE $message\n")
        })
    }

    private fun prerequisite(condition: Boolean, reason: String) {
        if (!condition) status("SKIPPED: $reason")
        assumeTrue(reason, condition)
    }

    @Test(timeout = 90_000)
    fun actualOngoingCardSurvivesHomeAndActivityFinish() {
        status("BEGIN PREREQUISITES")
        prerequisite(InstrumentationRegistry.getArguments().getString("runNotificationBackground") == "true",
            "explicit runNotificationBackground=true is required")
        prerequisite(Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
            "notification permission is unavailable")
        prerequisite(manager.areNotificationsEnabled(), "application notifications are blocked")
        prerequisite(manager.getNotificationChannel(LIVE_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE,
            "live course channel is blocked")
        prerequisite(Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms(),
            "exact alarm permission is unavailable")

        status("END PREREQUISITES")
        val semester = ioStep("READ_SEMESTER") { app.semesterRepository.getCurrentSemesterSync() }
        prerequisite(semester != null, "there is no current semester")
        val currentSemester = requireNotNull(semester)
        val now = ZonedDateTime.now()
        val week = CourseOccurrenceResolver.weekFor(currentSemester, now.toLocalDate(), now.zone)
        prerequisite(week != null, "today is outside the current semester")
        val currentWeek = requireNotNull(week)
        val originalCourses = ioStep("READ_COURSES") { app.courseRepository.getCoursesBySemesterSync(currentSemester.id) }
        val originalOverrides = ioStep("READ_OVERRIDES") { app.courseOverrideRepository.getOverridesBySemesterSync(currentSemester.id) }
        val originalSettings = ioStep("READ_SETTINGS") { app.settingsRepository.settingsFlow.first() }
        val tag = "NPU-BG-ACCEPT-${UUID.randomUUID()}"
        status("FIXTURE_TAG $tag") // Synthetic recovery token only; no real course data.
        val schedule = ScheduleConfig.getSchedule(currentSemester.scheduleProfile, now.toLocalDate())
        val timestamp = now.toInstant().toEpochMilli()

        // Prefer one real clock section, then the shortest safe section span. Planning
        // selects a fixture that will not be hidden by a real earlier ongoing class;
        // all acceptance assertions below observe NotificationManager's posted card.
        val fixture = (1..schedule.size).asSequence().flatMap { length ->
            (0..schedule.size - length).asSequence().map { startIndex ->
                schedule[startIndex] to schedule[startIndex + length - 1]
            }
        }.mapNotNull { (startSection, endSection) ->
            val start = now.toLocalDate().atTime(startSection.startMinutes / 60, startSection.startMinutes % 60)
                .atZone(now.zone).toInstant().toEpochMilli()
            val end = now.toLocalDate().atTime(endSection.endMinutes / 60, endSection.endMinutes % 60)
                .atZone(now.zone).toInstant().toEpochMilli()
            if (timestamp < start - 60 * 60_000L || timestamp >= end - SAFETY_WINDOW_MS) return@mapNotNull null
            val synthetic = Course(
                id = Long.MAX_VALUE - 1,
                semesterId = currentSemester.id,
                name = tag,
                room = FIXTURE_ROOM,
                teacher = "",
                weekday = now.dayOfWeek.value,
                startSection = startSection.section,
                endSection = endSection.section,
                startWeek = currentWeek,
                endWeek = currentWeek,
                weekMode = WeekMode.CUSTOM,
                customWeeks = setOf(currentWeek),
                note = tag
            )
            val plan = LiveCoursePlanner.plan(originalCourses + synthetic, currentSemester, originalOverrides, now)
            synthetic.takeIf { plan.card?.name == tag && plan.nextChangeMillis - timestamp >= SAFETY_WINDOW_MS }
        }.firstOrNull()
        prerequisite(fixture != null,
            "outside a safe teaching window or real meetings take priority; clock and real courses unchanged")

        var insertedId: Long? = null
        var insertAttempted = false
        var changedLiveSetting = false
        val owned = OwnedActivity(tag)
        val main = Handler(Looper.getMainLooper())
        val mainError = AtomicReference<Throwable?>()
        fun post(action: () -> Unit) {
            check(main.post { try { action() } catch(error: Throwable) { mainError.compareAndSet(null,error) } })
        }
        fun awaitOwned(label: String, condition: () -> Boolean) = step(label) {
            awaitCondition("Activity lifecycle deadline: $label", 10_000) {
                mainError.get()?.let { throw AssertionError("Main activity action failed: ${it.javaClass.simpleName}") }
                condition()
            }
        }
        app.registerActivityLifecycleCallbacks(owned)
        try {
            // First establish the exact owned activity. A blocked launch cannot orphan a course.
            status("BEGIN LAUNCH_ACTIVITY")
            // Shell launch is the user's explicit test action. Starting from the
            // instrumented background process is restricted/frozen on some OEMs.
            instrumentation.uiAutomation.executeShellCommand(
                "am start -n ${context.packageName}/${MainActivity::class.java.name} " +
                    "--es $LAUNCH_MARKER $tag -f 0x18000000"
            ).use { descriptor ->
                val reply = android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes().toString(Charsets.UTF_8) }
                check(!reply.contains("Exception") && !reply.contains("Error:")) { "Test activity shell launch failed" }
            }
            awaitOwned("AWAIT_RESUMED") { owned.resumed && owned.activity.get() != null }
            status("END LAUNCH_ACTIVITY")
            insertAttempted = true
            insertedId = ioStep("INSERT_FIXTURE") { app.courseRepository.insertCourse(requireNotNull(fixture).copy(id = 0)) }
            if (!originalSettings.enableLiveNotification) {
                changedLiveSetting = true
                ioStep("ENABLE_LIVE") { app.settingsRepository.setEnableLiveNotification(true) }
            }
            step("REQUEST_RECONCILE") { app.reminderCoordinator.requestReconcile(ReminderReconcileTrigger.APP_DATA_CHANGE) }
            step("AWAIT_POSTED_CARD") { awaitCondition("fixture notification was not posted", 15_000) { matchingCard(tag) != null } }
            assertPostedCard(tag, "foreground")

            status("BEGIN HOME")
            post { context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            awaitOwned("AWAIT_STOPPED") { owned.stopped }
            status("END HOME")
            step("VERIFY_HOME_SURVIVAL") { assertSurvives(tag, "HOME background", 4_000) }

            status("BEGIN FINISH_ACTIVITY")
            post { owned.activity.get()?.finishAndRemoveTask() }
            awaitOwned("AWAIT_DESTROYED") { owned.destroyed }
            status("END FINISH_ACTIVITY")
            step("VERIFY_FINISH_SURVIVAL") { assertSurvives(tag, "activity finished", 4_000) }
        } finally {
            // JUnit's outer timeout may interrupt this worker. Clear interruption only
            // for bounded cleanup, then restore it; never abandon a known inserted ID.
            val interrupted = Thread.interrupted()
            try {
                try {
                    val cleanupId = insertedId ?: if (insertAttempted) ioStep("RECOVER_FIXTURE_ID") {
                        val candidates = app.courseRepository.getCoursesBySemesterSync(currentSemester.id)
                            .filter { it.name == tag && it.note == tag }
                        check(candidates.size <= 1) { "Fixture identity is not unique" }
                        candidates.singleOrNull()?.id
                    } else null
                    cleanupId?.let { id ->
                        ioStep("DELETE_FIXTURE") {
                            app.courseRepository.getCourseById(id)?.let { row ->
                                check(row.name == tag && row.note == tag && row.semesterId == currentSemester.id) {
                                    "Fixture identity changed; refusing unrelated deletion"
                                }
                                app.courseRepository.deleteCourse(row)
                            }
                        }
                    }
                } finally {
                    try {
                        if (changedLiveSetting) ioStep("RESTORE_LIVE_SETTING") {
                            app.settingsRepository.setEnableLiveNotification(originalSettings.enableLiveNotification)
                        }
                    } finally {
                        step("REQUEST_CLEANUP_RECONCILE") { app.reminderCoordinator.requestReconcile(ReminderReconcileTrigger.APP_DATA_CHANGE) }
                    }
                }
                val remaining = ioStep("VERIFY_COURSES") { app.courseRepository.getCoursesBySemesterSync(currentSemester.id) }
                assertTrue("Existing timetable changed during acceptance", remaining.sortedBy { it.id } == originalCourses.sortedBy { it.id })
                assertTrue("Test live setting was not restored", ioStep("VERIFY_SETTINGS") {
                    app.settingsRepository.settingsFlow.first().enableLiveNotification
                } == originalSettings.enableLiveNotification)
                step("AWAIT_FIXTURE_REMOVAL") { awaitCondition("fixture notification remained after cleanup", 10_000) { matchingCard(tag) == null } }
                status("CLEANUP: exact fixture removed, original timetable verified, test-changed live setting restored")
            } finally {
                try {
                    if (owned.activity.get() != null && !owned.destroyed) {
                        mainError.set(null)
                        post { owned.activity.get()?.finishAndRemoveTask() }
                        awaitOwned("CLEANUP_ACTIVITY") { owned.destroyed }
                    }
                } finally {
                    main.removeCallbacksAndMessages(null)
                    app.unregisterActivityLifecycleCallbacks(owned)
                    if (interrupted) Thread.currentThread().interrupt()
                }
            }
        }
        status("PASS: real ongoing card posted in foreground, survived HOME and activity finish; no process-death claim")
    }

    private fun <T> step(label: String, block: () -> T): T {
        status("BEGIN $label")
        try { return block().also { status("END $label") } }
        catch(error: Throwable) { status("FAILED $label (${error.javaClass.simpleName})");throw error }
    }
    private fun <T> ioStep(label: String, block: suspend () -> T): T = step(label) {
        runBlocking(Dispatchers.IO) { withTimeout(10_000) { block() } }
    }

    private class OwnedActivity(private val tag: String) : Application.ActivityLifecycleCallbacks {
        val activity = AtomicReference<MainActivity?>()
        @Volatile var resumed = false
        @Volatile var stopped = false
        @Volatile var destroyed = false
        override fun onActivityCreated(candidate: Activity, state: Bundle?) {
            if(candidate is MainActivity && candidate.intent.getStringExtra(LAUNCH_MARKER) == tag)
                activity.compareAndSet(null,candidate)
        }
        override fun onActivityResumed(candidate: Activity) {
            if(candidate === activity.get()) { resumed=true;stopped=false }
        }
        override fun onActivityStopped(candidate: Activity) {
            if(candidate === activity.get()) { resumed=false;stopped=true }
        }
        override fun onActivityDestroyed(candidate: Activity) {
            if(candidate === activity.get()) { resumed=false;destroyed=true }
        }
        override fun onActivityStarted(candidate: Activity) {}
        override fun onActivityPaused(candidate: Activity) { if(candidate === activity.get()) resumed=false }
        override fun onActivitySaveInstanceState(candidate: Activity, outState: Bundle) {}
    }

    private fun matchingCard(tag: String): Notification? = manager.activeNotifications
        .firstOrNull { it.id == LIVE_ID && it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() == tag }
        ?.notification

    private fun assertPostedCard(tag: String, stage: String) {
        val notification = matchingCard(tag)
        assertTrue("Test card missing at $stage", notification != null)
        val card = requireNotNull(notification)
        assertTrue("Card is not ongoing at $stage", (card.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        assertTrue("Card has no visible icon at $stage", card.smallIcon != null)
        assertTrue("Card has no location/time text at $stage",
            card.extras.getCharSequence(Notification.EXTRA_TEXT)?.contains(FIXTURE_ROOM) == true)
        assertTrue("Card has no system countdown at $stage", card.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
            && card.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertTrue("Card countdown expired at $stage", card.`when` > System.currentTimeMillis())
        assertTrue("Card channel is blocked at $stage", manager.getNotificationChannel(card.channelId)?.importance != NotificationManager.IMPORTANCE_NONE)
    }

    private fun assertSurvives(tag: String, stage: String, durationMillis: Long) {
        val deadline = SystemClock.elapsedRealtime() + durationMillis
        do {
            assertPostedCard(tag, stage)
            SystemClock.sleep(200)
        } while (SystemClock.elapsedRealtime() < deadline)
    }

    private fun awaitCondition(failure: String, timeoutMillis: Long, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMillis
        do {
            if (condition()) return
            SystemClock.sleep(200)
        } while (SystemClock.elapsedRealtime() < deadline)
        assertTrue(failure, condition())
    }

    private companion object {
        const val LAUNCH_MARKER = "com.example.npucourse.ACCEPTANCE_ACTIVITY"
        const val LIVE_ID = 8888
        const val LIVE_CHANNEL = "npucourse_live_capsule"
        const val FIXTURE_ROOM = "后台验收地点"
        const val SAFETY_WINDOW_MS = 90_000L
    }
}
