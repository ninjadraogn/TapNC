package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FactCheck
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import com.example.automation.TagSmartRule
import com.example.data.NfcTagDocument
import com.example.data.RoutineDocument
import com.example.nfc.Ntag215Inspection
import com.example.ui.CloudListState
import com.example.ui.components.ConsoleCard
import com.example.ui.components.HelpInfoButton
import com.example.ui.components.LockStateBadge
import com.example.ui.components.NfcPulseRadar
import com.example.ui.components.SegmentedPillRow
import com.example.ui.components.tapFlowInputColors
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun InspectorScreen(
    latestInspection: Ntag215Inspection?,
    tagsState: CloudListState<NfcTagDocument>,
    routines: List<RoutineDocument>,
    smartRules: Map<String, TagSmartRule>,
    proToolsEnabled: Boolean = false,
    onSetProToolsEnabled: (Boolean) -> Unit = {},
    onArmInspect: () -> Unit,
    onArmPermanentLock: (String) -> Unit,
    onArmPasswordConfig: (newPwd: String?, currentPwd: String) -> Unit,
    onArmErase: (String) -> Unit,
    onArmBatchClone: (json: String, label: String) -> Unit,
    onSaveSmartRule: (TagSmartRule) -> Unit,
    onLoadJsonToWriter: (String, String) -> Unit,
    onOpenSchemaValidator: (String) -> Unit = {},
    onDeleteTagRecord: (String) -> Unit
) {
    var showLockConfirmDialog by remember { mutableStateOf(false) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var showHexDumpSheet by remember { mutableStateOf(false) }
    var ruleDialogTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var unlockPwdForAction by remember { mutableStateOf("") }

    if (showHexDumpSheet && latestInspection != null && latestInspection.memoryPages.isNotEmpty()) {
        Ntag215HexDumpSheet(
            tagUid = latestInspection.tagUid,
            chipType = latestInspection.chipType,
            pages = latestInspection.memoryPages,
            onDismiss = { showHexDumpSheet = false }
        )
    }

    ruleDialogTarget?.let { (uid, label) ->
        TagSmartRuleDialog(
            tagUid = uid,
            tagLabel = label,
            existingRule = smartRules[uid.uppercase()],
            routines = routines,
            onDismiss = { ruleDialogTarget = null },
            onSave = { rule ->
                onSaveSmartRule(rule)
                ruleDialogTarget = null
            }
        )
    }

    if (showLockConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showLockConfirmDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            icon = { Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Permanently Lock Tag?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Fusing lock bits is permanent and cannot be undone. The tag will trigger routines forever but can never be rewritten."
                    )
                    OutlinedTextField(
                        value = unlockPwdForAction,
                        onValueChange = { unlockPwdForAction = it.take(4) },
                        label = { Text("Current 4-char password (optional)") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = tapFlowInputColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLockConfirmDialog = false
                        onArmPermanentLock(unlockPwdForAction)
                    },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_inspector_lock_button")
                ) {
                    Text("Arm Permanent Lock")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLockConfirmDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showPasswordDialog) {
        PasswordConfigDialog(
            onDismiss = { showPasswordDialog = false },
            onArmSetPassword = { newPwd, currentPwd ->
                showPasswordDialog = false
                onArmPasswordConfig(newPwd, currentPwd)
            },
            onArmRemovePassword = { currentPwd ->
                showPasswordDialog = false
                onArmPasswordConfig(null, currentPwd)
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("inspector_screen"),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 0. Guided Simple vs Pro Tools Switcher (synced with Studio)
        item {
            SegmentedPillRow(
                items = listOf(false, true),
                selected = proToolsEnabled,
                onSelect = onSetProToolsEnabled,
                label = { isPro -> if (isPro) "Pro Tools" else "Simple Mode" },
                icon = { isPro -> if (isPro) Icons.Rounded.Code else Icons.Rounded.AutoAwesome },
                testTagPrefix = "lab_complexity"
            )
        }

        // 1. Tactile NFC Scanner Hero Card
        item {
            ConsoleCard(
                accentGlow = MaterialTheme.colorScheme.primary,
                borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NfcPulseRadar(
                        accentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(82.dp)
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Tag Hardware Lab",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            HelpInfoButton(
                                title = "Tag Hardware Lab",
                                body = "• Scan & Inspect Tag: Reads NTAG213/215/216, MIFARE Classic/Ultralight, Type 4 (DESFire / NTAG 424), Type 5 (ISO 15693), FeliCa, or UID-only cards without running actions.\n• Password: Set or remove a 4-char write password on NTAG213/215/216.\n• Lock RO: Permanently fuse an NDEF tag read-only (cannot be undone).\n• Erase: Clear a writable NDEF tag back to blank.",
                                testTag = "help_hardware_lab"
                            )
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "Inspect NTAG213/215/216, MIFARE, Type 4/5 & UID-only tags, verify lock bits, or clone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = onArmInspect,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("arm_inspect_tag_button")
                ) {
                    Icon(Icons.Rounded.Nfc, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Scan & Inspect Tag", style = MaterialTheme.typography.titleSmall)
                }
                if (proToolsEnabled) {
                    Spacer(modifier = Modifier.height(10.dp))
                    // Compact hardware utility pills (Pro Tools)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { showPasswordDialog = true },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("inspector_password_button")
                        ) {
                            Icon(Icons.Rounded.Password, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Password", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = { showLockConfirmDialog = true },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("inspector_lock_readonly_button")
                        ) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Lock RO", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = { onArmErase(unlockPwdForAction) },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier
                                .weight(0.85f)
                                .testTag("inspector_erase_button")
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Erase", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                }
            }
        }

        // 1b. JSON Schema Validator Lab Card (Pro Tools)
        if (proToolsEnabled) {
        item {
            ConsoleCard(
                borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FactCheck,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "JSON Schema Validator",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Verify custom payloads against Google Home, Webhook, HA, Alexa & LAN specs",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                FilledTonalButton(
                    onClick = {
                        val seed = latestInspection?.decodedJson?.takeIf { it.isNotBlank() }
                            ?: com.example.nfc.RoutineSchemaValidator.SAMPLE_TEMPLATES.first().json
                        onOpenSchemaValidator(seed)
                    },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lab_open_schema_validator_button")
                ) {
                    Icon(Icons.Rounded.FactCheck, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Open JSON Schema Validator")
                }
            }
        }
        }

        // 2. Live Scanned Physical Tag Card
        if (latestInspection != null) {
            item {
                InspectionTelemetryCard(
                    inspection = latestInspection,
                    activeRule = smartRules[latestInspection.tagUid.uppercase()],
                    proToolsEnabled = proToolsEnabled,
                    onOpenHexDump = { showHexDumpSheet = true },
                    onConfigureRule = {
                        ruleDialogTarget = latestInspection.tagUid to (latestInspection.parsedPayload?.routineName ?: latestInspection.chipType)
                    },
                    onBatchClone = { json ->
                        onArmBatchClone(json, latestInspection.parsedPayload?.routineName ?: "Cloned Tag")
                    },
                    onLoadIntoWriter = { json ->
                        onLoadJsonToWriter(json, latestInspection.parsedPayload?.routineName ?: "Scanned Tag")
                    },
                    onValidateSchema = { json -> onOpenSchemaValidator(json) }
                )
            }
        }

        // 3. Cloud-Synced Physical Tag Catalog
        item {
            Spacer(modifier = Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Your Saved Tags",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                HelpInfoButton(
                    title = "Your Saved Tags & Smart Rules",
                    body = "Every physical NFC sticker, card, or keyfob you write or inspect is tracked here by its unique chip UID. Tap Smart Rule on any tag—even read-only transit cards or hotel keys—to trigger routines, toggle scenes, or run time-of-day rules by UID!",
                    testTag = "help_saved_tags"
                )
            }
        }

        when (tagsState) {
            is CloudListState.Loading -> {
                item {
                    Text(
                        text = "Syncing tag catalog...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            is CloudListState.Error -> {
                item {
                    Text(
                        text = tagsState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            is CloudListState.Success -> {
                if (tagsState.items.isEmpty()) {
                    item {
                        ConsoleCard {
                            Text(
                                text = "No physical NFC tags cataloged yet. Any tag you write or inspect is automatically saved here with its chip type, UID, and lock status.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    items(tagsState.items, key = { it.id }) { tag ->
                        CatalogTagCard(
                            tag = tag,
                            activeRule = smartRules[tag.tagUid.uppercase()],
                            proToolsEnabled = proToolsEnabled,
                            onLoadToWriter = { onLoadJsonToWriter(tag.payloadJson, tag.label) },
                            onBatchClone = { onArmBatchClone(tag.payloadJson, tag.label) },
                            onConfigureRule = { ruleDialogTarget = tag.tagUid to tag.label },
                            onDelete = { onDeleteTagRecord(tag.id) }
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun InspectionTelemetryCard(
    inspection: Ntag215Inspection,
    activeRule: TagSmartRule?,
    proToolsEnabled: Boolean,
    onOpenHexDump: () -> Unit,
    onConfigureRule: () -> Unit,
    onBatchClone: (String) -> Unit,
    onLoadIntoWriter: (String) -> Unit,
    onValidateSchema: (String) -> Unit
) {
    val fraction = if (inspection.usableCapacityBytes > 0) {
        (inspection.currentUsedBytes.toFloat() / inspection.usableCapacityBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f

    ConsoleCard(
        borderColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f),
        accentGlow = MaterialTheme.colorScheme.secondary
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = inspection.chipType,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${inspection.tagUid} • ${inspection.nfcForumType}",
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
            LockStateBadge(lockState = inspection.lockState)
        }

        if (activeRule != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primaryContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
            ) {
                Text(
                    text = "Smart Rule: ${activeRule.mode.displayLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        val memorySummaryText = when {
            inspection.usableCapacityBytes <= 0 -> "UID-only (non-NDEF)"
            inspection.totalPages > 0 -> "${inspection.currentUsedBytes} / ${inspection.usableCapacityBytes} B (${inspection.totalPages} pages)"
            else -> "${inspection.currentUsedBytes} / ${inspection.usableCapacityBytes} B"
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Memory Used",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = memorySummaryText,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceAtLeast(0.03f))
                    .height(7.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.secondary
                            )
                        )
                    )
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "${inspection.techList.joinToString()} • ${inspection.recordCount} record(s)" +
                (inspection.auth0Page?.let { " • AUTH0 0x%02X".format(it) } ?: ""),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (inspection.usableCapacityBytes <= 0 || (!inspection.writable && inspection.decodedJson == null)) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Tip: Even read-only or non-NDEF cards (transit cards, badges, hotel keys) can trigger TapNC automations! Tap 'Smart Rule' below to bind a routine to this card's UID.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (proToolsEnabled && inspection.memoryPages.isNotEmpty()) {
                FilledTonalButton(
                    onClick = onOpenHexDump,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("open_hex_dump_button")
                ) {
                    Icon(Icons.Rounded.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("${inspection.memoryPages.size}-Page Hex", maxLines = 1)
                }
            }
            FilledTonalButton(
                onClick = onConfigureRule,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("configure_inspected_tag_rule_button")
            ) {
                Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Smart Rule", maxLines = 1)
            }
        }

        if (!inspection.decodedJson.isNullOrBlank()) {
            if (proToolsEnabled) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.07f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = inspection.decodedJson,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = { onLoadIntoWriter(inspection.decodedJson) },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (proToolsEnabled) "Edit JSON" else "Edit in Studio")
                }
                if (proToolsEnabled) {
                    Button(
                        onClick = { onBatchClone(inspection.decodedJson) },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("batch_clone_inspected_tag_button")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Batch Clone")
                    }
                }
            }
            if (proToolsEnabled) {
                Spacer(modifier = Modifier.height(8.dp))
                FilledTonalButton(
                    onClick = { onValidateSchema(inspection.decodedJson) },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        contentColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("validate_inspected_tag_schema_button")
                ) {
                    Icon(Icons.Rounded.FactCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Validate Tag JSON Schema")
                }
            }
        }
    }
}

@Composable
private fun CatalogTagCard(
    tag: NfcTagDocument,
    activeRule: TagSmartRule?,
    proToolsEnabled: Boolean,
    onLoadToWriter: () -> Unit,
    onBatchClone: () -> Unit,
    onConfigureRule: () -> Unit,
    onDelete: () -> Unit
) {
    ConsoleCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Nfc,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tag.label,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${tag.chipType} • ${tag.tagUid}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Remove tag from catalog",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LockStateBadge(lockState = tag.parsedLockState())
            Text(
                text = "${tag.payloadBytes}/${tag.maxCapacityBytes} B",
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (activeRule != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Smart Rule: ${activeRule.mode.displayLabel}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = onLoadToWriter,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text("Edit")
            }
            FilledTonalButton(
                onClick = onConfigureRule,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text("Rule")
            }
            if (proToolsEnabled) {
                FilledTonalButton(
                    onClick = onBatchClone,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.secondary
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Clone")
                }
            }
        }
    }
}

@Composable
private fun PasswordConfigDialog(
    onDismiss: () -> Unit,
    onArmSetPassword: (newPwd: String, currentPwd: String) -> Unit,
    onArmRemovePassword: (currentPwd: String) -> Unit
) {
    var newPwd by remember { mutableStateOf("") }
    var currentPwd by remember { mutableStateOf("") }
    val inputColors = tapFlowInputColors()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Tag Password Protection") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Set a 4-character password to reversibly write-protect this NTAG215 tag, or remove an existing password.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = currentPwd,
                    onValueChange = { currentPwd = it.take(4) },
                    label = { Text("Current Password (if set)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = inputColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newPwd,
                    onValueChange = { newPwd = it.take(4) },
                    label = { Text("New 4-Char Password") },
                    placeholder = { Text("e.g. 4920") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = inputColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onArmSetPassword(newPwd, currentPwd) },
                enabled = newPwd.length == 4,
                shape = RoundedCornerShape(50)
            ) {
                Text("Arm Password")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onArmRemovePassword(currentPwd) }) {
                    Text("Remove")
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
