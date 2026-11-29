package com.example.npucourse.domain.campuslife

import kotlinx.serialization.Serializable

@Serializable
data class NetworkDevice(val ip: String = "", val mac: String = "", val loginTime: String = "", val trafficText: String = "")

@Serializable
data class NetworkPackageOption(val id: String = "", val name: String = "", val description: String = "", val selected: Boolean = false)

@Serializable
data class NetworkCenterSummary(
    val balance: String = "", val packageName: String = "", val nextPackageName: String = "",
    val usedFluxText: String = "", val remainFluxText: String = "", val lockedAmountText: String = "",
    val billingCycleText: String = "自然月（1日–月末24:00）结算，当月锁定、月底扣费",
    val accountStatus: String = "", val onlineDevices: List<NetworkDevice> = emptyList(),
    val availablePackages: List<NetworkPackageOption> = emptyList(),
    val changePackageUrl: String = "https://zizhu.nwpu.edu.cn:8900/?redirectUrl=/user/change-product",
    val payUrl: String = "https://wszf.nwpu.edu.cn/caslogin_zf.aspx", val source: String = "", val updatedAt: Long = 0L,
)
