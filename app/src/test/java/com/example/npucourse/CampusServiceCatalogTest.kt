package com.example.npucourse

import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.domain.campus.CampusServiceCatalog
import com.example.npucourse.domain.campus.CampusServiceEntry
import com.example.npucourse.domain.campus.NwpuServiceDirectory
import com.example.npucourse.domain.campus.PortalJson
import com.example.npucourse.domain.campus.filterSportsVenueServices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CampusServiceCatalogTest {
    @Test fun searchesFindNativeSportsBusExamAndParcelServices() {
        for (query in listOf("羽毛球", "翱翔体育馆", "长安校区")) {
            assertTrue(query, CampusServiceCatalog.search(query).any { "sports_venue" in it.nativeRoutes })
        }
        assertTrue(CampusServiceCatalog.search("乘车码").any { it.name == "校车预约" && "bus" in it.nativeRoutes })
        assertTrue(CampusServiceCatalog.search("考试时间").any { it.name == "翱翔教务" && "exams" in it.nativeRoutes })
        assertTrue(CampusServiceCatalog.search("取件码 快递").any { "parcels" in it.nativeRoutes })
        assertEquals(NwpuServiceDirectory.find("sports_venue"), NwpuServiceDirectory.find("sports"))
    }

    @Test fun oldBareCasLinksLeadToPortalServiceCenter() {
        val services = CampusServiceCatalog.services
        assertFalse(services.any { it.url == "https://uis.nwpu.edu.cn/cas/login" })
        for (name in listOf("财务系统", "财务共享中心", "翱翔学堂", "智慧树", "签到系统")) {
            assertEquals(NwpuServiceDirectory.SERVICE_CENTER_URL, services.single { it.name == name }.url)
        }
    }

    @Test fun portalParsesShowAllAndServiceShowAllLinks() {
        val standard = PortalJson.services("""
            {"code":200,"data":{"showAll":[
                {"serviceName":"体育场馆","serviceUrl":"https://synthetic.nwpu.edu.cn/venue","clickNum":42,"categoryName":"场馆预约"},
                {"serviceName":"图书馆","url":"https://synthetic.nwpu.edu.cn/books","clickNum":"12"},
                {"serviceName":"体育场馆个人预约平台（羽毛球/乒乓球）"}
            ]}}
        """.trimIndent())
        assertEquals(42L, standard.first().clickNum)
        assertEquals("场馆预约", standard.first().category)
        assertEquals(listOf("https://synthetic.nwpu.edu.cn/venue"), filterSportsVenueServices(standard).map { it.url })

        val mobile = PortalJson.services("""
            {"code":"0","data":{"serviceShowAll":{"records":[
                {"name":"个人预约","pcUrl":"https://example.org/venue","mobileUrl":"https://synthetic.nwpu.edu.cn/mobile",
                 "clickCount":"35","serviceTypeName":"体育"},
                {"title":"羽毛球","pcUrl":"https://ecampus.nwpu.edu.cn",
                 "appUrl":"https://synthetic.nwpu.edu.cn/app","visitCount":20},
                {"serviceName":"乒乓球","href":"https://synthetic.nwpu.edu.cn/link"},
                {"serviceName":"网球","linkUrl":"https://synthetic.nwpu.edu.cn.example.org/venue"},
                {"serviceName":"体育","mobileUrl":"http://synthetic.nwpu.edu.cn/venue"}
            ]}}}
        """.trimIndent())
        assertEquals(35L, mobile.first().clickNum)
        assertEquals("体育", mobile.first().category)
        assertEquals(
            listOf("https://synthetic.nwpu.edu.cn/mobile", "https://synthetic.nwpu.edu.cn/app", "https://synthetic.nwpu.edu.cn/link"),
            filterSportsVenueServices(mobile).map { it.url },
        )
        assertTrue(filterSportsVenueServices(listOf(
            CampusServiceEntry("体育", url = "https://synthetic.nwpu.edu.cn@outside.example/venue"),
        )).isEmpty())
    }

    @Test fun catalogUrlsPassOfficialPolicyAndTeacherOriginIsAlwaysCleared() {
        for (entry in CampusServiceCatalog.services.filter { it.url.isNotBlank() }) {
            assertTrue(entry.name, NwpuAuthPolicy.isOfficialPage(entry.url))
            assertFalse(entry.name, entry.url == "https://daxt.nwpu.edu.cn:443/cas/login")
        }
        assertTrue("https://teacher.nwpu.edu.cn" in NwpuWebVpnRouter.logoutOrigins)
    }
}
