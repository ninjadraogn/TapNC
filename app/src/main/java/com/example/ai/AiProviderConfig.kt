package com.example.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class AiProviderType(
    val displayName: String,
    val shortBadge: String,
    val subtitle: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val requiresApiKey: Boolean,
    val supportsApiKey: Boolean,
    val supportsCustomBaseUrl: Boolean,
    val keyPlaceholder: String = "Paste API key"
) {
    FIREBASE_GEMINI(
        displayName = "Built-in Gemini",
        shortBadge = "Gemini",
        subtitle = "Google Firebase AI Logic — no API key needed (requires Google services)",
        defaultBaseUrl = "",
        defaultModel = "gemini-4-hydrogen",
        requiresApiKey = false,
        supportsApiKey = false,
        supportsCustomBaseUrl = false
    ),
    OPENAI(
        displayName = "OpenAI",
        shortBadge = "OpenAI",
        subtitle = "GPT-4o-mini / GPT-4.1 via your own OpenAI API key",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini",
        requiresApiKey = true,
        supportsApiKey = true,
        supportsCustomBaseUrl = false,
        keyPlaceholder = "sk-..."
    ),
    ANTHROPIC(
        displayName = "Anthropic Claude",
        shortBadge = "Claude",
        subtitle = "Claude Haiku / Sonnet via your own Anthropic API key",
        defaultBaseUrl = "https://api.anthropic.com",
        defaultModel = "claude-3-5-haiku-latest",
        requiresApiKey = true,
        supportsApiKey = true,
        supportsCustomBaseUrl = false,
        keyPlaceholder = "sk-ant-..."
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        shortBadge = "OpenRouter",
        subtitle = "Access 100+ models worldwide with one OpenRouter key",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "google/gemini-2.5-flash",
        requiresApiKey = true,
        supportsApiKey = true,
        supportsCustomBaseUrl = false,
        keyPlaceholder = "sk-or-v1-..."
    ),
    GEMINI_DIRECT(
        displayName = "Gemini API (Direct)",
        shortBadge = "Gemini Key",
        subtitle = "Direct Gemini API key — works on de-Googled phones without Play Services",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        defaultModel = "gemini-2.5-flash",
        requiresApiKey = true,
        supportsApiKey = true,
        supportsCustomBaseUrl = false,
        keyPlaceholder = "AIza..."
    ),
    OLLAMA_LOCAL(
        displayName = "Ollama / Local LLM",
        shortBadge = "Local AI",
        subtitle = "Self-hosted Ollama, LM Studio, or any OpenAI-compatible server on Wi-Fi",
        defaultBaseUrl = "http://192.168.1.100:11434/v1",
        defaultModel = "llama3.2",
        requiresApiKey = false,
        supportsApiKey = true,
        supportsCustomBaseUrl = true,
        keyPlaceholder = "Optional bearer token"
    ),
    DISABLED(
        displayName = "AI Off",
        shortBadge = "AI Off",
        subtitle = "Disable all AI features and use TapNC 100% manually",
        defaultBaseUrl = "",
        defaultModel = "",
        requiresApiKey = false,
        supportsApiKey = false,
        supportsCustomBaseUrl = false
    );

    companion object {
        fun fromNameSafe(raw: String?): AiProviderType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: FIREBASE_GEMINI
    }
}

data class AiProviderSettings(
    val provider: AiProviderType = AiProviderType.FIREBASE_GEMINI,
    val baseUrl: String = "",
    val model: String = AiProviderType.FIREBASE_GEMINI.defaultModel,
    val hasApiKey: Boolean = false
) {
    fun effectiveBaseUrl(): String =
        if (provider.supportsCustomBaseUrl) baseUrl.trim().ifBlank { provider.defaultBaseUrl }
        else provider.defaultBaseUrl

    fun effectiveModel(): String = model.trim().ifBlank { provider.defaultModel }
}

/**
 * Stores the user's selected AI provider, model, optional self-hosted URL, and
 * per-provider API keys encrypted on-device with Android Keystore AES-256-GCM.
 * Keys are NEVER written to NFC tags, Firestore, backups, or diagnostic logs.
 */
class AiProviderConfigStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadSettings(): AiProviderSettings {
        val provider = AiProviderType.fromNameSafe(prefs.getString(KEY_PROVIDER, null))
        val storedUrl = prefs.getString(urlKey(provider), null).orEmpty()
        val storedModel = prefs.getString(modelKey(provider), null).orEmpty()
        return AiProviderSettings(
            provider = provider,
            baseUrl = storedUrl.ifBlank { provider.defaultBaseUrl },
            model = storedModel.ifBlank { provider.defaultModel },
            hasApiKey = hasApiKeyFor(provider)
        )
    }

    fun loadSettingsFor(provider: AiProviderType): AiProviderSettings {
        val storedUrl = prefs.getString(urlKey(provider), null).orEmpty()
        val storedModel = prefs.getString(modelKey(provider), null).orEmpty()
        return AiProviderSettings(
            provider = provider,
            baseUrl = storedUrl.ifBlank { provider.defaultBaseUrl },
            model = storedModel.ifBlank { provider.defaultModel },
            hasApiKey = hasApiKeyFor(provider)
        )
    }

    fun hasApiKeyFor(provider: AiProviderType): Boolean {
        return !loadApiKey(provider).isNullOrBlank()
    }

    fun loadApiKey(provider: AiProviderType = loadSettings().provider): String? {
        val enc = prefs.getString(apiKeyPref(provider), null) ?: return null
        return try {
            decryptString(enc).takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    fun saveConfig(
        provider: AiProviderType,
        baseUrl: String,
        model: String,
        newApiKey: String? = null
    ): AiProviderSettings {
        val cleanUrl = if (provider.supportsCustomBaseUrl) {
            baseUrl.trim().trimEnd('/')
        } else {
            provider.defaultBaseUrl
        }
        val cleanModel = model.trim().ifBlank { provider.defaultModel }

        val editor = prefs.edit()
            .putString(KEY_PROVIDER, provider.name)
            .putString(urlKey(provider), cleanUrl)
            .putString(modelKey(provider), cleanModel)

        val trimmedKey = newApiKey?.trim().orEmpty()
        if (provider.supportsApiKey && trimmedKey.isNotEmpty()) {
            editor.putString(apiKeyPref(provider), encryptString(trimmedKey))
        }
        editor.apply()
        return loadSettings()
    }

    fun clearApiKey(provider: AiProviderType) {
        prefs.edit().remove(apiKeyPref(provider)).apply()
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
        private const val KEY_ALIAS = "tapnc_ai_provider_key_aes_gcm"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "tapnc_ai_provider_vault"
        private const val KEY_PROVIDER = "selected_provider_v1"

        private fun urlKey(p: AiProviderType) = "base_url_${p.name}"
        private fun modelKey(p: AiProviderType) = "model_${p.name}"
        private fun apiKeyPref(p: AiProviderType) = "enc_api_key_${p.name}"

        /**
         * Validates an AI endpoint base URL before saving or making a network request.
         * Returns null when safe, or a human-readable error message when rejected.
         *
         * Rules:
         * - Only https:// or http:// schemes allowed.
         * - Rejects embedded user:pass@ credentials in the URL.
         * - Blocks link-local cloud metadata endpoints (169.254.x.x, metadata.google.internal).
         * - Requires HTTPS for all public internet hosts; allows HTTP only for local LAN / loopback
         *   hosts when [allowPrivateHttp] is true (e.g., Ollama / LM Studio on home Wi-Fi).
         */
        fun validateBaseUrl(rawUrl: String, allowPrivateHttp: Boolean): String? {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return "Enter a valid AI server URL."
            val uri = try {
                URI(trimmed)
            } catch (_: Exception) {
                return "Invalid URL format."
            }
            val scheme = uri.scheme?.lowercase() ?: return "URL must start with https:// or http://."
            if (scheme != "https" && scheme != "http") {
                return "Only https:// or local http:// AI endpoints are allowed."
            }
            if (!uri.userInfo.isNullOrBlank()) {
                return "Do not put username/password credentials inside the URL."
            }
            val host = uri.host?.lowercase()?.trimEnd('.')?.removePrefix("[")?.removeSuffix("]")
                ?: return "URL is missing a host name or IP address."

            if (host == "metadata.google.internal" || host == "metadata.goog" || host.startsWith("169.254.")) {
                return "This network address is blocked for security."
            }

            if (scheme == "http") {
                if (!allowPrivateHttp || !isLocalOrPrivateHost(host)) {
                    return "Public AI servers must use https://. Plain http:// is only allowed for local Wi-Fi or localhost servers (like Ollama)."
                }
            }
            return null
        }

        internal fun isLocalOrPrivateHost(host: String): Boolean {
            val h = host.lowercase()
            if (h == "localhost" || h == "127.0.0.1" || h == "::1" || h.endsWith(".local")) {
                return true
            }
            val parts = h.split(".")
            if (parts.size != 4) return false
            val nums = parts.map { it.toIntOrNull() ?: return false }
            if (nums.any { it !in 0..255 }) return false
            val (a, b) = nums[0] to nums[1]
            return a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
        }
    }
}
