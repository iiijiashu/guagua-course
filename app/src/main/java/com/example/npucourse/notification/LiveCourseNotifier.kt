package com.example.npucourse.notification

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.npucourse.MainActivity
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.Semester
import kotlinx.coroutines.runBlocking
import java.time.ZonedDateTime

object LiveCourseNotifier {
    private const val LIVE_CHANNEL_ID = "npucourse_live_capsule"
    private const val LIVE_NOTIF_ID = 8888
    internal const val ACTION_TRANSITION = "com.example.npucourse.LIVE_COURSE_TRANSITION"

    fun canShowNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.getNotificationChannel(LIVE_CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun cancelLiveCapsule(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(LIVE_NOTIF_ID)
    }

    fun stop(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(transitionIntent(context))
        cancelLiveCapsule(context)
    }

    internal fun reconcile(
        context: Context,
        courses: List<Course>,
        semester: Semester,
        overrides: List<CourseOverride>,
        settings: AppSettings,
        now: ZonedDateTime = ZonedDateTime.now()
    ) {
        if (!settings.enableLiveNotification) {
            stop(context)
            return
        }
        val plan = LiveCoursePlanner.plan(courses, semester, overrides, now)
        val alarmManager = context.getSystemService(AlarmManager::class.java)
            ?: error("AlarmManager unavailable")
        val operation = transitionIntent(context)
        // A precise course boundary is user-facing. No exact permission: a delayed
        // inexact transition remains useful, and must never be advertised as exact.
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.nextChangeMillis, operation)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.nextChangeMillis, operation)
            }
        } catch (error: SecurityException) {
            Log.w("LiveCourseNotifier", "Exact permission changed; using inexact transition", error)
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.nextChangeMillis, operation)
        }
        show(context, plan.card, now.toInstant().toEpochMilli(), plan.nextChangeMillis)
    }

    private fun transitionIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, LIVE_NOTIF_ID,
        Intent(context, LiveCourseTransitionReceiver::class.java).setAction(ACTION_TRANSITION),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun show(context: Context, card: LiveCourseCard?, nowMillis: Long, nextChangeMillis: Long) {
        if (card == null || !canShowNotifications(context)) {
            cancelLiveCapsule(context)
            return
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(
            LIVE_CHANNEL_ID, "当前与下节课", NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "当天首课前一小时至末课结束"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        })
        val openApp = PendingIntent.getActivity(context, 1,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val countdownTo = if (nowMillis < card.startMillis) card.startMillis else card.endMillis
        val notification = NotificationCompat.Builder(context, LIVE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .setContentTitle(card.name)
            .setContentText("${card.room} · ${card.timeLabel}")
            .setWhen(countdownTo)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setShowWhen(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openApp)
            // If Doze delays the next alarm, expire stale content at its boundary.
            .setTimeoutAfter((nextChangeMillis - nowMillis).coerceAtLeast(1))
            .build()
        try {
            manager.notify(LIVE_NOTIF_ID, notification)
        } catch (error: SecurityException) {
            Log.w("LiveCourseNotifier", "Notification permission changed", error)
        }
    }
}

class LiveCourseTransitionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != LiveCourseNotifier.ACTION_TRANSITION) return
        val appContext = context.applicationContext
        BroadcastReceiverWork.handoff(this) {
            // Persist work before database access. If the receiver's seven-second
            // deadline expires, JobScheduler can finish the single-alarm chain.
            ReminderReconcileJobService.enqueue(appContext, ReminderReconcileTrigger.COURSE_ALARM)
            try {
                runBlocking { ReminderReconcileRunner.run(appContext, ReminderReconcileTrigger.COURSE_ALARM) }
            } catch (error: Exception) {
                Log.e("LiveCourseTransition", "Course transition reconciliation failed", error)
                ReminderReconcileJobService.enqueue(appContext, ReminderReconcileTrigger.COURSE_ALARM)
            }
        }
    }
}
