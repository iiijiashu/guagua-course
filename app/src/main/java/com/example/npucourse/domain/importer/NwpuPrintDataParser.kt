package com.example.npucourse.domain.importer
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.WeekMode
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
enum class NwpuExtractFailureReason {
    AUTH_REQUIRED,
    UNSUPPORTED_PAGE,
    MISSING_PAGE_CONTEXT,
    REMOTE_ERROR,
    RESPONSE_TOO_LARGE,
    UNKNOWN_RESPONSE,
    PARSE_FAILED,
    TIMEOUT
}
class NwpuExtractException(
    val reason: NwpuExtractFailureReason,
    message: String
) : IllegalStateException(message)
data class NwpuExtractIssue(
    val recordNumber: Int,
    val courseName: String?,
    val message: String
)

data class NwpuExtractionResult(
    val courses: List<Course>,
    val issues: List<NwpuExtractIssue>
)

/**
 * Parses the JSON returned by 翱翔教务's read-only print-data endpoint.
 * Unknown shapes are rejected instead of being guessed from unrelated page text.
 */
object NwpuPrintDataParser {
    const val MAX_RESPONSE_CHARS = 1_000_000
    private const val MAX_JSON_NODES = 20_000
    private const val MAX_JSON_DEPTH = 16
    private const val MAX_MEETINGS = 4_096
    private const val MAX_ISSUES = 100
    private const val MAX_SCHEDULE_SKEW_MINUTES = 30

    fun parse(
        payload: String,
        semesterId: Long,
        semesterStartMillis: Long,
        semesterTotalWeeks: Int,
        scheduleProfile: ScheduleProfile,
        localZone: ZoneId = ZoneId.systemDefault()
    ): NwpuExtractionResult {
        require(semesterId > 0) { "semesterId must reference a persisted semester" }
        require(semesterTotalWeeks > 0) { "semesterTotalWeeks must be positive" }
        if (payload.length > MAX_RESPONSE_CHARS) {
            throw NwpuExtractException(
                NwpuExtractFailureReason.RESPONSE_TOO_LARGE,
                "教务返回数据超过安全上限，未读取也未修改本地课表"
            )
        }
        val trimmed = payload.trimStart()
        if (trimmed.startsWith('<')) {
            val lower = trimmed.take(4_096).lowercase(Locale.ROOT)
            val loginMarkers = listOf("type=\"password\"", "cas/login", "统一身份认证", "用户登录")
            val reason = if (loginMarkers.any(lower::contains)) {
                NwpuExtractFailureReason.AUTH_REQUIRED
            } else {
                NwpuExtractFailureReason.UNKNOWN_RESPONSE
            }
            throw NwpuExtractException(
                reason,
                if (reason == NwpuExtractFailureReason.AUTH_REQUIRED) {
                    "登录状态已失效，请重新登录翱翔教务后再抓取"
                } else {
                    "教务返回了未识别的页面，未修改本地课表"
                }
            )
        }
        val root = try {
            JSONTokener(payload).nextValue()
        } catch (_: JSONException) {
            throw NwpuExtractException(
                NwpuExtractFailureReason.PARSE_FAILED,
                "教务返回数据格式错误，未修改本地课表"
            )
        }
        if (root !is JSONObject && root !is JSONArray) {
            throw NwpuExtractException(
                NwpuExtractFailureReason.UNKNOWN_RESPONSE,
                "教务返回数据结构不受支持，未修改本地课表"
            )
        }

        val semesterStart = Instant.ofEpochMilli(semesterStartMillis).atZone(localZone).toLocalDate()
        val collector = Collector(
            semesterStart = semesterStart,
            semesterTotalWeeks = semesterTotalWeeks,
            scheduleProfile = scheduleProfile
        )
        // The official envelope includes bell periods and print configuration beside
        // activities. Those are not courses and must never produce skipped-course errors.
        val meetings = if (root is JSONObject && root.has("studentTableVm")) {
            root.optJSONObject("studentTableVm")?.optJSONArray("activities")
                ?: throw NwpuExtractException(
                    NwpuExtractFailureReason.UNKNOWN_RESPONSE,
                    "官方课表缺少排课列表，未修改本地课表"
                )
        } else root
        collector.visit(meetings, inherited = TraversalContext(), depth = 0)
        if (collector.limitExceeded) {
            throw NwpuExtractException(
                NwpuExtractFailureReason.RESPONSE_TOO_LARGE,
                "教务返回数据结构超过安全上限，未修改本地课表"
            )
        }
        if (collector.meetings.isEmpty()) {
            val message = if (collector.sawCourseObject) {
                "已读取官方课表数据，但未识别到可安全导入的节次；请展开当前学期课表后重试"
            } else {
                "官方课表数据结构已变化或当前学期无课，未修改本地课表"
            }
            throw NwpuExtractException(NwpuExtractFailureReason.UNKNOWN_RESPONSE, message)
        }
        return NwpuExtractionResult(
            courses = mergeMeetings(collector.meetings, semesterId),
            issues = collector.issues.toList()
        )
    }

    private class Collector(
        private val semesterStart: LocalDate,
        private val semesterTotalWeeks: Int,
        private val scheduleProfile: ScheduleProfile
    ) {
        val meetings = linkedSetOf<Meeting>()
        val issues = mutableListOf<NwpuExtractIssue>()
        var sawCourseObject = false
        var limitExceeded = false
        private var visitedNodes = 0
        private var recordNumber = 0

        fun visit(value: Any?, inherited: TraversalContext, depth: Int) {
            if (limitExceeded || value == null || value === JSONObject.NULL) return
            if (depth > MAX_JSON_DEPTH || ++visitedNodes > MAX_JSON_NODES) {
                limitExceeded = true
                return
            }
            when (value) {
                is JSONArray -> for (index in 0 until value.length()) {
                    visit(value.opt(index), inherited, depth + 1)
                    if (limitExceeded) return
                }
                is JSONObject -> visitObject(value, inherited, depth)
            }
        }

        private fun visitObject(obj: JSONObject, inherited: TraversalContext, depth: Int) {
            val detectedDetails = readCourseDetails(obj)
            if (detectedDetails != null) sawCourseObject = true
            val context = TraversalContext(
                details = detectedDetails ?: inherited.details,
                date = obj.firstString(DATE_KEYS)?.let(::parseDate) ?: inherited.date,
                weekday = obj.firstInt(WEEKDAY_KEYS) ?: inherited.weekday,
                weeks = readWeeks(obj, obj.firstString(DATE_KEYS)?.let(::parseDate)) ?: inherited.weeks
            )
            val details = context.details
            if (details != null && obj.hasMeetingSignal()) {
                recordNumber += 1
                when (val parsed = parseMeeting(obj, details, context)) {
                    is MeetingRead.Success -> {
                        if (meetings.size >= MAX_MEETINGS) {
                            limitExceeded = true
                            return
                        }
                        meetings += parsed.meetings
                    }
                    is MeetingRead.Failure -> addIssue(details.name, parsed.message)
                }
            }
            val keys = obj.keys()
            while (keys.hasNext()) {
                visit(obj.opt(keys.next()), context, depth + 1)
                if (limitExceeded) return
            }
        }

        private fun parseMeeting(
            obj: JSONObject,
            details: CourseDetails,
            context: TraversalContext
        ): MeetingRead {
            val date = obj.firstString(DATE_KEYS)?.let(::parseDate) ?: context.date
            val weekday = (date?.dayOfWeek?.value ?: obj.firstInt(WEEKDAY_KEYS) ?: context.weekday)
                ?.takeIf { it in 1..7 }
                ?: return MeetingRead.Failure("星期字段缺失或越界")

            val sections = readSections(obj, date)
                ?: return MeetingRead.Failure("节次字段缺失、越界或无法匹配当前作息")
            val weeks = readWeeks(obj, date) ?: context.weeks
                ?: return MeetingRead.Failure("周次字段缺失、越界或格式不受支持")
            if (weeks.isEmpty()) return MeetingRead.Failure("周次集合为空")

            val room = readDisplayText(obj, ROOM_KEYS, NESTED_ROOM_KEYS) ?: "未填写"
            val teacher = readDisplayText(obj, TEACHER_KEYS, NESTED_TEACHER_KEYS)
                ?: details.teacher
                ?: "未填写"
            return MeetingRead.Success(
                weeks.map { week ->
                    Meeting(
                        name = details.name,
                        nameEn = details.nameEn,
                        room = room,
                        teacher = teacher,
                        weekday = weekday,
                        startSection = sections.first,
                        endSection = sections.last,
                        week = week,
                        credit = details.credit
                    )
                }
            )
        }

        private fun readWeeks(obj: JSONObject, date: LocalDate?): Set<Int>? {
            if (date != null) {
                val days = ChronoUnit.DAYS.between(semesterStart, date)
                val week = (days / 7).toInt() + 1
                return setOf(week).takeIf { days >= 0 && week in 1..semesterTotalWeeks }
            }
            obj.firstArray(WEEK_ARRAY_KEYS)?.let { array ->
                val weeks = linkedSetOf<Int>()
                for (index in 0 until array.length()) {
                    val week = array.optInt(index, -1)
                    if (week !in 1..semesterTotalWeeks) return null
                    weeks += week
                }
                return weeks
            }
            obj.firstString(WEEK_TEXT_KEYS)?.let { raw ->
                val parsed = WeekRuleParser.parse(raw) ?: return null
                return (1..semesterTotalWeeks).filterTo(linkedSetOf()) { parsed.isActive(it) }
            }
            val startWeek = obj.firstInt(START_WEEK_KEYS)
            val endWeek = obj.firstInt(END_WEEK_KEYS) ?: startWeek
            if (startWeek != null && endWeek != null && startWeek in 1..endWeek && endWeek <= semesterTotalWeeks) {
                return (startWeek..endWeek).toSet()
            }
            return null
        }

        private fun readSections(obj: JSONObject, date: LocalDate?): IntRange? {
            val maxSection = ScheduleConfig.getSchedule(
                scheduleProfile,
                date ?: semesterStart
            ).size
            val start = obj.firstSection(START_SECTION_KEYS)
            val end = obj.firstSection(END_SECTION_KEYS) ?: start
            if (start != null && end != null && start in 1..maxSection && end in start..maxSection) {
                return start..end
            }
            val units = obj.firstArray(UNIT_ARRAY_KEYS)
            if (units != null && units.length() > 0) {
                val indexes = (0 until units.length()).mapNotNull { index ->
                    when (val unit = units.opt(index)) {
                        is Number -> unit.toInt()
                        is JSONObject -> unit.firstInt(SECTION_VALUE_KEYS)
                        else -> null
                    }
                }
                if (indexes.size == units.length() && indexes.all { it in 1..maxSection }) {
                    val ordered = indexes.distinct().sorted()
                    if (ordered.size == indexes.size && ordered.zipWithNext().all { (a, b) -> b == a + 1 }) {
                        return ordered.first()..ordered.last()
                    }
                }
            }
            val startTime = obj.firstString(START_TIME_KEYS)?.let(::parseTime) ?: return null
            val endTime = obj.firstString(END_TIME_KEYS)?.let(::parseTime) ?: return null
            val schedule = ScheduleConfig.getSchedule(scheduleProfile, date ?: semesterStart)
            val startMinutes = startTime.hour * 60 + startTime.minute
            val endMinutes = endTime.hour * 60 + endTime.minute
            val startMatch = schedule.minByOrNull { abs(it.startMinutes - startMinutes) }
                ?.takeIf { abs(it.startMinutes - startMinutes) <= MAX_SCHEDULE_SKEW_MINUTES }
            val endMatch = schedule.minByOrNull { abs(it.endMinutes - endMinutes) }
                ?.takeIf { abs(it.endMinutes - endMinutes) <= MAX_SCHEDULE_SKEW_MINUTES }
            return if (startMatch != null && endMatch != null && endMatch.section >= startMatch.section) {
                startMatch.section..endMatch.section
            } else null
        }

        private fun addIssue(courseName: String?, message: String) {
            if (issues.size < MAX_ISSUES) issues += NwpuExtractIssue(recordNumber, courseName, message)
        }
    }

    private fun readCourseDetails(obj: JSONObject): CourseDetails? {
        val lesson = obj.optJSONObject("lesson")
        val course = obj.optJSONObject("course") ?: lesson?.optJSONObject("course")
        val source = course ?: obj.takeIf { it.hasScheduleSignal() && it.firstString(DIRECT_NAME_KEYS) != null }
            ?: return null
        val nameZh = source.firstString(NAME_ZH_KEYS)
        val nameEn = source.firstString(NAME_EN_KEYS)
        val name = nameZh ?: nameEn ?: return null
        val teacher = readDisplayText(obj, TEACHER_KEYS, NESTED_TEACHER_KEYS)
            ?: lesson?.let { readDisplayText(it, TEACHER_KEYS, NESTED_TEACHER_KEYS) }
        val credit = source.firstDouble(CREDIT_KEYS)?.toFloat()?.takeIf { it in 0f..20f } ?: 0f
        return CourseDetails(name, nameEn?.takeUnless { it == name }, teacher, credit)
    }

    private fun mergeMeetings(meetings: Set<Meeting>, semesterId: Long): List<Course> = meetings
        .groupBy { meeting ->
            listOf(
                meeting.name,
                meeting.nameEn.orEmpty(),
                meeting.room,
                meeting.teacher,
                meeting.weekday.toString(),
                meeting.startSection.toString(),
                meeting.endSection.toString(),
                meeting.credit.toString()
            ).joinToString("\u0000")
        }
        .values
        .map { group ->
            val first = group.first()
            val weeks = group.mapTo(sortedSetOf(), Meeting::week)
            val startWeek = weeks.first()
            val endWeek = weeks.last()
            val mode = when {
                weeks.size == endWeek - startWeek + 1 -> WeekMode.EVERY
                weeks.size > 1 && weeks.all { it % 2 == 1 } && weeks.zipWithNext().all { (a, b) -> b - a == 2 } -> WeekMode.ODD
                weeks.size > 1 && weeks.all { it % 2 == 0 } && weeks.zipWithNext().all { (a, b) -> b - a == 2 } -> WeekMode.EVEN
                else -> WeekMode.CUSTOM
            }
            Course(
                semesterId = semesterId,
                name = first.name,
                nameEn = first.nameEn,
                room = first.room,
                teacher = first.teacher,
                weekday = first.weekday,
                startSection = first.startSection,
                endSection = first.endSection,
                startWeek = startWeek,
                endWeek = endWeek,
                weekMode = mode,
                customWeeks = if (mode == WeekMode.CUSTOM) weeks else emptySet(),
                colorHex = generateColor(first.name),
                credit = first.credit
            )
        }
        .sortedWith(compareBy(Course::weekday, Course::startSection, Course::name))

    private fun JSONObject.hasScheduleSignal(): Boolean =
        ALL_SCHEDULE_KEYS.any(::has)

    private fun JSONObject.hasMeetingSignal(): Boolean =
        MEETING_KEYS.any(::has)

    private fun JSONObject.firstString(keys: Set<String>): String? = keys.firstNotNullOfOrNull { key ->
        optString(key).trim().takeIf { has(key) && it.isNotEmpty() && it != "null" }
    }

    private fun JSONObject.firstInt(keys: Set<String>): Int? = keys.firstNotNullOfOrNull { key ->
        if (!has(key)) null else when (val value = opt(key)) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull()
            else -> null
        }
    }

    private fun JSONObject.firstDouble(keys: Set<String>): Double? = keys.firstNotNullOfOrNull { key ->
        if (!has(key)) null else when (val value = opt(key)) {
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull()
            else -> null
        }
    }

    private fun JSONObject.firstArray(keys: Set<String>): JSONArray? =
        keys.firstNotNullOfOrNull(::optJSONArray)

    private fun JSONObject.firstSection(keys: Set<String>): Int? = keys.firstNotNullOfOrNull { key ->
        when (val value = opt(key)) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull()
            is JSONObject -> value.firstInt(SECTION_VALUE_KEYS)
            else -> null
        }
    }

    private fun readDisplayText(
        obj: JSONObject,
        directKeys: Set<String>,
        nestedKeys: Set<String>
    ): String? {
        obj.firstString(directKeys)?.let { return it }
        nestedKeys.forEach { key ->
            when (val value = obj.opt(key)) {
                is String -> value.trim().takeIf(String::isNotEmpty)?.let { return it }
                is JSONObject -> value.firstString(DISPLAY_NAME_KEYS)?.let { return it }
                is JSONArray -> {
                    val names = (0 until value.length()).mapNotNull { index ->
                        when (val item = value.opt(index)) {
                            is String -> item.trim().takeIf(String::isNotEmpty)
                            is JSONObject -> item.firstString(DISPLAY_NAME_KEYS)
                                ?: item.optJSONObject("person")?.firstString(DISPLAY_NAME_KEYS)
                            else -> null
                        }
                    }.distinct()
                    if (names.isNotEmpty()) return names.joinToString("、")
                }
            }
        }
        return null
    }

    private fun parseDate(raw: String): LocalDate? = try {
        LocalDate.parse(raw.take(10))
    } catch (_: DateTimeParseException) {
        null
    }

    private fun parseTime(raw: String): LocalTime? = try {
        LocalTime.parse(raw.take(5))
    } catch (_: DateTimeParseException) {
        null
    }

    private fun ParsedWeekRule.isActive(week: Int): Boolean =
        week in startWeek..endWeek && when (weekMode) {
            WeekMode.EVERY -> true
            WeekMode.ODD -> week % 2 == 1
            WeekMode.EVEN -> week % 2 == 0
            WeekMode.CUSTOM -> week in customWeeks
        }

    private fun generateColor(name: String): Long {
        val colors = longArrayOf(
            0xFF5B5BD6L, 0xFF327B70L, 0xFFC95C72L, 0xFF7B61A8L,
            0xFF437A9FL, 0xFFA66A3FL, 0xFF526A98L, 0xFF8D5578L
        )
        return colors[(name.hashCode().toLong() and 0x7FFFFFFF).toInt() % colors.size]
    }

    private data class CourseDetails(
        val name: String,
        val nameEn: String?,
        val teacher: String?,
        val credit: Float
    )

    private data class TraversalContext(
        val details: CourseDetails? = null,
        val date: LocalDate? = null,
        val weekday: Int? = null,
        val weeks: Set<Int>? = null
    )

    private data class Meeting(
        val name: String,
        val nameEn: String?,
        val room: String,
        val teacher: String,
        val weekday: Int,
        val startSection: Int,
        val endSection: Int,
        val week: Int,
        val credit: Float
    )

    private sealed interface MeetingRead {
        data class Success(val meetings: List<Meeting>) : MeetingRead
        data class Failure(val message: String) : MeetingRead
    }

    private val DATE_KEYS = setOf("date", "scheduleDate", "lessonDate")
    private val WEEKDAY_KEYS = setOf("weekday", "weekDay", "dayOfWeek")
    private val WEEK_ARRAY_KEYS = setOf("weekIndexes", "weekIndices", "weekNumbers")
    private val WEEK_TEXT_KEYS = setOf("weekText", "weekDescription", "weeksText", "weekStr")
    private val START_WEEK_KEYS = setOf("startWeek", "beginWeek")
    private val END_WEEK_KEYS = setOf("endWeek", "finishWeek")
    private val START_SECTION_KEYS = setOf("startSection", "startUnit", "beginUnit", "startSlot")
    private val END_SECTION_KEYS = setOf("endSection", "endUnit", "finishUnit", "endSlot")
    private val UNIT_ARRAY_KEYS = setOf("units", "courseUnits", "sectionUnits")
    private val SECTION_VALUE_KEYS = setOf("index", "number", "section", "unitIndex")
    private val START_TIME_KEYS = setOf("startTime", "beginTime")
    private val END_TIME_KEYS = setOf("endTime", "finishTime")
    private val NAME_ZH_KEYS = setOf("nameZh", "courseName", "name")
    private val NAME_EN_KEYS = setOf("nameEn", "englishName")
    private val DIRECT_NAME_KEYS = NAME_ZH_KEYS + NAME_EN_KEYS
    private val CREDIT_KEYS = setOf("credits", "credit")
    private val ROOM_KEYS = setOf("roomName", "place", "location")
    private val NESTED_ROOM_KEYS = setOf("room", "rooms", "classroom", "classrooms")
    private val TEACHER_KEYS = setOf("teacherName", "instructor")
    private val NESTED_TEACHER_KEYS = setOf("teacher", "teachers", "instructors")
    private val DISPLAY_NAME_KEYS = setOf("nameZh", "name", "fullName")
    private val ALL_SCHEDULE_KEYS = DATE_KEYS + WEEKDAY_KEYS + WEEK_ARRAY_KEYS + WEEK_TEXT_KEYS +
        START_WEEK_KEYS + START_SECTION_KEYS + UNIT_ARRAY_KEYS + START_TIME_KEYS
    private val MEETING_KEYS = START_SECTION_KEYS + UNIT_ARRAY_KEYS + START_TIME_KEYS
}
