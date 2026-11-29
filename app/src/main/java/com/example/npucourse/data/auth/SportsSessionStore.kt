package com.example.npucourse.data.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

class SportsSession(val token: String, val uid: String) {
    init {
        require(token.length in 1..8192 && token.all { it.code in 33..126 })
        require(uid.isNotBlank() && uid.length <= 256)
    }
}

class SportsSessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(NwpuCredentialStore.FILE, Context.MODE_PRIVATE)

    fun load(): SportsSession? = synchronized(lock) {
        val saved = prefs.getString(ENTRY, null) ?: return null
        try {
            decrypt(saved)
        } catch (_: java.security.GeneralSecurityException) {
            clear()
            null
        } catch (_: IllegalArgumentException) {
            clear()
            null
        } catch (_: org.json.JSONException) {
            clear()
            null
        }
    }

    private fun decrypt(saved: String): SportsSession {
        val parts = saved.split(':')
        require(parts.size == 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts.first(), Base64.NO_WRAP)))
        cipher.updateAAD(ENTRY.toByteArray())
        val bytes = cipher.doFinal(Base64.decode(parts.last(), Base64.NO_WRAP))
        return try {
            val json = JSONObject(bytes.toString(Charsets.UTF_8))
            SportsSession(json.getString("token"), json.getString("uid"))
        } finally { bytes.fill(0) }
    }

    fun saveVerified(session: SportsSession) = synchronized(lock) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(ENTRY.toByteArray())
        val bytes = JSONObject().put("token", session.token).put("uid", session.uid).toString().toByteArray()
        val encrypted = try { cipher.doFinal(bytes) } finally { bytes.fill(0) }
        val payload = listOf(cipher.iv, encrypted).joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
        check(prefs.edit().putString(ENTRY, payload).commit()) { "体育会话保存失败" }
    }

    fun clear() = synchronized(lock) { prefs.edit().remove(ENTRY).apply() }

    private fun key(): SecretKey {
        val alias = "npucourse.sports.session.v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private companion object {
        val lock = Any()
        const val ENTRY = "sports_session_v1"
    }
}
