package com.example.automation

import com.example.data.ActionType
import com.example.data.RoutineActionData
import com.example.data.RoutineDocument
import com.example.nfc.Ntag215PayloadCodec
import com.example.nfc.RoutineSchemaValidator
import com.example.nfc.SchemaValidationStatus
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class BackupExportResult(
    val json: String,
    val routineCount: Int,
    val strippedSecretsCount: Int
)

data class RestorableRoutine(
    val name: String,
    val room: String,
    val iconKey: String,
    val description: String,
    val actions: List<RoutineActionData>,
    val compactJson: String,
    val estimatedBytes: Int
)

sealed interface BackupImportResult {
    data class Success(
        val routines: List<RestorableRoutine>,
        val skippedInvalidCount: Int
    ) : BackupImportResult

    data class Failure(val reason: String) : BackupImportResult
}

/**
 * Privacy-safe JSON backup & restore codec for TapNC routines.
 *
 * Security invariants:
 * - Export NEVER includes Keystore secrets (Tapo login, Home Assistant / SmartThings / Hubitat /
 *   SwitchBot tokens, AI API keys), Firebase UIDs, or personal email addresses.
 * - Export automatically scrubs inline HTTP auth headers (`h`), IFTTT Maker keys (`/with/key/...`),
 *   query-string secrets (`token=`, `access_token=`, `api_key=`), and embedded `user:pass@` URLs.
 * - Import strictly caps file size (256 KB) and routine count (50), validates every action against
 *   TapNC's security rules (no unsafe schemes, no loopback/metadata hosts, no blocked packages),
 *   and drops malformed or hostile entries cleanly.
 */
object RoutineBackupCodec {

    const val BACKUP_FORMAT_ID = "tapnc_routines_backup"
    const val BACKUP_VERSION = 1
    const val MAX_BACKUP_BYTES = 256 * 1024
    const val MAX_IMPORT_ROUTINES = 50

    private val IFTTT_KEY_REGEX = Regex("(/with/key/)[^/?#\\s]+", RegexOption.IGNORE_CASE)
    private val QUERY_SECRET_REGEX = Regex("([?&](?:token|access_token|api_key|apikey|key|auth)=)[^&#\\s]+", RegexOption.IGNORE_CASE)
    private val USERINFO_REGEX = Regex("^([A-Za-z][A-Za-z0-9+.-]*://)[^/@\\s]+@")

    fun exportPrivacySafeBackup(routines: List<RoutineDocument>): BackupExportResult {
        var strippedCount = 0
        val routinesArray = JSONArray()

        routines.take(MAX_IMPORT_ROUTINES).forEach { routine ->
            val sanitizedActions = routine.parsedActions().take(12).map { action ->
                val (cleanAction, strippedHere) = sanitizeActionForExport(action)
                strippedCount += strippedHere
                cleanAction
            }
            val cleanCompactJson = Ntag215PayloadCodec.buildCompactRoutineJson(
                routineName = routine.name.trim().ifBlank { "Untitled Scene" }.take(60),
                actions = sanitizedActions
            )
            val validation = Ntag215PayloadCodec.validateJsonPayload(cleanCompactJson, includeAar = false)

            val actionsJson = JSONArray()
            sanitizedActions.forEach { act ->
                actionsJson.put(
                    JSONObject().apply {
                        put("type", act.type)
                        put("label", act.label.take(40))
                        put("target", act.target.take(300))
                        put("method", act.method.ifBlank { "POST" })
                        if (act.payload.isNotBlank()) put("payload", act.payload.take(256))
                        if (act.valueInt != 0L) put("valueInt", act.valueInt)
                    }
                )
            }

            routinesArray.put(
                JSONObject().apply {
                    put("name", routine.name.trim().ifBlank { "Untitled Scene" }.take(60))
                    put("room", routine.room.trim().ifBlank { "Living Room" }.take(40))
                    put("iconKey", routine.iconKey.trim().ifBlank { "home" }.take(32))
                    put("description", routine.description.trim().take(200))
                    put("compactJson", cleanCompactJson)
                    put("estimatedBytes", validation.totalNdefBytes)
                    put("actions", actionsJson)
                }
            )
        }

        val isoNow = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())

        val root = JSONObject().apply {
            put("format", BACKUP_FORMAT_ID)
            put("version", BACKUP_VERSION)
            put("privacyMode", "secrets_stripped")
            put("exportedAt", isoNow)
            put("routineCount", routinesArray.length())
            put("routines", routinesArray)
        }

        return BackupExportResult(
            json = root.toString(2),
            routineCount = routinesArray.length(),
            strippedSecretsCount = strippedCount
        )
    }

    internal fun sanitizeActionForExport(action: RoutineActionData): Pair<RoutineActionData, Int> {
        var stripped = 0
        var cleanTarget = action.target.trim()

        if (USERINFO_REGEX.containsMatchIn(cleanTarget)) {
            cleanTarget = USERINFO_REGEX.replace(cleanTarget, "$1")
            stripped++
        }
        if (IFTTT_KEY_REGEX.containsMatchIn(cleanTarget)) {
            cleanTarget = IFTTT_KEY_REGEX.replace(cleanTarget, "$1REDACTED_KEY")
            stripped++
        }
        if (QUERY_SECRET_REGEX.containsMatchIn(cleanTarget)) {
            cleanTarget = QUERY_SECRET_REGEX.replace(cleanTarget, "$1REDACTED")
            stripped++
        }

        val cleanAuthHeader = if (action.authHeader.isNotBlank()) {
            stripped++
            ""
        } else {
            ""
        }

        return action.copy(
            target = cleanTarget,
            authHeader = cleanAuthHeader
        ) to stripped
    }

    fun parseBackupForImport(
        rawJson: String,
        ownPackageName: String = "com.aistudio.tapflow.qkznvx"
    ): BackupImportResult {
        if (rawJson.isBlank()) {
            return BackupImportResult.Failure("Backup file is empty.")
        }
        if (rawJson.toByteArray(Charsets.UTF_8).size > MAX_BACKUP_BYTES) {
            return BackupImportResult.Failure("Backup file is too large (max 256 KB).")
        }

        val root = runCatching { JSONObject(rawJson.trim()) }.getOrNull()
            ?: return BackupImportResult.Failure("File is not valid JSON.")

        if (root.optString("format") != BACKUP_FORMAT_ID) {
            return BackupImportResult.Failure("Unrecognized backup format. Pick a TapNC backup JSON file.")
        }
        val version = root.optInt("version", 0)
        if (version !in 1..BACKUP_VERSION) {
            return BackupImportResult.Failure("Unsupported backup version ($version).")
        }

        val arr = root.optJSONArray("routines")
            ?: return BackupImportResult.Failure("Backup file contains no routines list.")
        if (arr.length() == 0) {
            return BackupImportResult.Failure("Backup file has 0 routines to restore.")
        }

        val restorable = mutableListOf<RestorableRoutine>()
        var skipped = 0

        for (i in 0 until minOf(arr.length(), MAX_IMPORT_ROUTINES)) {
            val obj = arr.optJSONObject(i)
            if (obj == null) {
                skipped++
                continue
            }
            val name = obj.optString("name").trim().take(60)
            if (name.isBlank()) {
                skipped++
                continue
            }
            val room = obj.optString("room").trim().take(40).ifBlank { "Living Room" }
            val iconKey = obj.optString("iconKey").trim().take(32).ifBlank { "home" }
            val description = obj.optString("description").trim().take(200)

            val actionsArr = obj.optJSONArray("actions")
            val parsedActions = mutableListOf<RoutineActionData>()
            if (actionsArr != null) {
                for (j in 0 until minOf(actionsArr.length(), 12)) {
                    val actObj = actionsArr.optJSONObject(j) ?: continue
                    val rawType = actObj.optString("type").trim()
                    val type = ActionType.fromNameSafe(rawType)
                    val rawTarget = actObj.optString("target").trim().take(300)
                    val safeAction = RoutineActionData(
                        type = type.name,
                        label = actObj.optString("label").trim().take(40).ifBlank { type.displayLabel },
                        target = rawTarget,
                        method = actObj.optString("method").trim().uppercase().take(8).ifBlank { "POST" },
                        payload = actObj.optString("payload").trim().take(256),
                        authHeader = "", // Never import raw auth headers from external files
                        valueInt = actObj.optLong("valueInt", 0L).coerceIn(0L, 86400L)
                    )
                    parsedActions += safeAction
                }
            }

            if (parsedActions.isEmpty()) {
                skipped++
                continue
            }

            val compact = Ntag215PayloadCodec.buildCompactRoutineJson(
                routineName = name,
                actions = parsedActions
            )
            val schemaReport = RoutineSchemaValidator.validate(
                rawJson = compact,
                includeAar = false,
                aarPackageName = ownPackageName
            )
            if (schemaReport.status == SchemaValidationStatus.INVALID) {
                skipped++
                continue
            }

            val validation = Ntag215PayloadCodec.validateJsonPayload(compact, includeAar = false)
            restorable += RestorableRoutine(
                name = name,
                room = room,
                iconKey = iconKey,
                description = description,
                actions = parsedActions,
                compactJson = compact,
                estimatedBytes = validation.totalNdefBytes
            )
        }

        if (restorable.isEmpty()) {
            return BackupImportResult.Failure("No valid, safe routines found in this backup file.")
        }

        return BackupImportResult.Success(
            routines = restorable,
            skippedInvalidCount = skipped
        )
    }
}
