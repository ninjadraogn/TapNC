package com.example.automation

import com.example.data.ActionType
import com.example.data.RoutineActionData

enum class SmartLightPlatform(
    val displayName: String,
    val subtitle: String,
    val setupUrl: String?,
    val setupHint: String
) {
    TPLINK_KASA(
        displayName = "TP-Link Kasa",
        subtitle = "Direct local Wi-Fi control for Kasa KL125 / KL110 / KL130 bulbs & plugs — zero cloud, zero IFTTT, zero API key!",
        setupUrl = null,
        setupHint = "Tap 'Scan Wi-Fi for Kasa Lights' below while on home Wi-Fi to automatically find your KL125 bulb, then tap 'Test Light Action Now'!"
    ),
    TPLINK_TAPO(
        displayName = "TP-Link Tapo",
        subtitle = "Direct local Wi-Fi control for Tapo L535 / L530 / L510 bulbs & P100/P110 plugs over encrypted KLAP v2 — zero IFTTT!",
        setupUrl = null,
        setupHint = "Tap 'Scan Wi-Fi for Tapo Lights' to find your Tapo L535 bulb, enter your TP-Link email & password (saved encrypted on this phone only—never written to the NFC tag), and enable Third-Party Compatibility in the Tapo app (Me → Third-Party Services)."
    ),
    AQARA(
        displayName = "Aqara (T2 / Hub E1)",
        subtitle = "Control Aqara LED Bulb T2 & Hub E1 via IFTTT (Aqara Home) or Home Assistant.",
        setupUrl = "https://ifttt.com/aqara",
        setupHint = "Aqara Hub E1 does not expose a direct open LAN API. Pick IFTTT below (link Aqara Home at ifttt.com/aqara and paste your IFTTT Webhooks key) OR pick Home Assistant if your Hub E1 / T2 bulb is bridged there."
    ),
    IFTTT(
        displayName = "IFTTT",
        subtitle = "Works with Google Home, Aqara, Smart Life, Tuya, Wiz, Kasa, LIFX & more via an IFTTT Webhook Applet.",
        setupUrl = "https://ifttt.com/maker_webhooks/settings",
        setupHint = "Copy your personal key from the end of your Webhooks URL at ifttt.com/maker_webhooks/settings, then create an Applet: If Webhooks (Receive a web request) → Then turn off/on your light."
    ),
    LIFX(
        displayName = "LIFX Cloud",
        subtitle = "Direct LIFX Cloud API control using your personal access token — no bridge or IFTTT needed.",
        setupUrl = "https://cloud.lifx.com/settings",
        setupHint = "Generate a Personal Access Token at cloud.lifx.com/settings and paste it below. Use selector 'all' or 'label:Bedroom'."
    ),
    HOME_ASSISTANT(
        displayName = "Home Assistant",
        subtitle = "Instant local LAN or Nabu Casa webhook trigger for any Home Assistant light or script.",
        setupUrl = null,
        setupHint = "Use your Home Assistant numeric IP (e.g. http://192.168.1.25:8123) or Nabu Casa HTTPS URL — avoid '.local' if your router blocks mDNS."
    ),
    PHILIPS_HUE(
        displayName = "Philips Hue",
        subtitle = "Direct local LAN HTTP PUT to your Hue Bridge (zero cloud latency, works offline on Wi-Fi).",
        setupUrl = "https://discovery.meethue.com",
        setupHint = "Find your Bridge IP at discovery.meethue.com and enter your Hue API username + Light ID."
    ),
    SHELLY(
        displayName = "Shelly",
        subtitle = "Direct local HTTP GET to a Shelly switch, dimmer, or smart bulb on your Wi-Fi.",
        setupUrl = null,
        setupHint = "Enter the Shelly device's numeric local IP (check your router or the Shelly app)."
    ),
    WLED(
        displayName = "WLED",
        subtitle = "Direct local JSON POST to a WLED LED strip controller with native toggle support.",
        setupUrl = null,
        setupHint = "Enter your WLED controller's numeric local IP (e.g. 192.168.1.70)."
    )
}

enum class LightActionVariant(val label: String) {
    OFF("Turn Off"),
    ON("Turn On"),
    TOGGLE("Toggle")
}

data class BuiltPresetPair(
    val primaryAction: RoutineActionData,
    val secondaryAction: RoutineActionData? = null
)

/**
 * Pure builder for real, RFC-valid HTTP webhook & local-LAN smart-light actions.
 */
object SmartLightPresetBuilder {

    fun buildKasa(
        label: String,
        deviceIp: String,
        variant: LightActionVariant,
        includeOppositePair: Boolean
    ): BuiltPresetPair {
        val cleanIp = deviceIp.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .removePrefix("kasa://")
            .substringBefore("/")
            .substringBefore(":")
        val cmd = when (variant) {
            LightActionVariant.ON -> "on"
            LightActionVariant.OFF -> "off"
            LightActionVariant.TOGGLE -> "toggle"
        }
        val cleanLabel = label.trim().ifBlank { "Kasa Light" }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = if (variant == LightActionVariant.TOGGLE) cleanLabel.take(32) else "$cleanLabel ${variant.label}".take(32),
            target = "kasa://$cleanIp/$cmd",
            method = "POST",
            payload = ""
        )
        val secondary = if (includeOppositePair && variant != LightActionVariant.TOGGLE) {
            val oppCmd = if (variant == LightActionVariant.OFF) "on" else "off"
            val oppLabel = if (variant == LightActionVariant.OFF) "On" else "Off"
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "$cleanLabel $oppLabel".take(32),
                target = "kasa://$cleanIp/$oppCmd",
                method = "POST",
                payload = ""
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildTapo(
        label: String,
        deviceIp: String,
        variant: LightActionVariant,
        includeOppositePair: Boolean
    ): BuiltPresetPair {
        val cleanIp = deviceIp.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .removePrefix("tapo://")
            .substringBefore("/")
            .substringBefore(":")
        val cmd = when (variant) {
            LightActionVariant.ON -> "on"
            LightActionVariant.OFF -> "off"
            LightActionVariant.TOGGLE -> "toggle"
        }
        val cleanLabel = label.trim().ifBlank { "Tapo Light" }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = if (variant == LightActionVariant.TOGGLE) cleanLabel.take(32) else "$cleanLabel ${variant.label}".take(32),
            target = "tapo://$cleanIp/$cmd",
            method = "POST",
            payload = ""
        )
        val secondary = if (includeOppositePair && variant != LightActionVariant.TOGGLE) {
            val oppCmd = if (variant == LightActionVariant.OFF) "on" else "off"
            val oppLabel = if (variant == LightActionVariant.OFF) "On" else "Off"
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "$cleanLabel $oppLabel".take(32),
                target = "tapo://$cleanIp/$oppCmd",
                method = "POST",
                payload = ""
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildIfttt(
        label: String,
        eventName: String,
        makerKey: String,
        secondaryEventName: String = ""
    ): BuiltPresetPair {
        val cleanEvent = eventName.trim().ifBlank { "bedroom_light_off" }
        val cleanKey = makerKey.trim()
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = label.trim().ifBlank { "IFTTT $cleanEvent" }.take(32),
            target = "https://maker.ifttt.com/trigger/$cleanEvent/with/key/$cleanKey",
            method = "POST",
            payload = "{}"
        )
        val secondary = secondaryEventName.trim().takeIf { it.isNotBlank() }?.let { evt2 ->
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "IFTTT $evt2".take(32),
                target = "https://maker.ifttt.com/trigger/$evt2/with/key/$cleanKey",
                method = "POST",
                payload = "{}"
            )
        }
        return BuiltPresetPair(primary, secondary)
    }

    fun buildLifx(
        label: String,
        token: String,
        selector: String,
        variant: LightActionVariant,
        includeOppositePair: Boolean
    ): BuiltPresetPair {
        val cleanSelector = selector.trim().ifBlank { "all" }
        val cleanToken = token.trim()
        val authHeader = if (cleanToken.isNotBlank()) cleanToken else ""

        if (variant == LightActionVariant.TOGGLE) {
            val primary = RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = label.trim().ifBlank { "LIFX Toggle" }.take(32),
                target = "https://api.lifx.com/v1/lights/$cleanSelector/toggle",
                method = "POST",
                payload = "{}",
                authHeader = authHeader
            )
            return BuiltPresetPair(primary, null)
        }

        val url = "https://api.lifx.com/v1/lights/$cleanSelector/state"
        val primaryOn = variant == LightActionVariant.ON
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = label.trim().ifBlank { if (primaryOn) "LIFX On" else "LIFX Off" }.take(32),
            target = url,
            method = "PUT",
            payload = if (primaryOn) "{\"power\":\"on\"}" else "{\"power\":\"off\"}",
            authHeader = authHeader
        )
        val secondary = if (includeOppositePair) {
            val oppOn = !primaryOn
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = if (oppOn) "LIFX On" else "LIFX Off",
                target = url,
                method = "PUT",
                payload = if (oppOn) "{\"power\":\"on\"}" else "{\"power\":\"off\"}",
                authHeader = authHeader
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildHomeAssistant(
        label: String,
        baseUrl: String,
        webhookId: String,
        secondaryWebhookId: String = ""
    ): BuiltPresetPair {
        val normalizedBase = normalizeBaseUrl(baseUrl, "http://192.168.1.25:8123")
        val cleanId = webhookId.trim().ifBlank { "bedroom_light_off" }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = label.trim().ifBlank { "HA $cleanId" }.take(32),
            target = "$normalizedBase/api/webhook/$cleanId",
            method = "POST",
            payload = "{\"src\":\"nfc\"}"
        )
        val secondary = secondaryWebhookId.trim().takeIf { it.isNotBlank() }?.let { id2 ->
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "HA $id2".take(32),
                target = "$normalizedBase/api/webhook/$id2",
                method = "POST",
                payload = "{\"src\":\"nfc\"}"
            )
        }
        return BuiltPresetPair(primary, secondary)
    }

    fun buildPhilipsHue(
        label: String,
        bridgeIp: String,
        apiUsername: String,
        lightId: String,
        variant: LightActionVariant,
        includeOppositePair: Boolean
    ): BuiltPresetPair {
        val base = normalizeBaseUrl(bridgeIp, "http://192.168.1.50")
        val user = apiUsername.trim()
        val id = lightId.trim().filter { it.isDigit() }.ifBlank { "1" }
        val url = "$base/api/$user/lights/$id/state"

        val primaryOn = variant == LightActionVariant.ON
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = label.trim().ifBlank { if (primaryOn) "Hue #$id On" else "Hue #$id Off" }.take(32),
            target = url,
            method = "PUT",
            payload = if (primaryOn) "{\"on\":true,\"bri\":220}" else "{\"on\":false}"
        )
        val secondary = if (includeOppositePair) {
            val oppOn = !primaryOn
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = if (oppOn) "Hue #$id On" else "Hue #$id Off",
                target = url,
                method = "PUT",
                payload = if (oppOn) "{\"on\":true,\"bri\":220}" else "{\"on\":false}"
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildShelly(
        label: String,
        deviceIp: String,
        relayChannel: String,
        variant: LightActionVariant,
        includeOppositePair: Boolean
    ): BuiltPresetPair {
        val base = normalizeBaseUrl(deviceIp, "http://192.168.1.60")
        val ch = relayChannel.trim().filter { it.isDigit() }.ifBlank { "0" }
        val cmd = when (variant) {
            LightActionVariant.ON -> "on"
            LightActionVariant.OFF -> "off"
            LightActionVariant.TOGGLE -> "toggle"
        }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = label.trim().ifBlank { "Shelly $cmd" }.take(32),
            target = "$base/relay/$ch?turn=$cmd",
            method = "GET",
            payload = ""
        )
        val secondary = if (includeOppositePair && variant != LightActionVariant.TOGGLE) {
            val opp = if (variant == LightActionVariant.ON) "off" else "on"
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "Shelly $opp",
                target = "$base/relay/$ch?turn=$opp",
                method = "GET",
                payload = ""
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildWled(
        label: String,
        deviceIp: String,
        variant: LightActionVariant,
        includeOppositePair: Boolean
    ): BuiltPresetPair {
        val base = normalizeBaseUrl(deviceIp, "http://192.168.1.70")
        val url = "$base/json/state"
        val body = when (variant) {
            LightActionVariant.ON -> "{\"on\":true,\"bri\":180}"
            LightActionVariant.OFF -> "{\"on\":false}"
            LightActionVariant.TOGGLE -> "{\"on\":\"t\"}"
        }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = label.trim().ifBlank { "WLED ${variant.label}" }.take(32),
            target = url,
            method = "POST",
            payload = body
        )
        val secondary = if (includeOppositePair && variant != LightActionVariant.TOGGLE) {
            val oppOn = variant == LightActionVariant.OFF
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = if (oppOn) "WLED On" else "WLED Off",
                target = url,
                method = "POST",
                payload = if (oppOn) "{\"on\":true,\"bri\":180}" else "{\"on\":false}"
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    private fun normalizeBaseUrl(raw: String, defaultUrl: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return defaultUrl
        return if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }
}
