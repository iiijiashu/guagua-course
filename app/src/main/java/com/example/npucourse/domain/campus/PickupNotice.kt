package com.example.npucourse.domain.campus

import com.example.npucourse.data.local.entity.ParcelEntity
import java.text.Normalizer
import java.util.Locale

data class PickupNotice(
    val code: String = "",
    val place: String = "",
    val locker: String = "",
    val compartment: String = "",
    val tracking: String = "",
)

object PickupNoticeParser {
    private val codeLabel = Regex("取[件货]码(?:为|是)?|提[货取]码(?:为|是)?|取件号(?:为|是)?|凭(?:取件码)?")
    private val codeAtStart = Regex("""^[\s:：\[【(（"'「]+""")
    private val codeToken = Regex("""[A-Za-z0-9]{1,12}(?:\s*-\s*[A-Za-z0-9]{1,12}){0,4}""")
    private val trackingPattern = Regex("""(?:快递单号|运单(?:号|编号))\s*[:：]?\s*([A-Za-z0-9]{6,30})""")
    private val lockerPattern = Regex("""([0-9]{1,5}|[零〇一二两三四五六七八九十百]+)号(?:丰巢|快递)?柜""")
    private val compartmentPattern = Regex("""格口\s*[:：]?\s*([A-Za-z0-9]+(?:-[A-Za-z0-9]+)*)|([A-Za-z0-9]+(?:-[A-Za-z0-9]+)*)\s*格口""")
    private val compartmentAfterLocker = Regex("""^\s*([A-Za-z0-9]{1,8}(?:-[A-Za-z0-9]{1,8})?)\s*格?口""")
    private val sitePattern = Regex("""(?:星天苑|海天苑|云天苑|东篱菊苑)[A-Za-z0-9一二三四五六七八九期座区南北东西]{0,8}(?:中国邮政|邮政|菜鸟驿站|丰巢|快递点)?""")
    private val addressPattern = Regex("""(?:已存放至|已存入|已放入|已送至|已到达|已到|请到|放在|到)\s*([^,，。；;!！\n]{2,45})""")
    private val providerPattern = Regex("丰巢|中国邮政|邮政EMS|邮政|菜鸟驿站|兔喜")
    private val arrivalPattern = Regex("包裹|快递|驿站|丰巢|邮政|入柜|存放|领取|取件")
    private val numericPiece = Regex("[0-9]+|[^0-9]+")

    fun parse(raw: String): List<PickupNotice> = normalize(raw.take(12_000))
        .split(Regex("""\n\s*\n|(?=【(?:丰巢|中国邮政|邮政|菜鸟|兔喜|顺丰))|[。；;]"""))
        .flatMap { message ->
            if (!arrivalPattern.containsMatchIn(message)) return@flatMap emptyList()
            val lockerMatch = lockerPattern.find(message)
            val locker = lockerMatch?.groupValues?.get(1)?.let(::lockerNumber).orEmpty()
            val compartment = compartmentPattern.find(message)?.groupValues?.drop(1)
                ?.firstOrNull(String::isNotBlank)
                ?: lockerMatch?.let { compartmentAfterLocker.find(message.substring(it.range.last + 1))?.groupValues?.get(1) }
                ?: ""
            val address = addressPattern.find(message)?.groupValues?.get(1)
                ?.substringBefore("取件码")?.substringBefore("凭")?.let { value ->
                    lockerPattern.find(value)?.let { value.substring(0, it.range.first) } ?: value
                }?.trim().orEmpty()
            val site = sitePattern.find(message)?.value.orEmpty()
            val provider = providerPattern.find(message)?.value.orEmpty()
            val place = when {
                site.isNotEmpty() && provider.isNotEmpty() && provider !in site -> "$site $provider"
                site.isNotEmpty() -> site
                address.isNotEmpty() -> address
                else -> provider
            }
            val singleTracking = trackingPattern.findAll(message).map { it.groupValues[1] }
                .distinct().toList().singleOrNull().orEmpty()
            val codes = codeLabel.findAll(message).flatMap { label ->
                message.substring(label.range.last + 1).trimStart()
                    .split(Regex("[,，、]"), limit = 12)
                    .asSequence()
                    .takeWhile { part -> codeToken.matchAt(codeAtStart.replace(part, ""), 0) != null }
                    .mapNotNull { part ->
                        codeToken.matchAt(codeAtStart.replace(part, ""), 0)?.value?.let(::validCode)
                    }
            }.distinct().toList()
            codes.map { PickupNotice(it, place, locker, compartment, singleTracking.takeIf { codes.size == 1 }.orEmpty()) }
        }.distinct().take(12)

    fun validCode(input: String): String? {
        val value = normalize(input).trim().replace(Regex("\\s*-\\s*"), "-").uppercase(Locale.ROOT)
        return value.takeIf {
            it.length in 2..24 && it.any(Char::isDigit) && codeToken.matches(it) &&
                !Regex("""1[3-9][0-9]{9}""").matches(it)
        }
    }

    private fun normalize(input: String): String =
        Normalizer.normalize(input, Normalizer.Form.NFKC).replace(Regex("[‐‑‒–—−]"), "-")

    fun lockerNumber(input: String): String {
        val value = normalize(input.trim())
        val digits = "零一二三四五六七八九"
        val chinese = value.replace('〇', '零').replace('两', '二')
        if (chinese.isEmpty() || chinese.any { it !in digits && it != '十' && it != '百' }) return value
        var total = 0
        var digit = 0
        for (character in chinese) {
            when (character) {
                '百' -> { total += digit.coerceAtLeast(1) * 100; digit = 0 }
                '十' -> { total += digit.coerceAtLeast(1) * 10; digit = 0 }
                else -> digit = digits.indexOf(character)
            }
        }
        return (total + digit).toString()
    }

    fun comparePickupCodes(left: String?, right: String?): Int {
        if (left.isNullOrBlank()) return if (right.isNullOrBlank()) 0 else 1
        if (right.isNullOrBlank()) return -1
        val a = numericPiece.findAll(normalize(left).replace(" ", "")).map { it.value }.toList()
        val b = numericPiece.findAll(normalize(right).replace(" ", "")).map { it.value }.toList()
        for ((x, y) in a.zip(b)) {
            val xn = x.first() in '0'..'9'
            val yn = y.first() in '0'..'9'
            val result = when {
                xn && yn -> {
                    val digitsX = x.trimStart('0')
                    val digitsY = y.trimStart('0')
                    digitsX.length.compareTo(digitsY.length).takeUnless { it == 0 } ?: digitsX.compareTo(digitsY)
                }
                xn != yn -> if (xn) -1 else 1
                else -> x.compareTo(y, ignoreCase = true)
            }
            if (result != 0) return result
        }
        return a.size.compareTo(b.size)
    }

    val pickupOrder: Comparator<ParcelEntity> =
        Comparator<ParcelEntity> { a, b -> comparePickupCodes(a.pickupCode, b.pickupCode) }
            .thenByDescending { it.arrivedAtMillis }.thenBy { it.id }
}


internal fun pickupGroups(parcels: List<ParcelEntity>, grouped: Boolean, station: String?): Map<String?, List<ParcelEntity>> {
    val sorted = parcels.filter { station == null || pickupStation(it) == station }
        .sortedWith(PickupNoticeParser.pickupOrder)
    if (!grouped) return mapOf(null to sorted)
    return sorted.groupBy(::pickupStation).toSortedMap()
}

internal fun pickupStation(parcel: ParcelEntity): String =
    parcel.stationName?.trim()?.takeIf(String::isNotEmpty) ?: "未填写站点"
