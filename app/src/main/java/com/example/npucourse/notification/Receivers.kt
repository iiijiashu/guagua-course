package com.example.npucourse.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.media.AudioAttributes
import android.net.Uri
import androidx.room.withTransaction
import com.example.npucourse.data.local.AppDatabase
import android.provider.Settings
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.data.preferences.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.npucourse.MainActivity
import com.example.npucourse.domain.scheduler.RollingAlarmEngine
import com.example.npucourse.domain.scheduler.RollingAlarmPlanner

class CourseAlarmReceiver : BroadcastReceiver() {

    companion object {
        const val EXTRA_COURSE_ID = "extra_course_id"
        const val EXTRA_COURSE_NAME = "extra_course_name"
        const val EXTRA_ROOM = "extra_room"
        const val EXTRA_START_TIME = "extra_start_time"
        const val EXTRA_REMINDER_MINUTES = "extra_reminder_minutes"
        const val CHANNEL_ID = "npucourse_reminder_channel"

        /** Idempotent; called from Application.onCreate so the channel is listed in
         *  system settings even before the first reminder fires. */
        fun reminderChannelId(settings: AppSettings): String =
            if (settings.reminderSoundEnabled && settings.reminderVibrationEnabled) CHANNEL_ID
            else "${CHANNEL_ID}_s${if (settings.reminderSoundEnabled) 1 else 0}_v${if (settings.reminderVibrationEnabled) 1 else 0}"

        // Four stable channels reflect explicit preferences. Existing channels retain
        // the user's system overrides; never delete/recreate them to override mute.
        fun ensureReminderChannel(context: Context, settings: AppSettings = AppSettings()) {
            val notificationManager =
                context.getSystemService(NotificationManager::class.java) ?: return
            notificationManager.createNotificationChannel(
                NotificationChannel(
                    reminderChannelId(settings),
                    when {
                        settings.reminderSoundEnabled && settings.reminderVibrationEnabled -> "上课提醒"
                        settings.reminderSoundEnabled -> "上课提醒（声音）"
                        settings.reminderVibrationEnabled -> "上课提醒（振动）"
                        else -> "上课提醒（静音）"
                    },
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "当前课表的课前提醒与教室提示"
                    enableVibration(settings.reminderVibrationEnabled)
                    setSound(
                        if (settings.reminderSoundEnabled) Settings.System.DEFAULT_NOTIFICATION_URI else null,
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                    )
                }
            )
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ExamReminderScheduler.ACTION_EXAM_REMINDER) {
            val reminder = ExamReminderScheduler.decode(intent.data) ?: return
            val app = context.applicationContext
            BroadcastReceiverWork.handoff(this) { showExamNotification(app, reminder) }
            return
        }
        if (!intent.isValidCourseAlarm()) {
            Log.w(ALARM_TAG, "Ignored invalid course alarm intent")
            return
        }
        val courseName = intent.getStringExtra(EXTRA_COURSE_NAME) ?: return
        val room = intent.getStringExtra(EXTRA_ROOM) ?: "未填写"
        val startTime = intent.getStringExtra(EXTRA_START_TIME) ?: return
        val appContext = context.applicationContext
        // The alarm URI is unique per occurrence; hashing it keeps same-name courses
        // from overwriting each other's notifications.
        val notificationId = intent.data?.hashCode() ?: courseName.hashCode()
        BroadcastReceiverWork.handoff(this) {
            // Durable scheduling is attempted before notification delivery so a blocked
            // system notification call cannot lose the rolling-window reconciliation.
            enqueueRollingWindowReconcile(
                context = appContext,
                trigger = ReminderReconcileTrigger.COURSE_ALARM
            )
            showNotification(
                appContext,
                courseName,
                room,
                startTime,
                notificationId
            )
        }
    }

    private fun showExamNotification(context: Context, reminder: ExamReminder) {
        val now = System.currentTimeMillis()
        if (now !in reminder.triggerAtMillis until reminder.startMillis) return
        // Validate against Room at delivery, including an edit or switch immediately before the alarm.
        val db = AppDatabase.getInstance(context)
        val exam = runBlocking {
            db.withTransaction {
                if (db.semesterDao().getCurrentSemesterSync()?.id != reminder.semesterId) return@withTransaction null
                db.examDao().getExamsBySemesterSync(reminder.semesterId).firstOrNull { it.id == reminder.examId }?.toDomain()
            }
        } ?: return
        if (ExamReminderScheduler.startMillis(exam) != reminder.startMillis) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val channel = "npucourse_exam_reminders"
        manager.createNotificationChannel(NotificationChannel(channel, "考试提醒", NotificationManager.IMPORTANCE_HIGH))
        val open = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse("npucourse://exams"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val click = PendingIntent.getActivity(context, ExamReminderScheduler.requestCode(reminder.identity), open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val content = listOf(exam.examDate, exam.startTime, exam.room, exam.seatNumber.takeIf(String::isNotBlank)?.let { "座位 $it" })
            .filterNot { it.isNullOrBlank() }.joinToString(" · ")
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("考试提醒 · ${exam.courseName}")
            .setContentText(content).setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setContentIntent(click).setAutoCancel(true).build()
        try {
            manager.notify(reminder.identity, ExamReminderScheduler.requestCode(reminder.identity), notification)
        } catch (error: SecurityException) {
            Log.w(ALARM_TAG, "Exam reminder notification permission denied", error)
        }
    }

    private fun showNotification(
        context: Context,
        courseName: String,
        room: String,
        startTime: String,
        notificationId: Int
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(ALARM_TAG, "Course reminder could not be shown: notification permission denied")
            return
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            Log.w(ALARM_TAG, "Course reminder could not be shown: app notifications disabled")
            return
        }
        val notificationManager = context.getSystemService(NotificationManager::class.java) ?: return

        val settings = runBlocking { SettingsRepository(context).settingsFlow.first() }
        if (settings.reminderMinutes < 0) return
        val channelId = reminderChannelId(settings)
        ensureReminderChannel(context, settings)
        if (notificationManager.getNotificationChannel(channelId)?.importance ==
            NotificationManager.IMPORTANCE_NONE
        ) {
            Log.w(ALARM_TAG, "Course reminder could not be shown: channel disabled")
            return
        }

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = courseName
        val contentText = "$room · $startTime"
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        try {
            notificationManager.notify(notificationId, notification)
        } catch (error: SecurityException) {
            Log.e(ALARM_TAG, "Course reminder permission changed before delivery", error)
        } catch (error: RuntimeException) {
            Log.e(ALARM_TAG, "Course reminder delivery failed", error)
        }
    }
}

class AlarmRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ALLOWED_RESCHEDULE_ACTIONS) {
            Log.w(ALARM_TAG, "Ignored unexpected reschedule action")
            return
        }
        val appContext = context.applicationContext
        val trigger = intent.action.toReminderReconcileTrigger()
        BroadcastReceiverWork.handoff(this) {
            enqueueRollingWindowReconcile(context = appContext, trigger = trigger)
        }
    }
}

private fun enqueueRollingWindowReconcile(
    context: Context,
    trigger: ReminderReconcileTrigger
) {
    if (ReminderReconcileJobService.enqueue(context, trigger)) return

    val statusStore = ReminderStatusStore(context.applicationContext)
    statusStore.recordFailure(
        hasCurrentSemester = null,
        failure = ReminderReconcileFailure.SCHEDULING_FAILED,
        attempt = statusStore.beginAttempt(),
        trigger = trigger
    )
    Log.e(
        ALARM_TAG,
        "Could not enqueue alarm reconciliation job for ${trigger.name}"
    )
}

private const val ALARM_TAG = "CourseAlarmReceiver"
private fun Intent.isValidCourseAlarm(): Boolean {
    if (action != RollingAlarmEngine.ACTION_COURSE_REMINDER) return false
    val alarmUri = data ?: return false
    if (alarmUri.scheme != "npucourse" || alarmUri.host != "alarm") return false
    val path = alarmUri.pathSegments
    if (path.size != 3) return false
    val courseId = getLongExtra(CourseAlarmReceiver.EXTRA_COURSE_ID, 0L)
    val reminderMinutes = getIntExtra(CourseAlarmReceiver.EXTRA_REMINDER_MINUTES, -1)
    return courseId > 0 &&
        path[0].toLongOrNull() == courseId &&
        path[1].toLongOrNull() != null &&
        (path[2].toIntOrNull() ?: 0) > 0 &&
        reminderMinutes in 0..RollingAlarmPlanner.MAX_REMINDER_MINUTES &&
        !getStringExtra(CourseAlarmReceiver.EXTRA_COURSE_NAME).isNullOrBlank() &&
        !getStringExtra(CourseAlarmReceiver.EXTRA_START_TIME).isNullOrBlank()
}

private fun String?.toReminderReconcileTrigger(): ReminderReconcileTrigger = when (this) {
    RollingAlarmEngine.ACTION_ROLL_ALARM_WINDOW -> ReminderReconcileTrigger.MIDNIGHT_ROLLOVER
    Intent.ACTION_BOOT_COMPLETED -> ReminderReconcileTrigger.BOOT
    Intent.ACTION_TIME_CHANGED -> ReminderReconcileTrigger.CLOCK_CHANGE
    Intent.ACTION_TIMEZONE_CHANGED -> ReminderReconcileTrigger.TIMEZONE_CHANGE
    Intent.ACTION_DATE_CHANGED -> ReminderReconcileTrigger.DATE_CHANGE
    ACTION_EXACT_ALARM_PERMISSION_CHANGED ->
        ReminderReconcileTrigger.EXACT_PERMISSION_CHANGE
    // Package replacement clears all alarms just like a reboot; reschedule fully.
    Intent.ACTION_MY_PACKAGE_REPLACED -> ReminderReconcileTrigger.BOOT
    else -> ReminderReconcileTrigger.APP_DATA_CHANGE
}

private val ALLOWED_RESCHEDULE_ACTIONS = setOf(
    RollingAlarmEngine.ACTION_ROLL_ALARM_WINDOW,
    Intent.ACTION_BOOT_COMPLETED,
    Intent.ACTION_TIME_CHANGED,
    Intent.ACTION_TIMEZONE_CHANGED,
    Intent.ACTION_DATE_CHANGED,
    ACTION_EXACT_ALARM_PERMISSION_CHANGED,
    Intent.ACTION_MY_PACKAGE_REPLACED
)

private const val ACTION_EXACT_ALARM_PERMISSION_CHANGED =
    "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
