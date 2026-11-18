package com.example.npucourse.domain.campus

import java.net.URI
import java.util.Locale
import org.json.JSONObject

sealed interface ParcelScanResult {
    data class Tracking(val trackingNumber: String, val carrierName: String) : ParcelScanResult
    data class LockerUrl(val url: String) : ParcelScanResult
    data class Invalid(val reason: String) : ParcelScanResult
}

private val trackingPattern = Regex("[A-Z0-9]{8,30}")

fun parseParcelScan(raw: String): ParcelScanResult {
    val text = raw.trim()
    if (text.isEmpty() || text.length > 2048) return ParcelScanResult.Invalid("未识别到有效的条码内容")
    if (!text.startsWith("{") && "://" in text) {
        val url = officialLockerUrl(text)
        return if (url != null) ParcelScanResult.LockerUrl(url)
        else ParcelScanResult.Invalid("这是其他平台的二维码，请用柜机指定的 App 扫码")
    }
    val rawNumber = if (text.startsWith("{")) {
        runCatching {
            val label = JSONObject(text)
            label.optString("mailNo").ifBlank { label.optString("trackingNumber") }
        }.getOrDefault("")
    } else text
    val number = rawNumber.trim().uppercase(Locale.ROOT)
    return if (trackingPattern.matches(number) && number.any(Char::isDigit)) {
        ParcelScanResult.Tracking(number, carrierForTracking(number))
    } else ParcelScanResult.Invalid("这个码不是可识别的运单号，请扫描面单条码或手动输入")
}

fun officialLockerUrl(raw: String): String? {
    if (raw.length > 2048) return null
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    return raw.takeIf {
        uri.scheme.equals("https", ignoreCase = true) && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443) && (host == "fcbox.com" || host.endsWith(".fcbox.com"))
    }
}

private fun carrierForTracking(number: String): String = when {
    number.startsWith("SF") -> "顺丰速运"
    number.startsWith("ZTO") -> "中通快递"
    number.startsWith("YT") -> "圆通速递"
    number.startsWith("YD") -> "韵达快递"
    number.startsWith("STO") -> "申通快递"
    number.startsWith("JD") -> "京东物流"
    number.startsWith("EMS") -> "邮政 EMS"
    else -> ""
}
