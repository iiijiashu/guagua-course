package com.example.npucourse.widget

import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelStatuses
import org.junit.Assert.assertEquals
import org.junit.Test

class ParcelPickupWidgetLogicTest {
    @Test
    fun `items exclude non actionable parcels and preserve order within code groups`() {
        val parcels = listOf(
            parcel(1, code = "  "),
            parcel(2, code = " 2-01 "),
            parcel(3, code = "hidden").copy(isArchived = true),
            parcel(4),
            parcel(5, code = "5-02"),
            parcel(6, code = "picked").copy(status = ParcelStatuses.PICKED),
            parcel(7).copy(status = ParcelStatuses.IN_TRANSIT)
        )

        val items = pickupWidgetItems(parcels)

        assertEquals(listOf(2L, 5L, 1L, 4L), items.map { it.id })
        assertEquals(listOf("2-01", "5-02", null, null), items.map { it.code })
    }

    @Test
    fun `items use trimmed station and remark or tracking suffix and defaults`() {
        val remark = "运动用品".repeat(12)
        val parcels = listOf(
            parcel(1).copy(stationName = " 长安校区驿站 ", latestRemark = " $remark "),
            parcel(2).copy(stationName = " ", latestRemark = "  "),
            parcel(3).copy(trackingNumber = null)
        )

        assertEquals(
            listOf(
                PickupWidgetItem(1, "长安校区驿站", null, remark.take(36)),
                PickupWidgetItem(2, "取件站点待补充", null, "尾号 1234"),
                PickupWidgetItem(3, "取件站点待补充", null, "")
            ),
            pickupWidgetItems(parcels)
        )
    }

    @Test
    fun `summary still counts every actionable parcel and prefers the first parcel with a code`() {
        val noCode = parcel(1)
        val picked = parcel(2, code = "old").copy(status = ParcelStatuses.PICKED)
        val ready = parcel(3, code = " 33-07 ").copy(stationName = "翱翔驿站", latestRemark = "文件")

        assertEquals(
            PickupWidgetSummary(3, 3L, "翱翔驿站", "33-07", "文件"),
            pickupWidgetSummary(listOf(noCode, picked, ready, parcel(4, code = "44-08")))
        )
        assertEquals(
            PickupWidgetSummary(1, 1L, "取件站点待补充", null, "尾号 1234"),
            pickupWidgetSummary(listOf(noCode, picked))
        )
        assertEquals(
            PickupWidgetSummary(0, null, "取件站点待补充", null, ""),
            pickupWidgetSummary(listOf(picked, ready.copy(isArchived = true)))
        )
    }

    private fun parcel(id: Long, code: String? = null) = ParcelEntity(
        id = id,
        trackingNumber = "YT20261234",
        source = "MANUAL",
        lastSource = "MANUAL",
        status = ParcelStatuses.IN_STATION,
        pickupCode = code,
        updatedAtMillis = 0
    )
}
