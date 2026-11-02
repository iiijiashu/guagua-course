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

/** Keystore key is non-exportable; this preference file is excluded from all backups. */
class NwpuCredentialStore(context: Context, private val service: String = "cas") {
    init { require(service in listOf("cas", "network")) }
    private val preferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    data class Credentials(val username: String, val password: String)
    var rememberEnabled: Boolean
        get() = com.example.npucourse.domain.auth.NwpuAuthPolicy.remembersCredentials(
            // 默认关闭：记住的是全校 SSO 密码，共用设备/二手转卖的风险太大，
            // 必须让用户主动勾选，而不是默认替他做决定
            if (preferences.contains("remember_$service")) preferences.getBoolean("remember_$service", false) else false)
        set(value) {
            val edit = preferences.edit().putBoolean("remember_$service", value)
            if (!value) edit.remove("credentials_$service")
            check(edit.commit()) { "无法保存密码记忆设置" }
        }

    fun load(): Credentials? = runCatching {
        if (!rememberEnabled) return null
        val blob = preferences.getString("credentials_$service", null) ?: return null
        val parts = blob.split(":")
        require(parts.size == 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
        cipher.updateAAD(service.toByteArray(Charsets.UTF_8))
        val plaintext = cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP))
        try {
            val data = JSONObject(String(plaintext, Charsets.UTF_8))
            Credentials(data.getString("username"), data.getString("password"))
        } finally { plaintext.fill(0) }
    }.getOrNull()

    fun save(username: String, password: String) {
        if (!rememberEnabled) return
        require(username.length in 1..256 && password.length in 1..1024)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(service.toByteArray(Charsets.UTF_8))
        val plaintext = JSONObject().put("username", username).put("password", password)
            .toString().toByteArray(Charsets.UTF_8)
        val encrypted = try { cipher.doFinal(plaintext) } finally { plaintext.fill(0) }
        check(preferences.edit().putString("credentials_$service", Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()) { "无法保存本机登录信息" }
    }

    fun clear() { preferences.edit().remove("credentials_$service").apply() }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }
    companion object {
        const val FILE = "nwpu_credentials"
        private const val ALIAS = "npucourse.nwpu.credentials.v1"
    }
}
