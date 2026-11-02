package com.example.npucourse

import com.example.npucourse.domain.campus.IcSpaceJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 图书馆空间管理系统（研修间预约）的 JSON 解析测试，样例取自官方接口实测返回。 */
class IcSpaceJsonTest {

    @Test
    fun `parses room categories`() {
        val raw = """
            {"code":0,"message":"查询成功","data":[
              {"kindId":770320,"kindName":"友谊校区研修间（1-4人）","kindClass":1},
              {"kindId":770318,"kindName":"友谊校区研修间（4-8人）","kindClass":1}
            ]}
        """.trimIndent()
        val cats = IcSpaceJson.parseCategories(raw)
        assertEquals(2, cats.size)
        assertEquals(770320L, cats[0].kindId)
        assertEquals("友谊校区研修间（1-4人）", cats[0].kindName)
    }

    @Test
    fun `parses rooms with resv rule and open times`() {
        val raw = """
            {"code":0,"message":"查询成功","data":[
              {"devId":770326,"devSn":770326,"devName":"研修间1(南501)","minUser":1,"maxUser":4,
               "kindId":770320,"kindName":"友谊校区研修间（1-4人）","labName":"友谊校区图书馆东馆五层",
               "openStart":"08:30","openEnd":"22:00",
               "openTimes":[{"openStartTime":"08:30","openEndTime":"22:00","openLimit":1}],
               "resvRule":{"minResvTime":30,"maxResvTime":180,"earliestResvTime":2880,"cancelTime":15}}
            ]}
        """.trimIndent()
        val rooms = IcSpaceJson.parseRooms(raw)
        assertEquals(1, rooms.size)
        val room = rooms[0]
        assertEquals(770326L, room.devId)
        assertEquals("研修间1(南501)", room.name)
        assertEquals(1, room.minUsers)
        assertEquals(4, room.maxUsers)
        assertEquals("08:30", room.openStart)
        assertEquals("22:00", room.openEnd)
        assertEquals(30, room.minResvMinutes)
        assertEquals(180, room.maxResvMinutes)
        assertEquals(2880, room.earliestResvMinutes)
        assertEquals(15, room.cancelMinutes)
        assertTrue("规则字段齐全时应标记 rulesKnown=true", room.rulesKnown)
    }

    @Test
    fun `missing user rule fields marks room as rules unknown`() {
        // 回归：学校改字段名（minUser/maxUser 消失）时，缺省 1 人会让"多人间禁止单人预约"
        // 的拦截静默失效，学生单人约 4-8 人间 → 违约扣信用分。此时必须标记 rulesKnown=false，
        // 由 UI 禁止提交并说明原因。
        val raw = """
            {"code":0,"message":"查询成功","data":[
              {"devId":770326,"devSn":770326,"devName":"研修间1(南501)",
               "kindId":770320,"kindName":"友谊校区研修间","labName":"友谊校区图书馆东馆五层",
               "openStart":"08:30","openEnd":"22:00",
               "openTimes":[{"openStartTime":"08:30","openEndTime":"22:00","openLimit":1}],
               "resvRule":{"minResvTime":30,"maxResvTime":180}}
            ]}
        """.trimIndent()
        val room = IcSpaceJson.parseRooms(raw)[0]
        assertFalse("规则字段缺失时必须标记 rulesKnown=false", room.rulesKnown)
    }

    @Test
    fun `parses my reservations with cancellable state`() {
        val raw = """
            {"code":0,"message":"查询成功","data":[
              {"uuid":"8b524f23b77d40bf9aa955612e81fa95","resvId":6800099,"testName":"小组学习",
               "resvBeginTime":1793505600000,"resvEndTime":1793509200000,"resvStatus":1027,
               "resvDevInfoList":[{"devId":770344,"devName":"研修间5(南509)"}],
               "resvMemberInfoList":[{"accNo":100141197}]}
            ]}
        """.trimIndent()
        val list = IcSpaceJson.parseReservations(raw)
        assertEquals(1, list.size)
        val res = list[0]
        assertEquals("8b524f23b77d40bf9aa955612e81fa95", res.uuid)
        assertEquals(6800099L, res.resvId)
        assertEquals("小组学习", res.theme)
        assertEquals("研修间5(南509)", res.roomName)
        assertEquals(1, res.memberCount)
        assertTrue(res.cancellable)
        assertTrue(res.upcoming)
    }

    @Test
    fun `finished reservation is not cancellable`() {
        val raw = """
            {"code":0,"message":"查询成功","data":[
              {"uuid":"x","resvId":1,"resvStatus":128,
               "resvDevInfoList":[{"devName":"研修间2"}],"resvMemberInfoList":[]}
            ]}
        """.trimIndent()
        val res = IcSpaceJson.parseReservations(raw)[0]
        assertFalse(res.cancellable)
        assertFalse(res.upcoming)
    }

    @Test
    fun `parses bulkAdd outcomes with success and business error`() {
        val ok = """
            {"code":0,"message":"操作成功","data":[
              {"devName":"研修间5(南509)","successfullyInserted":true,
               "beginTime":"2026-11-01 12:00:00","endTime":"2026-11-01 13:00:00","errorMsg":null}
            ]}
        """.trimIndent()
        val okList = IcSpaceJson.parseBookOutcomes(ok)
        assertEquals(1, okList.size)
        assertTrue(okList[0].success)
        assertEquals(null, okList[0].error)

        val rejected = """
            {"code":0,"message":"操作成功","data":[
              {"devName":"研修间1(南501)","successfullyInserted":false,
               "beginTime":"2026-11-01 19:00:00","endTime":"2026-11-01 20:00:00",
               "errorMsg":"当前设备在网站未开放"}
            ]}
        """.trimIndent()
        val bad = IcSpaceJson.parseBookOutcomes(rejected)
        assertFalse(bad[0].success)
        assertEquals("当前设备在网站未开放", bad[0].error)
    }

    @Test
    fun `business failure envelope throws with message`() {
        val raw = """{"code":1,"message":"预约日期不能为空","data":null}"""
        val ex = assertThrows(IcSpaceJson.IcSpaceException::class.java) {
            IcSpaceJson.parseRooms(raw)
        }
        assertEquals("预约日期不能为空", ex.message)
    }

    @Test
    fun `cancel failure surfaces server message`() {
        val raw = """{"code":1,"message":"预约已开始，不能取消","data":null}"""
        val ex = assertThrows(IcSpaceJson.IcSpaceException::class.java) {
            IcSpaceJson.parseCancel(raw)
        }
        assertEquals("预约已开始，不能取消", ex.message)
    }

    @Test
    fun `parses busy slots from reserve response`() {
        val raw = """
            {"code":0,"message":"查询成功","data":[
              {"devId":770330,"devName":"研修间2(南503)","minUser":1,"maxUser":8,
               "openTimes":[{"openStartTime":"08:30","openEndTime":"22:00","openLimit":1}],
               "resvRule":{"minResvTime":30,"maxResvTime":180,"earliestResvTime":2880,"cancelTime":15,"timeInterval":5},
               "resvInfo":[
                 {"startTime":"2026-11-02 13:40:00","endTime":"2026-11-02 16:40:00","title":"个人面试","resvStatus":1027},
                 {"startTime":"2026-11-02 19:30:00","endTime":"2026-11-02 22:00:00","title":null,"resvStatus":1027}
               ]}
            ]}
        """.trimIndent()
        val room = IcSpaceJson.parseRooms(raw)[0]
        assertEquals(2, room.busySlots.size)
        assertEquals("个人面试", room.busySlots[0].title)
        assertEquals(5, room.timeIntervalMinutes)
        // 重叠判断：与 14:00-15:00 冲突、与 17:00-18:00 不冲突、跨日期不冲突
        assertTrue(room.busySlots[0].overlaps("2026-11-02", "14:00", "15:00"))
        assertFalse(room.busySlots[0].overlaps("2026-11-02", "17:00", "18:00"))
        assertFalse(room.busySlots[0].overlaps("2026-11-03", "14:00", "15:00"))
        // 相邻但不重叠（16:40 结束 vs 16:40 开始）不算冲突
        assertFalse(room.busySlots[0].overlaps("2026-11-02", "16:40", "17:40"))
    }

    @Test
    fun `parses seat areas from three-level tree`() {
        val raw = """
            {"code":0,"message":"查询成功","data":[
              {"id":2,"name":"友谊校区","totalCount":28,"remainCount":12,"children":[
                {"id":864493,"name":"友谊校区五层","totalCount":28,"remainCount":12,"children":[
                  {"id":1497953,"name":"502翱翔空间","totalCount":28,"remainCount":12}
                ]}
              ]},
              {"id":3,"name":"长安校区","totalCount":265,"remainCount":128,"children":[
                {"id":864494,"name":"长安校区一层","totalCount":80,"remainCount":80,"children":[
                  {"id":1497949,"name":"自修室（108室）","totalCount":80,"remainCount":80}
                ]}
              ]}
            ]}
        """.trimIndent()
        val areas = IcSpaceJson.parseSeatAreas(raw)
        assertEquals(2, areas.size)
        assertEquals(1497953L, areas[0].areaId)
        assertEquals("502翱翔空间", areas[0].name)
        assertEquals("友谊校区", areas[0].campus)
        assertEquals("友谊校区五层", areas[0].floor)
        assertEquals(12, areas[0].remain)
        assertEquals(28, areas[0].total)
        assertEquals("自修室（108室）", areas[1].name)
        assertEquals(80, areas[1].remain)
    }

    @Test
    fun `parses seats with busy slots`() {
        val raw = """
            {"code":0,"message":"查询成功","data":[
              {"devId":1498326,"devName":"502-15","devProp":2,
               "openTimes":[{"openStartTime":"08:00","openEndTime":"22:30","openLimit":1}],
               "resvRule":{"minResvTime":0,"maxResvTime":600,"timeInterval":5},
               "resvInfo":[{"startTime":"2026-11-01 14:00:00","endTime":"2026-11-01 22:30:00","resvStatus":1093}]}
            ]}
        """.trimIndent()
        val seats = IcSpaceJson.parseSeats(raw)
        assertEquals(1, seats.size)
        val seat = seats[0]
        assertEquals(1498326L, seat.devId)
        assertEquals("502-15", seat.name)
        assertEquals(600, seat.maxResvMinutes)
        assertEquals(1, seat.busySlots.size)
        assertTrue(seat.conflicts("2026-11-01", "15:00", "16:00"))
        assertFalse(seat.conflicts("2026-11-01", "10:00", "12:00"))
        assertFalse(seat.conflicts("2026-11-02", "15:00", "16:00"))
    }

    @Test
    fun `parses credit summary and records`() {
        val summaryRaw = """{"code":0,"message":"查询成功","data":{"total8":500,"1":200,"8":500,"total1":300}}"""
        val summary = IcSpaceJson.parseCreditSummary(summaryRaw)
        assertEquals(500, summary.total)
        assertEquals(2, summary.entries.size)
        assertTrue(summary.entries.containsKey("1"))

        val recordsRaw = """
            {"code":0,"message":"查询成功","data":[
              {"creditKindId":1,"creditKindName":"预约不来","devName":"研修间19(722)","status":1,
               "thisUseScore":100,"gmtCreate":1792923355000,"memo":""}
            ]}
        """.trimIndent()
        val records = IcSpaceJson.parseCreditRecords(recordsRaw)
        assertEquals(1, records.size)
        assertEquals("预约不来", records[0].kind)
        assertEquals("研修间19(722)", records[0].location)
        assertEquals(100, records[0].change)
    }

    @Test
    fun `parses idle summary`() {
        val raw = """
            {"code":0,"message":"查询成功","data":[
              {"name":"友谊校区研修间（4-8人）","idelQuantity":5,"totalQuantity":7},
              {"name":"长安校区研修间（2-8人）","idelQuantity":0,"totalQuantity":9}
            ]}
        """.trimIndent()
        val list = IcSpaceJson.parseIdleSummary(raw)
        assertEquals(2, list.size)
        assertEquals(5, list[0].idle)
        assertEquals(7, list[0].total)
        assertEquals(0, list[1].idle)
    }
}
