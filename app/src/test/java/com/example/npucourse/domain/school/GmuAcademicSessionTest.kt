package com.example.npucourse.domain.school

import com.example.npucourse.domain.school.GmuAcademicSession.Action
import com.example.npucourse.domain.school.GmuAcademicSession.Destination
import org.junit.Assert.*
import org.junit.Test

class GmuAcademicSessionTest {
    @Test fun `Learning Pass login then official card then timetable needs no school password`() {
        val flow = GmuAcademicSession()
        assertEquals(Action.AwaitLogin, flow.start(Destination.TIMETABLE, ChaoxingAccountLogin.ENTRY_URL))
        assertEquals(Action.FollowAccountCard, flow.onPageFinished("https://i.chaoxing.com/base"))
        assertEquals(Action.None, flow.onPageFinished("https://i.chaoxing.com/base"))
        assertEquals(Action.None, flow.onPageFinished("https://gmu.jw.chaoxing.com/admin/scanLogin?s=synthetic"))
        assertEquals(Action.Navigate(ChaoxingGmuLogin.TIMETABLE_URL), flow.onPageFinished("https://gmu.jw.chaoxing.com/frontend/views/student/xkPage/index.html"))
        assertEquals(Action.Complete, flow.onPageFinished(ChaoxingGmuLogin.TIMETABLE_URL))
        assertFalse(flow.active)
    }

    @Test fun `expired academic session returns to Learning Pass and performs one handoff`() {
        val flow = GmuAcademicSession()
        assertEquals(Action.Navigate(ChaoxingGmuLogin.TIMETABLE_URL), flow.start(Destination.TIMETABLE, ChaoxingGmuLogin.TIMETABLE_URL))
        assertEquals(Action.Navigate(ChaoxingAccountLogin.ENTRY_URL), flow.onPageFinished("https://gmu.jw.chaoxing.com/admin/login"))
        assertEquals(Action.FollowAccountCard, flow.onPageFinished("https://i.chaoxing.com/base"))
        assertEquals(Action.Failed, flow.onPageFinished("https://gmu.jw.chaoxing.com/admin/login"))
        assertEquals(Action.None, flow.onPageFinished("https://i.chaoxing.com/base"))
    }

    @Test fun `click from school account login starts Learning Pass instead of reusing wrong password form`() {
        val flow = GmuAcademicSession()
        assertEquals(Action.Navigate(ChaoxingAccountLogin.ENTRY_URL), flow.start(Destination.TIMETABLE, "https://gmu.jw.chaoxing.com/admin/login"))
    }

    @Test fun `explicit cancellation prevents later login completion from changing pages`() {
        val flow = GmuAcademicSession()
        flow.start(Destination.TIMETABLE, ChaoxingAccountLogin.ENTRY_URL)
        flow.cancel()
        assertEquals(Action.None, flow.onPageFinished("https://i.chaoxing.com/base"))
        assertFalse(flow.active)
    }

    @Test fun `home request also follows official account card and accepts selection portal`() {
        val flow = GmuAcademicSession()
        assertEquals(Action.FollowAccountCard, flow.start(Destination.HOME, "https://i.chaoxing.com/base"))
        assertEquals(Action.Complete, flow.onPageFinished("https://gmu.jw.chaoxing.com/frontend/views/student/xkPage/index.html"))
    }

    @Test fun `untrusted redirect stops pending account handoff`() {
        val flow = GmuAcademicSession()
        flow.start(Destination.TIMETABLE, ChaoxingAccountLogin.ENTRY_URL)
        assertEquals(Action.Failed, flow.onPageFinished("https://i.chaoxing.com.evil.test/base"))
        assertFalse(flow.active)
    }

    @Test fun `unavailable timetable redirected to portal never loops`() {
        val flow = GmuAcademicSession()
        flow.start(Destination.TIMETABLE, ChaoxingGmuLogin.TIMETABLE_URL)
        val action = flow.onPageFinished("https://gmu.jw.chaoxing.com/admin")
        assertFalse(action is Action.Navigate)
        assertFalse(flow.active)
        assertEquals(Action.None, flow.onPageFinished("https://gmu.jw.chaoxing.com/admin"))
    }

    @Test fun `recovered school session may request timetable again exactly once`() {
        val flow = GmuAcademicSession()
        flow.start(Destination.TIMETABLE, ChaoxingGmuLogin.TIMETABLE_URL)
        flow.onPageFinished("https://gmu.jw.chaoxing.com/admin/login")
        flow.onPageFinished("https://i.chaoxing.com/base")
        assertEquals(Action.Navigate(ChaoxingGmuLogin.TIMETABLE_URL), flow.onPageFinished("https://gmu.jw.chaoxing.com/frontend/views/student/xkPage/index.html"))
        assertFalse(flow.onPageFinished("https://gmu.jw.chaoxing.com/admin") is Action.Navigate)
        assertFalse(flow.active)
    }
}
