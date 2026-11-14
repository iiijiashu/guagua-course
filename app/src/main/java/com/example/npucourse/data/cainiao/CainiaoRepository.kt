package com.example.npucourse.data.cainiao

import android.content.Context
import org.json.JSONObject

/**
 * Reads the 菜鸟 待取/历史 parcel list for the bound 淘宝 account.
 *
 * Parsing lives in [CainiaoParcelParser] so it can be unit-tested without Android.
 */
class CainiaoRepository(context: Context) {

    private val mtop = CainiaoMtop(context)

    suspend fun hasSession(): Boolean = mtop.hasSession()

    suspend fun account(): CainiaoAccount = mtop.account()

    suspend fun parcels(days: Int = DEFAULT_DAYS): List<CainiaoParcel> =
        parcelsWithReport(days).parcels

    /**
     * 带诊断的包裹查询：报告里区分"接口确实没有"与"有但解析不了"，
     * 这是排查"有包裹到达但 App 未显示"的关键证据。
     */
    suspend fun parcelsWithReport(days: Int = DEFAULT_DAYS): CainiaoParcelParser.ParseReport {
        val payload = JSONObject()
            .put("staId", "")
            .put("day", days)
            .put("needAuthControl", true)
        val data = mtop.call(QUERY_PACKLIST, payload).data
            ?: throw CainiaoApiException(emptyList(), "菜鸟没有返回包裹数据")
        return CainiaoParcelParser.parseWithReport(data)
    }

    /**
     * 按运单号查全链路轨迹（运输/派送/到站各节点）。
     * 接口与 querypacklist 同一 H5 mtop 通道、同一签名；非公开接口，
     * 调用方需容忍 FAIL_SYS_* / 空轨迹并把失败降级为"暂无轨迹"。
     */
    suspend fun logisticsEvents(mailNo: String, cpCode: String = ""): List<CainiaoLogisticsEvent> {
        val payload = JSONObject().put("mailNo", mailNo).put("cpCode", cpCode)
        val data = mtop.call(QUERY_LOGISTICS, payload).data ?: return emptyList()
        return CainiaoParcelParser.parseEvents(data, mailNo)
    }

    suspend fun logout() = mtop.logout()

    private companion object {
        const val QUERY_PACKLIST = "mtop.cainiao.lpc.packageservice.xiniao.querypacklist"
        const val QUERY_LOGISTICS = "mtop.cnwireless.CNLogisticDetailService.wapqueryLogisticPackageByMailNo"
        const val DEFAULT_DAYS = 30
    }
}
