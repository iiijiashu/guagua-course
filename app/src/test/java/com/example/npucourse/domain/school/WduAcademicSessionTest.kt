package com.example.npucourse.domain.school

import org.junit.Assert.*
import org.junit.Test

class WduAcademicSessionTest {
    @Test fun onlyTheObservedOfficialHandoffChainUpgradesToHttpsBeforeNavigation() {
        for (path in listOf("/sso/ddlogin", "/jwglxt/ticketlogin", "/jwglxt/xtgl/login_slogin.html", "/jwglxt/xtgl/index_initMenu.html")) {
            val input = "http://zfjw.wdu.edu.cn$path?ticket=synthetic%2Bonly%3D"
            assertEquals("https://zfjw.wdu.edu.cn$path?ticket=synthetic%2Bonly%3D", WduLogin.secureAcademicRedirect(input))
            assertFalse(WduLogin.isOfficialNavigation(input))
        }
        listOf(null, "https://zfjw.wdu.edu.cn/sso/ddlogin", "http://zfjw.wdu.edu.cn/other",
            "http://zfjw.wdu.edu.cn.evil.test/sso/ddlogin", "http://user:password@zfjw.wdu.edu.cn/sso/ddlogin",
            "http://zfjw.wdu.edu.cn:8080/sso/ddlogin", "http://zfjw.wdu.edu.cn/sso/ddlogin#unexpected",
            "http://zfjw.wdu.edu.cn/sso/%64dlogin", "http://other.wdu.edu.cn/sso/ddlogin")
            .forEach { assertNull(it, WduLogin.secureAcademicRedirect(it)) }
    }

    @Test fun officialNavigationRequiresAnEncryptedBoundaryMatchedSchoolHost() {
        val session = WduAcademicSession()
        listOf("https://wdu.edu.cn/", "https://portal.wdu.edu.cn/main.html#/Tourist",
            "https://CAS.WDU.EDU.CN:443/cas/login", "https://authx-service.wdu.edu.cn/find-pwd")
            .forEach { assertTrue(it, session.allowsNavigation(it)) }
        listOf(null, "http://zfjw.wdu.edu.cn/jwglxt/ticketlogin", "https://portal.wdu.edu.cn.evil.test/",
            "https://evilwdu.edu.cn/", "https://wdu.edu.cn./", "https://user:password@cas.wdu.edu.cn/cas/login",
            "https://cas.wdu.edu.cn:8443/cas/login", "javascript:alert(1)", "file:///sdcard/courses.html",
            "https://unrelated.vendor.test/courses")
            .forEach { assertFalse(it, session.allowsNavigation(it)); assertFalse(it, session.allowsTimetableRead(it)) }
    }

    @Test fun aPortalLoginCannotReadDataUntilTheOfficialAcademicCardProducesItsOrigin() {
        val session = WduAcademicSession()
        assertFalse(session.allowsTimetableRead("https://zfjw.wdu.edu.cn/jwglxt/xtgl/index_initMenu.html"))
        assertFalse(session.bindPortalTarget("https://cas.wdu.edu.cn/cas/login", "https://academic.vendor.test"))
        assertFalse(session.bindPortalTarget("https://portal.wdu.edu.cn/main.html", "http://academic.vendor.test"))
        assertFalse(session.bindPortalTarget("https://portal.wdu.edu.cn/main.html", "https://user:secret@academic.vendor.test"))
        assertFalse(session.bindPortalTarget("https://portal.wdu.edu.cn/main.html", "https://portal.wdu.edu.cn"))
        assertFalse(session.bindPortalTarget("https://portal.wdu.edu.cn/main.html", "https://cas.wdu.edu.cn"))
        assertTrue(session.bindPortalTarget("https://portal.wdu.edu.cn/main.html", "https://academic.vendor.test"))
        assertTrue(session.allowsNavigation("https://academic.vendor.test:443/timetable?term=1"))
        assertTrue(session.allowsTimetableRead("https://academic.vendor.test/timetable"))
        assertFalse(session.allowsTimetableRead("https://other.vendor.test/timetable"))
        assertFalse(session.allowsTimetableRead("https://academic.vendor.test.evil.test/timetable"))
        assertFalse(session.allowsTimetableRead("https://academic.vendor.test/login"))
        assertFalse(session.allowsTimetableRead("https://portal.wdu.edu.cn/main.html"))
        assertFalse(session.allowsTimetableRead("https://cas.wdu.edu.cn/cas/login"))
    }

    @Test fun academicRequestWaitsForOfficialLoginAndFollowsOnePortalCardPerPage() {
        val session = WduAcademicSession()
        assertEquals(WduAcademicSession.Action.Navigate(WduLogin.PORTAL_URL), session.start(null))
        assertEquals(WduAcademicSession.Action.AwaitLogin, session.onPageFinished("https://cas.wdu.edu.cn/cas/login?service=x"))
        assertEquals(WduAcademicSession.Action.FollowPortalCard, session.onPageFinished(WduLogin.PORTAL_URL))
        assertEquals(WduAcademicSession.Action.None, session.onPageFinished(WduLogin.PORTAL_URL))
        assertTrue(session.bindPortalTarget(WduLogin.PORTAL_URL, "https://zfjw.wdu.edu.cn"))
        assertEquals(WduAcademicSession.Action.Complete,
            session.onPageFinished("https://zfjw.wdu.edu.cn/jwglxt/xtgl/index_initMenu.html"))
        assertFalse(session.active)
        assertTrue(session.allowsTimetableRead("https://zfjw.wdu.edu.cn/jwglxt/kbcx/table"))
    }

    @Test fun freshAuthenticationAndDisposalRemoveThePreviousAccountTrust() {
        val session = WduAcademicSession()
        assertTrue(session.bindPortalTarget(WduLogin.PORTAL_URL, "https://academic.vendor.test"))
        session.start("https://cas.wdu.edu.cn/cas/login")
        assertFalse(session.allowsTimetableRead("https://academic.vendor.test/timetable"))
        assertTrue(session.bindPortalTarget(WduLogin.PORTAL_URL, "https://academic.vendor.test"))
        session.clear()
        assertFalse(session.allowsNavigation("https://academic.vendor.test/timetable"))
    }
}
