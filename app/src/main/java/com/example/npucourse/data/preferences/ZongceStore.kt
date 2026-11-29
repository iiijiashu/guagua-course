package com.example.npucourse.data.preferences

import android.content.Context
import android.content.SharedPreferences
import com.example.npucourse.domain.academic.ZongceDraft
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ZongceStore internal constructor(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences("zongce_calculator_prefs", Context.MODE_PRIVATE))

    fun read(): ZongceDraft = prefs.getString("draft", null)?.takeIf { it.isNotBlank() }?.let {
        runCatching { json.decodeFromString<ZongceDraft>(it) }.getOrNull()
    } ?: ZongceDraft()

    fun isReauthPending(): Boolean = prefs.getString("reauth_pending", null) == "1"

    fun isIdentityRequired(): Boolean = synchronized(lock) {
        if (isReauthPending() || prefs.getString("account_bound", null) == "1") {
            return@synchronized true
        }
        val legacyBound =
            prefs.getString("reauth_pending", null) != null ||
                prefs.all.keys.any { it.startsWith("draft_") }
        if (legacyBound) {
            prefs.edit().putString("account_bound", "1").apply()
        }
        legacyBound
    }

    fun markReauthPending() = synchronized(lock) {
        generation++
        prefs.edit().putString("reauth_pending", "1").apply()
    }

    fun confirmAccount(accountKey: String) = synchronized(lock) {
        if (accountKey.isBlank()) return@synchronized
        prefs.edit()
            .putString("reauth_pending", "")
            .putString("account_bound", "1")
            .apply()
    }

    fun readForAccount(accountKey: String): ZongceDraft {
        if (accountKey.isBlank()) {
            return if (isIdentityRequired()) ZongceDraft() else read()
        }
        val scoped = prefs.getString(accountDraftKey(accountKey), null)?.takeIf { it.isNotBlank() }
        return scoped?.let { runCatching { json.decodeFromString<ZongceDraft>(it) }.getOrNull() } ?: ZongceDraft()
    }

    val revision: Long get() = synchronized(lock) { generation }

    fun save(draft: ZongceDraft, expectedRevision: Long = revision): Boolean = synchronized(lock) {
        if (expectedRevision != generation) return@synchronized false
        val encoded = runCatching { json.encodeToString(draft) }.getOrNull() ?: return@synchronized false
        prefs.edit().putString("draft", encoded).apply()
        true
    }

    fun saveForAccount(accountKey: String, draft: ZongceDraft, expectedRevision: Long = revision): Boolean = synchronized(lock) {
        if (expectedRevision != generation) return@synchronized false
        if (accountKey.isBlank() && isIdentityRequired()) return@synchronized false
        val encoded = runCatching { json.encodeToString(draft) }.getOrNull() ?: return@synchronized false
        val key = if (accountKey.isBlank()) "draft" else accountDraftKey(accountKey)
        prefs.edit().putString(key, encoded).apply()
        true
    }

    fun clearAccount(accountKey: String) = synchronized(lock) {
        generation++
        if (accountKey.isBlank()) {
            prefs.edit().putString("draft", "").apply()
        } else {
            prefs.edit().putString(accountDraftKey(accountKey), "").apply()
        }
    }

    fun clear() = synchronized(lock) {
        generation++
        prefs.edit().clear().apply()
    }

    private fun accountDraftKey(accountKey: String) = "draft_$accountKey"

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val lock = Any()
        var generation = 0L
    }
}
