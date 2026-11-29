package com.example.npucourse

import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuAuthContextWaiter
import com.example.npucourse.domain.campuslife.*
import java.math.BigDecimal
import org.junit.Assert.*
import org.junit.Test

class CampusLifeTest {
    private val dorm = DormSelection(DormOption("1", "长安校区"), DormOption("A", "1号楼"), DormOption("101", "101室"))
    private fun electric(value: String, key: String = "当前剩余电量", room: String = "101室") =
        """{"map":{"data":{"campus":"长安校区","building":"1号楼","room":"$room"},"showData":{"$key":"$value"}}}"""

    @Test fun passwordSubmissionOnlyAllowsExactHttpsOfficialForm() {
        assertTrue(NwpuAuthPolicy.isCasPasswordPage("https://uis.nwpu.edu.cn/cas/login?service=abc"))
        assertTrue(NwpuAuthPolicy.isNetworkPasswordPage("https://zizhu.nwpu.edu.cn/login"))
        for (url in listOf("http://uis.nwpu.edu.cn/cas/login", "https://uis.nwpu.edu.cn.evil.test/cas/login",
            "https://uis.nwpu.edu.cn:444/cas/login", "https://x@uis.nwpu.edu.cn/cas/login", "https://uis.nwpu.edu.cn/cas/login/")) {
            assertFalse(url, NwpuAuthPolicy.isCasPasswordPage(url))
        }
        assertFalse(NwpuAuthPolicy.isOfficialPage("https://nwpu.edu.cn.evil.test/"))
        assertFalse(NwpuAuthPolicy.isOfficialPage("https://x@zizhu.nwpu.edu.cn/"))
    }

    @Test fun electricResponsePreservesUnitsAndValidatesSelectedDorm() {
        val result = CampusBalanceParser.electricity(electric("9.20"), dorm, 100)
        assertEquals(BalanceUnit.KWH, result.unit)
        assertEquals("9.20", result.amount)
        assertEquals(100, result.fetchedAt)
        assertEquals(BalanceUnit.YUAN, CampusBalanceParser.electricity(electric("7.5元", "当前剩余电费"), dorm, 100).unit)
        assertThrows(IllegalArgumentException::class.java) { CampusBalanceParser.electricity(electric("9.20", room = "102室"), dorm, 100) }
        for (raw in listOf("<html>login</html>", "{}", electric("NaN"), electric("0", "余额"))) {
            assertThrows(Exception::class.java) { CampusBalanceParser.electricity(raw, dorm, 100) }
        }
    }

    @Test fun explicitServiceFailureAndAmbiguousUnitsNeverBecomeZero() {
        assertThrows(Exception::class.java) { CampusBalanceParser.options("""{"code":1,"map":{"data":[]}}""") }
        assertThrows(Exception::class.java) { CampusBalanceParser.electricity("""{"map":{"data":{"campus":"1","building":"A","room":"101"},"showData":{"当前剩余电量":"1","当前剩余电费":"1"}}}""", dorm, 100) }
        assertEquals(listOf(DormOption("1", "长安")), CampusBalanceParser.options("""{"map":{"data":[{"value":"1","name":"长安"}]}}"""))
    }

    @Test fun networkBalanceNeedsExplicitRenminbiLabelAndValue() {
        for (value in listOf("¥12.50", "￥ 12.50", "12.50RMB", "￥12.50 CNY")) {
            assertEquals(value, "12.50", CampusBalanceParser.networkVisible("账户余额", value, 123).amount)
        }
        assertEquals("12.50", CampusBalanceParser.networkVisible("账户余额", "12.50 元", 123).amount)
        assertEquals("50", CampusBalanceParser.networkVisible("账户总余额", "¥50", 123).amount)
        assertThrows(Exception::class.java) { CampusBalanceParser.networkVisible("套餐费用", "12元", 123) }
        assertThrows(Exception::class.java) { CampusBalanceParser.networkVisible("账户余额", "12.50", 123) }
        assertThrows(Exception::class.java) { CampusBalanceParser.networkVisible("账户总余额", "50", 123) }
        assertThrows(Exception::class.java) { CampusBalanceParser.networkVisible("账户余额", "NaN元", 123) }
    }

    @Test fun lowBalanceUsesSeparateThresholdsAndOncePerDay() {
        val yuan = CampusBalance("9", BalanceUnit.YUAN, 100, dormKey = dorm.key)
        val kwh = CampusBalance("9", BalanceUnit.KWH, 100, dormKey = dorm.key)
        fun notify(balance: CampusBalance?, previous: String? = null) = LowElectricityPolicy.shouldNotify(balance,
            BigDecimal.TEN, BigDecimal("5"), "2026-09-15", previous, true, dorm)
        assertTrue(notify(yuan)); assertFalse(notify(kwh)); assertFalse(notify(null))
        assertFalse(notify(yuan, "2026-09-15")); assertTrue(notify(yuan, "2026-09-14"))
        assertFalse(notify(yuan.copy(amount = "10")))
    }

    @Test fun visibleBalancesCompareByAmountAndRejectConflictingOrMissingValues() {
        fun read(vararg values: String) = com.example.npucourse.data.repository.OfficialCampusLifeRepository
            .uniqueVisibleNetworkBalance(values.joinToString(",", "[", "]") { """{"label":"账户余额","value":"$it"}""" }, 7)
        assertEquals("12.5", read("￥12.5", "12.50元")?.amount)
        assertNull(read("￥12.5", "12.51元"))
        assertNull(read("12.50"))
        assertNull(read())
    }

    @Test fun portalRequiresAnActualDecimalAndPreservesPackageAndSource() {
        fun parse(balance: String) = CampusBalanceParser.networkFromPortal(NetworkFeeAccount(balance, "  学生包  ", ""), 7)
        assertEquals(CampusBalance("-0.0100", BalanceUnit.YUAN, 7, source = "翱翔门户", detail = "学生包"), parse("  -0.0100 "))
        for (bad in listOf("", " ", "null", "NaN", "1e3", "+1", "1234567890", "0.12345", "10元")) {
            assertThrows(bad, IllegalArgumentException::class.java) { parse(bad) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            CampusBalanceParser.networkFromPortal(ECardJson.parseNetworkFee("""{"code":0,"data":null}"""), 7)
        }
        assertEquals("深澜自助", CampusBalanceParser.networkVisible("账号余额", "￥0", 7).source)
        val legacy = CampusBalanceParser.json.decodeFromString<CampusBalance>("""{"amount":"12.50","unit":"YUAN","fetchedAt":5}""")
        assertEquals(CampusBalance("12.50", BalanceUnit.YUAN, 5), legacy)
    }
    @Test fun oldRoomRepliesCannotWriteCacheOrConsumeNewRoomNotificationQuota() {
        val oldBalance = CampusBalanceParser.electricity(electric("2"), dorm, 100)
        val newDorm = dorm.copy(room = DormOption("102", "102室"))
        assertTrue(LowElectricityPolicy.canSaveForSelection(dorm, dorm, oldBalance))
        assertFalse(LowElectricityPolicy.canSaveForSelection(dorm, newDorm, oldBalance))
        assertFalse(LowElectricityPolicy.shouldNotify(oldBalance, BigDecimal.TEN, BigDecimal.TEN,
            "2026-09-15", null, true, newDorm))
        assertFalse(LowElectricityPolicy.shouldNotify(oldBalance.copy(dormKey = null), BigDecimal.TEN, BigDecimal.TEN,
            "2026-09-15", null, true, dorm))
        val newBalance = CampusBalanceParser.electricity(electric("2", room = "102室"), newDorm, 100)
        assertTrue(LowElectricityPolicy.shouldNotify(newBalance, BigDecimal.TEN, BigDecimal.TEN,
            "2026-09-15", null, true, newDorm))
        assertNotEquals(dorm.key, newDorm.key)
        assertNotEquals(dorm.copy(campus = DormOption("1|A", "x")).key, dorm.copy(campus = DormOption("1", "x"), building = DormOption("A|A", "y")).key)
    }
    @Test fun loginNeverCompletesOnMainFrameFailureOrMissingOfficialContext() {
        assertTrue(NwpuAuthPolicy.mayCompleteLogin(false, true))
        assertFalse(NwpuAuthPolicy.mayCompleteLogin(true, true))
        assertFalse(NwpuAuthPolicy.mayCompleteLogin(false, false))
        assertFalse(NwpuAuthPolicy.mayCompleteLogin(true, false))
    }
    @Test fun jwxtSsoReturnAcceptsOnlyKnownHttpsStudentRoutes() {
        assertTrue(NwpuAuthPolicy.isJwxtSsoReturn("https://jwxt.nwpu.edu.cn/student/sso-login?ticket=TEST"))
        assertTrue(NwpuAuthPolicy.isJwxtSsoReturn("https://jwxt.nwpu.edu.cn/student/home"))
        assertFalse(NwpuAuthPolicy.isJwxtSsoReturn("https://jwxt.nwpu.edu.cn/student/for-std/course-table"))
        assertFalse(NwpuAuthPolicy.isJwxtSsoReturn("https://jwxt.nwpu.edu.cn:8443/student/home"))
        assertFalse(NwpuAuthPolicy.isJwxtSsoReturn("https://account@jwxt.nwpu.edu.cn/student/home"))
        assertFalse(NwpuAuthPolicy.isJwxtSsoReturn("https://jwxt.nwpu.edu.cn.invalid/student/home"))
        assertFalse(NwpuAuthPolicy.isJwxtSsoReturn("https://jwxt.nwpu.edu.cn/student/%68ome"))
    }
    @Test fun savedPasswordOptOutSurvivesDefaultInitialization() {
        assertTrue(NwpuAuthPolicy.remembersCredentials(null))
        assertTrue(NwpuAuthPolicy.remembersCredentials(true))
        assertFalse(NwpuAuthPolicy.remembersCredentials(false))
    }
    @Test fun hydrationWaitsForContextButNeverAcceptsFailedOrReplacedDocument() {
        assertEquals(NwpuAuthContextWaiter.ProbeState.WAITING, NwpuAuthContextWaiter.state(true, true, false, false))
        assertEquals(NwpuAuthContextWaiter.ProbeState.READY, NwpuAuthContextWaiter.state(true, true, false, true))
        assertEquals(NwpuAuthContextWaiter.ProbeState.INVALID, NwpuAuthContextWaiter.state(false, true, false, true))
        assertEquals(NwpuAuthContextWaiter.ProbeState.INVALID, NwpuAuthContextWaiter.state(true, false, false, true))
        assertEquals(NwpuAuthContextWaiter.ProbeState.INVALID, NwpuAuthContextWaiter.state(true, true, true, true))
    }
}
