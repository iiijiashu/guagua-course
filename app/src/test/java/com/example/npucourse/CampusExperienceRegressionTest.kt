package com.example.npucourse

import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelSources
import com.example.npucourse.data.local.entity.ParcelStatuses
import com.example.npucourse.data.preferences.decodeRecentCompanions
import com.example.npucourse.data.preferences.encodeRecentCompanions
import com.example.npucourse.data.preferences.recentCompanions
import com.example.npucourse.data.repository.OfficialIcSpaceRepository
import com.example.npucourse.data.repository.mergeSyncedParcel
import com.example.npucourse.data.repository.parcelDetails
import com.example.npucourse.domain.campus.IcSpaceJson
import com.example.npucourse.domain.campus.pickupGroups
import com.example.npucourse.ui.screens.campus.IcBookingSession
import com.example.npucourse.ui.screens.campus.sliderHandleOffset
import com.example.npucourse.ui.screens.campus.sliderOffsetAfterDrag
import com.example.npucourse.ui.screens.classroom.ClassroomQueryWork
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class CampusExperienceRegressionTest {
    @Test fun campusLogoutTargetsOnlySchoolOriginsAndUsesCookieNamesWithoutValues() {
        val origins = com.example.npucourse.domain.auth.NwpuWebVpnRouter.logoutOrigins
        assertTrue(origins.all { java.net.URI(it).host.let { host -> host == "nwpu.edu.cn" || host.endsWith(".nwpu.edu.cn") } })
        for (origin in listOf("https://zizhu.nwpu.edu.cn:8900", "https://nwpu.edu.cn", "https://webvpn.nwpu.edu.cn",
            "https://yktpay.nwpu.edu.cn", "https://https-zizhu-nwpu-edu-cn-8900.webvpn.nwpu.edu.cn")) {
            assertTrue(origin, origin in origins)
        }
        val mail = "https://mail.nwpu.edu.cn"
        val pool = com.example.npucourse.data.auth.NwpuWebViewPool
        assertTrue(pool.schoolCookiePaths(mail).containsAll(listOf("/", "/cmcuapi", "/cmcuapi/")))
        assertEquals(pool.schoolCookiePaths(mail), pool.schoolCookiePaths(requireNotNull(com.example.npucourse.domain.auth.NwpuWebVpnRouter.toWebVpn(mail))))
        assertEquals(setOf("SESSION", "__Host-id", "x"), com.example.npucourse.data.auth.NwpuWebViewPool.schoolCookieNames(
            "SESSION=fixture==; __Host-id=test; invalid key=value; x=; SESSION=duplicate; malformed"))
    }

    @Test fun publicFeedShowsContentWithoutPublishingAccountActions() {
        val payload = org.json.JSONObject("""{"title":"公开列表","items":[{"title":"招领","clickIndex":2}],"actions":[{"label":"发布","clickIndex":1}]}""")
        val extractor = com.example.npucourse.data.repository.CampusSubSystemExtractor
        val public = extractor.parseFeed(payload)
        assertEquals("招领", public.items.single().title)
        assertEquals(-1, public.items.single().clickIndex)
        assertFalse(public.isAuthenticated)
        assertTrue(public.actions.isEmpty())
        val own = extractor.parseFeed(payload.put("authenticated", true))
        assertTrue(own.isAuthenticated)
        assertEquals("发布", own.actions.single().label)
    }

    @Test
    fun `classroom filter change preempts the old query and rejects its cleanup state`() = runBlocking {
        val work = ClassroomQueryWork()
        val started = CompletableDeferred<Unit>()
        val oldCanPublish = CompletableDeferred<Boolean>()
        val old = work.supersede()
        work.start(this) {
            try {
                started.complete(Unit)
                awaitCancellation()
            } finally {
                oldCanPublish.complete(work.isCurrent(old))
            }
        }
        withTimeout(1_000) { started.await() }
        val next = work.supersede()
        val newCanPublish = CompletableDeferred<Boolean>()
        work.start(this) { newCanPublish.complete(work.isCurrent(next)) }
        assertFalse(withTimeout(1_000) { oldCanPublish.await() })
        assertTrue(withTimeout(1_000) { newCanPublish.await() })
    }

    @Test
    fun `recent companions are bounded and updated by student or library account`() {
        val history = (1L..10L).map { IcSpaceJson.MemberIdentity(it, "202600$it", "同学 $it") }
        val changed = IcSpaceJson.MemberIdentity(4, "20260044", "更新姓名")
        val updated = recentCompanions(history, changed)
        assertEquals(8, updated.size)
        assertEquals(changed, updated.first())
        assertEquals(1, updated.count { it.accNo == 4L })
        assertEquals(updated, decodeRecentCompanions(encodeRecentCompanions(updated)))
        assertTrue(decodeRecentCompanions("invalid").isEmpty())
    }

    @Test
    fun `slider handle and puzzle use the same travel at both ends and midpoint`() {
        for (travel in listOf(100f, 213f, 380f)) {
            assertEquals(0, sliderHandleOffset(0f, travel))
            assertEquals(travel.toInt(), sliderHandleOffset(263f, travel))
            assertEquals(131.5f, sliderOffsetAfterDrag(0f, travel / 2, travel), 0.001f)
            assertEquals(263f, sliderOffsetAfterDrag(0f, travel * 2, travel), 0f)
            assertEquals(0f, sliderOffsetAfterDrag(20f, -travel, travel), 0f)
        }
    }

    @Test
    fun `official alternate login and HTTP challenge make school verification actionable`() {
        val session = IcBookingSession(OfficialIcSpaceRepository())
        val officialLogin = "https://authcenter.nwpu.edu.cn/login"
        session.pageStarted(officialLogin)
        session.pageFinished(officialLogin)
        assertFalse(session.pageLoading)
        assertTrue(session.needsLogin)
        assertFalse(session.usesNativeLogin)
        assertTrue(session.verificationVisible)
        session.pageStarted(OfficialIcSpaceRepository.ENTRY_URL)
        session.challengeRequired(OfficialIcSpaceRepository.ENTRY_URL)
        assertTrue(session.verificationVisible)
        assertFalse(session.pageReady)
        session.pageFinished(OfficialIcSpaceRepository.ENTRY_URL)
        assertTrue(session.pageReady)
        assertFalse(session.verificationVisible)
    }

    @Test
    fun `seat and room reservations use official kind fields and retain unknown results`() {
        val rows = IcSpaceJson.parseReservations("""
            {"code":0,"data":[
              {"sysKind":1,"resvId":1},
              {"sysKind":32,"resvId":2},
              {"resvDevInfoList":[{"sysKind":8}],"resvId":3},
              {"resvId":4}
            ]}
        """.trimIndent())
        assertEquals(listOf(IcSpaceJson.ReservationKind.Room, IcSpaceJson.ReservationKind.Seat,
            IcSpaceJson.ReservationKind.Seat, IcSpaceJson.ReservationKind.Unknown), rows.map { it.kind })
    }

    @Test
    fun `station groups and flattened results both sort numeric pickup codes`() {
        val parcels = listOf(parcel(1, "A", "2-10"), parcel(2, "B", "1-20"), parcel(3, "A", "2-2"))
        assertEquals(listOf(3L, 1L), pickupGroups(parcels, true, "A").getValue("A").map { it.id })
        assertEquals(listOf(2L, 3L, 1L), pickupGroups(parcels, false, null).getValue(null).map { it.id })
    }

    @Test
    fun `parcel details and restored pickup survive a stale upstream sync`() {
        val details = parcelDetails("  蓝色封面  ", "2 - 8", "  站点 A  ")
        assertEquals("蓝色封面", details.remark)
        assertEquals("2-8", details.code)
        val local = parcel(1, details.station, details.code).copy(
            lastSource = ParcelSources.MANUAL, latestRemark = details.remark, pickupObservedAtMillis = 500
        )
        val stale = parcel(0, "旧站点", "2-9").copy(
            status = ParcelStatuses.PICKED, pickedAtMillis = 400, latestRemark = "已签收"
        )
        val restored = mergeSyncedParcel(local, stale)
        assertEquals(ParcelStatuses.IN_STATION, restored.status)
        assertEquals(0L, restored.pickedAtMillis)
        assertEquals(details.remark, restored.latestRemark)
        assertEquals(details.station, restored.stationName)
        assertEquals(details.code, restored.pickupCode)
        assertEquals(ParcelStatuses.PICKED, mergeSyncedParcel(local, stale.copy(pickedAtMillis = 600)).status)
    }

    @Test
    fun `a signed-for upstream sync confirms pickup even without gotDate`() {
        // Upstream returned SIGN but no gotDate: toEntity maps it to PICKED with
        // pickedAtMillis = 0. The local row already observed a pickup, so the merge
        // must still confirm PICKED instead of stranding the parcel at IN_STATION.
        val local = parcel(1, "海天苑", "2-3-008").copy(pickupObservedAtMillis = 500)
        val signedNoDate = parcel(0, "海天苑", "2-3-008").copy(
            status = ParcelStatuses.PICKED, pickedAtMillis = 0
        )
        val merged = mergeSyncedParcel(local, signedNoDate)
        assertEquals(ParcelStatuses.PICKED, merged.status)
    }

    @Test
    fun `a signed-for sync without gotDate keeps the known local pickup time`() {
        // Local already holds a real pickup timestamp; an upstream SIGN with no gotDate
        // (pickedAtMillis = 0) must confirm PICKED but NOT erase that timestamp.
        val local = parcel(1, "海天苑", "2-3-008").copy(
            status = ParcelStatuses.PICKED, pickedAtMillis = 900, pickupObservedAtMillis = 500
        )
        val signedNoDate = parcel(0, "海天苑", "2-3-008").copy(
            status = ParcelStatuses.PICKED, pickedAtMillis = 0
        )
        val merged = mergeSyncedParcel(local, signedNoDate)
        assertEquals(ParcelStatuses.PICKED, merged.status)
        assertEquals(900L, merged.pickedAtMillis)
        assertEquals(500L, merged.pickupObservedAtMillis)
    }

    @Test
    fun `a manual pickup is never overwritten by a cainiao sync`() {
        // Locally hand-marked PICKED stays PICKED regardless of the incoming status.
        val local = parcel(1, "海天苑", "2-3-008").copy(
            lastSource = ParcelSources.MANUAL, status = ParcelStatuses.PICKED, pickupObservedAtMillis = 500
        )
        val upstreamInStation = parcel(0, "旧站点", "2-9").copy(status = ParcelStatuses.IN_STATION)
        assertEquals(ParcelStatuses.PICKED, mergeSyncedParcel(local, upstreamInStation).status)
    }

    private fun parcel(id: Long, station: String?, code: String?) = ParcelEntity(
        id = id, trackingNumber = null, source = ParcelSources.CAINIAO, lastSource = ParcelSources.CAINIAO,
        status = ParcelStatuses.IN_STATION, pickupCode = code, stationName = station, updatedAtMillis = 0,
    )
}
