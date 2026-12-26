package com.example.automation

import com.example.data.ActionType
import com.example.data.RoutineActionData

enum class HomeAssistantMode(val label: String) {
    REST_ENTITY("Direct Entity"),
    TAG_EVENT("HA Tag Event"),
    WEBHOOK("Webhook"),
    COMPANION_URL("HA App URL")
}

enum class AlexaTriggerMode(val label: String) {
    VOICE_MONKEY("Voice Monkey (Silent)"),
    URL_TRIGGER("Routine URL"),
    OPEN_APP("Open Alexa App")
}

enum class SmartDeviceCategory(val label: String) {
    ALL("All"),
    LIGHTS_PLUGS("Lights & Plugs"),
    TV_AUDIO("TV & Audio"),
    CLIMATE_FANS("Climate & Fans"),
    LOCKS_GARAGE("Locks & Garage"),
    BLINDS_VACUUMS("Blinds & Vacuums"),
    PC_DAILY("PC & Phone"),
    HUBS_VOICE("Hubs & Voice")
}

enum class RokuActionPreset(val label: String, val path: String) {
    POWER("Power Toggle", "keypress/Power"),
    POWER_OFF("TV Off", "keypress/PowerOff"),
    PLAY_PAUSE("Play / Pause", "keypress/Play"),
    MUTE("Mute Toggle", "keypress/VolumeMute"),
    HOME("Roku Home", "keypress/Home"),
    HDMI1("Input HDMI 1", "keypress/InputHDMI1"),
    HDMI2("Input HDMI 2", "keypress/InputHDMI2"),
    NETFLIX("Launch Netflix", "launch/12"),
    YOUTUBE("Launch YouTube", "launch/837"),
    DISNEY_PLUS("Launch Disney+", "launch/291097"),
    PLEX("Launch Plex", "launch/13535"),
    SPOTIFY("Launch Spotify", "launch/22297")
}

enum class SonosActionPreset(val label: String, val path: String) {
    PLAY("Play", "play"),
    PAUSE("Pause", "pause"),
    NEXT("Next Track", "next"),
    PREV("Previous Track", "prev"),
    MUTE("Mute", "mute"),
    UNMUTE("Unmute", "unmute"),
    VOLUME("Set Volume %", "vol")
}

enum class SwitchBotCommandPreset(val label: String, val command: String, val param: String = "default", val oppCommand: String? = null, val oppParam: String = "default") {
    PRESS_BOT("Press Bot", "press"),
    TURN_ON("Turn On", "turnOn", oppCommand = "turnOff"),
    TURN_OFF("Turn Off", "turnOff", oppCommand = "turnOn"),
    CURTAIN_OPEN("Open Curtain / Blinds", "setPosition", param = "0,ff,0", oppCommand = "setPosition", oppParam = "0,ff,100"),
    CURTAIN_CLOSE("Close Curtain / Blinds", "setPosition", param = "0,ff,100", oppCommand = "setPosition", oppParam = "0,ff,0"),
    LOCK("Lock Door", "lock", oppCommand = "unlock"),
    UNLOCK("Unlock Door", "unlock", oppCommand = "lock"),
    VACUUM_START("Start Vacuum", "start", oppCommand = "dock"),
    VACUUM_DOCK("Dock Vacuum", "dock", oppCommand = "start")
}

enum class EspHomeDomain(val label: String, val domain: String, val exampleEntity: String) {
    SWITCH("Switch / Plug", "switch", "coffee_maker"),
    COVER("Garage / Blinds", "cover", "garage_door"),
    FAN("Fan", "fan", "bedroom_fan"),
    BUTTON("Momentary Button", "button", "garage_trigger"),
    LOCK("Smart Lock", "lock", "front_door"),
    LIGHT("Light", "light", "desk_lamp")
}

enum class PhoneUtilityPreset(val title: String, val subtitle: String, val room: String) {
    LAUNDRY_TIMER("Laundry / Cooking Timer", "Starts a 45-minute phone timer on tap — zero Wi-Fi or hub needed", "Laundry"),
    BEDSIDE_SLEEP("Bedside Sleep Mode", "Turns on Do Not Disturb & lowers media volume to 10%", "Bedroom"),
    DESK_FOCUS("Desk Focus (25m Pomodoro)", "Enables Do Not Disturb & starts a 25-minute focus timer", "Office"),
    CAR_COMMUTE("Car / Workout Mode", "Opens Bluetooth panel & raises media volume to 85%", "Car"),
    WIFI_CAST_PANEL("Quick Wi-Fi Panel", "Opens Android's Wi-Fi & internet quick panel instantly", "Entryway")
}

enum class SmartLightPlatform(
    val displayName: String,
    val subtitle: String,
    val setupUrl: String?,
    val setupHint: String,
    val categories: Set<SmartDeviceCategory>
) {
    TPLINK_KASA(
        displayName = "TP-Link Kasa",
        subtitle = "Direct local Wi-Fi control for Kasa bulbs, smart plugs, switches & power strips — zero cloud, zero API key!",
        setupUrl = null,
        setupHint = "Tap 'Scan Wi-Fi for Kasa Devices' below while on home Wi-Fi to automatically find your bulb, plug, or fan switch, then tap 'Test Action Now'!",
        categories = setOf(SmartDeviceCategory.LIGHTS_PLUGS, SmartDeviceCategory.CLIMATE_FANS)
    ),
    TPLINK_TAPO(
        displayName = "TP-Link Tapo",
        subtitle = "Direct local Wi-Fi control for Tapo bulbs & P100/P110 smart plugs over encrypted KLAP v2 — zero IFTTT!",
        setupUrl = null,
        setupHint = "Tap 'Scan Wi-Fi for Tapo Devices', enter your TP-Link email & password (encrypted on this phone only—never written to NFC tags), and enable Third-Party Compatibility in the Tapo app.",
        categories = setOf(SmartDeviceCategory.LIGHTS_PLUGS, SmartDeviceCategory.CLIMATE_FANS)
    ),
    HOME_ASSISTANT(
        displayName = "Home Assistant",
        subtitle = "Control any Home Assistant thermostat, garage cover, smart lock, robot vacuum, media player, fan, light, scene, or Matter device.",
        setupUrl = "https://www.home-assistant.io/integrations/tag/",
        setupHint = "Direct Entity & HA Tag Event use a Long-Lived Access Token (encrypted on this phone, never on the NFC tag) and browse live HA entities (climate, cover, lock, vacuum, media_player, fan, light, scene). HA App URL works on iOS & Android.",
        categories = setOf(
            SmartDeviceCategory.HUBS_VOICE,
            SmartDeviceCategory.LIGHTS_PLUGS,
            SmartDeviceCategory.CLIMATE_FANS,
            SmartDeviceCategory.LOCKS_GARAGE,
            SmartDeviceCategory.BLINDS_VACUUMS,
            SmartDeviceCategory.TV_AUDIO
        )
    ),
    ROKU_TV(
        displayName = "Roku TV / Stick",
        subtitle = "100% local Wi-Fi TV control (Power, Mute, Play/Pause, HDMI inputs, Netflix, YouTube, Plex, Spotify) via Roku ECP — zero cloud!",
        setupUrl = null,
        setupHint = "Tap 'Scan Wi-Fi for Roku TVs' below or enter your Roku's local IP. Make sure Settings → System → Advanced → Control by mobile apps is set to Enabled or Default on your Roku.",
        categories = setOf(SmartDeviceCategory.TV_AUDIO)
    ),
    SONOS(
        displayName = "Sonos Speaker",
        subtitle = "Direct local Wi-Fi UPnP control for Sonos speakers (Play, Pause, Next Track, Mute, Volume presets) — zero cloud, zero login!",
        setupUrl = null,
        setupHint = "Enter your Sonos speaker's local Wi-Fi IP (find it in Sonos App → Settings → About My System). Works offline over local Wi-Fi!",
        categories = setOf(SmartDeviceCategory.TV_AUDIO)
    ),
    SWITCHBOT(
        displayName = "SwitchBot",
        subtitle = "Control SwitchBot Curtains, Blind Tilt, Fingerbots, Smart Locks, Humidifiers, Vacuums, Fans & IR AC/TVs via API v1.1.",
        setupUrl = "https://github.com/OpenWonderLabs/SwitchBotAPI",
        setupHint = "In the SwitchBot app go to Profile → Preferences → tap App Version 10 times → Developer Options to copy your Token & Secret. Stored encrypted in Android Keystore—never on NFC tags!",
        categories = setOf(
            SmartDeviceCategory.BLINDS_VACUUMS,
            SmartDeviceCategory.LOCKS_GARAGE,
            SmartDeviceCategory.CLIMATE_FANS,
            SmartDeviceCategory.LIGHTS_PLUGS
        )
    ),
    WAKE_ON_LAN(
        displayName = "PC / NAS (WoL)",
        subtitle = "Wake a desktop PC, Mac, Steam Deck, or NAS server over Wi-Fi with a 1-tap Wake-on-LAN magic packet — fits on NTAG213!",
        setupUrl = null,
        setupHint = "Enter your PC/NAS Ethernet MAC address (e.g. AA:BB:CC:DD:EE:FF) and enable Wake-on-LAN in BIOS/OS settings. Ultra-compact payload (~55B) fits easily on tiny 144B NTAG213 stickers!",
        categories = setOf(SmartDeviceCategory.PC_DAILY, SmartDeviceCategory.TV_AUDIO)
    ),
    TASMOTA(
        displayName = "Tasmota Relay",
        subtitle = "100% local Wi-Fi HTTP GET control for Tasmota smart plugs, coffee makers, fans, and garage door relays (works on iPhone too!).",
        setupUrl = null,
        setupHint = "Enter your Tasmota device's local Wi-Fi IP and Power channel (1–4). Uses simple HTTP GET (/cm?cmnd=Power%20Toggle) so it also works in Universal Web Link mode!",
        categories = setOf(SmartDeviceCategory.LIGHTS_PLUGS, SmartDeviceCategory.CLIMATE_FANS, SmartDeviceCategory.LOCKS_GARAGE)
    ),
    ESPHOME(
        displayName = "ESPHome Device",
        subtitle = "Direct local Wi-Fi REST API control for ESPHome switches, garage covers, fans, buttons, locks & lights — zero hub needed!",
        setupUrl = "https://esphome.io/components/web_server.html",
        setupHint = "Requires `web_server:` enabled in your ESPHome YAML. Enter your device IP or `.local` hostname, pick its domain (switch, cover, fan, button, lock, light), and enter its ID.",
        categories = setOf(
            SmartDeviceCategory.LIGHTS_PLUGS,
            SmartDeviceCategory.CLIMATE_FANS,
            SmartDeviceCategory.LOCKS_GARAGE,
            SmartDeviceCategory.BLINDS_VACUUMS
        )
    ),
    PHONE_UTILITY(
        displayName = "Phone & Daily",
        subtitle = "Offline 1-tap phone automations (Laundry Timer, Bedside Sleep DND, Desk Pomodoro, Car Mode, Wi-Fi Panel) — zero smart hub needed!",
        setupUrl = null,
        setupHint = "Pick a ready-made daily preset below. Runs 100% locally on your Android phone with no internet, Wi-Fi, or cloud account required!",
        categories = setOf(SmartDeviceCategory.PC_DAILY)
    ),
    AMAZON_ALEXA(
        displayName = "Amazon Alexa",
        subtitle = "Silently trigger any Amazon Alexa Routine (thermostats, locks, Ring, Echo, Matter, Zigbee, or Wi-Fi devices) via Voice Monkey or URL Trigger.",
        setupUrl = "https://voicemonkey.io",
        setupHint = "Alexa Routines can be triggered silently from NFC using Voice Monkey (free virtual doorbell trigger in Alexa app) or URL Routine Trigger. Your Voice Monkey API token is stored encrypted on this phone—never written onto the sticker.",
        categories = setOf(
            SmartDeviceCategory.HUBS_VOICE,
            SmartDeviceCategory.LIGHTS_PLUGS,
            SmartDeviceCategory.CLIMATE_FANS,
            SmartDeviceCategory.LOCKS_GARAGE,
            SmartDeviceCategory.TV_AUDIO
        )
    ),
    SMARTTHINGS(
        displayName = "SmartThings",
        subtitle = "Direct Samsung SmartThings API control for Zigbee, Z-Wave, Matter, and Wi-Fi devices or Scenes — zero IFTTT required.",
        setupUrl = "https://account.smartthings.com/tokens",
        setupHint = "Generate a Personal Access Token at account.smartthings.com/tokens (with Devices & Scenes scopes). Saved encrypted in Android Keystore—never written onto NFC tags. Tap 'Load Devices & Scenes' to pick your device.",
        categories = setOf(
            SmartDeviceCategory.HUBS_VOICE,
            SmartDeviceCategory.LIGHTS_PLUGS,
            SmartDeviceCategory.LOCKS_GARAGE,
            SmartDeviceCategory.CLIMATE_FANS
        )
    ),
    HUBITAT(
        displayName = "Hubitat",
        subtitle = "100% local Wi-Fi control of Hubitat Elevation Z-Wave, Zigbee, and Matter devices via Maker API — zero cloud latency!",
        setupUrl = "https://docs2.hubitat.com/en/apps/maker-api",
        setupHint = "Install the built-in Maker API app on your Hubitat hub, select your devices, and paste your Hub IP, App ID, and Access Token below (saved encrypted on-device—never written to NFC tags).",
        categories = setOf(
            SmartDeviceCategory.HUBS_VOICE,
            SmartDeviceCategory.LIGHTS_PLUGS,
            SmartDeviceCategory.LOCKS_GARAGE,
            SmartDeviceCategory.CLIMATE_FANS
        )
    ),
    OPENHAB(
        displayName = "openHAB",
        subtitle = "Direct local Wi-Fi REST API commands (ON / OFF / TOGGLE) to any openHAB item — zero cloud!",
        setupUrl = null,
        setupHint = "Enter your openHAB server's local IP & port (e.g. 192.168.1.30:8080) and the exact openHAB Item name.",
        categories = setOf(SmartDeviceCategory.HUBS_VOICE, SmartDeviceCategory.LIGHTS_PLUGS, SmartDeviceCategory.CLIMATE_FANS)
    ),
    AQARA(
        displayName = "Aqara (Hub / Bulb)",
        subtitle = "Control Aqara devices, curtains, plugs & LED Bulb T2 via IFTTT (Aqara Home) or Home Assistant.",
        setupUrl = "https://ifttt.com/aqara",
        setupHint = "Aqara Hub E1 does not expose an open LAN API. Pick IFTTT below (link Aqara Home at ifttt.com/aqara) OR pick Home Assistant if your Aqara hub is bridged via Matter or HomeKit.",
        categories = setOf(SmartDeviceCategory.LIGHTS_PLUGS, SmartDeviceCategory.BLINDS_VACUUMS)
    ),
    IFTTT(
        displayName = "IFTTT",
        subtitle = "Works with Google Home, MyQ/Meross garage doors, Ecobee, Aqara, Smart Life, Tuya, Govee & 700+ services via Webhooks.",
        setupUrl = "https://ifttt.com/maker_webhooks/settings",
        setupHint = "Copy your personal key from ifttt.com/maker_webhooks/settings, then create an Applet: If Webhooks (Receive a web request) → Then control your smart device.",
        categories = setOf(
            SmartDeviceCategory.HUBS_VOICE,
            SmartDeviceCategory.LIGHTS_PLUGS,
            SmartDeviceCategory.CLIMATE_FANS,
            SmartDeviceCategory.LOCKS_GARAGE,
            SmartDeviceCategory.BLINDS_VACUUMS
        )
    ),
    LIFX(
        displayName = "LIFX Cloud",
        subtitle = "Direct LIFX Cloud API control using your personal access token — no bridge or IFTTT needed.",
        setupUrl = "https://cloud.lifx.com/settings",
        setupHint = "Generate a Personal Access Token at cloud.lifx.com/settings and paste it below. Use selector 'all' or 'label:Bedroom'.",
        categories = setOf(SmartDeviceCategory.LIGHTS_PLUGS)
    ),
    PHILIPS_HUE(
        displayName = "Philips Hue",
        subtitle = "Direct local LAN HTTP PUT to your Hue Bridge (zero cloud latency, works offline on Wi-Fi).",
        setupUrl = "https://discovery.meethue.com",
        setupHint = "Find your Bridge IP at discovery.meethue.com and enter your Hue API username + Light ID.",
        categories = setOf(SmartDeviceCategory.LIGHTS_PLUGS)
    ),
    SHELLY(
        displayName = "Shelly Relay",
        subtitle = "Direct local HTTP GET to a Shelly relay, garage opener, fan switch, dimmer, or smart plug on your Wi-Fi.",
        setupUrl = null,
        setupHint = "Enter the Shelly device's numeric local IP (check your router or the Shelly app).",
        categories = setOf(SmartDeviceCategory.LIGHTS_PLUGS, SmartDeviceCategory.LOCKS_GARAGE, SmartDeviceCategory.CLIMATE_FANS)
    ),
    WLED(
        displayName = "WLED",
        subtitle = "Direct local JSON POST to a WLED LED strip controller with native toggle support.",
        setupUrl = null,
        setupHint = "Enter your WLED controller's numeric local IP (e.g. 192.168.1.70).",
        categories = setOf(SmartDeviceCategory.LIGHTS_PLUGS)
    )
}

enum class LightActionVariant(val label: String) {
    OFF("Turn Off"),
    ON("Turn On"),
    TOGGLE("Toggle")
}

data class BuiltPresetPair(
    val primaryAction: RoutineActionData,
    val secondaryAction: RoutineActionData? = null,
    val extraPrimaryActions: List<RoutineActionData> = emptyList(),
    val suggestedName: String? = null,
    val suggestedRoom: String? = null
) {
    fun allPrimaryActions(): List<RoutineActionData> = listOf(primaryAction) + extraPrimaryActions
}

/**
 * Pure builder for real, RFC-valid HTTP webhook, direct platform API, and local-LAN smart-home actions.
 */
object SmartLightPresetBuilder {

    internal fun appendLightTuningQuery(
        baseUri: String,
        brightnessPercent: Int?,
        colorTempKelvin: Int?
    ): String {
        val params = buildList {
            brightnessPercent?.let { add("bri=${it.coerceIn(1, 100)}") }
            colorTempKelvin?.let { add("ct=${it.coerceIn(2500, 6500)}") }
        }
        if (params.isEmpty()) return baseUri
        val sep = if (baseUri.contains('?')) '&' else '?'
        return "$baseUri$sep${params.joinToString("&")}"
    }

    fun buildKasa(
        label: String,
        deviceIp: String,
        variant: LightActionVariant,
        includeOppositePair: Boolean,
        brightnessPercent: Int? = null,
        colorTempKelvin: Int? = null
    ): BuiltPresetPair {
        val cleanIp = stripHostOnly(deviceIp, "kasa://")
        val cmd = variantToCmd(variant)
        val cleanLabel = label.trim().ifBlank { "Kasa Light" }
        val primaryTarget = if (variant == LightActionVariant.OFF) {
            "kasa://$cleanIp/$cmd"
        } else {
            appendLightTuningQuery("kasa://$cleanIp/$cmd", brightnessPercent, colorTempKelvin)
        }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = if (variant == LightActionVariant.TOGGLE) cleanLabel.take(32) else "$cleanLabel ${variant.label}".take(32),
            target = primaryTarget,
            method = "POST",
            payload = ""
        )
        val secondary = if (includeOppositePair && variant != LightActionVariant.TOGGLE) {
            val oppCmd = if (variant == LightActionVariant.OFF) "on" else "off"
            val oppLabel = if (variant == LightActionVariant.OFF) "On" else "Off"
            val secTarget = if (oppCmd == "on") {
                appendLightTuningQuery("kasa://$cleanIp/$oppCmd", brightnessPercent, colorTempKelvin)
            } else {
                "kasa://$cleanIp/$oppCmd"
            }
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "$cleanLabel $oppLabel".take(32),
                target = secTarget,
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
        includeOppositePair: Boolean,
        brightnessPercent: Int? = null,
        colorTempKelvin: Int? = null
    ): BuiltPresetPair {
        val cleanIp = stripHostOnly(deviceIp, "tapo://")
        val cmd = variantToCmd(variant)
        val cleanLabel = label.trim().ifBlank { "Tapo Light" }
        val primaryTarget = if (variant == LightActionVariant.OFF) {
            "tapo://$cleanIp/$cmd"
        } else {
            appendLightTuningQuery("tapo://$cleanIp/$cmd", brightnessPercent, colorTempKelvin)
        }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = if (variant == LightActionVariant.TOGGLE) cleanLabel.take(32) else "$cleanLabel ${variant.label}".take(32),
            target = primaryTarget,
            method = "POST",
            payload = ""
        )
        val secondary = if (includeOppositePair && variant != LightActionVariant.TOGGLE) {
            val oppCmd = if (variant == LightActionVariant.OFF) "on" else "off"
            val oppLabel = if (variant == LightActionVariant.OFF) "On" else "Off"
            val secTarget = if (oppCmd == "on") {
                appendLightTuningQuery("tapo://$cleanIp/$oppCmd", brightnessPercent, colorTempKelvin)
            } else {
                "tapo://$cleanIp/$oppCmd"
            }
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "$cleanLabel $oppLabel".take(32),
                target = secTarget,
                method = "POST",
                payload = ""
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildHomeAssistantService(
        label: String,
        entityId: String,
        variant: LightActionVariant,
        includeOppositePair: Boolean,
        brightnessPercent: Int? = null,
        colorTempKelvin: Int? = null
    ): BuiltPresetPair {
        val cleanEntity = entityId.trim().lowercase().ifBlank { "light.bedroom" }
        val domain = cleanEntity.substringBefore('.', "homeassistant")
        val isSingleShot = domain in setOf("scene", "script", "automation", "button")
        val service = when (domain) {
            "automation" -> "trigger"
            "button" -> "press"
            "scene", "script" -> "turn_on"
            "cover" -> when (variant) {
                LightActionVariant.ON -> "open_cover"
                LightActionVariant.OFF -> "close_cover"
                LightActionVariant.TOGGLE -> "toggle"
            }
            "lock" -> when (variant) {
                LightActionVariant.ON -> "unlock"
                LightActionVariant.OFF -> "lock"
                LightActionVariant.TOGGLE -> "lock"
            }
            "vacuum" -> when (variant) {
                LightActionVariant.ON -> "start"
                LightActionVariant.OFF -> "return_to_base"
                LightActionVariant.TOGGLE -> "start"
            }
            "media_player" -> when (variant) {
                LightActionVariant.ON -> "turn_on"
                LightActionVariant.OFF -> "turn_off"
                LightActionVariant.TOGGLE -> "media_play_pause"
            }
            else -> when (variant) {
                LightActionVariant.ON -> "turn_on"
                LightActionVariant.OFF -> "turn_off"
                LightActionVariant.TOGGLE -> "toggle"
            }
        }
        val cleanLabel = label.trim().ifBlank { "HA $cleanEntity" }
        val basePrimaryUri = "ha://call/$domain/$service?entity=$cleanEntity"
        val primaryUri = if (domain == "light" && service == "turn_on") {
            appendLightTuningQuery(basePrimaryUri, brightnessPercent, colorTempKelvin)
        } else {
            basePrimaryUri
        }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = cleanLabel.take(32),
            target = primaryUri,
            method = "POST",
            payload = ""
        )
        val secondary = if (includeOppositePair && !isSingleShot && (variant != LightActionVariant.TOGGLE || domain == "lock" || domain == "vacuum")) {
            val (oppService, oppLabel) = when (domain) {
                "cover" -> if (variant == LightActionVariant.OFF) "open_cover" to "Open" else "close_cover" to "Close"
                "lock" -> if (service == "lock") "unlock" to "Unlock" else "lock" to "Lock"
                "vacuum" -> if (service == "start") "return_to_base" to "Dock" else "start" to "Start"
                else -> if (variant == LightActionVariant.OFF) "turn_on" to "On" else "turn_off" to "Off"
            }
            val baseOppUri = "ha://call/$domain/$oppService?entity=$cleanEntity"
            val oppUri = if (domain == "light" && oppService == "turn_on") {
                appendLightTuningQuery(baseOppUri, brightnessPercent, colorTempKelvin)
            } else {
                baseOppUri
            }
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "$cleanLabel $oppLabel".take(32),
                target = oppUri,
                method = "POST",
                payload = ""
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildHomeAssistantClimate(
        label: String,
        entityId: String,
        hvacMode: String,
        temperature: String
    ): BuiltPresetPair {
        val cleanEntity = entityId.trim().lowercase().ifBlank { "climate.living_room" }
        val cleanMode = hvacMode.trim().lowercase().ifBlank { "cool" }
        val tempNum = temperature.trim().toDoubleOrNull()
        val cleanLabel = label.trim().ifBlank { "Thermostat" }
        val target = if (cleanMode == "off") {
            "ha://call/climate/set_hvac_mode?entity=$cleanEntity&hvac_mode=off"
        } else if (tempNum != null) {
            val tempFormatted = if (tempNum % 1.0 == 0.0) tempNum.toInt().toString() else tempNum.toString()
            "ha://call/climate/set_temperature?entity=$cleanEntity&hvac_mode=$cleanMode&temperature=$tempFormatted"
        } else {
            "ha://call/climate/set_hvac_mode?entity=$cleanEntity&hvac_mode=$cleanMode"
        }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = "$cleanLabel ${cleanMode.uppercase()}".take(32),
            target = target,
            method = "POST",
            payload = ""
        )
        val secondary = if (cleanMode != "off") {
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "$cleanLabel Off".take(32),
                target = "ha://call/climate/set_hvac_mode?entity=$cleanEntity&hvac_mode=off",
                method = "POST",
                payload = ""
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildHomeAssistantTagEvent(
        label: String,
        tagId: String
    ): BuiltPresetPair {
        val cleanTagId = tagId.trim().replace(" ", "_").ifBlank { "bedroom_nfc_tag" }
        return BuiltPresetPair(
            primaryAction = RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = label.trim().ifBlank { "HA Tag $cleanTagId" }.take(32),
                target = "ha://tag/$cleanTagId",
                method = "POST",
                payload = ""
            ),
            secondaryAction = null
        )
    }

    fun buildHomeAssistantCompanionUrl(
        label: String,
        tagId: String
    ): BuiltPresetPair {
        val cleanTagId = tagId.trim().replace(" ", "_").ifBlank { "bedroom_nfc_tag" }
        return BuiltPresetPair(
            primaryAction = RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = label.trim().ifBlank { "HA App Tag" }.take(32),
                target = "https://www.home-assistant.io/tag/$cleanTagId",
                method = "GET",
                payload = ""
            ),
            secondaryAction = null
        )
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

    fun buildAlexaVoiceMonkey(
        label: String,
        deviceId: String,
        secondaryDeviceId: String = "",
        announcement: String = ""
    ): BuiltPresetPair {
        val cleanDev = deviceId.trim().ifBlank { "bedroom-routine" }
        val query = announcement.trim().takeIf { it.isNotEmpty() }?.let {
            "?text=${java.net.URLEncoder.encode(it.take(120), "UTF-8")}"
        }.orEmpty()
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = label.trim().ifBlank { "Alexa $cleanDev" }.take(32),
            target = "alexa://voicemonkey/$cleanDev$query",
            method = "POST",
            payload = ""
        )
        val secondary = secondaryDeviceId.trim().takeIf { it.isNotBlank() }?.let { dev2 ->
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "Alexa $dev2".take(32),
                target = "alexa://voicemonkey/$dev2",
                method = "POST",
                payload = ""
            )
        }
        return BuiltPresetPair(primary, secondary)
    }

    fun buildAlexaUrlTrigger(
        label: String,
        triggerUrl: String,
        secondaryTriggerUrl: String = ""
    ): BuiltPresetPair {
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = label.trim().ifBlank { "Alexa Routine" }.take(32),
            target = triggerUrl.trim(),
            method = "GET",
            payload = ""
        )
        val secondary = secondaryTriggerUrl.trim().takeIf { it.isNotBlank() }?.let { url2 ->
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "${label.trim().ifBlank { "Alexa" }} B".take(32),
                target = url2,
                method = "GET",
                payload = ""
            )
        }
        return BuiltPresetPair(primary, secondary)
    }

    fun buildAlexaOpenApp(label: String): BuiltPresetPair {
        return BuiltPresetPair(
            primaryAction = RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = label.trim().ifBlank { "Open Alexa" }.take(32),
                target = "alexa://app",
                method = "POST",
                payload = ""
            ),
            secondaryAction = null
        )
    }

    fun buildSmartThings(
        label: String,
        itemId: String,
        isScene: Boolean,
        variant: LightActionVariant,
        includeOppositePair: Boolean
    ): BuiltPresetPair {
        val cleanId = itemId.trim()
        val cleanLabel = label.trim().ifBlank { if (isScene) "SmartThings Scene" else "SmartThings Device" }
        if (isScene) {
            return BuiltPresetPair(
                primaryAction = RoutineActionData(
                    type = ActionType.WEBHOOK.name,
                    label = cleanLabel.take(32),
                    target = "st://scene/$cleanId",
                    method = "POST",
                    payload = ""
                ),
                secondaryAction = null
            )
        }
        val cmd = variantToCmd(variant)
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = if (variant == LightActionVariant.TOGGLE) cleanLabel.take(32) else "$cleanLabel ${variant.label}".take(32),
            target = "st://device/$cleanId/$cmd",
            method = "POST",
            payload = ""
        )
        val secondary = if (includeOppositePair && variant != LightActionVariant.TOGGLE) {
            val opp = if (variant == LightActionVariant.OFF) "on" else "off"
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "$cleanLabel ${if (opp == "on") "On" else "Off"}".take(32),
                target = "st://device/$cleanId/$opp",
                method = "POST",
                payload = ""
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildHubitat(
        label: String,
        deviceId: String,
        variant: LightActionVariant,
        includeOppositePair: Boolean
    ): BuiltPresetPair {
        val cleanId = deviceId.trim().filter { it.isDigit() }
        val cmd = variantToCmd(variant)
        val cleanLabel = label.trim().ifBlank { "Hubitat #$cleanId" }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = if (variant == LightActionVariant.TOGGLE) cleanLabel.take(32) else "$cleanLabel ${variant.label}".take(32),
            target = "hubitat://$cleanId/$cmd",
            method = "POST",
            payload = ""
        )
        val secondary = if (includeOppositePair && variant != LightActionVariant.TOGGLE) {
            val opp = if (variant == LightActionVariant.OFF) "on" else "off"
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "$cleanLabel ${if (opp == "on") "On" else "Off"}".take(32),
                target = "hubitat://$cleanId/$opp",
                method = "POST",
                payload = ""
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildOpenHab(
        label: String,
        hostAndPort: String,
        itemName: String,
        variant: LightActionVariant,
        includeOppositePair: Boolean
    ): BuiltPresetPair {
        val cleanHost = hostAndPort.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .removePrefix("openhab://")
            .substringBefore("/")
            .ifBlank { "192.168.1.30:8080" }
        val cleanItem = itemName.trim().ifBlank { "Bedroom_Light" }
        val cmd = variantToCmd(variant).uppercase()
        val cleanLabel = label.trim().ifBlank { cleanItem }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = if (variant == LightActionVariant.TOGGLE) cleanLabel.take(32) else "$cleanLabel ${variant.label}".take(32),
            target = "openhab://$cleanHost/$cleanItem/$cmd",
            method = "POST",
            payload = ""
        )
        val secondary = if (includeOppositePair && variant != LightActionVariant.TOGGLE) {
            val opp = if (variant == LightActionVariant.OFF) "ON" else "OFF"
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "$cleanLabel $opp".take(32),
                target = "openhab://$cleanHost/$cleanItem/$opp",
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
        val cmd = variantToCmd(variant)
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

    fun buildRoku(
        label: String,
        deviceIp: String,
        preset: RokuActionPreset
    ): BuiltPresetPair {
        val cleanIp = stripHostOnly(deviceIp, "roku://").ifBlank { "192.168.1.80" }
        val cleanLabel = label.trim().ifBlank { "Roku ${preset.label}" }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = cleanLabel.take(32),
            target = "roku://$cleanIp/${preset.path}",
            method = "POST",
            payload = ""
        )
        return BuiltPresetPair(primary, null)
    }

    fun buildSonos(
        label: String,
        speakerIp: String,
        preset: SonosActionPreset,
        volumePercent: Int = 35,
        includeOppositePair: Boolean = false
    ): BuiltPresetPair {
        val cleanIp = stripHostOnly(speakerIp, "sonos://").ifBlank { "192.168.1.90" }
        val cleanLabel = label.trim().ifBlank { "Sonos" }
        val path = if (preset == SonosActionPreset.VOLUME) {
            "vol/${volumePercent.coerceIn(0, 100)}"
        } else {
            preset.path
        }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = "$cleanLabel ${preset.label}".take(32),
            target = "sonos://$cleanIp/$path",
            method = "POST",
            payload = ""
        )
        val secondary = if (includeOppositePair) {
            when (preset) {
                SonosActionPreset.PLAY -> RoutineActionData(
                    type = ActionType.WEBHOOK.name,
                    label = "$cleanLabel Pause".take(32),
                    target = "sonos://$cleanIp/pause",
                    method = "POST",
                    payload = ""
                )
                SonosActionPreset.PAUSE -> RoutineActionData(
                    type = ActionType.WEBHOOK.name,
                    label = "$cleanLabel Play".take(32),
                    target = "sonos://$cleanIp/play",
                    method = "POST",
                    payload = ""
                )
                SonosActionPreset.MUTE -> RoutineActionData(
                    type = ActionType.WEBHOOK.name,
                    label = "$cleanLabel Unmute".take(32),
                    target = "sonos://$cleanIp/unmute",
                    method = "POST",
                    payload = ""
                )
                SonosActionPreset.UNMUTE -> RoutineActionData(
                    type = ActionType.WEBHOOK.name,
                    label = "$cleanLabel Mute".take(32),
                    target = "sonos://$cleanIp/mute",
                    method = "POST",
                    payload = ""
                )
                else -> null
            }
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildSwitchBot(
        label: String,
        deviceId: String,
        commandPreset: SwitchBotCommandPreset,
        includeOppositePair: Boolean
    ): BuiltPresetPair {
        val cleanId = deviceId.trim().ifBlank { "DEVICE_ID" }
        val cleanLabel = label.trim().ifBlank { "SwitchBot" }
        val q = if (commandPreset.param != "default") "?param=${commandPreset.param}" else ""
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = "$cleanLabel ${commandPreset.label}".take(32),
            target = "switchbot://$cleanId/${commandPreset.command}$q",
            method = "POST",
            payload = ""
        )
        val secondary = if (includeOppositePair && commandPreset.oppCommand != null) {
            val oppQ = if (commandPreset.oppParam != "default") "?param=${commandPreset.oppParam}" else ""
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "$cleanLabel ${commandPreset.oppCommand}".take(32),
                target = "switchbot://$cleanId/${commandPreset.oppCommand}$oppQ",
                method = "POST",
                payload = ""
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildWakeOnLan(
        label: String,
        macAddress: String
    ): BuiltPresetPair {
        val normalized = WakeOnLanController.normalizeMac(macAddress) ?: macAddress.trim().uppercase()
        val cleanLabel = label.trim().ifBlank { "Wake PC" }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = cleanLabel.take(32),
            target = "wol://$normalized",
            method = "POST",
            payload = ""
        )
        return BuiltPresetPair(primary, null)
    }

    fun buildTasmota(
        label: String,
        deviceIp: String,
        powerChannel: String,
        variant: LightActionVariant,
        includeOppositePair: Boolean
    ): BuiltPresetPair {
        val base = normalizeBaseUrl(deviceIp, "http://192.168.1.75")
        val chNum = powerChannel.trim().filter { it.isDigit() }
        val powerKey = if (chNum.isEmpty() || chNum == "1") "Power" else "Power$chNum"
        val cmd = when (variant) {
            LightActionVariant.ON -> "On"
            LightActionVariant.OFF -> "Off"
            LightActionVariant.TOGGLE -> "Toggle"
        }
        val cleanLabel = label.trim().ifBlank { "Tasmota" }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = "$cleanLabel $cmd".take(32),
            target = "$base/cm?cmnd=${powerKey}%20$cmd",
            method = "GET",
            payload = ""
        )
        val secondary = if (includeOppositePair && variant != LightActionVariant.TOGGLE) {
            val opp = if (variant == LightActionVariant.ON) "Off" else "On"
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "$cleanLabel $opp".take(32),
                target = "$base/cm?cmnd=${powerKey}%20$opp",
                method = "GET",
                payload = ""
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildEspHome(
        label: String,
        host: String,
        domain: EspHomeDomain,
        entityId: String,
        variant: LightActionVariant,
        includeOppositePair: Boolean
    ): BuiltPresetPair {
        val cleanHost = host.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .removePrefix("esphome://")
            .substringBefore("/")
            .ifBlank { "192.168.1.85" }
        val cleanEntity = entityId.trim().ifBlank { domain.exampleEntity }
        val cleanLabel = label.trim().ifBlank { "ESPHome $cleanEntity" }

        val action = when (domain) {
            EspHomeDomain.BUTTON -> "press"
            EspHomeDomain.COVER -> when (variant) {
                LightActionVariant.ON -> "open"
                LightActionVariant.OFF -> "close"
                LightActionVariant.TOGGLE -> "toggle"
            }
            EspHomeDomain.LOCK -> when (variant) {
                LightActionVariant.ON -> "unlock"
                LightActionVariant.OFF -> "lock"
                LightActionVariant.TOGGLE -> "lock"
            }
            else -> when (variant) {
                LightActionVariant.ON -> "turn_on"
                LightActionVariant.OFF -> "turn_off"
                LightActionVariant.TOGGLE -> "toggle"
            }
        }
        val primary = RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = cleanLabel.take(32),
            target = "esphome://$cleanHost/${domain.domain}/$cleanEntity/$action",
            method = "POST",
            payload = ""
        )
        val secondary = if (includeOppositePair && domain != EspHomeDomain.BUTTON &&
            (variant != LightActionVariant.TOGGLE || domain == EspHomeDomain.LOCK)
        ) {
            val (oppAction, oppLabel) = when (domain) {
                EspHomeDomain.COVER -> if (action == "close") "open" to "Open" else "close" to "Close"
                EspHomeDomain.LOCK -> if (action == "lock") "unlock" to "Unlock" else "lock" to "Lock"
                else -> if (action == "turn_off") "turn_on" to "On" else "turn_off" to "Off"
            }
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "$cleanLabel $oppLabel".take(32),
                target = "esphome://$cleanHost/${domain.domain}/$cleanEntity/$oppAction",
                method = "POST",
                payload = ""
            )
        } else null
        return BuiltPresetPair(primary, secondary)
    }

    fun buildPhoneUtility(preset: PhoneUtilityPreset): BuiltPresetPair = when (preset) {
        PhoneUtilityPreset.LAUNDRY_TIMER -> BuiltPresetPair(
            primaryAction = RoutineActionData(
                type = ActionType.DEVICE_TIMER.name,
                label = "Laundry Timer 45m",
                target = "Laundry Ready",
                valueInt = 45L
            ),
            suggestedName = "Laundry Timer",
            suggestedRoom = "Laundry"
        )
        PhoneUtilityPreset.BEDSIDE_SLEEP -> BuiltPresetPair(
            primaryAction = RoutineActionData(
                type = ActionType.DEVICE_DND.name,
                label = "Do Not Disturb On",
                target = "priority",
                valueInt = 1L
            ),
            extraPrimaryActions = listOf(
                RoutineActionData(
                    type = ActionType.DEVICE_VOLUME.name,
                    label = "Media Volume 10%",
                    target = "media",
                    valueInt = 10L
                )
            ),
            secondaryAction = RoutineActionData(
                type = ActionType.DEVICE_DND.name,
                label = "Do Not Disturb Off",
                target = "all",
                valueInt = 0L
            ),
            suggestedName = "Bedside Sleep",
            suggestedRoom = "Bedroom"
        )
        PhoneUtilityPreset.DESK_FOCUS -> BuiltPresetPair(
            primaryAction = RoutineActionData(
                type = ActionType.DEVICE_DND.name,
                label = "Focus DND On",
                target = "priority",
                valueInt = 1L
            ),
            extraPrimaryActions = listOf(
                RoutineActionData(
                    type = ActionType.DEVICE_TIMER.name,
                    label = "Pomodoro 25m",
                    target = "Focus Session",
                    valueInt = 25L
                )
            ),
            suggestedName = "Desk Focus 25m",
            suggestedRoom = "Office"
        )
        PhoneUtilityPreset.CAR_COMMUTE -> BuiltPresetPair(
            primaryAction = RoutineActionData(
                type = ActionType.DEVICE_VOLUME.name,
                label = "Media Volume 85%",
                target = "media",
                valueInt = 85L
            ),
            extraPrimaryActions = listOf(
                RoutineActionData(
                    type = ActionType.DEVICE_SETTINGS.name,
                    label = "Open Bluetooth",
                    target = "bluetooth"
                )
            ),
            suggestedName = "Car Mode",
            suggestedRoom = "Car"
        )
        PhoneUtilityPreset.WIFI_CAST_PANEL -> BuiltPresetPair(
            primaryAction = RoutineActionData(
                type = ActionType.DEVICE_SETTINGS.name,
                label = "Wi-Fi Quick Panel",
                target = "wifi"
            ),
            suggestedName = "Wi-Fi Panel",
            suggestedRoom = "Entryway"
        )
    }

    private fun variantToCmd(variant: LightActionVariant): String = when (variant) {
        LightActionVariant.ON -> "on"
        LightActionVariant.OFF -> "off"
        LightActionVariant.TOGGLE -> "toggle"
    }

    private fun stripHostOnly(raw: String, customPrefix: String): String =
        raw.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .removePrefix(customPrefix)
            .substringBefore("/")
            .substringBefore(":")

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
