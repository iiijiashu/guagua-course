package com.example.npucourse.data.cainiao

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebSettings
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Signals that the stored 淘宝 session is missing or no longer accepted by mtop. */
class CainiaoAuthException(message: String) : IllegalStateException(message)

/** Signals that mtop rejected the call itself (unknown api, bad params, ...). */
class CainiaoApiException(val ret: List<String>, message: String) : IllegalStateException(message)

internal class CainiaoResponse(val ret: List<String>, val data: JSONObject?) {
    val ok: Boolean get() = ret.any { it.startsWith("SUCCESS") }
}

/** Where the `_m_h5_tk` token and the cached account live. */
internal interface CainiaoTokenStore {
    var h5Token: String?
    var h5TokenEnc: String?
    var account: CainiaoAccount?
    fun clear()
}

/** Cookie jar seam: WebView on device, a fixed string in JVM tests. */
internal interface CainiaoCookieSource {
    suspend fun cookie(host: String): String?
    suspend fun expire(hosts: List<String>, names: List<String>)
}

/**
 * Pure mtop transport, with every Android dependency injected so the very same code can be
 * exercised from a JVM test against the live endpoint.
 *
 * 菜鸟's own app reaches these APIs through the signature-guarded native channel, but the
 * same APIs are also exposed on the **H5 entrance**, where the only credentials are the
 * ordinary taobao.com login cookies plus the `_m_h5_tk` anti-CSRF token derived from them.
 * No APK signature and no SecurityGuard is involved.
 *
 * Signing scheme (identical to `g.alicdn.com/mtb/lib-mtop`):
 *     sign = md5(token + "&" + t + "&" + appKey + "&" + data)
 * where `token` is the part of the `_m_h5_tk` cookie before its first "_". The first call
 * of a session answers `FAIL_SYS_TOKEN_EMPTY` and hands out `_m_h5_tk` via `Set-Cookie`;
 * the retried call then succeeds.
 */
internal class CainiaoMtopClient(
    private val cookies: CainiaoCookieSource,
    private val userAgent: suspend () -> String,
    private val store: CainiaoTokenStore,
    private val log: (String) -> Unit = {}
) {

    /** nickname + numeric user id of the bound account (cached in [store]). */
    suspend fun account(): CainiaoAccount {
        store.account?.let { return it }
        val data = call("mtop.user.getUserSimple", JSONObject().put("client", "H5")).data
        val account = CainiaoAccount(
            nick = data.firstString("nick", "userNick"),
            userId = data.firstString("userNumId", "userId")
                ?: cookies.cookie(API_ORIGIN)?.let { UNB.find(it)?.groupValues?.get(1) }
        )
        if (account.nick != null || account.userId != null) store.account = account
        return account
    }

    suspend fun call(api: String, data: JSONObject, version: String = "1.0"): CainiaoResponse {
        var last: List<String> = emptyList()
        for (attempt in 0 until MAX_ATTEMPTS) {
            val jar = cookies.cookie(API_ORIGIN)
            if (jar.isNullOrBlank()) throw CainiaoAuthException("尚未绑定淘宝账号")
            val token = store.h5Token ?: TOKEN_IN_COOKIES.find(jar)?.groupValues?.get(1) ?: ""
            val dataJson = data.toString()
            val t = System.currentTimeMillis().toString()
            val sign = md5("${token.substringBefore('_')}&$t&$APP_KEY&$dataJson")
            val query = linkedMapOf(
                "jsv" to JSV,
                "appKey" to APP_KEY,
                "t" to t,
                "sign" to sign,
                "api" to api,
                "v" to version,
                "type" to "originaljson",
                "dataType" to "json",
                "data" to dataJson,
                "ecode" to "1",
                "method" to "GET",
                "timeout" to "10000"
            ).entries.joinToString("&") { enc(it.key) + "=" + enc(it.value) }
            val raw = request("$ENDPOINT/h5/$api/$version/?$query", withToken(jar, token))
            val ret = parseRet(raw)
            last = ret
            // Only the api name and the mtop ret line are logged; cookies and tokens never are.
            log("$api (attempt ${attempt + 1}) -> $ret")
            if (ret.any { it.startsWith("SUCCESS") }) return CainiaoResponse(ret, parseData(raw))
            val tokenProblem = ret.any { line -> TOKEN_ERRORS.any { line.contains(it) } }
            if (!tokenProblem || attempt == MAX_ATTEMPTS - 1) break
            // The failed attempt handed us a fresh _m_h5_tk; loop once more with it.
        }
        if (last.any { line -> AUTH_ERRORS.any { code -> line.substringBefore("::") == code } }) {
            throw CainiaoAuthException("淘宝登录已过期，请重新绑定")
        }
        throw CainiaoApiException(last, describe(last))
    }

    suspend fun hasSession(): Boolean = cookies.cookie(API_ORIGIN)?.let(UNB::containsMatchIn) == true

    /** Drops the 淘宝 cookies used here without touching the 教务/电费 web sessions. */
    suspend fun logout() {
        store.clear()
        val names = COOKIE_HOSTS.flatMap { host ->
            (cookies.cookie(host) ?: "").split(';')
                .mapNotNull { it.substringBefore('=').trim().takeIf(String::isNotEmpty) }
        }.distinct()
        if (names.isNotEmpty()) cookies.expire(COOKIE_HOSTS, names)
    }

    // region transport

    /** The signature is validated against the `_m_h5_tk` cookie, so it must be sent too. */
    private fun withToken(jar: String, token: String): String {
        if (token.isEmpty() || TOKEN_IN_COOKIES.find(jar)?.groupValues?.get(1) == token) return jar
        val cookiesWithoutOldToken = jar.split(';').map(String::trim).filterNot {
            it.startsWith("_m_h5_tk=") || it.startsWith("_m_h5_tk_enc=")
        }
        return (cookiesWithoutOldToken + "_m_h5_tk=$token" +
            listOfNotNull(store.h5TokenEnc?.takeIf(String::isNotBlank)?.let { "_m_h5_tk_enc=$it" }))
            .joinToString("; ")
    }

    private suspend fun request(url: String, jar: String): String = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.requestMethod = "GET"
            connection.setRequestProperty("Cookie", jar)
            connection.setRequestProperty("Referer", REFERER)
            connection.setRequestProperty("Origin", CAINIAO_ORIGIN)
            connection.setRequestProperty("User-Agent", userAgent())
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
            val code = connection.responseCode
            absorbTokens(connection)
            log("HTTP $code ${url.substringBefore('?').substringAfter("/h5/").substringBefore('/')}")
            if (code !in 200..299) throw CainiaoApiException(listOf("HTTP $code"), "菜鸟服务返回 HTTP $code")
            val bytes = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val count = input.read(chunk)
                    if (count < 0) break
                    require(output.size() + count <= 4_000_000) { "菜鸟响应超过安全上限" }
                    output.write(chunk, 0, count)
                }
                output.toByteArray()
            }
            bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    /** `_m_h5_tk` / `_m_h5_tk_enc` arrive as Set-Cookie; HttpURLConnection may merge them. */
    private fun absorbTokens(connection: HttpURLConnection) {
        val joined = connection.headerFields.entries
            .filter { it.key?.equals("Set-Cookie", true) == true }
            .flatMap { it.value.orEmpty() }
            .joinToString("; ")
        if (joined.isEmpty()) return
        H5_TOKEN.find(joined)?.let { store.h5Token = it.groupValues[1] }
        H5_TOKEN_ENC.find(joined)?.let { store.h5TokenEnc = it.groupValues[1] }
    }

    // endregion

    private fun parseRet(raw: String): List<String> {
        val root = runCatching { JSONObject(raw) }.getOrElse {
            throw CainiaoApiException(listOf("INVALID_JSON"), "菜鸟服务返回了无法解析的内容")
        }
        val ret = root.optJSONArray("ret") ?: JSONArray().put(root.optString("ret"))
        return (0 until ret.length()).map { ret.optString(it) }
    }

    private fun parseData(raw: String): JSONObject? = runCatching {
        when (val payload = JSONObject(raw).opt("data")) {
            is JSONObject -> payload
            is String -> JSONObject(payload)
            else -> null
        }
    }.getOrNull()

    private fun describe(ret: List<String>): String = when {
        ret.any { line -> TOKEN_ERRORS.any(line::contains) } ->
            "菜鸟会话初始化失败，请重试"
        ret.any { it.contains("NOT_FOUNDED") } -> "菜鸟接口不可用"
        else -> ret.joinToString("; ").ifBlank { "菜鸟服务请求失败" }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun md5(value: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8))
        return buildString(32) { digest.forEach { append(String.format(Locale.US, "%02x", it)) } }
    }

    private fun JSONObject?.firstString(vararg keys: String): String? {
        if (this == null) return null
        for (key in keys) {
            val value = optString(key)
            if (value.isNotBlank() && value != "null") return value
        }
        return null
    }

    internal companion object {
        const val TAG = "CainiaoMtop"
        const val APP_KEY = "12574478"
        const val ENDPOINT = "https://acs.m.taobao.com"
        const val API_ORIGIN = "https://acs.m.taobao.com/"
        const val REFERER = "https://page.cainiao.com/"
        const val CAINIAO_ORIGIN = "https://page.cainiao.com"
        const val JSV = "2.7.2"
        const val MAX_ATTEMPTS = 3
        val UNB = Regex("(?:^|;)\\s*unb=([0-9]+)")
        val TOKEN_IN_COOKIES = Regex("(?:^|;)\\s*_m_h5_tk=([^;]+)")
        val H5_TOKEN = Regex("_m_h5_tk=([^;,\\s]+)")
        val H5_TOKEN_ENC = Regex("_m_h5_tk_enc=([^;,\\s]+)")
        val TOKEN_ERRORS = listOf("TOKEN_EMPTY", "TOKEN_ILLEGAL", "TOKEN_EXOIRED")
        val AUTH_ERRORS = setOf("FAIL_SYS_SESSION_EXPIRED", "FAIL_SYS_SESSION_EXOIRED", "FAIL_SYS_NEED_LOGIN", "FAIL_SYS_SESSION_INVALID")
        val COOKIE_HOSTS = listOf(
            "https://acs.m.taobao.com/",
            "https://login.taobao.com/",
            "https://login.m.taobao.com/",
            "https://www.taobao.com/",
            "https://page.cainiao.com/"
        )
    }
}

/** Reads the app-wide WebView cookie jar, which is where the in-app 淘宝 login lands. */
internal class WebViewCookieSource : CainiaoCookieSource {

    override suspend fun cookie(host: String): String? = withContext(Dispatchers.Main) {
        CookieManager.getInstance().getCookie(host)?.takeIf { it.isNotBlank() }
    }

    override suspend fun expire(hosts: List<String>, names: List<String>) {
        withContext(Dispatchers.Main) {
            val manager = CookieManager.getInstance()
            names.filter { it.matches(Regex("[A-Za-z0-9_.-]+")) }.forEach { name ->
                hosts.forEach { host ->
                    manager.setCookie(host, "$name=; Max-Age=0; Path=/")
                    val domain = if (host.endsWith(".taobao.com/")) "taobao.com" else "cainiao.com"
                    manager.setCookie(host, "$name=; Max-Age=0; Path=/; Domain=$domain")
                }
            }
            manager.flush()
        }
    }
}

/**
 * Persists the `_m_h5_tk` pair and the account label between launches.
 *
 * The payload is AES-GCM sealed with an AndroidKeyStore key and written with [AtomicFile]
 * into the no-backup directory, so nothing here reaches cloud backup or device transfer.
 * The previous plaintext [LEGACY_PREFS] file is migrated once and then deleted.
 */
internal class PrefsCainiaoTokenStore(context: Context) : CainiaoTokenStore {

    private val appContext = context.applicationContext
    private val file = AtomicFile(File(appContext.noBackupFilesDir, "cainiao_token"))

    init { migrateLegacyPrefs() }

    override var h5Token: String?
        get() = synchronized(this) { fields().optString(KEY_TOKEN).takeIf { it.isNotEmpty() } }
        set(value) = update { it.put(KEY_TOKEN, value.orEmpty()) }

    override var h5TokenEnc: String?
        get() = synchronized(this) { fields().optString(KEY_TOKEN_ENC).takeIf { it.isNotEmpty() } }
        set(value) = update { it.put(KEY_TOKEN_ENC, value.orEmpty()) }

    override var account: CainiaoAccount?
        get() = synchronized(this) {
            val state = fields()
            val nick = state.optString(KEY_NICK).takeIf { it.isNotEmpty() }
            val user = state.optString(KEY_USER).takeIf { it.isNotEmpty() }
            if (nick == null && user == null) null else CainiaoAccount(nick, user)
        }
        set(value) = update {
            it.put(KEY_NICK, value?.nick.orEmpty())
            it.put(KEY_USER, value?.userId.orEmpty())
        }

    override fun clear() {
        synchronized(this) { file.delete() }
        appContext.deleteSharedPreferences(LEGACY_PREFS)
    }

    private fun fields(): JSONObject = readEncrypted() ?: JSONObject()

    private fun update(block: (JSONObject) -> Unit) {
        synchronized(this) {
            val state = readEncrypted() ?: JSONObject()
            block(state)
            writeEncrypted(state)
        }
    }

    /** One-shot upgrade from the pre-3.3.2 plaintext store; deletes it after copying. */
    private fun migrateLegacyPrefs() {
        val legacy = appContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        val hadLegacy = listOf(KEY_TOKEN, KEY_TOKEN_ENC, KEY_NICK, KEY_USER).any(legacy::contains)
        if (!hadLegacy) return
        val state = synchronized(this) { readEncrypted() ?: JSONObject() }
        listOf(KEY_TOKEN, KEY_TOKEN_ENC, KEY_NICK, KEY_USER).forEach { key ->
            legacy.getString(key, null)?.let { state.put(key, it) }
        }
        synchronized(this) { writeEncrypted(state) }
        legacy.edit().clear().apply()
        appContext.deleteSharedPreferences(LEGACY_PREFS)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    /**
     * A missing or unreadable cache degrades to "empty": the `_m_h5_tk` pair is re-derivable
     * from the WebView cookies and the account label is re-fetched from mtop.
     */
    private fun readEncrypted(): JSONObject? {
        val bytes = try { file.readFully() } catch (_: FileNotFoundException) { return null }
        require(bytes.size in 29..MAX_STATE_BYTES) { "本机菜鸟令牌无法读取" }
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.updateAAD(file.baseFile.name.toByteArray(Charsets.UTF_8))
            JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
        } catch (_: Exception) { null }
    }

    private fun writeEncrypted(state: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(file.baseFile.name.toByteArray(Charsets.UTF_8))
        val output = file.startWrite()
        try {
            output.write(cipher.iv + cipher.doFinal(state.toString().toByteArray(Charsets.UTF_8)))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    private companion object {
        const val LEGACY_PREFS = "cainiao_integration"
        const val KEY_ALIAS = "npucourse_cainiao_token"
        const val KEY_TOKEN = "h5_token"
        const val KEY_TOKEN_ENC = "h5_token_enc"
        const val KEY_NICK = "nick"
        const val KEY_USER = "user_id"
        const val MAX_STATE_BYTES = 8192
    }
}

/** Public entry point: the on-device mtop client wired to the WebView cookie jar. */
class CainiaoMtop(context: Context) {

    private val appContext = context.applicationContext

    private val client = CainiaoMtopClient(
        cookies = WebViewCookieSource(),
        userAgent = { WebSettings.getDefaultUserAgent(appContext) },
        store = PrefsCainiaoTokenStore(appContext),
        log = { Log.d(TAG, it) }
    )

    internal suspend fun call(api: String, data: JSONObject, version: String = "1.0") =
        client.call(api, data, version)

    suspend fun account(): CainiaoAccount = client.account()

    suspend fun hasSession(): Boolean = client.hasSession()

    suspend fun logout() = client.logout()

    private companion object {
        const val TAG = "CainiaoMtop"
    }
}
