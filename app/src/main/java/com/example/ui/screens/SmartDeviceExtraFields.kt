package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.automation.EspHomeDomain
import com.example.automation.LightActionVariant
import com.example.automation.PhoneUtilityPreset
import com.example.automation.RokuActionPreset
import com.example.automation.RokuDeviceItem
import com.example.automation.SonosActionPreset
import com.example.automation.SonosDeviceItem
import com.example.automation.SwitchBotCommandPreset
import com.example.automation.SwitchBotDeviceItem
import com.example.automation.WakeOnLanController
import com.example.ui.components.tapFlowInputColors
import kotlin.math.roundToInt

@Composable
internal fun RokuConfigSection(
    rokuIp: String,
    onRokuIpChange: (String) -> Unit,
    selectedPreset: RokuActionPreset,
    onPresetChange: (RokuActionPreset) -> Unit,
    scanning: Boolean,
    scanDone: Boolean,
    discovered: List<RokuDeviceItem>,
    onScanRoku: () -> Unit,
    onSelectRoku: (RokuDeviceItem) -> Unit
) {
    val inputColors = tapFlowInputColors()

    FilledTonalButton(
        onClick = onScanRoku,
        enabled = !scanning,
        shape = RoundedCornerShape(50),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("roku_scan_wifi_button")
    ) {
        if (scanning) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Scanning Wi-Fi for Roku TVs...")
        } else {
            Icon(Icons.Rounded.WifiFind, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Scan Wi-Fi for Roku TVs")
        }
    }

    if (discovered.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            discovered.forEach { dev ->
                SelectableDeviceRow(
                    title = dev.name,
                    subtitle = "${dev.model} • ${dev.ip}",
                    selected = rokuIp.trim() == dev.ip,
                    onClick = { onSelectRoku(dev) },
                    testTag = "roku_dev_${dev.ip}"
                )
            }
        }
    } else if (scanDone && !scanning) {
        InfoNoteSurface("No Roku TV responded to SSDP broadcast. Enter your Roku's IP from Settings → Network → About.")
    }

    OutlinedTextField(
        value = rokuIp,
        onValueChange = onRokuIpChange,
        label = { Text("Roku TV / Stick Local IP") },
        placeholder = { Text("192.168.1.80") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = inputColors,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("roku_ip_input")
    )

    Text(
        text = "Roku Action or Streaming App",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        RokuActionPreset.entries.forEach { p ->
            FilterChip(
                selected = selectedPreset == p,
                onClick = { onPresetChange(p) },
                label = { Text(p.label, style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("roku_action_${p.name.lowercase()}")
            )
        }
    }
}

@Composable
internal fun SonosConfigSection(
    sonosIp: String,
    onSonosIpChange: (String) -> Unit,
    selectedPreset: SonosActionPreset,
    onPresetChange: (SonosActionPreset) -> Unit,
    volumePercent: Int,
    onVolumeChange: (Int) -> Unit,
    scanning: Boolean = false,
    scanDone: Boolean = false,
    discovered: List<SonosDeviceItem> = emptyList(),
    onScanSonos: () -> Unit = {},
    onSelectSonos: (SonosDeviceItem) -> Unit = {}
) {
    val inputColors = tapFlowInputColors()

    FilledTonalButton(
        onClick = onScanSonos,
        enabled = !scanning,
        shape = RoundedCornerShape(50),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("scan_sonos_button")
    ) {
        if (scanning) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Scanning Wi-Fi for Sonos…")
        } else {
            Icon(Icons.Rounded.WifiFind, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Scan Wi-Fi for Sonos Speakers")
        }
    }

    if (discovered.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            discovered.forEach { dev ->
                FilterChip(
                    selected = sonosIp.trim() == dev.ip,
                    onClick = { onSelectSonos(dev) },
                    label = { Text("${dev.roomName} • ${dev.ip}", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sonos_device_${dev.ip}")
                )
            }
        }
    } else if (scanDone) {
        Text(
            text = "No Sonos speakers answered SSDP on this Wi-Fi. Enter your Sonos IP from the Sonos app (Settings → System → About My System).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.tertiary
        )
    }

    OutlinedTextField(
        value = sonosIp,
        onValueChange = onSonosIpChange,
        label = { Text("Sonos Speaker Local IP") },
        placeholder = { Text("192.168.1.90") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = inputColors,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sonos_ip_input")
    )

    Text(
        text = "Playback / Volume Command",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        SonosActionPreset.entries.forEach { p ->
            FilterChip(
                selected = selectedPreset == p,
                onClick = { onPresetChange(p) },
                label = { Text(p.label, style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("sonos_action_${p.name.lowercase()}")
            )
        }
    }

    if (selectedPreset == SonosActionPreset.VOLUME) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Target Volume: $volumePercent%",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Slider(
                value = volumePercent.toFloat(),
                onValueChange = { onVolumeChange(it.roundToInt().coerceIn(0, 100)) },
                valueRange = 0f..100f,
                modifier = Modifier.testTag("sonos_volume_slider")
            )
        }
    }
}

@Composable
internal fun SwitchBotConfigSection(
    tokenInput: String,
    onTokenInputChange: (String) -> Unit,
    secretInput: String,
    onSecretInputChange: (String) -> Unit,
    hasSavedCreds: Boolean,
    onClearSavedCreds: () -> Unit,
    deviceId: String,
    onDeviceIdChange: (String) -> Unit,
    commandPreset: SwitchBotCommandPreset,
    onCommandPresetChange: (SwitchBotCommandPreset) -> Unit,
    loading: Boolean,
    discoveryError: String?,
    discovered: List<SwitchBotDeviceItem>,
    onDiscoverDevices: () -> Unit,
    onSelectDevice: (SwitchBotDeviceItem) -> Unit
) {
    val inputColors = tapFlowInputColors()

    EncryptedTokenField(
        value = tokenInput,
        onValueChange = onTokenInputChange,
        label = "SwitchBot Developer Token",
        placeholder = if (hasSavedCreds) "Saved encrypted (leave blank to keep)" else "Paste Token from SwitchBot Developer Options",
        hasSavedToken = hasSavedCreds,
        onClearSavedToken = onClearSavedCreds,
        testTag = "switchbot_token_input"
    )
    EncryptedTokenField(
        value = secretInput,
        onValueChange = onSecretInputChange,
        label = "SwitchBot Secret Key",
        placeholder = if (hasSavedCreds) "Saved encrypted (leave blank to keep)" else "Paste Secret Key from SwitchBot Developer Options",
        hasSavedToken = hasSavedCreds,
        onClearSavedToken = onClearSavedCreds,
        testTag = "switchbot_secret_input"
    )

    FilledTonalButton(
        onClick = onDiscoverDevices,
        enabled = !loading && (hasSavedCreds || (tokenInput.isNotBlank() && secretInput.isNotBlank())),
        shape = RoundedCornerShape(50),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("switchbot_load_devices_button")
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Loading SwitchBot Devices...")
        } else {
            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Load SwitchBot Devices")
        }
    }

    if (discoveryError != null) {
        DiscoveryErrorBanner(discoveryError)
    }

    if (discovered.isNotEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 160.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            discovered.forEach { dev ->
                SelectableDeviceRow(
                    title = dev.deviceName,
                    subtitle = "${dev.deviceType} • ${dev.deviceId}",
                    selected = deviceId.equals(dev.deviceId, ignoreCase = true),
                    onClick = { onSelectDevice(dev) },
                    testTag = "switchbot_dev_${dev.deviceId}"
                )
            }
        }
    }

    OutlinedTextField(
        value = deviceId,
        onValueChange = onDeviceIdChange,
        label = { Text("SwitchBot Device ID") },
        placeholder = { Text("Load devices above or paste Device ID") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = inputColors,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("switchbot_device_id_input")
    )

    Text(
        text = "Device Action (Curtains, Bots, Locks, Vacuums, IR)",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        SwitchBotCommandPreset.entries.forEach { cmd ->
            FilterChip(
                selected = commandPreset == cmd,
                onClick = { onCommandPresetChange(cmd) },
                label = { Text(cmd.label, style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("switchbot_cmd_${cmd.name.lowercase()}")
            )
        }
    }
}

@Composable
internal fun WakeOnLanConfigSection(
    macAddress: String,
    onMacAddressChange: (String) -> Unit
) {
    val inputColors = tapFlowInputColors()
    val valid = WakeOnLanController.isValidMacAddress(macAddress)

    OutlinedTextField(
        value = macAddress,
        onValueChange = onMacAddressChange,
        label = { Text("PC / Mac / NAS MAC Address") },
        placeholder = { Text("AA:BB:CC:DD:EE:FF") },
        singleLine = true,
        isError = macAddress.isNotBlank() && !valid,
        shape = RoundedCornerShape(14.dp),
        colors = inputColors,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wol_mac_input")
    )
    InfoNoteSurface(
        "Sends a standard 102-byte UDP port 9 Wake-on-LAN magic packet across your home Wi-Fi subnet. Fits easily on tiny 144B NTAG213 stickers!"
    )
}

@Composable
internal fun TasmotaConfigSection(
    deviceIp: String,
    onDeviceIpChange: (String) -> Unit,
    powerChannel: String,
    onPowerChannelChange: (String) -> Unit,
    variant: LightActionVariant,
    onVariantChange: (LightActionVariant) -> Unit
) {
    val inputColors = tapFlowInputColors()

    OutlinedTextField(
        value = deviceIp,
        onValueChange = onDeviceIpChange,
        label = { Text("Tasmota Device Local IP") },
        placeholder = { Text("192.168.1.75") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = inputColors,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tasmota_ip_input")
    )
    OutlinedTextField(
        value = powerChannel,
        onValueChange = { onPowerChannelChange(it.filter { c -> c.isDigit() }.take(1)) },
        label = { Text("Relay / Power Channel (1–4)") },
        placeholder = { Text("1") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = RoundedCornerShape(14.dp),
        colors = inputColors,
        modifier = Modifier.fillMaxWidth()
    )
    VariantPickerRow(
        selected = variant,
        allowNativeToggle = true,
        onSelect = onVariantChange
    )
    InfoNoteSurface("Uses HTTP GET (/cm?cmnd=Power%20Toggle) — works offline on local Wi-Fi and supports Universal Web Link mode too!")
}

@Composable
internal fun EspHomeConfigSection(
    host: String,
    onHostChange: (String) -> Unit,
    domain: EspHomeDomain,
    onDomainChange: (EspHomeDomain) -> Unit,
    entityId: String,
    onEntityIdChange: (String) -> Unit,
    variant: LightActionVariant,
    onVariantChange: (LightActionVariant) -> Unit
) {
    val inputColors = tapFlowInputColors()

    OutlinedTextField(
        value = host,
        onValueChange = onHostChange,
        label = { Text("ESPHome Local IP or .local Host") },
        placeholder = { Text("192.168.1.85 or garage-opener.local") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = inputColors,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("esphome_host_input")
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        EspHomeDomain.entries.forEach { d ->
            FilterChip(
                selected = domain == d,
                onClick = { onDomainChange(d) },
                label = { Text(d.label, style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("esphome_domain_${d.domain}")
            )
        }
    }

    OutlinedTextField(
        value = entityId,
        onValueChange = onEntityIdChange,
        label = { Text("ESPHome Entity ID (${domain.domain})") },
        placeholder = { Text(domain.exampleEntity) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = inputColors,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("esphome_entity_input")
    )

    if (domain != EspHomeDomain.BUTTON) {
        VariantPickerRow(
            selected = variant,
            allowNativeToggle = domain != EspHomeDomain.LOCK,
            onSelect = onVariantChange
        )
    }
}

@Composable
internal fun PhoneUtilityConfigSection(
    selectedPreset: PhoneUtilityPreset,
    onSelectPreset: (PhoneUtilityPreset) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PhoneUtilityPreset.entries.forEach { preset ->
            SelectableDeviceRow(
                title = preset.title,
                subtitle = "${preset.room} • ${preset.subtitle}",
                selected = selectedPreset == preset,
                onClick = { onSelectPreset(preset) },
                testTag = "phone_utility_${preset.name.lowercase()}"
            )
        }
    }
}
