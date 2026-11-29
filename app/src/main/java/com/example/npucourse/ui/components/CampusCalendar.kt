package com.example.npucourse.ui.components

import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.widget.Toast
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

internal val SCHOOL_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

internal fun campusEventTime(date: LocalDate, time: String): Long? = runCatching {
    date.atTime(LocalTime.parse(time)).atZone(SCHOOL_ZONE).toInstant().toEpochMilli()
}.getOrNull()

internal fun addCampusCalendarEvent(context: Context, title: String, location: String, begin: Long?, end: Long?) {
    if (begin == null || end == null || begin >= end) return
    val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.Events.TITLE, title)
        .putExtra(CalendarContract.Events.EVENT_LOCATION, location)
        .putExtra(CalendarContract.Events.EVENT_TIMEZONE, SCHOOL_ZONE.id)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context, "未找到可用日历应用", Toast.LENGTH_SHORT).show() }
}
