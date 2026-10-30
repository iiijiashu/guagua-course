package com.example.npucourse.data.cainiao

import android.webkit.CookieManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-level check of the 菜鸟 pipeline: WebView `CookieManager` -> real `HttpURLConnection`
 * -> mtop signing -> parcel parsing, using the production [CainiaoRepository].
 *
 * Skipped unless a taobao cookie export is readable at [COOKIE_FILE], e.g.
 * ```
 * adb push cookie_kv.txt /data/local/tmp/cainiao_cookie_kv.txt
 * adb shell chmod 644 /data/local/tmp/cainiao_cookie_kv.txt
 * ./gradlew :app:connectedDebugAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.class=com.example.npucourse.data.cainiao.CainiaoDeviceLiveTest
 * ```
 * The file is a `name=value`-per-line export; it is never committed and the test is a no-op
 * without it, so the normal build stays offline and credential-free.
 */
@RunWith(AndroidJUnit4::class)
class CainiaoDeviceLiveTest {

    @Test
    fun parcels_are_fetched_from_the_device_cookie_jar() = runBlocking {
        val file = File(COOKIE_FILE)
        assumeTrue("no cookie export at $COOKIE_FILE", file.canRead())

        val jar = file.readLines().map { it.trim() }.filter { it.contains('=') }
        assumeTrue("cookie export is empty", jar.isNotEmpty())

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val manager = CookieManager.getInstance()
            manager.setAcceptCookie(true)
            jar.forEach { entry ->
                COOKIE_HOSTS.forEach { host -> manager.setCookie(host, entry) }
            }
            manager.flush()
        }

        val context = instrumentation.targetContext
        val repository = CainiaoRepository(context)
        assertTrue("no taobao session visible to the app", repository.hasSession())

        val account = repository.account()
        println("device account nick=${account.nick.masked()} userId=${account.userId.masked()}")

        val parcels = repository.parcels()
        println("device parcels=${parcels.size}")
        parcels.take(5).forEach {
            // Values are shape-masked: real nick, id, mail no, pickup code and station
            // never reach instrumentation output; the asserts below do the validation.
            println("  mailNo=${it.mailNo.masked()} code=${it.pickupCode.masked()} station=${it.stationName.masked()} ${it.statusText}")
        }
        assertTrue("parcel list is empty", parcels.isNotEmpty())
        assertTrue("no 取件码 parsed", parcels.any { !it.pickupCode.isNullOrBlank() })
    }

    private companion object {
        const val COOKIE_FILE = "/data/local/tmp/cainiao_cookie_kv.txt"
        val COOKIE_HOSTS = listOf("https://acs.m.taobao.com/", "https://page.cainiao.com/")
    }

    private fun String?.masked(): String = when {
        this == null -> "null"
        isEmpty() -> "empty"
        else -> "<${length} chars>"
    }
}
