package com.example.npucourse.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.npucourse.MainActivity
import com.example.npucourse.R
import com.example.npucourse.data.local.AppDatabase
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.domain.scheduler.RollingAlarmEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

class CourseAlarmReceiver : BroadcastReceiver() {

    companion object {
        const val EXTRA_COURSE_ID = "extra_course_id"
        const val EXTRA_COURSE_NAME = "extra_course_name"
        const val EXTRA_ROOM = "extra_room"
        const val EXTRA_START_TIME = "extra_start_time"
        const val EXTRA_REMINDER_MINUTES = "extra_reminder_minutes"
        const val CHANNEL_ID = "npucourse_reminder_channel"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val courseName = intent.getStringExtra(EXTRA_COURSE_NAME) ?: "课程提醒"
        val room = intent.getStringExtra(EXTRA_ROOM) ?: "未填写"
        val startTime = intent.getStringExtra(EXTRA_START_TIME) ?: ""
        val reminderMinutes = intent.getIntExtra(EXTRA_REMINDER_MINUTES, 20)

        // 1. 发送高优先级上课提醒通知
        showNotification(context, courseName, room, startTime, reminderMinutes)

        // 2. 触发一次滑动窗口滚动（补全未来 48h 的下一个闹钟）
        CoroutineScope(Dispatchers.IO).launch {
            val db = AppDatabase.getInstance(context)
            val semester = db.semesterDao().getCurrentSemesterSync()?.toDomain() ?: return@launch
            val courses = db.courseDao().getCoursesBySemesterSync(semester.id).map { it.toDomain() }
            val settings = SettingsRepository(context).settingsFlow.firstOrNull() ?: return@launch

            RollingAlarmEngine.scheduleRollingWindow(
                context,
                courses,
                semester,
                settings.reminderMinutes
            )
        }
    }

    private fun showNotification(
        context: Context,
        courseName: String,
        room: String,
        startTime: String,
        reminderMinutes: Int
    ) {
        val notificationManager = context.getSystemService(NotificationManager::class.java) ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "上课提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "西工大课程临课前提醒与教室提示"
                enableVibration(true)
            }
            notificationManager.createNotificationChannel(channel)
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

        val title = if (reminderMinutes > 0) {
            "⏰ 还有 $reminderMinutes 分钟上课"
        } else {
            "⏰ 上课时间到了"
        }

        val contentText = "$courseName · 教室：$room ($startTime 开始)"

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        notificationManager.notify(courseName.hashCode(), notification)
    }
}

class AlarmRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        CoroutineScope(Dispatchers.IO).launch {
            val db = AppDatabase.getInstance(context)
            val semester = db.semesterDao().getCurrentSemesterSync()?.toDomain() ?: return@launch
            val courses = db.courseDao().getCoursesBySemesterSync(semester.id).map { it.toDomain() }
            val settings = SettingsRepository(context).settingsFlow.firstOrNull() ?: return@launch

            RollingAlarmEngine.scheduleRollingWindow(
                context,
                courses,
                semester,
                settings.reminderMinutes
            )
        }
    }
}
