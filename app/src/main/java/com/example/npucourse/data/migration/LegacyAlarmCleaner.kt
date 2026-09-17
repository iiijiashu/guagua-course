package com.example.npucourse.data.migration

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.npucourse.notification.CourseAlarmReceiver

enum class LegacyAlarmCleanupOutcome {
    CHECKING,
    NOT_PRESENT,
    CLEANED,
    PARTIAL_FAILURE,
    SERVICE_UNAVAILABLE
}

data class LegacyAlarmCleanupStatus(
    val outcome: LegacyAlarmCleanupOutcome = LegacyAlarmCleanupOutcome.CHECKING,
    val registeredCount: Int = 0,
    val cancelledCount: Int = 0,
    val alreadyAbsentCount: Int = 0,
    val remainingCount: Int = 0,
    val detail: String? = null
)

/** Cancels version 2.0.1 PendingIntents by their exact historical identity. */
object LegacyAlarmCleaner {

    private const val PREFS_NAME = "course_alarm_registry"
    private const val KEY_URIS = "scheduled_alarm_uris"
    private const val LEGACY_REQUEST_CODE = 0

    fun cleanup(context: Context): LegacyAlarmCleanupStatus {
        val appContext = context.applicationContext
        val preferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val registered = preferences.getStringSet(KEY_URIS, emptySet())?.toSet().orEmpty()
        if (registered.isEmpty()) {
            return LegacyAlarmCleanupStatus(LegacyAlarmCleanupOutcome.NOT_PRESENT)
        }
        val alarmManager = appContext.getSystemService(AlarmManager::class.java)
            ?: return LegacyAlarmCleanupStatus(
                outcome = LegacyAlarmCleanupOutcome.SERVICE_UNAVAILABLE,
                registeredCount = registered.size,
                remainingCount = registered.size,
                detail = "系统闹钟服务不可用，旧闹钟注册表保持不变"
            )

        val remaining = linkedSetOf<String>()
        var cancelled = 0
        var absent = 0
        var invalid = 0
        registered.forEach { uriString ->
            val uri = runCatching { Uri.parse(uriString) }.getOrNull()
            if (uri == null || !isLegacyCourseAlarmUri(uri)) {
                invalid++
                remaining += uriString
                return@forEach
            }
            try {
                val intent = Intent(appContext, CourseAlarmReceiver::class.java).apply {
                    data = uri
                }
                val pendingIntent = PendingIntent.getBroadcast(
                    appContext,
                    LEGACY_REQUEST_CODE,
                    intent,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                )
                if (pendingIntent == null) {
                    absent++
                } else {
                    alarmManager.cancel(pendingIntent)
                    pendingIntent.cancel()
                    cancelled++
                }
            } catch (_: RuntimeException) {
                remaining += uriString
            }
        }

        val registrySaved = if (remaining.isEmpty()) {
            preferences.edit().remove(KEY_URIS).commit()
        } else {
            preferences.edit().putStringSet(KEY_URIS, remaining).commit()
        }
        val effectiveRemaining = if (registrySaved) remaining.size else registered.size
        val complete = registrySaved && effectiveRemaining == 0
        return LegacyAlarmCleanupStatus(
            outcome = if (complete) {
                LegacyAlarmCleanupOutcome.CLEANED
            } else {
                LegacyAlarmCleanupOutcome.PARTIAL_FAILURE
            },
            registeredCount = registered.size,
            cancelledCount = cancelled,
            alreadyAbsentCount = absent,
            remainingCount = effectiveRemaining,
            detail = when {
                !registrySaved -> "旧闹钟已尝试取消，但注册表更新失败，将在下次启动重试"
                invalid > 0 -> "有 $invalid 条旧闹钟标识格式异常，未擅自处理"
                remaining.isNotEmpty() -> "仍有 ${remaining.size} 条旧闹钟待下次重试"
                else -> null
            }
        )
    }

    private fun isLegacyCourseAlarmUri(uri: Uri): Boolean =
        uri.scheme == "npucourse" &&
            uri.host == "course-reminder" &&
            uri.pathSegments.size == 2 &&
            uri.pathSegments.all { segment -> segment.toLongOrNull()?.let { it > 0 } == true }
}
