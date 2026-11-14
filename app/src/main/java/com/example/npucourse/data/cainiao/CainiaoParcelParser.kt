package com.example.npucourse.data.cainiao

import org.json.JSONArray
import org.json.JSONObject

/**
 * Turns the `data` object of `querypacklist` into [CainiaoParcel] values.
 *
 * Sample response fields (verified against a live 2026-10 payload):
 * ```
 * "result": [{
 *   "mailNo": "435401293418942", "logisticsStatus": "SIGN", "logisticsStatusDesc": "已签收",
 *   "partnerName": "韵达快递", "occurTime": "2026-10-19 17:13:45", "gotDate": "2026-10-17 17:10:43",
 *   "feature2": "{\"stationOrderPickUpCode\":\"48-1-1006\",\"stationName\":\"海天苑菜鸟驿站\",\"staId\":\"1189955\"}",
 *   "packageStation": {"stationName": "...", "stationDeliveryAddress": "陕西省^^^西安市^^^...",
 *                      "officeTime": "周一至周日09点00分到20点00分", "contactPhone": "..."}
 * }]
 * ```
 */
/** Turns the `data` object of `querypacklist` into [CainiaoParcel] values. */
object CainiaoParcelParser {

    const val ADDRESS_SEPARATOR = "^^^"

    /** 解析诊断：条目被丢弃必须可观测，否则"有包裹但不显示"无法排查。 */
    data class ParseReport(
        val parcels: List<CainiaoParcel>,
        val totalItems: Int,
        val droppedItems: List<DroppedItem>,
    ) {
        data class DroppedItem(val reason: String, val raw: String)
        val isLossless: Boolean get() = droppedItems.isEmpty()
    }

    fun parseWithReport(data: JSONObject): ParseReport {
        val items = data.optJSONArray("result") ?: data.optJSONArray("packageList") ?: JSONArray()
        val parcels = mutableListOf<CainiaoParcel>()
        val dropped = mutableListOf<ParseReport.DroppedItem>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i)
            if (item == null) {
                dropped += ParseReport.DroppedItem("not_an_object", items.opt(i)?.toString().orEmpty().take(200))
                continue
            }
            val parsed = parseItem(item)
            if (parsed != null) parcels += parsed
            else dropped += ParseReport.DroppedItem("missing_mail_no", item.toString().take(200))
        }
        return ParseReport(
            parcels = parcels.sortedWith(
                compareBy<CainiaoParcel> { it.pickedUp }.thenByDescending { it.occurTime.orEmpty() }
            ),
            totalItems = items.length(),
            droppedItems = dropped,
        )
    }

    fun parse(data: JSONObject): List<CainiaoParcel> = parseWithReport(data).parcels

    /**
     * 解析轨迹接口（wapqueryLogisticPackageByMailNo）的响应。
     * 真实返回结构未长期验证：常见形状是 `data.module[].detail[]` 或 `data.result[]`，
     * 每项含时间/描述字段。宽松解析 + 未知字段直接跳过，绝不因形状变化而崩溃。
     */
    fun parseEvents(data: JSONObject, mailNo: String): List<CainiaoLogisticsEvent> {
        val containers = listOfNotNull(
            data.optJSONArray("module"),
            data.optJSONArray("result"),
            data.optJSONArray("logisticsDetailList"),
            data.optJSONArray("steps"),
        )
        val events = mutableListOf<CainiaoLogisticsEvent>()
        for (container in containers) {
            for (i in 0 until container.length()) {
                val step = container.optJSONObject(i) ?: continue
                val remark = step.text("remark")
                    ?: step.text("desc")
                    ?: step.text("content")
                    ?: step.text("statusDesc")
                    ?: continue
                events += CainiaoLogisticsEvent(
                    mailNo = mailNo,
                    timeText = step.text("time") ?: step.text("createTime") ?: step.text("occurTime"),
                    remark = remark,
                    statusCode = step.text("statusCode") ?: step.text("status"),
                )
            }
            if (events.isNotEmpty()) break
        }
        return events
    }

    private fun parseItem(item: JSONObject): CainiaoParcel? {
        val mailNo = item.optString("mailNo").takeIf { it.isNotBlank() } ?: return null
        val feature = item.json("feature2")
        val station = item.optJSONObject("packageStation")
        val statusCode = item.optString("logisticsStatus").takeIf { it.isNotBlank() } ?: "UNKNOWN"
        val gotDate = item.text("gotDate")
        return CainiaoParcel(
            mailNo = mailNo,
            pickupCode = feature?.text("stationOrderPickUpCode"),
            stationName = feature?.text("stationName")
                ?: feature?.text("postName")
                ?: station?.text("stationName"),
            stationId = feature?.text("staId") ?: station?.text("stationId"),
            company = item.text("partnerName") ?: item.text("partnerCode"),
            statusCode = statusCode,
            statusText = item.text("logisticsStatusDesc") ?: statusCode,
            // 已签收 (SIGN) or an existing pickup timestamp means the code is spent.
            pickedUp = statusCode == "SIGN" || gotDate != null,
            occurTime = item.text("occurTime"),
            gotDate = gotDate,
            consignDate = item.text("consignDate"),
            detail = item.text("lastLogisticDetail"),
            officeTime = station?.text("officeTime"),
            contactPhone = station?.text("contactPhone") ?: station?.text("mobile"),
            deliveryAddress = station?.text("stationDeliveryAddress")
                ?.replace(ADDRESS_SEPARATOR, " ")
                ?.trim(),
            goodsNum = item.optInt("goodsNum", 1).coerceAtLeast(1)
        )
    }

    /** `feature2` may arrive as a nested object or as a JSON string, depending on the gateway. */
    private fun JSONObject.json(key: String): JSONObject? {
        optJSONObject(key)?.let { return it }
        val raw = optString(key)
        if (raw.isBlank() || raw == "null") return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private fun JSONObject.text(key: String): String? =
        optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }
}
