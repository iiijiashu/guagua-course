package com.example.npucourse.data.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.example.npucourse.domain.campus.IcSpaceJson
import com.example.npucourse.domain.campuslife.CardTransaction
import com.example.npucourse.domain.campuslife.ECardAccount
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Serializable
internal data class CampusSnapshot<T>(val updatedAt: Long, val data: T) {
    val label: String get() = "上次更新 ${UPDATE_TIME.format(Instant.ofEpochMilli(updatedAt))}"
}

private val UPDATE_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))

/** Only successful reads replace the last display snapshot. Business operations require live models. */
internal fun <T> retainCampusSnapshot(previous: CampusSnapshot<T>?, result: Result<T>, now: Long): CampusSnapshot<T>? =
    result.fold(onSuccess = { CampusSnapshot(now, it) }, onFailure = { previous })

@Serializable
internal data class CardDisplay(
    val balance: String,
    val monthBalance: String,
    val charges: List<CardLine>,
    val credits: List<CardLine>,
) {
    fun asReadOnlyAccount() = ECardAccount(balance, "", monthBalance,
        charges.map(CardLine::display), credits.map(CardLine::display), "")
}

@Serializable
internal data class CardLine(val time: String, val amount: String, val type: String) {
    fun display() = CardTransaction(time, amount, "", type)
}

@Serializable
internal data class CampusListDisplay(val directory: List<String>, val rows: List<String>)

@Serializable
internal data class BookingDisplay(val room: String, val begin: Long, val end: Long, val pending: Boolean)

@Serializable
internal data class PendingSeatReceipt(
    val devId: Long,
    val roomName: String,
    val date: String,
    val begin: String,
    val end: String,
    val accNo: Long,
)

@Serializable
internal data class PendingRoomReceipt(
    val devId: Long,
    val roomName: String,
    val date: String,
    val begin: String,
    val end: String,
    val theme: String,
    val memberAccounts: Set<Long>,
    val accNo: Long,
)

internal fun IcSpaceJson.Reservation.toBookingDisplay(): BookingDisplay? =
    if (finished || breached || beginTimeMillis <= 0 || endTimeMillis <= beginTimeMillis) null
    else BookingDisplay(roomName.take(100), beginTimeMillis, endTimeMillis, upcoming)

internal class CampusDisplayStore internal constructor(private val preferences: SharedPreferences) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE))

    inline fun <reified T> read(key: String): CampusSnapshot<T>? =
        readValue(key)?.takeIf { it.length <= 80_000 }?.let {
            runCatching { Json.decodeFromString<CampusSnapshot<T>>(it) }.getOrNull()
        }

    inline fun <reified T> save(key: String, data: T): CampusSnapshot<T> {
        val snapshot = requireNotNull(retainCampusSnapshot(null, Result.success(data), System.currentTimeMillis()))
        writeValue(key, Json.encodeToString(snapshot))
        return snapshot
    }

    fun saveCard(account: ECardAccount): CampusSnapshot<CardDisplay>? {
        val balance = account.balance.takeIf(AMOUNT::matches) ?: return null
        fun rows(lines: List<CardTransaction>, type: String) = lines.take(20).mapNotNull {
            if (!AMOUNT.matches(it.amount) || !TIME.matches(it.time)) null else CardLine(it.time, it.amount, type)
        }
        return save(CARD, CardDisplay(balance, account.monthBalance.takeIf(AMOUNT::matches).orEmpty(),
            rows(account.lastExpenditure, "消费"), rows(account.lastIncome, "充值"))).also { latestCard.value = it }
    }

    fun rememberBooking(key: String, booking: BookingDisplay) {
        val rows = read<List<BookingDisplay>>(key)?.data.orEmpty()
        save(key, (listOf(booking) + rows.filter { it.end > System.currentTimeMillis() && it != booking }).take(30))
    }

    fun readPendingSeat(accNo: Long): PendingSeatReceipt? =
        readValue(pendingSeatKey(accNo))?.let { raw ->
            runCatching { Json.decodeFromString<PendingSeatReceipt>(raw) }.getOrNull()
        }

    fun savePendingSeat(receipt: PendingSeatReceipt) {
        check(preferences.edit().putString(pendingSeatKey(receipt.accNo), Json.encodeToString(receipt)).commit()) { "座位预约待核对记录保存失败" }
    }

    fun clearPendingSeat(accNo: Long) {
        preferences.edit { remove(pendingSeatKey(accNo)) }
    }

    private fun pendingSeatKey(accNo: Long) = "seat-pending-$accNo"

    fun readPendingRoom(accNo: Long): PendingRoomReceipt? =
        readValue(pendingRoomKey(accNo))?.let { raw ->
            runCatching { Json.decodeFromString<PendingRoomReceipt>(raw) }.getOrElse {
                runCatching {
                    val legacy = Json.decodeFromString<CampusSnapshot<PendingSeatReceipt>>(raw).data
                    PendingRoomReceipt(
                        devId = legacy.devId,
                        roomName = legacy.roomName,
                        date = legacy.date,
                        begin = legacy.begin,
                        end = legacy.end,
                        theme = "",
                        memberAccounts = emptySet(),
                        accNo = legacy.accNo,
                    )
                }.getOrNull()
            }
        }

    fun activeIcAccount(): Long? =
        readValue(ACTIVE_IC_ACCOUNT)?.toLongOrNull()?.takeIf { it > 0L }

    fun setActiveIcAccount(accNo: Long) {
        if (accNo <= 0L) return
        if (readValue(ACTIVE_IC_ACCOUNT) != accNo.toString()) {
            writeValue(ACTIVE_IC_ACCOUNT, accNo.toString())
            latestBookingUpdates.update { it + 1 }
        }
    }

    fun readAccountBookings(prefix: String, accNo: Long): CampusSnapshot<List<BookingDisplay>>? =
        read("$prefix-acct-$accNo")

    fun saveAccountBookings(prefix: String, accNo: Long, rows: List<BookingDisplay>): CampusSnapshot<List<BookingDisplay>> =
        save("$prefix-acct-$accNo", rows).also { latestBookingUpdates.update { v -> v + 1 } }

    fun rememberAccountBooking(prefix: String, accNo: Long, booking: BookingDisplay) {
        if (accNo <= 0L) return
        val rows = readAccountBookings(prefix, accNo)?.data.orEmpty()
        saveAccountBookings(
            prefix,
            accNo,
            (listOf(booking) + rows.filter { it.end > System.currentTimeMillis() && it != booking }).take(30),
        )
    }

    fun savePendingRoom(receipt: PendingRoomReceipt) {
        check(preferences.edit().putString(pendingRoomKey(receipt.accNo), Json.encodeToString(receipt)).commit()) { "研修间预约待核对记录保存失败" }
    }

    /** Reserve the per-account slot durably before dispatch. Cancellation and lost replies keep it. */
    suspend fun <T> submitBooking(kind: String, owner: Long, expected: IcSpaceJson.RoomBookingReceipt, submit: suspend () -> T): T {
        require(owner > 0 && owner in expected.memberAccounts && kind in setOf(ROOM, SEAT))
        val key = if (kind == ROOM) pendingRoomKey(owner) else pendingSeatKey(owner)
        synchronized(preferences) {
            check(readValue(key) == null) { "存在待核对的预约，请刷新我的预约" }
            if (kind == ROOM) {
                savePendingRoom(PendingRoomReceipt(expected.roomId, expected.roomName, expected.date.toString(),
                    expected.begin, expected.end, expected.theme, expected.memberAccounts, owner))
            } else {
                savePendingSeat(PendingSeatReceipt(expected.roomId, expected.roomName, expected.date.toString(),
                    expected.begin, expected.end, owner))
            }
        }
        val reply = try {
            submit()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (unknown: IcSpaceJson.BookingUnconfirmedException) {
            throw unknown
        } catch (rejected: Exception) {
            if (rejected !is IcSpaceJson.IcSpaceException &&
                rejected !is com.example.npucourse.data.repository.OfficialIcSpaceRepository.VerificationRequired) {
                throw IcSpaceJson.BookingUnconfirmedException()
            }
            check(preferences.edit().remove(key).commit()) { "待核对记录清理失败" }
            throw rejected
        }
        check(preferences.edit().remove(key).commit()) { "待核对记录清理失败" }
        return reply
    }

    fun clearPendingRoom(accNo: Long) {
        preferences.edit { remove(pendingRoomKey(accNo)) }
    }

    private fun pendingRoomKey(accNo: Long) = "room-pending-$accNo"

    /** Clear volatile snapshots on interactive re-login while keeping account-scoped pending receipts. */
    fun clearDisplaySnapshots() {
        preferences.edit {
            preferences.all.keys
                .filter { !it.startsWith("room-pending-") && !it.startsWith("seat-pending-") }
                .forEach { remove(it) }
        }
        latestCard.value = null
        latestBookingUpdates.update { it + 1 }
    }

    fun clear() {
        preferences.edit { clear() }
        latestCard.value = null
        latestBookingUpdates.update { it + 1 }
    }
    fun readValue(key: String): String? = preferences.getString(key, null)
    fun writeValue(key: String, value: String) = preferences.edit { putString(key, value) }

    companion object {
        private const val NAME = "campus_display_snapshots"
        private const val ACTIVE_IC_ACCOUNT = "ic-active-acc"
        const val CARD = "card"
        private val latestCard = MutableStateFlow<CampusSnapshot<CardDisplay>?>(null)
        val cardUpdates = latestCard.asStateFlow()
        private val latestBookingUpdates = MutableStateFlow(0L)
        val bookingUpdates = latestBookingUpdates.asStateFlow()
        const val BUS = "bus"
        const val ROOM = "room"
        const val SEAT = "seat"
        private val AMOUNT = Regex("[+-]?\\d{1,8}(?:\\.\\d{1,2})?(?: ?元)?")
        private val TIME = Regex("(?:\\d{4}[-/]\\d{1,2}[-/]\\d{1,2} )?\\d{1,2}:\\d{2}(?::\\d{2})?")
    }
}
