package com.example.automation

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class TapoCredentials(
    val email: String,
    val password: String
)

/**
 * Encrypts and stores the user's TP-Link Tapo local-LAN credentials exclusively on-device
 * using an Android Keystore AES-256-GCM key. Credentials are NEVER written onto NFC tags
 * and NEVER logged.
 */
class TapoCredentialStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasCredentials(): Boolean {
        val creds = loadCredentials()
        return creds != null && creds.email.isNotBlank() && creds.password.isNotBlank()
    }

    fun loadEmailHint(): String {
        return loadCredentials()?.email.orEmpty()
    }

    fun loadCredentials(): TapoCredentials? {
        val encEmail = prefs.getString(KEY_EMAIL_ENC, null) ?: return null
        val encPass = prefs.getString(KEY_PASS_ENC, null) ?: return null
        return try {
            val email = decryptString(encEmail)
            val password = decryptString(encPass)
            if (email.isBlank() || password.isBlank()) null else TapoCredentials(email, password)
        } catch (_: Exception) {
            null
        }
    }

    fun saveCredentials(email: String, password: String) {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || password.isBlank()) return
        val encEmail = encryptString(cleanEmail)
        val encPass = encryptString(password)
        prefs.edit()
            .putString(KEY_EMAIL_ENC, encEmail)
            .putString(KEY_PASS_ENC, encPass)
            .apply()
    }

    fun clearCredentials() {
        prefs.edit()
            .remove(KEY_EMAIL_ENC)
            .remove(KEY_PASS_ENC)
            .apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encryptString(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + cipherBytes.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decryptString(encoded: String): String {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        require(combined.size > 13) { "Corrupt ciphertext" }
        val ivLen = combined[0].toInt() and 0xFF
        require(ivLen in 12..16 && combined.size > 1 + ivLen) { "Invalid IV length" }
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "tapflow_tapo_credentials_aes_gcm"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "tapflow_tapo_vault"
        private const val KEY_EMAIL_ENC = "enc_email_v1"
        private const val KEY_PASS_ENC = "enc_pass_v1"
    }
}
