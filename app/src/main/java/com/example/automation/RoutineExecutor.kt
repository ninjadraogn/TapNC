package com.example.automation

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.Settings
import android.widget.Toast
import com.example.data.ActionType
import com.example.data.ExecutionStatus
import com.example.data.RoutineActionData
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class StepExecutionResult(
    val action: RoutineActionData,
    val succeeded: Boolean,
    val message: String,
    val latencyMs: Long
)

data class RoutineExecutionReport(
    val routineName: String,
    val routineId: String?,
    val tagUid: String?,
    val status: ExecutionStatus,
    val steps: List<StepExecutionResult>,
    val summary: String,
    val errorDetail: String?
)

/**
 * Executes smart home routine actions: Google Home / Assistant deep links,
 * real OkHttp webhooks (Home Assistant, IFTTT, Make, custom REST), and Android device actions.
 */
class RoutineExecutor(private val context: Context) {

    private val tapoCredentialStore: TapoCredentialStore by lazy {
        TapoCredentialStore(context)
    }

    private val platformVault: SmartHomePlatformVault by lazy {
        SmartHomePlatformVault(context)
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun showProgressToast(message: String) {
        mainHandler.post {
            runCatching {
                Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    suspend fun executeRoutine(
        routineName: String,
        actions: List<RoutineActionData>,
        routineId: String? = null,
        tagUid: String? = null,
        showRetryToasts: Boolean = true,
        onProgress: ((String) -> Unit)? = null
    ): RoutineExecutionReport {
        DebugLogStore.i(
            LogCategory.EXECUTOR,
            "Executing routine '$routineName' (${actions.size} actions)",
            "tagUid=${tagUid ?: "manual"}"
        )

        if (actions.isEmpty()) {
            return RoutineExecutionReport(
                routineName = routineName,
                routineId = routineId,
                tagUid = tagUid,
                status = ExecutionStatus.SUCCESS,
                steps = emptyList(),
                summary = "Payload read cleanly (no executable steps defined).",
                errorDetail = null
            )
        }

        val progressDispatcher: ((String) -> Unit)? = if (showRetryToasts || onProgress != null) {
            { msg ->
                onProgress?.invoke(msg)
                if (showRetryToasts) showProgressToast(msg)
            }
        } else null

        val results = mutableListOf<StepExecutionResult>()
        for (action in actions) {
            val start = System.currentTimeMillis()
            val stepResult = when (action.actionType()) {
                ActionType.GOOGLE_HOME -> executeGoogleHomeLink(action, start)
                ActionType.WEBHOOK -> executeWebhook(action, start, progressDispatcher)
                ActionType.DEVICE_VOLUME -> executeVolumeAction(action, start)
                ActionType.DEVICE_DND -> executeDndAction(action, start)
                ActionType.DEVICE_SETTINGS -> executeSettingsPanel(action, start)
                ActionType.DEVICE_APP -> executeLaunchApp(action, start)
                ActionType.DEVICE_TIMER -> executeTimerAction(action, start)
                ActionType.WAIT_DELAY -> executeDelayAction(action, start, progressDispatcher)
            }
            results.add(stepResult)
            if (stepResult.succeeded) {
                DebugLogStore.i(
                    LogCategory.EXECUTOR,
                    "Step OK [${action.actionType().shortCode}] ${action.label}: ${stepResult.message} (${stepResult.latencyMs}ms)"
                )
            } else {
                DebugLogStore.e(
                    LogCategory.EXECUTOR,
                    "Step FAILED [${action.actionType().shortCode}] ${action.label}: ${stepResult.message}"
                )
            }
        }

        val okCount = results.count { it.succeeded }
        val status = when {
            okCount == results.size -> ExecutionStatus.SUCCESS
            okCount > 0 -> ExecutionStatus.PARTIAL
            else -> ExecutionStatus.FAILED
        }
        val summary = "$okCount/${results.size} actions completed"
        val firstError = results.firstOrNull { !it.succeeded }?.message

        return RoutineExecutionReport(
            routineName = routineName,
            routineId = routineId,
            tagUid = tagUid,
            status = status,
            steps = results,
            summary = summary,
            errorDetail = firstError
        )
    }

    private suspend fun executeGoogleHomeLink(action: RoutineActionData, startMs: Long): StepExecutionResult =
        withContext(Dispatchers.Main) {
            val rawTarget = action.target.trim().ifBlank { "googlehome://app" }
            val lower = rawTarget.lowercase()
            val pm = context.packageManager

            try {
                // 0. Enforce safe scheme/host policy before routing any external URI
                if (lower != "voice" && lower != "assistant" && !isAllowedExternalUriScheme(rawTarget)) {
                    DebugLogStore.security("Blocked unsafe URI scheme", "target=$rawTarget")
                    return@withContext StepExecutionResult(
                        action = action,
                        succeeded = false,
                        message = "Blocked unsafe or malformed URI in '$rawTarget' (only safe https://, googlehome://, assistant://, and voice:// targets are permitted)",
                        latencyMs = System.currentTimeMillis() - startMs
                    )
                }

                // 1. Voice Assistant trigger (assistant://voice or voice://)
                if (lower.startsWith("assistant://") || lower.startsWith("voice://") || lower == "voice" || lower == "assistant") {
                    val voiceIntent = Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val launched = try {
                        context.startActivity(voiceIntent)
                        true
                    } catch (_: ActivityNotFoundException) {
                        try {
                            context.startActivity(Intent(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            true
                        } catch (_: Exception) {
                            false
                        }
                    }
                    return@withContext if (launched) {
                        StepExecutionResult(
                            action = action,
                            succeeded = true,
                            message = "Launched Google Assistant voice prompt",
                            latencyMs = System.currentTimeMillis() - startMs
                        )
                    } else {
                        StepExecutionResult(
                            action = action,
                            succeeded = false,
                            message = "No voice assistant handler available on this device",
                            latencyMs = System.currentTimeMillis() - startMs
                        )
                    }
                }

                // 2. Google Assistant Routine shortcut URL (https://assistant.google.com/...)
                if (lower.startsWith("https://assistant.google.com/")) {
                    val targeted = Intent(Intent.ACTION_VIEW, Uri.parse(rawTarget)).apply {
                        setPackage("com.google.android.googlequicksearchbox")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (targeted.resolveActivity(pm) != null) {
                        context.startActivity(targeted)
                        return@withContext StepExecutionResult(
                            action = action,
                            succeeded = true,
                            message = "Triggered Google Assistant shortcut link",
                            latencyMs = System.currentTimeMillis() - startMs
                        )
                    }
                }

                // 3. Google Home URI (googlehome://...) -> try explicit Google Home deep link first, then launch native Google Home app
                if (lower.startsWith("googlehome://")) {
                    val deepLinkIntent = Intent(Intent.ACTION_VIEW, Uri.parse(rawTarget)).apply {
                        setPackage(GOOGLE_HOME_PACKAGE)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (deepLinkIntent.resolveActivity(pm) != null) {
                        context.startActivity(deepLinkIntent)
                        return@withContext StepExecutionResult(
                            action = action,
                            succeeded = true,
                            message = "Opened Google Home deep link ($rawTarget)",
                            latencyMs = System.currentTimeMillis() - startMs
                        )
                    }

                    val launchHomeIntent = pm.getLaunchIntentForPackage(GOOGLE_HOME_PACKAGE)
                    if (launchHomeIntent != null) {
                        launchHomeIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(launchHomeIntent)
                        return@withContext StepExecutionResult(
                            action = action,
                            succeeded = true,
                            message = "Opened Google Home app (Google blocks silent 3rd-party device toggles—use a Webhook step for automatic 1-tap light control)",
                            latencyMs = System.currentTimeMillis() - startMs
                        )
                    }
                }

                // 4. General URI — strictly allow only HTTPS web URLs (block tel:, sms:, file:, content:, intent:, javascript:, http:)
                if (!isAllowedExternalUriScheme(rawTarget)) {
                    DebugLogStore.security("Blocked unsafe URI scheme", "target=$rawTarget")
                    return@withContext StepExecutionResult(
                        action = action,
                        succeeded = false,
                        message = "Blocked unsafe URI scheme in '$rawTarget' (only https://, googlehome://, assistant://, and voice:// are permitted)",
                        latencyMs = System.currentTimeMillis() - startMs
                    )
                }
                val generalIntent = Intent(Intent.ACTION_VIEW, Uri.parse(rawTarget)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (generalIntent.resolveActivity(pm) != null) {
                    context.startActivity(generalIntent)
                    return@withContext StepExecutionResult(
                        action = action,
                        succeeded = true,
                        message = "Launched URI ($rawTarget)",
                        latencyMs = System.currentTimeMillis() - startMs
                    )
                }

                // 5. Fallback: try launching Google Home app natively before falling back to Chrome
                val fallbackApp = pm.getLaunchIntentForPackage(GOOGLE_HOME_PACKAGE)
                if (fallbackApp != null) {
                    fallbackApp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(fallbackApp)
                    return@withContext StepExecutionResult(
                        action = action,
                        succeeded = true,
                        message = "Opened Google Home app (URI '$rawTarget' has no direct handler)",
                        latencyMs = System.currentTimeMillis() - startMs
                    )
                }

                val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://home.google.com")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(webIntent)
                StepExecutionResult(
                    action = action,
                    succeeded = true,
                    message = "Google Home app not installed; opened home.google.com",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            } catch (e: Exception) {
                StepExecutionResult(
                    action = action,
                    succeeded = false,
                    message = "Google Home launch error: ${e.localizedMessage ?: e::class.java.simpleName}",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
        }

    companion object {
        private const val GOOGLE_HOME_PACKAGE = "com.google.android.apps.chromecast.app"
        private val FORBIDDEN_CUSTOM_HEADERS = setOf(
            "host", "content-length", "transfer-encoding", "cookie", "connection", "upgrade"
        )

        private val SAFE_PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
        private val BLOCKED_LAUNCH_PACKAGES = setOf(
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.samsung.android.packageinstaller",
            "com.miui.packageinstaller"
        )

        /**
         * Validates an Android package name before launching from an NFC routine.
         * Rejects malformed strings, self-relaunch loops, and system package installers.
         */
        internal fun isSafeLaunchPackage(pkg: String, ownPackageName: String? = null): Boolean {
            val trimmed = pkg.trim()
            if (trimmed.length !in 3..128) return false
            if (!SAFE_PACKAGE_REGEX.matches(trimmed)) return false
            val lower = trimmed.lowercase()
            if (lower in BLOCKED_LAUNCH_PACKAGES) return false
            if (!ownPackageName.isNullOrBlank() && lower == ownPackageName.lowercase()) return false
            return true
        }

        /**
         * Restricts ACTION_VIEW deep links triggered from NFC tags to safe schemes,
         * rejecting whitespace/control characters, embedded user:pass@, and loopback/metadata hosts on HTTPS.
         */
        internal fun isAllowedExternalUriScheme(rawUri: String): Boolean {
            val trimmed = rawUri.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isISOControl() || it.isWhitespace() }) {
                return false
            }
            val parsed = try {
                java.net.URI(trimmed)
            } catch (_: Exception) {
                return false
            }
            val scheme = parsed.scheme?.lowercase().orEmpty()
            if (!parsed.rawUserInfo.isNullOrEmpty()) {
                return false
            }
            return when (scheme) {
                "googlehome", "assistant", "voice" -> true
                "https" -> {
                    val host = parsed.host?.trim()?.lowercase()?.trim('[', ']')?.trimEnd('.').orEmpty()
                    host.isNotEmpty() && !isBlockedLoopbackOrMetadataHost(host)
                }
                else -> false
            }
        }

        /**
         * Validates outbound webhook URLs against loopback/metadata SSRF and blocks cleartext HTTP
         * to public internet hosts (cleartext HTTP is permitted only on private RFC-1918 LANs or .local mDNS).
         * Returns an error reason string if blocked, or null if allowed.
         */
        internal fun validateWebhookUrl(rawUrl: String): String? {
            val trimmed = rawUrl.trim()
            if (trimmed.contains('\r') || trimmed.contains('\n')) {
                return "Malformed webhook URL"
            }
            val parsed = try {
                java.net.URI(trimmed)
            } catch (_: Exception) {
                return "Malformed webhook URL"
            }
            val scheme = parsed.scheme?.lowercase().orEmpty()
            if (scheme != "https" && scheme != "http") {
                return "Unsupported webhook scheme '$scheme' (must be https:// or local-LAN http://)"
            }
            if (!parsed.rawUserInfo.isNullOrEmpty()) {
                return "Embedded credentials in URL (user:pass@host) are not allowed"
            }
            val host = parsed.host?.trim()?.lowercase()?.trim('[', ']')?.trimEnd('.').orEmpty()
            if (host.isEmpty()) {
                return "Webhook URL is missing a valid host"
            }
            if (isBlockedLoopbackOrMetadataHost(host)) {
                return "Blocked loopback, link-local, or non-standard address ($host)"
            }
            if (scheme == "http" && !isPrivateLanHost(host)) {
                return "Cleartext http:// is restricted to private home Wi-Fi IPs; use https:// for public webhooks ($host)"
            }
            return null
        }

        internal fun isBlockedLoopbackOrMetadataHost(rawHost: String): Boolean {
            val host = rawHost.trim().lowercase().trim('[', ']').trimEnd('.')
            if (host.isEmpty()) return true
            if (host == "localhost" || host.endsWith(".localhost") ||
                host == "metadata.google.internal" || host.endsWith(".metadata.google.internal") ||
                host == "metadata.goog" ||
                host == "::1" || host == "0.0.0.0" || host == "::" ||
                host == "0:0:0:0:0:0:0:1" || host == "0:0:0:0:0:0:0:0"
            ) {
                return true
            }
            if (host.startsWith("fe80:") || host.startsWith("127.") || host.startsWith("169.254.") || host.startsWith("0.") ||
                host.startsWith("::127.") || host.startsWith("::169.254.") || host.startsWith("::0.")
            ) {
                return true
            }
            // Block IPv4-mapped IPv6 loopback/metadata/unspecified forms (e.g. ::ffff:127.0.0.1, ::ffff:7f00:1, ::ffff:a9fe:a9fe)
            val mappedPrefix = when {
                host.startsWith("::ffff:") -> "::ffff:"
                host.startsWith("0:0:0:0:0:ffff:") -> "0:0:0:0:0:ffff:"
                else -> null
            }
            if (mappedPrefix != null) {
                val mapped = host.removePrefix(mappedPrefix)
                if (mapped.startsWith("127.") || mapped.startsWith("169.254.") || mapped.startsWith("0.") ||
                    mapped.startsWith("7f") || mapped.startsWith("a9fe") || mapped.startsWith("0:")
                ) {
                    return true
                }
            }
            // Block decimal/hex single-integer IP encodings (e.g. 2130706433 or 0x7f000001) and octal dotted-quads (e.g. 0177.0.0.1)
            if (host.matches(Regex("^\\d+$")) || host.startsWith("0x")) {
                return true
            }
            val dottedParts = host.split('.')
            if (dottedParts.size in 2..4 && dottedParts.all { it.matches(Regex("^[0-9a-fx]+$")) }) {
                if (dottedParts.any { it.startsWith("0x") || (it.length > 1 && it.startsWith("0")) }) {
                    return true
                }
            }
            return false
        }

        internal fun isPrivateLanHost(host: String): Boolean {
            if (TapoLanController.isPrivateIpv4(host)) return true
            if (host.endsWith(".local") && !host.contains("..")) return true
            return false
        }

        /**
         * Validates and parses an optional auth header, rejecting CRLF injection and restricted transport headers.
         */
        internal fun parseSafeAuthHeader(rawHeader: String): Pair<String, String>? {
            val trimmed = rawHeader.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.contains('\r') || trimmed.contains('\n')) return null
            return if (trimmed.contains(':')) {
                val key = trimmed.substringBefore(':').trim()
                val value = trimmed.substringAfter(':').trim()
                if (key.isEmpty() || value.isEmpty()) return null
                if (!key.matches(Regex("^[A-Za-z0-9\\-]+$"))) return null
                if (key.lowercase() in FORBIDDEN_CUSTOM_HEADERS) return null
                key to value
            } else {
                "Authorization" to "Bearer $trimmed"
            }
        }
    }

    suspend fun executeSingleAction(
        action: RoutineActionData,
        showRetryToasts: Boolean = true,
        onProgress: ((String) -> Unit)? = null
    ): StepExecutionResult {
        val start = System.currentTimeMillis()
        val progressDispatcher: ((String) -> Unit)? = if (showRetryToasts || onProgress != null) {
            { msg ->
                onProgress?.invoke(msg)
                if (showRetryToasts) showProgressToast(msg)
            }
        } else null
        return when (action.actionType()) {
            ActionType.GOOGLE_HOME -> executeGoogleHomeLink(action, start)
            ActionType.WEBHOOK -> executeWebhook(action, start, progressDispatcher)
            ActionType.DEVICE_VOLUME -> executeVolumeAction(action, start)
            ActionType.DEVICE_DND -> executeDndAction(action, start)
            ActionType.DEVICE_SETTINGS -> executeSettingsPanel(action, start)
            ActionType.DEVICE_APP -> executeLaunchApp(action, start)
            ActionType.DEVICE_TIMER -> executeTimerAction(action, start)
            ActionType.WAIT_DELAY -> executeDelayAction(action, start, progressDispatcher)
        }
    }

    private suspend fun executeDelayAction(
        action: RoutineActionData,
        startMs: Long,
        onProgress: ((String) -> Unit)?
    ): StepExecutionResult {
        val seconds = action.valueInt.toInt().coerceIn(1, 300)
        if (seconds >= 5) {
            onProgress?.invoke("Waiting ${seconds}s before next step…")
        }
        delay(seconds * 1000L)
        return StepExecutionResult(
            action = action,
            succeeded = true,
            message = "Waited ${seconds}s",
            latencyMs = System.currentTimeMillis() - startMs
        )
    }

    private suspend fun executeWebhook(
        action: RoutineActionData,
        startMs: Long,
        onProgress: ((String) -> Unit)? = null
    ): StepExecutionResult =
        withContext(Dispatchers.IO) {
            val url = action.target.trim()
            if (url.startsWith("kasa://", ignoreCase = true)) {
                val kasaRes = KasaLanController.executeKasaUri(
                    rawUri = url,
                    expectedAliasHint = action.label,
                    context = context,
                    tapoCredentials = tapoCredentialStore.loadCredentials(),
                    onProgress = onProgress
                )
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = kasaRes.succeeded,
                    message = kasaRes.message,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (url.startsWith("tapo://", ignoreCase = true)) {
                val tapoRes = TapoLanController.executeTapoUri(
                    rawUri = url,
                    credentials = tapoCredentialStore.loadCredentials(),
                    expectedLabelHint = action.label,
                    context = context,
                    onProgress = onProgress
                )
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = tapoRes.succeeded,
                    message = tapoRes.message,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (url.startsWith("ha://", ignoreCase = true)) {
                val res = SmartHomePlatformController.executeHomeAssistantUri(url, platformVault)
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = res.succeeded,
                    message = res.message,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (url.startsWith("alexa://", ignoreCase = true)) {
                val res = SmartHomePlatformController.executeAlexaUri(context, url, platformVault)
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = res.succeeded,
                    message = res.message,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (url.startsWith("st://", ignoreCase = true)) {
                val res = SmartHomePlatformController.executeSmartThingsUri(url, platformVault)
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = res.succeeded,
                    message = res.message,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (url.startsWith("hubitat://", ignoreCase = true)) {
                val res = SmartHomePlatformController.executeHubitatUri(url, platformVault)
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = res.succeeded,
                    message = res.message,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (url.startsWith("openhab://", ignoreCase = true)) {
                val res = SmartHomePlatformController.executeOpenHabUri(url)
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = res.succeeded,
                    message = res.message,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (url.startsWith("roku://", ignoreCase = true)) {
                val res = RokuEcpController.executeRokuUri(
                    rawUri = url,
                    expectedNameHint = action.label,
                    context = context,
                    onProgress = onProgress
                )
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = res.succeeded,
                    message = res.message,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (url.startsWith("sonos://", ignoreCase = true)) {
                val res = SonosLanController.executeSonosUri(
                    rawUri = url,
                    expectedRoomHint = action.label,
                    context = context,
                    onProgress = onProgress
                )
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = res.succeeded,
                    message = res.message,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (url.startsWith("wol://", ignoreCase = true)) {
                val res = WakeOnLanController.executeWolUri(url)
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = res.succeeded,
                    message = res.message,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (url.startsWith("esphome://", ignoreCase = true)) {
                val res = EspHomeLanController.executeEspHomeUri(url)
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = res.succeeded,
                    message = res.message,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (url.startsWith("switchbot://", ignoreCase = true)) {
                val res = SmartHomePlatformController.executeSwitchBotUri(url, platformVault)
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = res.succeeded,
                    message = res.message,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                DebugLogStore.security("Blocked webhook with unsupported protocol scheme", "url=$url")
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = false,
                    message = "Invalid target URL (unsupported protocol scheme)",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            val urlError = validateWebhookUrl(url)
            if (urlError != null) {
                DebugLogStore.security("Blocked unsafe webhook URL", urlError)
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = false,
                    message = urlError,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (url.contains("YOUR_IFTTT_KEY", ignoreCase = true) || url.contains("YOUR_HUE_USER", ignoreCase = true)) {
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = false,
                    message = "Placeholder API key detected — open Device Presets and paste your real key before writing the tag.",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            val method = action.method.uppercase().ifBlank { "POST" }
            try {
                val builder = Request.Builder().url(url)
                if (action.authHeader.isNotBlank()) {
                    val safeHeader = parseSafeAuthHeader(action.authHeader)
                    if (safeHeader == null) {
                        DebugLogStore.security("Blocked invalid or unsafe custom webhook header")
                        return@withContext StepExecutionResult(
                            action = action,
                            succeeded = false,
                            message = "Blocked invalid or unsafe webhook header",
                            latencyMs = System.currentTimeMillis() - startMs
                        )
                    }
                    builder.addHeader(safeHeader.first, safeHeader.second)
                }
                val jsonMediaType = "application/json; charset=utf-8".toMediaType()
                when (method) {
                    "GET" -> builder.get()
                    "PUT" -> builder.put((action.payload.ifBlank { "{}" }).toRequestBody(jsonMediaType))
                    "DELETE" -> builder.delete()
                    else -> builder.post((action.payload.ifBlank { "{}" }).toRequestBody(jsonMediaType))
                }

                httpClient.newCall(builder.build()).execute().use { response ->
                    val latency = System.currentTimeMillis() - startMs
                    if (response.isSuccessful) {
                        StepExecutionResult(
                            action = action,
                            succeeded = true,
                            message = "$method HTTP ${response.code} OK",
                            latencyMs = latency
                        )
                    } else {
                        val hint = when {
                            (response.code == 401 || response.code == 403) && url.contains("maker.ifttt.com", ignoreCase = true) ->
                                "$method HTTP ${response.code} Unauthorized — invalid IFTTT Webhooks key. Copy your real key from ifttt.com/maker_webhooks/settings in Device Presets."
                            response.code == 401 || response.code == 403 ->
                                "$method HTTP ${response.code} Unauthorized — check your API key, Bearer token, or bridge username."
                            response.code == 404 ->
                                "$method HTTP 404 Not Found — verify the webhook ID / event name / light ID."
                            else ->
                                "$method HTTP ${response.code} ${response.message}".trim()
                        }
                        StepExecutionResult(
                            action = action,
                            succeeded = false,
                            message = hint,
                            latencyMs = latency
                        )
                    }
                }
            } catch (e: java.net.UnknownHostException) {
                StepExecutionResult(
                    action = action,
                    succeeded = false,
                    message = "Host not reachable (${e.localizedMessage ?: "DNS lookup failed"}). Use your hub's numeric local IP (e.g. 192.168.1.x) or a public HTTPS webhook URL.",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            } catch (e: Exception) {
                StepExecutionResult(
                    action = action,
                    succeeded = false,
                    message = "Webhook network error: ${e.localizedMessage ?: e::class.java.simpleName}",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
        }

    private suspend fun executeVolumeAction(action: RoutineActionData, startMs: Long): StepExecutionResult =
        withContext(Dispatchers.Main) {
            try {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val percent = action.valueInt.toInt().coerceIn(0, 100)
                val stream = if (action.target.equals("ring", ignoreCase = true)) {
                    AudioManager.STREAM_RING
                } else {
                    AudioManager.STREAM_MUSIC
                }
                val maxVol = audioManager.getStreamMaxVolume(stream)
                val targetIndex = ((percent / 100f) * maxVol).toInt().coerceIn(0, maxVol)
                audioManager.setStreamVolume(stream, targetIndex, AudioManager.FLAG_SHOW_UI)
                StepExecutionResult(
                    action = action,
                    succeeded = true,
                    message = "Set ${if (stream == AudioManager.STREAM_RING) "Ring" else "Media"} volume to $percent%",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            } catch (e: Exception) {
                StepExecutionResult(
                    action = action,
                    succeeded = false,
                    message = "Volume control error: ${e.localizedMessage}",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
        }

    private suspend fun executeDndAction(action: RoutineActionData, startMs: Long): StepExecutionResult =
        withContext(Dispatchers.Main) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (nm.isNotificationPolicyAccessGranted) {
                    val enable = action.valueInt != 0L
                    nm.setInterruptionFilter(
                        if (enable) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                        else NotificationManager.INTERRUPTION_FILTER_ALL
                    )
                    StepExecutionResult(
                        action = action,
                        succeeded = true,
                        message = if (enable) "Enabled Do Not Disturb (Priority)" else "Disabled Do Not Disturb",
                        latencyMs = System.currentTimeMillis() - startMs
                    )
                } else {
                    val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    StepExecutionResult(
                        action = action,
                        succeeded = true,
                        message = "Opened DND Policy Access settings (grant access for automatic DND)",
                        latencyMs = System.currentTimeMillis() - startMs
                    )
                }
            } catch (e: Exception) {
                StepExecutionResult(
                    action = action,
                    succeeded = false,
                    message = "DND action error: ${e.localizedMessage}",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
        }

    private suspend fun executeSettingsPanel(action: RoutineActionData, startMs: Long): StepExecutionResult =
        withContext(Dispatchers.Main) {
            try {
                val target = action.target.lowercase()
                val intentAction = when {
                    target.contains("bluetooth") -> Settings.ACTION_BLUETOOTH_SETTINGS
                    target.contains("nfc") -> Settings.ACTION_NFC_SETTINGS
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                    else -> Settings.ACTION_WIFI_SETTINGS
                }
                context.startActivity(Intent(intentAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                StepExecutionResult(
                    action = action,
                    succeeded = true,
                    message = "Opened system connectivity settings",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            } catch (e: Exception) {
                StepExecutionResult(
                    action = action,
                    succeeded = false,
                    message = "Settings panel error: ${e.localizedMessage}",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
        }

    private suspend fun executeLaunchApp(action: RoutineActionData, startMs: Long): StepExecutionResult =
        withContext(Dispatchers.Main) {
            val pkg = action.target.trim()
            if (pkg.isBlank()) {
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = false,
                    message = "App package name is empty",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            if (!isSafeLaunchPackage(pkg, context.packageName)) {
                DebugLogStore.security("Blocked disallowed app launch target", "pkg=$pkg")
                return@withContext StepExecutionResult(
                    action = action,
                    succeeded = false,
                    message = "Blocked invalid or restricted app package '$pkg'",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
            val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                StepExecutionResult(
                    action = action,
                    succeeded = true,
                    message = "Launched app ($pkg)",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            } else {
                StepExecutionResult(
                    action = action,
                    succeeded = false,
                    message = "App '$pkg' is not installed on this device",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
        }

    private suspend fun executeTimerAction(action: RoutineActionData, startMs: Long): StepExecutionResult =
        withContext(Dispatchers.Main) {
            try {
                val seconds = action.valueInt.toInt().coerceIn(5, 86400)
                val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    putExtra(AlarmClock.EXTRA_MESSAGE, action.label.ifBlank { "TapNC NFC Timer" })
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                StepExecutionResult(
                    action = action,
                    succeeded = true,
                    message = "Started ${seconds}s timer",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            } catch (e: Exception) {
                StepExecutionResult(
                    action = action,
                    succeeded = false,
                    message = "Timer action error: ${e.localizedMessage}",
                    latencyMs = System.currentTimeMillis() - startMs
                )
            }
        }
}
