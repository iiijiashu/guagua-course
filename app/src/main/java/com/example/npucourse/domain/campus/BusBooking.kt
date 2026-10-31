package com.example.npucourse.domain.campus

import org.json.JSONObject

/**
 * 翱翔门户「校车预约」H5（https://hq-bus.nwpu.edu.cn/bs）的接口数据模型与解析。
 *
 * 接口为 POST https://hq-bus.nwpu.edu.cn/api/<Name>，表单编码，返回 JSON：
 * - GetMyAppointment：`{YYRGH, YYZT}` → `data.list`（我的预约）
 * - GetRouteByType：`{type}` → `data.filteredBusRoutes` + `data.reservationDays`
 * - GetReserveInfoList：`{rq, xllx, xlId, gh}` → 班次列表
 * - GetAppointmentOrder：`{YYRGH, CCRQ, objid, SJD}` → `{yydh, yyzt}`（重复预约检查）
 * - ConfirmAppointment：`{PBGLID, date, account}` → 订单号（失败为 `error:...`）
 * - GetPrePayOrderNo：`{orderNo, date, schedulingMngID}` → "" | "0" | 支付单号
 * - CancelTheReservation：`{objid}` → `{isSuccess, data}`
 * 所有请求额外附带学号字段 `no`。
 */
object BusBookingJson {

    /** 我的预约列表项。 */
    data class Appointment(
        val id: String,            // objid（取消预约时使用）
        val vehicleType: String,   // bclx 车辆类型，如“通勤车”
        val routeName: String,     // xl 线路名，如“长安到友谊”
        val departText: String,    // fcsj 发车时间描述，如“今天 8:00-9:10”
        val passenger: String,     // yyr 预约人
        val bookedAt: String,      // yysj 预约时间
        val orderNo: String,       // yydh 预约单号
        val origin: String,        // qd 起点
        val destination: String,   // zd 终点
        val boardingPoint: String, // fcdd 发车地点
        val fee: String,           // fy 费用
        val status: String,        // ZT 状态：“待核验”或“待支付”
        val voidsInMinutes: Int,   // syzfsj 待支付剩余作废分钟数（其余状态为 0）
    ) {
        val cancellable: Boolean get() = status == "待核验"
    }

    /** 校车线路。 */
    data class Route(
        val id: String,            // Objid
        val name: String,          // Name 如“友谊到长安”
        val origin: String,        // StartStation
        val destination: String,   // EndStation
        val studentCharge: String, // StudentCharge
    )

    /** GetRouteByType 的完整结果。 */
    data class RouteQuery(
        val routes: List<Route>,
        /** TQYYXZTS：可提前预约的天数（含当天）。 */
        val advanceDays: Int,
    )

    /** 可预约班次。 */
    data class Ride(
        val id: String,       // objId
        val departTime: String, // fcsj 如“18:00”
        val booked: Int,      // yyrs 已预约人数
        val capacity: Int,    // kyyrs 可预约人数
        val tip: String,      // tsxx 提示信息
        val cutoff: String,   // yyjzxx 预约截止信息
        val open: Boolean,    // sfkyy 是否可预约
        val note: String,     // bcms 备注
    ) {
        val remaining: Int get() = (capacity - booked).coerceAtLeast(0)
    }

    /** GetAppointmentOrder 的重复预约检查结果。 */
    data class OrderCheck(val orderNo: String, val status: String) {
        val hasOrder get() = orderNo.isNotBlank()
    }

    class BusBookingException(message: String) : Exception(message)

    private fun envelope(raw: String): JSONObject {
        val root = runCatching { JSONObject(raw) }.getOrElse { throw BusBookingException("校车服务返回了无法解析的内容") }
        check(root.optBoolean("isSuccess")) { root.optString("message", "").ifBlank { "校车服务请求失败" } }
        return root
    }

    /** 解析 GetMyAppointment 响应。`statusText` 为界面传入的状态筛选（如“待核验”）。 */
    fun parseAppointments(raw: String): List<Appointment> {
        val root = envelope(raw)
        val list = root.optJSONObject("data")?.optJSONArray("list") ?: return emptyList()
        val result = mutableListOf<Appointment>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            result += Appointment(
                id = o.optString("objid"),
                vehicleType = o.optString("bclx"),
                routeName = o.optString("xl"),
                departText = o.optString("fcsj"),
                passenger = o.optString("yyr"),
                bookedAt = o.optString("yysj").replace("T", " "),
                orderNo = o.optString("yydh"),
                origin = o.optString("qd"),
                destination = o.optString("zd"),
                boardingPoint = o.optString("fcdd"),
                fee = o.optString("fy"),
                status = o.optString("ZT"),
                voidsInMinutes = o.optInt("syzfsj", 0),
            )
        }
        return result
    }

    /** 解析 GetRouteByType 响应。 */
    fun parseRoutes(raw: String): RouteQuery {
        val root = envelope(raw)
        val data = root.optJSONObject("data") ?: throw BusBookingException("校车线路数据缺失")
        val routes = data.optJSONArray("filteredBusRoutes") ?: org.json.JSONArray()
        val parsed = mutableListOf<Route>()
        for (i in 0 until routes.length()) {
            val o = routes.optJSONObject(i) ?: continue
            parsed += Route(
                id = o.optString("Objid"),
                name = o.optString("Name"),
                origin = o.optString("StartStation"),
                destination = o.optString("EndStation"),
                studentCharge = o.optString("StudentCharge"),
            )
        }
        val advanceDays = data.optJSONObject("reservationDays")?.optString("TQYYXZTS")?.toIntOrNull() ?: 1
        return RouteQuery(parsed, advanceDays.coerceIn(1, 14))
    }

    /** 解析 GetReserveInfoList 响应。 */
    fun parseRides(raw: String): List<Ride> {
        val root = envelope(raw)
        val array = root.optJSONArray("data") ?: return emptyList()
        val result = mutableListOf<Ride>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            result += Ride(
                id = o.optString("objId"),
                departTime = o.optString("fcsj"),
                booked = o.optInt("yyrs", 0),
                capacity = o.optString("kyyrs").toIntOrNull() ?: 0,
                tip = o.optString("tsxx"),
                cutoff = o.optString("yyjzxx"),
                open = o.optBoolean("sfkyy", false),
                note = o.optString("bcms"),
            )
        }
        return result
    }

    /** 解析 GetAppointmentOrder 响应。 */
    fun parseOrderCheck(raw: String): OrderCheck {
        val root = envelope(raw)
        val data = root.optJSONObject("data") ?: return OrderCheck("", "")
        return OrderCheck(orderNo = data.optString("yydh"), status = data.optString("yyzt"))
    }

    /**
     * 解析 ConfirmAppointment / GetPrePayOrderNo 响应：data 为字符串。
     * 失败时抛出 [BusBookingException]（内容去掉 "error:" 前缀）。
     */
    fun parseTextResult(raw: String): String {
        val root = envelope(raw)
        val text = root.opt("data")?.toString() ?: throw BusBookingException("校车服务返回为空")
        if (text.contains("error")) {
            throw BusBookingException(text.substringAfter("error:").ifBlank { "校车预约失败" })
        }
        return text
    }

    /** 解析 CancelTheReservation 响应，返回成功与提示文案。 */
    fun parseCancel(raw: String): String {
        val root = runCatching { JSONObject(raw) }.getOrElse { throw BusBookingException("校车服务返回了无法解析的内容") }
        val text = root.optString("data")
        check(root.optInt("isSuccess", 0) == 1 || root.optBoolean("isSuccess", false)) {
            text.ifBlank { "取消预约失败" }
        }
        return text.ifBlank { "取消成功" }
    }
}
