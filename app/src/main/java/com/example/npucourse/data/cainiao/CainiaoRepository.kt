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

    suspend fun parcels(days: Int = DEFAULT_DAYS): List<CainiaoParcel> {
        val payload = JSONObject()
            .put("staId", "")
            .put("day", days)
            .put("needAuthControl", true)
        val data = mtop.call(QUERY_PACKLIST, payload).data
            ?: throw CainiaoApiException(emptyList(), "菜鸟没有返回包裹数据")
        return CainiaoParcelParser.parse(data)
    }

    suspend fun logout() = mtop.logout()

    private companion object {
        const val QUERY_PACKLIST = "mtop.cainiao.lpc.packageservice.xiniao.querypacklist"
        const val DEFAULT_DAYS = 30
    }
}
