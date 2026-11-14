package com.example.npucourse.data.cainiao

/**
 * A single 菜鸟 parcel as returned by
 * `mtop.cainiao.lpc.packageservice.xiniao.querypacklist`.
 *
 * Field mapping (verified against a live response on 2026-10):
 *  - 取件码  -> `feature2.stationOrderPickUpCode`  (e.g. "48-1-1006")
 *  - 驿站名  -> `feature2.stationName` / `feature2.postName`, or `packageStation.postBrandName`
 *  - 状态    -> `logisticsStatus` + `logisticsStatusDesc` (e.g. SIGN / 已签收)
 *  - 取件时间 -> `gotDate`
 */
data class CainiaoParcel(
    val mailNo: String,
    val pickupCode: String?,
    val stationName: String?,
    val stationId: String?,
    val company: String?,
    val statusCode: String,
    val statusText: String,
    val pickedUp: Boolean,
    val occurTime: String?,
    val gotDate: String?,
    val consignDate: String?,
    val detail: String?,
    val officeTime: String?,
    val contactPhone: String?,
    val deliveryAddress: String?,
    val goodsNum: Int
) {
    /** True when the parcel still waits at the station, i.e. its code is still actionable. */
    val pending: Boolean get() = !pickedUp
}

data class CainiaoAccount(
    val nick: String?,
    val userId: String?
)

/** 一条物流轨迹（来自 wapqueryLogisticPackageByMailNo）。 */
data class CainiaoLogisticsEvent(
    val mailNo: String,
    val timeText: String?,
    val remark: String,
    val statusCode: String?,
)
