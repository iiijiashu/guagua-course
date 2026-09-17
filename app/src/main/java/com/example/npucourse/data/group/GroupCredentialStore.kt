package com.example.npucourse.data.group

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Endpoint-scoped, atomic encrypted credential in Android's excluded no-backup directory. */
class GroupCredentialStore(context: Context, endpoint: String) {
    private val suffix = MessageDigest.getInstance("SHA-256").digest(endpoint.toByteArray()).joinToString("") { "%02x".format(it) }
    private val alias = "npu_group_device_$suffix"
    private val file = AtomicFile(File(context.noBackupFilesDir, "group_device_$suffix"))
    private val pendingFile = AtomicFile(File(context.noBackupFilesDir, "group_create_$suffix"))
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun readEncrypted(target: AtomicFile): String? {
        val bytes = try { target.readFully() } catch(error: FileNotFoundException) {
            if(target.baseFile.exists() || File(target.baseFile.path + ".bak").exists()) throw error
            return null
        }
        require(bytes.size in 29..4096) { "本机群组凭据无法读取" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes.copyOfRange(0,12)))
        cipher.updateAAD(target.baseFile.name.toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8)
    }
    private fun writeEncrypted(target: AtomicFile, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD(target.baseFile.name.toByteArray(Charsets.UTF_8))
        val output = target.startWrite()
        try { output.write(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)));target.finishWrite(output) }
        catch (error: Exception) { target.failWrite(output);throw error }
    }
    fun read(): String? = readEncrypted(file)
    fun write(credential: String) = writeEncrypted(file,credential)
    fun readPendingCreation(): String? = readEncrypted(pendingFile)
    fun writePendingCreation(value: String) = writeEncrypted(pendingFile,value)
    fun clearPendingCreation() { pendingFile.delete() }
}
