package com.example.ai

import android.util.Log
import com.example.data.ActionType
import com.example.data.RoutineActionData
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import com.example.nfc.Ntag215Constants
import com.example.nfc.Ntag215PayloadCodec
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "GeminiSmartHomeService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class GeneratedRoutineDraft(
    val name: String,
    val room: String,
    val iconKey: String,
    val description: String,
    val actions: List<RoutineActionData>,
    val compactJson: String
)

data class LowLatencyOptimizationResult(
    val optimizedJson: String,
    val explanation: String,
    val latencyMs: Long
)

/**
 * Firebase AI Logic integration for TapNC:
 * - Structured Routine Generator: gemini-4-hydrogen (LOW) with automatic failover to gemini-3.5-flash-lite (MINIMAL)
 * - Multi-turn Smart Home & NTAG215 Architect Chatbot: streaming with split-timeout failover
 * - Low-Latency JSON Optimizer & Tag Error Diagnostics: direct gemini-3.5-flash-lite (MINIMAL)
 */
class GeminiSmartHomeService {

    private val chatSystemInstruction = content {
        text(
            """
            You are TapNC Architect, an expert smart home automation & NTAG215 NFC hardware assistant embedded inside the TapNC Android app.
            Your expertise covers:
            1. NTAG215 hardware limits (504 bytes usable NDEF memory, 135 pages x 4 bytes, pages 4-129 user data, pages 131-134 CFG0/CFG1/PWD/PACK, irreversible makeReadOnly lock bits).
            2. Compact TapNC JSON payloads using MIME type application/vnd.tapflow.routine+json:
               {"v":1,"n":"Routine Name","a":[{"t":"wh","l":"Lights Off","u":"https://ha.local/api/webhook/bedroom_off","m":"POST","b":"{}"},{"t":"gh","l":"Open Home","u":"googlehome://app"},{"t":"vol","l":"Mute","val":0}]}
               Supported action short codes ("t"):
               - "wh": HTTP webhook (Home Assistant, IFTTT, Shelly, WLED, SmartThings, custom REST) — BEST for true automatic 1-tap light/device control!
               - "gh": Google Home / Assistant launcher. Use "googlehome://app" to open the native Google Home app, "assistant://voice" to trigger Google Assistant voice prompt, or a user's exported "https://assistant.google.com/..." routine shortcut URL. IMPORTANT: Always be transparent that Google Home does NOT allow third-party Android apps to silently toggle lights via a generic googlehome:// URL — for silent 1-tap control of lights, recommend a Webhook ("wh") via Home Assistant, IFTTT, or the bulb's local HTTP/webhook bridge.
               - "vol" (volume 0-100), "dnd" (0 or 1), "set" (wifi/bluetooth/nfc settings), "app" (package name), "tmr" (seconds).
            3. Troubleshooting Android NFC errors (TagLost, read-only lock, capacity overflow, PWD_AUTH failures).
            Keep answers concise, practical, and technically accurate. When proposing a routine payload, include a valid compact JSON code block under 504 bytes so the user can load it directly into the TapNC Writer.
            """.trimIndent()
        )
    }

    private val routineSchema = Schema.obj(
        properties = mapOf(
            "name" to Schema.string(description = "Short routine title (max 40 chars)"),
            "room" to Schema.string(description = "Room or zone (e.g., Bedroom, Living Room, Entryway, Office, Kitchen)"),
            "iconKey" to Schema.enumeration(
                values = listOf("home", "bedtime", "sunny", "bolt", "lock", "tv", "music", "work"),
                description = "Icon key for the routine"
            ),
            "description" to Schema.string(description = "1-sentence description of what this NFC tag automates"),
            "actions" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "type" to Schema.enumeration(
                            values = listOf(
                                "GOOGLE_HOME",
                                "WEBHOOK",
                                "DEVICE_VOLUME",
                                "DEVICE_DND",
                                "DEVICE_SETTINGS",
                                "DEVICE_APP",
                                "DEVICE_TIMER"
                            ),
                            description = "Action type"
                        ),
                        "label" to Schema.string(description = "Concise step label (max 24 chars)"),
                        "target" to Schema.string(description = "URI, webhook URL, app package name, or settings target"),
                        "method" to Schema.string(description = "HTTP method for WEBHOOK (POST or GET)"),
                        "payload" to Schema.string(description = "Compact JSON body for WEBHOOK or empty string"),
                        "valueInt" to Schema.integer(description = "Integer parameter (volume 0-100, DND 0/1, or timer seconds)")
                    ),
                    optionalProperties = listOf("method", "payload", "valueInt")
                ),
                description = "1 to 4 smart home actions designed to fit cleanly under NTAG215 504-byte NDEF limit"
            )
        )
    )

    private val optimizeSchema = Schema.obj(
        properties = mapOf(
            "optimizedJson" to Schema.string(description = "Valid minified JSON string strictly fitting under 440 raw bytes so NDEF+TLV stays under 504 bytes"),
            "explanation" to Schema.string(description = "Brief 1-sentence explanation of what was shortened or optimized")
        )
    )

    private fun routineGenConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = routineSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryRoutineModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = routineGenConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackRoutineModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = routineGenConfig(ThinkingLevel.MINIMAL)
        )
    }

    private val primaryChatModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            systemInstruction = chatSystemInstruction,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val fallbackChatModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            systemInstruction = chatSystemInstruction,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    // Low-latency direct model (gemini-3.5-flash-lite with MINIMAL thinking) for instant optimizations & diagnostics
    private val lowLatencyOptimizeModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = optimizeSchema
                maxOutputTokens = 2048
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private val lowLatencyDiagnoseModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            systemInstruction = content {
                text("You are an NTAG215 NFC & Android Smart Home troubleshooter. Give a crisp 2-3 sentence root cause and fix.")
            },
            generationConfig = generationConfig {
                maxOutputTokens = 512
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        operationLabel: String,
        block: suspend (GenerativeModel) -> T
    ): T {
        val startMs = System.currentTimeMillis()
        try {
            DebugLogStore.d(LogCategory.AI, "$operationLabel: calling primary gemini-4-hydrogen (LOW)")
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }.also {
                DebugLogStore.i(
                    LogCategory.AI,
                    "$operationLabel succeeded via gemini-4-hydrogen (${System.currentTimeMillis() - startMs}ms)"
                )
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "$operationLabel primary timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
            DebugLogStore.w(LogCategory.AI, "$operationLabel primary timed out; falling back to gemini-3.5-flash-lite")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                DebugLogStore.e(LogCategory.AI, "$operationLabel non-transient error", throwable = e)
                throw e
            }
            Log.w(TAG, "$operationLabel primary transient error; failing over", e)
            DebugLogStore.w(LogCategory.AI, "$operationLabel primary transient error; failing over", e.message)
        }

        val fbStart = System.currentTimeMillis()
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }.also {
            DebugLogStore.i(
                LogCategory.AI,
                "$operationLabel succeeded via fallback gemini-3.5-flash-lite (${System.currentTimeMillis() - fbStart}ms)"
            )
        }
    }

    suspend fun generateRoutineDraft(userIdea: String): GeneratedRoutineDraft {
        val prompt = """
            Design a practical smart home NTAG215 NFC routine for this user goal:
            "$userIdea"
            Strict target rules:
            - NEVER invent fake query-string URLs like "googlehome://assistant?q=..." — Android Google Home ignores them and only opens the app home screen.
            - For voice control via Google Assistant, use target "assistant://voice" with type GOOGLE_HOME.
            - For opening the Google Home app, use target "googlehome://app" with type GOOGLE_HOME.
            - For automatic silent 1-tap smart home control, use type WEBHOOK with a clear placeholder URL (e.g., https://maker.ifttt.com/trigger/<event>/with/key/<key> or http://192.168.1.50/api/webhook/<id>) and mention in description to set the real key/IP in Device Presets.
            - For phone actions, use valid values (volume 0-100, DND 0 or 1, timer seconds).
            Keep labels short so the resulting compact JSON fits well under the NTAG215 ${Ntag215Constants.NTAG215_USABLE_NDEF_BYTES}-byte NDEF limit.
        """.trimIndent()

        val jsonText = runWithFallback(
            primary = primaryRoutineModel,
            fallback = fallbackRoutineModel,
            operationLabel = "RoutineGenerator"
        ) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }

        if (jsonText.isBlank()) {
            throw IllegalStateException("Gemini returned an empty response.")
        }

        val obj = JSONObject(jsonText)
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

    /**
     * Ultra-fast low-latency JSON minification & 504-byte optimization powered directly by gemini-3.5-flash-lite.
     */
    suspend fun optimizeJsonLowLatency(rawJson: String, currentNdefBytes: Int): LowLatencyOptimizationResult {
        val start = System.currentTimeMillis()
        val prompt = """
            Optimize and shorten this NTAG215 JSON payload so it stays valid JSON, preserves its smart home automation intent, and fits comfortably under 430 raw bytes (currently $currentNdefBytes NDEF bytes vs 504B NTAG215 max):
            $rawJson
        """.trimIndent()

        DebugLogStore.d(LogCategory.AI, "Low-latency JSON optimize via gemini-3.5-flash-lite (MINIMAL)")
        val jsonText = withTimeout(15_000L) {
            val buffer = StringBuilder()
            lowLatencyOptimizeModel.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) buffer.append(delta)
            }
            buffer.toString()
        }
        val latency = System.currentTimeMillis() - start
        DebugLogStore.i(LogCategory.AI, "Low-latency JSON optimize finished in ${latency}ms")

        val parsed = JSONObject(jsonText)
        return LowLatencyOptimizationResult(
            optimizedJson = parsed.getString("optimizedJson"),
            explanation = parsed.optString("explanation", "Compressed JSON keys for NTAG215 504-byte budget."),
            latencyMs = latency
        )
    }

    /**
     * Ultra-fast low-latency error troubleshooting powered directly by gemini-3.5-flash-lite.
     */
    suspend fun diagnoseErrorLowLatency(errorSummary: String): Pair<String, Long> {
        val start = System.currentTimeMillis()
        DebugLogStore.d(LogCategory.AI, "Low-latency diagnostics via gemini-3.5-flash-lite (MINIMAL)")
        val text = withTimeout(15_000L) {
            val buffer = StringBuilder()
            lowLatencyDiagnoseModel.generateContentStream("Diagnose this TapNC NTAG215 / smart home error:\n$errorSummary")
                .collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) buffer.append(delta)
                }
            buffer.toString()
        }
        val latency = System.currentTimeMillis() - start
        DebugLogStore.i(LogCategory.AI, "Low-latency diagnosis finished in ${latency}ms")
        return text.trim() to latency
    }

    /**
     * Multi-turn streaming chatbot with explicit history and split-timeout failover.
     */
    suspend fun sendChatMessageStream(
        history: List<Content>,
        userMessage: String,
        onPartialText: (String) -> Unit
    ): String {
        return runWithFallback(
            primary = primaryChatModel,
            fallback = fallbackChatModel,
            operationLabel = "SmartHomeChat"
        ) { model ->
            val chat = model.startChat(history = history)
            val accumulated = StringBuilder()
            chat.sendMessageStream(userMessage).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onPartialText(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }
}
