package com.example.npucourse.domain.school

import org.junit.Assert.*
import org.junit.Test

class SchoolCatalogTest {
    @Test fun firstLearningPassPortalRedirectIsUpgradedWithoutAllowingHttp() {
        val redirect = "http://i.chaoxing.com/base?ws=synthetic%2Bonly%3D&t=123"
        assertEquals("https://i.chaoxing.com/base?ws=synthetic%2Bonly%3D&t=123", ChaoxingAccountLogin.securePortalRedirect(redirect))
        val school = SchoolCatalog.find("gmu")!!
        assertFalse(school.allowsNavigation(redirect))
        assertTrue(school.allowsNavigation(ChaoxingAccountLogin.securePortalRedirect(redirect)))
        for (url in listOf(null, "https://i.chaoxing.com/base?ws=x", "http://i.chaoxing.com.evil.test/base?ws=x",
            "http://user:pass@i.chaoxing.com/base?ws=x", "http://i.chaoxing.com:8080/base?ws=x",
            "http://i.chaoxing.com/other?ws=x", "http://i.chaoxing.com/base?redirect=http://evil.test",
            "http://other.chaoxing.com/base?ws=x", "http://i.chaoxing.com/base?ws=x#other")) {
            assertNull(url, ChaoxingAccountLogin.securePortalRedirect(url))
        }
    }

    @Test fun gmuOpensChaoxingAndReadsOnlySchoolCoursePages() {
        val school = SchoolCatalog.find("gmu")!!
        assertEquals("passport2.chaoxing.com", java.net.URI(school.loginUrl).host)
        assertEquals("/login", java.net.URI(school.loginUrl).path)
        val query = java.net.URI(school.loginUrl).rawQuery.split('&').associate {
            it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }
        assertEquals("12", query["fid"])
        assertEquals("2", query["space"])
        assertEquals("https://i.chaoxing.com/base?t=1730551800753", query["refer"])
        assertEquals("学习通账号登录", school.loginMethods.first().label)
        assertEquals(school.loginUrl, school.loginMethods.first().url)
        assertFalse(school.externalOnly)
        assertEquals(SchoolOnlineStatus.DOM_UNVERIFIED, school.onlineStatus)
        assertTrue(school.allowsExtraction("https://gmu.jw.chaoxing.com/admin/course/table"))
        listOf("https://passport2.chaoxing.com/cloudscanlogin", "https://gmu.jw.chaoxing.com/admin/login",
            "https://other.jw.chaoxing.com/admin/course/table", "http://gmu.jw.chaoxing.com/admin/course/table",
            "https://gmu.jw.chaoxing.com.evil.test/admin/course/table")
            .forEach { assertFalse(it, school.allowsExtraction(it)) }
    }

    @Test fun exactHostPolicyRejectsLookalikesCredentialsAndCleartext() {
        val school = SchoolCatalog.find("xust")!!
        assertTrue(school.allowsExtraction("https://jwsso.xust.edu.cn/courses"))
        assertTrue(school.allowsExtraction("https://jwportal.xust.edu.cn:443/courses"))
        listOf(
            "http://jwportal.xust.edu.cn/courses",
            "https://jwportal.xust.edu.cn.evil.test/courses",
            "https://evil.test/?url=https://jwportal.xust.edu.cn",
            "https://user:secret@jwportal.xust.edu.cn/courses",
            "https://jwportal.xust.edu.cn:8443/courses",
            "file:///jwportal.xust.edu.cn", "javascript:alert(1)", "https://jwportal.xust.edu.cn./"
        ).forEach { assertFalse(it, school.allowsExtraction(it)) }
        assertFalse(school.allowsExtraction(null))
    }

    @Test fun chaoxingAuthenticationDoesNotGrantCourseAccess() {
        val school = SchoolCatalog.find("gmu")!!
        assertEquals(3, school.loginMethods.size)
        assertEquals(ChaoxingGmuLogin.ENTRY_URL, school.loginMethods.single { it.label == "学校教务账号登录" }.url)
        assertTrue(school.allowsNavigation("https://i.chaoxing.com/base?t=1730551800753"))
        assertFalse(school.allowsExtraction("https://i.chaoxing.com/base?t=1730551800753"))
        assertFalse(school.allowsExtraction(school.loginUrl))
        assertFalse(school.allowsExtraction(ChaoxingGmuLogin.ENTRY_URL))
        assertFalse(school.allowsExtraction("https://gmu.jw.chaoxing.com/admin/"))
        assertFalse(school.allowsExtraction("https://gmu.jw.chaoxing.com/admin;jsessionid=test"))
        assertFalse(school.allowsExtraction("https://gmu.jw.chaoxing.com/admin/;jsessionid=test"))
        assertTrue(school.allowsExtraction("https://gmu.jw.chaoxing.com/admin/course/table"))
        school.loginMethods.forEach { assertTrue(school.allowsNavigation(it.url)) }
        assertTrue(school.allowsNavigation("https://passport2.chaoxing.com:443/cloudscanlogin"))
        assertTrue(school.allowsNavigation("https://GMU.JW.CHAOXING.COM/admin/login"))
        listOf(null, "https://passport2.chaoxing.com.evil.test/", "https://other.jw.chaoxing.com/",
            "http://i.chaoxing.com/base", "https://i.chaoxing.com.evil.test/base", "https://other.chaoxing.com/base",
            "https://user:secret@gmu.jw.chaoxing.com/", "https://gmu.jw.chaoxing.com:8443/",
            "https://gmu.jw.chaoxing.com./", "http://gmu.jw.chaoxing.com/", "javascript:alert(1)",
            "file:///sdcard/course.html", "https://evil.test/?url=https://gmu.jw.chaoxing.com")
            .forEach { assertFalse(it, school.allowsNavigation(it)); assertFalse(it, school.allowsExtraction(it)) }
        listOf("/admin/login?error=1", "/admin/login/", "/admin/login;session=test", "/admin/%6cogin",
            "/admin/course/../login", "/admin/scanLogin", "/admin/forgetpass/index")
            .forEach { assertFalse(it, school.allowsExtraction("https://gmu.jw.chaoxing.com$it")) }
        assertFalse(school.allowsExtraction(ChaoxingGmuLogin.SCAN_URL))
        val callback = java.net.URLDecoder.decode(java.net.URI(ChaoxingGmuLogin.SCAN_URL).rawQuery
            .substringAfter("pcrefer=").substringBefore('&'), "UTF-8")
        assertEquals("https://gmu.jw.chaoxing.com/admin/scanLogin", callback)
        assertTrue(school.allowsNavigation(callback))
    }

    @Test fun sourceListDoesNotClaimUnverifiedSchoolsAreCompatible() {
        assertEquals(11, SchoolCatalog.schools.size)
        assertEquals(11, SchoolCatalog.schools.map { it.id }.toSet().size)
        assertTrue(SchoolCatalog.schools.all { it.evidenceUrls.isNotEmpty() })
        assertEquals(SchoolOnlineStatus.ONLINE_IMPLEMENTED, SchoolCatalog.find("nwpu")!!.onlineStatus)
        assertTrue(SchoolCatalog.find("xust")!!.externalOnly)
        assertEquals(setOf("nwpu", "gmu", "shupl", "pku", "ecust", "cdmc", "lnu", "ncepu"),
            SchoolCatalog.schools.filter { it.fileStatus == SchoolFileStatus.SAMPLE_VERIFIED }.map { it.id }.toSet())
        assertEquals(SchoolFileStatus.UNVERIFIED, SchoolCatalog.find("xust")!!.fileStatus)
    }

    @Test fun wduOfficialEntryDoesNotGrantPortalOrUnprovenCourseReads() {
        val school = requireNotNull(SchoolCatalog.find("wdu"))
        assertEquals("武汉东湖学院", school.name)
        assertEquals(WduLogin.PORTAL_URL, school.loginUrl)
        assertEquals(SchoolOnlineStatus.DOM_UNVERIFIED, school.onlineStatus)
        assertEquals(SchoolFileStatus.UNVERIFIED, school.fileStatus)
        school.loginMethods.forEach { assertTrue(school.allowsNavigation(it.url)) }
        assertTrue(school.allowsNavigation("https://zfjw.wdu.edu.cn/jwglxt/xtgl/index_initMenu.html"))
        listOf(school.loginUrl, "https://cas.wdu.edu.cn/cas/login", "https://zfjw.wdu.edu.cn/jwglxt/kbcx/table")
            .forEach { assertFalse(it, school.allowsTimetableRead(it)) }
        assertFalse(school.allowsNavigation("http://zfjw.wdu.edu.cn/jwglxt/ticketlogin"))
        assertFalse(school.allowsNavigation("https://portal.wdu.edu.cn.evil.test/"))
    }
}
