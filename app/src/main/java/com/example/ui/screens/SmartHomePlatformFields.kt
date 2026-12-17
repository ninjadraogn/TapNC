package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.automation.AlexaTriggerMode
import com.example.automation.HomeAssistantEntity
import com.example.automation.HomeAssistantMode
import com.example.automation.HubitatDeviceItem
import com.example.automation.LightActionVariant
import com.example.automation.SmartThingsItem
import com.example.ui.components.tapFlowInputColors
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
internal fun HomeAssistantConfigSection(
    mode: HomeAssistantMode,
    onModeChange: (HomeAssistantMode) -> Unit,
    baseUrl: String,
    onBaseUrlChange: (String) -> Unit,
    tokenInput: String,
    onTokenInputChange: (String) -> Unit,
    hasSavedToken: Boolean,
    onClearSavedToken: () -> Unit,
    entityId: String,
    onEntityIdChange: (String) -> Unit,
    tagId: String,
    onTagIdChange: (String) -> Unit,
    webhookId: String,
    onWebhookIdChange: (String) -> Unit,
    webhookId2: String,
    onWebhookId2Change: (String) -> Unit,
    enableTogglePair: Boolean,
    variant: LightActionVariant,
    onVariantChange: (LightActionVariant) -> Unit,
    climateMode: String = "cool",
    onClimateModeChange: (String) -> Unit = {},
    climateTemperature: String = "70",
    onClimateTemperatureChange: (String) -> Unit = {},
    loadingEntities: Boolean,
    discoveryError: String?,
    discoveredEntities: List<HomeAssistantEntity>,
    onDiscoverEntities: () -> Unit,
    onSelectEntity: (HomeAssistantEntity) -> Unit
) {
    val inputColors = tapFlowInputColors()
    var entityFilter by remember { mutableStateOf("") }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        HomeAssistantMode.entries.forEach { m ->
            FilterChip(
                selected = mode == m,
                onClick = { onModeChange(m) },
                label = { Text(m.label, style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("ha_mode_${m.name.lowercase()}")
            )
        }
    }

    if (mode != HomeAssistantMode.COMPANION_URL) {
        OutlinedTextField(
            value = baseUrl,
            onValueChange = onBaseUrlChange,
            label = { Text("Home Assistant URL (LAN or Nabu Casa)") },
            placeholder = { Text("http://192.168.1.25:8123") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = inputColors,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("ha_base_url_input")
        )
    }

    when (mode) {
        HomeAssistantMode.REST_ENTITY -> {
            EncryptedTokenField(
                value = tokenInput,
                onValueChange = onTokenInputChange,
                label = "Long-Lived Access Token",
                placeholder = if (hasSavedToken) "Saved encrypted (leave blank to keep)" else "Profile → Security → Long-Lived Access Tokens",
                hasSavedToken = hasSavedToken,
                onClearSavedToken = onClearSavedToken,
                testTag = "ha_token_input"
            )

            FilledTonalButton(
                onClick = onDiscoverEntities,
                enabled = !loadingEntities && baseUrl.isNotBlank() && (tokenInput.isNotBlank() || hasSavedToken),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ha_load_entities_button")
            ) {
                if (loadingEntities) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Loading Home Assistant Entities...")
                } else {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Load Live HA Entities")
                }
            }

            if (discoveryError != null) {
                DiscoveryErrorBanner(discoveryError)
            }

            if (discoveredEntities.isNotEmpty()) {
                if (discoveredEntities.size > 5) {
                    OutlinedTextField(
                        value = entityFilter,
                        onValueChange = { entityFilter = it },
                        label = { Text("Filter ${discoveredEntities.size} entities") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = inputColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                val filtered = remember(discoveredEntities, entityFilter) {
                    val q = entityFilter.trim().lowercase()
                    if (q.isEmpty()) discoveredEntities
                    else discoveredEntities.filter {
                        it.friendlyName.lowercase().contains(q) || it.entityId.lowercase().contains(q)
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 176.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    filtered.take(25).forEach { ent ->
                        val selected = entityId.equals(ent.entityId, ignoreCase = true)
                        SelectableDeviceRow(
                            title = ent.friendlyName,
                            subtitle = "${ent.entityId} • ${ent.state}",
                            selected = selected,
                            onClick = { onSelectEntity(ent) },
                            testTag = "ha_entity_${ent.entityId}"
                        )
                    }
                }
            }

            OutlinedTextField(
                value = entityId,
                onValueChange = onEntityIdChange,
                label = { Text("Entity ID (climate, cover, lock, vacuum, media, light)") },
                placeholder = { Text("climate.living_room or cover.garage_door") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = inputColors,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ha_entity_id_input")
            )

            val domain = entityId.trim().lowercase().substringBefore('.', "")
            if (domain == "climate") {
                Text(
                    text = "Thermostat HVAC Mode",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("cool", "heat", "heat_cool", "auto", "off").forEach { hvac ->
                        FilterChip(
                            selected = climateMode.equals(hvac, ignoreCase = true),
                            onClick = { onClimateModeChange(hvac) },
                            label = { Text(hvac.uppercase(), style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("ha_climate_mode_$hvac")
                        )
                    }
                }
                if (!climateMode.equals("off", ignoreCase = true)) {
                    OutlinedTextField(
                        value = climateTemperature,
                        onValueChange = { onClimateTemperatureChange(it.filter { c -> c.isDigit() || c == '.' }.take(5)) },
                        label = { Text("Target Temperature (°F or °C, optional)") },
                        placeholder = { Text("70") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        shape = RoundedCornerShape(14.dp),
                        colors = inputColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ha_climate_temp_input")
                    )
                }
            } else if (domain !in setOf("scene", "script", "automation", "button")) {
                VariantPickerRow(
                    selected = variant,
                    allowNativeToggle = domain != "lock" && domain != "vacuum",
                    onSelect = onVariantChange
                )
            }
        }

        HomeAssistantMode.TAG_EVENT -> {
            EncryptedTokenField(
                value = tokenInput,
                onValueChange = onTokenInputChange,
                label = "Long-Lived Access Token",
                placeholder = if (hasSavedToken) "Saved encrypted (leave blank to keep)" else "Paste token from HA Profile → Security",
                hasSavedToken = hasSavedToken,
                onClearSavedToken = onClearSavedToken,
                testTag = "ha_tag_token_input"
            )
            OutlinedTextField(
                value = tagId,
                onValueChange = onTagIdChange,
                label = { Text("Home Assistant Tag ID") },
                placeholder = { Text("bedroom_nfc_tag") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = inputColors,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ha_tag_id_input")
            )
            InfoNoteSurface(
                "Fires Home Assistant's native 'tag_scanned' event directly over Wi-Fi or Nabu Casa—create any HA Automation with Trigger → Tag."
            )
        }

        HomeAssistantMode.WEBHOOK -> {
            OutlinedTextField(
                value = webhookId,
                onValueChange = onWebhookIdChange,
                label = { Text("State A Webhook ID") },
                placeholder = { Text("bedroom_light_off") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = inputColors,
                modifier = Modifier.fillMaxWidth()
            )
            if (enableTogglePair) {
                OutlinedTextField(
                    value = webhookId2,
                    onValueChange = onWebhookId2Change,
                    label = { Text("State B Webhook ID") },
                    placeholder = { Text("bedroom_light_on") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = inputColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        HomeAssistantMode.COMPANION_URL -> {
            OutlinedTextField(
                value = tagId,
                onValueChange = onTagIdChange,
                label = { Text("Home Assistant Tag ID") },
                placeholder = { Text("bedroom_nfc_tag") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = inputColors,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ha_companion_tag_id_input")
            )
            InfoNoteSurface(
                "Writes https://www.home-assistant.io/tag/<id>. In Studio, switch 'Works On' to Any Phone / iPhone so both iOS and Android Home Assistant Companion apps scan this sticker natively!"
            )
        }
    }
}

@Composable
internal fun AmazonAlexaConfigSection(
    mode: AlexaTriggerMode,
    onModeChange: (AlexaTriggerMode) -> Unit,
    vmTokenInput: String,
    onVmTokenInputChange: (String) -> Unit,
    hasSavedVmToken: Boolean,
    onClearSavedVmToken: () -> Unit,
    vmDeviceId: String,
    onVmDeviceIdChange: (String) -> Unit,
    vmDeviceId2: String,
    onVmDeviceId2Change: (String) -> Unit,
    vmAnnouncement: String,
    onVmAnnouncementChange: (String) -> Unit,
    triggerUrl: String,
    onTriggerUrlChange: (String) -> Unit,
    triggerUrl2: String,
    onTriggerUrl2Change: (String) -> Unit,
    enableTogglePair: Boolean
) {
    val inputColors = tapFlowInputColors()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        AlexaTriggerMode.entries.forEach { m ->
            FilterChip(
                selected = mode == m,
                onClick = { onModeChange(m) },
                label = { Text(m.label, style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("alexa_mode_${m.name.lowercase()}")
            )
        }
    }

    when (mode) {
        AlexaTriggerMode.VOICE_MONKEY -> {
            EncryptedTokenField(
                value = vmTokenInput,
                onValueChange = onVmTokenInputChange,
                label = "Voice Monkey API Token",
                placeholder = if (hasSavedVmToken) "Saved encrypted (leave blank to keep)" else "From console.voicemonkey.io → Settings",
                hasSavedToken = hasSavedVmToken,
                onClearSavedToken = onClearSavedVmToken,
                testTag = "alexa_vm_token_input"
            )
            OutlinedTextField(
                value = vmDeviceId,
                onValueChange = onVmDeviceIdChange,
                label = { Text("State A Monkey / Virtual Device ID") },
                placeholder = { Text("bedroom-routine") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = inputColors,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("alexa_vm_device_input")
            )
            if (enableTogglePair) {
                OutlinedTextField(
                    value = vmDeviceId2,
                    onValueChange = onVmDeviceId2Change,
                    label = { Text("State B Monkey Device ID (Optional Toggle)") },
                    placeholder = { Text("bedroom-lights-on") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = inputColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            OutlinedTextField(
                value = vmAnnouncement,
                onValueChange = onVmAnnouncementChange,
                label = { Text("Optional Echo Announcement (TTS)") },
                placeholder = { Text("Leave blank for silent Alexa Routine") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = inputColors,
                modifier = Modifier.fillMaxWidth()
            )
            InfoNoteSurface(
                "In the Alexa app, create a Routine with When This Happens → Smart Home → your Voice Monkey virtual device → Add Action (control any Alexa-linked light, plug, Ring, or Matter device)."
            )
        }

        AlexaTriggerMode.URL_TRIGGER -> {
            OutlinedTextField(
                value = triggerUrl,
                onValueChange = onTriggerUrlChange,
                label = { Text("Alexa Routine Trigger HTTPS URL (State A)") },
                placeholder = { Text("https://www.virtualsmarthome.xyz/url_routine_trigger/...") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = inputColors,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("alexa_trigger_url_input")
            )
            if (enableTogglePair) {
                OutlinedTextField(
                    value = triggerUrl2,
                    onValueChange = onTriggerUrl2Change,
                    label = { Text("State B Trigger HTTPS URL (Optional Toggle)") },
                    placeholder = { Text("https://...") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = inputColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            InfoNoteSurface(
                "Works with URL Routine Trigger (virtualsmarthome.xyz) or Voice Monkey GET trigger URLs. Also compatible with 'Works On → Any Phone / iPhone' mode!"
            )
        }

        AlexaTriggerMode.OPEN_APP -> {
            InfoNoteSurface(
                "Opens the Amazon Alexa Android app immediately when this NFC sticker is tapped—great for launching your Alexa Favorites dashboard."
            )
        }
    }
}

@Composable
internal fun SmartThingsConfigSection(
    tokenInput: String,
    onTokenInputChange: (String) -> Unit,
    hasSavedToken: Boolean,
    onClearSavedToken: () -> Unit,
    itemId: String,
    onItemIdChange: (String) -> Unit,
    isScene: Boolean,
    onIsSceneChange: (Boolean) -> Unit,
    variant: LightActionVariant,
    onVariantChange: (LightActionVariant) -> Unit,
    loadingItems: Boolean,
    discoveryError: String?,
    discoveredItems: List<SmartThingsItem>,
    onDiscoverItems: () -> Unit,
    onSelectItem: (SmartThingsItem) -> Unit
) {
    val inputColors = tapFlowInputColors()

    EncryptedTokenField(
        value = tokenInput,
        onValueChange = onTokenInputChange,
        label = "SmartThings Personal Access Token",
        placeholder = if (hasSavedToken) "Saved encrypted (leave blank to keep)" else "From account.smartthings.com/tokens",
        hasSavedToken = hasSavedToken,
        onClearSavedToken = onClearSavedToken,
        testTag = "smartthings_token_input"
    )

    FilledTonalButton(
        onClick = onDiscoverItems,
        enabled = !loadingItems && (tokenInput.isNotBlank() || hasSavedToken),
        shape = RoundedCornerShape(50),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("smartthings_load_items_button")
    ) {
        if (loadingItems) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Loading SmartThings...")
        } else {
            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Load Devices & Scenes")
        }
    }

    if (discoveryError != null) {
        DiscoveryErrorBanner(discoveryError)
    }

    if (discoveredItems.isNotEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 176.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            discoveredItems.take(25).forEach { item ->
                SelectableDeviceRow(
                    title = item.name,
                    subtitle = "${item.roomOrSubtitle} • ${item.id.take(12)}…",
                    selected = itemId.equals(item.id, ignoreCase = true),
                    onClick = { onSelectItem(item) },
                    testTag = "smartthings_item_${item.id.take(8)}"
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = !isScene,
            onClick = { onIsSceneChange(false) },
            label = { Text("Device (Switch / Light)", style = MaterialTheme.typography.labelSmall) },
            modifier = Modifier.weight(1f)
        )
        FilterChip(
            selected = isScene,
            onClick = { onIsSceneChange(true) },
            label = { Text("Scene / Routine", style = MaterialTheme.typography.labelSmall) },
            modifier = Modifier.weight(1f)
        )
    }

    OutlinedTextField(
        value = itemId,
        onValueChange = onItemIdChange,
        label = { Text(if (isScene) "SmartThings Scene ID" else "SmartThings Device ID") },
        placeholder = { Text("Tap 'Load Devices & Scenes' above or paste UUID") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = inputColors,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("smartthings_id_input")
    )

    if (!isScene) {
        VariantPickerRow(
            selected = variant,
            allowNativeToggle = true,
            onSelect = onVariantChange
        )
    }
}

@Composable
internal fun HubitatConfigSection(
    hubIp: String,
    onHubIpChange: (String) -> Unit,
    makerAppId: String,
    onMakerAppIdChange: (String) -> Unit,
    tokenInput: String,
    onTokenInputChange: (String) -> Unit,
    hasSavedToken: Boolean,
    onClearSavedToken: () -> Unit,
    deviceId: String,
    onDeviceIdChange: (String) -> Unit,
    variant: LightActionVariant,
    onVariantChange: (LightActionVariant) -> Unit,
    loadingDevices: Boolean,
    discoveryError: String?,
    discoveredDevices: List<HubitatDeviceItem>,
    onDiscoverDevices: () -> Unit,
    onSelectDevice: (HubitatDeviceItem) -> Unit
) {
    val inputColors = tapFlowInputColors()

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = hubIp,
            onValueChange = onHubIpChange,
            label = { Text("Hubitat Local IP") },
            placeholder = { Text("192.168.1.40") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = inputColors,
            modifier = Modifier
                .weight(1.4f)
                .testTag("hubitat_ip_input")
        )
        OutlinedTextField(
            value = makerAppId,
            onValueChange = { onMakerAppIdChange(it.filter { ch -> ch.isDigit() }) },
            label = { Text("App ID") },
            placeholder = { Text("12") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = inputColors,
            modifier = Modifier
                .weight(0.6f)
                .testTag("hubitat_app_id_input")
        )
    }

    EncryptedTokenField(
        value = tokenInput,
        onValueChange = onTokenInputChange,
        label = "Maker API Access Token",
        placeholder = if (hasSavedToken) "Saved encrypted (leave blank to keep)" else "Paste access_token from Maker API app",
        hasSavedToken = hasSavedToken,
        onClearSavedToken = onClearSavedToken,
        testTag = "hubitat_token_input"
    )

    FilledTonalButton(
        onClick = onDiscoverDevices,
        enabled = !loadingDevices && hubIp.isNotBlank() && makerAppId.isNotBlank() && (tokenInput.isNotBlank() || hasSavedToken),
        shape = RoundedCornerShape(50),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hubitat_load_devices_button")
    ) {
        if (loadingDevices) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Loading Hubitat Devices...")
        } else {
            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Load Hubitat Devices")
        }
    }

    if (discoveryError != null) {
        DiscoveryErrorBanner(discoveryError)
    }

    if (discoveredDevices.isNotEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 160.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            discoveredDevices.take(25).forEach { dev ->
                SelectableDeviceRow(
                    title = dev.label,
                    subtitle = "Device #${dev.id} • ${dev.type}",
                    selected = deviceId == dev.id,
                    onClick = { onSelectDevice(dev) },
                    testTag = "hubitat_device_${dev.id}"
                )
            }
        }
    }

    OutlinedTextField(
        value = deviceId,
        onValueChange = { onDeviceIdChange(it.filter { ch -> ch.isDigit() }) },
        label = { Text("Hubitat Device ID (#)") },
        placeholder = { Text("42") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = inputColors,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hubitat_device_id_input")
    )

    VariantPickerRow(
        selected = variant,
        allowNativeToggle = true,
        onSelect = onVariantChange
    )
}

@Composable
internal fun OpenHabConfigSection(
    hostAndPort: String,
    onHostAndPortChange: (String) -> Unit,
    itemName: String,
    onItemNameChange: (String) -> Unit,
    variant: LightActionVariant,
    onVariantChange: (LightActionVariant) -> Unit
) {
    val inputColors = tapFlowInputColors()

    OutlinedTextField(
        value = hostAndPort,
        onValueChange = onHostAndPortChange,
        label = { Text("openHAB Local IP & Port") },
        placeholder = { Text("192.168.1.30:8080") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = inputColors,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("openhab_host_input")
    )
    OutlinedTextField(
        value = itemName,
        onValueChange = onItemNameChange,
        label = { Text("openHAB Item Name") },
        placeholder = { Text("Bedroom_Light") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = inputColors,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("openhab_item_input")
    )
    VariantPickerRow(
        selected = variant,
        allowNativeToggle = true,
        onSelect = onVariantChange
    )
}

@Composable
internal fun EncryptedTokenField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    hasSavedToken: Boolean,
    onClearSavedToken: () -> Unit,
    testTag: String
) {
    val inputColors = tapFlowInputColors()
    var reveal by remember { mutableStateOf(false) }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            autoCorrectEnabled = false
        ),
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (hasSavedToken && value.isEmpty()) {
                    IconButton(onClick = onClearSavedToken) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Clear saved token",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(onClick = { reveal = !reveal }) {
                    Icon(
                        imageVector = if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (reveal) "Hide token" else "Show token",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        },
        shape = RoundedCornerShape(14.dp),
        colors = inputColors,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(horizontal = 4.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = null,
            tint = if (hasSavedToken) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = if (hasSavedToken) {
                "Token encrypted in Android Keystore — never written onto NFC stickers"
            } else {
                "Encrypted on-device in Android Keystore — never written to NFC stickers"
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (hasSavedToken) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun SelectableDeviceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.08f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun DiscoveryErrorBanner(message: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(10.dp)
        )
    }
}

@Composable
internal fun InfoNoteSurface(text: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(10.dp)
        )
    }
}

@Composable
internal fun VariantPickerRow(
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
