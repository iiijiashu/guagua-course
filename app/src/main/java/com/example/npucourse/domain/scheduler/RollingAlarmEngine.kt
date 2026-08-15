package com.example.npucourse.domain.scheduler

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.notification.AlarmRescheduleReceiver
import com.example.npucourse.notification.CourseAlarmReceiver
import java.util.Calendar

object RollingAlarmEngine {

    private const val PREFS_NAME = "rolling_alarm_registry"
    private const val KEY_SCHEDULED_URIS = "scheduled_uris"
    private const val ROLLING_WINDOW_HOURS = 48

    /**
     * 检查系统是否赋予了精确闹钟权限 (Android 12+)
     */
    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        return alarmManager?.canScheduleExactAlarms() == true
    }

    /**
     * 核心算法：仅向系统注册未来 48 小时内的课程提醒（滑动窗口机制）
     */
    fun scheduleRollingWindow(
        context: Context,
        courses: List<Course>,
        semester: Semester,
        reminderMinutes: Int
    ) {
        cancelAll(context)
        if (reminderMinutes < 0 || !canScheduleExactAlarms(context)) return

        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val nowMillis = System.currentTimeMillis()
        val windowEndMillis = nowMillis + ROLLING_WINDOW_HOURS * 3600 * 1000L
        val scheduledUris = mutableSetOf<String>()

        // 1. 计算当前时间对应的周次与星期
        val cal = Calendar.getInstance()
        val currentDayOfWeek = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            Calendar.SUNDAY -> 7
            else -> 1
        }

        // 计算今天属于学期的第几周
        val diffFromStart = nowMillis - semester.startMillis
        val currentWeek = if (diffFromStart >= 0) {
            (diffFromStart / (7L * 24 * 3600 * 1000)).toInt() + 1
        } else 0

        // 2. 遍历今天与明天的课程候选
        for (dayOffset in 0..2) {
            val targetCal = Calendar.getInstance().apply {
                timeInMillis = nowMillis + dayOffset * 24 * 3600 * 1000L
            }
            val targetDay = when (targetCal.get(Calendar.DAY_OF_WEEK)) {
                Calendar.MONDAY -> 1
                Calendar.TUESDAY -> 2
                Calendar.WEDNESDAY -> 3
                Calendar.THURSDAY -> 4
                Calendar.FRIDAY -> 5
                Calendar.SATURDAY -> 6
                Calendar.SUNDAY -> 7
                else -> 1
            }

            val targetDiff = targetCal.timeInMillis - semester.startMillis
            val targetWeek = if (targetDiff >= 0) {
                (targetDiff / (7L * 24 * 3600 * 1000)).toInt() + 1
            } else 0

            if (targetWeek !in 1..semester.totalWeeks) continue

            val activeCoursesToday = courses.filter {
                it.weekday == targetDay && it.isActiveInWeek(targetWeek)
            }

            for (course in activeCoursesToday) {
                val startTimeStr = ScheduleConfig.getSectionStartTime(semester.campus, course.startSection)
                val courseTriggerMillis = calculateTriggerMillis(targetCal, startTimeStr, reminderMinutes)

                if (courseTriggerMillis in (nowMillis + 1000)..windowEndMillis) {
                    val uri = "npucourse://alarm/${course.id}/${targetWeek}/${targetDay}/${course.startSection}"
                    val pendingIntent = createAlarmPendingIntent(context, uri, course, startTimeStr, reminderMinutes)

                    try {
                        alarmManager.setExactAndAllowWhileIdle(
                            AlarmManager.RTC_WAKEUP,
                            courseTriggerMillis,
                            pendingIntent
                        )
                        scheduledUris.add(uri)
                    } catch (_: SecurityException) {}
                }
            }
        }

        // 3. 注册明日 00:01 的窗口推进闹钟 (Inexact)
        scheduleNextMidnightRoll(context, alarmManager)

        // 4. 保存当前注册的 URI 列表
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_SCHEDULED_URIS, scheduledUris)
            .apply()
    }

    /**
     * 每日 00:01 定时推进滑动窗口
     */
    private fun scheduleNextMidnightRoll(context: Context, alarmManager: AlarmManager) {
        val midnightCal = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 1)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val intent = Intent(context, AlarmRescheduleReceiver::class.java).apply {
            action = "com.example.npucourse.ACTION_ROLL_ALARM_WINDOW"
        }
        val pi = PendingIntent.getBroadcast(
            context,
            9001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.set(AlarmManager.RTC_WAKEUP, midnightCal.timeInMillis, pi)
    }

    private fun calculateTriggerMillis(targetDayCal: Calendar, startTime: String, reminderMinutes: Int): Long {
        val parts = startTime.split(":")
        if (parts.size != 2) return 0L
        val hour = parts[0].toIntOrNull() ?: return 0L
        val min = parts[1].toIntOrNull() ?: return 0L

        val courseTimeCal = Calendar.getInstance().apply {
            timeInMillis = targetDayCal.timeInMillis
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, min)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        return courseTimeCal.timeInMillis - (reminderMinutes * 60 * 1000L)
    }

    private fun createAlarmPendingIntent(
        context: Context,
        uriString: String,
        course: Course,
        startTime: String,
        reminderMinutes: Int
    ): PendingIntent {
        val intent = Intent(context, CourseAlarmReceiver::class.java).apply {
            data = Uri.parse(uriString)
            putExtra(CourseAlarmReceiver.EXTRA_COURSE_ID, course.id)
            putExtra(CourseAlarmReceiver.EXTRA_COURSE_NAME, course.name)
            putExtra(CourseAlarmReceiver.EXTRA_ROOM, course.room)
            putExtra(CourseAlarmReceiver.EXTRA_START_TIME, startTime)
            putExtra(CourseAlarmReceiver.EXTRA_REMINDER_MINUTES, reminderMinutes)
        }
        return PendingIntent.getBroadcast(
            context,
            uriString.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun cancelAll(context: Context) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val uris = prefs.getStringSet(KEY_SCHEDULED_URIS, emptySet()) ?: emptySet()

        for (uri in uris) {
            val intent = Intent(context, CourseAlarmReceiver::class.java).apply {
                data = Uri.parse(uri)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                uri.hashCode(),
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                alarmManager.cancel(pi)
                pi.cancel()
            }
        }

        prefs.edit().remove(KEY_SCHEDULED_URIS).apply()
    }
}
