package com.example.npucourse

import com.example.npucourse.domain.campus.BusBookingJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 校车预约接口解析测试。夹具来自翱翔门户校车预约 H5 的真实响应
 * （https://hq-bus.nwpu.edu.cn/api，已去除个人敏感字段值）。
 */
class BusBookingJsonTest {

    @Test
    fun `parses my appointments with readable chinese fields`() {
        val raw = """
            {"isSuccess":true,"data":{"list":[{"bclx":"通勤车","xl":"长安到友谊","fcsj":"今天 8:00-9:10",
            "yyr":"郑锦辉","yysj":"2026-10-29T18:30:56","yydh":"6fb4b10885ac4cd8ac7301befde4eb4d",
            "yktyfddh":"2026102918301300000183031073","fy":"5.00","qd":"长安校区","zd":"友谊校区",
            "fcdd":"长安校区-翱翔学生活动中心西侧校车乘车点","objid":"50132610297d44a08b","TKFY":"0.00",
            "ZT":"待核验","syzfsj":0,"panduan":true}],"isNeedServerTime":true},"IsOpenDialog":false}
        """.trimIndent()
        val appointments = BusBookingJson.parseAppointments(raw)
        assertEquals(1, appointments.size)
        val appointment = appointments.single()
        assertEquals("50132610297d44a08b", appointment.id)
        assertEquals("长安到友谊", appointment.routeName)
        assertEquals("今天 8:00-9:10", appointment.departText)
        assertEquals("待核验", appointment.status)
        assertEquals("5.00", appointment.fee)
        assertEquals("长安校区-翱翔学生活动中心西侧校车乘车点", appointment.boardingPoint)
        assertEquals("2026-10-29 18:30:56", appointment.bookedAt)
        assertEquals(true, appointment.cancellable)
        assertEquals(0, appointment.voidsInMinutes)
    }

    @Test
    fun `parses unpaid appointment with auto void countdown`() {
        val raw = """
            {"isSuccess":true,"data":{"list":[{"bclx":"通勤车","xl":"长安到友谊","fcsj":"明天 8:00-9:10",
            "yyr":"郑锦辉","yysj":"2026-10-31T02:07:13","yydh":"5f5b2c72b4384cd2bf564ac2e238c4ce",
            "yktyfddh":"","fy":"5.00","qd":"长安校区","zd":"友谊校区",
            "fcdd":"长安校区-翱翔学生活动中心西侧校车乘车点","objid":"5013261031894bd261","TKFY":"0.00",
            "ZT":"待支付","syzfsj":3,"panduan":false}],"isNeedServerTime":true},"IsOpenDialog":false}
        """.trimIndent()
        val appointment = BusBookingJson.parseAppointments(raw).single()
        assertEquals("待支付", appointment.status)
        assertEquals(false, appointment.cancellable)
        assertEquals(3, appointment.voidsInMinutes)
    }

    @Test
    fun `parses empty appointment list`() {
        assertEquals(emptyList<BusBookingJson.Appointment>(), BusBookingJson.parseAppointments("""{"isSuccess":true,"data":{"list":[]}}"""))
    }

    @Test
    fun `rejects failed appointment response`() {
        assertThrows(IllegalStateException::class.java) {
            BusBookingJson.parseAppointments("""{"isSuccess":false,"message":"没有访问权限01","data":null}""")
        }
    }

    @Test
    fun `parses routes with advance days`() {
        val raw = """
            {"isSuccess":true,"data":{"filteredBusRoutes":[
            {"Objid":"500523072765433242700000001","Type":"通勤车","Name":"友谊到长安","StartStation":"友谊校区",
            "EndStation":"长安校区","StudentCharge":"5","TeacherStaffCharge":"0"},
            {"Objid":"500523072726988330600000002","Type":"通勤车","Name":"长安到友谊","StartStation":"长安校区",
            "EndStation":"友谊校区","StudentCharge":"5","TeacherStaffCharge":"0"}],
            "reservationDays":{"YYWYXZTS":"7","TQYYXZTS":"2","JCTQYYXZTS":"60"},
            "isNeedServerTime":true},"IsOpenDialog":false}
        """.trimIndent()
        val query = BusBookingJson.parseRoutes(raw)
        assertEquals(2, query.routes.size)
        assertEquals(2, query.advanceDays)
        val route = query.routes.first()
        assertEquals("友谊到长安", route.name)
        assertEquals("友谊校区", route.origin)
        assertEquals("长安校区", route.destination)
        assertEquals("5", route.studentCharge)
    }

    @Test
    fun `parses rides and exposes remaining seats`() {
        val raw = """
            {"isSuccess":true,"data":[
            {"objId":"501423091456670983200000029","fcsj":"14:00","yyrs":70,"kyyrs":"70",
            "tsxx":"距离发车时间还有12小时33分钟，请你合理安排时间","yyjzxx":"2026-10-31 13:30截止预约",
            "sfkyy":false,"xshyrs":0,"jshyrs":0,"zhyrs":0,"bcms":""},
            {"objId":"501423091468558694400000031","fcsj":"18:00","yyrs":271,"kyyrs":"300",
            "tsxx":"距离发车时间还有16小时33分钟，请你合理安排时间","yyjzxx":"2026-10-31 15:30截止预约",
            "sfkyy":true,"xshyrs":0,"jshyrs":0,"zhyrs":0,"bcms":"16：00-18:00"}],
            "IsOpenDialog":false}
        """.trimIndent()
        val rides = BusBookingJson.parseRides(raw)
        assertEquals(2, rides.size)
        val full = rides[0]
        assertEquals("14:00", full.departTime)
        assertEquals(70, full.booked)
        assertEquals(70, full.capacity)
        assertEquals(0, full.remaining)
        assertEquals(false, full.open)
        val open = rides[1]
        assertEquals(29, open.remaining)
        assertTrue(open.open)
        assertEquals("16：00-18:00", open.note)
    }

    @Test
    fun `parses order check`() {
        val raw = """{"isSuccess":true,"data":{"yydh":"","yyzt":""},"IsOpenDialog":false}"""
        val check = BusBookingJson.parseOrderCheck(raw)
        assertEquals(false, check.hasOrder)
        val booked = BusBookingJson.parseOrderCheck(
            """{"isSuccess":true,"data":{"yydh":"abc123","yyzt":"待核验"},"IsOpenDialog":false}"""
        )
        assertTrue(booked.hasOrder)
        assertEquals("待核验", booked.status)
    }

    @Test
    fun `parses confirm success and error`() {
        assertEquals("2026102918301300000183031073", BusBookingJson.parseTextResult("""{"isSuccess":true,"data":"2026102918301300000183031073"}"""))
        assertEquals("0", BusBookingJson.parseTextResult("""{"isSuccess":true,"data":"0"}"""))
        val failure = assertThrows(BusBookingJson.BusBookingException::class.java) {
            BusBookingJson.parseTextResult("""{"isSuccess":true,"data":"error:该班次已满"}""")
        }
        assertEquals("该班次已满", failure.message)
    }

    @Test
    fun `parses cancel result`() {
        assertEquals("取消成功", BusBookingJson.parseCancel("""{"isSuccess":1,"data":"取消成功"}"""))
        assertEquals("已取消", BusBookingJson.parseCancel("""{"isSuccess":true,"data":"已取消"}"""))
        assertThrows(IllegalStateException::class.java) {
            BusBookingJson.parseCancel("""{"isSuccess":0,"data":"取消失败"}""")
        }
    }
}
