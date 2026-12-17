package com.example.diagnostics

import android.content.Context
import android.nfc.NfcAdapter
import android.os.Build
import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

enum class LogLevel(val tag: String) {
    DEBUG("DEBUG"),
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERROR")
}

enum class LogCategory(val label: String) {
    NFC("NFC"),
    EXECUTOR("EXECUTOR"),
    FIRESTORE("FIRESTORE"),
    AI("AI"),
    AUTH("AUTH"),
    APP("APP")
}

data class DebugLogEntry(
    val id: Long,
    val timestampMs: Long,
    val formattedTime: String,
    val level: LogLevel,
    val category: LogCategory,
    val message: String,
    val detail: String? = null
)

/**
 * Thread-safe in-app diagnostic log ring buffer mirrored to Android Logcat.
 * Allows users to inspect, copy, or share a full diagnostic report when a bug occurs.
 */
object DebugLogStore {
    private const val MAX_ENTRIES = 500
    private val idCounter = AtomicLong(1L)
    private val _entries = MutableStateFlow<List<DebugLogEntry>>(emptyList())
    val entries: StateFlow<List<DebugLogEntry>> = _entries.asStateFlow()

    private fun formatTime(epochMs: Long): String {
        val sdf = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return sdf.format(Date(epochMs))
    }

    private val SENSITIVE_PATTERNS: List<Pair<Regex, String>> = listOf(
        Regex("(/with/key/)[^/?#\\s]+", RegexOption.IGNORE_CASE) to "$1[REDACTED]",
        Regex("(/api/)[^/?#\\s]{6,}(/lights/)", RegexOption.IGNORE_CASE) to "$1[REDACTED]$2",
        Regex("(Bearer\\s+)[A-Za-z0-9._\\-~+/]+=*", RegexOption.IGNORE_CASE) to "$1[REDACTED]",
        Regex("([?&](?:key|token|api_key|apikey|secret|password|auth)=)[^&\\s]+", RegexOption.IGNORE_CASE) to "$1[REDACTED]"
    )

    internal fun redactSensitiveData(input: String): String {
        var sanitized = input
        for ((pattern, replacement) in SENSITIVE_PATTERNS) {
            sanitized = pattern.replace(sanitized, replacement)
        }
        return sanitized
    }

    fun log(
        level: LogLevel,
        category: LogCategory,
        message: String,
        detail: String? = null,
        throwable: Throwable? = null
    ) {
        val now = System.currentTimeMillis()
        val safeMessage = redactSensitiveData(message)
        val combinedDetail = buildString {
            if (!detail.isNullOrBlank()) {
                append(redactSensitiveData(detail.trim()))
            }
            if (throwable != null) {
                if (isNotEmpty()) append("\n")
                append("${throwable::class.java.simpleName}: ${redactSensitiveData(throwable.message ?: "No message")}")
                val traceLines = throwable.stackTrace.take(5).joinToString("\n") { "  at $it" }
                if (traceLines.isNotBlank()) {
                    append("\n")
                    append(traceLines)
                }
            }
        }.ifBlank { null }

        val entry = DebugLogEntry(
            id = idCounter.getAndIncrement(),
            timestampMs = now,
            formattedTime = formatTime(now),
            level = level,
            category = category,
            message = safeMessage,
            detail = combinedDetail
        )

        val logTag = "TapNC:${category.label}"
        val logText = if (combinedDetail != null) "$safeMessage | $combinedDetail" else safeMessage
        when (level) {
            LogLevel.DEBUG -> if (BuildConfig.DEBUG) Log.d(logTag, logText)
            LogLevel.INFO -> Log.i(logTag, logText)
            LogLevel.WARN -> Log.w(logTag, logText)
            LogLevel.ERROR -> Log.e(logTag, logText)
        }

        _entries.update { current ->
            val updated = listOf(entry) + current
            if (updated.size > MAX_ENTRIES) updated.take(MAX_ENTRIES) else updated
        }
    }

    fun d(category: LogCategory, message: String, detail: String? = null) =
        log(LogLevel.DEBUG, category, message, detail)

    fun i(category: LogCategory, message: String, detail: String? = null) =
        log(LogLevel.INFO, category, message, detail)

    fun w(category: LogCategory, message: String, detail: String? = null, throwable: Throwable? = null) =
        log(LogLevel.WARN, category, message, detail, throwable)

    fun e(category: LogCategory, message: String, detail: String? = null, throwable: Throwable? = null) =
        log(LogLevel.ERROR, category, message, detail, throwable)

    fun clear() {
        _entries.value = emptyList()
        i(LogCategory.APP, "Debug log cleared by user")
    }

    fun buildDiagnosticReport(context: Context): String {
        val nfcAdapter = try {
            NfcAdapter.getDefaultAdapter(context)
        } catch (_: Exception) {
            null
        }
        val nfcStatus = when {
            nfcAdapter == null -> "UNAVAILABLE"
            nfcAdapter.isEnabled -> "ENABLED"
            else -> "DISABLED"
        }
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
        val snapshot = _entries.value.reversed()

        return buildString {
            appendLine("===== TapNC Diagnostic Debug Log =====")
            appendLine("Generated: ${sdf.format(Date())}")
            appendLine("App Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) | Debug: ${BuildConfig.DEBUG}")
            appendLine("Application ID: ${BuildConfig.APPLICATION_ID}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            appendLine("NFC Hardware: $nfcStatus")
            appendLine("Entries: ${snapshot.size}")
            appendLine("========================================")
            if (snapshot.isEmpty()) {
                appendLine("(No log entries captured yet)")
            } else {
                snapshot.forEach { entry ->
                    appendLine("[${entry.formattedTime}] [${entry.level.tag}] [${entry.category.label}] ${entry.message}")
                    if (!entry.detail.isNullOrBlank()) {
                        entry.detail.lines().forEach { line ->
                            appendLine("    $line")
                        }
                    }
                }
            }
        }
    }
}
