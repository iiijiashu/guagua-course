package com.example.npucourse.data.group

import android.content.Context
import android.util.Base64
import com.example.npucourse.domain.group.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.security.SecureRandom
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

class GroupApiException(val code: String) : Exception(code)

class GroupApi(context: Context, endpoint: String) {
    private val base = endpoint.trim().trimEnd('/')
    val available: Boolean = base.isNotEmpty()
    private val credentials = GroupCredentialStore(context.applicationContext,base)
    private val identityMutex = Mutex()
    private val creationMutex = Mutex()
    private var credential: String? = null

    private suspend fun token(): String = identityMutex.withLock {
        credential?.let { return@withLock it }
        withContext(Dispatchers.IO) {
            val saved = credentials.read() ?: ByteArray(32).also { SecureRandom().nextBytes(it) }.let {
                Base64.encodeToString(it,Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            }.also { credentials.write(it) }
            require(Regex("[A-Za-z0-9_-]{43}").matches(saved)) { "本机群组凭据无法读取" }
            // Persist first. A lost response retries this exact credential and stable device.
            request("POST","/v1/devices",JSONObject().put("credential",saved),null)
            saved
        }.also { credential = it }
    }
    private fun id(value: String): String { require(Regex("[a-f0-9-]{36}").matches(value));return value }
    private suspend fun call(method: String,path: String,body: JSONObject? = null): JSONObject {
        val auth = token()
        return withContext(Dispatchers.IO) { request(method,path,body,auth) }
    }
    private suspend fun request(method: String,path: String,body: JSONObject?,token: String?): JSONObject {
        val deadline = System.nanoTime() + 45_000_000_000L
        currentCoroutineContext().ensureActive()
        if (!available) throw GroupApiException("UNAVAILABLE")
        val uri = URI(base)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.query == null && uri.fragment == null) { "群组服务地址无效" }
        val connection = URI(base + path).toURL().openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Accept","application/json")
            token?.let { connection.setRequestProperty("Authorization","Bearer $it") }
            if (body != null) {
                val encoded = body.toString().toByteArray(Charsets.UTF_8)
                require(encoded.size <= 262144) { "共享时段过多" }
                connection.doOutput = true
                connection.setRequestProperty("Content-Type","application/json")
                connection.setFixedLengthStreamingMode(encoded.size)
                connection.outputStream.use { it.write(encoded) }
            }
            val status = connection.responseCode
            if (status == 204) return JSONObject()
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (System.nanoTime() >= deadline) throw GroupApiException("NETWORK_TIMEOUT")
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= 4 * 1024 * 1024) { "群组响应过大" }
                    output.write(buffer,0,count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            // Gateway/proxy HTML or truncated bodies must surface as the network error code, not a raw parse failure.
            val json = if (bytes.isEmpty()) JSONObject() else try { JSONObject(String(bytes,Charsets.UTF_8)) } catch(error: JSONException) { throw GroupApiException("NETWORK_ERROR") }
            if (status !in 200..299) throw GroupApiException(json.optJSONObject("error")?.optString("code")?.takeIf { it.isNotBlank() } ?: "NETWORK_ERROR")
            return json
        } finally { connection.disconnect() }
    }
    suspend fun groups(): List<GroupMembership> {
        val array = call("GET","/v1/groups").getJSONArray("groups")
        require(array.length() <= 20)
        return (0 until array.length()).map { val item=array.getJSONObject(it);GroupMembership(item.getString("groupId"),item.getString("memberId"),item.getString("displayName"),item.getString("role"),item.getString("ownerDisplayName")) }
    }
    suspend fun create(name: String): Pair<String,GroupInvite?> = creationMutex.withLock {
        val pending=withContext(Dispatchers.IO) {
            credentials.readPendingCreation()?.let(::JSONObject) ?: JSONObject().put("displayName",name).put("requestId",UUID.randomUUID().toString()).also { credentials.writePendingCreation(it.toString()) }
        }
        try {
            val json=call("POST","/v1/groups",pending)
            val result=json.getString("groupId") to if(json.isNull("inviteCode")) null else GroupInvite(json.getString("inviteCode"),json.getLong("inviteExpiresAt"))
            withContext(Dispatchers.IO) { credentials.clearPendingCreation() }
            result
        } catch(error: GroupApiException) {
            // Ambiguous transport/server failures retain the original operation identity.
            if(error.code=="GROUP_GONE"||error.code=="INVALID_REQUEST") withContext(Dispatchers.IO) { credentials.clearPendingCreation() }
            throw error
        }
    }
    suspend fun join(invite: String,name: String): String = call("POST","/v1/groups/join",JSONObject().put("inviteCode",invite).put("displayName",name)).getString("groupId")
    suspend fun snapshot(groupId: String): GroupSnapshot {
        val json=call("GET","/v1/groups/${id(groupId)}")
        val array=json.getJSONArray("members");require(array.length() in 1..32)
        val members=(0 until array.length()).map { index ->
            val member=array.getJSONObject(index)
            fun nullableLong(key: String): Long? = if (member.isNull(key)) null else member.getLong(key)
            val busy=member.getJSONArray("busy");require(busy.length()<=2000)
            val intervals=(0 until busy.length()).map { val interval=busy.getJSONObject(it);BusyInterval(interval.getLong("start"),interval.getLong("end")) }
            require(intervals.all { it.start < it.end } && intervals.zipWithNext().all { (a,b)->a.end<=b.start })
            SharedMember(member.getString("memberId"),member.getString("displayName"),member.getString("role"),member.getLong("revision"),nullableLong("updatedAt"),nullableLong("coverageStart"),nullableLong("coverageEnd"),intervals)
        }
        return GroupSnapshot(json.getString("groupId"),members)
    }
    suspend fun upload(groupId: String,revision: Long,upload: BusyUpload) {
        val busy=JSONArray();upload.busy.forEach { busy.put(JSONObject().put("start",it.start).put("end",it.end)) }
        call("PUT","/v1/groups/${id(groupId)}/busy",JSONObject().put("baseRevision",revision).put("coverageStart",upload.coverageStart).put("coverageEnd",upload.coverageEnd).put("busy",busy))
    }
    suspend fun rotate(groupId: String): GroupInvite {
        val json=call("POST","/v1/groups/${id(groupId)}/invite",JSONObject())
        return GroupInvite(json.getString("inviteCode"),json.getLong("inviteExpiresAt"))
    }
    suspend fun remove(groupId: String,memberId: String) { call("DELETE","/v1/groups/${id(groupId)}/members/${id(memberId)}") }
    suspend fun leave(groupId: String) { call("DELETE","/v1/groups/${id(groupId)}/membership") }
    suspend fun dissolve(groupId: String) { call("DELETE","/v1/groups/${id(groupId)}") }
}
