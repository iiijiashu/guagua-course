package com.example.npucourse.data.preferences

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

class PickupClipboardStore internal constructor(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences("pickup_clipboard_prefs", Context.MODE_PRIVATE))

    fun isDismissed(rawText: String): Boolean = fingerprint(rawText) in history()

    fun dismiss(rawText: String) {
        val key = fingerprint(rawText) ?: return
        synchronized(lock) {
            prefs.edit().putString("history", (listOf(key) + history()).distinct().take(50).joinToString("\n")).apply()
        }
    }

    fun clear() = synchronized(lock) { prefs.edit().clear().apply() }
    private fun history() = prefs.getString("history", null)?.lineSequence()?.toList().orEmpty()

    internal companion object {
        private val lock = Any()
        private val whitespace = Regex("""\s+""")
        fun fingerprint(rawText: String): String? {
            val normalized = Normalizer.normalize(rawText, Normalizer.Form.NFKC).trim()
                .replace(whitespace, " ").uppercase(Locale.ROOT)
            if (normalized.isEmpty()) return null
            return MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray())
                .take(16).joinToString("") { "%02x".format(Locale.ROOT, it) }
        }
    }
}
