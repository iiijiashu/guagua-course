package com.example.npucourse.data.cainiao

import android.webkit.CookieManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CainiaoCookieResetTest {
    @Test fun clearsTaobaoDomainSessionWithoutClearingCampusCookie() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = CainiaoRepository(context)
        val cookies = CookieManager.getInstance()
        val taobao = "https://login.m.taobao.com/"
        val campus = "https://parcel-test.nwpu.edu.cn/"
        assumeTrue(CainiaoMtopClient.COOKIE_HOSTS.all { cookies.getCookie(it).isNullOrEmpty() })
        try {
            cookies.setCookie(taobao, "unb=12345678; Domain=.taobao.com; Path=/; Secure")
            cookies.setCookie(campus, "parcel_fixture=1; Path=/; Secure")
            cookies.flush()
            assertTrue(repository.hasSession())
            repository.logout()
            assertFalse(repository.hasSession())
            assertTrue(cookies.getCookie(taobao).orEmpty().contains("unb=").not())
            assertTrue(cookies.getCookie(campus).orEmpty().contains("parcel_fixture=1"))
        } finally {
            cookies.setCookie(taobao, "unb=; Domain=.taobao.com; Path=/; Max-Age=0")
            cookies.setCookie(campus, "parcel_fixture=; Path=/; Max-Age=0")
            cookies.flush()
        }
    }
}
