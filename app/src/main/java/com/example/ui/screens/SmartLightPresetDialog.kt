package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.automation.AlexaTriggerMode
import com.example.automation.BuiltPresetPair
import com.example.automation.EspHomeDomain
import com.example.automation.HomeAssistantEntity
import com.example.automation.HomeAssistantMode
import com.example.automation.HubitatDeviceItem
import com.example.automation.KasaDiscoveredDevice
import com.example.automation.KasaLanController
import com.example.automation.LightActionVariant
import com.example.automation.PhoneUtilityPreset
import com.example.automation.RokuActionPreset
import com.example.automation.RokuDeviceItem
import com.example.automation.RokuEcpController
import com.example.automation.RoutineExecutor
import com.example.automation.SmartDeviceCategory
import com.example.automation.SmartHomePlatformController
import com.example.automation.SmartHomePlatformVault
import com.example.automation.SmartLightPlatform
import com.example.automation.SmartLightPresetBuilder
import com.example.automation.SmartThingsItem
import com.example.automation.SonosActionPreset
import com.example.automation.SonosDeviceItem
import com.example.automation.SonosLanController
import com.example.automation.StepExecutionResult
import com.example.automation.SwitchBotCommandPreset
import com.example.automation.SwitchBotDeviceItem
import com.example.automation.TapoCredentialStore
import com.example.automation.TapoDiscoveredDevice
import com.example.automation.TapoLanController
import com.example.automation.WakeOnLanController
import com.example.data.RoutineActionData
import com.example.ui.components.HelpInfoButton
import com.example.ui.components.tapFlowInputColors
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

import androidx.compose.runtime.LaunchedEffect
import com.example.automation.SavedSmartDevice
import com.example.automation.SavedDevicesStore

@Composable
fun SmartLightPresetDialog(
    hasExistingRealActions: Boolean = false,
    savedDevices: List<SavedSmartDevice> = emptyList(),
    initialDevice: SavedSmartDevice? = null,
    onDeviceSaved: (name: String, platform: SmartLightPlatform, hostOrEntity: String, model: String) -> Unit = { _, _, _, _ -> },
    onDismiss: () -> Unit,
    onTestAction: suspend (RoutineActionData) -> StepExecutionResult,
    onApplyPreset: (preset: BuiltPresetPair, enableTogglePair: Boolean, appendToExisting: Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val inputColors = tapFlowInputColors()
    val tapoStore = remember(context) { TapoCredentialStore(context) }
    val platformVault = remember(context) { SmartHomePlatformVault(context) }

    var selectedCategory by remember { mutableStateOf(SmartDeviceCategory.ALL) }
    var platform by remember { mutableStateOf(SmartLightPlatform.TPLINK_KASA) }
    var label by remember { mutableStateOf("Bedroom Light") }
    var variant by remember { mutableStateOf(LightActionVariant.TOGGLE) }
    var useLightTuning by remember { mutableStateOf(false) }
    var lightBrightness by remember { mutableStateOf(75) }
    var lightColorTemp by remember { mutableStateOf(2700) }
    var enableTogglePair by remember { mutableStateOf(true) }
    var appendToExisting by remember { mutableStateOf(hasExistingRealActions) }

    // TP-Link Kasa local LAN discovery & IP
    var kasaIp by remember { mutableStateOf("") }
    var scanningKasa by remember { mutableStateOf(false) }
    var kasaScanDone by remember { mutableStateOf(false) }
    var discoveredKasa by remember { mutableStateOf<List<KasaDiscoveredDevice>>(emptyList()) }
    var discoveredKasaKlap by remember { mutableStateOf<List<TapoDiscoveredDevice>>(emptyList()) }

    // TP-Link Tapo local LAN discovery, IP, and on-device encrypted credentials
    val savedTapoCreds = remember { tapoStore.loadCredentials() }
    var tapoIp by remember { mutableStateOf("") }
    var tapoEmail by remember { mutableStateOf(savedTapoCreds?.email.orEmpty()) }
    var tapoPassword by remember { mutableStateOf(savedTapoCreds?.password.orEmpty()) }
    var showTapoPassword by remember { mutableStateOf(false) }
    var tapoCredsSaved by remember { mutableStateOf(savedTapoCreds != null) }
    var scanningTapo by remember { mutableStateOf(false) }
    var tapoScanDone by remember { mutableStateOf(false) }
    var discoveredTapo by remember { mutableStateOf<List<TapoDiscoveredDevice>>(emptyList()) }

    // Aqara bridge selector (IFTTT vs Home Assistant)
    var aqaraUseHomeAssistant by remember { mutableStateOf(false) }

    // IFTTT fields
    var iftttEvent by remember { mutableStateOf("bedroom_light_off") }
    var iftttEvent2 by remember { mutableStateOf("bedroom_light_on") }
    var iftttKey by remember { mutableStateOf("") }

    // LIFX fields
    var lifxToken by remember { mutableStateOf("") }
    var lifxSelector by remember { mutableStateOf("all") }

    // Home Assistant fields (4 modes + live discovery + Keystore token)
    var haMode by remember { mutableStateOf(HomeAssistantMode.REST_ENTITY) }
    var haUrl by remember {
        mutableStateOf(platformVault.loadHomeAssistantUrlHint().ifBlank { "http://192.168.1.25:8123" })
    }
    var haTokenInput by remember { mutableStateOf("") }
    var haHasSavedToken by remember { mutableStateOf(platformVault.hasHomeAssistantToken()) }
    var haEntityId by remember { mutableStateOf("light.bedroom") }
    var haTagId by remember { mutableStateOf("bedroom_nfc_tag") }
    var haWebhookId by remember { mutableStateOf("laundry_light_off") }
    var haWebhookId2 by remember { mutableStateOf("laundry_light_on") }
    var haLoadingEntities by remember { mutableStateOf(false) }
    var haDiscoveryError by remember { mutableStateOf<String?>(null) }
    var haDiscoveredEntities by remember { mutableStateOf<List<HomeAssistantEntity>>(emptyList()) }

    // Amazon Alexa fields (Voice Monkey v2 / URL Trigger / Open App)
    var alexaMode by remember { mutableStateOf(AlexaTriggerMode.VOICE_MONKEY) }
    var vmTokenInput by remember { mutableStateOf("") }
    var vmHasSavedToken by remember { mutableStateOf(platformVault.hasVoiceMonkeyToken()) }
    var vmDeviceId by remember { mutableStateOf("bedroom-routine") }
    var vmDeviceId2 by remember { mutableStateOf("") }
    var vmAnnouncement by remember { mutableStateOf("") }
    var alexaTriggerUrl by remember { mutableStateOf("") }
    var alexaTriggerUrl2 by remember { mutableStateOf("") }

    // Samsung SmartThings fields
    var stTokenInput by remember { mutableStateOf("") }
    var stHasSavedToken by remember { mutableStateOf(platformVault.hasSmartThingsToken()) }
    var stItemId by remember { mutableStateOf("") }
    var stIsScene by remember { mutableStateOf(false) }
    var stLoading by remember { mutableStateOf(false) }
    var stDiscoveryError by remember { mutableStateOf<String?>(null) }
    var stDiscoveredItems by remember { mutableStateOf<List<SmartThingsItem>>(emptyList()) }

    // Hubitat Elevation fields (Local Maker API)
    var hubitatIp by remember { mutableStateOf(platformVault.loadHubitatIpHint().ifBlank { "192.168.1.40" }) }
    var hubitatAppId by remember { mutableStateOf(platformVault.loadHubitatAppIdHint()) }
    var hubitatTokenInput by remember { mutableStateOf("") }
    var hubitatHasSavedToken by remember { mutableStateOf(platformVault.hasHubitatToken()) }
    var hubitatDeviceId by remember { mutableStateOf("") }
    var hubitatLoading by remember { mutableStateOf(false) }
    var hubitatDiscoveryError by remember { mutableStateOf<String?>(null) }
    var hubitatDiscoveredDevices by remember { mutableStateOf<List<HubitatDeviceItem>>(emptyList()) }

    // openHAB local LAN fields
    var openHabHost by remember { mutableStateOf("192.168.1.30:8080") }
    var openHabItem by remember { mutableStateOf("Bedroom_Light") }

    // Hue / Shelly / WLED / Tasmota fields
    var deviceIp by remember { mutableStateOf("192.168.1.50") }
    var hueUser by remember { mutableStateOf("") }
    var hueLightId by remember { mutableStateOf("1") }
    var shellyChannel by remember { mutableStateOf("0") }
    var tasmotaChannel by remember { mutableStateOf("1") }

    // Home Assistant Climate extras
    var haClimateMode by remember { mutableStateOf("cool") }
    var haClimateTemp by remember { mutableStateOf("70") }

    // Roku TV / Stick (ECP local Wi-Fi + SSDP scan)
    var rokuIp by remember { mutableStateOf("") }
    var rokuPreset by remember { mutableStateOf(RokuActionPreset.POWER) }
    var scanningRoku by remember { mutableStateOf(false) }
    var rokuScanDone by remember { mutableStateOf(false) }
    var discoveredRoku by remember { mutableStateOf<List<RokuDeviceItem>>(emptyList()) }

    // Sonos Speaker (UPnP SOAP local Wi-Fi + SSDP scan)
    var sonosIp by remember { mutableStateOf("") }
    var sonosPreset by remember { mutableStateOf(SonosActionPreset.PLAY) }
    var sonosVolume by remember { mutableStateOf(35) }
    var scanningSonos by remember { mutableStateOf(false) }
    var sonosScanDone by remember { mutableStateOf(false) }
    var discoveredSonos by remember { mutableStateOf<List<SonosDeviceItem>>(emptyList()) }

    // SwitchBot Open API v1.1 (Keystore encrypted Token & Secret)
    var sbTokenInput by remember { mutableStateOf("") }
    var sbSecretInput by remember { mutableStateOf("") }
    var sbHasSavedCreds by remember { mutableStateOf(platformVault.hasSwitchBotCreds()) }
    var sbDeviceId by remember { mutableStateOf("") }
    var sbCommand by remember { mutableStateOf(SwitchBotCommandPreset.CURTAIN_OPEN) }
    var sbLoading by remember { mutableStateOf(false) }
    var sbDiscoveryError by remember { mutableStateOf<String?>(null) }
    var sbDiscoveredDevices by remember { mutableStateOf<List<SwitchBotDeviceItem>>(emptyList()) }

    // Wake-on-LAN (PC / Mac / NAS)
    var wolMacAddress by remember { mutableStateOf("") }

    // ESPHome local REST
    var espHomeHost by remember { mutableStateOf("192.168.1.85") }
    var espHomeDomain by remember { mutableStateOf(EspHomeDomain.COVER) }
    var espHomeEntity by remember { mutableStateOf("garage_door") }

    // Phone & Daily Utility 1-tap offline presets
    var phoneUtilityPreset by remember { mutableStateOf(PhoneUtilityPreset.LAUNDRY_TIMER) }

    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<StepExecutionResult?>(null) }

    fun applySavedDevice(dev: SavedSmartDevice) {
        selectedCategory = SmartDeviceCategory.ALL
        platform = dev.platform
        label = dev.name
        testResult = null
        when (dev.platform) {
            SmartLightPlatform.TPLINK_KASA -> kasaIp = dev.hostOrEntity
            SmartLightPlatform.TPLINK_TAPO -> tapoIp = dev.hostOrEntity
            SmartLightPlatform.ROKU_TV -> rokuIp = dev.hostOrEntity
            SmartLightPlatform.SONOS -> sonosIp = dev.hostOrEntity
            SmartLightPlatform.PHILIPS_HUE,
            SmartLightPlatform.SHELLY,
            SmartLightPlatform.WLED,
            SmartLightPlatform.TASMOTA -> deviceIp = dev.hostOrEntity
            SmartLightPlatform.ESPHOME -> espHomeHost = dev.hostOrEntity
            SmartLightPlatform.OPENHAB -> openHabHost = dev.hostOrEntity
            SmartLightPlatform.HOME_ASSISTANT -> {
                haMode = HomeAssistantMode.REST_ENTITY
                haEntityId = dev.hostOrEntity
            }
            SmartLightPlatform.WAKE_ON_LAN -> wolMacAddress = dev.hostOrEntity
            SmartLightPlatform.SMARTTHINGS -> stItemId = dev.hostOrEntity
            SmartLightPlatform.HUBITAT -> hubitatDeviceId = dev.hostOrEntity
            SmartLightPlatform.SWITCHBOT -> sbDeviceId = dev.hostOrEntity
            else -> Unit
        }
    }

    LaunchedEffect(initialDevice?.id) {
        if (initialDevice != null) {
            applySavedDevice(initialDevice)
        }
    }

    fun saveCurrentDeviceIfApplicable() {
        val (hostOrEntity, model) = when (platform) {
            SmartLightPlatform.TPLINK_KASA -> kasaIp.trim() to discoveredKasa.firstOrNull { it.ip == kasaIp.trim() }?.model.orEmpty()
            SmartLightPlatform.TPLINK_TAPO -> tapoIp.trim() to discoveredTapo.firstOrNull { it.ip == tapoIp.trim() }?.model.orEmpty()
            SmartLightPlatform.ROKU_TV -> rokuIp.trim() to discoveredRoku.firstOrNull { it.ip == rokuIp.trim() }?.model.orEmpty()
            SmartLightPlatform.SONOS -> sonosIp.trim() to discoveredSonos.firstOrNull { it.ip == sonosIp.trim() }?.model.orEmpty()
            SmartLightPlatform.PHILIPS_HUE,
            SmartLightPlatform.SHELLY,
            SmartLightPlatform.WLED,
            SmartLightPlatform.TASMOTA -> deviceIp.trim() to ""
            SmartLightPlatform.ESPHOME -> espHomeHost.trim() to espHomeDomain.name
            SmartLightPlatform.OPENHAB -> openHabHost.trim() to ""
            SmartLightPlatform.HOME_ASSISTANT -> if (haMode == HomeAssistantMode.REST_ENTITY) haEntityId.trim() to "" else "" to ""
            SmartLightPlatform.WAKE_ON_LAN -> wolMacAddress.trim() to ""
            SmartLightPlatform.SMARTTHINGS -> stItemId.trim() to ""
            SmartLightPlatform.HUBITAT -> hubitatDeviceId.trim() to ""
            SmartLightPlatform.SWITCHBOT -> sbDeviceId.trim() to ""
            else -> "" to ""
        }
        if (hostOrEntity.isNotBlank() && SavedDevicesStore.isValidDeviceTarget(platform, hostOrEntity)) {
            onDeviceSaved(label.trim().ifBlank { platform.displayName }, platform, hostOrEntity, model)
        }
    }

    fun persistCurrentPlatformCredentials() {
        when (platform) {
            SmartLightPlatform.TPLINK_TAPO -> {
                tapoStore.saveCredentials(tapoEmail, tapoPassword)
                tapoCredsSaved = true
            }
            SmartLightPlatform.HOME_ASSISTANT -> {
                if (haMode == HomeAssistantMode.REST_ENTITY || haMode == HomeAssistantMode.TAG_EVENT) {
                    platformVault.saveHomeAssistant(haUrl, haTokenInput)
                    if (haTokenInput.isNotBlank()) {
                        haHasSavedToken = true
                        haTokenInput = ""
                    }
                }
            }
            SmartLightPlatform.AMAZON_ALEXA -> {
                if (alexaMode == AlexaTriggerMode.VOICE_MONKEY && vmTokenInput.isNotBlank()) {
                    platformVault.saveVoiceMonkeyToken(vmTokenInput)
                    vmHasSavedToken = true
                    vmTokenInput = ""
                }
            }
            SmartLightPlatform.SMARTTHINGS -> {
                if (stTokenInput.isNotBlank()) {
                    platformVault.saveSmartThingsToken(stTokenInput)
                    stHasSavedToken = true
                    stTokenInput = ""
                }
            }
            SmartLightPlatform.HUBITAT -> {
                platformVault.saveHubitat(hubitatIp, hubitatAppId, hubitatTokenInput)
                if (hubitatTokenInput.isNotBlank()) {
                    hubitatHasSavedToken = true
                    hubitatTokenInput = ""
                }
            }
            SmartLightPlatform.SWITCHBOT -> {
                if (sbTokenInput.isNotBlank() && sbSecretInput.isNotBlank()) {
                    platformVault.saveSwitchBot(sbTokenInput, sbSecretInput)
                    sbHasSavedCreds = true
                    sbTokenInput = ""
                    sbSecretInput = ""
                }
            }
            else -> Unit
        }
    }

    val previewPair = remember(
        platform, label, variant, useLightTuning, lightBrightness, lightColorTemp, enableTogglePair,
        kasaIp, tapoIp, aqaraUseHomeAssistant,
        iftttEvent, iftttEvent2, iftttKey,
        lifxToken, lifxSelector,
        haMode, haUrl, haEntityId, haTagId, haWebhookId, haWebhookId2, haClimateMode, haClimateTemp,
        alexaMode, vmDeviceId, vmDeviceId2, vmAnnouncement, alexaTriggerUrl, alexaTriggerUrl2,
        stItemId, stIsScene,
        hubitatDeviceId,
        openHabHost, openHabItem,
        deviceIp, hueUser, hueLightId, shellyChannel, tasmotaChannel,
        rokuIp, rokuPreset,
        sonosIp, sonosPreset, sonosVolume,
        sbDeviceId, sbCommand,
        wolMacAddress,
        espHomeHost, espHomeDomain, espHomeEntity,
        phoneUtilityPreset
    ) {
        val effBri = if (useLightTuning) lightBrightness else null
        val effCt = if (useLightTuning) lightColorTemp else null
        when (platform) {
            SmartLightPlatform.TPLINK_KASA -> SmartLightPresetBuilder.buildKasa(
                label = label,
                deviceIp = kasaIp,
                variant = variant,
                includeOppositePair = enableTogglePair && variant != LightActionVariant.TOGGLE,
                brightnessPercent = effBri,
                colorTempKelvin = effCt
            )
            SmartLightPlatform.TPLINK_TAPO -> SmartLightPresetBuilder.buildTapo(
                label = label,
                deviceIp = tapoIp,
                variant = variant,
                includeOppositePair = enableTogglePair && variant != LightActionVariant.TOGGLE,
                brightnessPercent = effBri,
                colorTempKelvin = effCt
            )
            SmartLightPlatform.HOME_ASSISTANT -> when (haMode) {
                HomeAssistantMode.REST_ENTITY -> if (haEntityId.trim().lowercase().startsWith("climate.")) {
                    SmartLightPresetBuilder.buildHomeAssistantClimate(
                        label = label,
                        entityId = haEntityId,
                        hvacMode = haClimateMode,
                        temperature = haClimateTemp
                    )
                } else {
                    val isLightEntity = haEntityId.trim().lowercase().startsWith("light.")
                    SmartLightPresetBuilder.buildHomeAssistantService(
                        label = label,
                        entityId = haEntityId,
                        variant = variant,
                        includeOppositePair = enableTogglePair,
                        brightnessPercent = if (isLightEntity) effBri else null,
                        colorTempKelvin = if (isLightEntity) effCt else null
                    )
                }
                HomeAssistantMode.TAG_EVENT -> SmartLightPresetBuilder.buildHomeAssistantTagEvent(
                    label = label,
                    tagId = haTagId
                )
                HomeAssistantMode.WEBHOOK -> SmartLightPresetBuilder.buildHomeAssistant(
                    label = label,
                    baseUrl = haUrl,
                    webhookId = haWebhookId,
                    secondaryWebhookId = if (enableTogglePair) haWebhookId2 else ""
                )
                HomeAssistantMode.COMPANION_URL -> SmartLightPresetBuilder.buildHomeAssistantCompanionUrl(
                    label = label,
                    tagId = haTagId
                )
            }
            SmartLightPlatform.AMAZON_ALEXA -> when (alexaMode) {
                AlexaTriggerMode.VOICE_MONKEY -> SmartLightPresetBuilder.buildAlexaVoiceMonkey(
                    label = label,
                    deviceId = vmDeviceId,
                    secondaryDeviceId = if (enableTogglePair) vmDeviceId2 else "",
                    announcement = vmAnnouncement
                )
                AlexaTriggerMode.URL_TRIGGER -> SmartLightPresetBuilder.buildAlexaUrlTrigger(
                    label = label,
                    triggerUrl = alexaTriggerUrl,
                    secondaryTriggerUrl = if (enableTogglePair) alexaTriggerUrl2 else ""
                )
                AlexaTriggerMode.OPEN_APP -> SmartLightPresetBuilder.buildAlexaOpenApp(label = label)
            }
            SmartLightPlatform.SMARTTHINGS -> SmartLightPresetBuilder.buildSmartThings(
                label = label,
                itemId = stItemId,
                isScene = stIsScene,
                variant = variant,
                includeOppositePair = enableTogglePair && variant != LightActionVariant.TOGGLE
            )
            SmartLightPlatform.HUBITAT -> SmartLightPresetBuilder.buildHubitat(
                label = label,
                deviceId = hubitatDeviceId,
                variant = variant,
                includeOppositePair = enableTogglePair && variant != LightActionVariant.TOGGLE
            )
            SmartLightPlatform.OPENHAB -> SmartLightPresetBuilder.buildOpenHab(
                label = label,
                hostAndPort = openHabHost,
                itemName = openHabItem,
                variant = variant,
                includeOppositePair = enableTogglePair && variant != LightActionVariant.TOGGLE
            )
            SmartLightPlatform.AQARA -> if (aqaraUseHomeAssistant) {
                SmartLightPresetBuilder.buildHomeAssistant(
                    label = label,
                    baseUrl = haUrl,
                    webhookId = haWebhookId,
                    secondaryWebhookId = if (enableTogglePair) haWebhookId2 else ""
                )
            } else {
                SmartLightPresetBuilder.buildIfttt(
                    label = label,
                    eventName = iftttEvent,
                    makerKey = iftttKey,
                    secondaryEventName = if (enableTogglePair) iftttEvent2 else ""
                )
            }
            SmartLightPlatform.IFTTT -> SmartLightPresetBuilder.buildIfttt(
                label = label,
                eventName = iftttEvent,
                makerKey = iftttKey,
                secondaryEventName = if (enableTogglePair) iftttEvent2 else ""
            )
            SmartLightPlatform.LIFX -> SmartLightPresetBuilder.buildLifx(
                label = label,
                token = lifxToken,
                selector = lifxSelector,
                variant = variant,
                includeOppositePair = enableTogglePair && variant != LightActionVariant.TOGGLE
            )
            SmartLightPlatform.PHILIPS_HUE -> SmartLightPresetBuilder.buildPhilipsHue(
                label = label,
                bridgeIp = deviceIp,
                apiUsername = hueUser,
                lightId = hueLightId,
                variant = if (variant == LightActionVariant.TOGGLE) LightActionVariant.OFF else variant,
                includeOppositePair = enableTogglePair
            )
            SmartLightPlatform.SHELLY -> SmartLightPresetBuilder.buildShelly(
                label = label,
                deviceIp = deviceIp,
                relayChannel = shellyChannel,
                variant = variant,
                includeOppositePair = enableTogglePair && variant != LightActionVariant.TOGGLE
            )
            SmartLightPlatform.WLED -> SmartLightPresetBuilder.buildWled(
                label = label,
                deviceIp = deviceIp,
                variant = variant,
                includeOppositePair = enableTogglePair && variant != LightActionVariant.TOGGLE
            )
            SmartLightPlatform.ROKU_TV -> SmartLightPresetBuilder.buildRoku(
                label = label,
                deviceIp = rokuIp,
                preset = rokuPreset
            )
            SmartLightPlatform.SONOS -> SmartLightPresetBuilder.buildSonos(
                label = label,
                speakerIp = sonosIp,
                preset = sonosPreset,
                volumePercent = sonosVolume,
                includeOppositePair = enableTogglePair
            )
            SmartLightPlatform.SWITCHBOT -> SmartLightPresetBuilder.buildSwitchBot(
                label = label,
                deviceId = sbDeviceId,
                commandPreset = sbCommand,
                includeOppositePair = enableTogglePair
            )
            SmartLightPlatform.WAKE_ON_LAN -> SmartLightPresetBuilder.buildWakeOnLan(
                label = label,
                macAddress = wolMacAddress
            )
            SmartLightPlatform.TASMOTA -> SmartLightPresetBuilder.buildTasmota(
                label = label,
                deviceIp = deviceIp,
                powerChannel = tasmotaChannel,
                variant = variant,
                includeOppositePair = enableTogglePair && variant != LightActionVariant.TOGGLE
            )
            SmartLightPlatform.ESPHOME -> SmartLightPresetBuilder.buildEspHome(
                label = label,
                host = espHomeHost,
                domain = espHomeDomain,
                entityId = espHomeEntity,
                variant = variant,
                includeOppositePair = enableTogglePair
            )
            SmartLightPlatform.PHONE_UTILITY -> SmartLightPresetBuilder.buildPhoneUtility(
                preset = phoneUtilityPreset
            )
        }
    }

    val validationError: String? = remember(
        platform, kasaIp, tapoIp, tapoEmail, tapoPassword, aqaraUseHomeAssistant,
        iftttKey, lifxToken, hueUser, deviceIp,
        haMode, haUrl, haTokenInput, haHasSavedToken, haEntityId, haTagId, haWebhookId,
        alexaMode, vmTokenInput, vmHasSavedToken, vmDeviceId, alexaTriggerUrl,
        stTokenInput, stHasSavedToken, stItemId,
        hubitatIp, hubitatAppId, hubitatTokenInput, hubitatHasSavedToken, hubitatDeviceId,
        openHabHost, openHabItem,
        rokuIp, sonosIp, sbTokenInput, sbSecretInput, sbHasSavedCreds, sbDeviceId,
        wolMacAddress, espHomeHost, espHomeEntity
    ) {
        when (platform) {
            SmartLightPlatform.TPLINK_KASA -> if (kasaIp.trim().length < 7) {
                "Tap 'Scan Wi-Fi for Kasa Lights' above or enter your Kasa bulb's local IP address."
            } else null
            SmartLightPlatform.TPLINK_TAPO -> when {
                tapoIp.trim().length < 7 -> "Tap 'Scan Wi-Fi for Tapo Lights' above or enter your Tapo bulb's local IP."
                tapoEmail.trim().isEmpty() -> "Enter your TP-Link account email (encrypted on this phone only)."
                tapoPassword.isEmpty() -> "Enter your TP-Link account password (encrypted on this phone only)."
                else -> null
            }
            SmartLightPlatform.HOME_ASSISTANT -> when (haMode) {
                HomeAssistantMode.REST_ENTITY -> when {
                    haUrl.trim().isEmpty() -> "Enter your Home Assistant local IP (e.g. http://192.168.1.25:8123) or Nabu Casa HTTPS URL."
                    !haHasSavedToken && haTokenInput.trim().length < 10 -> "Paste a Home Assistant Long-Lived Access Token (saved encrypted on this phone only)."
                    !haEntityId.trim().contains('.') -> "Pick an entity via 'Load Live HA Entities' or enter a valid entity_id (e.g. light.bedroom)."
                    else -> null
                }
                HomeAssistantMode.TAG_EVENT -> when {
                    haUrl.trim().isEmpty() -> "Enter your Home Assistant local IP or Nabu Casa HTTPS URL."
                    !haHasSavedToken && haTokenInput.trim().length < 10 -> "Paste a Home Assistant Long-Lived Access Token (saved encrypted on this phone only)."
                    haTagId.trim().isEmpty() -> "Enter a Home Assistant Tag ID (e.g. bedroom_nfc_tag)."
                    else -> null
                }
                HomeAssistantMode.WEBHOOK -> when {
                    haUrl.trim().isEmpty() -> "Enter your Home Assistant IP (e.g. http://192.168.1.25:8123) or Nabu Casa URL."
                    haWebhookId.trim().isEmpty() -> "Enter your Home Assistant Webhook ID."
                    else -> null
                }
                HomeAssistantMode.COMPANION_URL -> if (haTagId.trim().isEmpty()) {
                    "Enter a Home Assistant Tag ID (e.g. bedroom_nfc_tag)."
                } else null
            }
            SmartLightPlatform.AMAZON_ALEXA -> when (alexaMode) {
                AlexaTriggerMode.VOICE_MONKEY -> when {
                    !vmHasSavedToken && vmTokenInput.trim().length < 8 -> "Paste your Voice Monkey API Token (saved encrypted on this phone, never on NFC tags)."
                    vmDeviceId.trim().isEmpty() -> "Enter your Voice Monkey virtual device ID (e.g. bedroom-routine)."
                    else -> null
                }
                AlexaTriggerMode.URL_TRIGGER -> {
                    val url = alexaTriggerUrl.trim()
                    if (url.isEmpty()) "Paste your Alexa Routine Trigger HTTPS URL."
                    else RoutineExecutor.validateWebhookUrl(url)
                }
                AlexaTriggerMode.OPEN_APP -> null
            }
            SmartLightPlatform.SMARTTHINGS -> when {
                !stHasSavedToken && stTokenInput.trim().length < 10 -> "Paste your SmartThings Personal Access Token from account.smartthings.com/tokens."
                stItemId.trim().length < 6 -> "Tap 'Load Devices & Scenes' above or paste a SmartThings Device/Scene ID."
                else -> null
            }
            SmartLightPlatform.HUBITAT -> when {
                !TapoLanController.isPrivateIpv4(hubitatIp.trim()) -> "Enter your Hubitat hub's private local Wi-Fi IPv4 address (e.g. 192.168.1.40)."
                hubitatAppId.trim().isEmpty() -> "Enter your Hubitat Maker API App ID number."
                !hubitatHasSavedToken && hubitatTokenInput.trim().length < 8 -> "Paste your Hubitat Maker API Access Token (saved encrypted on this phone)."
                hubitatDeviceId.trim().isEmpty() -> "Tap 'Load Hubitat Devices' above or enter a numeric Device ID."
                else -> null
            }
            SmartLightPlatform.OPENHAB -> when {
                openHabHost.trim().isEmpty() -> "Enter your openHAB local IP and port (e.g. 192.168.1.30:8080)."
                openHabItem.trim().isEmpty() -> "Enter the exact openHAB Item name (e.g. Bedroom_Light)."
                else -> null
            }
            SmartLightPlatform.AQARA -> if (aqaraUseHomeAssistant) {
                if (haUrl.trim().isEmpty()) "Enter your Home Assistant IP or Nabu Casa URL." else null
            } else {
                if (iftttKey.trim().length < 6) "Paste your real IFTTT Webhooks Key to trigger your Aqara T2 / Hub E1 applet." else null
            }
            SmartLightPlatform.IFTTT -> if (iftttKey.trim().length < 6) {
                "Enter your real IFTTT Webhooks Key first (missing keys return HTTP 401)."
            } else null
            SmartLightPlatform.LIFX -> if (lifxToken.trim().length < 10) {
                "Enter your LIFX Personal Access Token from cloud.lifx.com/settings."
            } else null
            SmartLightPlatform.PHILIPS_HUE -> when {
                deviceIp.trim().isEmpty() -> "Enter your Philips Hue Bridge local IP address."
                hueUser.trim().length < 6 -> "Enter your Philips Hue Bridge API username."
                else -> null
            }
            SmartLightPlatform.SHELLY, SmartLightPlatform.WLED, SmartLightPlatform.TASMOTA -> if (deviceIp.trim().isEmpty()) {
                "Enter your device's numeric local Wi-Fi IP address."
            } else null
            SmartLightPlatform.ROKU_TV -> if (!TapoLanController.isPrivateIpv4(rokuIp.trim())) {
                "Tap 'Scan Wi-Fi for Roku TVs' above or enter your Roku's private local IP (e.g. 192.168.1.80)."
            } else null
            SmartLightPlatform.SONOS -> if (!TapoLanController.isPrivateIpv4(sonosIp.trim())) {
                "Enter your Sonos speaker's private local Wi-Fi IP (e.g. 192.168.1.90)."
            } else null
            SmartLightPlatform.SWITCHBOT -> when {
                !sbHasSavedCreds && (sbTokenInput.trim().length < 16 || sbSecretInput.trim().length < 16) ->
                    "Paste your SwitchBot Developer Token & Secret Key (saved encrypted on this phone only)."
                sbDeviceId.trim().length < 6 ->
                    "Tap 'Load SwitchBot Devices' above or paste a SwitchBot Device ID."
                else -> null
            }
            SmartLightPlatform.WAKE_ON_LAN -> if (!WakeOnLanController.isValidMacAddress(wolMacAddress)) {
                "Enter a valid 12-hex MAC address (e.g. AA:BB:CC:DD:EE:FF)."
            } else null
            SmartLightPlatform.ESPHOME -> when {
                espHomeHost.trim().isEmpty() -> "Enter your ESPHome device's local IP or .local hostname."
                espHomeEntity.trim().isEmpty() -> "Enter your ESPHome entity ID (e.g. ${espHomeDomain.exampleEntity})."
                else -> null
            }
            SmartLightPlatform.PHONE_UTILITY -> null
        }
    }

    val visiblePlatforms = remember(selectedCategory) {
        if (selectedCategory == SmartDeviceCategory.ALL) SmartLightPlatform.entries
        else SmartLightPlatform.entries.filter { selectedCategory in it.categories }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Lightbulb,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary
            )
        },
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Device & Scene Presets")
                HelpInfoButton(
                    title = "Device & Scene Presets",
                    body = "Filter by device category (Lights & Plugs, TV & Audio, Climate & Fans, Locks & Garage, Blinds & Vacuums, PC & Phone, Hubs & Voice):\n\n• TV & Audio: Roku TV/Stick (auto Wi-Fi scan) & Sonos Speakers (100% local LAN).\n• Blinds, Locks & Bots: SwitchBot API v1.1 (Curtains, Blind Tilt, Fingerbots, Locks, Vacuums, IR AC/TV).\n• Relays & DIY: Tasmota, ESPHome, Shelly (garage doors, fans, coffee makers, plugs).\n• PC & Daily: Wake-on-LAN (fits on 144B NTAG213!) + offline Phone Utility presets (Laundry Timer, Bedside DND, Desk Focus, Car Mode).\n• Hubs & Lighting: Home Assistant (climate, cover, lock, vacuum, media, light), Alexa, SmartThings, Hubitat, openHAB, Kasa, Tapo, Hue, LIFX, WLED, Aqara, IFTTT.",
                    testTag = "help_smart_light_wizard"
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Device Category Filter Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SmartDeviceCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = {
                                selectedCategory = cat
                                val matching = if (cat == SmartDeviceCategory.ALL) {
                                    SmartLightPlatform.entries
                                } else {
                                    SmartLightPlatform.entries.filter { cat in it.categories }
                                }
                                if (platform !in matching && matching.isNotEmpty()) {
                                    platform = matching.first()
                                    testResult = null
                                }
                            },
                            label = { Text(cat.label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("preset_category_${cat.name.lowercase()}")
                        )
                    }
                }

                // Platform Chips (filtered by category)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    visiblePlatforms.forEach { item ->
                        FilterChip(
                            selected = platform == item,
                            onClick = {
                                platform = item
                                testResult = null
                                when (item) {
                                    SmartLightPlatform.TPLINK_TAPO -> if (label == "Bedroom Light") label = "Bedroom Light Two"
                                    SmartLightPlatform.ROKU_TV -> label = "Living Room TV"
                                    SmartLightPlatform.SONOS -> label = "Living Room Sonos"
                                    SmartLightPlatform.SWITCHBOT -> label = "Living Room Curtain"
                                    SmartLightPlatform.WAKE_ON_LAN -> label = "Wake Desktop PC"
                                    SmartLightPlatform.TASMOTA -> label = "Coffee Maker"
                                    SmartLightPlatform.ESPHOME -> label = "Garage Door"
                                    SmartLightPlatform.PHONE_UTILITY -> label = phoneUtilityPreset.title
                                    SmartLightPlatform.AQARA -> if (label == "Bedroom Light" || label == "Bedroom Light Two") {
                                        label = "Laundry Light"
                                        iftttEvent = "laundry_light_off"
                                        iftttEvent2 = "laundry_light_on"
                                    }
                                    else -> Unit
                                }
                            },
                            label = { Text(item.displayName, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("preset_platform_${item.name.lowercase()}")
                        )
                    }
                }

                // Quick-Pick strip for previously saved devices
                if (savedDevices.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "MY SAVED DEVICES (1-TAP FILL)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            savedDevices.take(12).forEach { saved ->
                                val isSelected = platform == saved.platform && (
                                    kasaIp == saved.hostOrEntity ||
                                        tapoIp == saved.hostOrEntity ||
                                        rokuIp == saved.hostOrEntity ||
                                        sonosIp == saved.hostOrEntity ||
                                        deviceIp == saved.hostOrEntity ||
                                        haEntityId == saved.hostOrEntity ||
                                        wolMacAddress == saved.hostOrEntity
                                    )
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { applySavedDevice(saved) },
                                    label = {
                                        Text(
                                            text = "${saved.name} (${saved.platform.displayName})",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    modifier = Modifier.testTag("preset_saved_device_${saved.id}")
                                )
                            }
                        }
                    }
                }

                // Clear setup instructions + direct key link
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = platform.setupHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        platform.setupUrl?.let { setupUrl ->
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    onClick = {
                                        try {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(setupUrl))
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            )
                                        } catch (_: Exception) {
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (platform == SmartLightPlatform.AQARA) "Open Aqara on IFTTT" else "Open Setup Page")
                                }
                                if (platform == SmartLightPlatform.AQARA && !aqaraUseHomeAssistant) {
                                    TextButton(
                                        onClick = {
                                            try {
                                                context.startActivity(
                                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://ifttt.com/maker_webhooks/settings"))
                                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                )
                                            } catch (_: Exception) {
                                            }
                                        }
                                    ) {
                                        Text("Get IFTTT Key")
                                    }
                                }
                            }
                        }
                    }
                }

                // TP-Link Kasa Instant Local Wi-Fi Auto-Discovery (UDP 9999 + newer KLAP UDP 20002)
                if (platform == SmartLightPlatform.TPLINK_KASA) {
                    Button(
                        onClick = {
                            scanningKasa = true
                            kasaScanDone = false
                            testResult = null
                            scope.launch {
                                val (kasaDevs, klapDevs) = coroutineScope {
                                    val kasaJob = async { KasaLanController.discoverDevices() }
                                    val klapJob = async { TapoLanController.discoverDevices(timeoutMs = 1800L) }
                                    kasaJob.await() to klapJob.await()
                                }
                                discoveredKasa = kasaDevs
                                val kasaIps = kasaDevs.map { it.ip }.toSet()
                                discoveredKasaKlap = klapDevs.filterNot { it.ip in kasaIps }
                                scanningKasa = false
                                kasaScanDone = true
                                if (kasaDevs.size == 1 && kasaIp.isBlank()) {
                                    kasaIp = kasaDevs.first().ip
                                    label = kasaDevs.first().alias
                                }
                            }
                        },
                        enabled = !scanningKasa,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("scan_kasa_wifi_button")
                    ) {
                        if (scanningKasa) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Scanning Home Wi-Fi…")
                        } else {
                            Icon(Icons.Rounded.WifiFind, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Scan Wi-Fi for Kasa Lights")
                        }
                    }

                    if (discoveredKasa.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            discoveredKasa.forEach { dev ->
                                val selected = kasaIp == dev.ip
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary
                                        else Color.White.copy(alpha = 0.08f)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable {
                                            kasaIp = dev.ip
                                            label = dev.alias
                                            testResult = null
                                            onDeviceSaved(dev.alias, SmartLightPlatform.TPLINK_KASA, dev.ip, dev.model)
                                        }
                                        .testTag("kasa_device_${dev.ip}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = dev.alias,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "${dev.model} • ${dev.ip}",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        dev.isOn?.let { onNow ->
                                            Text(
                                                text = if (onNow) "ON" else "OFF",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = if (onNow) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (discoveredKasaKlap.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Newer Kasa / Tapo KLAP devices on Wi-Fi (tap to switch to KLAP):",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            discoveredKasaKlap.forEach { dev ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable {
                                            platform = SmartLightPlatform.TPLINK_TAPO
                                            tapoIp = dev.ip
                                            discoveredTapo = discoveredKasaKlap
                                            tapoScanDone = true
                                            if (label.isBlank() || label == "Bedroom Light") {
                                                label = dev.model
                                            }
                                            testResult = null
                                            onDeviceSaved(label.ifBlank { dev.model }, SmartLightPlatform.TPLINK_TAPO, dev.ip, dev.model)
                                        }
                                        .testTag("kasa_klap_device_${dev.ip}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${dev.model} (KLAP)",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "${dev.ip} • Tap to use KLAP",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                color = MaterialTheme.colorScheme.secondary
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Rounded.Lock,
                                            contentDescription = "KLAP protocol",
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else if (kasaScanDone && discoveredKasa.isEmpty()) {
                        Text(
                            text = "No Kasa bulbs replied to UDP broadcast. Make sure your phone is on the same Wi-Fi network as your bulb and the wall switch is ON, or enter its IP manually from the Kasa app (Device Settings → Device Info).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }

                // TP-Link Tapo Instant Local Wi-Fi Auto-Discovery (UDP 20002)
                if (platform == SmartLightPlatform.TPLINK_TAPO) {
                    Button(
                        onClick = {
                            scanningTapo = true
                            tapoScanDone = false
                            testResult = null
                            scope.launch {
                                val devices = TapoLanController.discoverDevices()
                                discoveredTapo = devices
                                scanningTapo = false
                                tapoScanDone = true
                                if (devices.size == 1 && tapoIp.isBlank()) {
                                    tapoIp = devices.first().ip
                                }
                            }
                        },
                        enabled = !scanningTapo,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("scan_tapo_wifi_button")
                    ) {
                        if (scanningTapo) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Scanning Home Wi-Fi…")
                        } else {
                            Icon(Icons.Rounded.WifiFind, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Scan Wi-Fi for Tapo Lights")
                        }
                    }

                    if (discoveredTapo.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            discoveredTapo.forEach { dev ->
                                val selected = tapoIp == dev.ip
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary
                                        else Color.White.copy(alpha = 0.08f)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable {
                                            tapoIp = dev.ip
                                            testResult = null
                                        }
                                        .testTag("tapo_device_${dev.ip}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Tapo ${dev.model}",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "${dev.ip} • ${dev.encryptType} v${dev.loginVersion}",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        Text(
                                            text = if (selected) "SELECTED" else "TAP",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    } else if (tapoScanDone) {
                        Text(
                            text = "No Tapo bulbs replied on UDP 20002. Confirm your phone is on home Wi-Fi or find your L535 IP in the Tapo app (Device Settings → Device Info).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }

                // Aqara bridge choice (IFTTT vs Home Assistant)
                if (platform == SmartLightPlatform.AQARA) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !aqaraUseHomeAssistant,
                            onClick = { aqaraUseHomeAssistant = false; testResult = null },
                            label = { Text("IFTTT → Aqara") },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = aqaraUseHomeAssistant,
                            onClick = { aqaraUseHomeAssistant = true; testResult = null },
                            label = { Text("Home Assistant") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Action Label") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = inputColors,
                    modifier = Modifier.fillMaxWidth()
                )

                when (platform) {
                    SmartLightPlatform.TPLINK_KASA -> {
                        OutlinedTextField(
                            value = kasaIp,
                            onValueChange = { kasaIp = it; testResult = null },
                            label = { Text("Kasa Bulb Local IP") },
                            placeholder = { Text("e.g. 192.168.1.42 (or tap Scan Wi-Fi)") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = inputColors,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("kasa_ip_input")
                        )
                        VariantPickerRow(
                            selected = variant,
                            allowNativeToggle = true,
                            onSelect = { variant = it; testResult = null }
                        )
                    }

                    SmartLightPlatform.TPLINK_TAPO -> {
                        OutlinedTextField(
                            value = tapoIp,
                            onValueChange = { tapoIp = it; testResult = null },
                            label = { Text("Tapo L535 Local IP") },
                            placeholder = { Text("e.g. 192.168.1.45 (or tap Scan Wi-Fi)") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = inputColors,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("tapo_ip_input")
                        )
                        OutlinedTextField(
                            value = tapoEmail,
                            onValueChange = { tapoEmail = it; tapoCredsSaved = false; testResult = null },
                            label = { Text("TP-Link Account Email") },
                            placeholder = { Text("you@example.com") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                autoCorrectEnabled = false
                            ),
                            shape = RoundedCornerShape(14.dp),
                            colors = inputColors,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("tapo_email_input")
                        )
                        OutlinedTextField(
                            value = tapoPassword,
                            onValueChange = { tapoPassword = it; tapoCredsSaved = false; testResult = null },
                            label = { Text("TP-Link Account Password") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                autoCorrectEnabled = false
                            ),
                            visualTransformation = if (showTapoPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showTapoPassword = !showTapoPassword }) {
                                    Icon(
                                        imageVector = if (showTapoPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = if (showTapoPassword) "Hide password" else "Show password",
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = inputColors,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("tapo_password_input")
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (tapoCredsSaved) {
                                    "Login saved encrypted on this phone only (never on NFC tags)."
                                } else {
                                    "Encrypted in Android Keystore on this phone—never written to tags."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        VariantPickerRow(
                            selected = variant,
                            allowNativeToggle = true,
                            onSelect = { variant = it; testResult = null }
                        )
                    }

                    SmartLightPlatform.AQARA -> {
                        if (aqaraUseHomeAssistant) {
                            OutlinedTextField(
                                value = haUrl,
                                onValueChange = { haUrl = it; testResult = null },
                                label = { Text("Home Assistant IP or HTTPS URL") },
                                placeholder = { Text("http://192.168.1.25:8123") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = haWebhookId,
                                onValueChange = { haWebhookId = it; testResult = null },
                                label = { Text("State A Webhook ID") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (enableTogglePair) {
                                OutlinedTextField(
                                    value = haWebhookId2,
                                    onValueChange = { haWebhookId2 = it; testResult = null },
                                    label = { Text("State B Webhook ID") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = inputColors,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else {
                            OutlinedTextField(
                                value = iftttEvent,
                                onValueChange = { iftttEvent = it; testResult = null },
                                label = { Text("State A IFTTT Event (Aqara Off)") },
                                placeholder = { Text("laundry_light_off") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (enableTogglePair) {
                                OutlinedTextField(
                                    value = iftttEvent2,
                                    onValueChange = { iftttEvent2 = it; testResult = null },
                                    label = { Text("State B IFTTT Event (Aqara On)") },
                                    placeholder = { Text("laundry_light_on") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = inputColors,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            OutlinedTextField(
                                value = iftttKey,
                                onValueChange = { iftttKey = it; testResult = null },
                                label = { Text("IFTTT Webhooks Key (Required)") },
                                placeholder = { Text("Paste key from ifttt.com/maker_webhooks/settings") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    SmartLightPlatform.IFTTT -> {
                        OutlinedTextField(
                            value = iftttEvent,
                            onValueChange = { iftttEvent = it; testResult = null },
                            label = { Text("State A Event Name") },
                            placeholder = { Text("bedroom_light_off") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = inputColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (enableTogglePair) {
                            OutlinedTextField(
                                value = iftttEvent2,
                                onValueChange = { iftttEvent2 = it; testResult = null },
                                label = { Text("State B Event Name") },
                                placeholder = { Text("bedroom_light_on") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = inputColors,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        OutlinedTextField(
                            value = iftttKey,
                            onValueChange = { iftttKey = it; testResult = null },
                            label = { Text("IFTTT Webhooks Key (Required)") },
                            placeholder = { Text("Paste key from ifttt.com/maker_webhooks/settings") },
                            singleLine = true,
                            isError = iftttKey.isNotEmpty() && iftttKey.trim().length < 6,
                            shape = RoundedCornerShape(14.dp),
                            colors = inputColors,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ifttt_key_input")
                        )
                    }

                    SmartLightPlatform.LIFX -> {
                        OutlinedTextField(
                            value = lifxToken,
                            onValueChange = { lifxToken = it; testResult = null },
                            label = { Text("LIFX Personal Access Token (Required)") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = inputColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = lifxSelector,
                            onValueChange = { lifxSelector = it; testResult = null },
                            label = { Text("Light Selector") },
                            placeholder = { Text("all or label:Bedroom") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = inputColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        VariantPickerRow(
                            selected = variant,
                            allowNativeToggle = true,
                            onSelect = { variant = it; testResult = null }
                        )
                    }

                    SmartLightPlatform.HOME_ASSISTANT -> {
                        HomeAssistantConfigSection(
                            mode = haMode,
                            onModeChange = { haMode = it; testResult = null; haDiscoveryError = null },
                            baseUrl = haUrl,
                            onBaseUrlChange = { haUrl = it; testResult = null },
                            tokenInput = haTokenInput,
                            onTokenInputChange = { haTokenInput = it; testResult = null },
                            hasSavedToken = haHasSavedToken,
                            onClearSavedToken = {
                                platformVault.clearHomeAssistantToken()
                                haHasSavedToken = false
                            },
                            entityId = haEntityId,
                            onEntityIdChange = { haEntityId = it; testResult = null },
                            tagId = haTagId,
                            onTagIdChange = { haTagId = it; testResult = null },
                            webhookId = haWebhookId,
                            onWebhookIdChange = { haWebhookId = it; testResult = null },
                            webhookId2 = haWebhookId2,
                            onWebhookId2Change = { haWebhookId2 = it; testResult = null },
                            enableTogglePair = enableTogglePair,
                            variant = variant,
                            onVariantChange = { variant = it; testResult = null },
                            climateMode = haClimateMode,
                            onClimateModeChange = { haClimateMode = it; testResult = null },
                            climateTemperature = haClimateTemp,
                            onClimateTemperatureChange = { haClimateTemp = it; testResult = null },
                            loadingEntities = haLoadingEntities,
                            discoveryError = haDiscoveryError,
                            discoveredEntities = haDiscoveredEntities,
                            onDiscoverEntities = {
                                val effectiveToken = haTokenInput.trim().ifBlank {
                                    platformVault.loadHomeAssistant()?.accessToken.orEmpty()
                                }
                                if (haTokenInput.isNotBlank()) {
                                    platformVault.saveHomeAssistant(haUrl, haTokenInput)
                                    haHasSavedToken = true
                                    haTokenInput = ""
                                } else {
                                    platformVault.saveHomeAssistant(haUrl, null)
                                }
                                haLoadingEntities = true
                                haDiscoveryError = null
                                scope.launch {
                                    val result = SmartHomePlatformController.discoverHomeAssistantEntities(haUrl, effectiveToken)
                                    haLoadingEntities = false
                                    result.onSuccess { list ->
                                        haDiscoveredEntities = list
                                        if (list.isEmpty()) haDiscoveryError = "Connected, but no controllable entities were found."
                                    }.onFailure { err ->
                                        haDiscoveryError = err.localizedMessage ?: "Could not reach Home Assistant."
                                    }
                                }
                            },
                            onSelectEntity = { ent ->
                                haEntityId = ent.entityId
                                label = ent.friendlyName.take(28)
                                testResult = null
                            }
                        )
                    }

                    SmartLightPlatform.AMAZON_ALEXA -> {
                        AmazonAlexaConfigSection(
                            mode = alexaMode,
                            onModeChange = { alexaMode = it; testResult = null },
                            vmTokenInput = vmTokenInput,
                            onVmTokenInputChange = { vmTokenInput = it; testResult = null },
                            hasSavedVmToken = vmHasSavedToken,
                            onClearSavedVmToken = {
                                platformVault.clearVoiceMonkeyToken()
                                vmHasSavedToken = false
                            },
                            vmDeviceId = vmDeviceId,
                            onVmDeviceIdChange = { vmDeviceId = it; testResult = null },
                            vmDeviceId2 = vmDeviceId2,
                            onVmDeviceId2Change = { vmDeviceId2 = it; testResult = null },
                            vmAnnouncement = vmAnnouncement,
                            onVmAnnouncementChange = { vmAnnouncement = it; testResult = null },
                            triggerUrl = alexaTriggerUrl,
                            onTriggerUrlChange = { alexaTriggerUrl = it; testResult = null },
                            triggerUrl2 = alexaTriggerUrl2,
                            onTriggerUrl2Change = { alexaTriggerUrl2 = it; testResult = null },
                            enableTogglePair = enableTogglePair
                        )
                    }

                    SmartLightPlatform.SMARTTHINGS -> {
                        SmartThingsConfigSection(
                            tokenInput = stTokenInput,
                            onTokenInputChange = { stTokenInput = it; testResult = null },
                            hasSavedToken = stHasSavedToken,
                            onClearSavedToken = {
                                platformVault.clearSmartThingsToken()
                                stHasSavedToken = false
                            },
                            itemId = stItemId,
                            onItemIdChange = { stItemId = it; testResult = null },
                            isScene = stIsScene,
                            onIsSceneChange = { stIsScene = it; testResult = null },
                            variant = variant,
                            onVariantChange = { variant = it; testResult = null },
                            loadingItems = stLoading,
                            discoveryError = stDiscoveryError,
                            discoveredItems = stDiscoveredItems,
                            onDiscoverItems = {
                                val effectiveToken = stTokenInput.trim().ifBlank {
                                    platformVault.loadSmartThingsToken().orEmpty()
                                }
                                if (stTokenInput.isNotBlank()) {
                                    platformVault.saveSmartThingsToken(stTokenInput)
                                    stHasSavedToken = true
                                    stTokenInput = ""
                                }
                                stLoading = true
                                stDiscoveryError = null
                                scope.launch {
                                    val result = SmartHomePlatformController.discoverSmartThings(effectiveToken)
                                    stLoading = false
                                    result.onSuccess { list ->
                                        stDiscoveredItems = list
                                        if (list.isEmpty()) stDiscoveryError = "Connected, but no switch devices or scenes were found."
                                    }.onFailure { err ->
                                        stDiscoveryError = err.localizedMessage ?: "SmartThings discovery failed."
                                    }
                                }
                            },
                            onSelectItem = { item ->
                                stItemId = item.id
                                stIsScene = item.isScene
                                label = item.name.take(28)
                                testResult = null
                            }
                        )
                    }

                    SmartLightPlatform.HUBITAT -> {
                        HubitatConfigSection(
                            hubIp = hubitatIp,
                            onHubIpChange = { hubitatIp = it; testResult = null },
                            makerAppId = hubitatAppId,
                            onMakerAppIdChange = { hubitatAppId = it; testResult = null },
                            tokenInput = hubitatTokenInput,
                            onTokenInputChange = { hubitatTokenInput = it; testResult = null },
                            hasSavedToken = hubitatHasSavedToken,
                            onClearSavedToken = {
                                platformVault.clearHubitatToken()
                                hubitatHasSavedToken = false
                            },
                            deviceId = hubitatDeviceId,
                            onDeviceIdChange = { hubitatDeviceId = it; testResult = null },
                            variant = variant,
                            onVariantChange = { variant = it; testResult = null },
                            loadingDevices = hubitatLoading,
                            discoveryError = hubitatDiscoveryError,
                            discoveredDevices = hubitatDiscoveredDevices,
                            onDiscoverDevices = {
                                val effectiveToken = hubitatTokenInput.trim().ifBlank {
                                    platformVault.loadHubitat()?.accessToken.orEmpty()
                                }
                                platformVault.saveHubitat(hubitatIp, hubitatAppId, hubitatTokenInput)
                                if (hubitatTokenInput.isNotBlank()) {
                                    hubitatHasSavedToken = true
                                    hubitatTokenInput = ""
                                }
                                hubitatLoading = true
                                hubitatDiscoveryError = null
                                scope.launch {
                                    val result = SmartHomePlatformController.discoverHubitatDevices(hubitatIp, hubitatAppId, effectiveToken)
                                    hubitatLoading = false
                                    result.onSuccess { list ->
                                        hubitatDiscoveredDevices = list
                                        if (list.isEmpty()) hubitatDiscoveryError = "Connected, but Maker API returned 0 devices."
                                    }.onFailure { err ->
                                        hubitatDiscoveryError = err.localizedMessage ?: "Could not reach Hubitat Maker API."
                                    }
                                }
                            },
                            onSelectDevice = { dev ->
                                hubitatDeviceId = dev.id
                                label = dev.label.take(28)
                                testResult = null
                            }
                        )
                    }

                    SmartLightPlatform.OPENHAB -> {
                        OpenHabConfigSection(
                            hostAndPort = openHabHost,
                            onHostAndPortChange = { openHabHost = it; testResult = null },
                            itemName = openHabItem,
                            onItemNameChange = { openHabItem = it; testResult = null },
                            variant = variant,
                            onVariantChange = { variant = it; testResult = null }
                        )
                    }

                    SmartLightPlatform.PHILIPS_HUE -> {
                        OutlinedTextField(
                            value = deviceIp,
                            onValueChange = { deviceIp = it; testResult = null },
                            label = { Text("Hue Bridge Local IP") },
                            placeholder = { Text("192.168.1.50") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = inputColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = hueUser,
                                onValueChange = { hueUser = it; testResult = null },
                                label = { Text("Hue API User") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = inputColors,
                                modifier = Modifier.weight(1.4f)
                            )
                            OutlinedTextField(
                                value = hueLightId,
                                onValueChange = { hueLightId = it.filter { ch -> ch.isDigit() }; testResult = null },
                                label = { Text("Light #") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = inputColors,
                                modifier = Modifier.weight(0.6f)
                            )
                        }
                        VariantPickerRow(
                            selected = variant,
                            allowNativeToggle = false,
                            onSelect = { variant = it; testResult = null }
                        )
                    }

                    SmartLightPlatform.SHELLY -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = deviceIp,
                                onValueChange = { deviceIp = it; testResult = null },
                                label = { Text("Shelly Device IP") },
                                placeholder = { Text("192.168.1.60") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = inputColors,
                                modifier = Modifier.weight(1.4f)
                            )
                            OutlinedTextField(
                                value = shellyChannel,
                                onValueChange = { shellyChannel = it.filter { ch -> ch.isDigit() }; testResult = null },
                                label = { Text("Relay") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = inputColors,
                                modifier = Modifier.weight(0.6f)
                            )
                        }
                        VariantPickerRow(
                            selected = variant,
                            allowNativeToggle = true,
                            onSelect = { variant = it; testResult = null }
                        )
                    }

                    SmartLightPlatform.WLED -> {
                        OutlinedTextField(
                            value = deviceIp,
                            onValueChange = { deviceIp = it; testResult = null },
                            label = { Text("WLED Controller IP") },
                            placeholder = { Text("192.168.1.70") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = inputColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        VariantPickerRow(
                            selected = variant,
                            allowNativeToggle = true,
                            onSelect = { variant = it; testResult = null }
                        )
                    }

                    SmartLightPlatform.ROKU_TV -> {
                        RokuConfigSection(
                            rokuIp = rokuIp,
                            onRokuIpChange = { rokuIp = it; testResult = null },
                            selectedPreset = rokuPreset,
                            onPresetChange = { rokuPreset = it; testResult = null },
                            scanning = scanningRoku,
                            scanDone = rokuScanDone,
                            discovered = discoveredRoku,
                            onScanRoku = {
                                scanningRoku = true
                                rokuScanDone = false
                                scope.launch {
                                    discoveredRoku = RokuEcpController.discoverRokuDevices()
                                    if (discoveredRoku.isNotEmpty() && rokuIp.isBlank()) {
                                        rokuIp = discoveredRoku.first().ip
                                        label = discoveredRoku.first().name
                                    }
                                    scanningRoku = false
                                    rokuScanDone = true
                                }
                            },
                            onSelectRoku = { dev ->
                                rokuIp = dev.ip
                                label = dev.name
                                testResult = null
                            }
                        )
                    }

                    SmartLightPlatform.SONOS -> {
                        SonosConfigSection(
                            sonosIp = sonosIp,
                            onSonosIpChange = { sonosIp = it; testResult = null },
                            selectedPreset = sonosPreset,
                            onPresetChange = { sonosPreset = it; testResult = null },
                            volumePercent = sonosVolume,
                            onVolumeChange = { sonosVolume = it; testResult = null },
                            scanning = scanningSonos,
                            scanDone = sonosScanDone,
                            discovered = discoveredSonos,
                            onScanSonos = {
                                scanningSonos = true
                                sonosScanDone = false
                                testResult = null
                                scope.launch {
                                    val found = SonosLanController.discoverSonosDevices()
                                    discoveredSonos = found
                                    scanningSonos = false
                                    sonosScanDone = true
                                    if (found.size == 1 && sonosIp.isBlank()) {
                                        sonosIp = found.first().ip
                                        label = "${found.first().roomName} Sonos".take(28)
                                    }
                                }
                            },
                            onSelectSonos = { dev ->
                                sonosIp = dev.ip
                                label = "${dev.roomName} Sonos".take(28)
                                testResult = null
                            }
                        )
                    }

                    SmartLightPlatform.SWITCHBOT -> {
                        SwitchBotConfigSection(
                            tokenInput = sbTokenInput,
                            onTokenInputChange = { sbTokenInput = it; testResult = null },
                            secretInput = sbSecretInput,
                            onSecretInputChange = { sbSecretInput = it; testResult = null },
                            hasSavedCreds = sbHasSavedCreds,
                            onClearSavedCreds = {
                                platformVault.clearSwitchBot()
                                sbHasSavedCreds = false
                            },
                            deviceId = sbDeviceId,
                            onDeviceIdChange = { sbDeviceId = it; testResult = null },
                            commandPreset = sbCommand,
                            onCommandPresetChange = { sbCommand = it; testResult = null },
                            loading = sbLoading,
                            discoveryError = sbDiscoveryError,
                            discovered = sbDiscoveredDevices,
                            onDiscoverDevices = {
                                sbLoading = true
                                sbDiscoveryError = null
                                scope.launch {
                                    val saved = platformVault.loadSwitchBot()
                                    val tok = sbTokenInput.trim().ifBlank { saved?.token.orEmpty() }
                                    val sec = sbSecretInput.trim().ifBlank { saved?.secret.orEmpty() }
                                    if (sbTokenInput.isNotBlank() && sbSecretInput.isNotBlank()) {
                                        platformVault.saveSwitchBot(tok, sec)
                                        sbHasSavedCreds = true
                                        sbTokenInput = ""
                                        sbSecretInput = ""
                                    }
                                    SmartHomePlatformController.discoverSwitchBotDevices(tok, sec)
                                        .onSuccess { list ->
                                            sbDiscoveredDevices = list
                                            if (list.isNotEmpty() && sbDeviceId.isBlank()) {
                                                sbDeviceId = list.first().deviceId
                                                label = list.first().deviceName
                                            }
                                        }
                                        .onFailure { err ->
                                            sbDiscoveryError = err.localizedMessage ?: "Failed to load SwitchBot devices."
                                        }
                                    sbLoading = false
                                }
                            },
                            onSelectDevice = { dev ->
                                sbDeviceId = dev.deviceId
                                label = dev.deviceName
                                val lowerType = dev.deviceType.lowercase()
                                sbCommand = when {
                                    lowerType.contains("curtain") || lowerType.contains("blind") -> SwitchBotCommandPreset.CURTAIN_OPEN
                                    lowerType.contains("lock") -> SwitchBotCommandPreset.LOCK
                                    lowerType.contains("bot") -> SwitchBotCommandPreset.PRESS_BOT
                                    lowerType.contains("vacuum") || lowerType.contains("k10") || lowerType.contains("s10") -> SwitchBotCommandPreset.VACUUM_START
                                    else -> SwitchBotCommandPreset.TURN_ON
                                }
                                testResult = null
                            }
                        )
                    }

                    SmartLightPlatform.WAKE_ON_LAN -> {
                        WakeOnLanConfigSection(
                            macAddress = wolMacAddress,
                            onMacAddressChange = { wolMacAddress = it; testResult = null }
                        )
                    }

                    SmartLightPlatform.TASMOTA -> {
                        TasmotaConfigSection(
                            deviceIp = deviceIp,
                            onDeviceIpChange = { deviceIp = it; testResult = null },
                            powerChannel = tasmotaChannel,
                            onPowerChannelChange = { tasmotaChannel = it; testResult = null },
                            variant = variant,
                            onVariantChange = { variant = it; testResult = null }
                        )
                    }

                    SmartLightPlatform.ESPHOME -> {
                        EspHomeConfigSection(
                            host = espHomeHost,
                            onHostChange = { espHomeHost = it; testResult = null },
                            domain = espHomeDomain,
                            onDomainChange = { newDom ->
                                espHomeDomain = newDom
                                espHomeEntity = newDom.exampleEntity
                                testResult = null
                            },
                            entityId = espHomeEntity,
                            onEntityIdChange = { espHomeEntity = it; testResult = null },
                            variant = variant,
                            onVariantChange = { variant = it; testResult = null }
                        )
                    }

                    SmartLightPlatform.PHONE_UTILITY -> {
                        PhoneUtilityConfigSection(
                            selectedPreset = phoneUtilityPreset,
                            onSelectPreset = { p ->
                                phoneUtilityPreset = p
                                label = p.title
                                testResult = null
                            }
                        )
                    }
                }

                // Optional Brightness & Warmth tuning for Kasa, Tapo, and Home Assistant lights
                val supportsLightTuning = (
                    platform == SmartLightPlatform.TPLINK_KASA ||
                        platform == SmartLightPlatform.TPLINK_TAPO ||
                        (platform == SmartLightPlatform.HOME_ASSISTANT &&
                            haMode == HomeAssistantMode.REST_ENTITY &&
                            haEntityId.trim().lowercase().startsWith("light."))
                    ) && (variant != LightActionVariant.OFF || enableTogglePair)

                if (supportsLightTuning) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            1.dp,
                            if (useLightTuning) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)
                            else Color.White.copy(alpha = 0.08f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Brightness & Warmth",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (useLightTuning) "$lightBrightness% • ${lightColorTemp}K when turning on" else "Optional dimming & color temperature",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = useLightTuning,
                                    onCheckedChange = { useLightTuning = it; testResult = null },
                                    modifier = Modifier.testTag("light_tuning_switch")
                                )
                            }

                            if (useLightTuning) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "Brightness: $lightBrightness%",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Slider(
                                        value = lightBrightness.toFloat(),
                                        onValueChange = { lightBrightness = it.roundToInt().coerceIn(1, 100); testResult = null },
                                        valueRange = 1f..100f,
                                        modifier = Modifier.testTag("light_brightness_slider")
                                    )
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "Warmth: ${lightColorTemp}K",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                    Slider(
                                        value = lightColorTemp.toFloat(),
                                        onValueChange = {
                                            val snapped = ((it / 100f).roundToInt() * 100).coerceIn(2500, 6500)
                                            lightColorTemp = snapped
                                            testResult = null
                                        },
                                        valueRange = 2500f..6500f,
                                        modifier = Modifier.testTag("light_colortemp_slider")
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        listOf("Warm" to 2700, "Soft" to 4000, "Daylight" to 6000).forEach { (name, kelvin) ->
                                            FilterChip(
                                                selected = lightColorTemp == kelvin,
                                                onClick = { lightColorTemp = kelvin; testResult = null },
                                                label = { Text("$name ${kelvin}K", style = MaterialTheme.typography.labelSmall) },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("light_ct_preset_$kelvin")
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                val supportsTogglePair = when (platform) {
                    SmartLightPlatform.IFTTT, SmartLightPlatform.AQARA, SmartLightPlatform.PHILIPS_HUE -> true
                    SmartLightPlatform.HOME_ASSISTANT -> haMode == HomeAssistantMode.WEBHOOK ||
                        (haMode == HomeAssistantMode.REST_ENTITY &&
                            (haEntityId.trim().lowercase().startsWith("climate.") || variant != LightActionVariant.TOGGLE))
                    SmartLightPlatform.AMAZON_ALEXA -> alexaMode != AlexaTriggerMode.OPEN_APP
                    SmartLightPlatform.SMARTTHINGS -> !stIsScene && variant != LightActionVariant.TOGGLE
                    SmartLightPlatform.ROKU_TV, SmartLightPlatform.WAKE_ON_LAN -> false
                    SmartLightPlatform.SONOS -> sonosPreset in setOf(
                        SonosActionPreset.PLAY, SonosActionPreset.PAUSE, SonosActionPreset.MUTE, SonosActionPreset.UNMUTE
                    )
                    SmartLightPlatform.SWITCHBOT -> sbCommand.oppCommand != null
                    SmartLightPlatform.ESPHOME -> espHomeDomain != EspHomeDomain.BUTTON &&
                        (variant != LightActionVariant.TOGGLE || espHomeDomain == EspHomeDomain.LOCK)
                    SmartLightPlatform.PHONE_UTILITY -> phoneUtilityPreset == PhoneUtilityPreset.BEDSIDE_SLEEP
                    else -> variant != LightActionVariant.TOGGLE
                }
                if (supportsTogglePair) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "On ↔ Off Toggle Pair",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "1st tap runs State A, 2nd tap runs State B",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = enableTogglePair,
                            onCheckedChange = { enableTogglePair = it },
                            modifier = Modifier.testTag("preset_toggle_pair_switch")
                        )
                    }
                }

                // Multi-Device Scene option (e.g. combine Kasa + Home Assistant + Alexa on 1 tag!)
                if (hasExistingRealActions) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Add to Existing Tag Steps",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Keep your other actions so 1 tap controls multiple devices",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = appendToExisting,
                            onCheckedChange = { appendToExisting = it },
                            modifier = Modifier.testTag("preset_append_multi_light_switch")
                        )
                    }
                }

                if (validationError != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = validationError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                } else {
                    // Live Test Action Button BEFORE writing NFC tag!
                    FilledTonalButton(
                        onClick = {
                            persistCurrentPlatformCredentials()
                            saveCurrentDeviceIfApplicable()
                            testing = true
                            testResult = null
                            scope.launch {
                                testResult = onTestAction(previewPair.primaryAction)
                                testing = false
                            }
                        },
                        enabled = !testing,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.secondary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("test_smart_light_webhook_button")
                    ) {
                        if (testing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Testing Action...")
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Action Now")
                        }
                    }
                }

                testResult?.let { res ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (res.succeeded) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                        else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f),
                        border = BorderStroke(
                            1.dp,
                            if (res.succeeded) MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                            else MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (res.succeeded) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = if (res.succeeded) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${res.message} (${res.latencyMs}ms)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                // Live endpoint preview
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "${previewPair.primaryAction.method} ${previewPair.primaryAction.target}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.primary
                        )
                        previewPair.secondaryAction?.let { sec ->
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Toggle B: ${sec.method} ${sec.target}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    persistCurrentPlatformCredentials()
                    saveCurrentDeviceIfApplicable()
                    onApplyPreset(
                        previewPair,
                        enableTogglePair && previewPair.secondaryAction != null,
                        hasExistingRealActions && appendToExisting
                    )
                },
                enabled = validationError == null,
                shape = RoundedCornerShape(50),
                modifier = Modifier.testTag("confirm_smart_light_preset_button")
            ) {
                Text(
                    when {
                        hasExistingRealActions && appendToExisting -> "Add Action to Tag"
                        enableTogglePair && previewPair.secondaryAction != null -> "Apply Toggle Pair"
                        else -> "Apply Smart Action"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
