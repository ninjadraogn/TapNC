package com.example.nfc

import com.example.automation.EspHomeLanController
import com.example.automation.RoutineExecutor
import com.example.automation.TapoLanController
import com.example.automation.WakeOnLanController
import com.example.data.ActionType
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI

enum class RoutineSchemaProfile(
    val displayLabel: String,
    val shortLabel: String,
    val summary: String
) {
    AUTO_DETECT(
        displayLabel = "All Platforms (Auto)",
        shortLabel = "Auto",
        summary = "Validates root TapNC routine schema and every detected smart home platform action."
    ),
    GOOGLE_HOME(
        displayLabel = "Google Home",
        shortLabel = "Google Home",
        summary = "Requires Google Home / Assistant actions (gh) with safe googlehome://, assistant://, voice://, or https:// deep links."
    ),
    WEBHOOK(
        displayLabel = "Webhooks (HTTP / IFTTT / Shelly / Hue / WLED)",
        shortLabel = "Webhook",
        summary = "Requires HTTP(S) webhook actions (wh) with valid HTTP methods, SSRF-safe URLs, safe headers, and valid JSON bodies."
    ),
    HOME_ASSISTANT(
        displayLabel = "Home Assistant",
        shortLabel = "Home Assistant",
        summary = "Checks ha://call/<domain>/<service>?entity=..., ha://tag/<id>, Companion tag URLs, or /api/webhook/ endpoints."
    ),
    ALEXA(
        displayLabel = "Amazon Alexa",
        shortLabel = "Alexa",
        summary = "Checks alexa://voicemonkey/<device_id>[?text=...] or alexa://app actions with zero embedded secrets."
    ),
    SMART_HUBS(
        displayLabel = "SmartThings / Hubitat / openHAB",
        shortLabel = "Hubs",
        summary = "Checks st://device|scene/..., hubitat://<id>/<cmd>, and openhab://<lan_host>/<item>/<cmd> actions."
    ),
    LOCAL_LAN(
        displayLabel = "Local LAN (Kasa, Tapo, Roku, Sonos, ESPHome, SwitchBot, WoL)",
        shortLabel = "Local LAN",
        summary = "Checks private-LAN device URIs (kasa://, tapo://, roku://, sonos://, esphome://, switchbot://, wol://)."
    ),
    DEVICE_UTILITIES(
        displayLabel = "Android Device Actions",
        shortLabel = "Device",
        summary = "Checks vol, dnd, set, app, and tmr actions including volume ranges, package safety, and timer bounds."
    )
}

enum class SchemaSeverity {
    ERROR,
    WARNING,
    PASS
}

enum class SchemaValidationStatus {
    VALID,
    VALID_WITH_WARNINGS,
    INVALID
}

data class SchemaCheckItem(
    val severity: SchemaSeverity,
    val jsonPath: String,
    val ruleTitle: String,
    val message: String,
    val fixHint: String? = null
)

data class SchemaRootSummary(
    val schemaVersion: Int?,
    val routineName: String?,
    val behaviorMode: String,
    val primaryActionCount: Int,
    val secondaryActionCount: Int,
    val usesShorthandFormat: Boolean
)

data class SchemaValidationReport(
    val status: SchemaValidationStatus,
    val profile: RoutineSchemaProfile,
    val targetTagProfile: NfcTagProfile,
    val detectedPlatforms: List<String>,
    val rootSummary: SchemaRootSummary?,
    val capacityResult: PayloadValidationResult,
    val checks: List<SchemaCheckItem>,
    val formattedJson: String?,
    val minifiedJson: String?
) {
    val errorCount: Int get() = checks.count { it.severity == SchemaSeverity.ERROR }
    val warningCount: Int get() = checks.count { it.severity == SchemaSeverity.WARNING }
    val passCount: Int get() = checks.count { it.severity == SchemaSeverity.PASS }
}

data class SchemaSampleTemplate(
    val id: String,
    val label: String,
    val profile: RoutineSchemaProfile,
    val json: String
)

/**
 * Pure-Kotlin JSON Schema Validator for TapNC NFC routine payloads across Google Home,
 * HTTP Webhooks, Home Assistant, Amazon Alexa, SmartThings, Hubitat, openHAB, local-LAN
 * devices, and Android device utility actions.
 */
object RoutineSchemaValidator {

    private val ALLOWED_ROOT_KEYS = setOf(
        "v", "n", "name", "routine", "id", "mode", "sh", "eh",
        "a", "actions", "a2", "secondaryActions",
        "googleHome", "google_home", "webhook", "url", "method", "body"
    )
    private val ALLOWED_ACTION_KEYS = setOf(
        "t", "type", "l", "label", "u", "target", "url",
        "m", "method", "b", "payload", "body", "h", "authHeader", "val", "value"
    )
    private val ALLOWED_ACTION_CODES = ActionType.entries.flatMap {
        listOf(it.shortCode.lowercase(), it.name.lowercase())
    }.toSet()
    private val ALLOWED_BEHAVIOR_MODES = setOf("std", "tog", "tgl", "tod", "standard", "toggle", "time_of_day")
    private val ALLOWED_HTTP_METHODS = setOf("GET", "POST", "PUT", "PATCH", "DELETE")
    private val ALLOWED_VOLUME_STREAMS = setOf("media", "ring", "alarm", "notification")
    private val ALLOWED_SETTINGS_TARGETS = setOf("wifi", "bluetooth", "nfc", "sound")

    private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9_.\\-]{1,120}$")
    private val SAFE_DOMAIN_REGEX = Regex("^[a-z0-9_]{1,40}$")
    private val SAFE_ROKU_KEY_REGEX = Regex("^[A-Za-z0-9_]{1,32}$")
    private val SAFE_ROKU_APP_REGEX = Regex("^[0-9]{1,12}$")
    private val SAFE_OPENHAB_ITEM_REGEX = Regex("^[A-Za-z0-9_]{1,80}$")
    private val SAFE_OPENHAB_CMD_REGEX = Regex("^[A-Za-z0-9_,.\\-]{1,40}$")
    private val SAFE_HUBITAT_ID_REGEX = Regex("^[0-9]{1,10}$")
    private val SAFE_SWITCHBOT_ID_REGEX = Regex("^[A-Fa-f0-9\\-]{6,40}$")
    private val SAFE_SWITCHBOT_CMD_REGEX = Regex("^[A-Za-z0-9_]{1,40}$")
    private val SAFE_SWITCHBOT_PARAM_REGEX = Regex("^[A-Za-z0-9_,.:\\-]{1,64}$")
    private val SONOS_COMMANDS = setOf("play", "pause", "mute", "unmute", "next", "prev", "vol", "volume")
    private val SIMPLE_ON_OFF_TOGGLE = setOf("on", "off", "toggle")
    private val INLINE_SECRET_REGEX = Regex(
        "(/with/key/|bearer\\s+|access_token=|api_key=|apikey=|\\bsk-(?:proj|ant|or-v1)?-[A-Za-z0-9_\\-]{8,}|\\bAIza[0-9A-Za-z_\\-]{16,})",
        RegexOption.IGNORE_CASE
    )
    private val EMBEDDED_USERINFO_REGEX = Regex("^[A-Za-z][A-Za-z0-9+.-]*://[^/\\s]+@")

    /**
     * Returns true when raw routine JSON appears to contain embedded secrets, auth headers, or user:pass@.
     * Used by the UI to flag clipboard copies as sensitive on Android 13+.
     */
    fun containsEmbeddedSecret(rawJson: String): Boolean {
        if (rawJson.isBlank()) return false
        if (INLINE_SECRET_REGEX.containsMatchIn(rawJson)) return true
        val root = runCatching { JSONObject(rawJson.trim()) }.getOrNull() ?: return false
        val arrays = listOfNotNull(
            root.optJSONArray("a"),
            root.optJSONArray("actions"),
            root.optJSONArray("a2"),
            root.optJSONArray("secondaryActions")
        )
        for (arr in arrays) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("h").isNotBlank() || obj.optString("authHeader").isNotBlank()) return true
                val target = obj.optString("u").ifBlank { obj.optString("target").ifBlank { obj.optString("url") } }
                if (INLINE_SECRET_REGEX.containsMatchIn(target) || EMBEDDED_USERINFO_REGEX.containsMatchIn(target.trim())) {
                    return true
                }
            }
        }
        return false
    }

    val SAMPLE_TEMPLATES: List<SchemaSampleTemplate> = listOf(
        SchemaSampleTemplate(
            id = "google_home",
            label = "Google Home",
            profile = RoutineSchemaProfile.GOOGLE_HOME,
            json = """{"v":1,"n":"Bedtime Scene","a":[{"t":"gh","l":"Google Home","u":"googlehome://routines"},{"t":"vol","l":"Quiet Media","u":"media","val":15}]}"""
        ),
        SchemaSampleTemplate(
            id = "home_assistant",
            label = "Home Assistant",
            profile = RoutineSchemaProfile.HOME_ASSISTANT,
            json = """{"v":1,"n":"Nightstand","mode":"tog","a":[{"t":"wh","l":"Lamp Off","u":"ha://call/light/turn_off?entity=light.bedroom"}],"a2":[{"t":"wh","l":"Lamp On","u":"ha://call/light/turn_on?entity=light.bedroom"}]}"""
        ),
        SchemaSampleTemplate(
            id = "webhook",
            label = "Webhook",
            profile = RoutineSchemaProfile.WEBHOOK,
            json = """{"v":1,"n":"Desk Lamp","a":[{"t":"wh","l":"WLED Toggle","u":"http://192.168.1.70/json/state","m":"POST","b":"{\"on\":\"t\"}"}]}"""
        ),
        SchemaSampleTemplate(
            id = "alexa",
            label = "Alexa",
            profile = RoutineSchemaProfile.ALEXA,
            json = """{"v":1,"n":"Alexa Goodnight","a":[{"t":"wh","l":"Bedtime Routine","u":"alexa://voicemonkey/bedroom-routine?text=Goodnight"}]}"""
        ),
        SchemaSampleTemplate(
            id = "smart_hubs",
            label = "SmartThings / Hubitat",
            profile = RoutineSchemaProfile.SMART_HUBS,
            json = """{"v":1,"n":"Living Room","a":[{"t":"wh","l":"SmartThings Lamp","u":"st://device/dev-uuid-1234/toggle"},{"t":"wh","l":"Hubitat Hall","u":"hubitat://42/toggle"}]}"""
        ),
        SchemaSampleTemplate(
            id = "local_lan",
            label = "Local LAN",
            profile = RoutineSchemaProfile.LOCAL_LAN,
            json = """{"v":1,"n":"Movie Night","a":[{"t":"wh","l":"Kasa Lamp","u":"kasa://192.168.1.42/toggle"},{"t":"wh","l":"Roku Netflix","u":"roku://192.168.1.80/launch/12"},{"t":"wh","l":"Sonos Play","u":"sonos://192.168.1.90/play"}]}"""
        )
    )

    fun validate(
        rawJson: String,
        profile: RoutineSchemaProfile = RoutineSchemaProfile.AUTO_DETECT,
        targetTagProfile: NfcTagProfile = NfcTagProfile.NTAG215,
        includeAar: Boolean = targetTagProfile != NfcTagProfile.NTAG213,
        aarPackageName: String = "com.aistudio.tapflow.qkznvx"
    ): SchemaValidationReport {
        val ownPkg = aarPackageName.ifBlank { "com.aistudio.tapflow.qkznvx" }
        val checks = mutableListOf<SchemaCheckItem>()
        val detectedPlatforms = linkedSetOf<String>()
        val trimmed = rawJson.trim()

        val capacity = Ntag215PayloadCodec.validateJsonPayload(
            rawJson = rawJson,
            includeAar = includeAar,
            aarPackageName = aarPackageName,
            maxCapacityBytes = targetTagProfile.capacityBytes
        )

        if (trimmed.isEmpty()) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$",
                ruleTitle = "JSON Payload Required",
                message = "Payload is empty. Paste a routine JSON object or load a platform sample.",
                fixHint = "Start with {\"v\":1,\"n\":\"My Routine\",\"a\":[...]}."
            )
            return buildReport(profile, targetTagProfile, detectedPlatforms, null, capacity, checks, null, null)
        }

        if (trimmed.length > Ntag215PayloadCodec.MAX_PARSEABLE_JSON_CHARS) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$",
                ruleTitle = "Maximum Payload Size Cap",
                message = "Payload is ${trimmed.length} characters, exceeding TapNC's ${Ntag215PayloadCodec.MAX_PARSEABLE_JSON_CHARS}-character safety limit.",
                fixHint = "Shorten labels or split actions across multiple tags."
            )
        }

        val root = try {
            if (!trimmed.startsWith("{")) {
                checks += SchemaCheckItem(
                    severity = SchemaSeverity.ERROR,
                    jsonPath = "$",
                    ruleTitle = "Root JSON Object Required",
                    message = "Smart home routine payloads must be a JSON object starting with '{', not an array or primitive.",
                    fixHint = "Wrap actions inside {\"v\":1,\"n\":\"Scene\",\"a\":[...]}."
                )
                return buildReport(profile, targetTagProfile, detectedPlatforms, null, capacity, checks, null, null)
            }
            JSONObject(trimmed)
        } catch (e: JSONException) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$",
                ruleTitle = "JSON Syntax Error",
                message = e.message ?: "Malformed JSON syntax.",
                fixHint = "Check for missing quotes, trailing commas, or unclosed braces."
            )
            return buildReport(profile, targetTagProfile, detectedPlatforms, null, capacity, checks, null, null)
        }

        checks += SchemaCheckItem(
            severity = SchemaSeverity.PASS,
            jsonPath = "$",
            ruleTitle = "JSON Syntax",
            message = "Valid JSON object parsed cleanly."
        )

        val formatted = runCatching { root.toString(2) }.getOrNull()
        val minified = root.toString()

        // 1. Check unknown root fields
        val rootKeys = root.keys().asSequence().toList()
        val unknownRootKeys = rootKeys.filter { it !in ALLOWED_ROOT_KEYS }
        if (unknownRootKeys.isNotEmpty()) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.WARNING,
                jsonPath = "$",
                ruleTitle = "Unrecognized Root Keys",
                message = "Unused keys waste NFC tag bytes and are ignored at runtime: ${unknownRootKeys.joinToString(", ")}.",
                fixHint = "Remove unrecognized keys or use standard schema fields (v, n, mode, sh, eh, a, a2)."
            )
        }

        // 2. Schema version (`v`)
        val versionValue = if (root.has("v")) root.opt("v") else null
        val parsedVersion = when (versionValue) {
            is Number -> versionValue.toInt()
            else -> null
        }
        when {
            !root.has("v") -> checks += SchemaCheckItem(
                severity = SchemaSeverity.WARNING,
                jsonPath = "$.v",
                ruleTitle = "Schema Version Missing",
                message = "Recommended field 'v' is omitted; TapNC defaults to version 1.",
                fixHint = "Add \"v\":1 to pin routine schema v1."
            )
            parsedVersion != 1 -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$.v",
                ruleTitle = "Unsupported Schema Version",
                message = "Expected integer version 1, found '$versionValue'.",
                fixHint = "Set \"v\":1."
            )
            else -> checks += SchemaCheckItem(
                severity = SchemaSeverity.PASS,
                jsonPath = "$.v",
                ruleTitle = "Schema Version",
                message = "TapNC routine schema v1."
            )
        }

        // 3. Routine name (`n` / `name` / `routine`)
        val nameKey = listOf("n", "name", "routine").firstOrNull { root.has(it) }
        val routineName = nameKey?.let { root.optString(it).trim() }.orEmpty()
        when {
            routineName.isBlank() -> checks += SchemaCheckItem(
                severity = SchemaSeverity.WARNING,
                jsonPath = "$.n",
                ruleTitle = "Routine Name Missing",
                message = "No routine name ('n') specified; TapNC will display a generic fallback label.",
                fixHint = "Add a short label like \"n\":\"Bedroom Lamp\"."
            )
            routineName.length > 64 -> checks += SchemaCheckItem(
                severity = SchemaSeverity.WARNING,
                jsonPath = "$.$nameKey",
                ruleTitle = "Long Routine Name",
                message = "Routine name is ${routineName.length} chars; long names consume precious NFC tag memory.",
                fixHint = "Keep 'n' under 40 characters."
            )
            else -> checks += SchemaCheckItem(
                severity = SchemaSeverity.PASS,
                jsonPath = "$.$nameKey",
                ruleTitle = "Routine Name",
                message = "Named \"$routineName\"."
            )
        }

        // 4. Behavior mode (`mode`, `sh`, `eh`)
        val rawMode = root.optString("mode", "").trim()
        val normalizedMode = if (rawMode.isEmpty()) "std" else rawMode.lowercase()
        if (rawMode.isNotEmpty() && normalizedMode !in ALLOWED_BEHAVIOR_MODES) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$.mode",
                ruleTitle = "Invalid Behavior Mode",
                message = "Unknown mode '$rawMode'. Allowed values: std, tog, tod.",
                fixHint = "Use \"mode\":\"tog\" for Toggle or \"mode\":\"tod\" for Time-of-Day."
            )
        }
        val isToggleMode = normalizedMode == "tog" || normalizedMode == "tgl" || normalizedMode == "toggle"
        val isTimeMode = normalizedMode == "tod" || normalizedMode == "time_of_day"

        if (isTimeMode) {
            validateScheduleHour(root, "sh", "Schedule Start Hour", checks)
            validateScheduleHour(root, "eh", "Schedule End Hour", checks)
        }

        // 5. Actions (`a` / `actions` or shorthand `googleHome` / `webhook`)
        val primaryKey = when {
            root.has("a") -> "a"
            root.has("actions") -> "actions"
            else -> null
        }
        val secondaryKey = when {
            root.has("a2") -> "a2"
            root.has("secondaryActions") -> "secondaryActions"
            else -> null
        }

        val hasShorthandGh = root.optString("googleHome").isNotBlank() || root.optString("google_home").isNotBlank()
        val hasShorthandWh = root.optString("webhook").isNotBlank() || root.optString("url").isNotBlank()
        val usesShorthand = primaryKey == null && (hasShorthandGh || hasShorthandWh)

        val matchedProfileCategories = mutableSetOf<RoutineSchemaProfile>()
        var primaryCount = 0
        var secondaryCount = 0

        if (primaryKey != null) {
            val rawPrimary = root.opt(primaryKey)
            if (rawPrimary !is JSONArray) {
                checks += SchemaCheckItem(
                    severity = SchemaSeverity.ERROR,
                    jsonPath = "$.$primaryKey",
                    ruleTitle = "Actions Must Be an Array",
                    message = "'$primaryKey' must be a JSON array of action objects.",
                    fixHint = "Change \"$primaryKey\" to [{\"t\":\"wh\",\"u\":\"...\"}]."
                )
            } else {
                primaryCount = rawPrimary.length()
                validateActionsArray(
                    array = rawPrimary,
                    jsonPath = "$.$primaryKey",
                    ownPackageName = ownPkg,
                    checks = checks,
                    detectedPlatforms = detectedPlatforms,
                    matchedProfiles = matchedProfileCategories
                )
            }
        } else if (usesShorthand) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.WARNING,
                jsonPath = "$",
                ruleTitle = "Shorthand Routine Format",
                message = "Uses legacy shorthand keys (googleHome/webhook) instead of the structured 'a' actions array.",
                fixHint = "Use \"a\":[{\"t\":\"gh\",\"u\":\"...\"}] for full multi-action and Toggle support."
            )
            if (hasShorthandGh) {
                primaryCount++
                val ghVal = root.optString("googleHome").ifBlank { root.optString("google_home") }
                validateGoogleHomeAction(ghVal, "$.googleHome", checks, detectedPlatforms, matchedProfileCategories)
            }
            if (hasShorthandWh) {
                primaryCount++
                val whVal = root.optString("webhook").ifBlank { root.optString("url") }
                val method = root.optString("method", "POST")
                val body = root.optString("body", "")
                validateWebhookOrPlatformAction(
                    target = whVal,
                    method = method,
                    body = body,
                    authHeader = "",
                    basePath = "$.webhook",
                    checks = checks,
                    detectedPlatforms = detectedPlatforms,
                    matchedProfiles = matchedProfileCategories
                )
            }
        } else {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$.a",
                ruleTitle = "Missing Actions Array",
                message = "Routine has no 'a' (actions) array and no shorthand 'googleHome' or 'webhook' field.",
                fixHint = "Add \"a\":[{\"t\":\"gh\",\"l\":\"Scene\",\"u\":\"googlehome://routines\"}]."
            )
        }

        // Secondary actions (`a2` / `secondaryActions`)
        if (secondaryKey != null) {
            val rawSecondary = root.opt(secondaryKey)
            if (rawSecondary !is JSONArray) {
                checks += SchemaCheckItem(
                    severity = SchemaSeverity.ERROR,
                    jsonPath = "$.$secondaryKey",
                    ruleTitle = "Secondary Actions Must Be an Array",
                    message = "'$secondaryKey' must be a JSON array of action objects.",
                    fixHint = "Use \"a2\":[{\"t\":\"wh\",\"u\":\"...\"}]."
                )
            } else {
                secondaryCount = rawSecondary.length()
                if (!isToggleMode && !isTimeMode && secondaryCount > 0) {
                    checks += SchemaCheckItem(
                        severity = SchemaSeverity.WARNING,
                        jsonPath = "$.$secondaryKey",
                        ruleTitle = "Unused Secondary Actions",
                        message = "'$secondaryKey' has $secondaryCount action(s), but 'mode' is standard ('std') so they will never run.",
                        fixHint = "Set \"mode\":\"tog\" (Toggle) or \"mode\":\"tod\" (Schedule), or remove '$secondaryKey'."
                    )
                }
                validateActionsArray(
                    array = rawSecondary,
                    jsonPath = "$.$secondaryKey",
                    ownPackageName = ownPkg,
                    checks = checks,
                    detectedPlatforms = detectedPlatforms,
                    matchedProfiles = matchedProfileCategories
                )
            }
        } else if (isToggleMode || isTimeMode) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.WARNING,
                jsonPath = "$.a2",
                ruleTitle = "Secondary Actions Recommended",
                message = "Mode '$normalizedMode' is active without an 'a2' secondary action array; every tap will run 'a' only.",
                fixHint = "Add \"a2\":[...] for the alternate tap / outside-schedule actions."
            )
        }

        // 6. Selected Target Platform Profile Compliance Check
        if (profile != RoutineSchemaProfile.AUTO_DETECT) {
            if (profile in matchedProfileCategories) {
                checks += SchemaCheckItem(
                    severity = SchemaSeverity.PASS,
                    jsonPath = "$.a",
                    ruleTitle = "${profile.shortLabel} Specification Match",
                    message = "Contains valid ${profile.shortLabel} routine action(s)."
                )
            } else {
                checks += SchemaCheckItem(
                    severity = SchemaSeverity.ERROR,
                    jsonPath = "$.a",
                    ruleTitle = "No ${profile.shortLabel} Action Found",
                    message = "This payload does not contain any action matching the ${profile.displayLabel} specification.",
                    fixHint = profileFixHint(profile)
                )
            }
        }

        // 7. NFC Tag Capacity Check
        when {
            !capacity.withinCapacity -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$",
                ruleTitle = "${targetTagProfile.shortLabel} Capacity Exceeded",
                message = "Requires ${capacity.totalNdefBytes}B (${capacity.totalNdefBytes - capacity.maxAllowedBytes}B over ${targetTagProfile.capacityBytes}B limit).",
                fixHint = "Use short keys (t/l/u), shorten labels, disable AAR, or target a larger tag like NTAG216 (888B)."
            )
            capacity.warningMessage != null -> checks += SchemaCheckItem(
                severity = SchemaSeverity.WARNING,
                jsonPath = "$",
                ruleTitle = "Near ${targetTagProfile.shortLabel} Capacity",
                message = capacity.warningMessage,
                fixHint = "Shorten labels or remove optional keys to keep headroom."
            )
            else -> checks += SchemaCheckItem(
                severity = SchemaSeverity.PASS,
                jsonPath = "$",
                ruleTitle = "${targetTagProfile.shortLabel} Byte Budget",
                message = "Fits cleanly in ${capacity.totalNdefBytes} / ${capacity.maxAllowedBytes} bytes (${capacity.remainingBytes}B free)."
            )
        }

        val summary = SchemaRootSummary(
            schemaVersion = parsedVersion,
            routineName = routineName.ifBlank { null },
            behaviorMode = normalizedMode,
            primaryActionCount = primaryCount,
            secondaryActionCount = secondaryCount,
            usesShorthandFormat = usesShorthand
        )

        return buildReport(
            profile = profile,
            targetTagProfile = targetTagProfile,
            detectedPlatforms = detectedPlatforms,
            rootSummary = summary,
            capacity = capacity,
            checks = checks,
            formattedJson = formatted,
            minifiedJson = minified
        )
    }

    private fun validateScheduleHour(
        root: JSONObject,
        key: String,
        title: String,
        checks: MutableList<SchemaCheckItem>
    ) {
        if (!root.has(key)) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.WARNING,
                jsonPath = "$.$key",
                ruleTitle = "$title Missing",
                message = "Time-of-day mode ('tod') works best with explicit '$key' (0–23).",
                fixHint = "Add \"$key\":${if (key == "sh") 21 else 6}."
            )
            return
        }
        val raw = root.opt(key)
        val intVal = (raw as? Number)?.toInt()
        if (intVal == null || intVal !in 0..23) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$.$key",
                ruleTitle = "Invalid $title",
                message = "'$key' must be an integer hour between 0 and 23 (found '$raw').",
                fixHint = "Use a 24-hour value like 21 (9 PM) or 6 (6 AM)."
            )
        }
    }

    private fun validateActionsArray(
        array: JSONArray,
        jsonPath: String,
        ownPackageName: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        if (array.length() == 0) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = jsonPath,
                ruleTitle = "Empty Actions Array",
                message = "'$jsonPath' contains 0 actions.",
                fixHint = "Add at least one action object with 't' and 'u'."
            )
            return
        }
        if (array.length() > Ntag215PayloadCodec.MAX_ACTIONS_PER_ROUTINE) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = jsonPath,
                ruleTitle = "Too Many Actions",
                message = "'$jsonPath' has ${array.length()} actions; TapNC enforces a max of ${Ntag215PayloadCodec.MAX_ACTIONS_PER_ROUTINE} actions per routine.",
                fixHint = "Keep at most ${Ntag215PayloadCodec.MAX_ACTIONS_PER_ROUTINE} actions per array."
            )
        }

        val count = minOf(array.length(), Ntag215PayloadCodec.MAX_ACTIONS_PER_ROUTINE)
        for (i in 0 until count) {
            val itemPath = "$jsonPath[$i]"
            val obj = array.optJSONObject(i)
            if (obj == null) {
                checks += SchemaCheckItem(
                    severity = SchemaSeverity.ERROR,
                    jsonPath = itemPath,
                    ruleTitle = "Invalid Action Entry",
                    message = "Each element in '$jsonPath' must be a JSON object.",
                    fixHint = "Replace element $i with {\"t\":\"wh\",\"u\":\"...\"}."
                )
                continue
            }

            val unknownKeys = obj.keys().asSequence().filter { it !in ALLOWED_ACTION_KEYS }.toList()
            if (unknownKeys.isNotEmpty()) {
                checks += SchemaCheckItem(
                    severity = SchemaSeverity.WARNING,
                    jsonPath = itemPath,
                    ruleTitle = "Unrecognized Action Keys",
                    message = "Keys ignored by executor: ${unknownKeys.joinToString(", ")}.",
                    fixHint = "Use compact action keys: t, l, u, m, b, h, val."
                )
            }

            val rawType = obj.optString("t").ifBlank { obj.optString("type") }.trim()
            if (rawType.isEmpty()) {
                checks += SchemaCheckItem(
                    severity = SchemaSeverity.ERROR,
                    jsonPath = "$itemPath.t",
                    ruleTitle = "Missing Action Type",
                    message = "Action is missing required type field 't'.",
                    fixHint = "Set 't' to one of: gh, wh, vol, dnd, set, app, tmr."
                )
                continue
            }
            if (rawType.lowercase() !in ALLOWED_ACTION_CODES) {
                checks += SchemaCheckItem(
                    severity = SchemaSeverity.ERROR,
                    jsonPath = "$itemPath.t",
                    ruleTitle = "Unknown Action Type",
                    message = "Unsupported action type '$rawType'.",
                    fixHint = "Use gh (Google Home), wh (Webhook/Smart Home), vol, dnd, set, app, tmr, or dly."
                )
                continue
            }

            val actionType = ActionType.fromNameSafe(rawType)
            val target = obj.optString("u").ifBlank { obj.optString("target").ifBlank { obj.optString("url") } }.trim()
            val method = obj.optString("m").ifBlank { obj.optString("method").ifBlank { "POST" } }.trim()
            val body = obj.optString("b").ifBlank { obj.optString("payload").ifBlank { obj.optString("body") } }.trim()
            val authHeader = obj.optString("h").ifBlank { obj.optString("authHeader") }.trim()
            val hasVal = obj.has("val") || obj.has("value")
            val valRaw = if (obj.has("val")) obj.opt("val") else if (obj.has("value")) obj.opt("value") else null

            when (actionType) {
                ActionType.GOOGLE_HOME -> validateGoogleHomeAction(
                    target = target,
                    basePath = itemPath,
                    checks = checks,
                    detectedPlatforms = detectedPlatforms,
                    matchedProfiles = matchedProfiles
                )
                ActionType.WEBHOOK -> validateWebhookOrPlatformAction(
                    target = target,
                    method = method,
                    body = body,
                    authHeader = authHeader,
                    basePath = itemPath,
                    checks = checks,
                    detectedPlatforms = detectedPlatforms,
                    matchedProfiles = matchedProfiles
                )
                ActionType.DEVICE_VOLUME -> {
                    detectedPlatforms += "Android Volume"
                    matchedProfiles += RoutineSchemaProfile.DEVICE_UTILITIES
                    val stream = target.lowercase().ifBlank { "media" }
                    if (stream !in ALLOWED_VOLUME_STREAMS) {
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.ERROR,
                            jsonPath = "$itemPath.u",
                            ruleTitle = "Invalid Volume Stream",
                            message = "Unknown audio stream '$target'.",
                            fixHint = "Use one of: media, ring, alarm, notification."
                        )
                    }
                    val level = (valRaw as? Number)?.toInt()
                    if (!hasVal || level == null || level !in 0..100) {
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.ERROR,
                            jsonPath = "$itemPath.val",
                            ruleTitle = "Invalid Volume Level",
                            message = "Volume 'val' must be an integer from 0 to 100 (found '${valRaw ?: "missing"}').",
                            fixHint = "Set \"val\":20 for 20% volume."
                        )
                    } else {
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.PASS,
                            jsonPath = itemPath,
                            ruleTitle = "Device Volume Preset",
                            message = "Sets $stream volume to $level%."
                        )
                    }
                }
                ActionType.DEVICE_DND -> {
                    detectedPlatforms += "Do Not Disturb"
                    matchedProfiles += RoutineSchemaProfile.DEVICE_UTILITIES
                    val modeInt = (valRaw as? Number)?.toInt()
                    if (hasVal && (modeInt == null || modeInt !in 0..1)) {
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.ERROR,
                            jsonPath = "$itemPath.val",
                            ruleTitle = "Invalid DND Value",
                            message = "DND 'val' must be 1 (Enable) or 0 (Disable).",
                            fixHint = "Use \"val\":1 to turn on Do Not Disturb."
                        )
                    } else {
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.PASS,
                            jsonPath = itemPath,
                            ruleTitle = "Do Not Disturb Action",
                            message = "Valid Android DND toggle."
                        )
                    }
                }
                ActionType.DEVICE_SETTINGS -> {
                    detectedPlatforms += "Android Settings"
                    matchedProfiles += RoutineSchemaProfile.DEVICE_UTILITIES
                    val panel = target.lowercase()
                    if (panel !in ALLOWED_SETTINGS_TARGETS) {
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.ERROR,
                            jsonPath = "$itemPath.u",
                            ruleTitle = "Unknown Settings Target",
                            message = "Unsupported settings panel '$target'.",
                            fixHint = "Use one of: wifi, bluetooth, nfc, sound."
                        )
                    } else {
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.PASS,
                            jsonPath = itemPath,
                            ruleTitle = "Connectivity Settings",
                            message = "Opens Android $panel settings."
                        )
                    }
                }
                ActionType.DEVICE_APP -> {
                    detectedPlatforms += "App Launch"
                    matchedProfiles += RoutineSchemaProfile.DEVICE_UTILITIES
                    if (!RoutineExecutor.isSafeLaunchPackage(target, ownPackageName)) {
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.ERROR,
                            jsonPath = "$itemPath.u",
                            ruleTitle = "Unsafe or Invalid App Package",
                            message = "Package '$target' is malformed or blocked by TapNC's security policy.",
                            fixHint = "Use a valid Android application ID like com.spotify.music (installers & self-launch are blocked)."
                        )
                    } else {
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.PASS,
                            jsonPath = itemPath,
                            ruleTitle = "App Launch Package",
                            message = "Valid Android package '$target'."
                        )
                    }
                }
                ActionType.DEVICE_TIMER -> {
                    detectedPlatforms += "Quick Timer"
                    matchedProfiles += RoutineSchemaProfile.DEVICE_UTILITIES
                    val secs = (valRaw as? Number)?.toInt()
                    if (!hasVal || secs == null || secs !in 1..86400) {
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.ERROR,
                            jsonPath = "$itemPath.val",
                            ruleTitle = "Invalid Timer Duration",
                            message = "Timer 'val' must be between 1 and 86400 seconds (found '${valRaw ?: "missing"}').",
                            fixHint = "Set \"val\":300 for a 5-minute timer."
                        )
                    } else {
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.PASS,
                            jsonPath = itemPath,
                            ruleTitle = "Quick Timer Action",
                            message = "Starts a ${secs}s countdown timer."
                        )
                    }
                }
                ActionType.WAIT_DELAY -> {
                    detectedPlatforms += "Wait Delay"
                    matchedProfiles += RoutineSchemaProfile.DEVICE_UTILITIES
                    val secs = (valRaw as? Number)?.toInt()
                    if (!hasVal || secs == null || secs !in 1..300) {
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.ERROR,
                            jsonPath = "$itemPath.val",
                            ruleTitle = "Invalid Wait Delay",
                            message = "Wait Delay 'val' must be between 1 and 300 seconds (found '${valRaw ?: "missing"}').",
                            fixHint = "Set \"val\":5 for a 5-second pause between steps."
                        )
                    } else {
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.PASS,
                            jsonPath = itemPath,
                            ruleTitle = "Wait Delay Step",
                            message = "Pauses ${secs}s before running the next action."
                        )
                    }
                }
            }
        }
    }

    private fun validateGoogleHomeAction(
        target: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        detectedPlatforms += "Google Home"
        matchedProfiles += RoutineSchemaProfile.GOOGLE_HOME

        if (target.isBlank()) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Missing Google Home Target",
                message = "Google Home action ('gh') requires a deep link or HTTPS URL in 'u'.",
                fixHint = "Use googlehome://routines, googlehome://app, assistant://, or https://home.google.com."
            )
            return
        }
        if (!RoutineExecutor.isAllowedExternalUriScheme(target)) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Blocked URI Scheme or Host",
                message = "URI '$target' is malformed, embeds credentials, targets a blocked host, or uses a disallowed scheme. Allowed: googlehome://, assistant://, voice://, or https://.",
                fixHint = "Replace with googlehome://routines or a safe https:// URL."
            )
            return
        }
        if (target.startsWith("https://www.home-assistant.io/tag/", ignoreCase = true)) {
            detectedPlatforms += "Home Assistant"
            matchedProfiles += RoutineSchemaProfile.HOME_ASSISTANT
        }
        checks += SchemaCheckItem(
            severity = SchemaSeverity.PASS,
            jsonPath = "$basePath.u",
            ruleTitle = "Google Home Deep Link",
            message = "Valid safe Google Home / Assistant URI."
        )
    }

    private fun validateWebhookOrPlatformAction(
        target: String,
        method: String,
        body: String,
        authHeader: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        if (target.isBlank()) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Missing Target Endpoint",
                message = "Smart action ('wh') requires a target URI in 'u'.",
                fixHint = "Provide an https:// webhook, local-LAN http:// URL, or smart-platform URI (ha://, alexa://, st://, kasa://, etc.)."
            )
            return
        }

        val lower = target.lowercase()
        when {
            lower.startsWith("ha://") -> validateHomeAssistantUri(target, basePath, checks, detectedPlatforms, matchedProfiles)
            lower.startsWith("alexa://") -> validateAlexaUri(target, basePath, checks, detectedPlatforms, matchedProfiles)
            lower.startsWith("st://") -> validateSmartThingsUri(target, basePath, checks, detectedPlatforms, matchedProfiles)
            lower.startsWith("hubitat://") -> validateHubitatUri(target, basePath, checks, detectedPlatforms, matchedProfiles)
            lower.startsWith("openhab://") -> validateOpenHabUri(target, basePath, checks, detectedPlatforms, matchedProfiles)
            lower.startsWith("kasa://") || lower.startsWith("tapo://") -> validateKasaOrTapoUri(target, basePath, checks, detectedPlatforms, matchedProfiles)
            lower.startsWith("roku://") -> validateRokuUri(target, basePath, checks, detectedPlatforms, matchedProfiles)
            lower.startsWith("sonos://") -> validateSonosUri(target, basePath, checks, detectedPlatforms, matchedProfiles)
            lower.startsWith("esphome://") -> validateEspHomeUri(target, basePath, checks, detectedPlatforms, matchedProfiles)
            lower.startsWith("switchbot://") -> validateSwitchBotUri(target, basePath, checks, detectedPlatforms, matchedProfiles)
            lower.startsWith("wol://") -> validateWolUri(target, basePath, checks, detectedPlatforms, matchedProfiles)
            else -> validateHttpWebhook(target, method, body, authHeader, basePath, checks, detectedPlatforms, matchedProfiles)
        }
    }

    private fun validateHomeAssistantUri(
        rawUri: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        detectedPlatforms += "Home Assistant"
        matchedProfiles += RoutineSchemaProfile.HOME_ASSISTANT
        val parsed = runCatching { URI(rawUri) }.getOrNull()
        if (!parsed?.rawUserInfo.isNullOrEmpty()) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Embedded Credentials Blocked",
                message = "Home Assistant URI must not embed user:pass credentials.",
                fixHint = "Remove user:pass@ from the URI."
            )
            return
        }
        val host = parsed?.host?.lowercase().orEmpty()
        val segments = parsed?.path?.trim('/')?.split('/')?.filter { it.isNotBlank() }.orEmpty()
        val queryMap = parseQuery(parsed?.rawQuery)

        when (host) {
            "tag" -> {
                val tagId = segments.firstOrNull().orEmpty()
                if (!SAFE_ID_REGEX.matches(tagId)) {
                    checks += SchemaCheckItem(
                        severity = SchemaSeverity.ERROR,
                        jsonPath = "$basePath.u",
                        ruleTitle = "Invalid Home Assistant Tag ID",
                        message = "Expected ha://tag/<tag_id> with alphanumeric, '-', '_', or '.' characters.",
                        fixHint = "Example: ha://tag/bedroom_tag_1"
                    )
                } else {
                    checks += SchemaCheckItem(
                        severity = SchemaSeverity.PASS,
                        jsonPath = "$basePath.u",
                        ruleTitle = "Home Assistant NFC Tag Event",
                        message = "Valid HA tag_scanned trigger ('$tagId') with zero tag credentials."
                    )
                }
            }
            "call" -> {
                val domain = segments.getOrNull(0)?.lowercase().orEmpty()
                val service = segments.getOrNull(1)?.lowercase().orEmpty()
                val entity = queryMap["entity"].orEmpty()
                val briRaw = queryMap["bri"]
                val ctRaw = queryMap["ct"]
                val briInvalid = briRaw != null && (briRaw.toIntOrNull()?.let { it !in 1..100 } ?: true)
                val ctInvalid = ctRaw != null && (ctRaw.toIntOrNull()?.let { it !in 2500..6500 } ?: true)
                when {
                    segments.size < 2 || !SAFE_DOMAIN_REGEX.matches(domain) || !SAFE_DOMAIN_REGEX.matches(service) ->
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.ERROR,
                            jsonPath = "$basePath.u",
                            ruleTitle = "Invalid Home Assistant Service URI",
                            message = "Expected ha://call/<domain>/<service>?entity=<domain.entity_id>.",
                            fixHint = "Example: ha://call/light/toggle?entity=light.bedroom"
                        )
                    entity.isNotEmpty() && (!SAFE_ID_REGEX.matches(entity) || !entity.contains('.')) ->
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.ERROR,
                            jsonPath = "$basePath.u",
                            ruleTitle = "Invalid Home Assistant Entity ID",
                            message = "Entity '$entity' must follow <domain>.<name> (for example light.bedroom).",
                            fixHint = "Use ?entity=$domain.my_device"
                        )
                    briInvalid ->
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.ERROR,
                            jsonPath = "$basePath.u",
                            ruleTitle = "Invalid Brightness Parameter",
                            message = "Query parameter 'bri' must be an integer from 1 to 100 (found '$briRaw').",
                            fixHint = "Use &bri=75 for 75% brightness."
                        )
                    ctInvalid ->
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.ERROR,
                            jsonPath = "$basePath.u",
                            ruleTitle = "Invalid Color Temperature",
                            message = "Query parameter 'ct' must be between 2500 and 6500 Kelvin (found '$ctRaw').",
                            fixHint = "Use &ct=2700 for warm white or &ct=6000 for daylight."
                        )
                    else -> {
                        val tuningNote = buildString {
                            if (briRaw != null) append(" • $briRaw% brightness")
                            if (ctRaw != null) append(" • ${ctRaw}K")
                        }
                        checks += SchemaCheckItem(
                            severity = SchemaSeverity.PASS,
                            jsonPath = "$basePath.u",
                            ruleTitle = "Home Assistant Service Call",
                            message = "Valid HA service '$domain.$service'" +
                                (if (entity.isNotEmpty()) " on '$entity'" else "") +
                                "$tuningNote."
                        )
                    }
                }
            }
            else -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid Home Assistant URI",
                message = "Unsupported ha:// host '$host'.",
                fixHint = "Use ha://call/<domain>/<service>?entity=... or ha://tag/<tag_id>."
            )
        }
    }

    private fun validateAlexaUri(
        rawUri: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        detectedPlatforms += "Amazon Alexa"
        matchedProfiles += RoutineSchemaProfile.ALEXA
        val parsed = runCatching { URI(rawUri) }.getOrNull()
        if (!parsed?.rawUserInfo.isNullOrEmpty()) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Embedded Credentials Blocked",
                message = "Alexa URI must not embed user:pass credentials.",
                fixHint = "Remove user:pass@ from the URI."
            )
            return
        }
        val host = parsed?.host?.lowercase().orEmpty()
        val segments = parsed?.path?.trim('/')?.split('/')?.filter { it.isNotBlank() }.orEmpty()
        when (host) {
            "app" -> checks += SchemaCheckItem(
                severity = SchemaSeverity.PASS,
                jsonPath = "$basePath.u",
                ruleTitle = "Alexa App Trigger",
                message = "Valid Amazon Alexa app launcher URI."
            )
            "voicemonkey" -> {
                val deviceId = segments.firstOrNull().orEmpty()
                if (!SAFE_ID_REGEX.matches(deviceId)) {
                    checks += SchemaCheckItem(
                        severity = SchemaSeverity.ERROR,
                        jsonPath = "$basePath.u",
                        ruleTitle = "Invalid Voice Monkey Device ID",
                        message = "Expected alexa://voicemonkey/<device_id>[?text=...].",
                        fixHint = "Example: alexa://voicemonkey/bedroom-routine"
                    )
                } else {
                    checks += SchemaCheckItem(
                        severity = SchemaSeverity.PASS,
                        jsonPath = "$basePath.u",
                        ruleTitle = "Alexa Voice Monkey Routine",
                        message = "Valid Voice Monkey trigger '$deviceId' (token stays safely in phone vault)."
                    )
                }
            }
            else -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid Alexa URI",
                message = "Unsupported alexa:// action '$host'.",
                fixHint = "Use alexa://voicemonkey/<device_id> or alexa://app."
            )
        }
    }

    private fun validateSmartThingsUri(
        rawUri: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        detectedPlatforms += "SmartThings"
        matchedProfiles += RoutineSchemaProfile.SMART_HUBS
        val parsed = runCatching { URI(rawUri) }.getOrNull()
        if (!parsed?.rawUserInfo.isNullOrEmpty()) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Embedded Credentials Blocked",
                message = "SmartThings URI must not embed user:pass credentials.",
                fixHint = "Remove user:pass@ from the URI."
            )
            return
        }
        val host = parsed?.host?.lowercase().orEmpty()
        val segments = parsed?.path?.trim('/')?.split('/')?.filter { it.isNotBlank() }.orEmpty()
        when (host) {
            "scene" -> {
                val id = segments.firstOrNull().orEmpty()
                if (!SAFE_ID_REGEX.matches(id)) {
                    checks += SchemaCheckItem(
                        severity = SchemaSeverity.ERROR,
                        jsonPath = "$basePath.u",
                        ruleTitle = "Invalid SmartThings Scene ID",
                        message = "Expected st://scene/<scene_id>.",
                        fixHint = "Example: st://scene/scene-uuid-1234"
                    )
                } else {
                    checks += SchemaCheckItem(
                        severity = SchemaSeverity.PASS,
                        jsonPath = "$basePath.u",
                        ruleTitle = "SmartThings Scene",
                        message = "Valid SmartThings scene URI ('$id')."
                    )
                }
            }
            "device" -> {
                val id = segments.getOrNull(0).orEmpty()
                val cmd = segments.getOrNull(1)?.lowercase().orEmpty()
                if (!SAFE_ID_REGEX.matches(id) || cmd !in SIMPLE_ON_OFF_TOGGLE) {
                    checks += SchemaCheckItem(
                        severity = SchemaSeverity.ERROR,
                        jsonPath = "$basePath.u",
                        ruleTitle = "Invalid SmartThings Device URI",
                        message = "Expected st://device/<device_id>/<on|off|toggle>.",
                        fixHint = "Example: st://device/dev-uuid-1234/toggle"
                    )
                } else {
                    checks += SchemaCheckItem(
                        severity = SchemaSeverity.PASS,
                        jsonPath = "$basePath.u",
                        ruleTitle = "SmartThings Device",
                        message = "Valid SmartThings device command '$cmd'."
                    )
                }
            }
            else -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid SmartThings URI",
                message = "Expected st://device/... or st://scene/....",
                fixHint = "Use st://device/<id>/toggle or st://scene/<id>."
            )
        }
    }

    private fun validateHubitatUri(
        rawUri: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        detectedPlatforms += "Hubitat"
        matchedProfiles += RoutineSchemaProfile.SMART_HUBS
        val parsed = runCatching { URI(rawUri) }.getOrNull()
        if (!parsed?.rawUserInfo.isNullOrEmpty()) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Embedded Credentials Blocked",
                message = "Hubitat URI must not embed user:pass credentials.",
                fixHint = "Remove user:pass@ from the URI."
            )
            return
        }
        val deviceId = parsed?.host?.trim().orEmpty()
        val cmd = parsed?.path?.trim('/')?.substringBefore('/')?.lowercase().orEmpty()
        if (!SAFE_HUBITAT_ID_REGEX.matches(deviceId) || cmd !in SIMPLE_ON_OFF_TOGGLE) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid Hubitat Maker API URI",
                message = "Expected hubitat://<numeric_device_id>/<on|off|toggle>.",
                fixHint = "Example: hubitat://42/toggle"
            )
        } else {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.PASS,
                jsonPath = "$basePath.u",
                ruleTitle = "Hubitat Maker API",
                message = "Valid Hubitat device #$deviceId command '$cmd'."
            )
        }
    }

    private fun validateOpenHabUri(
        rawUri: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        detectedPlatforms += "openHAB"
        matchedProfiles += RoutineSchemaProfile.SMART_HUBS
        val parsed = runCatching { URI(rawUri) }.getOrNull()
        val host = parsed?.host?.trim()?.lowercase().orEmpty()
        val segments = parsed?.path?.trim('/')?.split('/')?.filter { it.isNotBlank() }.orEmpty()
        val item = segments.getOrNull(0).orEmpty()
        val cmd = segments.getOrNull(1).orEmpty()
        when {
            !parsed?.rawUserInfo.isNullOrEmpty() -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Embedded Credentials Blocked",
                message = "openHAB URI must not embed user:pass credentials.",
                fixHint = "Remove user:pass@ from the URI."
            )
            !RoutineExecutor.isPrivateLanHost(host) -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Non-Private openHAB Host",
                message = "openHAB host '$host' must be a private LAN IP or .local mDNS hostname.",
                fixHint = "Example: openhab://192.168.1.30:8080/Porch_Light/TOGGLE"
            )
            !SAFE_OPENHAB_ITEM_REGEX.matches(item) || !SAFE_OPENHAB_CMD_REGEX.matches(cmd) -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid openHAB Item or Command",
                message = "Expected openhab://<lan_host[:port]>/<ItemName>/<Command>.",
                fixHint = "Example: openhab://192.168.1.30:8080/Porch_Light/TOGGLE"
            )
            else -> checks += SchemaCheckItem(
                severity = SchemaSeverity.PASS,
                jsonPath = "$basePath.u",
                ruleTitle = "openHAB Local REST",
                message = "Valid openHAB item '$item' command '$cmd'."
            )
        }
    }

    private fun validateKasaOrTapoUri(
        rawUri: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        val isKasa = rawUri.lowercase().startsWith("kasa://")
        val label = if (isKasa) "TP-Link Kasa" else "TP-Link Tapo"
        detectedPlatforms += label
        matchedProfiles += RoutineSchemaProfile.LOCAL_LAN
        val parsed = runCatching { URI(rawUri) }.getOrNull()
        val ip = parsed?.host?.trim().orEmpty()
        val cmd = parsed?.path?.trim('/')?.substringBefore('/')?.lowercase().orEmpty()
        val queryMap = parseQuery(parsed?.rawQuery)
        val briRaw = queryMap["bri"]
        val ctRaw = queryMap["ct"]
        val briInvalid = briRaw != null && (briRaw.toIntOrNull()?.let { it !in 1..100 } ?: true)
        val ctInvalid = ctRaw != null && (ctRaw.toIntOrNull()?.let { it !in 2500..6500 } ?: true)
        when {
            !parsed?.rawUserInfo.isNullOrEmpty() -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Embedded Credentials Blocked",
                message = "$label URI must not embed user:pass credentials.",
                fixHint = "Remove user:pass@ from the URI."
            )
            !TapoLanController.isPrivateIpv4(ip) -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Non-Private $label IP",
                message = "'$ip' must be a private Wi-Fi IPv4 address (192.168.x.x, 10.x.x.x, or 172.16–31.x.x).",
                fixHint = "Example: ${if (isKasa) "kasa" else "tapo"}://192.168.1.42/toggle"
            )
            cmd !in SIMPLE_ON_OFF_TOGGLE -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid $label Command",
                message = "Unsupported command '$cmd'. Allowed: on, off, toggle.",
                fixHint = "Use /on, /off, or /toggle."
            )
            briInvalid -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid Brightness Parameter",
                message = "Query parameter 'bri' must be an integer from 1 to 100 (found '$briRaw').",
                fixHint = "Use ?bri=75 for 75% brightness."
            )
            ctInvalid -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid Color Temperature",
                message = "Query parameter 'ct' must be between 2500 and 6500 Kelvin (found '$ctRaw').",
                fixHint = "Use ?ct=2700 for warm white or ?ct=6000 for daylight."
            )
            else -> {
                val tuningNote = buildString {
                    if (briRaw != null) append(" • $briRaw% brightness")
                    if (ctRaw != null) append(" • ${ctRaw}K")
                }
                checks += SchemaCheckItem(
                    severity = SchemaSeverity.PASS,
                    jsonPath = "$basePath.u",
                    ruleTitle = "$label Local LAN",
                    message = "Valid local $label command '$cmd' for $ip$tuningNote."
                )
            }
        }
    }

    private fun validateRokuUri(
        rawUri: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        detectedPlatforms += "Roku TV"
        matchedProfiles += RoutineSchemaProfile.LOCAL_LAN
        val parsed = runCatching { URI(rawUri) }.getOrNull()
        val ip = parsed?.host?.trim().orEmpty()
        val segments = parsed?.path?.trim('/')?.split('/')?.filter { it.isNotBlank() }.orEmpty()
        val mode = segments.getOrNull(0)?.lowercase().orEmpty()
        val value = segments.getOrNull(1).orEmpty()
        when {
            !parsed?.rawUserInfo.isNullOrEmpty() -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Embedded Credentials Blocked",
                message = "Roku URI must not include embedded credentials.",
                fixHint = "Remove user:pass@ from the URI."
            )
            !TapoLanController.isPrivateIpv4(ip) -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Non-Private Roku IP",
                message = "Roku host '$ip' must be a private LAN IPv4 address.",
                fixHint = "Example: roku://192.168.1.80/launch/12"
            )
            mode == "keypress" && SAFE_ROKU_KEY_REGEX.matches(value) -> checks += SchemaCheckItem(
                severity = SchemaSeverity.PASS,
                jsonPath = "$basePath.u",
                ruleTitle = "Roku ECP Keypress",
                message = "Valid Roku keypress '$value' on $ip."
            )
            mode == "launch" && SAFE_ROKU_APP_REGEX.matches(value) -> checks += SchemaCheckItem(
                severity = SchemaSeverity.PASS,
                jsonPath = "$basePath.u",
                ruleTitle = "Roku App Launch",
                message = "Valid Roku channel launch #$value on $ip."
            )
            else -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid Roku ECP Path",
                message = "Expected roku://<ip>/keypress/<Key> or roku://<ip>/launch/<AppId>.",
                fixHint = "Example: roku://192.168.1.80/keypress/PowerOff or roku://192.168.1.80/launch/12"
            )
        }
    }

    private fun validateSonosUri(
        rawUri: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        detectedPlatforms += "Sonos"
        matchedProfiles += RoutineSchemaProfile.LOCAL_LAN
        val parsed = runCatching { URI(rawUri) }.getOrNull()
        val ip = parsed?.host?.trim().orEmpty()
        val segments = parsed?.path?.trim('/')?.split('/')?.filter { it.isNotBlank() }.orEmpty()
        val cmd = segments.getOrNull(0)?.lowercase().orEmpty()
        val volArg = segments.getOrNull(1)?.toIntOrNull()
        when {
            !parsed?.rawUserInfo.isNullOrEmpty() -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Embedded Credentials Blocked",
                message = "Sonos URI must not include embedded credentials.",
                fixHint = "Remove user:pass@ from the URI."
            )
            !TapoLanController.isPrivateIpv4(ip) -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Non-Private Sonos IP",
                message = "Sonos host '$ip' must be a private LAN IPv4 address.",
                fixHint = "Example: sonos://192.168.1.90/play"
            )
            cmd !in SONOS_COMMANDS -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid Sonos Command",
                message = "Unsupported Sonos command '$cmd'. Allowed: play, pause, mute, unmute, next, prev, vol/<0-100>.",
                fixHint = "Example: sonos://192.168.1.90/vol/35"
            )
            (cmd == "vol" || cmd == "volume") && (volArg == null || volArg !in 0..100) -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid Sonos Volume",
                message = "Sonos volume must be an integer from 0 to 100.",
                fixHint = "Example: sonos://192.168.1.90/vol/40"
            )
            else -> checks += SchemaCheckItem(
                severity = SchemaSeverity.PASS,
                jsonPath = "$basePath.u",
                ruleTitle = "Sonos Local UPnP",
                message = "Valid Sonos command '$cmd' on $ip."
            )
        }
    }

    private fun validateEspHomeUri(
        rawUri: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        detectedPlatforms += "ESPHome"
        matchedProfiles += RoutineSchemaProfile.LOCAL_LAN
        val (_, error) = EspHomeLanController.buildValidatedEspHomeUrl(rawUri)
        if (error != null) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid ESPHome URI",
                message = error,
                fixHint = "Example: esphome://garage.local/cover/garage_door/open"
            )
        } else {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.PASS,
                jsonPath = "$basePath.u",
                ruleTitle = "ESPHome Local REST",
                message = "Valid ESPHome private-LAN entity command."
            )
        }
    }

    private fun validateSwitchBotUri(
        rawUri: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        detectedPlatforms += "SwitchBot"
        matchedProfiles += RoutineSchemaProfile.LOCAL_LAN
        val parsed = runCatching { URI(rawUri) }.getOrNull()
        val deviceId = parsed?.host?.trim().orEmpty()
        val command = parsed?.path?.trim('/')?.substringBefore('/').orEmpty()
        val param = parseQuery(parsed?.rawQuery)["param"]
        when {
            !parsed?.rawUserInfo.isNullOrEmpty() -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Embedded Credentials Blocked",
                message = "SwitchBot URI must not embed user:pass credentials.",
                fixHint = "Remove user:pass@ from the URI."
            )
            !SAFE_SWITCHBOT_ID_REGEX.matches(deviceId) -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid SwitchBot Device ID",
                message = "Device ID '$deviceId' must be a 6–40 char hex/hyphen ID.",
                fixHint = "Example: switchbot://AABBCCDDEEFF/press"
            )
            !SAFE_SWITCHBOT_CMD_REGEX.matches(command) -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid SwitchBot Command",
                message = "Command '$command' is invalid.",
                fixHint = "Use press, turnOn, turnOff, or setPosition?param=0,ff,0."
            )
            !param.isNullOrEmpty() && !SAFE_SWITCHBOT_PARAM_REGEX.matches(param) -> checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid SwitchBot Parameter",
                message = "Query parameter 'param' contains unsupported characters.",
                fixHint = "Use comma-separated values like ?param=0,ff,100."
            )
            else -> checks += SchemaCheckItem(
                severity = SchemaSeverity.PASS,
                jsonPath = "$basePath.u",
                ruleTitle = "SwitchBot Command",
                message = "Valid SwitchBot command '$command' for device $deviceId."
            )
        }
    }

    private fun validateWolUri(
        rawUri: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        detectedPlatforms += "Wake-on-LAN"
        matchedProfiles += RoutineSchemaProfile.LOCAL_LAN
        val rawMac = rawUri.substringAfter("://", "").trim().trim('/')
        if (!WakeOnLanController.isValidMacAddress(rawMac)) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Invalid Wake-on-LAN MAC",
                message = "'$rawMac' is not a valid 6-byte Ethernet MAC address.",
                fixHint = "Example: wol://AA:BB:CC:DD:EE:FF"
            )
        } else {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.PASS,
                jsonPath = "$basePath.u",
                ruleTitle = "Wake-on-LAN Magic Packet",
                message = "Valid MAC address ${WakeOnLanController.normalizeMac(rawMac)}."
            )
        }
    }

    private fun validateHttpWebhook(
        target: String,
        method: String,
        body: String,
        authHeader: String,
        basePath: String,
        checks: MutableList<SchemaCheckItem>,
        detectedPlatforms: MutableSet<String>,
        matchedProfiles: MutableSet<RoutineSchemaProfile>
    ) {
        detectedPlatforms += "Webhook (HTTP)"
        matchedProfiles += RoutineSchemaProfile.WEBHOOK

        val lower = target.lowercase()
        if (lower.contains("/api/webhook/") || lower.contains("home-assistant.io/tag/")) {
            detectedPlatforms += "Home Assistant"
            matchedProfiles += RoutineSchemaProfile.HOME_ASSISTANT
        } else if (lower.contains("maker.ifttt.com/trigger/")) {
            detectedPlatforms += "IFTTT"
        } else if (lower.contains("/json/state")) {
            detectedPlatforms += "WLED"
        } else if (lower.contains("/relay/")) {
            detectedPlatforms += "Shelly"
        } else if (lower.contains("/cm?cmnd=")) {
            detectedPlatforms += "Tasmota"
        } else if (lower.contains("/api/") && lower.contains("/lights/")) {
            detectedPlatforms += "Philips Hue"
        }

        val urlErr = RoutineExecutor.validateWebhookUrl(target)
        if (urlErr != null) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.u",
                ruleTitle = "Webhook URL Blocked",
                message = urlErr,
                fixHint = "Use https:// for public endpoints or private LAN http:// (192.168.x.x / .local). Never use loopback or metadata IPs."
            )
        } else {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.PASS,
                jsonPath = "$basePath.u",
                ruleTitle = "Webhook URL & SSRF Guard",
                message = "Passes HTTPS / private-LAN and SSRF host validation."
            )
        }

        val normalizedMethod = method.uppercase().ifBlank { "POST" }
        if (normalizedMethod !in ALLOWED_HTTP_METHODS) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.ERROR,
                jsonPath = "$basePath.m",
                ruleTitle = "Unsupported HTTP Method",
                message = "Method '$method' is not supported.",
                fixHint = "Use one of: GET, POST, PUT, PATCH, DELETE."
            )
        }

        if (body.isNotEmpty()) {
            if (normalizedMethod == "GET") {
                checks += SchemaCheckItem(
                    severity = SchemaSeverity.WARNING,
                    jsonPath = "$basePath.b",
                    ruleTitle = "GET Request With Body",
                    message = "HTTP GET requests ignore request bodies in OkHttp; 'b' will not be sent.",
                    fixHint = "Switch 'm' to POST/PUT or remove 'b'."
                )
            } else if (body.startsWith("{") || body.startsWith("[")) {
                val bodyValid = runCatching {
                    if (body.startsWith("{")) JSONObject(body) else JSONArray(body)
                }.isSuccess
                if (!bodyValid) {
                    checks += SchemaCheckItem(
                        severity = SchemaSeverity.ERROR,
                        jsonPath = "$basePath.b",
                        ruleTitle = "Invalid Webhook JSON Body",
                        message = "The nested JSON string inside 'b' has a syntax error.",
                        fixHint = "Verify escaped quotes inside \"b\":\"{\\\"on\\\":true}\"."
                    )
                } else {
                    checks += SchemaCheckItem(
                        severity = SchemaSeverity.PASS,
                        jsonPath = "$basePath.b",
                        ruleTitle = "Webhook JSON Body",
                        message = "Nested JSON payload parses cleanly."
                    )
                }
            }
        }

        if (authHeader.isNotEmpty()) {
            val parsedHeader = RoutineExecutor.parseSafeAuthHeader(authHeader)
            if (parsedHeader == null) {
                checks += SchemaCheckItem(
                    severity = SchemaSeverity.ERROR,
                    jsonPath = "$basePath.h",
                    ruleTitle = "Unsafe Auth Header",
                    message = "Header '$authHeader' failed validation (CRLF injection or restricted header like Host/Cookie).",
                    fixHint = "Use a safe header like 'X-Api-Key: <value>' or store tokens in Device Presets vault instead of the NFC tag."
                )
            } else {
                checks += SchemaCheckItem(
                    severity = SchemaSeverity.WARNING,
                    jsonPath = "$basePath.h",
                    ruleTitle = "Secret Stored on NFC Tag",
                    message = "Embedding auth headers inside tag JSON exposes credentials to anyone who scans the sticker.",
                    fixHint = "Prefer zero-secret platform URIs (ha://, st://, alexa://, hubitat://) that keep tokens in the phone's Keystore vault."
                )
            }
        }

        if (INLINE_SECRET_REGEX.containsMatchIn(target)) {
            checks += SchemaCheckItem(
                severity = SchemaSeverity.WARNING,
                jsonPath = "$basePath.u",
                ruleTitle = "Credential Detected in URL",
                message = "This URL appears to embed an API key or token that will be stored in plaintext on the physical NFC tag.",
                fixHint = "Only use on trusted private tags, or switch to a vaulted platform URI (ha://, alexa://, st://)."
            )
        }
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split('&').mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else pair.substring(0, idx) to pair.substring(idx + 1)
        }.toMap()
    }

    private fun profileFixHint(profile: RoutineSchemaProfile): String = when (profile) {
        RoutineSchemaProfile.GOOGLE_HOME -> "Add an action with \"t\":\"gh\" and \"u\":\"googlehome://routines\"."
        RoutineSchemaProfile.WEBHOOK -> "Add an action with \"t\":\"wh\" and an https:// or private-LAN http:// URL."
        RoutineSchemaProfile.HOME_ASSISTANT -> "Add an action with \"t\":\"wh\" and \"u\":\"ha://call/light/toggle?entity=light.bedroom\"."
        RoutineSchemaProfile.ALEXA -> "Add an action with \"t\":\"wh\" and \"u\":\"alexa://voicemonkey/my-routine\"."
        RoutineSchemaProfile.SMART_HUBS -> "Add a SmartThings (st://), Hubitat (hubitat://), or openHAB (openhab://) action."
        RoutineSchemaProfile.LOCAL_LAN -> "Add a kasa://, tapo://, roku://, sonos://, esphome://, switchbot://, or wol:// action."
        RoutineSchemaProfile.DEVICE_UTILITIES -> "Add a vol, dnd, set, app, or tmr action."
        RoutineSchemaProfile.AUTO_DETECT -> "Add at least one valid smart home action inside 'a'."
    }

    private fun buildReport(
        profile: RoutineSchemaProfile,
        targetTagProfile: NfcTagProfile,
        detectedPlatforms: Set<String>,
        rootSummary: SchemaRootSummary?,
        capacity: PayloadValidationResult,
        checks: List<SchemaCheckItem>,
        formattedJson: String?,
        minifiedJson: String?
    ): SchemaValidationReport {
        val sortedChecks = checks.sortedBy {
            when (it.severity) {
                SchemaSeverity.ERROR -> 0
                SchemaSeverity.WARNING -> 1
                SchemaSeverity.PASS -> 2
            }
        }
        val status = when {
            sortedChecks.any { it.severity == SchemaSeverity.ERROR } -> SchemaValidationStatus.INVALID
            sortedChecks.any { it.severity == SchemaSeverity.WARNING } -> SchemaValidationStatus.VALID_WITH_WARNINGS
            else -> SchemaValidationStatus.VALID
        }
        return SchemaValidationReport(
            status = status,
            profile = profile,
            targetTagProfile = targetTagProfile,
            detectedPlatforms = detectedPlatforms.toList(),
            rootSummary = rootSummary,
            capacityResult = capacity,
            checks = sortedChecks,
            formattedJson = formattedJson,
            minifiedJson = minifiedJson
        )
    }
}
