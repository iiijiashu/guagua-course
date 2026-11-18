package com.example.npucourse

import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelSources
import com.example.npucourse.data.local.entity.ParcelStatuses
import com.example.npucourse.domain.campus.PickupNoticeParser
import com.example.npucourse.domain.campus.ParcelScanResult
import com.example.npucourse.domain.campus.officialLockerUrl
import com.example.npucourse.domain.campus.parseParcelScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PickupNoticeTest {
    @Test fun parsesLockerAndPostalPickupWithoutAWaybill() {
        val notices = PickupNoticeParser.parse(
            "【丰巢】包裹已存入丰巢四号柜23-32格口，取件码：００８６。\n" +
                "【中国邮政】快递已到星天苑B座，请凭２－３－００８领取。"
        )
        assertEquals(listOf("0086", "2-3-008"), notices.map { it.code })
        assertEquals("4", notices[0].locker)
        assertEquals("23-32", notices[0].compartment)
        assertEquals("丰巢", notices[0].place)
        assertEquals("星天苑B座 中国邮政", notices[1].place)
        assertTrue(notices.all { it.tracking.isEmpty() })
    }

    @Test fun handlesOcrOmittingOneCharacterInCompartmentLabel() {
        val notice = PickupNoticeParser.parse("包裹已存入丰巢四号柜23-32口,\n取件码:8264").single()
        assertEquals("丰巢", notice.place)
        assertEquals("23-32", notice.compartment)
    }

    @Test fun keepsEachPickupCodeAndRejectsOrdinaryVerificationCodes() {
        val notices = PickupNoticeParser.parse("【菜鸟驿站】您的快递已到海天苑菜鸟驿站，取件码：10-1-002、2-3-008。")
        assertEquals(listOf("10-1-002", "2-3-008"), notices.map { it.code })
        assertTrue(PickupNoticeParser.parse("【淘宝】您的登录验证码为008668，5分钟内有效。").isEmpty())
    }

    @Test fun sortsByNumericSectionsAndPlacesMissingCodesLast() {
        val parcels = listOf(
            parcel(1, "海天苑", "10-1-002"),
            parcel(2, "海天苑", null),
            parcel(3, "海天苑", "2-3-008"),
            parcel(4, "星天苑", "1-1-001"),
            parcel(5, "海天苑", "2-10-001")
        )
        assertEquals(listOf(4L, 3L, 5L, 1L, 2L), parcels.sortedWith(PickupNoticeParser.pickupOrder).map { it.id })
    }

    @Test fun sortsCodesAcrossSitesAndLockersWithStableNumericTies() {
        val parcels = listOf(
            parcel(21, "星天苑", "10-1-002"),
            parcel(23, "海天苑", "２－０３－００８").copy(lockerNumber = "8"),
            parcel(24, "海天苑", "2-10-001"),
            parcel(22, "云天苑", "02-3-008"),
            parcel(20, "丰巢", ""),
        )
        val sorted = parcels.sortedWith(PickupNoticeParser.pickupOrder)
        assertEquals(listOf(22L, 23L, 24L, 21L, 20L), sorted.map { it.id })
        assertEquals("02-3-008", sorted.first().pickupCode)
    }

    @Test fun onlyOffersOpeningRecognizedHttpsLockerLinks() {
        val good = "https://cabinet.fcbox.com/receive?k=1"
        assertEquals(good, officialLockerUrl(good))
        listOf("http://fcbox.com", "https://fcbox.com.example.org", "https://fcbox.com@evil.test", "https://fcbox.com:444")
            .forEach { assertNull(officialLockerUrl(it)) }
    }

    @Test fun recognizesWaybillsAndOfficialLinksWithoutConvertingUnknownCodesToWaybills() {
        assertEquals(ParcelScanResult.Tracking("SF123456789", "顺丰速运"), parseParcelScan(" sf123456789 "))
        assertEquals(ParcelScanResult.Tracking("YT12345678", "圆通速递"), parseParcelScan("""{"mailNo":"YT12345678"}"""))
        assertTrue(parseParcelScan("https://fcbox.com/example") is ParcelScanResult.LockerUrl)
        for (value in listOf("custom://abc12345", """{"code":"123456789"}""", "2-3-008", "SF.123456789")) {
            assertTrue(parseParcelScan(value) is ParcelScanResult.Invalid)
        }
    }

    private fun parcel(id: Long, station: String, code: String?) = ParcelEntity(
        id = id, trackingNumber = null, source = ParcelSources.IMPORT, lastSource = ParcelSources.IMPORT,
        status = ParcelStatuses.IN_STATION, pickupCode = code, stationName = station, updatedAtMillis = 1
    )
}
