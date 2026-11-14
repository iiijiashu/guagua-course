package com.example.npucourse.data.repository

import android.content.Context
import com.example.npucourse.data.cainiao.CainiaoParcel
import com.example.npucourse.data.cainiao.CainiaoParcelParser
import com.example.npucourse.data.cainiao.CainiaoRepository
import com.example.npucourse.data.local.dao.ParcelDao
import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelEventEntity
import com.example.npucourse.data.local.entity.ParcelSources
import com.example.npucourse.data.local.entity.ParcelStatuses
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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
    val dao: ParcelDao = (context.applicationContext as? android.content.Context)?.let { app ->
        com.example.npucourse.data.local.AppDatabase.getInstance(app).parcelDao()
    } ?: throw IllegalArgumentException("application context required")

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
        for (parcel in report.parcels) {
            val existing = dao.findByTrackingNumber(parcel.mailNo)
            if (existing == null) {
                dao.upsert(parcel.toEntity(now))
                added++
            } else {
                dao.updateStatus(
                    trackingNumber = parcel.mailNo,
                    status = parcel.mapStatus(),
                    pickupCode = parcel.pickupCode ?: existing.pickupCode,
                    stationName = parcel.stationName ?: existing.stationName,
                    updatedAtMillis = now,
                )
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
        val trimmed = trackingNumber.trim()
        require(trimmed.length in 6..30) { "运单号长度应为 6-30 位" }
        require(trimmed.all { it.isLetterOrDigit() }) { "运单号只能包含字母和数字" }
        dao.findByTrackingNumber(trimmed)?.let { return it }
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
        dao.upsert(entity)
        return entity
    }

    /** 扫码结果解析：从条码/二维码文本提取运单号，识别失败返回 null。 */
    fun parseScanResult(raw: String): ScanResult {
        val text = raw.trim()
        if (text.isEmpty()) return ScanResult.invalid("未识别到内容")
        // 二维码面单（菜鸟电子面单）可能是 JSON：{"mailNo": "..."} 或 {"code": "..."}
        if (text.startsWith("{")) {
            runCatching {
                val obj = org.json.JSONObject(text)
                val mail = obj.optString("mailNo").ifBlank { obj.optString("code") }.ifBlank { null }
                if (mail != null) return ScanResult.tracking(mail, "SCAN", "菜鸟电子面单")
            }
        }
        // 柜机二维码多为 URL：提取其中的单号参数或原样提示
        if (text.startsWith("http")) {
            return ScanResult.lockerUrl(text)
        }
        // 一维码（Code128/Code39）：面单号一般 8-22 位字母数字
        val cleaned = text.filter { it.isLetterOrDigit() }
        if (cleaned.length in 8..22) {
            return ScanResult.tracking(cleaned, "SCAN", guessCarrier(cleaned))
        }
        return ScanResult.invalid("无法识别快递单号；请在快递面单上扫描条码或手动输入")
    }

    /** 中国大陆常见运单号前缀 → 承运商。 */
    fun guessCarrier(trackingNumber: String): String = when {
        trackingNumber.startsWith("SF") -> "顺丰速运"
        trackingNumber.startsWith("ZTO") || trackingNumber.length == 12 && trackingNumber.all { it.isDigit() } -> "中通快递"
        trackingNumber.startsWith("YT") -> "圆通速递"
        trackingNumber.startsWith("YD") || trackingNumber.length == 13 && trackingNumber.all { it.isDigit() } -> "韵达快递"
        trackingNumber.startsWith("STO") || trackingNumber.startsWith("773") -> "申通快递"
        trackingNumber.startsWith("JD") -> "京东物流"
        trackingNumber.startsWith("EMS") || trackingNumber.startsWith("97") -> "邮政 EMS"
        else -> ""
    }

    /** 同步或录入后，刷新一件包裹的轨迹（降级安全：失败只返回已有轨迹）。 */
    suspend fun refreshEvents(trackingNumber: String): List<ParcelEventEntity> {
        val existing = dao.events(trackingNumber)
        if (existing.isNotEmpty()) return existing
        val remote = runCatching { cainiao.logisticsEvents(trackingNumber) }.getOrDefault(emptyList())
        if (remote.isEmpty()) return emptyList()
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
        dao.insertEvents(entities)
        return dao.events(trackingNumber)
    }

    private fun CainiaoParcel.mapStatus(): String = when {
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
            trackingNumber = mailNo,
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

/** 扫码解析结果。 */
sealed class ScanResult {
    data class Tracking(val trackingNumber: String, val source: String, val carrierName: String) : ScanResult()
    data class LockerUrl(val url: String) : ScanResult()
    data class Invalid(val reason: String) : ScanResult()

    companion object {
        fun tracking(number: String, source: String, carrier: String) = Tracking(number, source, carrier)
        fun lockerUrl(url: String) = LockerUrl(url)
        fun invalid(reason: String) = Invalid(reason)
    }
}
