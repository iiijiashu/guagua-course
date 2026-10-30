package com.example.npucourse.data.cainiao

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Parsing of a real `querypacklist` payload.
 *
 * The fixture keeps the field shapes observed in a live 2026-10 response: `feature2` is a
 * JSON **string**, `packageStation` is an object with a `^^^`-separated address, and
 * `showPickupCode` is a boolean that must never be mistaken for a 取件码.
 */
class CainiaoParcelParserTest {

    @Test
    fun `reads pickup code from the feature2 string`() {
        val parcels = CainiaoParcelParser.parse(JSONObject(PICKED_UP_PAYLOAD))
        assertEquals(1, parcels.size)
        val parcel = parcels.single()
        assertEquals("435401293418942", parcel.mailNo)
        assertEquals("48-1-1006", parcel.pickupCode)
        assertEquals("海天苑菜鸟驿站", parcel.stationName)
        assertEquals("1189955", parcel.stationId)
        assertEquals("韵达快递", parcel.company)
        assertEquals("SIGN", parcel.statusCode)
        assertEquals("已签收", parcel.statusText)
        assertTrue(parcel.pickedUp)
        assertFalse(parcel.pending)
        assertEquals("2026-10-19 17:13:45", parcel.occurTime)
        assertEquals("2026-10-17 17:10:43", parcel.gotDate)
        assertEquals("周一至周日09点00分到20点00分", parcel.officeTime)
        assertEquals("15350262898", parcel.contactPhone)
        assertEquals("陕西省 西安市 长安区 东大街道 东祥路1号", parcel.deliveryAddress)
    }

    @Test
    fun `accepts a nested feature2 object and sorts pending first`() {
        val parcels = CainiaoParcelParser.parse(JSONObject(MIXED_PAYLOAD))
        assertEquals(2, parcels.size)
        val pending = parcels.first()
        assertEquals("465768652864655", pending.mailNo)
        assertFalse(pending.pickedUp)
        assertEquals("待取件", pending.statusText)
        assertEquals("37-2-6045", pending.pickupCode)
        assertTrue(parcels.last().pickedUp)
    }

    @Test
    fun `ignores showPickupCode booleans and items without a mail number`() {
        val parcels = CainiaoParcelParser.parse(JSONObject(EDGE_CASE_PAYLOAD))
        assertEquals(1, parcels.size)
        assertNull(parcels.single().pickupCode)
        assertEquals("邮件已在途中", parcels.single().statusText)
        assertEquals(1, parcels.single().goodsNum)
    }

    private companion object {
        const val PICKED_UP_PAYLOAD = """
        {"result":[{
          "mailNo":"435401293418942",
          "logisticsStatus":"SIGN",
          "logisticsStatusDesc":"已签收",
          "partnerName":"韵达快递",
          "occurTime":"2026-10-19 17:13:45",
          "gotDate":"2026-10-17 17:10:43",
          "consignDate":"2026-10-17 14:07:34",
          "showPickupCode":false,
          "goodsNum":0,
          "feature2":"{\"stationOrderPickUpCode\":\"48-1-1006\",\"stationName\":\"海天苑菜鸟驿站\",\"staId\":\"1189955\",\"postName\":\"海天苑菜鸟驿站\"}",
          "packageStation":{
            "contactPhone":"15350262898",
            "officeTime":"周一至周日09点00分到20点00分",
            "stationName":"海天苑菜鸟驿站",
            "stationDeliveryAddress":"陕西省^^^西安市^^^长安区^^^东大街道^^^东祥路1号",
            "stationId":"1189955"
          }
        }]}
        """

        const val MIXED_PAYLOAD = """
        {"result":[
          {
            "mailNo":"999999999999999",
            "logisticsStatus":"SIGN",
            "logisticsStatusDesc":"已签收",
            "occurTime":"2026-10-15 12:00:00",
            "gotDate":"2026-10-15 14:01:25",
            "feature2":"{\"stationOrderPickUpCode\":\"27-3-6077\"}"
          },
          {
            "mailNo":"465768652864655",
            "logisticsStatus":"STA_INBOUND",
            "logisticsStatusDesc":"待取件",
            "occurTime":"2026-10-19 11:29:15",
            "feature2":{"stationOrderPickUpCode":"37-2-6045","stationName":"海天苑菜鸟驿站"}
          }
        ]}
        """

        const val EDGE_CASE_PAYLOAD = """
        {"result":[
          {"logisticsStatus":"IN_TRANSIT","logisticsStatusDesc":"运输中"},
          {
            "mailNo":"111122223333",
            "goodsNum":0,
            "logisticsStatus":"IN_TRANSIT",
            "logisticsStatusDesc":"邮件已在途中",
            "showPickupCode":true,
            "feature2":"{}"
          }
        ]}
        """
    }
}
