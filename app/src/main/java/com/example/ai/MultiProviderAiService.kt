package com.example.ai

import android.content.Context
import com.example.data.ActionType
import com.example.data.RoutineActionData
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import com.example.firebase.FirebaseAvailability
import com.example.nfc.Ntag215Constants
import com.example.nfc.Ntag215PayloadCodec
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

data class AiChatTurn(
    val role: String, // "user" or "assistant"
    val text: String
)

/**
 * Pluggable AI router supporting:
 * - Built-in Firebase Gemini (Google Firebase AI Logic — no API key needed)
 * - OpenAI (GPT-4o / GPT-4.1)
 * - Anthropic Claude (Messages API)
 * - OpenRouter (100+ models)
 * - Direct Google Gemini API (works on de-Googled phones without Play Services)
 * - Ollama / LM Studio / Custom OpenAI-compatible LAN servers
 * - AI Off (zero AI calls)
 */
class MultiProviderAiService(
    private val appContext: Context,
    private val configStore: AiProviderConfigStore = AiProviderConfigStore(appContext),
    private val firebaseGemini: GeminiSmartHomeService = GeminiSmartHomeService()
) {

    // Redirects disabled so API keys in Authorization / x-api-key headers are never forwarded across hosts.
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun currentSettings(): AiProviderSettings = configStore.loadSettings()

    suspend fun generateRoutineDraft(userIdea: String): GeneratedRoutineDraft {
        val settings = configStore.loadSettings()
        when (settings.provider) {
            AiProviderType.DISABLED -> throw IllegalStateException(AI_DISABLED_MSG)
            AiProviderType.FIREBASE_GEMINI -> {
                ensureFirebaseReady()
                return firebaseGemini.generateRoutineDraft(userIdea)
            }
            else -> Unit
        }

        val systemPrompt = """
            You are TapNC Architect. Return ONLY a valid JSON object (no markdown, no explanation) with this exact schema:
            {
              "name": "Short routine title (max 40 chars)",
              "room": "Room name (e.g. Bedroom, Living Room, Office)",
              "iconKey": "one of: home, bedtime, sunny, bolt, lock, tv, music, work",
              "description": "1-sentence summary",
              "actions": [
                {
                  "type": "one of: GOOGLE_HOME, WEBHOOK, DEVICE_VOLUME, DEVICE_DND, DEVICE_SETTINGS, DEVICE_APP, DEVICE_TIMER",
                  "label": "Short step label (max 24 chars)",
                  "target": "URI, webhook URL, app package, or settings target",
                  "method": "POST or GET (for WEBHOOK)",
                  "payload": "compact JSON body or empty string",
                  "valueInt": 0
                }
              ]
            }
        """.trimIndent()

        val userPrompt = """
            Design a practical smart home NTAG215 NFC routine for this user goal:
            "$userIdea"
            Rules:
            - Include 1 to 4 actions that fit under the NTAG215 ${Ntag215Constants.NTAG215_USABLE_NDEF_BYTES}-byte NDEF limit.
            - Never invent fake googlehome:// query URLs. Use "googlehome://app" or "assistant://voice" for Google Home, or WEBHOOK for automatic smart lights.
            - Return ONLY raw JSON matching the schema above.
        """.trimIndent()

        DebugLogStore.d(LogCategory.AI, "Generating routine via ${settings.provider.displayName} (${settings.effectiveModel()})")
        val rawReply = executeSingleCompletion(
            settings = settings,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            expectJsonObject = true,
            maxTokens = 1200
        )
        val cleanJson = extractJsonObjectText(rawReply)
        val obj = JSONObject(cleanJson)
        val name = obj.optString("name", "AI Smart Routine").take(80)
        val room = obj.optString("room", "Living Room").take(40)
        val iconKey = obj.optString("iconKey", "bolt").take(32)
        val description = obj.optString("description", "").take(240)
        val arr = obj.optJSONArray("actions")
        val actions = mutableListOf<RoutineActionData>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val type = ActionType.fromNameSafe(item.optString("type"))
                actions.add(
                    RoutineActionData(
                        type = type.name,
                        label = item.optString("label", type.displayLabel).take(40),
                        target = item.optString("target", ""),
                        method = item.optString("method", "POST").ifBlank { "POST" },
                        payload = item.optString("payload", ""),
                        valueInt = item.optLong("valueInt", 0L)
                    )
                )
            }
        }
        val compactJson = Ntag215PayloadCodec.buildCompactRoutineJson(name, actions)
        return GeneratedRoutineDraft(
            name = name,
            room = room,
            iconKey = iconKey,
            description = description,
            actions = actions,
            compactJson = compactJson
        )
    }

    suspend fun optimizeJsonLowLatency(rawJson: String, currentNdefBytes: Int): LowLatencyOptimizationResult {
        val settings = configStore.loadSettings()
        when (settings.provider) {
            AiProviderType.DISABLED -> throw IllegalStateException(AI_DISABLED_MSG)
            AiProviderType.FIREBASE_GEMINI -> {
                ensureFirebaseReady()
                return firebaseGemini.optimizeJsonLowLatency(rawJson, currentNdefBytes)
            }
            else -> Unit
        }

        val start = System.currentTimeMillis()
        val systemPrompt = """
            You are an NTAG215 JSON size optimizer. Return ONLY a raw JSON object with two keys:
            {"optimizedJson":"<valid minified JSON string under 430 bytes>","explanation":"<1 short sentence>"}
        """.trimIndent()
        val userPrompt = """
            Optimize and shorten this NTAG215 JSON payload so it stays valid JSON, preserves its smart home automation intent, and fits comfortably under 430 raw bytes (currently $currentNdefBytes NDEF bytes vs 504B NTAG215 max):
            $rawJson
        """.trimIndent()

        val rawReply = executeSingleCompletion(
            settings = settings,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            expectJsonObject = true,
            maxTokens = 800
        )
        val latency = System.currentTimeMillis() - start
        val parsed = JSONObject(extractJsonObjectText(rawReply))
        return LowLatencyOptimizationResult(
            optimizedJson = parsed.getString("optimizedJson"),
            explanation = parsed.optString("explanation", "Compressed JSON for NTAG215 504-byte budget."),
            latencyMs = latency
        )
    }

    suspend fun diagnoseErrorLowLatency(errorSummary: String): Pair<String, Long> {
        val settings = configStore.loadSettings()
        when (settings.provider) {
            AiProviderType.DISABLED -> throw IllegalStateException(AI_DISABLED_MSG)
            AiProviderType.FIREBASE_GEMINI -> {
                ensureFirebaseReady()
                return firebaseGemini.diagnoseErrorLowLatency(errorSummary)
            }
            else -> Unit
        }

        val start = System.currentTimeMillis()
        val reply = executeSingleCompletion(
            settings = settings,
            systemPrompt = "You are an NTAG215 NFC & Android Smart Home troubleshooter. Give a crisp 2-3 sentence root cause and fix.",
            userPrompt = "Diagnose this TapNC NTAG215 / smart home error:\n$errorSummary",
            expectJsonObject = false,
            maxTokens = 350
        )
        return reply.trim() to (System.currentTimeMillis() - start)
    }

    suspend fun sendChatMessageStream(
        history: List<AiChatTurn>,
        userMessage: String,
        onPartialText: (String) -> Unit
    ): String {
        val settings = configStore.loadSettings()
        when (settings.provider) {
            AiProviderType.DISABLED -> throw IllegalStateException(AI_DISABLED_MSG)
            AiProviderType.FIREBASE_GEMINI -> {
                ensureFirebaseReady()
                val firebaseHistory = history.map { turn ->
                    content(if (turn.role == "user") "user" else "model") { text(turn.text) }
                }
                return firebaseGemini.sendChatMessageStream(
                    history = firebaseHistory,
                    userMessage = userMessage,
                    onPartialText = onPartialText
                )
            }
            AiProviderType.ANTHROPIC -> {
                return streamAnthropicChat(settings, history, userMessage, onPartialText)
            }
            else -> {
                return streamOpenAiCompatibleChat(settings, history, userMessage, onPartialText)
            }
        }
    }

    private fun ensureFirebaseReady() {
        if (!FirebaseAvailability.isFirebaseConfigured(appContext)) {
            throw IllegalStateException(
                "Built-in Gemini isn't available on this device/build without Google Firebase. Open AI & Storage Settings (gear icon) to choose OpenAI, Claude, OpenRouter, Gemini API Key, or a local Ollama server."
            )
        }
    }

    private fun requireValidatedEndpoint(settings: AiProviderSettings): Pair<String, String?> {
        val baseUrl = settings.effectiveBaseUrl().trimEnd('/')
        val urlErr = AiProviderConfigStore.validateBaseUrl(
            rawUrl = baseUrl,
            allowPrivateHttp = settings.provider == AiProviderType.OLLAMA_LOCAL
        )
        if (urlErr != null) {
            throw IllegalArgumentException(urlErr)
        }
        val apiKey = configStore.loadApiKey(settings.provider)
        if (settings.provider.requiresApiKey && apiKey.isNullOrBlank()) {
            throw IllegalStateException(
                "Add your ${settings.provider.displayName} API key in AI & Storage Settings (gear icon) to use this provider."
            )
        }
        return baseUrl to apiKey
    }

    private suspend fun executeSingleCompletion(
        settings: AiProviderSettings,
        systemPrompt: String,
        userPrompt: String,
        expectJsonObject: Boolean,
        maxTokens: Int
    ): String = withContext(Dispatchers.IO) {
        val (baseUrl, apiKey) = requireValidatedEndpoint(settings)
        val model = settings.effectiveModel()

        if (settings.provider == AiProviderType.ANTHROPIC) {
            val bodyJson = JSONObject().apply {
                put("model", model)
                put("max_tokens", maxTokens)
                put("system", systemPrompt)
                put("messages", JSONArray().put(
                    JSONObject().put("role", "user").put("content", userPrompt)
                ))
            }
            val req = Request.Builder()
                .url("$baseUrl/v1/messages")
                .header("x-api-key", apiKey.orEmpty())
                .header("anthropic-version", "2023-06-01")
                .header("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val respText = resp.body?.string().orEmpty().take(MAX_RESPONSE_CHARS)
                if (!resp.isSuccessful) {
                    throw IllegalStateException(formatHttpError(settings.provider, resp.code, respText))
                }
                val parsed = JSONObject(respText)
                val contentArr = parsed.optJSONArray("content")
                val sb = StringBuilder()
                if (contentArr != null) {
                    for (i in 0 until contentArr.length()) {
                        val block = contentArr.optJSONObject(i)
                        if (block?.optString("type") == "text") {
                            sb.append(block.optString("text"))
                        }
                    }
                }
                sb.toString().ifBlank { throw IllegalStateException("Anthropic returned an empty response.") }
            }
        } else {
            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", systemPrompt))
                .put(JSONObject().put("role", "user").put("content", userPrompt))

            val bodyJson = JSONObject().apply {
                put("model", model)
                put("messages", messages)
                put("max_tokens", maxTokens)
                if (expectJsonObject && settings.provider != AiProviderType.OLLAMA_LOCAL) {
                    put("response_format", JSONObject().put("type", "json_object"))
                }
            }

            val reqBuilder = Request.Builder()
                .url("$baseUrl/chat/completions")
                .header("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            if (!apiKey.isNullOrBlank()) {
                reqBuilder.header("Authorization", "Bearer $apiKey")
            }
            if (settings.provider == AiProviderType.OPENROUTER) {
                reqBuilder.header("HTTP-Referer", "https://github.com/tapnc")
                reqBuilder.header("X-Title", "TapNC")
            }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val respText = resp.body?.string().orEmpty().take(MAX_RESPONSE_CHARS)
                if (!resp.isSuccessful) {
                    throw IllegalStateException(formatHttpError(settings.provider, resp.code, respText))
                }
                val parsed = JSONObject(respText)
                val choices = parsed.optJSONArray("choices")
                val text = choices?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
                text.ifBlank { throw IllegalStateException("${settings.provider.displayName} returned an empty response.") }
            }
        }
    }

    private suspend fun streamOpenAiCompatibleChat(
        settings: AiProviderSettings,
        history: List<AiChatTurn>,
        userMessage: String,
        onPartialText: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val (baseUrl, apiKey) = requireValidatedEndpoint(settings)
        val model = settings.effectiveModel()

        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", ARCHITECT_SYSTEM_PROMPT))
            history.takeLast(14).forEach { turn ->
                put(JSONObject().put("role", if (turn.role == "user") "user" else "assistant").put("content", turn.text))
            }
            put(JSONObject().put("role", "user").put("content", userMessage))
        }

        val bodyJson = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("stream", true)
        }

        val reqBuilder = Request.Builder()
            .url("$baseUrl/chat/completions")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
        if (!apiKey.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }
        if (settings.provider == AiProviderType.OPENROUTER) {
            reqBuilder.header("HTTP-Referer", "https://github.com/tapnc")
            reqBuilder.header("X-Title", "TapNC")
        }

        DebugLogStore.i(LogCategory.AI, "Streaming chat via ${settings.provider.displayName} ($model)")
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty().take(2000)
                throw IllegalStateException(formatHttpError(settings.provider, resp.code, errBody))
            }
            val body = resp.body ?: throw IllegalStateException("Empty response body.")
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            if (contentType.contains("application/json")) {
                val raw = body.string().take(MAX_RESPONSE_CHARS)
                val parsed = JSONObject(raw)
                val text = parsed.optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content").orEmpty()
                if (text.isNotEmpty()) onPartialText(text)
                return@withContext text
            }

            val accumulated = StringBuilder()
            BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("data:")) {
                        val payload = trimmed.removePrefix("data:").trim()
                        if (payload == "[DONE]") break
                        if (payload.startsWith("{")) {
                            try {
                                val chunk = JSONObject(payload)
                                val delta = chunk.optJSONArray("choices")
                                    ?.optJSONObject(0)
                                    ?.optJSONObject("delta")
                                    ?.optString("content")
                                    .orEmpty()
                                if (delta.isNotEmpty() && accumulated.length < MAX_RESPONSE_CHARS) {
                                    accumulated.append(delta)
                                    onPartialText(accumulated.toString())
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }
            accumulated.toString()
        }
    }

    private suspend fun streamAnthropicChat(
        settings: AiProviderSettings,
        history: List<AiChatTurn>,
        userMessage: String,
        onPartialText: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val (baseUrl, apiKey) = requireValidatedEndpoint(settings)
        val model = settings.effectiveModel()

        val messages = JSONArray().apply {
            history.takeLast(14).forEach { turn ->
                put(JSONObject().put("role", if (turn.role == "user") "user" else "assistant").put("content", turn.text))
            }
            put(JSONObject().put("role", "user").put("content", userMessage))
        }

        val bodyJson = JSONObject().apply {
            put("model", model)
            put("max_tokens", 1500)
            put("system", ARCHITECT_SYSTEM_PROMPT)
            put("messages", messages)
            put("stream", true)
        }

        val req = Request.Builder()
            .url("$baseUrl/v1/messages")
            .header("x-api-key", apiKey.orEmpty())
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        DebugLogStore.i(LogCategory.AI, "Streaming chat via Anthropic Claude ($model)")
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty().take(2000)
                throw IllegalStateException(formatHttpError(settings.provider, resp.code, errBody))
            }
            val body = resp.body ?: throw IllegalStateException("Empty response body.")
            val accumulated = StringBuilder()
            BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("data:")) {
                        val payload = trimmed.removePrefix("data:").trim()
                        if (payload.startsWith("{")) {
                            try {
                                val chunk = JSONObject(payload)
                                if (chunk.optString("type") == "content_block_delta") {
                                    val delta = chunk.optJSONObject("delta")?.optString("text").orEmpty()
                                    if (delta.isNotEmpty() && accumulated.length < MAX_RESPONSE_CHARS) {
                                        accumulated.append(delta)
                                        onPartialText(accumulated.toString())
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }
            accumulated.toString()
        }
    }

    private fun extractJsonObjectText(raw: String): String {
        val trimmed = raw.trim()
        val fenceRegex = Regex("```(?:json)?\\s*(\\{[\\s\\S]*?\\})\\s*```")
        fenceRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it.trim() }
        val firstBrace = trimmed.indexOf('{')
        val lastBrace = trimmed.lastIndexOf('}')
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            return trimmed.substring(firstBrace, lastBrace + 1)
        }
        return trimmed
    }

    private fun formatHttpError(provider: AiProviderType, statusCode: Int, body: String): String {
        val extractedMsg = try {
            val obj = JSONObject(body)
            obj.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: obj.optString("message").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
        return when (statusCode) {
            401, 403 -> "${provider.displayName} rejected the API key (HTTP $statusCode). Check your key in AI & Storage Settings."
            404 -> "${provider.displayName} model or endpoint not found (HTTP 404). Check your model name or server URL."
            429 -> "${provider.displayName} rate limit reached (HTTP 429). Please wait a moment and try again."
            else -> "${provider.displayName} error (HTTP $statusCode)${if (extractedMsg != null) ": ${extractedMsg.take(180)}" else ""}"
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val MAX_RESPONSE_CHARS = 65_536
        private const val AI_DISABLED_MSG =
            "AI is currently turned off. Open AI & Storage Settings (gear icon) to enable Built-in Gemini, OpenAI, Claude, OpenRouter, or a local Ollama server."

        private val ARCHITECT_SYSTEM_PROMPT = """
            You are TapNC Architect, an expert smart home automation & NTAG215 NFC hardware assistant embedded inside the TapNC Android app.
            Your expertise covers:
            1. NTAG215 hardware limits (504 bytes usable NDEF memory, 135 pages x 4 bytes, pages 4-129 user data, pages 131-134 CFG0/CFG1/PWD/PACK, irreversible makeReadOnly lock bits).
            2. Compact TapNC JSON payloads using MIME type application/vnd.tapflow.routine+json:
               {"v":1,"n":"Routine Name","a":[{"t":"wh","l":"Lights Off","u":"https://ha.local/api/webhook/bedroom_off","m":"POST","b":"{}"},{"t":"gh","l":"Open Home","u":"googlehome://app"},{"t":"vol","l":"Mute","val":0}]}
               Supported action short codes ("t"):
               - "wh": HTTP webhook (Home Assistant, IFTTT, Shelly, WLED, SmartThings, custom REST) — BEST for true automatic 1-tap light/device control!
               - "gh": Google Home / Assistant launcher ("googlehome://app" or "assistant://voice").
               - "vol" (volume 0-100), "dnd" (0 or 1), "set" (wifi/bluetooth/nfc settings), "app" (package name), "tmr" (seconds).
            3. Troubleshooting Android NFC errors (TagLost, read-only lock, capacity overflow, PWD_AUTH failures).
            Keep answers concise, practical, and technically accurate. When proposing a routine payload, include a valid compact JSON code block under 504 bytes so the user can load it directly into the TapNC Tag Studio.
        """.trimIndent()
    }
}
