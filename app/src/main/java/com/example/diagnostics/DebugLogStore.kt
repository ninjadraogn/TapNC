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
    SECURITY("SECURITY"),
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
 * Thread-safe, hardened in-app diagnostic log ring buffer.
 *
 * Security defenses built into every log write & export:
 * 1. Secret redaction (API keys, Bearer/Basic headers, SwitchBot HMAC signatures, URL credentials, emails).
 * 2. Log-forging & escape-sequence neutralization (strips ANSI/OSC terminal escapes, Unicode Bidi
 *    override spoofing characters, NUL/control bytes, and flattens newlines in log messages).
 * 3. Size & line-count caps to prevent malicious NFC tags from flooding or evicting security alerts.
 * 4. Spreadsheet formula neutralization on exported detail lines.
 * 5. Privacy-Safe Export mode (ON by default) that masks private LAN IPs, MAC addresses, NFC tag UIDs,
 *    and cloud user IDs before sharing logs to public issue trackers.
 */
object DebugLogStore {
    private const val MAX_ENTRIES = 500
    internal const val MAX_MESSAGE_CHARS = 320
    internal const val MAX_DETAIL_CHARS = 1200
    private const val MAX_DETAIL_LINES = 18

    private val idCounter = AtomicLong(1L)
    private val _entries = MutableStateFlow<List<DebugLogEntry>>(emptyList())
    val entries: StateFlow<List<DebugLogEntry>> = _entries.asStateFlow()

    private fun formatTime(epochMs: Long): String {
        val sdf = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return sdf.format(Date(epochMs))
    }

    // Terminal escape sequences (OSC hyperlinks/titles, CSI color/cursor codes, stray ESC)
    private val ANSI_OSC_REGEX = Regex("\\u001B\\][^\\u0007\\u001B]*(?:\\u0007|\\u001B\\\\)")
    private val ANSI_CSI_REGEX = Regex("\\u001B\\[[0-9;?]*[ -/]*[@-~]")

    // Unicode Bidi override / isolate / invisible characters (prevents visual spoofing in logs)
    private val BIDI_AND_INVISIBLE_REGEX = Regex("[\\u202A-\\u202E\\u2066-\\u2069\\u200B-\\u200F\\uFEFF\\u061C]")

    private val SENSITIVE_PATTERNS: List<Pair<Regex, String>> = listOf(
        // Embedded URL credentials (scheme://user:pass@host)
        Regex("(https?://|esphome://|openhab://|roku://|sonos://)([^\\s/@:]+:[^\\s/@]+)@", RegexOption.IGNORE_CASE) to "$1[REDACTED]@",
        // IFTTT maker key paths
        Regex("(/with/key/)[^/?#\\s]+", RegexOption.IGNORE_CASE) to "$1[REDACTED]",
        // Philips Hue local bridge user key paths
        Regex("(/api/)[^/?#\\s]{6,}(/lights/)", RegexOption.IGNORE_CASE) to "$1[REDACTED]$2",
        // HTTP Bearer & Basic authorization tokens
        Regex("(Bearer\\s+)[A-Za-z0-9._\\-~+/]+=*", RegexOption.IGNORE_CASE) to "$1[REDACTED]",
        Regex("(Basic\\s+)[A-Za-z0-9+/=]{6,}", RegexOption.IGNORE_CASE) to "$1[REDACTED]",
        // Sensitive headers / key-value fields (Authorization, x-api-key, SwitchBot sign/secret/nonce)
        Regex("((?:x-api-key|authorization|sign|signature|secret|client_secret|access_token|password)\\s*[:=]\\s*)[^\\s,;\"'&]+", RegexOption.IGNORE_CASE) to "$1[REDACTED]",
        // Known provider API key prefixes (OpenAI, Anthropic, OpenRouter, Google)
        Regex("\\bsk-(?:ant|or-v1|proj)?-[A-Za-z0-9_\\-]{12,}") to "[REDACTED_API_KEY]",
        Regex("\\bsk-[A-Za-z0-9_\\-]{20,}") to "[REDACTED_API_KEY]",
        Regex("\\bAIza[0-9A-Za-z_\\-]{20,}") to "[REDACTED_API_KEY]",
        // Query string secrets
        Regex("([?&](?:key|token|access_token|api_key|apikey|secret|password|auth|sign|pwd)=)[^&\\s]+", RegexOption.IGNORE_CASE) to "$1[REDACTED]",
        // Email addresses (e.g., Tapo / Google accounts)
        Regex("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b") to "[REDACTED_EMAIL]"
    )

    private val PRIVACY_IDENTIFIER_PATTERNS: List<Pair<Regex, String>> = listOf(
        // Firestore per-user document paths (users/<uid>/...)
        Regex("(users/)[A-Za-z0-9_\\-]{8,}(/)") to "$1[USER_ID]$2",
        // 7-byte or 4-byte colon-delimited NFC Tag UIDs (e.g., 04:9C:5F:12:34:56:80 or 04:9C:5F:12)
        Regex("\\b(?:[0-9A-Fa-f]{2}:){6,9}[0-9A-Fa-f]{2}\\b") to "[TAG_UID]",
        // 6-byte MAC addresses (Wake-on-LAN / hardware IDs)
        Regex("\\b(?:[0-9A-Fa-f]{2}[:\\-]){5}[0-9A-Fa-f]{2}\\b") to "[MAC_ADDR]",
        // 4-byte colon-delimited NFC Tag UIDs
        Regex("\\b(?:[0-9A-Fa-f]{2}:){3}[0-9A-Fa-f]{2}\\b") to "[TAG_UID]",
        // Private RFC-1918 LAN IPv4 addresses (10.x.x.x, 172.16-31.x.x, 192.168.x.x)
        Regex("\\b(?:10\\.(?:\\d{1,3}\\.){2}\\d{1,3}|172\\.(?:1[6-9]|2\\d|3[01])\\.\\d{1,3}\\.\\d{1,3}|192\\.168\\.\\d{1,3}\\.\\d{1,3})\\b") to "[LAN_IP]"
    )

    /**
     * Strips ANSI/OSC terminal escapes, Unicode Bidi spoofing characters, NUL/control bytes,
     * and flattens newlines in single-line messages so untrusted NFC tag content cannot forge
     * fake log entries or hijack terminal/log viewers.
     */
    internal fun sanitizeForLog(input: String, singleLine: Boolean, maxChars: Int): String {
        var cleaned = ANSI_OSC_REGEX.replace(input, "")
        cleaned = ANSI_CSI_REGEX.replace(cleaned, "")
        cleaned = BIDI_AND_INVISIBLE_REGEX.replace(cleaned, "")
        cleaned = cleaned.replace("\r\n", "\n").replace('\r', '\n')

        val sb = StringBuilder(minOf(cleaned.length, maxChars + 16))
        for (ch in cleaned) {
            when {
                ch == '\u001B' || ch == '\u0000' || ch == '\u007F' -> continue
                ch == '\n' -> sb.append(if (singleLine) ' ' else '\n')
                ch == '\t' -> sb.append(' ')
                ch.code in 0x00..0x1F || ch.code in 0x80..0x9F -> continue
                else -> sb.append(ch)
            }
        }

        var result = sb.toString()
        if (singleLine) {
            result = result.replace(Regex("\\s+"), " ").trim()
        } else {
            val lines = result.lines()
            if (lines.size > MAX_DETAIL_LINES) {
                result = lines.take(MAX_DETAIL_LINES).joinToString("\n") +
                    "\n… [${lines.size - MAX_DETAIL_LINES} additional line(s) omitted]"
            }
            result = result.trim()
        }

        return if (result.length > maxChars) {
            result.take(maxChars) + "… [truncated]"
        } else {
            result
        }
    }

    internal fun redactSensitiveData(input: String): String {
        var sanitized = input
        for ((pattern, replacement) in SENSITIVE_PATTERNS) {
            sanitized = pattern.replace(sanitized, replacement)
        }
        return sanitized
    }

    /**
     * Masks private home-network topology (LAN IPs, PC MAC addresses, NFC tag UIDs, and cloud user IDs)
     * so exported logs can be safely shared on public GitHub issues or forums.
     */
    internal fun redactNetworkAndDeviceIdentifiers(input: String): String {
        var masked = redactSensitiveData(input)
        for ((pattern, replacement) in PRIVACY_IDENTIFIER_PATTERNS) {
            masked = pattern.replace(masked, replacement)
        }
        return masked
    }

    /**
     * Neutralizes leading spreadsheet formula trigger characters (=, +, -, @) on exported lines
     * so untrusted NFC text cannot trigger formula execution if pasted into Excel/Sheets.
     */
    internal fun neutralizeExportDetailLine(line: String): String {
        val trimmedStart = line.trimStart()
        val dangerousPrefix = trimmedStart.firstOrNull()?.let { it == '=' || it == '+' || it == '-' || it == '@' } == true
        return if (dangerousPrefix) {
            "    | ' $line"
        } else {
            "    | $line"
        }
    }

    fun log(
        level: LogLevel,
        category: LogCategory,
        message: String,
        detail: String? = null,
        throwable: Throwable? = null
    ) {
        val now = System.currentTimeMillis()
        val safeMessage = sanitizeForLog(
            input = redactSensitiveData(message),
            singleLine = true,
            maxChars = MAX_MESSAGE_CHARS
        )
        val rawDetail = buildString {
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

        val safeDetail = rawDetail?.let {
            sanitizeForLog(input = it, singleLine = false, maxChars = MAX_DETAIL_CHARS)
        }

        val entry = DebugLogEntry(
            id = idCounter.getAndIncrement(),
            timestampMs = now,
            formattedTime = formatTime(now),
            level = level,
            category = category,
            message = safeMessage,
            detail = safeDetail
        )

        // Mirror to Android Logcat conservatively: full details only in debug builds; release builds
        // log only sanitized single-line WARN/ERROR summaries so bugreports don't capture private details.
        runCatching {
            val logTag = "TapNC:${category.label}"
            if (BuildConfig.DEBUG) {
                val logText = if (safeDetail != null) "$safeMessage | $safeDetail" else safeMessage
                when (level) {
                    LogLevel.DEBUG -> Log.d(logTag, logText)
                    LogLevel.INFO -> Log.i(logTag, logText)
                    LogLevel.WARN -> Log.w(logTag, logText)
                    LogLevel.ERROR -> Log.e(logTag, logText)
                }
            } else {
                when (level) {
                    LogLevel.WARN -> Log.w(logTag, redactNetworkAndDeviceIdentifiers(safeMessage))
                    LogLevel.ERROR -> Log.e(logTag, redactNetworkAndDeviceIdentifiers(safeMessage))
                    else -> Unit
                }
            }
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

    /**
     * Records a blocked or suspicious security event (untrusted NFC sticker, unsafe URI scheme,
     * disallowed host/header, oversized payload, etc.) under [LogCategory.SECURITY].
     */
    fun security(message: String, detail: String? = null) =
        log(LogLevel.WARN, LogCategory.SECURITY, message, detail)

    fun clear() {
        _entries.value = emptyList()
        i(LogCategory.APP, "Debug log cleared by user")
    }

    internal fun formatEntriesForExport(
        entriesSnapshot: List<DebugLogEntry>,
        privacySafeExport: Boolean
    ): String {
        val transform: (String) -> String = if (privacySafeExport) {
            ::redactNetworkAndDeviceIdentifiers
        } else {
            ::redactSensitiveData
        }
        return buildString {
            entriesSnapshot.forEach { entry ->
                val cleanMsg = transform(entry.message)
                appendLine("[${entry.formattedTime}] [${entry.level.tag}] [${entry.category.label}] $cleanMsg")
                if (!entry.detail.isNullOrBlank()) {
                    transform(entry.detail).lines().forEach { line ->
                        appendLine(neutralizeExportDetailLine(line))
                    }
                }
            }
        }
    }

    fun buildDiagnosticReport(
        context: Context,
        privacySafeExport: Boolean = true
    ): String {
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
        val exportModeLabel = if (privacySafeExport) {
            "Privacy-Safe (Secrets + LAN IPs, MACs, Tag UIDs & User IDs masked)"
        } else {
            "Local Diagnostics (Secrets redacted; local IPs/UIDs visible — do not post publicly)"
        }

        return buildString {
            appendLine("===== TapNC Diagnostic Debug Log =====")
            appendLine("Generated: ${sdf.format(Date())}")
            appendLine("App Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) | Debug: ${BuildConfig.DEBUG}")
            appendLine("Application ID: ${BuildConfig.APPLICATION_ID}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            appendLine("NFC Hardware: $nfcStatus")
            appendLine("Export Mode: $exportModeLabel")
            appendLine("Log Hardening: Plain text only • Escape/Bidi chars stripped • Forging & formula guard ON")
            appendLine("Entries: ${snapshot.size}")
            appendLine("========================================")
            if (snapshot.isEmpty()) {
                appendLine("(No log entries captured yet)")
            } else {
                append(formatEntriesForExport(snapshot, privacySafeExport = privacySafeExport))
            }
        }
    }
}
