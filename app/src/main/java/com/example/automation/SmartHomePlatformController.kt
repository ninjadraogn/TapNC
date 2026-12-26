package com.example.automation

import android.content.Context
import android.net.Uri
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class PlatformCommandResult(
    val succeeded: Boolean,
    val message: String
)

data class HomeAssistantEntity(
    val entityId: String,
    val friendlyName: String,
    val domain: String,
    val state: String
)

data class SmartThingsItem(
    val id: String,
    val name: String,
    val isScene: Boolean,
    val roomOrSubtitle: String
)

data class HubitatDeviceItem(
    val id: String,
    val label: String,
    val type: String
)

data class SwitchBotDeviceItem(
    val deviceId: String,
    val deviceName: String,
    val deviceType: String,
    val isInfrared: Boolean = false
)

/**
 * Direct REST & local-LAN integrations for major smart home platforms:
 * - Home Assistant (REST Service Calls, Native NFC tag_scanned events, live entity browser)
 * - Amazon Alexa (Voice Monkey v2 routine triggers, Alexa app launcher)
 * - Samsung SmartThings (Direct Devices & Scenes REST API with live discovery)
 * - Hubitat Elevation (Local Maker API on private Wi-Fi with live discovery)
 * - openHAB (Local REST API text/plain item commands)
 *
 * Security: All tokens are fetched from [SmartHomePlatformVault] (Android Keystore AES-256-GCM)
 * at execution time and are never written onto physical NFC tags. HTTP redirects are disabled.
 */
object SmartHomePlatformController {

    private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9_.\\-]{1,120}$")
    private val SAFE_DOMAIN_REGEX = Regex("^[a-z0-9_]{1,40}$")
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val TEXT_PLAIN_MEDIA_TYPE = "text/plain; charset=utf-8".toMediaType()
    private const val ALEXA_PACKAGE = "com.amazon.dee.app"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    // ==================== HOME ASSISTANT ====================

    suspend fun discoverHomeAssistantEntities(
        baseUrl: String,
        accessToken: String
    ): Result<List<HomeAssistantEntity>> = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val urlErr = RoutineExecutor.validateWebhookUrl(cleanBase)
        if (urlErr != null) return@withContext Result.failure(IllegalArgumentException(urlErr))
        if (accessToken.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter your Home Assistant Long-Lived Access Token first."))
        }

        val supportedDomains = setOf(
            "light", "switch", "scene", "script", "automation",
            "climate", "cover", "lock", "vacuum", "media_player",
            "fan", "humidifier", "button", "input_boolean", "alarm_control_panel", "remote"
        )
        try {
            val req = Request.Builder()
                .url("$cleanBase/api/states")
                .header("Authorization", "Bearer ${accessToken.trim()}")
                .header("Accept", "application/json")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Home Assistant HTTP ${resp.code} — verify URL and Long-Lived Access Token.")
                    )
                }
                val body = resp.body?.string().orEmpty()
                val arr = JSONArray(body)
                val out = mutableListOf<HomeAssistantEntity>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val entityId = obj.optString("entity_id")
                    val domain = entityId.substringBefore('.', "")
                    if (domain !in supportedDomains) continue
                    val attrs = obj.optJSONObject("attributes")
                    val friendly = attrs?.optString("friendly_name")?.takeIf { it.isNotBlank() } ?: entityId
                    out.add(
                        HomeAssistantEntity(
                            entityId = entityId,
                            friendlyName = friendly,
                            domain = domain,
                            state = obj.optString("state", "")
                        )
                    )
                }
                val sorted = out.sortedWith(compareBy<HomeAssistantEntity> { it.domain != "light" && it.domain != "scene" }.thenBy { it.friendlyName.lowercase() })
                DebugLogStore.i(LogCategory.EXECUTOR, "Loaded ${sorted.size} Home Assistant entities")
                Result.success(sorted)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Supports:
     * - ha://call/<domain>/<service>?entity=<entity_id>  -> POST /api/services/<domain>/<service>
     * - ha://tag/<tag_id>                                -> POST /api/events/tag_scanned
     */
    suspend fun executeHomeAssistantUri(
        rawUri: String,
        vault: SmartHomePlatformVault
    ): PlatformCommandResult = withContext(Dispatchers.IO) {
        val cfg = vault.loadHomeAssistant()
            ?: return@withContext PlatformCommandResult(
                false,
                "Home Assistant URL & Long-Lived Access Token not saved on this phone yet. Open Device Presets → Home Assistant to sign in."
            )
        val baseUrl = cfg.baseUrl.trim().trimEnd('/')
        val urlErr = RoutineExecutor.validateWebhookUrl(baseUrl)
        if (urlErr != null) return@withContext PlatformCommandResult(false, urlErr)

        val parsed = try {
            Uri.parse(rawUri.trim())
        } catch (_: Exception) {
            return@withContext PlatformCommandResult(false, "Invalid Home Assistant URI.")
        }

        val hostAction = parsed.host?.lowercase().orEmpty()
        val segments = parsed.pathSegments.orEmpty()

        try {
            when (hostAction) {
                "tag" -> {
                    val tagId = segments.firstOrNull()?.trim().orEmpty()
                    if (!SAFE_ID_REGEX.matches(tagId)) {
                        return@withContext PlatformCommandResult(false, "Invalid Home Assistant tag ID.")
                    }
                    val payload = JSONObject().put("tag_id", tagId).toString()
                    val req = Request.Builder()
                        .url("$baseUrl/api/events/tag_scanned")
                        .header("Authorization", "Bearer ${cfg.accessToken}")
                        .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            PlatformCommandResult(true, "Fired Home Assistant NFC tag_scanned ('$tagId')")
                        } else {
                            PlatformCommandResult(false, "Home Assistant HTTP ${resp.code} while firing tag_scanned")
                        }
                    }
                }
                "call" -> {
                    if (segments.size < 2) {
                        return@withContext PlatformCommandResult(false, "Expected ha://call/<domain>/<service>?entity=...")
                    }
                    val domain = segments[0].lowercase()
                    val service = segments[1].lowercase()
                    if (!SAFE_DOMAIN_REGEX.matches(domain) || !SAFE_DOMAIN_REGEX.matches(service)) {
                        return@withContext PlatformCommandResult(false, "Invalid Home Assistant service '$domain.$service'")
                    }
                    val entity = parsed.getQueryParameter("entity")?.trim().orEmpty()
                    if (entity.isNotEmpty() && !SAFE_ID_REGEX.matches(entity)) {
                        return@withContext PlatformCommandResult(false, "Invalid Home Assistant entity ID '$entity'")
                    }
                    val body = JSONObject().apply {
                        if (entity.isNotEmpty()) put("entity_id", entity)
                        parsed.getQueryParameter("temperature")?.toDoubleOrNull()?.let { temp ->
                            if (temp in 4.0..95.0) put("temperature", temp)
                        }
                        parsed.getQueryParameter("hvac_mode")?.trim()?.lowercase()?.let { hvac ->
                            if (hvac in setOf("heat", "cool", "heat_cool", "auto", "off", "dry", "fan_only")) {
                                put("hvac_mode", hvac)
                            }
                        }
                        parsed.getQueryParameter("percentage")?.toIntOrNull()?.let { pct ->
                            put("percentage", pct.coerceIn(0, 100))
                        }
                        parsed.getQueryParameter("bri")?.toIntOrNull()?.let { bri ->
                            put("brightness_pct", bri.coerceIn(1, 100))
                        }
                        parsed.getQueryParameter("ct")?.toIntOrNull()?.let { ct ->
                            put("color_temp_kelvin", ct.coerceIn(2500, 6500))
                        }
                    }.toString()
                    val req = Request.Builder()
                        .url("$baseUrl/api/services/$domain/$service")
                        .header("Authorization", "Bearer ${cfg.accessToken}")
                        .post(body.toRequestBody(JSON_MEDIA_TYPE))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val targetLabel = entity.ifBlank { "$domain.$service" }
                            PlatformCommandResult(true, "Home Assistant called $domain.$service on $targetLabel")
                        } else if (resp.code == 401 || resp.code == 403) {
                            PlatformCommandResult(false, "Home Assistant rejected access token (HTTP ${resp.code}). Update it in Device Presets.")
                        } else {
                            PlatformCommandResult(false, "Home Assistant HTTP ${resp.code} ${resp.message}".trim())
                        }
                    }
                }
                else -> PlatformCommandResult(false, "Unsupported Home Assistant URI '$rawUri'")
            }
        } catch (e: Exception) {
            PlatformCommandResult(false, "Home Assistant error: ${e.localizedMessage ?: e::class.java.simpleName}")
        }
    }

    // ==================== AMAZON ALEXA ====================

    /**
     * Supports:
     * - alexa://voicemonkey/<device_id>?text=<optional_tts> -> POST https://api-v2.voicemonkey.io/trigger
     * - alexa://app                                         -> Launches Amazon Alexa Android app
     */
    suspend fun executeAlexaUri(
        context: Context,
        rawUri: String,
        vault: SmartHomePlatformVault
    ): PlatformCommandResult {
        val parsed = try {
            Uri.parse(rawUri.trim())
        } catch (_: Exception) {
            return PlatformCommandResult(false, "Invalid Alexa URI.")
        }
        val hostAction = parsed.host?.lowercase().orEmpty()

        if (hostAction == "app") {
            return withContext(Dispatchers.Main) {
                val launch = context.packageManager.getLaunchIntentForPackage(ALEXA_PACKAGE)
                if (launch != null) {
                    launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                    PlatformCommandResult(true, "Opened Amazon Alexa app")
                } else {
                    PlatformCommandResult(false, "Amazon Alexa app is not installed on this device.")
                }
            }
        }

        if (hostAction == "voicemonkey") {
            val deviceId = parsed.pathSegments.firstOrNull()?.trim().orEmpty()
            if (!SAFE_ID_REGEX.matches(deviceId)) {
                return PlatformCommandResult(false, "Invalid Alexa Voice Monkey device ID.")
            }
            val token = vault.loadVoiceMonkeyToken()
                ?: return PlatformCommandResult(
                    false,
                    "Voice Monkey API token not saved on this phone. Open Device Presets → Amazon Alexa to save your token."
                )
            val announcement = parsed.getQueryParameter("text")?.trim()?.take(200).orEmpty()

            return withContext(Dispatchers.IO) {
                try {
                    val payload = JSONObject().apply {
                        put("device", deviceId)
                        if (announcement.isNotEmpty()) {
                            put("text", announcement)
                        }
                    }.toString()
                    val req = Request.Builder()
                        .url("https://api-v2.voicemonkey.io/trigger")
                        .header("Authorization", token)
                        .header("Content-Type", "application/json")
                        .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            PlatformCommandResult(true, "Triggered Alexa Routine '$deviceId' via Voice Monkey")
                        } else if (resp.code == 401 || resp.code == 403) {
                            PlatformCommandResult(false, "Voice Monkey rejected API token (HTTP ${resp.code}). Check token in Device Presets.")
                        } else {
                            PlatformCommandResult(false, "Voice Monkey HTTP ${resp.code} ${resp.message}".trim())
                        }
                    }
                } catch (e: Exception) {
                    PlatformCommandResult(false, "Alexa Voice Monkey error: ${e.localizedMessage ?: e::class.java.simpleName}")
                }
            }
        }

        return PlatformCommandResult(false, "Unsupported Alexa URI '$rawUri'")
    }

    // ==================== SAMSUNG SMARTTHINGS ====================

    suspend fun discoverSmartThings(token: String): Result<List<SmartThingsItem>> = withContext(Dispatchers.IO) {
        val cleanToken = token.trim()
        if (cleanToken.length < 10) {
            return@withContext Result.failure(IllegalArgumentException("Enter your SmartThings Personal Access Token first."))
        }
        val out = mutableListOf<SmartThingsItem>()
        try {
            val devReq = Request.Builder()
                .url("https://api.smartthings.com/v1/devices")
                .header("Authorization", "Bearer $cleanToken")
                .get()
                .build()
            httpClient.newCall(devReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("SmartThings HTTP ${resp.code} — check your Personal Access Token scopes (devices, scenes).")
                    )
                }
                val items = JSONObject(resp.body?.string().orEmpty()).optJSONArray("items") ?: JSONArray()
                for (i in 0 until items.length()) {
                    val d = items.optJSONObject(i) ?: continue
                    val id = d.optString("deviceId")
                    val name = d.optString("label").ifBlank { d.optString("name", id) }
                    val components = d.optJSONArray("components")
                    var hasSwitch = false
                    if (components != null) {
                        for (c in 0 until components.length()) {
                            val caps = components.optJSONObject(c)?.optJSONArray("capabilities") ?: continue
                            for (k in 0 until caps.length()) {
                                if (caps.optJSONObject(k)?.optString("id") == "switch") {
                                    hasSwitch = true
                                    break
                                }
                            }
                        }
                    }
                    if (hasSwitch && id.isNotBlank()) {
                        out.add(SmartThingsItem(id = id, name = name, isScene = false, roomOrSubtitle = "Switch / Light"))
                    }
                }
            }

            // Also load SmartThings Scenes (optional — ignore if token lacks scenes scope)
            val sceneReq = Request.Builder()
                .url("https://api.smartthings.com/v1/scenes")
                .header("Authorization", "Bearer $cleanToken")
                .get()
                .build()
            runCatching {
                httpClient.newCall(sceneReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val items = JSONObject(resp.body?.string().orEmpty()).optJSONArray("items") ?: JSONArray()
                        for (i in 0 until items.length()) {
                            val s = items.optJSONObject(i) ?: continue
                            val id = s.optString("sceneId")
                            val name = s.optString("sceneName", id)
                            if (id.isNotBlank()) {
                                out.add(SmartThingsItem(id = id, name = name, isScene = true, roomOrSubtitle = "Scene / Routine"))
                            }
                        }
                    }
                }
            }

            DebugLogStore.i(LogCategory.EXECUTOR, "Loaded ${out.size} SmartThings devices & scenes")
            Result.success(out.sortedBy { it.name.lowercase() })
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Supports:
     * - st://device/<device_id>/on|off|toggle
     * - st://scene/<scene_id>
     */
    suspend fun executeSmartThingsUri(
        rawUri: String,
        vault: SmartHomePlatformVault
    ): PlatformCommandResult = withContext(Dispatchers.IO) {
        val token = vault.loadSmartThingsToken()
            ?: return@withContext PlatformCommandResult(
                false,
                "SmartThings Personal Access Token not saved on this phone. Open Device Presets → SmartThings."
            )
        val parsed = try {
            Uri.parse(rawUri.trim())
        } catch (_: Exception) {
            return@withContext PlatformCommandResult(false, "Invalid SmartThings URI.")
        }
        val kind = parsed.host?.lowercase().orEmpty()
        val segments = parsed.pathSegments.orEmpty()

        try {
            when (kind) {
                "scene" -> {
                    val sceneId = segments.firstOrNull()?.trim().orEmpty()
                    if (!SAFE_ID_REGEX.matches(sceneId)) {
                        return@withContext PlatformCommandResult(false, "Invalid SmartThings scene ID.")
                    }
                    val req = Request.Builder()
                        .url("https://api.smartthings.com/v1/scenes/$sceneId/execute")
                        .header("Authorization", "Bearer $token")
                        .post("{}".toRequestBody(JSON_MEDIA_TYPE))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            PlatformCommandResult(true, "Executed SmartThings scene")
                        } else {
                            PlatformCommandResult(false, "SmartThings HTTP ${resp.code} executing scene")
                        }
                    }
                }
                "device" -> {
                    val deviceId = segments.getOrNull(0)?.trim().orEmpty()
                    val rawCmd = segments.getOrNull(1)?.lowercase()?.ifBlank { "toggle" } ?: "toggle"
                    if (!SAFE_ID_REGEX.matches(deviceId)) {
                        return@withContext PlatformCommandResult(false, "Invalid SmartThings device ID.")
                    }
                    val resolvedCmd = if (rawCmd == "toggle") {
                        val statusReq = Request.Builder()
                            .url("https://api.smartthings.com/v1/devices/$deviceId/components/main/capabilities/switch/status")
                            .header("Authorization", "Bearer $token")
                            .get()
                            .build()
                        val isCurrentlyOn = httpClient.newCall(statusReq).execute().use { resp ->
                            if (resp.isSuccessful) {
                                val obj = JSONObject(resp.body?.string().orEmpty())
                                obj.optJSONObject("switch")?.optString("value").equals("on", ignoreCase = true)
                            } else false
                        }
                        if (isCurrentlyOn) "off" else "on"
                    } else if (rawCmd == "on" || rawCmd == "off") {
                        rawCmd
                    } else {
                        return@withContext PlatformCommandResult(false, "Unsupported SmartThings command '$rawCmd'")
                    }

                    val body = JSONObject().put(
                        "commands",
                        JSONArray().put(
                            JSONObject()
                                .put("component", "main")
                                .put("capability", "switch")
                                .put("command", resolvedCmd)
                        )
                    ).toString()

                    val req = Request.Builder()
                        .url("https://api.smartthings.com/v1/devices/$deviceId/commands")
                        .header("Authorization", "Bearer $token")
                        .post(body.toRequestBody(JSON_MEDIA_TYPE))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            PlatformCommandResult(true, "Turned ${resolvedCmd.uppercase()} SmartThings device")
                        } else {
                            PlatformCommandResult(false, "SmartThings HTTP ${resp.code} ${resp.message}".trim())
                        }
                    }
                }
                else -> PlatformCommandResult(false, "Unsupported SmartThings URI '$rawUri'")
            }
        } catch (e: Exception) {
            PlatformCommandResult(false, "SmartThings error: ${e.localizedMessage ?: e::class.java.simpleName}")
        }
    }

    // ==================== HUBITAT ELEVATION (LOCAL MAKER API) ====================

    suspend fun discoverHubitatDevices(
        hubIp: String,
        makerAppId: String,
        accessToken: String
    ): Result<List<HubitatDeviceItem>> = withContext(Dispatchers.IO) {
        val cleanIp = hubIp.trim()
        if (!TapoLanController.isPrivateIpv4(cleanIp)) {
            return@withContext Result.failure(IllegalArgumentException("Hubitat IP must be a private home Wi-Fi IPv4 address (e.g. 192.168.1.40)."))
        }
        val cleanAppId = makerAppId.trim().filter { it.isDigit() }
        if (cleanAppId.isEmpty() || accessToken.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter Hubitat Maker API App ID and Access Token."))
        }
        try {
            val encToken = URLEncoder.encode(accessToken.trim(), "UTF-8")
            val req = Request.Builder()
                .url("http://$cleanIp/apps/api/$cleanAppId/devices?access_token=$encToken")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("Hubitat HTTP ${resp.code} — verify Hub IP, App ID, and Maker API token."))
                }
                val arr = JSONArray(resp.body?.string().orEmpty())
                val out = mutableListOf<HubitatDeviceItem>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val label = obj.optString("label").ifBlank { obj.optString("name", "Device #$id") }
                    val type = obj.optString("type", "Hubitat")
                    if (id.isNotBlank()) out.add(HubitatDeviceItem(id, label, type))
                }
                DebugLogStore.i(LogCategory.EXECUTOR, "Loaded ${out.size} Hubitat Maker API devices")
                Result.success(out.sortedBy { it.label.lowercase() })
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Supports: hubitat://<device_id>/on|off|toggle (100% local Wi-Fi Maker API)
     */
    suspend fun executeHubitatUri(
        rawUri: String,
        vault: SmartHomePlatformVault
    ): PlatformCommandResult = withContext(Dispatchers.IO) {
        val cfg = vault.loadHubitat()
            ?: return@withContext PlatformCommandResult(
                false,
                "Hubitat Maker API details not saved on this phone. Open Device Presets → Hubitat."
            )
        if (!TapoLanController.isPrivateIpv4(cfg.hubIp)) {
            return@withContext PlatformCommandResult(false, "Hubitat IP must be a private local Wi-Fi IPv4 address.")
        }
        val cleanAppId = cfg.makerAppId.filter { it.isDigit() }
        if (cleanAppId.isEmpty()) return@withContext PlatformCommandResult(false, "Invalid Hubitat Maker API App ID.")

        val parsed = try {
            Uri.parse(rawUri.trim())
        } catch (_: Exception) {
            return@withContext PlatformCommandResult(false, "Invalid Hubitat URI.")
        }
        val deviceId = parsed.host?.trim()?.filter { it.isDigit() }.orEmpty()
        val rawCmd = parsed.pathSegments.firstOrNull()?.lowercase()?.ifBlank { "toggle" } ?: "toggle"
        if (deviceId.isEmpty()) return@withContext PlatformCommandResult(false, "Missing numeric Hubitat device ID.")

        try {
            val encToken = URLEncoder.encode(cfg.accessToken, "UTF-8")
            val cmd = if (rawCmd == "toggle") {
                val infoReq = Request.Builder()
                    .url("http://${cfg.hubIp}/apps/api/$cleanAppId/devices/$deviceId?access_token=$encToken")
                    .get()
                    .build()
                val isCurrentlyOn = httpClient.newCall(infoReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val attrs = JSONObject(resp.body?.string().orEmpty()).optJSONArray("attributes")
                        var on = false
                        if (attrs != null) {
                            for (i in 0 until attrs.length()) {
                                val a = attrs.optJSONObject(i)
                                if (a?.optString("name") == "switch") {
                                    on = a.optString("currentValue").equals("on", ignoreCase = true)
                                    break
                                }
                            }
                        }
                        on
                    } else false
                }
                if (isCurrentlyOn) "off" else "on"
            } else if (rawCmd == "on" || rawCmd == "off") {
                rawCmd
            } else {
                return@withContext PlatformCommandResult(false, "Unsupported Hubitat command '$rawCmd'")
            }

            val req = Request.Builder()
                .url("http://${cfg.hubIp}/apps/api/$cleanAppId/devices/$deviceId/$cmd?access_token=$encToken")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    PlatformCommandResult(true, "Turned ${cmd.uppercase()} Hubitat device #$deviceId via local Wi-Fi")
                } else {
                    PlatformCommandResult(false, "Hubitat HTTP ${resp.code} ${resp.message}".trim())
                }
            }
        } catch (e: Exception) {
            PlatformCommandResult(false, "Hubitat error: ${e.localizedMessage ?: e::class.java.simpleName}")
        }
    }

    // ==================== OPENHAB (LOCAL LAN REST API) ====================

    /**
     * Supports: openhab://<ip:port>/<item_name>/<ON|OFF|TOGGLE>
     */
    suspend fun executeOpenHabUri(rawUri: String): PlatformCommandResult = withContext(Dispatchers.IO) {
        val parsed = try {
            Uri.parse(rawUri.trim())
        } catch (_: Exception) {
            return@withContext PlatformCommandResult(false, "Invalid openHAB URI.")
        }
        val authority = parsed.authority?.trim().orEmpty()
        if (authority.isBlank()) return@withContext PlatformCommandResult(false, "Missing openHAB host.")
        val baseUrl = "http://$authority"
        val urlErr = RoutineExecutor.validateWebhookUrl(baseUrl)
        if (urlErr != null) {
            DebugLogStore.security("Blocked unsafe openHAB host", urlErr)
            return@withContext PlatformCommandResult(false, urlErr)
        }

        val segments = parsed.pathSegments.orEmpty()
        val itemName = segments.getOrNull(0)?.trim().orEmpty()
        val cmd = segments.getOrNull(1)?.uppercase()?.ifBlank { "TOGGLE" } ?: "TOGGLE"
        if (!SAFE_ID_REGEX.matches(itemName)) {
            return@withContext PlatformCommandResult(false, "Invalid openHAB item name '$itemName'")
        }
        if (cmd !in setOf("ON", "OFF", "TOGGLE")) {
            return@withContext PlatformCommandResult(false, "Unsupported openHAB command '$cmd'")
        }

        try {
            val req = Request.Builder()
                .url("$baseUrl/rest/items/$itemName")
                .post(cmd.toRequestBody(TEXT_PLAIN_MEDIA_TYPE))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    PlatformCommandResult(true, "Sent $cmd to openHAB item '$itemName'")
                } else {
                    PlatformCommandResult(false, "openHAB HTTP ${resp.code} ${resp.message}".trim())
                }
            }
        } catch (e: Exception) {
            PlatformCommandResult(false, "openHAB error: ${e.localizedMessage ?: e::class.java.simpleName}")
        }
    }

    // ==================== SWITCHBOT OPEN API v1.1 ====================

    /**
     * Pure HMAC-SHA256 signer for SwitchBot Open API v1.1 headers:
     * Authorization, sign, t, nonce.
     */
    fun buildSwitchBotAuthHeaders(
        token: String,
        secret: String,
        timestampMs: Long = System.currentTimeMillis(),
        nonce: String = java.util.UUID.randomUUID().toString()
    ): Map<String, String> {
        val tStr = timestampMs.toString()
        val data = "$token$tStr$nonce"
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val rawHmac = mac.doFinal(data.toByteArray(Charsets.UTF_8))
        val sign = java.util.Base64.getEncoder().encodeToString(rawHmac)
        return mapOf(
            "Authorization" to token,
            "sign" to sign,
            "t" to tStr,
            "nonce" to nonce
        )
    }

    suspend fun discoverSwitchBotDevices(
        token: String,
        secret: String
    ): Result<List<SwitchBotDeviceItem>> = withContext(Dispatchers.IO) {
        val cleanToken = token.trim()
        val cleanSecret = secret.trim()
        if (cleanToken.length < 16 || cleanSecret.length < 16) {
            return@withContext Result.failure(
                IllegalArgumentException("Enter both your SwitchBot Token and Secret Key from SwitchBot App → Profile → Preferences → Developer Options.")
            )
        }
        try {
            val authHeaders = buildSwitchBotAuthHeaders(cleanToken, cleanSecret)
            val reqBuilder = Request.Builder()
                .url("https://api.switch-bot.com/v1.1/devices")
                .get()
            authHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("SwitchBot HTTP ${resp.code} — verify your Developer Token & Secret.")
                    )
                }
                val root = JSONObject(resp.body?.string().orEmpty())
                val statusCode = root.optInt("statusCode", 0)
                if (statusCode != 100) {
                    return@withContext Result.failure(
                        IllegalStateException("SwitchBot error ($statusCode): ${root.optString("message", "Unknown error")}")
                    )
                }
                val body = root.optJSONObject("body") ?: JSONObject()
                val out = mutableListOf<SwitchBotDeviceItem>()
                val physical = body.optJSONArray("deviceList") ?: JSONArray()
                for (i in 0 until physical.length()) {
                    val d = physical.optJSONObject(i) ?: continue
                    val id = d.optString("deviceId")
                    val name = d.optString("deviceName").ifBlank { id }
                    val type = d.optString("deviceType", "SwitchBot")
                    if (id.isNotBlank()) {
                        out.add(SwitchBotDeviceItem(id, name, type, isInfrared = false))
                    }
                }
                val ir = body.optJSONArray("infraredRemoteList") ?: JSONArray()
                for (i in 0 until ir.length()) {
                    val d = ir.optJSONObject(i) ?: continue
                    val id = d.optString("deviceId")
                    val name = d.optString("deviceName").ifBlank { id }
                    val type = d.optString("remoteType", "IR Remote")
                    if (id.isNotBlank()) {
                        out.add(SwitchBotDeviceItem(id, name, "$type (IR)", isInfrared = true))
                    }
                }
                DebugLogStore.i(LogCategory.EXECUTOR, "Loaded ${out.size} SwitchBot device(s)")
                Result.success(out.sortedBy { it.deviceName.lowercase() })
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Supports: switchbot://<device_id>/<command>?param=<optional_parameter>
     * Examples:
     * - switchbot://AABBCCDDEEFF/press
     * - switchbot://AABBCCDDEEFF/turnOn
     * - switchbot://AABBCCDDEEFF/lock
     * - switchbot://AABBCCDDEEFF/setPosition?param=0,ff,0   (open curtain)
     */
    suspend fun executeSwitchBotUri(
        rawUri: String,
        vault: SmartHomePlatformVault
    ): PlatformCommandResult = withContext(Dispatchers.IO) {
        val cfg = vault.loadSwitchBot()
            ?: return@withContext PlatformCommandResult(
                false,
                "SwitchBot Token & Secret not saved on this phone. Open Device Presets → SwitchBot to enter them."
            )
        val parsed = runCatching { Uri.parse(rawUri.trim()) }.getOrNull()
            ?: return@withContext PlatformCommandResult(false, "Invalid SwitchBot URI.")
        val deviceId = parsed.host?.trim().orEmpty()
        val command = parsed.pathSegments.firstOrNull()?.trim().orEmpty()
        val param = parsed.getQueryParameter("param")?.trim()?.ifBlank { "default" } ?: "default"

        if (!SAFE_ID_REGEX.matches(deviceId)) {
            DebugLogStore.security("Blocked invalid SwitchBot device ID", "deviceId=$deviceId")
            return@withContext PlatformCommandResult(false, "Invalid SwitchBot device ID '$deviceId'")
        }
        val allowedCommands = setOf(
            "turnOn", "turnOff", "press", "lock", "unlock",
            "setPosition", "pause", "start", "dock", "setMode"
        )
        if (command !in allowedCommands) {
            DebugLogStore.security("Blocked unsupported SwitchBot command", "command=$command")
            return@withContext PlatformCommandResult(false, "Unsupported SwitchBot command '$command'")
        }
        if (!Regex("^[A-Za-z0-9_,.:\\-]{1,64}$").matches(param)) {
            DebugLogStore.security("Blocked invalid SwitchBot command parameter")
            return@withContext PlatformCommandResult(false, "Invalid SwitchBot command parameter.")
        }

        try {
            val authHeaders = buildSwitchBotAuthHeaders(cfg.token, cfg.secret)
            val payload = JSONObject()
                .put("command", command)
                .put("parameter", param)
                .put("commandType", "command")
                .toString()

            val reqBuilder = Request.Builder()
                .url("https://api.switch-bot.com/v1.1/devices/$deviceId/commands")
                .header("Content-Type", "application/json; charset=utf8")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            authHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext PlatformCommandResult(false, "SwitchBot HTTP ${resp.code} ${resp.message}".trim())
                }
                val respObj = runCatching { JSONObject(resp.body?.string().orEmpty()) }.getOrNull()
                val statusCode = respObj?.optInt("statusCode", 100) ?: 100
                if (statusCode == 100) {
                    PlatformCommandResult(true, "SwitchBot executed '$command' on $deviceId")
                } else {
                    PlatformCommandResult(false, "SwitchBot ($statusCode): ${respObj?.optString("message", "Command rejected")}")
                }
            }
        } catch (e: Exception) {
            PlatformCommandResult(false, "SwitchBot error: ${e.localizedMessage ?: e::class.java.simpleName}")
        }
    }
}
