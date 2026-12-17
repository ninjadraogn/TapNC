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

data class HomeAssistantConfig(
    val baseUrl: String,
    val accessToken: String
)

data class HubitatConfig(
    val hubIp: String,
    val makerAppId: String,
    val accessToken: String
)

data class SwitchBotConfig(
    val token: String,
    val secret: String
)

/**
 * Encrypts and stores smart home platform tokens (Home Assistant Long-Lived Access Token,
 * Amazon Alexa Voice Monkey token, Samsung SmartThings PAT, Hubitat Maker API token)
 * exclusively on-device using Android Keystore AES-256-GCM.
 *
 * Tokens are NEVER written onto physical NFC tags, NEVER synced to Firestore, and NEVER logged.
 */
class SmartHomePlatformVault(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // --- Home Assistant ---
    fun loadHomeAssistant(): HomeAssistantConfig? {
        val url = prefs.getString(KEY_HA_URL, null)?.trim().orEmpty()
        val token = decryptPref(KEY_HA_TOKEN_ENC).orEmpty()
        return if (url.isNotBlank() && token.isNotBlank()) HomeAssistantConfig(url, token) else null
    }

    fun loadHomeAssistantUrlHint(): String = prefs.getString(KEY_HA_URL, null).orEmpty()

    fun hasHomeAssistantToken(): Boolean = !decryptPref(KEY_HA_TOKEN_ENC).isNullOrBlank()

    fun saveHomeAssistant(baseUrl: String, accessToken: String?) {
        val editor = prefs.edit().putString(KEY_HA_URL, baseUrl.trim().trimEnd('/'))
        val cleanToken = accessToken?.trim().orEmpty()
        if (cleanToken.isNotEmpty()) {
            editor.putString(KEY_HA_TOKEN_ENC, encryptString(cleanToken))
        }
        editor.apply()
    }

    fun clearHomeAssistantToken() {
        prefs.edit().remove(KEY_HA_TOKEN_ENC).apply()
    }

    // --- Amazon Alexa (Voice Monkey v2) ---
    fun loadVoiceMonkeyToken(): String? = decryptPref(KEY_ALEXA_VM_TOKEN_ENC)

    fun hasVoiceMonkeyToken(): Boolean = !loadVoiceMonkeyToken().isNullOrBlank()

    fun saveVoiceMonkeyToken(token: String) {
        val clean = token.trim()
        if (clean.isEmpty()) return
        prefs.edit().putString(KEY_ALEXA_VM_TOKEN_ENC, encryptString(clean)).apply()
    }

    fun clearVoiceMonkeyToken() {
        prefs.edit().remove(KEY_ALEXA_VM_TOKEN_ENC).apply()
    }

    // --- Samsung SmartThings ---
    fun loadSmartThingsToken(): String? = decryptPref(KEY_SMARTTHINGS_TOKEN_ENC)

    fun hasSmartThingsToken(): Boolean = !loadSmartThingsToken().isNullOrBlank()

    fun saveSmartThingsToken(token: String) {
        val clean = token.trim()
        if (clean.isEmpty()) return
        prefs.edit().putString(KEY_SMARTTHINGS_TOKEN_ENC, encryptString(clean)).apply()
    }

    fun clearSmartThingsToken() {
        prefs.edit().remove(KEY_SMARTTHINGS_TOKEN_ENC).apply()
    }

    // --- Hubitat Elevation (Local Maker API) ---
    fun loadHubitat(): HubitatConfig? {
        val ip = prefs.getString(KEY_HUBITAT_IP, null)?.trim().orEmpty()
        val appId = prefs.getString(KEY_HUBITAT_APP_ID, null)?.trim().orEmpty()
        val token = decryptPref(KEY_HUBITAT_TOKEN_ENC).orEmpty()
        return if (ip.isNotBlank() && appId.isNotBlank() && token.isNotBlank()) {
            HubitatConfig(ip, appId, token)
        } else null
    }

    fun loadHubitatIpHint(): String = prefs.getString(KEY_HUBITAT_IP, null).orEmpty()

    fun loadHubitatAppIdHint(): String = prefs.getString(KEY_HUBITAT_APP_ID, null).orEmpty()

    fun hasHubitatToken(): Boolean = !decryptPref(KEY_HUBITAT_TOKEN_ENC).isNullOrBlank()

    fun saveHubitat(hubIp: String, makerAppId: String, accessToken: String?) {
        val editor = prefs.edit()
            .putString(KEY_HUBITAT_IP, hubIp.trim())
            .putString(KEY_HUBITAT_APP_ID, makerAppId.trim())
        val cleanToken = accessToken?.trim().orEmpty()
        if (cleanToken.isNotEmpty()) {
            editor.putString(KEY_HUBITAT_TOKEN_ENC, encryptString(cleanToken))
        }
        editor.apply()
    }

    fun clearHubitatToken() {
        prefs.edit().remove(KEY_HUBITAT_TOKEN_ENC).apply()
    }

    // --- SwitchBot Open API v1.1 (Curtains, Locks, Bots, AC/IR, Humidifiers, Fans) ---
    fun loadSwitchBot(): SwitchBotConfig? {
        val token = decryptPref(KEY_SWITCHBOT_TOKEN_ENC).orEmpty()
        val secret = decryptPref(KEY_SWITCHBOT_SECRET_ENC).orEmpty()
        return if (token.isNotBlank() && secret.isNotBlank()) SwitchBotConfig(token, secret) else null
    }

    fun hasSwitchBotCreds(): Boolean = loadSwitchBot() != null

    fun saveSwitchBot(token: String, secret: String) {
        val cleanToken = token.trim()
        val cleanSecret = secret.trim()
        if (cleanToken.isEmpty() || cleanSecret.isEmpty()) return
        prefs.edit()
            .putString(KEY_SWITCHBOT_TOKEN_ENC, encryptString(cleanToken))
            .putString(KEY_SWITCHBOT_SECRET_ENC, encryptString(cleanSecret))
            .apply()
    }

    fun clearSwitchBot() {
        prefs.edit()
            .remove(KEY_SWITCHBOT_TOKEN_ENC)
            .remove(KEY_SWITCHBOT_SECRET_ENC)
            .apply()
    }

    private fun decryptPref(key: String): String? {
        val enc = prefs.getString(key, null) ?: return null
        return try {
            decryptString(enc).takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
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
        private const val KEY_ALIAS = "tapnc_smarthome_tokens_aes_gcm"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "tapnc_smarthome_vault_v1"

        private const val KEY_HA_URL = "ha_base_url"
        private const val KEY_HA_TOKEN_ENC = "ha_token_enc_v1"
        private const val KEY_ALEXA_VM_TOKEN_ENC = "alexa_vm_token_enc_v1"
        private const val KEY_SMARTTHINGS_TOKEN_ENC = "smartthings_token_enc_v1"
        private const val KEY_HUBITAT_IP = "hubitat_ip"
        private const val KEY_HUBITAT_APP_ID = "hubitat_app_id"
        private const val KEY_HUBITAT_TOKEN_ENC = "hubitat_token_enc_v1"
        private const val KEY_SWITCHBOT_TOKEN_ENC = "switchbot_token_enc_v1"
        private const val KEY_SWITCHBOT_SECRET_ENC = "switchbot_secret_enc_v1"
    }
}
