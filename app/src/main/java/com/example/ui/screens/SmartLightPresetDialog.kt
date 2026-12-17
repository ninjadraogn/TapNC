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
import com.example.automation.BuiltPresetPair
import com.example.automation.KasaDiscoveredDevice
import com.example.automation.KasaLanController
import com.example.automation.LightActionVariant
import com.example.automation.SmartLightPlatform
import com.example.automation.SmartLightPresetBuilder
import com.example.automation.StepExecutionResult
import com.example.automation.TapoCredentialStore
import com.example.automation.TapoDiscoveredDevice
import com.example.automation.TapoLanController
import com.example.data.RoutineActionData
import com.example.ui.components.HelpInfoButton
import com.example.ui.components.tapFlowInputColors
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.launch

@Composable
fun SmartLightPresetDialog(
    hasExistingRealActions: Boolean = false,
    onDismiss: () -> Unit,
    onTestAction: suspend (RoutineActionData) -> StepExecutionResult,
    onApplyPreset: (preset: BuiltPresetPair, enableTogglePair: Boolean, appendToExisting: Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val inputColors = tapFlowInputColors()
    val tapoStore = remember(context) { TapoCredentialStore(context) }

    var platform by remember { mutableStateOf(SmartLightPlatform.TPLINK_KASA) }
    var label by remember { mutableStateOf("Bedroom Light") }
    var variant by remember { mutableStateOf(LightActionVariant.TOGGLE) }
    var enableTogglePair by remember { mutableStateOf(true) }
    var appendToExisting by remember { mutableStateOf(hasExistingRealActions) }

    // TP-Link Kasa local LAN discovery & IP
    var kasaIp by remember { mutableStateOf("") }
    var scanningKasa by remember { mutableStateOf(false) }
    var kasaScanDone by remember { mutableStateOf(false) }
    var discoveredKasa by remember { mutableStateOf<List<KasaDiscoveredDevice>>(emptyList()) }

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

    // Home Assistant fields
    var haUrl by remember { mutableStateOf("http://192.168.1.25:8123") }
    var haWebhookId by remember { mutableStateOf("laundry_light_off") }
    var haWebhookId2 by remember { mutableStateOf("laundry_light_on") }

    // Hue / Shelly / WLED fields
    var deviceIp by remember { mutableStateOf("192.168.1.50") }
    var hueUser by remember { mutableStateOf("") }
    var hueLightId by remember { mutableStateOf("1") }
    var shellyChannel by remember { mutableStateOf("0") }

    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<StepExecutionResult?>(null) }

    val previewPair = remember(
        platform, label, variant, enableTogglePair,
        kasaIp, tapoIp, aqaraUseHomeAssistant,
        iftttEvent, iftttEvent2, iftttKey,
        lifxToken, lifxSelector,
        haUrl, haWebhookId, haWebhookId2,
        deviceIp, hueUser, hueLightId, shellyChannel
    ) {
        when (platform) {
            SmartLightPlatform.TPLINK_KASA -> SmartLightPresetBuilder.buildKasa(
                label = label,
                deviceIp = kasaIp,
                variant = variant,
                includeOppositePair = enableTogglePair && variant != LightActionVariant.TOGGLE
            )
            SmartLightPlatform.TPLINK_TAPO -> SmartLightPresetBuilder.buildTapo(
                label = label,
                deviceIp = tapoIp,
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
            SmartLightPlatform.HOME_ASSISTANT -> SmartLightPresetBuilder.buildHomeAssistant(
                label = label,
                baseUrl = haUrl,
                webhookId = haWebhookId,
                secondaryWebhookId = if (enableTogglePair) haWebhookId2 else ""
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
        }
    }

    val validationError: String? = remember(
        platform, kasaIp, tapoIp, tapoEmail, tapoPassword, aqaraUseHomeAssistant,
        iftttKey, lifxToken, hueUser, haUrl, deviceIp
    ) {
        when (platform) {
            SmartLightPlatform.TPLINK_KASA -> if (kasaIp.trim().length < 7) {
                "Tap 'Scan Wi-Fi for Kasa Lights' above or enter your KL125 bulb's local IP address."
            } else null
            SmartLightPlatform.TPLINK_TAPO -> when {
                tapoIp.trim().length < 7 -> "Tap 'Scan Wi-Fi for Tapo Lights' above or enter your L535 bulb's local IP."
                tapoEmail.trim().isEmpty() -> "Enter your TP-Link account email (encrypted on this phone only)."
                tapoPassword.isEmpty() -> "Enter your TP-Link account password (encrypted on this phone only)."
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
            SmartLightPlatform.HOME_ASSISTANT -> if (haUrl.trim().isEmpty()) {
                "Enter your Home Assistant IP (e.g. http://192.168.1.25:8123) or Nabu Casa URL."
            } else null
            SmartLightPlatform.SHELLY, SmartLightPlatform.WLED -> if (deviceIp.trim().isEmpty()) {
                "Enter your device's numeric local Wi-Fi IP address."
            } else null
        }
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
                Text("Smart Light Wizard")
                HelpInfoButton(
                    title = "Smart Light Wizard",
                    body = "Pick the brand of your smart bulb:\n\n• TP-Link Kasa (KL125): Instant direct Wi-Fi toggle—no login or cloud needed.\n• TP-Link Tapo (L535): Direct local Wi-Fi toggle using your TP-Link login (stored encrypted on this phone, never on the NFC tag).\n• Aqara (LED Bulb T2 / Hub E1): Uses IFTTT (Aqara Home) or Home Assistant because Aqara Hub E1 does not expose an open LAN API.\n\nAlways tap 'Test Light Action Now' to watch your light toggle before writing the NFC tag!",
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SmartLightPlatform.entries.forEach { item ->
                        FilterChip(
                            selected = platform == item,
                            onClick = {
                                platform = item
                                testResult = null
                                if (item == SmartLightPlatform.TPLINK_TAPO && label == "Bedroom Light") {
                                    label = "Bedroom Light Two"
                                } else if (item == SmartLightPlatform.AQARA && (label == "Bedroom Light" || label == "Bedroom Light Two")) {
                                    label = "Laundry Light"
                                    iftttEvent = "laundry_light_off"
                                    iftttEvent2 = "laundry_light_on"
                                }
                            },
                            label = { Text(item.displayName, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("preset_platform_${item.name.lowercase()}")
                        )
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

                // TP-Link Kasa Instant Local Wi-Fi Auto-Discovery
                if (platform == SmartLightPlatform.TPLINK_KASA) {
                    Button(
                        onClick = {
                            scanningKasa = true
                            kasaScanDone = false
                            testResult = null
                            scope.launch {
                                val devices = KasaLanController.discoverDevices()
                                discoveredKasa = devices
                                scanningKasa = false
                                kasaScanDone = true
                                if (devices.size == 1 && kasaIp.isBlank()) {
                                    kasaIp = devices.first().ip
                                    label = devices.first().alias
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
                    } else if (kasaScanDone) {
                        Text(
                            text = "No Kasa bulbs replied to UDP broadcast. Make sure your phone is on the same Wi-Fi network as your KL125 bulb, or enter its IP manually from the Kasa app (Device Settings → Device Info).",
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
                }

                if (variant != LightActionVariant.TOGGLE ||
                    platform == SmartLightPlatform.IFTTT ||
                    platform == SmartLightPlatform.AQARA ||
                    platform == SmartLightPlatform.HOME_ASSISTANT ||
                    platform == SmartLightPlatform.PHILIPS_HUE
                ) {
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

                // Multi-Light Scene option (e.g. combine Kasa KL125 + Tapo L535 on 1 tag!)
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
                                text = "Keep your other light(s) so 1 tap controls multiple bulbs",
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
                    // Live Test Light Action Button BEFORE writing NFC tag!
                    FilledTonalButton(
                        onClick = {
                            if (platform == SmartLightPlatform.TPLINK_TAPO) {
                                tapoStore.saveCredentials(tapoEmail, tapoPassword)
                                tapoCredsSaved = true
                            }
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
                            Text("Testing Light...")
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Light Action Now")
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
                    if (platform == SmartLightPlatform.TPLINK_TAPO) {
                        tapoStore.saveCredentials(tapoEmail, tapoPassword)
                        tapoCredsSaved = true
                    }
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
                        hasExistingRealActions && appendToExisting -> "Add Light to Tag"
                        enableTogglePair && previewPair.secondaryAction != null -> "Apply Toggle Pair"
                        else -> "Apply Light Action"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun VariantPickerRow(
    selected: LightActionVariant,
    allowNativeToggle: Boolean,
    onSelect: (LightActionVariant) -> Unit
) {
    val options = if (allowNativeToggle) {
        LightActionVariant.entries
    } else {
        listOf(LightActionVariant.OFF, LightActionVariant.ON)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEach { v ->
            FilterChip(
                selected = selected == v,
                onClick = { onSelect(v) },
                label = { Text(v.label, style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}
