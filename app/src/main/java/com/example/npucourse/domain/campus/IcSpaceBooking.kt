package com.example.npucourse.domain.campus

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * 图书馆空间管理系统（https://ic.nwpu.edu.cn，Information Commons）研修间预约的
 * 接口数据模型与解析。接口返回统一信封 `{code, message, data}`（code=0 成功）。
 *
 * 已在官方页面上下文实测通过的接口：
 * - GET  /ic-web/roomMenu                       房间分类（kindId/kindName）
 * - GET  /ic-web/reserve?sysKind=1&resvDates=YYYYMMDD,YYYYMMDD&kindIds=<id>
 *          按日期段返回房间列表（含 openTimes/resvRule/devId）
 * - GET  /ic-web/reserve/resvInfo?beginDate=&endDate=&needStatus=&page=&pageNum=
 *          我的预约（needStatus 为状态位掩码：2=未开始 4=已开始…）
 * - POST /ic-web/captcha/get                    滑块验证码取图
 * - POST /ic-web/captcha/check                  滑块验证码校验
 * - POST /ic-web/reserve/bulkAdd                提交预约（body: {reserveInfoList:[…]}）
 * - POST /ic-web/reserve/delete                 取消预约（body: {uuid, resvId}）
 */
object IcSpaceJson {

    /** 房间分类（校区+类型）。 */
    data class Category(val kindId: Long, val kindName: String)

    /** 官方成员检索的三种身份字段不可互换；缺少姓名时保留未知，供用户核对。 */
    data class MemberIdentity(val accNo: Long, val studentId: String, val trueName: String?)

    /** 房间及预约规则。 */
    data class Room(
        val devId: Long,          // 设备/房间 id（预约提交 resvDev 用）
        val name: String,         // devName 如“研修间1(南501)”
        val kindId: Long,
        val kindName: String,
        val labName: String,      // 所在楼层/馆区
        val minUsers: Int,        // resvRule? 最少人数（minUser）
        val maxUsers: Int,        // 最多人数
        val openStart: String,    // openTimes[0].openStartTime 如“08:30”
        val openEnd: String,      // openTimes[0].openEndTime 如“22:00”
        val minResvMinutes: Int,  // resvRule.minResvTime 最短预约分钟
        val maxResvMinutes: Int,  // resvRule.maxResvTime 单次最长分钟
        val earliestResvMinutes: Int, // resvRule.earliestResvTime 最远提前预约分钟
        val cancelMinutes: Int,   // resvRule.cancelTime 开始前多少分钟内不可取消
        val timeIntervalMinutes: Int, // resvRule.timeInterval 起止时间粒度（分钟）
        val busySlots: List<BusySlot>, // resvInfo：查询日期段内已被占用/停开的时段
        /** 学校是否下发了人数规则（minUser/maxUser 字段）。缺失时提交端必须拦下，防违约。 */
        val rulesKnown: Boolean = true,
        val onlyView: Boolean = false,
        val openingWindows: List<Opening> = listOf(Opening(openStart, openEnd)),
        val latestResvMinutes: Int = 0,
        val maxAdvanceMinutes: Int? = null,
    ) {
        val schedule: Schedule get() = Schedule(
            openingWindows, busySlots, minResvMinutes, maxResvMinutes, timeIntervalMinutes,
            latestResvMinutes, maxAdvanceMinutes, onlyView,
        )
    }

    val SCHOOL_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

    data class Opening(val start: String, val end: String, val fixed: Boolean = false)

    data class TimeRange(val start: Int, val end: Int) {
        val label: String get() = "${timeLabel(start)}–${timeLabel(end)}"
    }

    class TimeChoices internal constructor(
        val free: List<TimeRange>,
        val occupied: List<TimeRange>,
        val reason: String?,
        private val endMinutes: Map<Int, IntProgression> = emptyMap(),
    ) {
        val starts: List<String> get() = endMinutes.keys.map(::timeLabel)
        fun ends(start: String): List<String> = endMinutes[minuteOfDay(start)]?.map(::timeLabel).orEmpty()
    }

    data class Schedule(
        val openings: List<Opening>,
        val busySlots: List<BusySlot>,
        val minMinutes: Int,
        val maxMinutes: Int,
        val intervalMinutes: Int,
        val leadMinutes: Int,
        val maxAdvanceMinutes: Int?,
        val onlyView: Boolean,
    ) {
        fun choices(date: LocalDate, now: LocalDateTime = LocalDateTime.now(SCHOOL_ZONE)): TimeChoices {
            val midnight = date.atStartOfDay()
            val occupied = busySlots.mapNotNull { slot -> slot.rangeOn(date) }.sortedBy { it.start }
            fun unavailable(reason: String) = TimeChoices(emptyList(), occupied, reason)
            if (onlyView) return unavailable("该位置未开放线上预约")
            if (date < now.toLocalDate()) return unavailable("该日期已过去")

            // 整天规则以日期为边界，非整天规则才按具体时刻裁剪。
            val lead = now.plusMinutes(leadMinutes.coerceAtLeast(0).toLong())
            val first = if (leadMinutes > 0 && leadMinutes % 1440 == 0) lead.toLocalDate().atStartOfDay() else lead
            val last = maxAdvanceMinutes?.let { minutes ->
                val limit = now.plusMinutes(minutes.toLong())
                if (minutes % 1440 == 0) limit.toLocalDate().plusDays(1).atStartOfDay() else limit
            }
            val from = ChronoUnit.MINUTES.between(midnight, first).toInt().let {
                if (first > midnight.plusMinutes(it.toLong())) it + 1 else it
            }.coerceAtLeast(0)
            val to = last?.let { ChronoUnit.MINUTES.between(midnight, it).toInt() }?.coerceAtMost(1440) ?: 1440
            if (from >= to) return unavailable("所选日期或时段超出开放的预约范围")
            if (openings.isEmpty()) return unavailable("所选日期未开放")

            val free = mutableListOf<TimeRange>()
            val ends = sortedMapOf<Int, IntProgression>()
            val step = intervalMinutes.coerceAtLeast(1)
            val min = minMinutes.coerceAtLeast(step)
            val max = maxMinutes.takeIf { it > 0 } ?: 1440
            for (opening in openings) {
                val open = minuteOfDay(opening.start) ?: continue
                val close = minuteOfDay(opening.end) ?: continue
                val start = maxOf(open, from)
                val end = minOf(close, to)
                if (start >= end) continue
                if (opening.fixed) {
                    if (start == open && end == close && end - start in min..max &&
                        occupied.none { it.start < end && start < it.end }
                    ) {
                        free += TimeRange(start, end)
                        ends[start] = end..end
                    }
                    continue
                }
                var cursor = start
                fun addFree(until: Int) {
                    val begin = open + ((cursor - open + step - 1) / step) * step
                    val finish = open + ((until - open) / step) * step
                    val firstLength = ((min + step - 1) / step) * step
                    if (firstLength > max || finish - begin < firstLength) return
                    free += TimeRange(begin, finish)
                    for (startMinute in begin..(finish - firstLength) step step) {
                        val endTimes = (startMinute + firstLength)..minOf(finish, startMinute + max) step step
                        if ((ends[startMinute]?.last ?: 0) < endTimes.last) ends[startMinute] = endTimes
                    }
                }
                for (slot in occupied) {
                    if (slot.end <= cursor || slot.start >= end) continue
                    if (slot.start > cursor) addFree(slot.start)
                    cursor = maxOf(cursor, slot.end)
                }
                if (cursor < end) addFree(end)
            }
            return TimeChoices(
                free.sortedBy { it.start }, occupied,
                if (ends.isEmpty()) "所选日期没有符合规则的可约时段" else null,
                ends,
            )
        }
    }

    /** 已占用时段（他人预约或维护），时间为服务器格式 "yyyy-MM-dd HH:mm:ss"。 */
    data class BusySlot(val start: String, val end: String, val title: String?) {
        /** 与同一天 [date]（"yyyy-MM-dd"）的 [beginTime]/[endTime]（"HH:mm"）是否重叠。 */
        fun overlaps(date: String, beginTime: String, endTime: String): Boolean {
            val begin = "$date $beginTime:00"
            val end = "$date $endTime:00"
            return start < end && begin < this.end
        }

        internal fun rangeOn(date: LocalDate): TimeRange? {
            val midnight = date.atStartOfDay()
            val begin = bookingDateTime(start) ?: return null
            val endTime = bookingDateTime(end) ?: return null
            val startSecond = ChronoUnit.SECONDS.between(midnight, begin).toInt()
            val endSecond = ChronoUnit.SECONDS.between(midnight, endTime).toInt()
            val startMinute = Math.floorDiv(startSecond, 60).coerceAtLeast(0)
            val endMinute = Math.floorDiv(endSecond + 59, 60).coerceAtMost(1440)
            return if (startMinute < endMinute) TimeRange(startMinute, endMinute) else null
        }
    }

    /** 我的预约列表项。 */
    enum class ReservationKind { Room, Seat, Unknown }

    data class Reservation(
        val uuid: String,         // 取消预约时使用
        val resvId: Long,
        val theme: String,        // testName 预约主题
        val beginTimeMillis: Long, // resvBeginTime epoch 毫秒
        val endTimeMillis: Long,
        val roomName: String,     // resvDevInfoList[0].devName
        val statusBits: Int,      // resvStatus 位掩码（2=未开始 4=已开始 16=违约 128=已结束…）
        val memberCount: Int,     // resvMemberInfoList.length
        val roomId: Long? = null,
        val memberAccounts: Set<Long>? = null,
        val kind: ReservationKind = ReservationKind.Unknown,
    ) {
        /** 未开始且未过期才可取消（官方取消按钮只对“未开始”展示）。 */
        val cancellable: Boolean get() = (statusBits and 2) != 0

        /** 未开始状态（用于列表分组）。 */
        val upcoming: Boolean get() = (statusBits and 2) != 0

        /** 违约：会记到信用分上，必须在界面上明确告诉用户（而不是显示"状态码 16"）。 */
        val breached: Boolean get() = (statusBits and 16) != 0

        /** 已结束。 */
        val finished: Boolean get() = (statusBits and 128) != 0

        /** 已开始但未结束。 */
        val ongoing: Boolean get() = (statusBits and 4) != 0
    }

    /** bulkAdd 单条提交结果。 */
    data class BookOutcome(
        val roomName: String,
        val beginTime: String,
        val endTime: String,
        val success: Boolean,     // successfullyInserted
        val error: String?,       // errorMsg（成功时为 null）
    )

    data class RoomBookingReceipt(
        val roomId: Long,
        val roomName: String,
        val date: LocalDate,
        val begin: String,
        val end: String,
        val theme: String,
        val memberAccounts: Set<Long>,
    ) {
        fun matchingReservation(records: List<Reservation>): Reservation? {
            fun time(value: String): Long =
                (if (value == "24:00") date.plusDays(1).atStartOfDay() else date.atTime(java.time.LocalTime.parse(value)))
                    .atZone(SCHOOL_ZONE).toInstant().toEpochMilli()
            val start = time(begin)
            val finish = time(end)
            return records.filter { record ->
                (record.resvId > 0 || record.uuid.isNotBlank()) &&
                    (record.upcoming || record.ongoing) &&
                    (record.roomId?.let { it == roomId } ?: (record.roomName == roomName)) &&
                    record.beginTimeMillis == start && record.endTimeMillis == finish &&
                    (record.theme.isBlank() || record.theme == theme) &&
                    (record.memberCount == 0 || record.memberCount == memberAccounts.size) &&
                    (record.memberAccounts == null || record.memberAccounts == memberAccounts)
            }.distinctBy { it.resvId.takeIf { id -> id > 0 }?.toString() ?: it.uuid }.singleOrNull()
        }
    }

    /** 座位区域（自修室/静音仓），来自 seatMenu 三级树。 */
    data class SeatArea(
        val areaId: Long,         // roomIds 参数用
        val name: String,         // 如“502翱翔空间”“自修室（108室）”
        val campus: String,
        val floor: String,
        val remain: Int,
        val total: Int,
    )

    /** 单个座位（来自 GET /reserve?sysKind=8&roomIds=…，结构同 Room）。 */
    data class Seat(
        val devId: Long,
        val name: String,         // 如“502-15”
        val openStart: String,
        val openEnd: String,
        val minResvMinutes: Int,
        val maxResvMinutes: Int,
        val timeIntervalMinutes: Int,
        val busySlots: List<BusySlot>,
        val onlyView: Boolean = false,
        val openingWindows: List<Opening> = listOf(Opening(openStart, openEnd)),
        val latestResvMinutes: Int = 0,
        val maxAdvanceMinutes: Int? = null,
    ) {
        val schedule: Schedule get() = Schedule(
            openingWindows, busySlots, minResvMinutes, maxResvMinutes, timeIntervalMinutes,
            latestResvMinutes, maxAdvanceMinutes, onlyView,
        )
        /** [date]（yyyy-MM-dd）该日 [beginTime]~[endTime]（HH:mm）是否与占用冲突。 */
        fun conflicts(date: String, beginTime: String, endTime: String): Boolean =
            busySlots.any { it.overlaps(date, beginTime, endTime) }
    }

    /** 信用分账户概况（creditPunishRec/surPlus）。 */
    data class CreditSummary(
        val total: Int,           // 当前可用总信用分
        val entries: Map<String, Int>, // 分项（"1"=预约类 上限200, "8"=使用类 上限500 …）
    )

    /** 信用分流水（creditRec/getOwn）。 */
    data class CreditRecord(
        val kind: String,         // creditKindName 如“预约不来”
        val location: String,     // devName
        val change: Int,          // thisUseScore（正数为扣减）
        val atMillis: Long,       // gmtCreate
        val memo: String,
    )

    /** 各类型研修间实时空闲聚合（home/page/room/idle）。 */
    data class IdleSummary(val kindName: String, val idle: Int, val total: Int)

    open class IcSpaceException(message: String) : Exception(message)
    class CaptchaRejectedException(message: String) : IcSpaceException(message)
    class BookingUnconfirmedException : IllegalStateException("学校未返回明确的预约结果，请先查看预约记录确认")

    private fun timeLabel(minute: Int): String =
        (minute / 60).toString().padStart(2, '0') + ":" + (minute % 60).toString().padStart(2, '0')

    private fun minuteOfDay(value: String): Int? {
        val parts = value.split(':')
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        return if (hour in 0..23 && minute in 0..59 || hour == 24 && minute == 0) hour * 60 + minute else null
    }

    fun durationMinutes(begin: String, end: String): Int? {
        val start = minuteOfDay(begin) ?: return null
        val finish = minuteOfDay(end) ?: return null
        return (finish - start).takeIf { it > 0 }
    }

    private fun bookingDateTime(raw: String): LocalDateTime? {
        val value = raw.replace('/', '-').replace(' ', 'T')
        if (value.length >= 16 && value.substring(11, 16) == "24:00") {
            return runCatching { LocalDate.parse(value.take(10)).plusDays(1).atStartOfDay() }.getOrNull()
        }
        return runCatching { LocalDateTime.parse(value) }.getOrNull()
    }

    private fun openingWindows(device: JSONObject): List<Opening> {
        val times = device.optJSONArray("openTimes") ?: return emptyList()
        return (0 until times.length()).mapNotNull { index ->
            val window = times.optJSONObject(index) ?: return@mapNotNull null
            val start = window.optString("openStartTime")
            val end = window.optString("openEndTime")
            if (minuteOfDay(start) == null || minuteOfDay(end) == null) return@mapNotNull null
            Opening(start, end, window.optInt("openLimit", 1) and 2 != 0)
        }
    }

    private fun dataList(raw: String, what: String): JSONArray =
        envelope(raw, what).optJSONArray("data") ?: throw IcSpaceException("$what 返回的数据不完整")

    /** 校验 {code:0} 信封并返回 data。 */
    private fun envelope(raw: String, what: String): JSONObject {
        val root = runCatching { JSONObject(raw) }.getOrElse { throw IcSpaceException("$what 返回了无法解析的内容") }
        if (root.optInt("code", -1) != 0) {
            throw IcSpaceException(root.optString("message", "").ifBlank { "$what 失败" })
        }
        return root
    }

    private val memberIdSeparator = Regex("[\\s,，;；、　]+")

    fun splitMemberIds(input: String): List<String> =
        input.split(memberIdSeparator).filter { it.isNotBlank() }

    fun roomMemberCountError(room: Room, count: Int): String? = when {
        !room.rulesKnown -> "学校未返回该房间的人数规则，暂时无法提交预约"
        count !in room.minUsers..room.maxUsers ->
            "该房间需 ${room.minUsers}–${room.maxUsers} 人（含本人），当前共 $count 人"
        else -> null
    }

    fun memberSearchQuery(input: String): String = input.trim().takeIf {
        it.isNotBlank() && it.length <= 64 && it.none(Char::isISOControl)
    } ?: throw IcSpaceException("请输入一位同学的完整学号或姓名")

    private fun memberRows(raw: String, input: String): List<JSONObject> {
        val query = memberSearchQuery(input)
        val data = dataList(raw, "查询同行同学")
        return (0 until data.length()).mapNotNull(data::optJSONObject)
            .filter { memberStudentId(it) == query || memberName(it) == query }
    }

    private fun memberStudentId(row: JSONObject): String? =
        row.optString("logonName").trim().takeUnless { it.isBlank() || it == "null" }

    private fun memberName(row: JSONObject): String? =
        (row.opt("trueName") as? String)?.trim()?.takeIf(String::isNotBlank)

    private fun memberIdentity(member: JSONObject): MemberIdentity {
        if (member.optInt("localstatus") == 2 || member.optInt("status") == 2) {
            throw IcSpaceException("该同学的图书馆账号当前不可预约")
        }
        val accNo = member.optLong("accNo").takeIf { it > 0 } ?: throw IcSpaceException("学校返回的图书馆账号信息不完整")
        val studentId = memberStudentId(member) ?: throw IcSpaceException("学校没有返回完整学号")
        return MemberIdentity(
            accNo = accNo,
            studentId = studentId,
            trueName = memberName(member),
        )
    }

    fun parseMemberIdentity(raw: String, studentId: String): MemberIdentity =
        memberIdentity(memberRows(raw, studentId).singleOrNull()
            ?: throw IcSpaceException("无法确认该学号或姓名对应的图书馆账号"))

    /** Keep exact matches distinct so users can select among classmates with the same name. */
    fun parseMemberCandidates(raw: String, input: String): List<MemberIdentity> {
        val matched = memberRows(raw, input)
        if (matched.isEmpty()) return emptyList()
        val candidates = matched.mapNotNull { row ->
            try {
                memberIdentity(row).takeIf { !it.trueName.isNullOrBlank() }
            } catch (_: IcSpaceException) {
                null
            }
        }.distinct()
        if (candidates.isEmpty()) {
            if (matched.all { it.optInt("localstatus") == 2 || it.optInt("status") == 2 }) {
                throw IcSpaceException("匹配的图书馆账号当前不可预约")
            }
            throw IcSpaceException("学校返回的身份信息不完整，请在官方页面核对")
        }
        if (candidates.distinctBy { it.studentId }.size != candidates.size ||
            candidates.distinctBy { it.accNo }.size != candidates.size
        ) throw IcSpaceException("学校返回的学号与图书馆账号有冲突，请在官方页面核对")
        return candidates
    }

    fun parseMemberAccountNumber(raw: String, studentId: String): Long = parseMemberIdentity(raw, studentId).accNo

    fun roomCompanionSelectionError(room: Room, organizer: Long, selected: List<MemberIdentity>, candidate: MemberIdentity): String? {
        val next = selected + candidate
        return roomCompanionIdentityError(organizer, next.map { it.studentId }, next)
            ?: "该房间最多可预约 ${room.maxUsers} 人（含本人）".takeIf { next.size >= room.maxUsers }
    }

    fun roomCompanionIdentityError(organizer: Long, studentIds: List<String>, members: List<MemberIdentity>): String? = when {
        members.map { it.studentId } != studentIds -> "学号已变更，请重新查询同行同学"
        organizer <= 0 || members.any { it.accNo <= 0 } -> "图书馆账号信息不完整，请重新登录并查询"
        members.any { it.accNo == organizer } -> "同行成员中包含发起人本人，无需重复添加"
        studentIds.distinct().size != studentIds.size || members.map { it.accNo }.distinct().size != members.size ->
            "同行成员的学号或图书馆账号重复，请核对后重试"
        members.any { it.trueName.isNullOrBlank() } -> "学校未返回部分同学的姓名，暂时无法核对身份；请在官方页面核对"
        else -> null
    }

    /** 位置由用户拖动取得，单位为官方 310px 基准坐标；保留缩放后的小数。 */
    fun captchaPointJson(offsetX: Float): String {
        if (!offsetX.isFinite() || offsetX !in 0f..310f) throw IcSpaceException("请重新拖动滑块")
        return JSONObject().put("x", offsetX.toDouble()).put("y", 5).toString()
    }

    fun requireCaptchaVerified(raw: String) {
        val root = runCatching { JSONObject(raw) }.getOrElse { throw IcSpaceException("学校未返回明确的验证码结果，请换图后重试") }
        if (root.opt("repCode") != "0000") {
            throw CaptchaRejectedException((root.opt("repMsg") as? String)?.takeIf { it.isNotBlank() } ?: "滑块验证未通过，请换图后重新拖动")
        }
    }

    fun parseCategories(raw: String): List<Category> {
        val data = dataList(raw, "房间分类查询")
        return buildList {
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                add(Category(o.optLong("kindId"), o.optString("kindName")))
            }
        }
    }

    fun parseRooms(raw: String): List<Room> {
        val data = dataList(raw, "房间查询")
        return buildList {
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                val rule = o.optJSONObject("resvRule") ?: JSONObject()
                val open = o.optJSONArray("openTimes")?.optJSONObject(0) ?: JSONObject()
                val busy = buildList {
                    val arr = o.optJSONArray("resvInfo") ?: JSONArray()
                    for (j in 0 until arr.length()) {
                        val s = arr.optJSONObject(j) ?: continue
                        add(
                            BusySlot(
                                start = s.optString("startTime"),
                                end = s.optString("endTime"),
                                title = s.optString("title").ifBlank { null },
                            )
                        )
                    }
                }
                add(
                    Room(
                        devId = o.optLong("devId"),
                        name = o.optString("devName"),
                        kindId = o.optLong("kindId"),
                        kindName = o.optString("kindName"),
                        labName = o.optString("labName"),
                        minUsers = o.optInt("minUser", 1),
                        maxUsers = o.optInt("maxUser", 1),
                        openStart = open.optString("openStartTime"),
                        openEnd = open.optString("openEndTime"),
                        minResvMinutes = rule.optInt("minResvTime", 30),
                        maxResvMinutes = rule.optInt("maxResvTime", 180),
                        earliestResvMinutes = rule.optInt("earliestResvTime", 0),
                        cancelMinutes = rule.optInt("cancelTime", 0),
                        timeIntervalMinutes = rule.optInt("timeInterval", 5).coerceAtLeast(1),
                        busySlots = busy,
                        // 学校改字段名时 minUser/maxUser 会静默消失 → 默认 1 人 →
                        // 学生单人约多人间被判违约。规则缺失时标记出来，由 UI 拦下。
                        rulesKnown = o.has("minUser") && o.has("maxUser"),
                        onlyView = o.optBoolean("onlyView"),
                        openingWindows = openingWindows(o),
                        latestResvMinutes = rule.optInt("latestResvTime"),
                        maxAdvanceMinutes = rule.optInt("earliestResvTime", -1).takeIf { it >= 0 },
                    )
                )
            }
        }
    }

    fun parseReservations(raw: String): List<Reservation> {
        val data = dataList(raw, "我的预约查询")
        return buildList {
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                val dev = o.optJSONArray("resvDevInfoList")?.optJSONObject(0)
                val memberRows = o.optJSONArray("resvMemberInfoList")
                val memberAccounts = memberRows?.let { rows ->
                    (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optLong("accNo")?.takeIf { id -> id > 0 } }
                        .toSet().takeIf { it.isNotEmpty() && it.size == rows.length() }
                }
                add(
                    Reservation(
                        uuid = o.optString("uuid"),
                        resvId = o.optLong("resvId"),
                        theme = o.optString("testName"),
                        beginTimeMillis = o.optLong("resvBeginTime"),
                        endTimeMillis = o.optLong("resvEndTime"),
                        roomName = dev?.optString("devName").orEmpty(),
                        statusBits = o.optInt("resvStatus", 0),
                        memberCount = memberRows?.length() ?: 0,
                        roomId = dev?.optLong("devId")?.takeIf { it > 0 },
                        memberAccounts = memberAccounts,
                        kind = when (dev?.optInt("sysKind", 0)?.takeIf { it != 0 } ?: o.optInt("sysKind", 0)) {
                            1 -> ReservationKind.Room
                            8, 32 -> ReservationKind.Seat
                            else -> if (o.optInt("resvKind") == 2) ReservationKind.Room else ReservationKind.Unknown
                        },
                    )
                )
            }
        }
    }

    /** bulkAdd 返回 data 数组，每项为一条提交结果。 */
    fun parseBookOutcomes(raw: String): List<BookOutcome> {
        val root = runCatching { JSONObject(raw) }.getOrElse { throw BookingUnconfirmedException() }
        val code = root.optInt("code", Int.MIN_VALUE)
        if (code == Int.MIN_VALUE) throw BookingUnconfirmedException()
        if (code != 0) throw IcSpaceException(root.optString("message").ifBlank { "预约提交失败" })
        val data = root.optJSONArray("data") ?: throw BookingUnconfirmedException()
        return buildList {
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: throw BookingUnconfirmedException()
                val success = o.opt("successfullyInserted") as? Boolean ?: throw BookingUnconfirmedException()
                add(
                    BookOutcome(
                        roomName = o.optString("devName"),
                        beginTime = o.optString("beginTime"),
                        endTime = o.optString("endTime"),
                        success = success,
                        error = o.optString("errorMsg").ifBlank { null },
                    )
                )
            }
        }
    }

    fun parseCancel(raw: String): String {
        val root = runCatching { JSONObject(raw) }.getOrElse { throw IcSpaceException("取消预约返回了无法解析的内容") }
        if (root.optInt("code", -1) != 0) {
            throw IcSpaceException(root.optString("message", "").ifBlank { "取消预约失败" })
        }
        return root.optString("message", "取消成功")
    }

    /** seatMenu 三级树（校区→楼层→区域）摊平为区域列表。 */
    fun parseSeatAreas(raw: String): List<SeatArea> {
        val data = dataList(raw, "座位区域查询")
        return buildList {
            for (i in 0 until data.length()) {
                val campus = data.optJSONObject(i) ?: continue
                val campusName = campus.optString("name")
                val floors = campus.optJSONArray("children") ?: continue
                for (j in 0 until floors.length()) {
                    val floor = floors.optJSONObject(j) ?: continue
                    val floorName = floor.optString("name")
                    val areas = floor.optJSONArray("children") ?: continue
                    for (k in 0 until areas.length()) {
                        val area = areas.optJSONObject(k) ?: continue
                        add(
                            SeatArea(
                                areaId = area.optLong("id"),
                                name = area.optString("name"),
                                campus = campusName,
                                floor = floorName,
                                remain = area.optInt("remainCount", 0),
                                total = area.optInt("totalCount", 0),
                            )
                        )
                    }
                }
            }
        }
    }

    internal fun firstExtensionMinutes(raw: String): Int {
        val data = envelope(raw, "续时查询").optJSONObject("data") ?: throw IcSpaceException("未获取到可续时范围")
        val min = data.optInt("min", -1)
        val duration = if (min == 0) data.optInt("timeInterval", 1).coerceAtLeast(1) else min
        if (min < 0 || duration !in 1..data.optInt("max", 0)) throw IcSpaceException("当前没有可用续时时长")
        return duration
    }

    internal fun tempLeaveUntil(raw: String, devId: Long): Long? =
        envelope(raw, "暂离状态").optJSONArray("data")?.objects()?.firstNotNullOfOrNull {
            it.field(devId.toString()).toLongOrNull()?.takeIf { millis -> millis > 0 }
        }

    internal fun quickActionMessage(raw: String, success: String): String =
        envelope(raw, "预约操作").field("message", "msg").ifBlank { success }

    fun parseCommonSeats(raw: String): List<Seat> {
        val root = envelope(raw, "常用座位")
        val data = root.opt("data")
        val rows = data as? JSONArray ?: (data as? JSONObject)?.optJSONArray("records") ?: return emptyList()
        val normalized = JSONArray()
        for (row in rows.objects()) {
            val location = row.optJSONObject("location") ?: row
            val id = location.optLong("devId", row.optLong("devId"))
            val name = location.field("devName", "seatName", "name")
            if (id > 0 && name.isNotBlank()) {
                normalized.put(row.put("devId", id).put("devName", name))
            }
        }
        return parseSeats(JSONObject().put("code", 0).put("data", normalized).toString())
    }

    /** 座位列表（GET /reserve?sysKind=8&roomIds=…，结构同房间但无人数限制语义）。 */
    fun parseSeats(raw: String): List<Seat> {
        val data = dataList(raw, "座位查询")
        return buildList {
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                val rule = o.optJSONObject("resvRule") ?: JSONObject()
                val open = o.optJSONArray("openTimes")?.optJSONObject(0) ?: JSONObject()
                val busy = buildList {
                    val arr = o.optJSONArray("resvInfo") ?: JSONArray()
                    for (j in 0 until arr.length()) {
                        val s = arr.optJSONObject(j) ?: continue
                        add(
                            BusySlot(
                                start = s.optString("startTime"),
                                end = s.optString("endTime"),
                                title = s.optString("title").ifBlank { null },
                            )
                        )
                    }
                }
                add(
                    Seat(
                        devId = o.optLong("devId"),
                        name = o.optString("devName"),
                        openStart = open.optString("openStartTime"),
                        openEnd = open.optString("openEndTime"),
                        minResvMinutes = rule.optInt("minResvTime", 0),
                        maxResvMinutes = rule.optInt("maxResvTime", 0),
                        timeIntervalMinutes = rule.optInt("timeInterval", 5).coerceAtLeast(1),
                        busySlots = busy,
                        onlyView = o.optBoolean("onlyView"),
                        openingWindows = openingWindows(o),
                        latestResvMinutes = rule.optInt("latestResvTime"),
                        maxAdvanceMinutes = rule.optInt("earliestResvTime", -1).takeIf { it >= 0 },
                    )
                )
            }
        }
    }

    /** 信用分概况：data 形如 {"total8":500,"1":200,"8":500,"total1":300}，total* 为汇总。 */
    fun parseCreditSummary(raw: String): CreditSummary {
        val data = envelope(raw, "信用分查询").optJSONObject("data") ?: JSONObject()
        val entries = buildMap {
            val keys = data.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!k.startsWith("total")) put(k, data.optInt(k))
            }
        }
        val total = entries.entries.maxOfOrNull { it.value } ?: 0
        return CreditSummary(total = total, entries = entries)
    }

    /** 信用分流水。 */
    fun parseCreditRecords(raw: String): List<CreditRecord> {
        val data = envelope(raw, "信用分流水查询").optJSONArray("data") ?: return emptyList()
        return buildList {
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                add(
                    CreditRecord(
                        kind = o.optString("creditKindName"),
                        location = o.optString("devName"),
                        change = o.optInt("thisUseScore"),
                        atMillis = o.optLong("gmtCreate"),
                        memo = o.optString("memo"),
                    )
                )
            }
        }
    }

    /** 各类型研修间实时空闲（home/page/room/idle）。 */
    fun parseIdleSummary(raw: String): List<IdleSummary> {
        val data = envelope(raw, "空闲查询").optJSONArray("data") ?: return emptyList()
        return buildList {
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                add(
                    IdleSummary(
                        kindName = o.optString("name"),
                        idle = o.optInt("idelQuantity"),
                        total = o.optInt("totalQuantity"),
                    )
                )
            }
        }
    }
}
