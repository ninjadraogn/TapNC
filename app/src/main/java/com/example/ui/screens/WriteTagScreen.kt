package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DevicesOther
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FactCheck
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Http
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import com.example.automation.BuiltPresetPair
import com.example.automation.SavedSmartDevice
import com.example.automation.SmartLightPlatform
import com.example.automation.TagBehaviorMode
import com.example.data.ActionType
import com.example.data.RoutineActionData
import com.example.nfc.NfcTagProfile
import com.example.nfc.RoutineSchemaValidator
import com.example.nfc.SchemaValidationStatus
import com.example.nfc.TagCompatibilityMode
import com.example.nfc.TagLockMode
import com.example.ui.WriterDraftState
import com.example.ui.components.ConsoleCard
import com.example.ui.components.HelpInfoButton
import com.example.ui.components.Ntag215CapacityMeter
import com.example.ui.components.SegmentedPillRow
import com.example.ui.components.tapFlowInputColors
import com.example.ui.theme.AmbientViolet
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun WriteTagScreen(
    state: WriterDraftState,
    isLocalMode: Boolean = false,
    proToolsEnabled: Boolean = false,
    onSetProToolsEnabled: (Boolean) -> Unit = {},
    aiProviderLabel: String = "Built-in Gemini",
    onOpenAiSettings: () -> Unit = {},
    onUpdateMeta: (name: String?, room: String?, description: String?) -> Unit,
    onAddAction: (RoutineActionData, Boolean) -> Unit,
    onRemoveAction: (Int, Boolean) -> Unit,
    onMoveAction: (index: Int, delta: Int, isSecondary: Boolean) -> Unit = { _, _, _ -> },
    savedDevices: List<SavedSmartDevice> = emptyList(),
    presetInitialDevice: SavedSmartDevice? = null,
    onClearPresetInitialDevice: () -> Unit = {},
    onDeviceSaved: (name: String, platform: SmartLightPlatform, hostOrEntity: String, model: String) -> Unit = { _, _, _, _ -> },
    onOpenSavedDevices: () -> Unit = {},
    onSetBehaviorMode: (TagBehaviorMode) -> Unit,
    onSetScheduleWindow: (Int, Int) -> Unit,
    onApplySmartLightPreset: (BuiltPresetPair, Boolean, Boolean) -> Unit,
    onTestAction: suspend (RoutineActionData) -> com.example.automation.StepExecutionResult,
    onSetRawMode: (Boolean) -> Unit,
    onUpdateRawJson: (String) -> Unit,
    onSetCompatibilityMode: (TagCompatibilityMode) -> Unit,
    onSetTargetTagProfile: (NfcTagProfile) -> Unit,
    onSetIncludeAar: (Boolean) -> Unit,
    onSetLockMode: (TagLockMode) -> Unit,
    onConfirmPermanentLock: (Boolean) -> Unit,
    onUpdatePasswords: (newPwd: String?, unlockPwd: String?) -> Unit,
    onGenerateWithAi: (String) -> Unit,
    onOptimizeLowLatency: () -> Unit,
    onOpenSchemaValidator: (String) -> Unit = {},
    onSaveRoutineToCloud: () -> Unit,
    onArmWriteToTag: () -> Unit,
    onArmBatchClone: () -> Unit
) {
    var aiPrompt by remember { mutableStateOf("") }
    var showAiStudio by remember { mutableStateOf(false) }
    var showSecurityPanel by remember { mutableStateOf(false) }
    var addActionTargetSecondary by remember { mutableStateOf<Boolean?>(null) }
    var addActionInitialType by remember { mutableStateOf(ActionType.WEBHOOK) }
    var showSmartLightPresets by remember { mutableStateOf(false) }

    LaunchedEffect(presetInitialDevice?.id) {
        if (presetInitialDevice != null) {
            showSmartLightPresets = true
        }
    }

    val inputColors = tapFlowInputColors()

    addActionTargetSecondary?.let { isSecondary ->
        AddActionStepDialog(
            initialType = addActionInitialType,
            onDismiss = { addActionTargetSecondary = null },
            onAdd = { action ->
                onAddAction(action, isSecondary)
                addActionTargetSecondary = null
            }
        )
    }

    val hasExistingRealActions = remember(state.actions) {
        state.actions.any { act ->
            val t = act.target.trim().lowercase()
            t.startsWith("kasa://") || t.startsWith("tapo://") || t.startsWith("ha://") ||
                t.startsWith("alexa://") || t.startsWith("st://") || t.startsWith("hubitat://") ||
                t.startsWith("openhab://") || t.startsWith("roku://") || t.startsWith("sonos://") ||
                t.startsWith("wol://") || t.startsWith("switchbot://") || t.startsWith("esphome://") ||
                ((t.startsWith("http://") || t.startsWith("https://")) &&
                    !t.contains("homeassistant.local") &&
                    !t.contains("ha.local") &&
                    !t.contains("your_ifttt_key"))
        }
    }

    if (showSmartLightPresets) {
        SmartLightPresetDialog(
            hasExistingRealActions = hasExistingRealActions,
            savedDevices = savedDevices,
            initialDevice = presetInitialDevice,
            onDeviceSaved = onDeviceSaved,
            onDismiss = {
                showSmartLightPresets = false
                onClearPresetInitialDevice()
            },
            onTestAction = onTestAction,
            onApplyPreset = { pair, enableToggle, append ->
                onApplySmartLightPreset(pair, enableToggle, append)
                showSmartLightPresets = false
                onClearPresetInitialDevice()
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("write_tag_screen"),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 0. Guided Simple vs Pro Tools Switcher
        item {
            SegmentedPillRow(
                items = listOf(false, true),
                selected = proToolsEnabled,
                onSelect = onSetProToolsEnabled,
                label = { isPro -> if (isPro) "Pro Tools" else "Simple Mode" },
                icon = { isPro -> if (isPro) Icons.Rounded.Code else Icons.Rounded.AutoAwesome },
                testTagPrefix = "studio_complexity"
            )
        }

        // 1. Sleek Compact Tag Storage Gauge (+ Pro Target Tag Chip Selector)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Ntag215CapacityMeter(validation = state.validation)
                if (proToolsEnabled) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(NfcTagProfile.entries, key = { it.name }) { profile ->
                            val selected = state.targetTagProfile == profile
                            FilterChip(
                                selected = selected,
                                onClick = { onSetTargetTagProfile(profile) },
                                label = {
                                    Text(
                                        text = profile.shortLabel,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                modifier = Modifier.testTag("tag_profile_chip_${profile.name.lowercase()}")
                            )
                        }
                    }
                    if (state.targetTagProfile == NfcTagProfile.NTAG213) {
                        Text(
                            text = "NTAG213 compact mode: AAR disabled to save ~46B so 1-action routines fit inside 144 bytes.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                }
            }
        }

        // 2. Quick-Start Studio Action Tiles (Smart Lights Wizard + Collapsible Gemini AI)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Smart Light Presets Tile (Warm Amber Accent)
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .weight(1f)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable { showSmartLightPresets = true }
                        .testTag("open_smart_light_presets_button")
                ) {
                    Row(
                        modifier = Modifier
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.20f),
                                        MaterialTheme.colorScheme.surfaceContainer
                                    )
                                )
                            )
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lightbulb,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Device Presets",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Lights, TV, Audio, Locks…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Gemini AI Builder Tile (Aurora Cyan-Violet Accent)
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = Color.Transparent,
                    border = BorderStroke(
                        1.dp,
                        if (showAiStudio) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                        else AmbientViolet.copy(alpha = 0.4f)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable { showAiStudio = !showAiStudio }
                        .testTag("toggle_ai_studio_button")
                ) {
                    Row(
                        modifier = Modifier
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        AmbientViolet.copy(alpha = 0.22f),
                                        MaterialTheme.colorScheme.surfaceContainer
                                    )
                                )
                            )
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(AmbientViolet.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = AmbientViolet,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "AI Builder",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (showAiStudio) "Tap to hide" else "Describe a tag",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // 2b. Saved Devices Hub quick strip
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .clickable { onOpenSavedDevices() }
                    .testTag("studio_open_saved_devices_button")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DevicesOther,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "My Saved Devices (${savedDevices.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (savedDevices.isEmpty()) {
                                    "Reuse scanned lights, TVs & speakers + Wi-Fi health checks"
                                } else {
                                    "Tap to ping online status, refresh IPs, or pick for this scene"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Open",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }

        // Collapsible Gemini AI Prompt Studio
        item {
            AnimatedVisibility(visible = showAiStudio || state.aiBusy || !state.aiStatusMessage.isNullOrBlank() || !state.aiErrorMessage.isNullOrBlank()) {
                ConsoleCard(
                    borderColor = AmbientViolet.copy(alpha = 0.45f),
                    accentGlow = AmbientViolet
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Generate with $aiProviderLabel",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        TextButton(
                            onClick = onOpenAiSettings,
                            modifier = Modifier.testTag("writer_switch_ai_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = "Change AI provider",
                                tint = AmbientViolet,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Switch AI", color = AmbientViolet, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = aiPrompt,
                        onValueChange = { aiPrompt = it },
                        placeholder = { Text("e.g. Nightstand tag to toggle bedroom lamp & mute phone") },
                        shape = RoundedCornerShape(14.dp),
                        colors = inputColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_routine_prompt_input"),
                        maxLines = 2
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onGenerateWithAi(aiPrompt) },
                            enabled = !state.aiBusy && aiPrompt.isNotBlank(),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_generate_routine_button")
                        ) {
                            if (state.aiBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            } else {
                                Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                            }
                            Text("Generate")
                        }
                        FilledTonalButton(
                            onClick = onOptimizeLowLatency,
                            enabled = !state.aiBusy && state.rawJsonText.isNotBlank(),
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_optimize_json_button")
                        ) {
                            Icon(Icons.Rounded.Compress, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Compact JSON")
                        }
                    }

                    if (!state.aiStatusMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = state.aiStatusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    if (!state.aiErrorMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = state.aiErrorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        // 3. Sleek Segmented Mode Switcher: Visual Builder vs JSON Code + Live Schema Validator Strip (Pro Tools)
        if (proToolsEnabled) {
        item {
            val activeJsonForSchema = if (state.rawJsonMode) state.rawJsonText else state.validation.minifiedJson
            val quickSchema = remember(activeJsonForSchema, state.targetTagProfile, state.includeAar) {
                RoutineSchemaValidator.validate(
                    rawJson = activeJsonForSchema,
                    targetTagProfile = state.targetTagProfile,
                    includeAar = state.includeAar
                )
            }
            val (schemaTint, schemaIcon, schemaHeadline) = when (quickSchema.status) {
                SchemaValidationStatus.VALID -> Triple(
                    MaterialTheme.colorScheme.secondary,
                    Icons.Rounded.CheckCircle,
                    "Schema Valid • ${quickSchema.detectedPlatforms.take(2).joinToString(", ").ifBlank { "TapNC v1" }}"
                )
                SchemaValidationStatus.VALID_WITH_WARNINGS -> Triple(
                    MaterialTheme.colorScheme.tertiary,
                    Icons.Rounded.WarningAmber,
                    "${quickSchema.warningCount} Schema Warning${if (quickSchema.warningCount == 1) "" else "s"}"
                )
                SchemaValidationStatus.INVALID -> Triple(
                    MaterialTheme.colorScheme.error,
                    Icons.Rounded.ErrorOutline,
                    "${quickSchema.errorCount} Schema Error${if (quickSchema.errorCount == 1) "" else "s"}"
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SegmentedPillRow(
                    items = listOf(false, true),
                    selected = state.rawJsonMode,
                    onSelect = onSetRawMode,
                    label = { isRaw -> if (isRaw) "JSON Code" else "Visual Builder" },
                    icon = { isRaw -> if (isRaw) Icons.Rounded.Code else Icons.Rounded.Tune },
                    testTagPrefix = "writer_mode"
                )
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, schemaTint.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .clickable { onOpenSchemaValidator(activeJsonForSchema) }
                        .testTag("studio_open_schema_validator_button")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = schemaIcon,
                                contentDescription = null,
                                tint = schemaTint,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = schemaHeadline,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Inspect Google Home, webhook & smart-platform spec checks",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.FactCheck,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Validate",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
        }

        // 4. Clean Tag Identity Card
        item {
            ConsoleCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Tag Details",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HelpInfoButton(
                        title = "Tag Details & Storage Meter",
                        body = "Name and room label this routine on your tag and in the Home tab. The gauge at the top shows how much of your NTAG215 sticker's 504-byte memory is used—keep it green to write cleanly.",
                        testTag = "help_tag_details"
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = state.routineName,
                        onValueChange = { onUpdateMeta(it, null, null) },
                        label = { Text("Scene Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = inputColors,
                        modifier = Modifier
                            .weight(1.3f)
                            .testTag("routine_name_input")
                    )
                    OutlinedTextField(
                        value = state.room,
                        onValueChange = { onUpdateMeta(null, it, null) },
                        label = { Text("Room") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = inputColors,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("routine_room_input")
                    )
                }
            }
        }

        // 4b. Works On (Other Phones / Multi-Phone Compatibility — Pro Tools)
        if (proToolsEnabled) {
        item {
            ConsoleCard(
                borderColor = if (state.compatibilityMode == TagCompatibilityMode.UNIVERSAL_WEB_LINK) {
                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
                } else {
                    Color.Transparent
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Works On (Other Phones)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HelpInfoButton(
                        title = "Making Tags Work on Other Phones",
                        body = "• Android (TapNC): Pins TapNC to the tag so other Android phones automatically open TapNC (or Play Store to install it) and run the tag right away in Guest Mode—no Google sign-in required. Required for direct Kasa KL125 / Tapo L535 Wi-Fi bulbs, multi-light tags, and Toggle scenes.\n\n• Any Phone / iPhone (No App): Writes a standard NFC web link so ANY iPhone or Android triggers the light with ZERO apps installed. Works with IFTTT Webhooks (connect IFTTT to Kasa, Tapo, or Aqara) or Shelly GET URLs.",
                        testTag = "help_phone_compatibility"
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                SegmentedPillRow(
                    items = TagCompatibilityMode.entries,
                    selected = state.compatibilityMode,
                    onSelect = onSetCompatibilityMode,
                    label = { mode ->
                        when (mode) {
                            TagCompatibilityMode.TAPFLOW_ANDROID -> "Android (TapNC)"
                            TagCompatibilityMode.UNIVERSAL_WEB_LINK -> "Any Phone / iPhone"
                        }
                    },
                    icon = { mode ->
                        when (mode) {
                            TagCompatibilityMode.TAPFLOW_ANDROID -> Icons.Rounded.Smartphone
                            TagCompatibilityMode.UNIVERSAL_WEB_LINK -> Icons.Rounded.Public
                        }
                    },
                    testTagPrefix = "compatibility_mode"
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (state.compatibilityMode == TagCompatibilityMode.TAPFLOW_ANDROID) {
                    Text(
                        text = "Auto-pins TapNC on the sticker so other Android phones open TapNC & run Kasa/Tapo lights in Guest Mode (no sign-in required).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    if (!state.universalUriIssue.isNullOrBlank()) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("universal_uri_guidance_banner")
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = state.universalUriIssue,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                FilledTonalButton(
                                    onClick = { showSmartLightPresets = true },
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("universal_open_wizard_button")
                                ) {
                                    Icon(Icons.Rounded.Lightbulb, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Open Smart Home Wizard (HA / Alexa / IFTTT)")
                                }
                            }
                        }
                    } else if (!state.universalUriCandidate.isNullOrBlank()) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "Ready for ANY iPhone & Android — Zero App Needed",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = com.example.diagnostics.DebugLogStore.redactSensitiveData(state.universalUriCandidate),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
        }

        // 5. Visual Builder OR Custom JSON Editor (Simple mode always stays in Visual Builder)
        if (!state.rawJsonMode || !proToolsEnabled) {
            // Horizontal 3-Way Behavior Selector (Single / Toggle / Schedule)
            item {
                ConsoleCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Tap Behavior",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        HelpInfoButton(
                            title = "Tap Behavior Modes",
                            body = "• Single: Every tap runs the same steps (great for native Kasa/Tapo Toggle actions!).\n• Toggle: 1st tap runs State A (e.g. Off), 2nd tap runs State B (e.g. On).\n• Schedule: Runs Night steps during your chosen evening hours and Day steps during daytime.",
                            testTag = "help_tap_behavior"
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    SegmentedPillRow(
                        items = TagBehaviorMode.entries,
                        selected = state.behaviorMode,
                        onSelect = onSetBehaviorMode,
                        label = { mode ->
                            when (mode) {
                                TagBehaviorMode.STANDARD -> "Single"
                                TagBehaviorMode.TOGGLE -> "Toggle"
                                TagBehaviorMode.TIME_OF_DAY -> "Schedule"
                            }
                        },
                        icon = { mode ->
                            when (mode) {
                                TagBehaviorMode.STANDARD -> Icons.Rounded.Bolt
                                TagBehaviorMode.TOGGLE -> Icons.Rounded.SwapHoriz
                                TagBehaviorMode.TIME_OF_DAY -> Icons.Rounded.Schedule
                            }
                        },
                        testTagPrefix = "behavior_mode"
                    )
                    AnimatedVisibility(visible = state.behaviorMode == TagBehaviorMode.TIME_OF_DAY) {
                        Column {
                            Spacer(modifier = Modifier.height(12.dp))
                            HourWindowStepperRow(
                                startHour = state.scheduleStartHour,
                                endHour = state.scheduleEndHour,
                                onChange = onSetScheduleWindow
                            )
                        }
                    }
                }
            }

            // Primary Steps Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val primaryTitle = when (state.behaviorMode) {
                        TagBehaviorMode.STANDARD -> "Actions (${state.actions.size})"
                        TagBehaviorMode.TOGGLE -> "1st Tap — State A (${state.actions.size})"
                        TagBehaviorMode.TIME_OF_DAY -> "Active %02d:00–%02d:00 (${state.actions.size})".format(
                            state.scheduleStartHour, state.scheduleEndHour
                        )
                    }
                    Text(
                        text = primaryTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalButton(
                            onClick = {
                                addActionInitialType = ActionType.WAIT_DELAY
                                addActionTargetSecondary = false
                            },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                                contentColor = MaterialTheme.colorScheme.secondary
                            ),
                            modifier = Modifier.testTag("add_wait_delay_button")
                        ) {
                            Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Wait")
                        }
                        FilledTonalButton(
                            onClick = {
                                addActionInitialType = ActionType.WEBHOOK
                                addActionTargetSecondary = false
                            },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier.testTag("add_action_step_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Add Step")
                        }
                    }
                }
            }

            itemsIndexed(state.actions) { index, action ->
                ActionStepRowCard(
                    index = index,
                    totalCount = state.actions.size,
                    action = action,
                    testTagPrefix = "remove_step",
                    onMoveUp = { onMoveAction(index, -1, false) },
                    onMoveDown = { onMoveAction(index, 1, false) },
                    onRemove = { onRemoveAction(index, false) }
                )
            }

            // Secondary Steps (State B / Outside Schedule)
            if (state.behaviorMode != TagBehaviorMode.STANDARD) {
                item {
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (state.behaviorMode == TagBehaviorMode.TOGGLE) {
                                "2nd Tap — State B (${state.secondaryActions.size})"
                            } else {
                                "Outside Window (${state.secondaryActions.size})"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        FilledTonalButton(
                            onClick = {
                                addActionInitialType = ActionType.WEBHOOK
                                addActionTargetSecondary = true
                            },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.secondary
                            ),
                            modifier = Modifier.testTag("add_secondary_action_step_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Add Step B")
                        }
                    }
                }

                if (state.secondaryActions.isEmpty()) {
                    item {
                        ConsoleCard {
                            Text(
                                text = "Add a Step B (or use Device Presets with Toggle Pair enabled) so alternating taps switch On ↔ Off.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    itemsIndexed(state.secondaryActions) { index, action ->
                        ActionStepRowCard(
                            index = index,
                            totalCount = state.secondaryActions.size,
                            action = action,
                            testTagPrefix = "remove_secondary_step",
                            onMoveUp = { onMoveAction(index, -1, true) },
                            onMoveDown = { onMoveAction(index, 1, true) },
                            onRemove = { onRemoveAction(index, true) }
                        )
                    }
                }
            }
        } else {
            item {
                ConsoleCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Custom Tag JSON",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        TextButton(
                            onClick = { onOpenSchemaValidator(state.rawJsonText) },
                            modifier = Modifier.testTag("raw_json_open_schema_validator_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FactCheck,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Check Schema")
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = state.rawJsonText,
                        onValueChange = onUpdateRawJson,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        shape = RoundedCornerShape(14.dp),
                        colors = inputColors,
                        minLines = 5,
                        maxLines = 10,
                        isError = !state.validation.validJson || !state.validation.withinCapacity,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("raw_json_editor_input")
                    )
                }
            }
        }

        // 6. Collapsible Hardware Lock & Security Drawer (Pro Tools, or visible if a lock is already selected)
        if (proToolsEnabled || state.lockMode != TagLockMode.NONE) {
        item {
            val securitySummary = buildString {
                append(
                    when (state.lockMode) {
                        TagLockMode.NONE -> "Writable"
                        TagLockMode.PASSWORD_PROTECT -> "Password Protected"
                        TagLockMode.PERMANENT_READ_ONLY -> "Permanent Lock"
                    }
                )
                if (state.includeAar) append(" • App Pin")
            }

            ConsoleCard(
                borderColor = when (state.lockMode) {
                    TagLockMode.PERMANENT_READ_ONLY -> MaterialTheme.colorScheme.error.copy(alpha = 0.65f)
                    TagLockMode.PASSWORD_PROTECT -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)
                    TagLockMode.NONE -> Color.Transparent
                }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showSecurityPanel = !showSecurityPanel }
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Tag Lock & Options",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = securitySummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HelpInfoButton(
                            title = "Tag Lock & Options",
                            body = "• Unlocked: Tag can be rewritten anytime (recommended while testing).\n• Password: Sets a 4-character NTAG215 password so nobody can overwrite your tag without it.\n• Read-Only: Permanently locks the tag forever (cannot be undone).\n• Pin TapNC App Record: Forces Android to always open TapNC when tapped (+49 bytes).",
                            testTag = "help_tag_lock_options"
                        )
                        Icon(
                            imageVector = if (showSecurityPanel) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = "Expand lock options",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                AnimatedVisibility(visible = showSecurityPanel || state.lockMode != TagLockMode.NONE) {
                    Column {
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Pin TapNC App Record",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Always open TapNC on tap (+49B)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = state.includeAar,
                                onCheckedChange = onSetIncludeAar,
                                modifier = Modifier.testTag("include_aar_switch")
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        SegmentedPillRow(
                            items = TagLockMode.entries,
                            selected = state.lockMode,
                            onSelect = onSetLockMode,
                            label = { mode ->
                                when (mode) {
                                    TagLockMode.NONE -> "Unlocked"
                                    TagLockMode.PASSWORD_PROTECT -> "Password"
                                    TagLockMode.PERMANENT_READ_ONLY -> "Read-Only"
                                }
                            },
                            testTagPrefix = "lock_mode"
                        )

                        if (state.lockMode == TagLockMode.PASSWORD_PROTECT) {
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = state.newPassword,
                                onValueChange = { onUpdatePasswords(it, null) },
                                label = { Text("4-Char NTAG215 Password") },
                                placeholder = { Text("e.g. 4920") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = inputColors,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("new_password_input")
                            )
                        }

                        if (state.lockMode == TagLockMode.PERMANENT_READ_ONLY) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f))
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Rounded.WarningAmber,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Permanent Hardware Lock",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Once fused read-only, this tag can never be erased or rewritten again.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = state.permanentLockConfirmed,
                                            onCheckedChange = onConfirmPermanentLock,
                                            colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.error),
                                            modifier = Modifier.testTag("confirm_permanent_lock_checkbox")
                                        )
                                        Text(
                                            text = "I understand this lock is irreversible.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = state.unlockPassword,
                            onValueChange = { onUpdatePasswords(null, it) },
                            label = { Text("Existing Tag Password (Optional)") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = inputColors,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("unlock_password_input")
                        )
                    }
                }
            }
        }
        }

        // 7. Prominent Primary CTA Cluster
        item {
            val canArmWrite = state.validation.canWrite &&
                (state.lockMode != TagLockMode.PERMANENT_READ_ONLY || state.permanentLockConfirmed)

            Button(
                onClick = onArmWriteToTag,
                enabled = canArmWrite,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.lockMode == TagLockMode.PERMANENT_READ_ONLY) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    contentColor = if (state.lockMode == TagLockMode.PERMANENT_READ_ONLY) {
                        MaterialTheme.colorScheme.onError
                    } else {
                        MaterialTheme.colorScheme.onPrimary
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("arm_write_ntag215_button")
            ) {
                Icon(Icons.Rounded.Nfc, contentDescription = null, modifier = Modifier.size(21.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        state.lockMode == TagLockMode.PERMANENT_READ_ONLY -> "Write & Permanently Lock"
                        state.compatibilityMode == TagCompatibilityMode.UNIVERSAL_WEB_LINK -> "Tap to Write Universal Link"
                        else -> "Tap to Write NTAG215"
                    },
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = onSaveRoutineToCloud,
                    enabled = state.validation.validJson,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("save_routine_cloud_button")
                ) {
                    Icon(
                        imageVector = if (isLocalMode) Icons.Rounded.Save else Icons.Rounded.CloudUpload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isLocalMode) "Save Local" else "Save Cloud")
                }

                if (proToolsEnabled) {
                    FilledTonalButton(
                        onClick = onArmBatchClone,
                        enabled = state.validation.canWrite,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                            contentColor = MaterialTheme.colorScheme.secondary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("arm_batch_clone_writer_button")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Batch Clone")
                    }
                }

                HelpInfoButton(
                    title = "Write, Save & Batch Clone",
                    body = "• Tap to Write NTAG215: Arms NFC write mode—hold your phone against one NTAG215 sticker to program it.\n• Save ${if (isLocalMode) "Local" else "Cloud"}: Saves this scene ${if (isLocalMode) "privately on this device" else "to your Google account"} so you can run it from Home or rewrite tags later.\n• Batch Clone: Keeps write mode open so you can tap multiple blank stickers in a row with the same scene.",
                    testTag = "help_write_actions"
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ActionStepRowCard(
    index: Int,
    totalCount: Int = 1,
    action: RoutineActionData,
    testTagPrefix: String,
    onMoveUp: () -> Unit = {},
    onMoveDown: () -> Unit = {},
    onRemove: () -> Unit
) {
    val type = action.actionType()
    val (accent, icon) = when (type) {
        ActionType.WEBHOOK -> MaterialTheme.colorScheme.tertiary to Icons.Rounded.Http
        ActionType.GOOGLE_HOME -> MaterialTheme.colorScheme.primary to Icons.Rounded.Home
        ActionType.WAIT_DELAY -> MaterialTheme.colorScheme.secondary to Icons.Rounded.Schedule
        else -> MaterialTheme.colorScheme.secondary to Icons.Rounded.Smartphone
    }

    ConsoleCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = action.label.ifBlank { type.displayLabel },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val stepSubtitle = when {
                    type == ActionType.WAIT_DELAY -> "Pause ${action.valueInt.coerceIn(1L, 300L)}s before next step"
                    action.target.isNotBlank() -> action.target
                    else -> "${type.displayLabel} • ${action.valueInt}"
                }
                Text(
                    text = stepSubtitle,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (totalCount > 1) {
                IconButton(
                    onClick = onMoveUp,
                    enabled = index > 0,
                    modifier = Modifier.testTag("${testTagPrefix}_up_$index")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowUpward,
                        contentDescription = "Move step ${index + 1} up",
                        tint = if (index > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onMoveDown,
                    enabled = index < totalCount - 1,
                    modifier = Modifier.testTag("${testTagPrefix}_down_$index")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowDownward,
                        contentDescription = "Move step ${index + 1} down",
                        tint = if (index < totalCount - 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.testTag("${testTagPrefix}_$index")
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Remove action step",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun AddActionStepDialog(
    initialType: ActionType = ActionType.WEBHOOK,
    onDismiss: () -> Unit,
    onAdd: (RoutineActionData) -> Unit
) {
    var selectedType by remember { mutableStateOf(initialType) }
    var label by remember {
        mutableStateOf(
            if (initialType == ActionType.WAIT_DELAY) "Wait 5s" else "Smart Light Webhook"
        )
    }
    var target by remember {
        mutableStateOf(
            if (initialType == ActionType.WAIT_DELAY) "" else "https://homeassistant.local:8123/api/webhook/tapnc"
        )
    }
    var method by remember { mutableStateOf("POST") }
    var payload by remember { mutableStateOf("{\"trigger\":\"nfc\"}") }
    var valueText by remember { mutableStateOf(if (initialType == ActionType.WAIT_DELAY) "5" else "50") }
    val inputColors = tapFlowInputColors()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text(if (selectedType == ActionType.WAIT_DELAY) "Add Wait Delay" else "Add Automation Step") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        ActionType.WEBHOOK,
                        ActionType.WAIT_DELAY,
                        ActionType.GOOGLE_HOME,
                        ActionType.DEVICE_VOLUME,
                        ActionType.DEVICE_DND,
                        ActionType.DEVICE_SETTINGS,
                        ActionType.DEVICE_TIMER,
                        ActionType.DEVICE_APP
                    ).chunked(2).forEach { rowItems ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowItems.forEach { type ->
                                FilterChip(
                                    selected = selectedType == type,
                                    onClick = {
                                        selectedType = type
                                        when (type) {
                                            ActionType.GOOGLE_HOME -> {
                                                label = "Open Google Home"
                                                target = "googlehome://app"
                                            }
                                            ActionType.WEBHOOK -> {
                                                label = "Smart Webhook"
                                                target = "https://homeassistant.local:8123/api/webhook/tapnc"
                                            }
                                            ActionType.WAIT_DELAY -> {
                                                label = "Wait 5s"
                                                target = ""
                                                valueText = "5"
                                            }
                                            ActionType.DEVICE_VOLUME -> {
                                                label = "Media Volume"
                                                target = "media"
                                                valueText = "30"
                                            }
                                            ActionType.DEVICE_DND -> {
                                                label = "Enable DND"
                                                target = "priority"
                                                valueText = "1"
                                            }
                                            ActionType.DEVICE_SETTINGS -> {
                                                label = "Wi-Fi Panel"
                                                target = "wifi"
                                            }
                                            ActionType.DEVICE_TIMER -> {
                                                label = "Quick Timer"
                                                target = "timer"
                                                valueText = "300"
                                            }
                                            ActionType.DEVICE_APP -> {
                                                label = "Launch App"
                                                target = "com.google.android.apps.chromecast.app"
                                            }
                                        }
                                    },
                                    label = {
                                        Text(
                                            if (type == ActionType.WAIT_DELAY) "WAIT" else type.shortCode.uppercase(),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                if (selectedType == ActionType.GOOGLE_HOME) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = target == "googlehome://app",
                            onClick = {
                                label = "Open Google Home"
                                target = "googlehome://app"
                            },
                            label = { Text("Home App", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = target == "assistant://voice",
                            onClick = {
                                label = "Voice Command"
                                target = "assistant://voice"
                            },
                            label = { Text("Voice Prompt", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        text = "Tip: For silent 1-tap smart home control with no screen tap, use Device Presets or WH (Webhook).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Step Label") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = inputColors,
                    modifier = Modifier.fillMaxWidth()
                )

                if (selectedType in listOf(ActionType.GOOGLE_HOME, ActionType.WEBHOOK, ActionType.DEVICE_APP, ActionType.DEVICE_SETTINGS)) {
                    OutlinedTextField(
                        value = target,
                        onValueChange = { target = it },
                        label = {
                            Text(
                                when (selectedType) {
                                    ActionType.GOOGLE_HOME -> "Google Home / Assistant Target"
                                    ActionType.WEBHOOK -> "Webhook URL (https://...)"
                                    ActionType.DEVICE_APP -> "Android Package Name"
                                    else -> "Panel (wifi / bluetooth / nfc)"
                                }
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = inputColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (selectedType == ActionType.WEBHOOK) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = method,
                            onValueChange = { method = it.uppercase() },
                            label = { Text("Method") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = inputColors,
                            modifier = Modifier.weight(0.6f)
                        )
                        OutlinedTextField(
                            value = payload,
                            onValueChange = { payload = it },
                            label = { Text("JSON Body") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = inputColors,
                            modifier = Modifier.weight(1.4f)
                        )
                    }
                }

                if (selectedType == ActionType.WAIT_DELAY) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(2, 5, 10, 30, 60).forEach { secs ->
                            FilterChip(
                                selected = valueText == secs.toString(),
                                onClick = {
                                    valueText = secs.toString()
                                    label = "Wait ${secs}s"
                                },
                                label = { Text("${secs}s", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("wait_preset_${secs}s")
                            )
                        }
                    }
                }

                if (selectedType in listOf(ActionType.DEVICE_VOLUME, ActionType.DEVICE_DND, ActionType.DEVICE_TIMER, ActionType.WAIT_DELAY)) {
                    OutlinedTextField(
                        value = valueText,
                        onValueChange = { valueText = it.filter { ch -> ch.isDigit() } },
                        label = {
                            Text(
                                when (selectedType) {
                                    ActionType.DEVICE_VOLUME -> "Volume % (0-100)"
                                    ActionType.DEVICE_DND -> "1 = Enable DND, 0 = Disable"
                                    ActionType.WAIT_DELAY -> "Pause Seconds (1-300)"
                                    else -> "Duration (Seconds)"
                                }
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = inputColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_step_value_input")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val rawVal = valueText.toLongOrNull() ?: if (selectedType == ActionType.WAIT_DELAY) 5L else 0L
                    val safeVal = if (selectedType == ActionType.WAIT_DELAY) rawVal.coerceIn(1L, 300L) else rawVal
                    onAdd(
                        RoutineActionData(
                            type = selectedType.name,
                            label = label.trim().ifBlank {
                                if (selectedType == ActionType.WAIT_DELAY) "Wait ${safeVal}s" else selectedType.displayLabel
                            },
                            target = if (selectedType == ActionType.WAIT_DELAY) "" else target.trim(),
                            method = method.trim().ifBlank { "POST" },
                            payload = payload.trim(),
                            valueInt = safeVal
                        )
                    )
                },
                shape = RoundedCornerShape(50),
                modifier = Modifier.testTag("confirm_add_step_button")
            ) {
                Text("Add Step")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
