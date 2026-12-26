package com.example.nfc

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import com.example.data.ActionType
import com.example.data.RoutineActionData
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * Pure JSON & NDEF byte-size codec for NTAG215 tags.
 * Accurately computes NFC Forum Type 2 NDEF record + TLV framing bytes against the 504-byte NTAG215 limit.
 */
object Ntag215PayloadCodec {

    internal const val MAX_PARSEABLE_JSON_CHARS = 8192
    internal const val MAX_ACTIONS_PER_ROUTINE = 12

    /**
     * Builds a compact, minified JSON string from structured routine actions.
     */
    fun buildCompactRoutineJson(
        routineName: String,
        actions: List<RoutineActionData>,
        routineId: String? = null,
        behaviorMode: com.example.automation.TagBehaviorMode = com.example.automation.TagBehaviorMode.STANDARD,
        secondaryActions: List<RoutineActionData> = emptyList(),
        scheduleStartHour: Int = 21,
        scheduleEndHour: Int = 6
    ): String {
        val root = JSONObject()
        root.put("v", 1)
        root.put("n", routineName.trim().ifBlank { "Smart Routine" })
        if (!routineId.isNullOrBlank()) {
            root.put("id", routineId.trim())
        }
        if (behaviorMode != com.example.automation.TagBehaviorMode.STANDARD) {
            root.put("mode", behaviorMode.shortCode)
            if (behaviorMode == com.example.automation.TagBehaviorMode.TIME_OF_DAY) {
                root.put("sh", scheduleStartHour.coerceIn(0, 23))
                root.put("eh", scheduleEndHour.coerceIn(0, 23))
            }
        }
        root.put("a", encodeActionsArray(actions))
        if (behaviorMode != com.example.automation.TagBehaviorMode.STANDARD && secondaryActions.isNotEmpty()) {
            root.put("a2", encodeActionsArray(secondaryActions))
        }
        return root.toString()
    }

    private fun encodeActionsArray(actions: List<RoutineActionData>): JSONArray {
        val arr = JSONArray()
        actions.forEach { action ->
            val obj = JSONObject()
            val type = action.actionType()
            obj.put("t", type.shortCode)
            if (action.label.isNotBlank()) obj.put("l", action.label.trim())
            if (action.target.isNotBlank()) obj.put("u", action.target.trim())
            if (type == ActionType.WEBHOOK) {
                if (action.method.isNotBlank() && !action.method.equals("POST", ignoreCase = true)) {
                    obj.put("m", action.method.uppercase())
                }
                if (action.payload.isNotBlank()) obj.put("b", action.payload.trim())
                if (action.authHeader.isNotBlank()) obj.put("h", action.authHeader.trim())
            }
            if (type == ActionType.DEVICE_VOLUME || type == ActionType.DEVICE_TIMER ||
                type == ActionType.DEVICE_DND || type == ActionType.WAIT_DELAY
            ) {
                obj.put("val", action.valueInt)
            }
            arr.put(obj)
        }
        return arr
    }

    /**
     * Computes exact NFC Forum NDEF record byte size for a single record without relying on Android framework stubs,
     * allowing deterministic validation in both runtime Android and pure JVM unit tests.
     */
    fun computeNdefRecordBytes(typeBytes: Int, payloadBytes: Int, idBytes: Int = 0): Int {
        val shortRecord = payloadBytes <= 255
        val flagsByte = 1
        val typeLenByte = 1
        val payloadLenBytes = if (shortRecord) 1 else 4
        val idLenByte = if (idBytes > 0) 1 else 0
        return flagsByte + typeLenByte + payloadLenBytes + idLenByte + typeBytes + idBytes + payloadBytes
    }

    /**
     * Computes NFC Forum Type 2 Tag TLV wrapper overhead:
     * 1 byte NDEF TLV tag (0x03) + (1 byte length if <= 254, else 3 bytes 0xFF LL LL) + 1 byte Terminator TLV (0xFE).
     */
    fun computeTlvOverhead(ndefMessageBytes: Int): Int {
        val lengthFieldBytes = if (ndefMessageBytes <= 254) 1 else 3
        return 1 + lengthFieldBytes + 1
    }

    /**
     * Validates raw JSON syntax, minifies it, and calculates exact NTAG215 NDEF byte budget.
     */
    fun validateJsonPayload(
        rawJson: String,
        includeAar: Boolean = false,
        aarPackageName: String = "",
        maxCapacityBytes: Int = Ntag215Constants.NTAG215_USABLE_NDEF_BYTES
    ): PayloadValidationResult {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            return PayloadValidationResult(
                validJson = false,
                withinCapacity = true,
                minifiedJson = "",
                jsonPayloadBytes = 0,
                mimeHeaderBytes = 0,
                aarBytes = 0,
                tlvOverheadBytes = 0,
                totalNdefBytes = 0,
                maxAllowedBytes = maxCapacityBytes,
                errorCode = Ntag215ErrorCode.PAYLOAD_EMPTY,
                errorMessage = "JSON payload is empty. Add actions or enter a valid JSON object."
            )
        }

        val minified = try {
            when {
                trimmed.startsWith("{") -> JSONObject(trimmed).toString()
                trimmed.startsWith("[") -> JSONArray(trimmed).toString()
                else -> throw JSONException("JSON payload must start with '{' or '['.")
            }
        } catch (e: Exception) {
            return PayloadValidationResult(
                validJson = false,
                withinCapacity = true,
                minifiedJson = trimmed,
                jsonPayloadBytes = trimmed.toByteArray(StandardCharsets.UTF_8).size,
                mimeHeaderBytes = 0,
                aarBytes = 0,
                tlvOverheadBytes = 0,
                totalNdefBytes = trimmed.toByteArray(StandardCharsets.UTF_8).size,
                maxAllowedBytes = maxCapacityBytes,
                errorCode = Ntag215ErrorCode.JSON_INVALID,
                errorMessage = "Invalid JSON: ${e.message ?: "Syntax error"}"
            )
        }

        val payloadBytes = minified.toByteArray(StandardCharsets.UTF_8).size
        val mimeTypeBytes = Ntag215Constants.TAPFLOW_MIME_TYPE.toByteArray(StandardCharsets.US_ASCII).size
        val mimeRecordTotal = computeNdefRecordBytes(typeBytes = mimeTypeBytes, payloadBytes = payloadBytes)
        val mimeHeaderOnly = mimeRecordTotal - payloadBytes

        val aarRecordTotal = if (includeAar && aarPackageName.isNotBlank()) {
            val aarTypeBytes = "android.com:pkg".toByteArray(StandardCharsets.US_ASCII).size
            val aarPkgBytes = aarPackageName.toByteArray(StandardCharsets.UTF_8).size
            computeNdefRecordBytes(typeBytes = aarTypeBytes, payloadBytes = aarPkgBytes)
        } else {
            0
        }

        val ndefMessageBytes = mimeRecordTotal + aarRecordTotal
        val tlvOverhead = computeTlvOverhead(ndefMessageBytes)
        val totalRequiredBytes = ndefMessageBytes + tlvOverhead
        val withinCapacity = totalRequiredBytes <= maxCapacityBytes

        val errorCode = if (!withinCapacity) {
            if (maxCapacityBytes == Ntag215Constants.NTAG215_USABLE_NDEF_BYTES) {
                Ntag215ErrorCode.PAYLOAD_EXCEEDS_504_BYTES
            } else {
                Ntag215ErrorCode.PAYLOAD_EXCEEDS_TAG_CAPACITY
            }
        } else null

        val errorMessage = if (!withinCapacity) {
            "Payload requires $totalRequiredBytes bytes (${totalRequiredBytes - maxCapacityBytes}B over the ${maxCapacityBytes}B target tag limit)."
        } else null

        val warningMessage = when {
            !withinCapacity -> null
            totalRequiredBytes >= (maxCapacityBytes * 0.85f).toInt() ->
                "Near tag capacity (${maxCapacityBytes - totalRequiredBytes}B remaining). Consider turning off AAR or shortening labels."
            else -> null
        }

        return PayloadValidationResult(
            validJson = true,
            withinCapacity = withinCapacity,
            minifiedJson = minified,
            jsonPayloadBytes = payloadBytes,
            mimeHeaderBytes = mimeHeaderOnly,
            aarBytes = aarRecordTotal,
            tlvOverheadBytes = tlvOverhead,
            totalNdefBytes = totalRequiredBytes,
            maxAllowedBytes = maxCapacityBytes,
            errorCode = errorCode,
            errorMessage = errorMessage,
            warningMessage = warningMessage
        )
    }

    /**
     * Validates a Universal Web Link (standard NFC Forum URI record) that works on ANY phone
     * (iPhone & Android) with ZERO app installed. Enforces RoutineExecutor SSRF/scheme checks
     * and exact 504-byte NTAG215 NDEF+TLV capacity.
     */
    fun validateUniversalUriPayload(
        url: String,
        maxCapacityBytes: Int = Ntag215Constants.NTAG215_USABLE_NDEF_BYTES
    ): PayloadValidationResult {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            return PayloadValidationResult(
                validJson = false,
                withinCapacity = true,
                minifiedJson = "",
                jsonPayloadBytes = 0,
                mimeHeaderBytes = 0,
                aarBytes = 0,
                tlvOverheadBytes = 0,
                totalNdefBytes = 0,
                maxAllowedBytes = maxCapacityBytes,
                errorCode = Ntag215ErrorCode.UNIVERSAL_URI_UNSUPPORTED,
                errorMessage = "Add an IFTTT Webhook or GET URL (or switch to Android TapNC mode for Kasa/Tapo)."
            )
        }

        val securityError = com.example.automation.RoutineExecutor.validateWebhookUrl(trimmed)
        if (securityError != null) {
            return PayloadValidationResult(
                validJson = false,
                withinCapacity = true,
                minifiedJson = trimmed,
                jsonPayloadBytes = trimmed.toByteArray(StandardCharsets.UTF_8).size,
                mimeHeaderBytes = 0,
                aarBytes = 0,
                tlvOverheadBytes = 0,
                totalNdefBytes = 0,
                maxAllowedBytes = maxCapacityBytes,
                errorCode = Ntag215ErrorCode.UNIVERSAL_URI_UNSUPPORTED,
                errorMessage = securityError
            )
        }

        // Standard NFC Forum RTD_URI prefix compression: https:// (0x04) or http:// (0x03)
        val stripped = when {
            trimmed.startsWith("https://www.", ignoreCase = true) -> trimmed.substring(12)
            trimmed.startsWith("http://www.", ignoreCase = true) -> trimmed.substring(11)
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed.substring(8)
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed.substring(7)
            else -> trimmed
        }
        val uriBodyBytes = 1 + stripped.toByteArray(StandardCharsets.UTF_8).size // 1-byte URI prefix ID + body
        val uriRecordTotal = computeNdefRecordBytes(typeBytes = 1, payloadBytes = uriBodyBytes) // type = "U" (1 byte)
        val headerOnly = uriRecordTotal - uriBodyBytes
        val tlvOverhead = computeTlvOverhead(uriRecordTotal)
        val totalRequiredBytes = uriRecordTotal + tlvOverhead
        val withinCapacity = totalRequiredBytes <= maxCapacityBytes

        val errorCode = if (!withinCapacity) {
            if (maxCapacityBytes == Ntag215Constants.NTAG215_USABLE_NDEF_BYTES) {
                Ntag215ErrorCode.PAYLOAD_EXCEEDS_504_BYTES
            } else {
                Ntag215ErrorCode.PAYLOAD_EXCEEDS_TAG_CAPACITY
            }
        } else null

        val warning = when {
            !withinCapacity -> null
            trimmed.contains("/with/key/", ignoreCase = true) || trimmed.contains("token=", ignoreCase = true) ->
                "Heads up: Universal web-link tags store the URL openly so any phone can open it without an app."
            else -> null
        }

        return PayloadValidationResult(
            validJson = true,
            withinCapacity = withinCapacity,
            minifiedJson = trimmed,
            jsonPayloadBytes = uriBodyBytes,
            mimeHeaderBytes = headerOnly,
            aarBytes = 0,
            tlvOverheadBytes = tlvOverhead,
            totalNdefBytes = totalRequiredBytes,
            maxAllowedBytes = maxCapacityBytes,
            errorCode = errorCode,
            errorMessage = if (!withinCapacity) {
                "URL requires $totalRequiredBytes bytes (${totalRequiredBytes - maxCapacityBytes}B over target tag capacity)."
            } else null,
            warningMessage = warning
        )
    }

    /**
     * Builds a standard NFC Forum Well-Known URI NdefMessage recognized natively by iOS & Android
     * with zero apps installed.
     */
    fun buildUniversalUriNdefMessage(url: String): NdefMessage {
        return NdefMessage(arrayOf(NdefRecord.createUri(url.trim())))
    }

    /**
     * Constructs the Android NdefMessage carrying the minified JSON MIME record and optional AAR.
     */
    fun buildNdefMessage(
        minifiedJson: String,
        includeAar: Boolean = false,
        aarPackageName: String = ""
    ): NdefMessage {
        val mimeRecord = NdefRecord.createMime(
            Ntag215Constants.TAPFLOW_MIME_TYPE,
            minifiedJson.toByteArray(StandardCharsets.UTF_8)
        )
        return if (includeAar && aarPackageName.isNotBlank()) {
            val aarRecord = NdefRecord.createApplicationRecord(aarPackageName)
            NdefMessage(arrayOf(mimeRecord, aarRecord))
        } else {
            NdefMessage(arrayOf(mimeRecord))
        }
    }

    /**
     * Parses a raw JSON string from an NFC tag into structured TapNC routine actions,
     * or wraps arbitrary custom JSON cleanly so it can be inspected and logged.
     */
    fun parseRoutineJson(rawJson: String): ParsedRoutinePayload? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.length > MAX_PARSEABLE_JSON_CHARS) {
            com.example.diagnostics.DebugLogStore.security(
                "Rejected oversized NFC JSON payload (${trimmed.length} chars > $MAX_PARSEABLE_JSON_CHARS max)"
            )
            return null
        }
        return try {
            if (!trimmed.startsWith("{")) {
                return ParsedRoutinePayload(
                    schemaVersion = 0,
                    routineName = "Custom JSON Array",
                    routineId = null,
                    actions = emptyList(),
                    rawJson = trimmed,
                    customGenericJson = true
                )
            }
            val root = JSONObject(trimmed)
            val version = root.optInt("v", 0)
            val name = root.optString("n").ifBlank {
                root.optString("name").ifBlank {
                    root.optString("routine").ifBlank { "Custom NTAG215 Payload" }
                }
            }
            val routineId = root.optString("id").ifBlank { null }
            val actionsArray = root.optJSONArray("a") ?: root.optJSONArray("actions")

            if (actionsArray == null) {
                // Support shorthand custom JSON objects with direct "googleHome" or "webhook" keys!
                val inferred = mutableListOf<RoutineActionData>()
                val gh = root.optString("googleHome").ifBlank { root.optString("google_home") }
                if (gh.isNotBlank()) {
                    inferred.add(RoutineActionData(type = ActionType.GOOGLE_HOME.name, label = "Google Home", target = gh))
                }
                val wh = root.optString("webhook").ifBlank { root.optString("url") }
                if (wh.isNotBlank()) {
                    inferred.add(
                        RoutineActionData(
                            type = ActionType.WEBHOOK.name,
                            label = "Webhook",
                            target = wh,
                            method = root.optString("method", "POST"),
                            payload = root.optString("body", "")
                        )
                    )
                }
                return ParsedRoutinePayload(
                    schemaVersion = version,
                    routineName = name,
                    routineId = routineId,
                    actions = inferred,
                    rawJson = trimmed,
                    customGenericJson = inferred.isEmpty()
                )
            }

            val parsedActions = parseActionsArray(actionsArray)
            val secondaryArray = root.optJSONArray("a2") ?: root.optJSONArray("secondaryActions")
            val parsedSecondary = if (secondaryArray != null) parseActionsArray(secondaryArray) else emptyList()
            val behaviorMode = com.example.automation.TagBehaviorMode.fromCodeSafe(root.optString("mode"))
            val startHour = root.optInt("sh", 21).coerceIn(0, 23)
            val endHour = root.optInt("eh", 6).coerceIn(0, 23)

            ParsedRoutinePayload(
                schemaVersion = if (version > 0) version else 1,
                routineName = name,
                routineId = routineId,
                actions = parsedActions,
                rawJson = trimmed,
                customGenericJson = false,
                behaviorMode = behaviorMode,
                secondaryActions = parsedSecondary,
                scheduleStartHour = startHour,
                scheduleEndHour = endHour
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseActionsArray(actionsArray: JSONArray): List<RoutineActionData> {
        val parsedActions = mutableListOf<RoutineActionData>()
        val limit = minOf(actionsArray.length(), MAX_ACTIONS_PER_ROUTINE)
        for (i in 0 until limit) {
            val item = actionsArray.optJSONObject(i) ?: continue
            val rawType = item.optString("t").ifBlank { item.optString("type") }
            val actionType = ActionType.fromNameSafe(rawType)
            parsedActions.add(
                RoutineActionData(
                    type = actionType.name,
                    label = item.optString("l").ifBlank { item.optString("label").ifBlank { actionType.displayLabel } }.take(64),
                    target = item.optString("u").ifBlank { item.optString("target").ifBlank { item.optString("url") } }.take(512),
                    method = item.optString("m").ifBlank { item.optString("method").ifBlank { "POST" } }.take(12),
                    payload = item.optString("b").ifBlank { item.optString("payload").ifBlank { item.optString("body") } }.take(1024),
                    authHeader = item.optString("h").ifBlank { item.optString("authHeader") }.take(256),
                    valueInt = item.optLong("val", item.optLong("value", 0L))
                )
            )
        }
        return parsedActions
    }

    /**
     * Extracts JSON payload from an NdefMessage (prefers TapFlow MIME record, falls back to any JSON MIME or Text record).
     */
    fun extractJsonFromNdefMessage(message: NdefMessage?): Pair<String?, String?> {
        if (message == null || message.records.isEmpty()) return null to null

        // 1. Prefer exact TapFlow MIME record
        for (record in message.records) {
            if (record.tnf == NdefRecord.TNF_MIME_MEDIA) {
                val mime = String(record.type, StandardCharsets.US_ASCII)
                if (mime.equals(Ntag215Constants.TAPFLOW_MIME_TYPE, ignoreCase = true) ||
                    mime.contains("json", ignoreCase = true)
                ) {
                    val text = String(record.payload, StandardCharsets.UTF_8)
                    return mime to text
                }
            }
        }

        // 2. Fallback: Well-known Text record containing JSON
        for (record in message.records) {
            if (record.tnf == NdefRecord.TNF_WELL_KNOWN && record.type.contentEquals(NdefRecord.RTD_TEXT)) {
                val payload = record.payload
                if (payload.isNotEmpty()) {
                    val status = payload[0].toInt()
                    val isUtf16 = (status and 0x80) != 0
                    val langLen = status and 0x3F
                    if (payload.size > 1 + langLen) {
                        val charset = if (isUtf16) StandardCharsets.UTF_16 else StandardCharsets.UTF_8
                        val text = String(payload, 1 + langLen, payload.size - 1 - langLen, charset)
                        return "text/plain" to text
                    }
                }
            }
        }

        // 3. Fallback: URI record (Universal Web Link tags)
        for (record in message.records) {
            val uri = record.toUri()
            if (uri != null) {
                val uriText = uri.toString()
                val looksLikeWebhook = isTrustedWebhookUri(uriText)
                val synthetic = JSONObject().apply {
                    put("v", 1)
                    put("n", if (looksLikeWebhook) "Universal NFC Tag" else "NFC Web Link Tag")
                    put("a", JSONArray().put(JSONObject().apply {
                        if (looksLikeWebhook) {
                            put("t", ActionType.WEBHOOK.shortCode)
                            put("l", "Trigger Web Link")
                            put("u", uriText)
                            put("m", "GET")
                        } else {
                            put("t", ActionType.GOOGLE_HOME.shortCode)
                            put("l", "Open URI")
                            put("u", uriText)
                        }
                    }))
                }.toString()
                return "text/uri-list" to synthetic
            }
        }

        return null to null
    }

    /**
     * Strictly verifies host & path via URI parsing before classifying a scanned NFC URI record
     * as an automatic GET webhook (prevents query-string or external-host spoofing).
     */
    internal fun isTrustedWebhookUri(uriText: String): Boolean {
        if (com.example.automation.RoutineExecutor.validateWebhookUrl(uriText) != null) return false
        val parsed = try {
            java.net.URI(uriText.trim())
        } catch (_: Exception) {
            return false
        }
        val scheme = parsed.scheme?.lowercase().orEmpty()
        val host = parsed.host?.trim()?.lowercase()?.trim('[', ']').orEmpty()
        val path = parsed.path.orEmpty().lowercase()
        if (scheme == "https" && host == "maker.ifttt.com" && path.startsWith("/trigger/")) {
            return true
        }
        if ((scheme == "http" || scheme == "https") &&
            com.example.automation.RoutineExecutor.isPrivateLanHost(host) &&
            (path.startsWith("/relay/") || path.startsWith("/api/webhook/") || path == "/cm")
        ) {
            return true
        }
        return false
    }

    fun formatUidHex(bytes: ByteArray?): String {
        if (bytes == null || bytes.isEmpty()) return "UNKNOWN"
        return bytes.joinToString(":") { b -> "%02X".format(b.toInt() and 0xFF) }
    }

    fun validateNtag215Password(password: String): ByteArray? {
        val bytes = password.toByteArray(StandardCharsets.US_ASCII)
        if (bytes.size != 4) return null
        return bytes
    }
}
