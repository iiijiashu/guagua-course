package com.example.npucourse

import com.example.npucourse.data.auth.SportsSession
import com.example.npucourse.data.repository.*
import com.example.npucourse.domain.sports.*
import java.net.SocketTimeoutException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SportsAttendanceRepositoryTest {
    private val course = SportsCourse("item A", "plan B", "体育", "教师")
    private val account = SportsSession("test-token", "test-uid")

    @Test fun readTransportRestrictsOriginAndPreservesEncodedQueryAndHeaders() = runBlocking {
        var disconnected = false
        val reply = sportsRequest("api/l/v6/kaoqin/getset", mapOf("itemsId" to "one &", "planId" to "two"), account.token) { url ->
            assertEquals("https://kwxl.nwpu.edu.cn/cgapp-server/api/l/v6/kaoqin/getset?itemsId=one+%26&planId=two", url.toString())
            object : java.net.HttpURLConnection(url) {
                override fun connect() = Unit
                override fun disconnect() { disconnected = true }
                override fun usingProxy() = false
                override fun getResponseCode(): Int {
                    assertEquals("GET", requestMethod)
                    assertFalse(instanceFollowRedirects)
                    assertEquals("okhttp/3.12.1", getRequestProperty("User-Agent"))
                    assertEquals(account.token, getRequestProperty("cgAuthorization"))
                    return 302
                }
            }
        }
        assertEquals(302, reply.status)
        assertTrue(disconnected)
    }

    @Test fun sendsBothCourseKeysAndOnlyUsesSessionUidForMyRecords() = runBlocking {
        val calls = mutableListOf<Pair<String, Map<String,String>>>()
        val repo = SportsAttendanceRepository({ account }, { path, fields, token ->
            assertEquals(account.token, token)
            calls.add(path to fields)
            SportsReply(200, if (path.endsWith("getset")) """{"code":200,"data":{}}""" else """{"code":200,"data":[]}""")
        })
        repo.settings(course)
        repo.positions(course)
        repo.myRecords(course)
        val keys = mapOf("itemsId" to "item A", "planId" to "plan B")
        assertEquals(listOf("api/l/v6/kaoqin/getset" to keys, "api/l/v6/kaoqin/position" to keys,
            "api/l/v6/kaoqin/my" to (keys + ("uid" to "test-uid"))), calls)
    }

    @Test fun transientReadTimesOutAfterThreeAttempts() {
        var attempts = 0
        val waits = mutableListOf<Long>()
        val repo = SportsAttendanceRepository({ account }, { _, _, _ -> attempts++; throw SocketTimeoutException() },
            { waits.add(it) })
        assertThrows(SocketTimeoutException::class.java) { runBlocking { repo.settings(course) } }
        assertEquals(3, attempts)
        assertEquals(listOf(300L,600L), waits)
    }

    @Test fun rejectsRedirectBusinessFailureAndExpiredSessionWithoutRetry() {
        for (reply in listOf(SportsReply(302, ""), SportsReply(200,"""{"code":403}"""), SportsReply(200,"""{"code":2001}"""))) {
            var attempts = 0
            val repo = SportsAttendanceRepository({ account }, { _, _, _ -> attempts++; reply })
            assertThrows(IllegalStateException::class.java) { runBlocking { repo.positions(course) } }
            assertEquals(1, attempts)
        }
    }
    @Test fun loginRequiresUidFromServerAndNeverRetriesTimeout() {
        var calls = 0
        val repo = SportsAttendanceRepository({ null }, { _, _, _ -> calls++; throw SocketTimeoutException() })
        assertThrows(SocketTimeoutException::class.java) { runBlocking { repo.login("user","test","","") } }
        assertEquals(1, calls)
        val noUid = SportsAttendanceRepository({ null }, { _, _, _ ->
            SportsReply(200, """{"code":200,"data":{"info":{"sports_id":"run-id","token":"a.b.c"}}}""")
        })
        assertThrows(SportsDataError::class.java) { runBlocking { noUid.login("user","test","","") } }
    }
}
