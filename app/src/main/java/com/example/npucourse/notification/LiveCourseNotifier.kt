package com.example.npucourse.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.npucourse.MainActivity
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.Semester

object LiveCourseNotifier {

    private const val LIVE_CHANNEL_ID = "npucourse_live_capsule"
    private const val LIVE_NOTIF_ID = 8888

    /**
     * 智能判定并更新状态栏灵动通知胶囊
     */
    fun updateLiveCapsule(
        context: Context,
        courses: List<Course>,
        semester: Semester,
        currentWeek: Int,
        currentDayOfWeek: Int,
        nowMinutes: Int
    ) {
        val notificationManager = context.getSystemService(NotificationManager::class.java) ?: return

        // 查找今天活跃的课程
        val todaysCourses = courses.filter {
            it.weekday == currentDayOfWeek && it.isActiveInWeek(currentWeek)
        }.sortedBy { it.startSection }

        if (todaysCourses.isEmpty()) {
            notificationManager.cancel(LIVE_NOTIF_ID)
            return
        }

        val schedule = ScheduleConfig.getSchedule(semester.campus)

        // 寻找当前正在上的课，或下一节即将开始的课
        var activeCourse: Course? = null
        var isOngoing = false
        var nextCourse: Course? = null

        for (c in todaysCourses) {
            val startSec = schedule.firstOrNull { it.section == c.startSection } ?: continue
            val endSec = schedule.firstOrNull { it.section == c.endSection } ?: continue

            if (nowMinutes in startSec.startMinutes..endSec.endMinutes) {
                activeCourse = c
                isOngoing = true
                break
            } else if (startSec.startMinutes > nowMinutes) {
                if (nextCourse == null || startSec.startMinutes < (schedule.firstOrNull { it.section == nextCourse!!.startSection }?.startMinutes ?: 9999)) {
                    nextCourse = c
                }
            }
        }

        val targetCourse = activeCourse ?: nextCourse

        if (targetCourse == null) {
            // 今天所有课都已结束，自动静默销毁通知
            notificationManager.cancel(LIVE_NOTIF_ID)
            return
        }

        val startSec = schedule.firstOrNull { it.section == targetCourse.startSection } ?: return
        val endSec = schedule.firstOrNull { it.section == targetCourse.endSection } ?: return

        // 如果下一节课在 45 分钟以外，也不常驻打扰
        if (!isOngoing && (startSec.startMinutes - nowMinutes > 45)) {
            notificationManager.cancel(LIVE_NOTIF_ID)
            return
        }

        ensureChannel(context, notificationManager)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            1,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (isOngoing) {
            val remainMin = endSec.endMinutes - nowMinutes
            "🟢 正在上课 · 距下课 ${remainMin}m"
        } else {
            val untilStartMin = startSec.startMinutes - nowMinutes
            "⏳ 下一节课 · 还有 ${untilStartMin}m"
        }

        val content = "${targetCourse.displayShortTitle} · ${targetCourse.room} (${startSec.startTime}-${endSec.endTime})"

        val notif = NotificationCompat.Builder(context, LIVE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()

        notificationManager.notify(LIVE_NOTIF_ID, notif)
    }

    private fun ensureChannel(context: Context, manager: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                LIVE_CHANNEL_ID,
                "正在进行的课程",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "状态栏课前及上课中动态进度胶囊"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }
}
