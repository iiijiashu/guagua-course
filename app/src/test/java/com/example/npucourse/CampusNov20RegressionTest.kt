package com.example.npucourse

import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelStatuses
import com.example.npucourse.data.preferences.BookingPreset
import com.example.npucourse.data.preferences.CampusSnapshot
import com.example.npucourse.data.preferences.retainCampusSnapshot
import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.domain.auth.CampusNetworkEnvironment
import com.example.npucourse.domain.auth.CampusRoute
import com.example.npucourse.domain.auth.CampusRouteMemory
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.domain.campus.BusDirection
import com.example.npucourse.domain.campus.CampusClass
import com.example.npucourse.domain.campus.CrossCampusBusPlanner
import com.example.npucourse.domain.campus.IcSpaceJson
import com.example.npucourse.domain.classroom.ClassroomFreeStreak
import com.example.npucourse.domain.classroom.ClassroomSlot
import com.example.npucourse.domain.classroom.ClassroomSlotStatus
import com.example.npucourse.domain.classroom.OfficialClassroomUnit
import com.example.npucourse.domain.group.LocalBusyTime
import com.example.npucourse.domain.group.LocalFreeTimeCodec
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.widget.WidgetCourseOccurrence
import com.example.npucourse.widget.WidgetScheduleSnapshot
import com.example.npucourse.widget.courseWidgetStatus
import com.example.npucourse.widget.pickupWidgetSummary
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class CampusNov20RegressionTest {
    @Test fun networkSsoUsesOnlyTheRegisteredServicePort() {
        val direct = "https://zizhu.nwpu.edu.cn:8900/sso/ids/index?next=%2F#/home"
        val wrapped = "https://https-zizhu-nwpu-edu-cn-8900.webvpn.nwpu.edu.cn/sso/ids/index?next=%2F#/home"
        assertEquals(wrapped, NwpuWebVpnRouter.toWebVpn(direct))
        assertEquals(wrapped, NwpuWebVpnRouter.toWebVpn(wrapped))
        assertEquals(direct, NwpuWebVpnRouter.toDirect(wrapped))
        assertEquals("zizhu.nwpu.edu.cn", NwpuWebVpnRouter.host(wrapped))
        assertTrue(NwpuWebVpnRouter.isWrapped(wrapped))
        assertNull(NwpuWebVpnRouter.host(wrapped.replace(".cn/", ".cn:8900/")))
        assertNull(NwpuWebVpnRouter.host(direct.replace("8900", "8901")))
        val guard = NwpuWebVpnRouter.originGuard("zizhu.nwpu.edu.cn")
        for (origin in listOf("https://zizhu.nwpu.edu.cn", direct.substringBefore("/sso"),
            wrapped.substringBefore("/sso"), wrapped.substringBefore("/sso").replace("8900", "443"))) {
            assertTrue(origin, "'$origin'" in guard)
        }
    }

    @Test fun webVpnPreservesEscapedPathAndQueryAndSpaFragment() {
        val direct = "https://ecampus.nwpu.edu.cn/main.html?menu=%2Ftest#/ServiceCenter"
        val wrapped = "https://https-ecampus-nwpu-edu-cn-443.webvpn.nwpu.edu.cn/main.html?menu=%2Ftest#/ServiceCenter"
        assertEquals(wrapped, NwpuWebVpnRouter.toWebVpn(direct))
        assertEquals(wrapped, NwpuWebVpnRouter.toWebVpn(wrapped))
        assertEquals(direct, NwpuWebVpnRouter.toDirect(wrapped))
        assertEquals("ecampus.nwpu.edu.cn", NwpuWebVpnRouter.host(wrapped))
    }

    @Test fun unrecognizedOrMalformedGatewayTargetsFailClosed() {
        listOf(
            "https://https-example-test-443.webvpn.nwpu.edu.cn/",
            "https://https-ic-nwpu-edu-cn-8443.webvpn.nwpu.edu.cn/",
            "https://https-ic-nwpu-edu-cn-x-443.webvpn.nwpu.edu.cn/",
            "https://https-ic-nwpu-edu-cn-443.webvpn.nwpu.edu.cn.example.test/",
            "https://attacker@ic.nwpu.edu.cn/",
            "https://ic.nwpu.edu.cn:8443/",
            "https://ic.nwpu.edu.cn\u002E/",
            "http://ic.nwpu.edu.cn/",
            "//ic.nwpu.edu.cn/",
        ).forEach { url ->
            assertNull(url, NwpuWebVpnRouter.toWebVpn(url))
            assertFalse(url, NwpuAuthPolicy.isOfficialPage(url))
        }
        assertTrue(NwpuAuthPolicy.isOfficialPage("https://dept.nwpu.edu.cn/"))
        assertNull(NwpuWebVpnRouter.toWebVpn("https://dept.nwpu.edu.cn/"))
    }

    @Test fun wrappedLoginIsRecognizedWithoutEnablingNativeCredentialInjection() {
        val vpnLogin = requireNotNull(NwpuWebVpnRouter.toWebVpn("https://uis.nwpu.edu.cn/cas/login"))
        assertTrue(NwpuAuthPolicy.isSchoolVerificationPage(vpnLogin))
        assertFalse(NwpuAuthPolicy.isCasPasswordPage(vpnLogin))
        assertFalse(NwpuAuthPolicy.isCasPasswordPage("https://uis.nwpu.edu.cn/cas/%6Cogin"))
        assertFalse(NwpuAuthPolicy.isCasPasswordPage("https://uis.nwpu.edu.cn:/cas/login"))
        assertTrue(NwpuAuthPolicy.isSchoolVerificationPage("https://webvpn.nwpu.edu.cn/"))
        assertTrue(NwpuAuthPolicy.isSchoolVerificationPage("https://authcenter.nwpu.edu.cn/login"))
    }

    @Test fun routePreferencesAreScopedToOriginAndNetwork() {
        val library = "https://ic.nwpu.edu.cn/"
        val bus = "https://hq-bus.nwpu.edu.cn/bs"
        val wifi = CampusNetworkEnvironment(1L, wifi = true, validated = true)
        val memory = CampusRouteMemory()
        memory.update(wifi)
        memory.prefer(library, CampusRoute.WebVpn)
        memory.update(wifi.copy())
        assertTrue(NwpuWebVpnRouter.isWrapped(memory.resolve(library)))
        assertEquals(bus, memory.resolve(bus))
        memory.update(wifi.copy(network = 2L))
        assertEquals(library, memory.resolve(library))
        memory.prefer(library, CampusRoute.WebVpn)
        memory.update(wifi.copy(network = 2L, vpn = true))
        assertEquals(library, memory.resolve(library))
    }

    @Test fun networkHintsDistinguishVpnOfflineRateLimitAndMaintenance() {
        val offline = CampusNetworkAdvisor.waiting(CampusNetworkEnvironment(), failed = true)
        val vpn = CampusNetworkAdvisor.waiting(CampusNetworkEnvironment(1L, vpn = true), failed = false)
        assertTrue(offline.contains("暂无可用网络"))
        assertTrue(vpn.contains("绕过"))
        assertTrue(CampusNetworkAdvisor.http(429).contains("频率"))
        assertTrue(CampusNetworkAdvisor.http(503).contains("维护"))
        assertTrue(CampusNetworkAdvisor.http(412).contains("验证"))
    }

    @Test fun streakStopsAtUnknownOrUnverifiedSection() {
        val first = slot("1", "08:00–08:45")
        val second = slot("2", "08:55–09:40")
        val third = slot("3", "10:00–10:45")
        val result = requireNotNull(ClassroomFreeStreak.from(listOf(third, first, second.copy(historical = true)), "1"))
        assertEquals(1, result.sections)
        assertEquals(LocalTime.of(8, 45), result.end)
        assertNull(ClassroomFreeStreak.from(listOf(first.copy(status = ClassroomSlotStatus.UNQUERIED)), "1"))
        assertNull(ClassroomFreeStreak.from(listOf(first), "非法"))
    }

    @Test fun streakCombinesAdjacentPeriodsButStopsAtLunch() {
        val result = requireNotNull(ClassroomFreeStreak.from(listOf(
            slot("3", "10:00–10:45"),
            slot("4", "10:55–11:40"),
            slot("5", "14:00–14:45"),
        ), "3"))
        assertEquals(2, result.sections)
        assertEquals(LocalTime.of(11, 40), result.end)
    }

    @Test fun crossCampusUsesAdjacentClassesAndConservativeLocationRules() {
        val morning = LocalDateTime.of(2026, 11, 20, 8, 0)
        val classes = listOf(CampusClass("教东A-201", 480, 565), CampusClass("诚字楼 302", 720, 810))
        val trip = requireNotNull(CrossCampusBusPlanner.next(morning, classes, CampusType.CHANG_AN))
        assertEquals(BusDirection.CHANGAN_TO_YOUYI, trip.direction)
        assertEquals(morning.toLocalDate().atTime(9, 25), trip.earliest)
        val unknown = classes.first().copy(room = "A-201")
        assertNull(CrossCampusBusPlanner.next(morning, listOf(unknown, classes.last()), CampusType.CHANG_AN))
        assertNull(CrossCampusBusPlanner.campus("友谊校区 / 长安校区 待定"))
        assertEquals(BusDirection.YOUYI_TO_CHANGAN,
            CrossCampusBusPlanner.next(morning.minusMinutes(1), classes, CampusType.YOU_YI)?.direction)
        assertEquals(trip, CrossCampusBusPlanner.next(morning.minusMinutes(1), classes, CampusType.CHANG_AN))
    }

    @Test fun cacheOnlyChangesAfterConfirmedResultAndAcceptsConfirmedEmpty() {
        val cached = CampusSnapshot(42L, listOf("上次班次"))
        assertSame(cached, retainCampusSnapshot(cached, Result.failure(IllegalStateException()), 43))
        assertEquals(CampusSnapshot(44L, emptyList<String>()), retainCampusSnapshot(cached, Result.success(emptyList()), 44))
    }

    @Test fun presetUsesOnlyValidTimesAndRejectsUnavailableDuration() {
        val choices = IcSpaceJson.TimeChoices(emptyList(), emptyList(), null,
            mapOf(480 to (510..540 step 15), 555 to (570..615 step 15)))
        assertEquals("08:00" to "09:00", BookingPreset(8L, 60).applyTo(choices))
        assertNull(BookingPreset(8L, 121).applyTo(choices))
        assertNull(BookingPreset(0L, 60).applyTo(choices))
    }

    @Test fun offlineCodesRoundTripAndIntersectActualTime() {
        val monday = LocalDate.of(2026, 11, 16)
        val own = LocalFreeTimeCodec.week(monday, "同学甲", listOf(LocalBusyTime(0, 481, 531)))
        val peer = LocalFreeTimeCodec.week(monday, "同学乙", listOf(LocalBusyTime(6, 1430, 1440)))
        val token = LocalFreeTimeCodec.encode(own)
        assertEquals(own, LocalFreeTimeCodec.decode(token))
        assertEquals(peer, LocalFreeTimeCodec.decode(LocalFreeTimeCodec.encode(peer)))
        assertFalse(LocalFreeTimeCodec.isFree(listOf(own, peer), 0, 480, 481))
        assertTrue(LocalFreeTimeCodec.isFree(listOf(own, peer), 0, 535, 560))
        assertFalse(LocalFreeTimeCodec.isFree(listOf(own, peer), 6, 1430, 1440))
        assertFalse(LocalFreeTimeCodec.isFree(listOf(own, peer.copy(monday = monday.plusWeeks(1))), 0, 535, 560))
        assertNull(LocalFreeTimeCodec.decode(token.dropLast(6)))
        assertNull(LocalFreeTimeCodec.decode(token.replace("NPUFREE1", "NPUFREE2")))
        assertNull(LocalFreeTimeCodec.decode(token + "/"))
        assertNull(LocalFreeTimeCodec.decode("a".repeat(461)))
    }

    @Test fun pickupWidgetPrefersAnActionableCodeAndMasksTheTrackingNumber() {
        val readyWithoutCode = parcel(1, null, status = ParcelStatuses.IN_STATION)
        val picked = parcel(2, "PICKED", status = ParcelStatuses.PICKED)
        val ready = parcel(3, "A-1", status = ParcelStatuses.IN_STATION)
        val summary = pickupWidgetSummary(listOf(readyWithoutCode, picked, ready))
        assertEquals(2, summary.count)
        assertEquals(3L, summary.id)
        assertEquals("A-1", summary.code)
        assertEquals("尾号 1234", summary.detail)
        assertEquals(0, pickupWidgetSummary(listOf(picked, ready.copy(isArchived = true))).count)
    }

    @Test fun scheduleWidgetHandlesStartAndEndBoundary() {
        val now = LocalDateTime.of(2026, 11, 20, 8, 0).atZone(ZoneId.of("Asia/Shanghai"))
        val course = Course(semesterId = 1, name = "课程", weekday = 5, startSection = 1, endSection = 1)
        val occurrence = WidgetCourseOccurrence(course, now.toLocalDate(), 12, 5, 1, 1, "教室",
            "08:00", "08:45", now, now.plusMinutes(45))
        val snapshot = WidgetScheduleSnapshot(Semester(1, "秋季学期", now.toInstant().toEpochMilli()), now,
            1f, 12, listOf(occurrence), occurrence)
        assertEquals("下一节课", courseWidgetStatus(snapshot.copy(now = now.minusMinutes(1))))
        assertEquals("课程进行中", courseWidgetStatus(snapshot))
        assertEquals("今日课程已结束", courseWidgetStatus(snapshot.copy(now = now.plusMinutes(45))))
        assertEquals("今日没有课程", courseWidgetStatus(snapshot.copy(todayCourses = emptyList())))
    }

    private fun slot(id: String, time: String) = ClassroomSlot(OfficialClassroomUnit(id, id, time), ClassroomSlotStatus.FREE)

    private fun parcel(id: Long, code: String?, status: String) = ParcelEntity(
        id = id, trackingNumber = "TEST1234", source = "MANUAL", lastSource = "MANUAL",
        status = status, pickupCode = code, updatedAtMillis = 0,
    )
}
