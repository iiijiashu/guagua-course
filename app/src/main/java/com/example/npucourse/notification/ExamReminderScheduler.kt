package com.example.npucourse.notification

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.npucourse.domain.model.Exam
import com.example.npucourse.domain.scheduler.RollingAlarmEngine
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class ExamReminder(val semesterId: Long, val examId: Long, val startMillis: Long, val minutesBefore: Int) {
    val triggerAtMillis: Long get() = startMillis - minutesBefore * 60_000L
    val identity: String get() = "npucourse://exam-alarm/$semesterId/$examId/$startMillis/$minutesBefore"
}

data class ExamReminderDiff(
    val cancel: Set<String>,
    val schedule: List<ExamReminder>,
    val retained: Set<String> = emptySet(),
)

object ExamReminderScheduler {
    const val ACTION_EXAM_REMINDER = "com.example.npucourse.ACTION_EXAM_REMINDER"
    val campusZone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val leads = listOf(24 * 60, 60)

    internal fun startMillis(exam: Exam): Long? = try {
        LocalDate.parse(exam.examDate).atTime(LocalTime.parse(exam.startTime)).atZone(campusZone).toInstant().toEpochMilli()
    } catch (_: DateTimeException) { null }

    fun plan(exams: List<Exam>, nowMillis: Long = System.currentTimeMillis()): List<ExamReminder> =
        exams.filter { it.id > 0 }.flatMap { exam ->
            val time = startMillis(exam) ?: return@flatMap emptyList()
            leads.map { ExamReminder(exam.semesterId, exam.id, time, it) }.filter { it.triggerAtMillis > nowMillis }
        }.distinct().sortedBy { it.triggerAtMillis }

    fun diff(
        previous: Set<String>,
        desired: List<ExamReminder>,
        force: Boolean = false,
        activeExamStarts: Map<Pair<Long, Long>, Long> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis(),
    ): ExamReminderDiff {
        val desiredIds = desired.map { it.identity }.toSet()
        val removed = previous - desiredIds
        val retained = removed.filter { identity ->
            val reminder = decodeIdentity(identity) ?: return@filter false
            activeExamStarts[reminder.semesterId to reminder.examId] == reminder.startMillis &&
                nowMillis in reminder.triggerAtMillis until reminder.startMillis
        }.toSet()
        return ExamReminderDiff(
            cancel = removed - retained,
            schedule = desired.filter { force || it.identity !in previous },
            retained = retained,
        )
    }

    internal fun decodeIdentity(identity: String): ExamReminder? {
        val prefix = "npucourse://exam-alarm/"
        if (!identity.startsWith(prefix)) return null
        val path = identity.removePrefix(prefix).split('/')
        if (path.size != 4) return null
        val reminder = ExamReminder(
            path[0].toLongOrNull() ?: return null,
            path[1].toLongOrNull() ?: return null,
            path[2].toLongOrNull() ?: return null,
            path[3].toIntOrNull() ?: return null,
        )
        return reminder.takeIf { it.semesterId > 0 && it.examId > 0 && it.minutesBefore in leads }
    }

    internal fun decode(uri: Uri?): ExamReminder? =
        uri?.takeIf { it.scheme == "npucourse" && it.host == "exam-alarm" }?.toString()?.let(::decodeIdentity)

    internal fun requestCode(identity: String) = 200_000 + Math.floorMod(identity.hashCode(), 1_000_000_000)

    private fun pending(context: Context, identity: String, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, requestCode(identity), Intent(context, CourseAlarmReceiver::class.java).apply {
            action = ACTION_EXAM_REMINDER
            data = Uri.parse(identity)
        }, flags or PendingIntent.FLAG_IMMUTABLE)

    @Synchronized
    fun reconcile(context: Context, exams: List<Exam>, force: Boolean = false) {
        val manager = requireNotNull(context.getSystemService(AlarmManager::class.java))
        val prefs = context.getSharedPreferences("exam_reminders", Context.MODE_PRIVATE)
        val nowMillis = System.currentTimeMillis()
        val desired = plan(exams, nowMillis)
        val activeStarts = exams.filter { it.id > 0 }.mapNotNull { exam ->
            startMillis(exam)?.let { (exam.semesterId to exam.id) to it }
        }.toMap()
        val previous = prefs.getStringSet("pending", emptySet()).orEmpty().toSet()
        // A crash after the write-ahead commit must retry registration even if the IDs match.
        val delta = diff(previous, desired, force || prefs.getBoolean("dirty", false), activeStarts, nowMillis)
        if (delta.cancel.isEmpty() && delta.schedule.isEmpty() && !prefs.getBoolean("dirty", false)) return
        val ids = desired.map { it.identity }.toSet() + delta.retained
        check(prefs.edit().putStringSet("pending", previous + ids).putBoolean("dirty", true).commit())
        for (identity in delta.cancel) {
            pending(context, identity, PendingIntent.FLAG_NO_CREATE)?.let { manager.cancel(it); it.cancel() }
        }
        val exact = RollingAlarmEngine.canScheduleExactAlarms(context)
        for (alarm in delta.schedule) {
            val pi = requireNotNull(pending(context, alarm.identity, PendingIntent.FLAG_UPDATE_CURRENT))
            if (exact) try {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.triggerAtMillis, pi)
                continue
            } catch (_: SecurityException) { /* Exact alarm permission changed during registration. */ }
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.triggerAtMillis, pi)
        }
        check(prefs.edit().putStringSet("pending", ids).remove("dirty").commit())
    }
}
