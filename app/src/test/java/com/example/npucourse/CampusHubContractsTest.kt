package com.example.npucourse

import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelSources
import com.example.npucourse.data.local.entity.ParcelStatuses
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.data.preferences.BackgroundTexture
import com.example.npucourse.data.preferences.ThemeStyle
import com.example.npucourse.data.repository.OfficialGradeRepository
import com.example.npucourse.data.repository.ParcelAggregationRepository
import com.example.npucourse.domain.academic.GradeJson
import com.example.npucourse.domain.auth.*
import com.example.npucourse.domain.campus.*
import com.example.npucourse.domain.campuslife.NetworkCenterSummary
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class CampusHubContractsTest {
    @Test fun portalParsesListsPagesNullableMetadataAndHtml() {
        assertEquals(listOf(PortalColumn("3", "通知")), PortalJson.columns("""{"data":[{"id":3,"name":"通知"},{}]}"""))
        val row = PortalJson.announcements("""{"code":200,"data":{"page":{"unused":1},"records":[
            {"contentId":5,"contentTitle":"通知","summary":null,"content":"<p>Hello</p>","columnName":{}}, {"title":null}]}}""").single()
        assertEquals(PortalAnnouncement("5", "通知", htmlContent="<p>Hello</p>"), row)
        assertTrue(PortalJson.todos("""{"data":null}""").isEmpty())
        assertEquals("申请", PortalJson.todos("""{"data":{"tasks":[{"taskName":"申请","status":null}]}}""").single().title)
        assertTrue(runCatching { PortalJson.books("""{"code":401,"data":[]}""") }.isFailure)
    }

    @Test fun teachingWeekDatesAndCalendarFieldsCanBeAbsent() {
        assertNull(PortalJson.teachingWeek("""{"data":{}}"""))
        assertEquals(8, PortalJson.teachingWeek("""{"data":"秋季 第8周"}""")?.weekNumber)
        assertEquals(3, PortalJson.teachingWeek("""{"data":3}""")?.weekNumber)
        val events = PortalJson.calendarEvents("""{"data":{"events":[{"eventName":"校庆","start":"2026-06-12"},null]}}""")
        assertEquals(listOf(CampusCalendarEvent("校庆","2026-06-12")), events)
    }

    @Test fun booksComputeStatusUsingSchoolDateAndKeepUnparseableDueDates() {
        val books = PortalJson.books("""{"data":{"books":[{"bookName":"A","dueDate":"2026-11-20"},
            {"title":"B","dueDate":"2026-11-21 00:00:00"},{"title":"C","dueDate":"待定"}]}}""", LocalDate.parse("2026-11-21"))
        assertTrue(books[0].isOverdue)
        assertFalse(books[0].isDueSoon)
        assertTrue(books[1].isDueSoon)
        assertFalse(books[2].isDueSoon)
        assertFalse(books[2].isOverdue)
    }

    @Test fun catalogKeepsAllAuditedRowsSortedAndRoutesRemainSearchableOffline() {
        val entries = CampusServiceCatalog.services
        assertEquals(58, entries.size)
        assertEquals(58, entries.distinctBy { it.name }.size)
        assertEquals(10_811_267L, entries.first().clickNum)
        assertEquals(entries.sortedByDescending { it.clickNum }, entries)
        assertEquals(setOf("学业教务","校园生活","办事与审批","后勤与预约","科研与其它"), entries.map { it.category }.toSet())
        assertEquals("二手市场", CampusServiceCatalog.search("market").single().name)
        assertTrue(CampusServiceCatalog.search("教务", "校园生活").isEmpty())
        assertEquals(listOf("grades", "exams"), entries.single { it.name == "翱翔教务" }.nativeRoutes)
        val routes = entries.flatMap { it.nativeRoutes }
        assertTrue(routes.containsAll(listOf("grades","network","portal_announcements","portal_books","portal_calendar","ic_rooms",
            "ic_seats","bus","classrooms","electricity","card")))
        val remote = PortalJson.services("""{"code":0,"data":[{"serviceName":"网络自助","clickNum":"18"},
            {"serviceName":"新增服务","clickNum":22}]}""")
        assertEquals(listOf("新增服务","网络自助"), remote.map { it.name })
        assertEquals(listOf("network"), remote.last().nativeRoutes)
    }

    @Test fun gradesPreferOfficialGpaAndWeightOnlyGradedCreditsIncludingZeroScores() {
        val raw = """{"data":{"semesterId2studentGrades":{"秋":[
            {"course":{"nameZh":"甲","credits":4},"gp":3.5,"gaGrade":"良好"},
            {"courseName":"乙","credits":2,"gp":0},{"courseName":"丙","credits":1,"gaGrade":"通过"}],
            "春":[{"courseName":"丁","gp":4,"credits":0}]}}}"""
        val grades = GradeJson.parse(raw, now=42)
        assertEquals(4, grades.items.size)
        assertEquals(7.0, grades.totalCredits, 0.0)
        assertEquals(14.0 / 6.0, grades.gpa!!, 1e-12)
        assertEquals(42L, grades.updatedAt)
        assertNull(grades.terms.single { it.term == "春" }.gpa)
        assertEquals(3.88, GradeJson.parse("""{"data":{"gpa":3.88,"items":[]}}""").gpa!!, 0.0)
        assertNull(GradeJson.parse("""{"data":{"items":[]}}""").gpa)
        for (bad in listOf("""{"code":401,"data":[]}""","""{"error":"login"}""","""{"items":[{}]}""")) {
            assertTrue(runCatching { GradeJson.parse(bad) }.isFailure)
        }
    }

    @Test fun gradeDomAndJsonShareFieldSemanticsAndCountMalformedRows() {
        val dom = GradeJson.parse("""{"items":[{"课程名":"传热学","课号":"M01","成绩":"优秀","学分":"2.5",
            "课程性质":"必修","课程归属":"专业","修读类别":"重修","计分制":"五级制","是否通过":"是","学期":"秋","recordId":"88"},null,{}],
            "partial":true,"totalRows":8,"gpa":"3.8"}""")
        val api = GradeJson.parse("""{"semesterId2studentGrades":{"秋":[{"course":{"nameZh":"传热学","code":"M01","credits":2.5},
            "gradeId":88,"gaGrade":"优秀","courseProperty":{"nameZh":"必修"},"courseModule":"专业","takeType":"重修",
            "scoreType":"五级制","passed":true}]}}""")
        assertEquals(api.items, dom.items)
        assertEquals(2, dom.unmatchedRows)
        assertTrue(dom.coverageNote.contains("共 8 条"))
        assertEquals(3.8, dom.officialGpa!!, 0.0)
        assertEquals(1.0, dom.recomputedGpa!!, 0.0)
        assertEquals(95.0, dom.weightedPercentage!!, 0.0)
        val fuller = api.copy(items=api.items + api.items.single().copy(recordId="89"))
        val chosen = OfficialGradeRepository.selectSnapshot(fuller, dom)
        assertEquals(2, chosen.items.size)
        assertEquals(3.8, chosen.officialGpa!!, 0.0)
        assertTrue(runCatching { GradeJson.parse("""{"semesterId2studentGrades":{"秋":{}}}""") }.isFailure)
        assertTrue(runCatching { GradeJson.parse("""{"items":[null,{"courseName":"只有名称"}]}""") }.isFailure)
        assertTrue(GradeJson.parse("""{"semesterId2studentGrades":{"秋":[]}}""").items.isEmpty())
    }

    @Test fun webInputsPinTheBusinessOriginAndNeverDisplayQueryStrings() {
        val hosts = "wszf xgpt idle-classroom opac mail xsgl baoxiu lost-found secondhand-market art-reservation print zizhu ecampus jwxt ic yktapp yktpay hq-bus uis authcenter"
        for (subdomain in hosts.split(" ")) {
            val host = "$subdomain.nwpu.edu.cn"
            val direct = "https://$host"
            val vpn = NwpuWebVpnRouter.toWebVpn("$direct/")!!.trimEnd('/')
            assertTrue(NwpuWebVpnRouter.logoutOrigins.containsAll(listOf(vpn,direct)))
            assertTrue(NwpuWebVpnRouter.originGuard(host).contains(vpn))
        }
        val sheet = OfficialGradeRepository.SHEET_URL
        assertTrue(OfficialGradeRepository.isSheet(NwpuWebVpnRouter.toWebVpn(sheet)!!))
        assertFalse(OfficialGradeRepository.isSheet(sheet+"less"))
        assertFalse(OfficialGradeRepository.isSheet(sheet.replace("nwpu.edu.cn","nwpu.edu.cn.example.org")))
        assertTrue(MobileWebAdaptation.adaptationScript("https://uis.nwpu.edu.cn/cas/login").isEmpty())
        assertTrue(MobileWebAdaptation.adaptationScript(NwpuWebVpnRouter.toWebVpn(sheet)).contains("viewport"))
        assertTrue(MobileWebAdaptation.adaptationScript("https://mail.nwpu.edu.cn/cmcuapi/sso/oauth2").contains("viewport"))
        assertEquals(
            "location.origin==='https://teacher.nwpu.edu.cn'",
            NwpuWebVpnRouter.originGuardForUrl("https://teacher.nwpu.edu.cn/profile", "teacher.nwpu.edu.cn"),
        )
        assertEquals(
            "location.origin==='https://mail.nwpu.edu.cn'",
            NwpuWebVpnRouter.originGuardForUrl("https://mail.nwpu.edu.cn/coremail/", "mail.nwpu.edu.cn"),
        )
        assertEquals(
            "location.origin==='https://https-mail-nwpu-edu-cn-443.webvpn.nwpu.edu.cn'",
            NwpuWebVpnRouter.originGuardForUrl("https://https-mail-nwpu-edu-cn-443.webvpn.nwpu.edu.cn/coremail/", "mail.nwpu.edu.cn"),
        )
        assertNull(NwpuWebVpnRouter.originGuardForUrl("https://evil.example.com/", "mail.nwpu.edu.cn"))
        assertNull(NwpuWebVpnRouter.originGuardForUrl("https://teacher.nwpu.edu.cn.example.org/", "teacher.nwpu.edu.cn.example.org"))
        for ((code, expected) in mapOf(-2 to "DNS", -5 to "代理", -6 to "连接", -8 to "超时", -11 to "SSL", -1 to "加载")) {
            val note = CampusNetworkAdvisor.webError(code,"net::ERR_FAILED https://a/?ticket=secret","jwxt.nwpu.edu.cn",
                CampusNetworkEnvironment(network = 3, vpn = true))
            assertTrue(note.contains(expected) && note.contains("jwxt.nwpu.edu.cn") && note.contains("WebVPN"))
            assertTrue(note.contains("ERR_FAILED"))
            assertFalse(note.contains("secret"))
        }
    }

    @Test fun quickActionsRequireExplicitBusinessSuccessAndUseSchoolDurationLimits() {
        assertEquals(15, IcSpaceJson.firstExtensionMinutes("""{"code":0,"data":{"min":0,"max":30,"timeInterval":15}}"""))
        assertEquals(20, IcSpaceJson.firstExtensionMinutes("""{"code":0,"data":{"min":20,"max":20}}"""))
        assertTrue(runCatching { IcSpaceJson.firstExtensionMinutes("""{"code":0,"data":{"min":10,"max":5}}""") }.isFailure)
        assertTrue(runCatching { IcSpaceJson.quickActionMessage("""{"message":"未知"}""", "成功") }.isFailure)
        assertEquals("已受理", IcSpaceJson.quickActionMessage("""{"code":0,"msg":"已受理"}""", "成功"))
        assertEquals(9000L, IcSpaceJson.tempLeaveUntil("""{"code":0,"data":[{"7":9000}]}""", 7))
        assertNull(IcSpaceJson.tempLeaveUntil("""{"code":0,"data":[{"7":9000}]}""", 8))
        val seats = IcSpaceJson.parseCommonSeats("""{"code":0,"data":[{"location":{"devId":7,"devName":"A07"}},null,{}]}""")
        assertEquals(listOf("A07"), seats.map { it.name })
        assertTrue(IcSpaceJson.parseCommonSeats("""{"code":0,"data":null}""").isEmpty())
    }

    @Test fun persistedSettingsAndNetworkSummaryRetainNeutralDefaults() {
        val settings = AppSettings()
        assertEquals(BackgroundTexture.SOFT_GLOW, settings.backgroundTexture)
        assertEquals(14, settings.cardCornerRadiusDp)
        assertEquals(0L, settings.customAccentColor)
        assertTrue(settings.clipboardPickupAutoDetect)
        assertEquals(10, ThemeStyle.entries.size)
        assertEquals(listOf("PAPER","PASTEL","NIGHT","SAKURA","SUNSET","ICE"), ThemeStyle.entries.take(6).map { it.name })
        val summary = Json.decodeFromString<NetworkCenterSummary>("{}")
        assertEquals("https://wszf.nwpu.edu.cn/caslogin_zf.aspx", summary.payUrl)
        assertTrue(summary.billingCycleText.contains("自然月"))
        assertTrue(summary.onlineDevices.isEmpty())
    }

    @Test fun clipboardDedupMatchesActiveOrSameStationRecentAndAllowsReusedCodeAcrossStations() {
        val now = 1_000_000_000L
        val activeAtStation = ParcelEntity(
            id = 1, trackingNumber = "SF1001", carrierCode = "SF", carrierName = "顺丰",
            source = ParcelSources.IMPORT, lastSource = ParcelSources.IMPORT,
            status = ParcelStatuses.IN_STATION, pickupCode = "1-2-3456", stationName = "海天苑菜鸟驿站",
            arrivedAtMillis = now - 3_600_000L, updatedAtMillis = now,
        )
        val pickedOld = ParcelEntity(
            id = 2, trackingNumber = "YT2002", carrierCode = "YT", carrierName = "圆通",
            source = ParcelSources.IMPORT, lastSource = ParcelSources.IMPORT,
            status = ParcelStatuses.PICKED, pickupCode = "8-9-0001", stationName = "星天苑菜鸟驿站",
            arrivedAtMillis = now - 10 * 86_400_000L, updatedAtMillis = now,
        )
        val candidates = listOf(activeAtStation, pickedOld)
        // Same tracking matches even if station/code differ
        assertTrue(ParcelAggregationRepository.isDuplicatePickupNotice(
            PickupNotice(code = "9-9-9999", place = "其他站点", tracking = "sf1001"), candidates, now))
        // Different station with same code does NOT suppress
        assertFalse(ParcelAggregationRepository.isDuplicatePickupNotice(
            PickupNotice(code = "1-2-3456", place = "启真楼丰巢柜"), candidates, now))
        // Same station + same code, but DIFFERENT explicit tracking numbers do NOT suppress
        assertFalse(ParcelAggregationRepository.isDuplicatePickupNotice(
            PickupNotice(code = "1-2-3456", place = "海天苑菜鸟驿站", tracking = "SF9999"), candidates, now))
        // Active unpicked parcel with blank notice station still suppresses
        assertTrue(ParcelAggregationRepository.isDuplicatePickupNotice(
            PickupNotice(code = "1-2-3456"), candidates, now))
        // Picked > 7 days ago does NOT suppress reused code
        assertFalse(ParcelAggregationRepository.isDuplicatePickupNotice(
            PickupNotice(code = "8-9-0001", place = "星天苑菜鸟驿站"), candidates, now))
        val legacy = Json { ignoreUnknownKeys = true }.decodeFromString<PortalHubSnapshot>("""{"updatedAt":123}""")
        assertFalse(legacy.hasSectionTimestamps)
        assertEquals(123L, legacy.updatedAt)
        val newEmpty = Json.decodeFromString<PortalHubSnapshot>(
            Json.encodeToString(PortalHubSnapshot(updatedAt = 456L, hasSectionTimestamps = true)),
        )
        assertTrue(newEmpty.hasSectionTimestamps)
        assertEquals(0L, newEmpty.announcementsUpdatedAt)
    }
}
