package com.example.npucourse

import android.content.SharedPreferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import com.example.npucourse.data.preferences.*
import com.example.npucourse.domain.academic.AcademicGradesSnapshot
import com.example.npucourse.domain.campus.PortalAnnouncement
import com.example.npucourse.domain.campus.PortalHubSnapshot
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class CampusAccountCacheTest {
    // Implement the SharedPreferences string contract in memory; fresh stores see persisted bytes.
    private class Preferences {
        val values = mutableMapOf<String, String>()
        val shared: SharedPreferences = proxy(SharedPreferences::class.java) { _, method, args ->
            when (method) {
                "edit" -> editor()
                "getString" -> values[args!![0]] ?: args[1]
                "getAll" -> HashMap(values)
                else -> error("Unexpected preferences method $method")
            }
        }

        private fun editor(): SharedPreferences.Editor {
            val changed = mutableMapOf<String, String>()
            val removed = mutableSetOf<String>()
            var clear = false
            return proxy(SharedPreferences.Editor::class.java) { self, method, args ->
                when (method) {
                    "clear" -> { clear = true; self }
                    "remove" -> { removed += args!![0] as String; self }
                    "putString" -> {
                        val key = args!![0] as String
                        val value = args[1] as String?
                        if (value == null) removed += key else changed[key] = value
                        self
                    }
                    "commit" -> {
                        if (clear) values.clear()
                        removed.forEach { values.remove(it) }
                        values.putAll(changed)
                        true
                    }
                    "apply" -> {
                        if (clear) values.clear()
                        removed.forEach { values.remove(it) }
                        values.putAll(changed)
                        null
                    }
                    else -> error("Unexpected editor method $method")
                }
            }
        }

        private fun <T : Any> proxy(type: Class<T>, handler: (Any, String, Array<out Any?>?) -> Any?): T =
            requireNotNull(type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { obj, method, args ->
                handler(obj, method.name, args)
            }))
    }

    @Test fun interruptedLogoutRestoresOriginsAndRetryFlagWithoutStoringUrls() {
        val prefs = Preferences()
        fun restart() = com.example.npucourse.data.auth.CampusLogoutStore(prefs.shared)
        val dynamic = "https://example-dept.nwpu.edu.cn"
        val store = restart()
        store.recordVisitedUrl("https://teacher.nwpu.edu.cn/home")
        store.recordVisitedUrl("$dynamic/home?session=private")
        store.recordVisitedUrl("https://example.org/parcel")
        assertEquals(listOf(dynamic), prefs.values.values.toList())
        val cleanup = restart()
        val origins = cleanup.begin()
        assertTrue(origins.containsAll(listOf("https://teacher.nwpu.edu.cn", dynamic)))
        assertTrue(restart().pending.value)
        val retry = restart()
        assertEquals(origins, retry.begin())
        retry.complete(origins)
        assertFalse(restart().pending.value)
        assertFalse(dynamic in restart().begin())
    }

    @Test fun pendingReceiptSurvivesCancellationAndUnknownReplyButNotDefinitiveResults() {
        for (kind in listOf(CampusDisplayStore.ROOM, CampusDisplayStore.SEAT)) {
            val shared = Preferences().shared
            fun restart() = CampusDisplayStore(shared)
            val owner = 12L
            val receipt = com.example.npucourse.domain.campus.IcSpaceJson.RoomBookingReceipt(
                1, "A", java.time.LocalDate.of(2027, 1, 1), "09:00", "10:00", "", setOf(owner))
            fun saved() = if (kind == CampusDisplayStore.ROOM) restart().readPendingRoom(owner) != null
                else restart().readPendingSeat(owner) != null
            fun submit(block: () -> Unit) = kotlinx.coroutines.runBlocking {
                restart().submitBooking(kind, owner, receipt) { assertTrue(saved()); block() }
            }
            submit {}
            assertFalse(saved())
            assertThrows(com.example.npucourse.domain.campus.IcSpaceJson.IcSpaceException::class.java) {
                submit { throw com.example.npucourse.domain.campus.IcSpaceJson.IcSpaceException("已拒绝") }
            }
            assertFalse(saved())
            for (failure in listOf(kotlinx.coroutines.CancellationException(), com.example.npucourse.domain.campus.IcSpaceJson.BookingUnconfirmedException())) {
                assertThrows(failure.javaClass) { submit { throw failure } }
                assertTrue(saved())
                assertThrows(IllegalStateException::class.java) { submit { fail("重复发送") } }
                if (kind == CampusDisplayStore.ROOM) restart().clearPendingRoom(owner) else restart().clearPendingSeat(owner)
            }
            assertThrows(com.example.npucourse.domain.campus.IcSpaceJson.BookingUnconfirmedException::class.java) {
                submit { throw java.net.SocketTimeoutException() }
            }
            assertTrue(saved())
        }
    }

    @Test fun settingsRoundTripAndUnknownTextureFallback() = kotlinx.coroutines.runBlocking {
        val state = kotlinx.coroutines.flow.MutableStateFlow(androidx.datastore.preferences.core.emptyPreferences())
        val store = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
            override val data = state
            override suspend fun updateData(transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences) =
                transform(state.value).also { state.value = it }
        }
        val repository = SettingsRepository(store)
        repository.setThemeStyle(ThemeStyle.BAMBOO)
        repository.setBackgroundTexture(BackgroundTexture.GRID)
        repository.setCustomAccentColor(0xff123456L)
        repository.setCardCornerRadiusDp(100)
        repository.setClipboardPickupAutoDetect(false)
        val read = SettingsRepository(store).settingsFlow.first()
        assertEquals(ThemeStyle.BAMBOO, read.themeStyle)
        assertEquals(BackgroundTexture.GRID, read.backgroundTexture)
        assertEquals(0xff123456L, read.customAccentColor)
        assertEquals(22, read.cardCornerRadiusDp)
        assertFalse(read.clipboardPickupAutoDetect)
        repository.setCardCornerRadiusDp(-3)
        assertEquals(8, repository.settingsFlow.first().cardCornerRadiusDp)
        store.edit { it[androidx.datastore.preferences.core.stringPreferencesKey("background_texture")] = "FUTURE" }
        assertEquals(BackgroundTexture.SOFT_GLOW, repository.settingsFlow.first().backgroundTexture)
    }

    @Test fun coldStoreReadsLastPortalSnapshotAndLateFetchCannotRestoreClearedAccount() {
        val prefs = Preferences()
        val store = PortalCacheStore(prefs.shared)
        assertNull(store.read())
        val old = store.revision
        val before = PortalCacheStore.updates.value
        val snapshot = PortalHubSnapshot(announcements=listOf(PortalAnnouncement("id","校园通知")), updatedAt=123)
        assertTrue(store.save(snapshot, old))
        assertEquals(snapshot, PortalCacheStore(prefs.shared).read())
        assertEquals(before+1, PortalCacheStore.updates.value)
        store.clear()
        assertFalse(store.save(snapshot, old))
        assertNull(store.read())
        prefs.values["snapshot"] = "corrupted"
        assertNull(store.read())
    }

    @Test fun zongceDraftPersistsExplicitZeroAndClearingInvalidatesLateEdits() {
        val prefs = Preferences()
        val store = ZongceStore(prefs.shared)
        val revision = store.revision
        val draft = com.example.npucourse.domain.academic.ZongceDraft(manualScores=mapOf("德" to 0.0, "劳" to null))
        assertTrue(store.save(draft, revision))
        val reopened = ZongceStore(prefs.shared)
        assertEquals(draft, reopened.read())
        reopened.clear()
        assertFalse(store.save(draft, revision))
        assertTrue(reopened.read().manualScores.isEmpty())
    }

    @Test fun gradesPersistAnExplicitEmptyResultAndClearAcrossStoreInstances() {
        val prefs = Preferences()
        val first = GradeCacheStore(prefs.shared)
        val revision = first.revision
        val snapshot = AcademicGradesSnapshot(updatedAt=15)
        assertTrue(first.save(snapshot, revision))
        val next = GradeCacheStore(prefs.shared)
        assertEquals(snapshot, next.read())
        next.clear()
        assertFalse(first.save(snapshot, revision))
        assertNull(first.read())
    }

    @Test fun clipboardUsesOnlyNormalizedDigestsAndKeepsFiftyMostRecentDismissals() {
        val prefs = Preferences()
        val store = PickupClipboardStore(prefs.shared)
        store.dismiss(" 取件码：ａｂ７ ")
        assertTrue(store.isDismissed("取件码:Ab7"))
        assertFalse(store.isDismissed("取件码:AB8"))
        assertFalse(prefs.values.values.any { it.contains("取件码") })
        repeat(50) { store.dismiss("取件码:K$it") }
        assertFalse(store.isDismissed("取件码:AB7"))
        store.dismiss("取件码:K0")
        store.dismiss("取件码:K50")
        assertTrue(store.isDismissed("取件码:K0"))
        assertFalse(store.isDismissed("取件码:K1"))
        assertEquals(50, prefs.values.getValue("history").lines().distinct().size)
        store.clear()
        assertFalse(store.isDismissed("取件码:K50"))
    }

    @Test fun zongceReauthPreservesSameAccountDraftIsolatesAccountsAndRejectsNonFiniteSave() {
        val prefs = Preferences()
        val store = ZongceStore(prefs.shared)
        val draftA = com.example.npucourse.domain.academic.ZongceDraft(
            manualScores = mapOf("德" to 92.0, "体" to 85.0),
            bonusItems = listOf(com.example.npucourse.domain.academic.ZongceBonusItem("国赛", "竞赛", "", 3.0)),
        )
        store.confirmAccount("acct_a")
        val revA = store.revision
        assertTrue(store.saveForAccount("acct_a", draftA, revA))

        store.markReauthPending()
        assertTrue(store.isReauthPending())
        assertTrue(store.readForAccount("").manualScores.isEmpty())
        assertFalse(store.saveForAccount("", draftA, store.revision))

        store.confirmAccount("acct_a")
        assertFalse(store.isReauthPending())
        assertEquals(draftA, store.readForAccount("acct_a"))
        assertTrue(store.readForAccount("acct_b").manualScores.isEmpty())

        val draftB = com.example.npucourse.domain.academic.ZongceDraft(manualScores = mapOf("德" to 70.0))
        assertTrue(store.saveForAccount("acct_b", draftB, store.revision))
        assertEquals(draftA, store.readForAccount("acct_a"))
        assertEquals(draftB, store.readForAccount("acct_b"))

        assertFalse(
            store.saveForAccount(
                "acct_b",
                draftB.copy(categoryCaps = mapOf("竞赛" to Double.POSITIVE_INFINITY)),
                store.revision,
            )
        )
        store.clearAccount("acct_a")
        assertTrue(store.readForAccount("acct_a").manualScores.isEmpty())
        assertEquals(draftB, store.readForAccount("acct_b"))
    }

    @Test fun unownedZongceDraftDoesNotMigrateToNextAccount() {
        val prefs = Preferences()
        val store = ZongceStore(prefs.shared)
        val unowned = com.example.npucourse.domain.academic.ZongceDraft(manualScores = mapOf("德" to 92.0))
        assertTrue(store.save(unowned, store.revision))

        store.markReauthPending()
        assertTrue(store.readForAccount("").manualScores.isEmpty())

        store.confirmAccount("acct_b")
        assertTrue(store.readForAccount("acct_b").manualScores.isEmpty())
        assertEquals(unowned, store.read())

        // Even if a subsequent grade refresh yields no accountKey, unowned legacy drafts must stay hidden once bound.
        assertTrue(store.isIdentityRequired())
        assertTrue(store.readForAccount("").manualScores.isEmpty())
        assertFalse(store.saveForAccount("", unowned, store.revision))
    }

    @Test fun upgradingFromLegacyBoundDraftStateWithoutAccountBoundFlagStillHidesUnownedDraft() {
        val prefs = Preferences()
        val legacyWriter = ZongceStore(prefs.shared)
        assertTrue(
            legacyWriter.save(
                com.example.npucourse.domain.academic.ZongceDraft(manualScores = mapOf("德育" to 92.0)),
                legacyWriter.revision,
            ),
        )
        assertTrue(
            legacyWriter.saveForAccount(
                "acct_b",
                com.example.npucourse.domain.academic.ZongceDraft(manualScores = mapOf("德育" to 88.0)),
                legacyWriter.revision,
            ),
        )
        // Simulate Round-3 state where confirmAccount(B) left reauth_pending="" without account_bound.
        prefs.shared.edit().remove("account_bound").putString("reauth_pending", "").apply()

        val upgraded = ZongceStore(prefs.shared)
        assertTrue(upgraded.isIdentityRequired())
        assertEquals("1", prefs.shared.getString("account_bound", null))
        assertTrue(upgraded.readForAccount("").manualScores.isEmpty())
        assertFalse(
            upgraded.saveForAccount(
                "",
                com.example.npucourse.domain.academic.ZongceDraft(manualScores = mapOf("德育" to 77.0)),
                upgraded.revision,
            ),
        )
        assertEquals(88.0, upgraded.readForAccount("acct_b").manualScores["德育"])

        // Also cover pre-flag bound stores that only have draft_<acct> and no reauth_pending key at all.
        prefs.shared.edit().remove("account_bound").remove("reauth_pending").apply()
        assertTrue(upgraded.isIdentityRequired())
        assertEquals("1", prefs.shared.getString("account_bound", null))
        assertTrue(upgraded.readForAccount("").manualScores.isEmpty())
    }

    @Test fun displayStoreSeparatesPendingReceiptsFromClearedSnapshotsAndReadsLegacyRoomWrapper() {
        val prefs = Preferences()
        val store = CampusDisplayStore(prefs.shared)
        val rowsA = listOf(BookingDisplay("205研修间", 1_000L, 2_000L, true))
        val seatA = BookingDisplay("502-01", 3_000L, 4_000L, true)
        store.setActiveIcAccount(1001L)
        store.saveAccountBookings(CampusDisplayStore.ROOM, 1001L, rowsA)
        store.rememberAccountBooking(CampusDisplayStore.SEAT, 1001L, seatA)
        assertEquals(1001L, store.activeIcAccount())
        assertEquals(listOf(seatA), store.readAccountBookings(CampusDisplayStore.SEAT, 1001L)?.data)

        // Switching active IC account on RoomScreen must not leak account A's seat into Today's active account read.
        store.setActiveIcAccount(2002L)
        assertEquals(2002L, store.activeIcAccount())
        assertNull(store.readAccountBookings(CampusDisplayStore.SEAT, store.activeIcAccount()!!))
        assertNull(store.readAccountBookings(CampusDisplayStore.ROOM, store.activeIcAccount()!!))

        // A delayed booking write-back for initiator A must not hijack activeIcAccount back to 1001L.
        val futureEnd = System.currentTimeMillis() + 3_600_000L
        val delayedSeatA = BookingDisplay("502-02", futureEnd - 1_800_000L, futureEnd, true)
        store.rememberAccountBooking(CampusDisplayStore.SEAT, 1001L, delayedSeatA)
        assertEquals(2002L, store.activeIcAccount())
        assertNull(store.readAccountBookings(CampusDisplayStore.SEAT, store.activeIcAccount()!!))
        assertEquals(listOf(delayedSeatA), store.readAccountBookings(CampusDisplayStore.SEAT, 1001L)?.data)

        val roomReceipt = PendingRoomReceipt(10L, "205", "2027-01-10", "09:00", "10:00", "研讨", setOf(1001L, 1002L), 1001L)
        val seatReceipt = PendingSeatReceipt(20L, "502-01", "2027-01-10", "09:00", "10:00", 1002L)
        store.savePendingRoom(roomReceipt)
        store.savePendingSeat(seatReceipt)

        store.clearDisplaySnapshots()
        assertNull(store.activeIcAccount())
        assertNull(store.readAccountBookings(CampusDisplayStore.ROOM, 1001L))
        assertNull(store.readAccountBookings(CampusDisplayStore.SEAT, 1001L))
        assertEquals(roomReceipt, store.readPendingRoom(1001L))
        assertEquals(seatReceipt, store.readPendingSeat(1002L))

        // Legacy wrapper format stored by earlier build: CampusSnapshot<PendingSeatReceipt> under room-pending-<accNo>
        store.save("room-pending-2001", PendingSeatReceipt(30L, "301", "2027-01-11", "14:00", "16:00", 2001L))
        val legacy = requireNotNull(store.readPendingRoom(2001L))
        assertEquals("301", legacy.roomName)
        assertTrue(legacy.memberAccounts.isEmpty())

        store.clear()
        assertNull(store.readPendingRoom(1001L))
        assertNull(store.readPendingSeat(1002L))
    }
}
