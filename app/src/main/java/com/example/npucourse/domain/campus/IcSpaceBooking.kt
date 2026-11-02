package com.example.npucourse.domain.campus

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
        val earliestResvMinutes: Int, // resvRule.earliestResvTime 需提前多少分钟
        val cancelMinutes: Int,   // resvRule.cancelTime 开始前多少分钟内不可取消
        val timeIntervalMinutes: Int, // resvRule.timeInterval 起止时间粒度（分钟）
        val busySlots: List<BusySlot>, // resvInfo：查询日期段内已被占用/停开的时段
        /** 学校是否下发了人数规则（minUser/maxUser 字段）。缺失时提交端必须拦下，防违约。 */
        val rulesKnown: Boolean = true,
    )

    /** 已占用时段（他人预约或维护），时间为服务器格式 "yyyy-MM-dd HH:mm:ss"。 */
    data class BusySlot(val start: String, val end: String, val title: String?) {
        /** 与同一天 [date]（"yyyy-MM-dd"）的 [beginTime]/[endTime]（"HH:mm"）是否重叠。 */
        fun overlaps(date: String, beginTime: String, endTime: String): Boolean {
            val begin = "$date $beginTime:00"
            val end = "$date $endTime:00"
            return start < end && begin < this.end
        }
    }

    /** 我的预约列表项。 */
    data class Reservation(
        val uuid: String,         // 取消预约时使用
        val resvId: Long,
        val theme: String,        // testName 预约主题
        val beginTimeMillis: Long, // resvBeginTime epoch 毫秒
        val endTimeMillis: Long,
        val roomName: String,     // resvDevInfoList[0].devName
        val statusBits: Int,      // resvStatus 位掩码（2=未开始 4=已开始 16=违约 128=已结束…）
        val memberCount: Int,     // resvMemberInfoList.length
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
    ) {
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

    class IcSpaceException(message: String) : Exception(message)

    /** 校验 {code:0} 信封并返回 data。 */
    private fun envelope(raw: String, what: String): JSONObject {
        val root = runCatching { JSONObject(raw) }.getOrElse { throw IcSpaceException("$what 返回了无法解析的内容") }
        if (root.optInt("code", -1) != 0) {
            throw IcSpaceException(root.optString("message", "").ifBlank { "$what 失败" })
        }
        return root
    }

    fun parseCategories(raw: String): List<Category> {
        val data = envelope(raw, "房间分类查询").optJSONArray("data") ?: return emptyList()
        return buildList {
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                add(Category(o.optLong("kindId"), o.optString("kindName")))
            }
        }
    }

    fun parseRooms(raw: String): List<Room> {
        val data = envelope(raw, "房间查询").optJSONArray("data") ?: return emptyList()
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
                    )
                )
            }
        }
    }

    fun parseReservations(raw: String): List<Reservation> {
        val data = envelope(raw, "我的预约查询").optJSONArray("data") ?: return emptyList()
        return buildList {
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                val dev = o.optJSONArray("resvDevInfoList")?.optJSONObject(0)
                add(
                    Reservation(
                        uuid = o.optString("uuid"),
                        resvId = o.optLong("resvId"),
                        theme = o.optString("testName"),
                        beginTimeMillis = o.optLong("resvBeginTime"),
                        endTimeMillis = o.optLong("resvEndTime"),
                        roomName = dev?.optString("devName").orEmpty(),
                        statusBits = o.optInt("resvStatus", 0),
                        memberCount = o.optJSONArray("resvMemberInfoList")?.length() ?: 0,
                    )
                )
            }
        }
    }

    /** bulkAdd 返回 data 数组，每项为一条提交结果。 */
    fun parseBookOutcomes(raw: String): List<BookOutcome> {
        val data = envelope(raw, "预约提交").optJSONArray("data") ?: return emptyList()
        return buildList {
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                add(
                    BookOutcome(
                        roomName = o.optString("devName"),
                        beginTime = o.optString("beginTime"),
                        endTime = o.optString("endTime"),
                        success = o.optBoolean("successfullyInserted"),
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
        val data = envelope(raw, "座位区域查询").optJSONArray("data") ?: return emptyList()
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

    /** 座位列表（GET /reserve?sysKind=8&roomIds=…，结构同房间但无人数限制语义）。 */
    fun parseSeats(raw: String): List<Seat> {
        val data = envelope(raw, "座位查询").optJSONArray("data") ?: return emptyList()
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
