package com.example.npucourse.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.example.npucourse.data.local.AppDatabase
import com.example.npucourse.data.cainiao.CainiaoParcel
import com.example.npucourse.data.cainiao.CainiaoParcelParser
import com.example.npucourse.data.cainiao.CainiaoRepository
import com.example.npucourse.data.local.dao.ParcelDao
import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelEventEntity
import com.example.npucourse.data.local.entity.ParcelSources
import com.example.npucourse.data.local.entity.ParcelStatuses
import com.example.npucourse.domain.campus.PickupNotice
import com.example.npucourse.domain.campus.PickupNoticeParser
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 多来源包裹聚合：菜鸟查询结果 merge 进统一表（按运单号去重），
 * 手动/扫码录入兜底非菜鸟体系件（丰巢柜、其他平台订单）。
 *
 * 关键语义：菜鸟同步只**新增与更新**，绝不删除本地已有行——
 * 用户扫码录入的柜机件即使不在菜鸟返回里也不会消失。
 */
class ParcelAggregationRepository(
    context: Context,
    private val cainiao: CainiaoRepository = CainiaoRepository(context),
) {
    private val db = AppDatabase.getInstance(context)
    val dao: ParcelDao = db.parcelDao()

    suspend fun knownPickupCodes(): Set<String> = dao.knownPickupCodes().mapNotNullTo(mutableSetOf()) {
        PickupNoticeParser.validCode(it) ?: it.trim().uppercase(Locale.ROOT).ifEmpty { null }
    }

    suspend fun recentParcelsForClipboardDedup(now: Long = System.currentTimeMillis()): List<ParcelEntity> =
        dao.activeAndRecentParcels(now - 7 * 86_400_000L)

    data class SyncReport(
        val totalFromSource: Int,
        val merged: Int,
        val added: Int,
        val droppedItems: List<CainiaoParcelParser.ParseReport.DroppedItem>,
    )

    /** 菜鸟 mtop 同步：merge 进统一表，返回同步报告（含解析丢弃诊断）。 */
    suspend fun syncFromCainiao(): SyncReport {
        val report = cainiao.parcelsWithReport()
        var added = 0
        var merged = 0
        val now = System.currentTimeMillis()
        db.withTransaction {
            for (parcel in report.parcels) {
                val incoming = parcel.toEntity(now)
                val existing = matchingParcel(incoming, now)
                if (existing == null) {
                    dao.upsert(incoming)
                    added++
                    continue
                }
                dao.upsert(mergeSyncedParcel(existing, incoming))
                merged++
            }
        }
        return SyncReport(
            totalFromSource = report.totalItems,
            merged = merged,
            added = added,
            droppedItems = report.droppedItems,
        )
    }

    /** 手动/扫码录入：运单号去重后入库，状态置为"未知"等待后续同步。 */
    suspend fun recordManual(
        trackingNumber: String,
        source: String,
        carrierCode: String = "UNKNOWN",
        carrierName: String = "",
        pickupCode: String? = null,
        stationName: String? = null,
    ): ParcelEntity {
        val trimmed = trackingNumber.trim().uppercase(Locale.ROOT)
        require(trimmed.length in 6..30) { "运单号长度应为 6-30 位" }
        require(trimmed.all { it.isLetterOrDigit() }) { "运单号只能包含字母和数字" }
        return db.withTransaction {
            dao.findByTrackingNumber(trimmed)?.let { return@withTransaction it }
            val entity = ParcelEntity(
                trackingNumber = trimmed,
                carrierCode = carrierCode,
                carrierName = carrierName,
                source = source,
                lastSource = source,
                status = ParcelStatuses.UNKNOWN,
                pickupCode = pickupCode,
                stationName = stationName,
                updatedAtMillis = System.currentTimeMillis(),
            )
            entity.copy(id = dao.upsert(entity))
        }
    }

    suspend fun recordPickups(notices: List<PickupNotice>, source: String) {
        val now = System.currentTimeMillis()
        db.withTransaction {
            for (notice in notices) {
                val code = requireNotNull(PickupNoticeParser.validCode(notice.code)) { "请检查取件码" }
                val tracking = notice.tracking.trim().uppercase(Locale.ROOT).ifEmpty { null }
                require(tracking == null || tracking.matches(Regex("[A-Z0-9]{6,30}"))) { "请检查运单号" }
                require(tracking != null || notice.place.isNotBlank()) { "没有运单号时请填写取件地点" }
                val incoming = ParcelEntity(
                    trackingNumber = tracking,
                    stationName = notice.place.trim().take(120).ifEmpty { null },
                    lockerNumber = PickupNoticeParser.lockerNumber(notice.locker).take(24).ifEmpty { null },
                    compartmentNumber = notice.compartment.trim().take(24).ifEmpty { null },
                    pickupCode = code,
                    source = source,
                    lastSource = source,
                    status = ParcelStatuses.IN_STATION,
                    arrivedAtMillis = now,
                    pickupObservedAtMillis = now,
                    updatedAtMillis = now
                )
                val existing = matchingParcel(incoming, now)
                dao.upsert(if (existing == null) incoming else existing.copy(
                    trackingNumber = existing.trackingNumber ?: incoming.trackingNumber,
                    status = if (existing.pickedAtMillis > 0) existing.status else incoming.status,
                    lastSource = if (existing.pickedAtMillis > 0) existing.lastSource else source,
                    stationName = incoming.stationName ?: existing.stationName,
                    lockerNumber = incoming.lockerNumber ?: existing.lockerNumber,
                    compartmentNumber = incoming.compartmentNumber ?: existing.compartmentNumber,
                    pickupCode = incoming.pickupCode,
                    arrivedAtMillis = existing.arrivedAtMillis.takeIf { it > 0 } ?: now,
                    pickupObservedAtMillis = now,
                    updatedAtMillis = now
                ))
            }
        }
    }

    private suspend fun matchingParcel(incoming: ParcelEntity, now: Long): ParcelEntity? {
        incoming.trackingNumber?.let { dao.findByTrackingNumber(it) }?.let { return it }
        val code = incoming.pickupCode ?: return null
        val station = incoming.stationName ?: return null
        return dao.findRecentPickups(code, station, now - 7 * 86_400_000L).singleOrNull {
            (incoming.trackingNumber == null || it.trackingNumber == null) &&
                (incoming.trackingNumber == null || it.status != ParcelStatuses.PICKED) &&
                (incoming.lockerNumber == null || it.lockerNumber == null || it.lockerNumber == incoming.lockerNumber) &&
                (incoming.compartmentNumber == null || it.compartmentNumber == null ||
                    it.compartmentNumber == incoming.compartmentNumber)
        }
    }

    companion object {
        internal fun isDuplicatePickupNotice(
            notice: PickupNotice,
            candidates: List<ParcelEntity>,
            now: Long = System.currentTimeMillis(),
        ): Boolean {
            val tracking = notice.tracking.trim().uppercase(Locale.ROOT).takeIf { it.isNotEmpty() }
            if (tracking != null && candidates.any { it.trackingNumber?.trim()?.uppercase(Locale.ROOT) == tracking }) {
                return true
            }
            val code = (PickupNoticeParser.validCode(notice.code) ?: notice.code.trim().uppercase(Locale.ROOT))
                .takeIf { it.isNotEmpty() } ?: return false
            val noticeStation = notice.place.trim()
            val cutoff = now - 7 * 86_400_000L
            return candidates.any { parcel ->
                if (parcel.isArchived) return@any false
                val parcelTracking = parcel.trackingNumber?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
                if (tracking != null && parcelTracking != null && tracking != parcelTracking) return@any false
                val parcelCode = parcel.pickupCode?.let {
                    PickupNoticeParser.validCode(it) ?: it.trim().uppercase(Locale.ROOT)
                } ?: return@any false
                if (parcelCode != code) return@any false
                val parcelStation = parcel.stationName?.trim().orEmpty()
                val bothStations = noticeStation.isNotEmpty() && parcelStation.isNotEmpty()
                val stationMatch = !bothStations ||
                    noticeStation.equals(parcelStation, ignoreCase = true) ||
                    noticeStation.contains(parcelStation, ignoreCase = true) ||
                    parcelStation.contains(noticeStation, ignoreCase = true)
                if (!stationMatch) return@any false
                when (parcel.status) {
                    ParcelStatuses.IN_STATION -> true
                    ParcelStatuses.PICKED -> bothStations && parcel.arrivedAtMillis >= cutoff
                    else -> false
                }
            }
        }
    }

    suspend fun markPicked(id: Long): Long? {
        val now = System.currentTimeMillis()
        return now.takeIf { dao.markPicked(id, now) == 1 }
    }

    suspend fun restorePickup(id: Long, pickedAt: Long? = null): Boolean =
        dao.restorePickup(id, pickedAt, System.currentTimeMillis()) == 1

    suspend fun updateDetails(id: Long, remark: String, code: String, station: String): Boolean {
        val details = parcelDetails(remark, code, station)
        return dao.updateDetails(id, details.remark, details.code, details.station, System.currentTimeMillis()) == 1
    }

    suspend fun archive(id: Long): Boolean = dao.archiveById(id, System.currentTimeMillis()) == 1

    suspend fun delete(id: Long) {
        db.withTransaction {
            val tracking = dao.findById(id)?.trackingNumber
            dao.deleteById(id)
            if (tracking != null && dao.findByTrackingNumber(tracking) == null) dao.deleteEventsByTracking(tracking)
        }
    }

    /** Refresh one tracking history. Existing observations stay visible if the request fails. */
    suspend fun refreshEvents(trackingNumber: String): List<ParcelEventEntity> {
        val remote = cainiao.logisticsEvents(trackingNumber)
        val zone = ZoneId.of("Asia/Shanghai")
        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        val entities = remote.map { event ->
            val millis = runCatching {
                LocalDateTime.parse(event.timeText, formatter).atZone(zone).toInstant().toEpochMilli()
            }.getOrDefault(0L)
            ParcelEventEntity(
                trackingNumber = trackingNumber,
                happenedAtMillis = millis,
                remark = event.remark,
                source = ParcelSources.CAINIAO,
            )
        }.sortedByDescending { it.happenedAtMillis }
        return db.withTransaction {
            if (dao.findByTrackingNumber(trackingNumber) == null) return@withTransaction emptyList()
            val existing = dao.events(trackingNumber)
            if (entities.isEmpty()) return@withTransaction existing
            val seen = existing.mapTo(mutableSetOf()) { it.happenedAtMillis to it.remark }
            dao.insertEvents(entities.filter { seen.add(it.happenedAtMillis to it.remark) })
            dao.events(trackingNumber)
        }
    }

    private fun CainiaoParcel.mapStatus(): String = when {
        gotDate != null -> ParcelStatuses.PICKED
        Regex("待取件|待领取|已入柜|已到站|已到达?(?:菜鸟)?驿站").containsMatchIn(statusText) -> ParcelStatuses.IN_STATION
        pickedUp -> ParcelStatuses.PICKED
        statusCode == "SIGNED" || statusCode == "SIGN" -> ParcelStatuses.PICKED
        // 已到驿站/柜机且有待取码
        pickupCode != null -> ParcelStatuses.IN_STATION
        statusCode.contains("DELIVER") || statusText.contains("派送") -> ParcelStatuses.DELIVERING
        statusCode.contains("TRANSPORT") || statusText.contains("运输") -> ParcelStatuses.IN_TRANSIT
        else -> ParcelStatuses.UNKNOWN
    }

    private fun CainiaoParcel.toEntity(now: Long): ParcelEntity {
        val zone = ZoneId.of("Asia/Shanghai")
        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        val arrived = runCatching {
            occurTime?.let { LocalDateTime.parse(it, formatter).atZone(zone).toInstant().toEpochMilli() }
        }.getOrNull() ?: 0L
        val picked = runCatching {
            gotDate?.let { LocalDateTime.parse(it, formatter).atZone(zone).toInstant().toEpochMilli() }
        }.getOrNull() ?: 0L
        return ParcelEntity(
            trackingNumber = mailNo.trim().uppercase(Locale.ROOT),
            carrierCode = company ?: "UNKNOWN",
            carrierName = company.orEmpty(),
            source = ParcelSources.CAINIAO,
            lastSource = ParcelSources.CAINIAO,
            status = mapStatus(),
            pickupCode = pickupCode,
            stationName = stationName,
            stationId = stationId,
            arrivedAtMillis = arrived,
            pickedAtMillis = picked,
            updatedAtMillis = now,
            latestRemark = detail,
        )
    }
}


internal data class ParcelDetails(val remark: String?, val code: String?, val station: String?)

internal fun parcelDetails(remark: String, code: String, station: String): ParcelDetails {
    val normalizedCode = if (code.isBlank()) null
        else requireNotNull(PickupNoticeParser.validCode(code)) { "请检查取件码" }
    return ParcelDetails(
        remark.trim().take(300).ifBlank { null },
        normalizedCode,
        station.trim().take(120).ifBlank { null },
    )
}

internal fun mergeSyncedParcel(existing: ParcelEntity, incoming: ParcelEntity): ParcelEntity {
    val locallyPicked = existing.status == ParcelStatuses.PICKED && existing.lastSource == ParcelSources.MANUAL
    val observedAt = existing.pickupObservedAtMillis
    // A signed-for upstream sync confirms pickup even when gotDate is missing or
    // unparseable (pickedAtMillis stays 0): toEntity already maps SIGN/pickedUp to
    // ParcelStatuses.PICKED, so an incoming PICKED with no timestamp is still a signal.
    val incomingSigned = incoming.status == ParcelStatuses.PICKED
    val confirmedPickup = incomingSigned &&
        (incoming.pickedAtMillis <= 0 || incoming.pickedAtMillis >= maxOf(existing.arrivedAtMillis, observedAt ?: 0L))
    val keepStatus = locallyPicked || (observedAt != null && !confirmedPickup)
    val keepDetails = existing.lastSource == ParcelSources.MANUAL &&
        (existing.status != ParcelStatuses.UNKNOWN || existing.latestRemark != null)
    return incoming.copy(
        id = existing.id,
        source = existing.source,
        lastSource = if (keepDetails || locallyPicked) existing.lastSource else incoming.lastSource,
        status = if (keepStatus) existing.status else incoming.status,
        pickupCode = if (keepDetails) existing.pickupCode else if (keepStatus) existing.pickupCode ?: incoming.pickupCode
            else incoming.pickupCode ?: existing.pickupCode,
        stationName = if (keepDetails) existing.stationName else if (keepStatus) existing.stationName ?: incoming.stationName
            else incoming.stationName ?: existing.stationName,
        stationId = incoming.stationId ?: existing.stationId,
        lockerNumber = existing.lockerNumber,
        compartmentNumber = existing.compartmentNumber,
        pickupObservedAtMillis = observedAt,
        arrivedAtMillis = incoming.arrivedAtMillis.takeIf { it > 0 } ?: existing.arrivedAtMillis,
        // Keep a known local pickup time when the signed-for sync carries no gotDate
        // (pickedAtMillis stays 0): a confirmed PICKED must not erase a real timestamp.
        pickedAtMillis = if (keepStatus || incoming.pickedAtMillis <= 0) existing.pickedAtMillis else incoming.pickedAtMillis,
        latestRemark = if (keepDetails) existing.latestRemark else existing.latestRemark ?: incoming.latestRemark,
        isArchived = existing.isArchived,
    )
}
