package com.example.npucourse.domain.campuslife

import org.json.JSONObject

/**
 * 翱翔门户「校园卡」小部件的数据模型（portal-api/v2/personalData/getMyECard）。
 *
 * 该接口需要门户 JWT（X-Id-Token 头），返回一卡通余额、最近流水，
 * 以及最重要的 [appUrl]——一条 CAS 免密跳转链，浏览器跟随即可进入
 * 聚合支付页（yktpay.nwpu.edu.cn/cashier-mobile/charge）完成充值，
 * 支付宝/微信渠道无需一卡通交易密码。
 */
data class ECardAccount(
    val balance: String,          // 一卡通余额（元）
    val cardStatus: String,       // 卡状态，如“正常”
    val monthBalance: String,     // 本月充值
    val lastExpenditure: List<CardTransaction>,
    val lastIncome: List<CardTransaction>,
    val appUrl: String,           // CAS 免密跳转 → 聚合支付/充值页
)

data class CardTransaction(
    val time: String,
    val amount: String,           // 带符号金额，如 “-13.90”
    val address: String,
    val payWay: String,           // “消费”/“充值”
)

/** 门户「网费」小部件（getNetworkFeeInfo）。 */
data class NetworkFeeAccount(
    val balance: String,          // 网费账户余额（元）
    val packageName: String,      // 套餐名
    val portalUrl: String,        // 网络自助 SSO 入口
)

object ECardJson {

    class ECardException(message: String) : Exception(message)

    fun parseECard(raw: String): ECardAccount {
        val root = runCatching { JSONObject(raw) }.getOrElse { throw ECardException("校园卡数据无法解析") }
        if (root.optInt("code", -1) != 0) {
            throw ECardException(root.optString("message", "").ifBlank { "校园卡数据查询失败" })
        }
        val data = root.optJSONObject("data") ?: throw ECardException("校园卡数据为空")
        val balance = if (data.isNull("balance")) "" else data.optString("balance").trim()
        if (balance.isBlank()) throw ECardException("校园卡余额为空")
        return ECardAccount(
            balance = balance,
            cardStatus = data.optString("cardStatus"),
            monthBalance = data.optString("monthBalance"),
            lastExpenditure = parseTransactions(data.optJSONArray("lastExpenditure")),
            lastIncome = parseTransactions(data.optJSONArray("lastIncome")),
            appUrl = data.optString("appUrl"),
        )
    }

    fun parseNetworkFee(raw: String): NetworkFeeAccount {
        val root = runCatching { JSONObject(raw) }.getOrElse { throw ECardException("网费数据无法解析") }
        if (root.optInt("code", -1) != 0) {
            throw ECardException(root.optString("message", "").ifBlank { "网费数据查询失败" })
        }
        val data = root.optJSONObject("data") ?: JSONObject()
        return NetworkFeeAccount(
            balance = listOf("accountBalance", "userBalance", "residueBalance")
                .firstNotNullOfOrNull { key -> if (data.isNull(key)) null else data.optString(key).takeIf { it.isNotBlank() } }
                .orEmpty(),
            packageName = data.optString("packageName"),
            portalUrl = data.optString("pcUrl").ifBlank { data.optString("appUrl") },
        )
    }

    private fun parseTransactions(arr: org.json.JSONArray?): List<CardTransaction> = buildList {
        val a = arr ?: return@buildList
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            add(
                CardTransaction(
                    time = o.optString("time"),
                    amount = o.optString("amount"),
                    address = o.optString("address"),
                    payWay = o.optString("payWay"),
                )
            )
        }
    }
}
