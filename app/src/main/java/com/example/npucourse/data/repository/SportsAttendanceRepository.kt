package com.example.npucourse.data.repository

import com.example.npucourse.data.auth.SportsSession
import com.example.npucourse.domain.sports.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class SportsTerm(val id: String, val name: String)
internal data class SportsReply(val status: Int, val body: String)

private fun encode(fields: Map<String, String>) = fields.entries.joinToString("&") {
    URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
}

internal suspend fun sportsRequest(
    path: String,
    fields: Map<String, String>,
    token: String?,
    connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
): SportsReply =
    withContext(Dispatchers.IO) {
        // Only login uses POST. All authenticated attendance operations in this client are reads.
        val login = path == "api/f/v6/login"
        val encoded = encode(fields)
        val query = if (!login && encoded.isNotEmpty()) "?$encoded" else ""
        val connection = connect(URL("https://kwxl.nwpu.edu.cn/cgapp-server/$path$query"))
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5_000
            connection.readTimeout = 7_000
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", "okhttp/3.12.1")
            token?.let { connection.setRequestProperty("cgAuthorization", it) }
            if (login) {
                val bytes = encoded.toByteArray()
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            if (status !in 200..299) return@withContext SportsReply(status, "")
            val body = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val chunk = ByteArray(8192)
                while (true) {
                    val count = input.read(chunk)
                    if (count < 0) break
                    if (body.size() + count > 1_000_000) throw SportsDataError("体育响应超过大小限制")
                    body.write(chunk, 0, count)
                }
            }
            SportsReply(status, body.toString("UTF-8"))
        } finally { connection.disconnect() }
    }

class SportsAttendanceRepository internal constructor(
    private val session: () -> SportsSession?,
    private val request: suspend (String, Map<String, String>, String?) -> SportsReply = { path, fields, token ->
        sportsRequest(path, fields, token)
    },
    private val backoff: suspend (Long) -> Unit = { delay(it) }
) {
    suspend fun login(username: String, password: String, province: String, randomCode: String): SportsSession {
        val reply = request("api/f/v6/login", mapOf("username" to username, "password" to password,
            "version" to "1.0", "userAgent" to "okhttp/3.12.1", "provinceCode" to province,
            "randomCode" to randomCode), null)
        val data = SportsAttendance.data(checked(reply)) as? JSONObject
        val info = data?.optJSONObject("info") ?: throw SportsDataError("未能识别体育登录响应")
        val uid = info.opt("uid")?.takeIf { it is String || it is Number }?.toString()
            ?.takeIf { it.isNotBlank() } ?: throw SportsDataError("登录响应缺少本人 uid，请使用官方 App")
        val token = info.optString("token", "").split('.')
        if (token.size < 3 || token.take(3).any { it.isBlank() }) throw SportsDataError("登录响应缺少体育会话")
        return SportsSession(token.take(3).joinToString("."), uid)
    }

    private fun checked(reply: SportsReply): String {
        if (reply.status !in 200..299) throw SportsDataError("体育服务 HTTP ${reply.status}")
        return reply.body
    }

    private suspend fun read(path: String, fields: Map<String, String> = emptyMap(), withUid: Boolean = false): String {
        val account = withContext(Dispatchers.IO) { session() } ?: throw SportsLoginRequired()
        val params = if (withUid) fields + ("uid" to account.uid) else fields
        for (attempt in 1..3) {
            try {
                val reply = request("api/l/v6/$path", params, account.token)
                if (reply.status !in setOf(502, 503, 504) || attempt == 3) return checked(reply)
            } catch (e: IOException) {
                if (attempt == 3) throw e
            }
            backoff(300L * attempt)
        }
        error("请求次数超出上限")
    }

    suspend fun terms(): List<SportsTerm> {
        val list = SportsAttendance.data(read("termlist")) as? JSONArray ?: throw SportsDataError("学期列表格式异常")
        return List(list.length()) { i ->
            val row = list.optJSONObject(i) ?: throw SportsDataError("学期格式异常")
            fun field(key: String) = row.opt(key)?.takeIf { it is String || it is Number }?.toString()?.takeIf { it.isNotBlank() }
            SportsTerm(field("termId") ?: field("id") ?: throw SportsDataError("学期缺少标识"),
                field("termName") ?: field("name") ?: throw SportsDataError("学期缺少名称"))
        }
    }

    suspend fun courses(term: SportsTerm) = SportsAttendance.parseCourses(read("student/courselist", mapOf("termId" to term.id)))
    private fun keys(course: SportsCourse) = mapOf("itemsId" to course.itemsId, "planId" to course.planId)
    suspend fun settings(course: SportsCourse) = SportsAttendance.parseSettings(read("kaoqin/getset", keys(course)))
    suspend fun positions(course: SportsCourse) = SportsAttendance.parsePositions(read("kaoqin/position", keys(course)))
    suspend fun myRecords(course: SportsCourse) = SportsAttendance.parseMyRecords(read("kaoqin/my", keys(course), withUid = true))
}
