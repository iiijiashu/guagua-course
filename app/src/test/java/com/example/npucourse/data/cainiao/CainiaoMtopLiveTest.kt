package com.example.npucourse.data.cainiao

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Optional live check of the **real** client (mtop signing, `_m_h5_tk` bootstrap, parsing)
 * against `acs.m.taobao.com`.
 *
 * Skipped unless `CAINIAO_COOKIE_FILE` points at a `name=value`-per-line taobao cookie
 * export, so an ordinary `./gradlew test` never touches the network or needs credentials.
 */
class CainiaoMtopLiveTest {

    @Test
    fun `fetches the real parcel list`() = runBlocking {
        val path = System.getenv("CAINIAO_COOKIE_FILE")
        assumeTrue("CAINIAO_COOKIE_FILE not set", !path.isNullOrBlank())
        val file = File(path!!)
        assumeTrue("cookie file not found: $path", file.isFile)
        val jar = file.readLines()
            .map { it.trim() }
            .filter { it.contains('=') }
            .joinToString("; ")

        val store = MemoryTokenStore()
        val client = CainiaoMtopClient(
            cookies = FixedCookieSource(jar),
            userAgent = { ANDROID_UA },
            store = store,
            log = { println(it) }
        )

        client.call("mtop.user.getUserSimple", JSONObject().put("client", "H5"))
        assertFalse("bootstrap should have captured _m_h5_tk", store.h5Token.isNullOrEmpty())
        println("_m_h5_tk captured: yes (length ${store.h5Token?.length})")

        val data = client.call(
            "mtop.cainiao.lpc.packageservice.xiniao.querypacklist",
            JSONObject().put("staId", "").put("day", 30).put("needAuthControl", true)
        ).data
        assertTrue("response has no data object", data != null)
        val parcels = CainiaoParcelParser.parse(data!!)
        println("parsed ${parcels.size} parcels")
        parcels.forEach {
            println("  mailNo=${it.mailNo.masked()} code=${it.pickupCode.masked()} station=${it.stationName.masked()} ${it.statusText}")
        }
        assertTrue("parcel list is empty", parcels.isNotEmpty())
        assertTrue("no 取件码 parsed", parcels.any { !it.pickupCode.isNullOrBlank() })
    }

    private class FixedCookieSource(private val jar: String) : CainiaoCookieSource {
        override suspend fun cookie(host: String): String = jar
        override suspend fun expire(hosts: List<String>, names: List<String>) = Unit
    }

    private class MemoryTokenStore : CainiaoTokenStore {
        override var h5Token: String? = null
        override var h5TokenEnc: String? = null
        override var account: CainiaoAccount? = null
        override fun clear() {
            h5Token = null
            h5TokenEnc = null
            account = null
        }
    }

    private companion object {
        const val ANDROID_UA =
            "Mozilla/5.0 (Linux; Android 14; wv) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Version/4.0 Chrome/130.0.0.0 Mobile Safari/537.36"
    }

    private fun String?.masked(): String = when {
        this == null -> "null"
        isEmpty() -> "empty"
        else -> "<${length} chars>"
    }
}
