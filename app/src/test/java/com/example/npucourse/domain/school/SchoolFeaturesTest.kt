package com.example.npucourse.domain.school

import org.junit.Assert.*
import org.junit.Test

class SchoolFeaturesTest {
    @Test fun `GMU selection page is navigation only and desktop view preserves browser version`() {
        val school = requireNotNull(SchoolCatalog.find("gmu"))
        assertFalse(school.allowsTimetableRead("https://gmu.jw.chaoxing.com/frontend/views/student/xkPage/mobile/index.html"))
        val mobile = "Mozilla/5.0 (Linux; Android 15; Test Build/TEST; wv) AppleWebKit/537.36 Version/4.0 Chrome/149.0.0.0 Mobile Safari/537.36"
        val desktop = ChaoxingGmuLogin.userAgentFor("https://gmu.jw.chaoxing.com/admin", mobile)
        assertFalse(desktop.contains("Android"))
        assertFalse(desktop.contains("Mobile"))
        assertTrue(desktop.contains("Chrome/149.0.0.0"))
        assertEquals(mobile, ChaoxingGmuLogin.userAgentFor("https://passport2.chaoxing.com/login", mobile))
        assertEquals(mobile, ChaoxingGmuLogin.userAgentFor("https://gmu.jw.chaoxing.com.evil.test/admin", mobile))
    }
    @Test fun `only NWPU enables its official campus services`() {
        val nwpu = SchoolFeatures.forSchool("nwpu")
        assertTrue(nwpu.officialClassrooms && nwpu.officialExams && nwpu.campusLife)
        assertTrue(nwpu.nwpuServices)
        for (id in SchoolCatalog.schools.map { it.id }.filter { it != "nwpu" } + listOf("custom", "unknown", "NWPU", "", null)) {
            val features = SchoolFeatures.forSchool(id)
            assertFalse("classrooms for $id", features.officialClassrooms)
            assertFalse("exams for $id", features.officialExams)
            assertFalse("campus services for $id", features.campusLife)
            assertFalse("nwpu services for $id", features.nwpuServices)
        }
    }

    @Test fun `online import is enabled only for an implemented embedded reader`() {
        assertTrue(SchoolFeatures.forSchool("gmu").academicBrowser)
        assertTrue(SchoolFeatures.forSchool("nwpu").academicBrowser)
        assertTrue(SchoolFeatures.forSchool("wdu").academicBrowser)
        for (id in listOf("xust", "pku", "lnu", "custom", null)) {
            assertFalse(SchoolFeatures.forSchool(id).academicBrowser)
        }
    }

    @Test fun `portal menu lookup does not permit account or foreign page extraction`() {
        val school = requireNotNull(SchoolCatalog.find("gmu"))
        assertTrue(school.allowsTimetableNavigation("https://gmu.jw.chaoxing.com/admin?loginType=1"))
        assertFalse(school.allowsExtraction("https://gmu.jw.chaoxing.com/admin?loginType=1"))
        assertTrue(school.allowsTimetableRead("https://gmu.jw.chaoxing.com/admin?sfjrxk=1"))
        assertFalse(school.allowsTimetableRead("https://gmu.jw.chaoxing.com/admin/login"))
        assertFalse(school.allowsTimetableRead("https://gmu.jw.chaoxing.com/admin/casLogin"))
        assertFalse(school.allowsTimetableRead("https://passport2.chaoxing.com/login"))
        assertFalse(school.allowsTimetableNavigation("https://passport2.chaoxing.com/login"))
        assertFalse(school.allowsTimetableNavigation("https://gmu.jw.chaoxing.com.evil.test/admin"))
        assertFalse(school.allowsTimetableNavigation("http://gmu.jw.chaoxing.com/admin"))
        assertFalse(school.allowsTimetableNavigation("https://gmu.jw.chaoxing.com:8443/admin"))
    }
}
