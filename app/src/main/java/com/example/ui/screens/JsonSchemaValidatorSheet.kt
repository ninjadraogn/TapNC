package com.example.ui.screens

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FactCheck
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.nfc.NfcTagProfile
import com.example.nfc.RoutineSchemaProfile
import com.example.nfc.RoutineSchemaValidator
import com.example.nfc.SchemaCheckItem
import com.example.nfc.SchemaSeverity
import com.example.nfc.SchemaValidationStatus
import com.example.ui.components.ConsoleCard
import com.example.ui.components.HelpInfoButton
import com.example.ui.components.Ntag215CapacityMeter
import com.example.ui.components.tapFlowInputColors
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun JsonSchemaValidatorSheet(
    initialJson: String,
    initialTagProfile: NfcTagProfile = NfcTagProfile.NTAG215,
    initialIncludeAar: Boolean = true,
    onApplyToStudio: (minifiedJson: String, label: String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var jsonText by remember(initialJson) {
        val formatted = RoutineSchemaValidator.validate(initialJson).formattedJson ?: initialJson
        mutableStateOf(formatted)
    }
    var selectedProfile by remember { mutableStateOf(RoutineSchemaProfile.AUTO_DETECT) }
    var selectedTagProfile by remember(initialTagProfile) { mutableStateOf(initialTagProfile) }
    var issuesOnly by remember { mutableStateOf(false) }
    var showSpecReference by remember { mutableStateOf(false) }

    val report = remember(jsonText, selectedProfile, selectedTagProfile, initialIncludeAar) {
        RoutineSchemaValidator.validate(
            rawJson = jsonText,
            profile = selectedProfile,
            targetTagProfile = selectedTagProfile,
            includeAar = initialIncludeAar && selectedTagProfile != NfcTagProfile.NTAG213,
            aarPackageName = context.packageName
        )
    }

    val visibleChecks = remember(report.checks, issuesOnly) {
        if (issuesOnly) report.checks.filter { it.severity != SchemaSeverity.PASS }
        else report.checks
    }

    val (statusLabel, statusAccent, statusContainer, statusIcon) = when (report.status) {
        SchemaValidationStatus.VALID -> QuadSchema(
            "VALID",
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer,
            Icons.Rounded.CheckCircle
        )
        SchemaValidationStatus.VALID_WITH_WARNINGS -> QuadSchema(
            "WARNINGS",
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.tertiaryContainer,
            Icons.Rounded.WarningAmber
        )
        SchemaValidationStatus.INVALID -> QuadSchema(
            "INVALID",
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer,
            Icons.Rounded.ErrorOutline
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("json_schema_validator_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
        ) {
            // Top Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FactCheck,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "JSON Schema Validator",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = statusContainer.copy(alpha = 0.85f),
                                border = BorderStroke(1.dp, statusAccent.copy(alpha = 0.5f)),
                                modifier = Modifier.testTag("schema_status_badge")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = statusIcon,
                                        contentDescription = statusLabel,
                                        tint = statusAccent,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = statusLabel,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = statusAccent
                                    )
                                }
                            }
                        }
                        Text(
                            text = "${report.errorCount} errors • ${report.warningCount} warnings • ${report.passCount} passed",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                HelpInfoButton(
                    title = "JSON Schema Validator",
                    body = "Checks custom NFC routine JSON against TapNC's v1 schema, Google Home deep-link rules, HTTP webhook SSRF/header rules, Home Assistant, Alexa, SmartThings, Hubitat, openHAB, local LAN devices, and your target NFC tag's exact byte capacity.\n\nUse Format/Minify to clean up JSON, test platform samples, or tap Apply to Studio to write the validated payload to an NFC tag.",
                    testTag = "schema_validator_help_button"
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_schema_validator_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close JSON schema validator",
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 14.dp)
            ) {
                // 1. Target Platform Specification Picker
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Platform Specification",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(RoutineSchemaProfile.entries, key = { it.name }) { profile ->
                                FilterChip(
                                    selected = selectedProfile == profile,
                                    onClick = { selectedProfile = profile },
                                    label = {
                                        Text(
                                            text = profile.shortLabel,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    modifier = Modifier.testTag("schema_profile_${profile.name.lowercase()}")
                                )
                            }
                        }
                        Text(
                            text = selectedProfile.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // 2. Target NFC Tag Storage Meter
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Ntag215CapacityMeter(validation = report.capacityResult)
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(NfcTagProfile.entries, key = { it.name }) { tagProfile ->
                                FilterChip(
                                    selected = selectedTagProfile == tagProfile,
                                    onClick = { selectedTagProfile = tagProfile },
                                    label = {
                                        Text(
                                            text = tagProfile.shortLabel,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    modifier = Modifier.testTag("schema_tag_profile_${tagProfile.name.lowercase()}")
                                )
                            }
                        }
                    }
                }

                // 3. Interactive JSON Payload Input + Quick Tools + Sample Templates
                item {
                    ConsoleCard(borderColor = statusAccent.copy(alpha = 0.35f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Code,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Custom Routine JSON",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { report.formattedJson?.let { jsonText = it } },
                                    enabled = report.formattedJson != null,
                                    modifier = Modifier.testTag("schema_format_json_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoFixHigh,
                                        contentDescription = "Pretty-print JSON",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { report.minifiedJson?.let { jsonText = it } },
                                    enabled = report.minifiedJson != null,
                                    modifier = Modifier.testTag("schema_minify_json_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Compress,
                                        contentDescription = "Minify JSON for NFC",
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        val isSensitive = RoutineSchemaValidator.containsEmbeddedSecret(jsonText)
                                        val clip = ClipData.newPlainText("TapNC Routine JSON", jsonText).apply {
                                            if (isSensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                description.extras = PersistableBundle().apply {
                                                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                                                }
                                            }
                                        }
                                        clipboard?.setPrimaryClip(clip)
                                        Toast.makeText(
                                            context,
                                            if (isSensitive) "JSON copied (hidden in clipboard preview)" else "JSON copied to clipboard",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    enabled = jsonText.isNotBlank(),
                                    modifier = Modifier.testTag("schema_copy_json_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = "Copy JSON",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { jsonText = "" },
                                    enabled = jsonText.isNotEmpty(),
                                    modifier = Modifier.testTag("schema_clear_json_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Clear JSON",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = jsonText,
                            onValueChange = { jsonText = it },
                            placeholder = {
                                Text(
                                    text = "{\"v\":1,\"n\":\"Bedtime\",\"a\":[{\"t\":\"gh\",\"u\":\"googlehome://routines\"}]}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
                                )
                            },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            shape = RoundedCornerShape(14.dp),
                            colors = tapFlowInputColors(),
                            minLines = 5,
                            maxLines = 11,
                            isError = report.status == SchemaValidationStatus.INVALID,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("schema_json_input")
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Load Valid Spec Sample",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(RoutineSchemaValidator.SAMPLE_TEMPLATES, key = { it.id }) { sample ->
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        selectedProfile = sample.profile
                                        val pretty = RoutineSchemaValidator.validate(sample.json).formattedJson ?: sample.json
                                        jsonText = pretty
                                    },
                                    label = {
                                        Text(
                                            text = sample.label,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    modifier = Modifier.testTag("schema_sample_${sample.id}")
                                )
                            }
                        }
                    }
                }

                // 4. Detected Platforms & Validation Filter Header
                item {
                    ConsoleCard(
                        accentGlow = statusAccent,
                        borderColor = statusAccent.copy(alpha = 0.45f)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Validation Diagnostics",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            TextButton(
                                onClick = { issuesOnly = !issuesOnly },
                                modifier = Modifier.testTag("schema_toggle_issues_only")
                            ) {
                                Text(if (issuesOnly) "Show All (${report.checks.size})" else "Issues Only (${report.errorCount + report.warningCount})")
                            }
                        }

                        if (report.detectedPlatforms.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                report.detectedPlatforms.forEach { platform ->
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                                    ) {
                                        Text(
                                            text = platform,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }

                        report.rootSummary?.let { summary ->
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Schema v${summary.schemaVersion ?: "?"} • Mode: ${summary.behaviorMode} • Actions: ${summary.primaryActionCount}" +
                                    if (summary.secondaryActionCount > 0) " (+${summary.secondaryActionCount} toggle/schedule)" else "",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // 5. Individual Rule Check Cards
                if (visibleChecks.isEmpty()) {
                    item {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "No errors or warnings found. Tap 'Show All' to inspect every passing rule.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                } else {
                    items(visibleChecks) { check ->
                        SchemaCheckCard(check = check)
                    }
                }

                // 6. Collapsible Routine Schema Quick Reference
                item {
                    ConsoleCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showSpecReference = !showSpecReference }
                                .padding(vertical = 4.dp)
                                .testTag("schema_spec_reference_toggle"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.MenuBook,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Routine Schema & URI Spec Reference",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Icon(
                                imageVector = if (showSpecReference) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = "Toggle schema reference",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        AnimatedVisibility(visible = showSpecReference) {
                            Column(
                                modifier = Modifier.padding(top = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SpecReferenceRow(
                                    title = "Root Keys",
                                    spec = "v (1), n (name), mode (std|tog|tod), sh/eh (0..23), a (actions[]), a2 (toggle/schedule actions[])"
                                )
                                SpecReferenceRow(
                                    title = "Action Keys",
                                    spec = "t (gh|wh|vol|dnd|set|app|tmr), l (label), u (target URI), m (GET|POST|PUT|PATCH|DELETE), b (body), h (header), val (int)"
                                )
                                SpecReferenceRow(
                                    title = "Google Home (t: \"gh\")",
                                    spec = "googlehome://routines, googlehome://app, assistant://, voice://, https://..."
                                )
                                SpecReferenceRow(
                                    title = "Webhooks (t: \"wh\")",
                                    spec = "https://... (public), http://192.168.x.x/... or http://host.local/... (private LAN only)"
                                )
                                SpecReferenceRow(
                                    title = "Smart Home Platforms (t: \"wh\")",
                                    spec = "ha://call/<domain>/<service>?entity=..., ha://tag/<id>, alexa://voicemonkey/<id>, st://device/<id>/<cmd>, st://scene/<id>, hubitat://<id>/<cmd>, openhab://<lan>/<item>/<cmd>"
                                )
                                SpecReferenceRow(
                                    title = "Local LAN Devices (t: \"wh\")",
                                    spec = "kasa://<ip>/<on|off|toggle>, tapo://<ip>/<cmd>, roku://<ip>/keypress|launch/<v>, sonos://<ip>/<cmd>, esphome://<host>/<domain>/<id>/<cmd>, switchbot://<id>/<cmd>, wol://<MAC>"
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Bottom Action Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .weight(0.4f)
                        .height(48.dp)
                        .testTag("schema_bottom_close_button")
                ) {
                    Text("Close")
                }
                Button(
                    onClick = {
                        val compact = report.minifiedJson ?: return@Button
                        val name = report.rootSummary?.routineName ?: "Validated Routine"
                        onApplyToStudio(compact, name)
                    },
                    enabled = report.minifiedJson != null,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .weight(0.6f)
                        .height(48.dp)
                        .testTag("schema_apply_to_studio_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.UploadFile,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Apply to Studio")
                }
            }
        }
    }
}

@Composable
private fun SchemaCheckCard(check: SchemaCheckItem) {
    val (accent, container, icon) = when (check.severity) {
        SchemaSeverity.ERROR -> Triple(
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer,
            Icons.Rounded.ErrorOutline
        )
        SchemaSeverity.WARNING -> Triple(
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.tertiaryContainer,
            Icons.Rounded.WarningAmber
        )
        SchemaSeverity.PASS -> Triple(
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer,
            Icons.Rounded.CheckCircle
        )
    }

    Surface(
        shape = MaterialTheme.shapes.small,
        color = container.copy(alpha = 0.32f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("schema_check_${check.severity.name.lowercase()}")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = check.severity.name,
                        tint = accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = check.ruleTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Text(
                        text = check.jsonPath,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = accent,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = check.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!check.fixHint.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = check.fixHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun SpecReferenceRow(title: String, spec: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(10.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = spec,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private data class QuadSchema<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
