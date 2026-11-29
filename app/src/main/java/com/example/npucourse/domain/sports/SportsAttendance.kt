package com.example.npucourse.domain.sports

import com.example.npucourse.domain.schedule.EffectiveCourseOccurrence
import org.json.JSONArray
import org.json.JSONObject

data class SportsCourse(val itemsId: String, val planId: String, val name: String, val teacher: String)
data class SportsSettings(val radiusMeters: Double, val signType: String?, val signOutType: String?)
data class AttendancePosition(val tid: String, val point: Gcj02Point)
data class MyRecord(val status: String, val time: String)
data class AttendanceFix(val point: Gcj02Point, val accuracyMeters: Double, val elapsedNanos: Long) {
    fun fresh(nowNanos: Long) = elapsedNanos > 0 && nowNanos - elapsedNanos in 0..15_000_000_000L
}
class SportsLoginRequired : IllegalStateException("请登录西工大体育后再查询")
class SportsDataError(message: String) : IllegalStateException(message)

object SportsAttendance {
    private fun malformed(field: String): Nothing = throw SportsDataError("体育服务返回的 $field 格式异常")

    fun data(raw: String): Any {
        if (raw.trimStart().startsWith("<")) throw SportsDataError("体育服务返回了网页")
        val root = try { JSONObject(raw) } catch (_: org.json.JSONException) { malformed("JSON") }
        return when (val code = root.opt("code")?.toString()?.toIntOrNull()) {
            200 -> root.opt("data")?.takeUnless { it == JSONObject.NULL } ?: malformed("data")
            2001 -> throw SportsLoginRequired()
            null -> malformed("code")
            else -> throw SportsDataError(root.text("message") ?: "体育服务未完成请求（$code）")
        }
    }

    private fun JSONObject.text(key: String): String? = when (val value = opt(key)) {
        is String, is Number -> value.toString().trim().takeIf { it.isNotEmpty() }
        else -> null
    }

    private fun rows(raw: String): List<JSONObject> {
        val list = data(raw) as? JSONArray ?: malformed("data 数组")
        return List(list.length()) { list.optJSONObject(it) ?: malformed("列表项") }
    }

    fun parseSettings(raw: String): SportsSettings {
        val settings = data(raw) as? JSONObject ?: malformed("考勤设置")
        val radius = if (!settings.has("gpsDistance")) 50.0 else settings.optDouble("gpsDistance")
        if (!radius.isFinite() || radius <= 0) malformed("gpsDistance")
        return SportsSettings(radius, settings.text("signType"), settings.text("signOutType"))
    }

    fun parsePositions(raw: String) = rows(raw).map { row ->
        val lon = row.optDouble("lng")
        val lat = row.optDouble("lat")
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) malformed("考勤点坐标")
        AttendancePosition(row.text("tid") ?: malformed("tid"), Gcj02Point(lat, lon))
    }

    fun parseMyRecords(raw: String) = rows(raw).map { row ->
        MyRecord(row.text("statusName") ?: row.text("status") ?: malformed("考勤记录状态"),
            row.text("time") ?: row.text("datetime").orEmpty())
    }

    fun parseCourses(raw: String) = rows(raw).map { row ->
        SportsCourse(row.text("itemsId") ?: malformed("itemsId"), row.text("planId") ?: malformed("planId"),
            row.text("courseName") ?: row.text("name") ?: malformed("课程名"), row.text("teacher").orEmpty())
    }

    fun matchCourse(occurrence: EffectiveCourseOccurrence, courses: List<SportsCourse>): List<SportsCourse> {
        val candidates = courses.filter { it.name.trim() == occurrence.course.name.trim() }.distinct()
        val teacher = occurrence.course.teacher.trim()
        return candidates.filter { teacher.isNotBlank() && it.teacher == teacher }.ifEmpty { candidates }
    }

    fun uniqueMatch(occurrence: EffectiveCourseOccurrence, matches: List<SportsCourse>): SportsCourse? {
        val teacher = occurrence.course.teacher.trim()
        return matches.singleOrNull()?.takeIf {
            teacher.isEmpty() || teacher == "未填写" || it.teacher.isBlank() || teacher == it.teacher
        }
    }

    fun isSportsName(name: String) = listOf("体育", "体能", "篮球", "足球", "排球", "网球", "羽毛球",
        "乒乓球", "游泳", "武术", "健美操", "跆拳道", "田径").any(name::contains)
}
