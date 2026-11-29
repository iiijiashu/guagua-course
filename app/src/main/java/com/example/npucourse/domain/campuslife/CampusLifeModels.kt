package com.example.npucourse.domain.campuslife

import java.math.BigDecimal
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable data class DormOption(val value: String, val name: String)
@Serializable data class DormSelection(val campus: DormOption, val building: DormOption, val room: DormOption) {
    val key: String get() = buildJsonArray { add(campus.value); add(building.value); add(room.value) }.toString()
}
@Serializable enum class BalanceUnit(val label: String) { YUAN("元"), KWH("度") }
@Serializable data class CampusBalance(
    val amount: String, val unit: BalanceUnit, val fetchedAt: Long, val location: String = "",
    val dormKey: String? = null, val source: String = "", val detail: String = "",
) {
    val value: BigDecimal get() = amount.toBigDecimal()
}

object CampusBalanceParser {
    val json = Json { ignoreUnknownKeys = true }
    private fun map(raw: String): JsonObject {
        require(raw.length <= 1_000_000) { "学校响应超过安全上限" }
        val root = json.parseToJsonElement(raw).jsonObject
        require(root["code"]?.jsonPrimitive?.contentOrNull in listOf(null, "0", "200")) { "学校查询未成功" }
        return root.getValue("map").jsonObject
    }
    fun options(raw: String): List<DormOption> = map(raw).getValue("data").jsonArray.also { require(it.size <= 5000) }.map {
        val row = it.jsonObject
        DormOption(row.getValue("value").jsonPrimitive.content, row.getValue("name").jsonPrimitive.content).also { option ->
            require(option.value.isNotBlank() && option.value.length <= 256 && option.name.isNotBlank() && option.name.length <= 200)
        }
    }.also { require(it.map { option -> option.value }.distinct().size == it.size) }

    fun electricity(raw: String, selection: DormSelection, now: Long): CampusBalance {
        val result = map(raw)
        val data = result.getValue("data").jsonObject
        val location = listOf("campus", "building", "room").map { data.getValue(it).jsonPrimitive.content }
        // Service returns resolved names in data; never cache a result for a different room.
        require(location == listOf(selection.campus.name, selection.building.name, selection.room.name) ||
            location == listOf(selection.campus.value, selection.building.value, selection.room.value)) { "学校返回的宿舍与所选宿舍不符" }
        val show = result.getValue("showData").jsonObject
        val entries = listOf("当前剩余电量" to BalanceUnit.KWH, "当前剩余金额" to BalanceUnit.YUAN, "当前剩余电费" to BalanceUnit.YUAN)
            .filter { show.containsKey(it.first) }
        require(entries.size == 1) { "学校未提供可确认单位的电费余额" }
        val (key, unit) = entries.single()
        val amount = show.getValue(key).jsonPrimitive.content.trim().removeSuffix(unit.label).trim()
        val value = decimal(amount)
        return CampusBalance(value.toPlainString(), unit, now, location.joinToString(" "), selection.key)
    }

    fun networkFromPortal(account: NetworkFeeAccount, now: Long): CampusBalance =
        CampusBalance(decimal(account.balance.trim()).toPlainString(), BalanceUnit.YUAN, now,
            source = "翱翔门户", detail = account.packageName.trim())

    /** Input is a narrowly extracted visible label/value pair from the official self-service page. */
    fun networkVisible(label: String, value: String, now: Long): CampusBalance {
        require(label in setOf("账户余额", "账户总余额", "帐户余额", "帐户总余额", "钱包余额", "可用余额", "账号余额")) { "未找到网费余额字段" }
        val match = Regex("""([¥￥])?\s*(-?\d{1,9}(?:\.\d{1,4})?)\s*(元|RMB|CNY)?""").matchEntire(value.trim())
            ?.takeIf { it.groups[1] != null || it.groups[3] != null }
            ?: throw IllegalArgumentException("网费余额单位无法确认")
        return CampusBalance(match.groupValues[2], BalanceUnit.YUAN, now, source = "深澜自助")
    }

    private fun decimal(value: String): BigDecimal {
        require(Regex("-?\\d{1,9}(?:\\.\\d{1,4})?").matches(value)) { "余额格式无法确认" }
        return value.toBigDecimal()
    }
}

object LowElectricityPolicy {
    fun matchesSelection(balance: CampusBalance?, selection: DormSelection?): Boolean =
        balance != null && selection != null && balance.dormKey == selection.key
    fun canSaveForSelection(expected: DormSelection, current: DormSelection?, balance: CampusBalance): Boolean =
        expected == current && matchesSelection(balance, current)
    fun shouldNotify(balance: CampusBalance?, yuanThreshold: BigDecimal, kwhThreshold: BigDecimal,
        today: String, lastNotifiedDay: String?, enabled: Boolean, selection: DormSelection? = null): Boolean {
        if (!enabled || balance == null || !matchesSelection(balance, selection) || today == lastNotifiedDay) return false
        val threshold = if (balance.unit == BalanceUnit.YUAN) yuanThreshold else kwhThreshold
        return threshold.signum() > 0 && balance.value < threshold
    }
}
