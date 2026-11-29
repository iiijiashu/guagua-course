package com.example.npucourse

import com.example.npucourse.domain.campuslife.ECardJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 翱翔门户「校园卡 / 网费」小部件 JSON 解析测试，样例取自官方接口实测返回。 */
class ECardJsonTest {
    @Test fun networkFeeChoosesTheFirstPresentBalanceIncludingNumericZero() {
        fun balance(fields: String) = ECardJson.parseNetworkFee("""{"code":0,"data":{$fields}}""").balance
        assertEquals("1", balance(""""accountBalance":1,"userBalance":2,"residueBalance":3"""))
        assertEquals("0", balance(""""accountBalance":" ","userBalance":0,"residueBalance":3"""))
        assertEquals("3", balance(""""accountBalance":null,"residueBalance":3"""))
        assertEquals("", balance(""))
    }


    @Test
    fun `parses ecard account with balance and sso url`() {
        val raw = """
            {"code":0,"message":null,"data":{
              "lastExpenditure":[
                {"time":"2026-11-01 12:14:15","amount":"-13.90","address":"","payWay":"消费"},
                {"time":"2026-11-01 11:20:07","amount":"-34.60","address":"","payWay":"消费"}
              ],
              "lastIncome":[],
              "balance":"0.36","eCardType":"uni-app","cardStatus":"正常","openDate":"",
              "monthBalance":"48.50",
              "appUrl":"https://uis.nwpu.edu.cn/cas/login?service=https%3A%2F%2Fyktapp.nwpu.edu.cn%2Fberserker-auth%2Fcas%2Flogin",
              "pcUrl":"","lastCas":{"time":"","address":""}
            }}
        """.trimIndent()
        val account = ECardJson.parseECard(raw)
        assertEquals("0.36", account.balance)
        assertEquals("正常", account.cardStatus)
        assertEquals("48.50", account.monthBalance)
        assertEquals(2, account.lastExpenditure.size)
        assertEquals("-13.90", account.lastExpenditure[0].amount)
        assertEquals("消费", account.lastExpenditure[0].payWay)
        assertTrue(account.appUrl.startsWith("https://uis.nwpu.edu.cn/cas/login"))
    }

    @Test
    fun `ecard failure surfaces message`() {
        val raw = """{"code":-1,"message":"没有访问权限01","data":null}"""
        val ex = assertThrows(ECardJson.ECardException::class.java) { ECardJson.parseECard(raw) }
        assertEquals("没有访问权限01", ex.message)
    }

    @Test
    fun `ecard rejects empty or blank balance`() {
        assertThrows(ECardJson.ECardException::class.java) {
            ECardJson.parseECard("""{"code":0,"message":null,"data":{}}""")
        }
        assertThrows(ECardJson.ECardException::class.java) {
            ECardJson.parseECard("""{"code":0,"message":null,"data":{"balance":"  "}}""")
        }
        assertThrows(ECardJson.ECardException::class.java) {
            ECardJson.parseECard("""{"code":0,"message":null,"data":{"balance":null}}""")
        }
    }

    @Test
    fun `parses network fee account`() {
        val raw = """
            {"code":0,"message":null,"data":{
              "userBalance":"50.0","packageName":"50元包月不限量",
              "pcUrl":"https://zizhu.nwpu.edu.cn:8900/sso/ids",
              "appUrl":"https://zizhu.nwpu.edu.cn:8900/sso/ids",
              "accountBalance":"50.0","residueBalance":"50.0"
            }}
        """.trimIndent()
        val fee = ECardJson.parseNetworkFee(raw)
        assertEquals("50.0", fee.balance)
        assertEquals("50元包月不限量", fee.packageName)
        assertEquals("https://zizhu.nwpu.edu.cn:8900/sso/ids", fee.portalUrl)
    }
}
