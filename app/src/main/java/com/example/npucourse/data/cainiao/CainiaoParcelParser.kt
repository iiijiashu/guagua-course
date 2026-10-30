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
internal object CainiaoParcelParser {

    const val ADDRESS_SEPARATOR = "^^^"

    fun parse(data: JSONObject): List<CainiaoParcel> {
        val items = data.optJSONArray("result") ?: data.optJSONArray("packageList") ?: JSONArray()
        return (0 until items.length())
            .mapNotNull { items.optJSONObject(it)?.let(::parseItem) }
            .sortedWith(
                compareBy<CainiaoParcel> { it.pickedUp }.thenByDescending { it.occurTime.orEmpty() }
            )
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
