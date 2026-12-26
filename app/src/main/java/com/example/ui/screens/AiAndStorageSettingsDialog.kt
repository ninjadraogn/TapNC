package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.ai.AiProviderConfigStore
import com.example.ai.AiProviderSettings
import com.example.ai.AiProviderType
import com.example.automation.BackupExportResult
import com.example.automation.RoutineBackupCodec
import com.example.ui.components.HelpInfoButton
import com.example.ui.components.tapFlowInputColors
import com.example.ui.theme.AmbientViolet
import java.io.ByteArrayOutputStream

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiAndStorageSettingsDialog(
    isLocalMode: Boolean,
    signedInEmail: String?,
    routineCount: Int = 0,
    currentAiSettings: AiProviderSettings,
    onLoadProviderDefaults: (AiProviderType) -> AiProviderSettings,
    onSaveAiConfig: (provider: AiProviderType, baseUrl: String, model: String, newApiKey: String?) -> String?,
    onClearAiApiKey: (AiProviderType) -> Unit,
    onExportBackup: () -> BackupExportResult? = { null },
    onImportBackupJson: (String) -> Unit = {},
    onSwitchToLocalMode: () -> Unit,
    onSwitchToGoogleSignIn: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var selectedProvider by remember(currentAiSettings) { mutableStateOf(currentAiSettings.provider) }
    var baseUrl by remember(currentAiSettings) { mutableStateOf(currentAiSettings.baseUrl) }
    var model by remember(currentAiSettings) { mutableStateOf(currentAiSettings.model) }
    var apiKeyInput by remember { mutableStateOf("") }
    var hasSavedKey by remember(currentAiSettings) { mutableStateOf(currentAiSettings.hasApiKey) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var backupStatusMessage by remember { mutableStateOf<String?>(null) }
    var pendingExportResult by remember { mutableStateOf<BackupExportResult?>(null) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val payload = pendingExportResult
        pendingExportResult = null
        if (uri == null || payload == null) return@rememberLauncherForActivityResult
        val writeRes = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(payload.json.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Unable to open destination file.")
        }
        backupStatusMessage = if (writeRes.isSuccess) {
            buildString {
                append("Exported ${payload.routineCount} scene${if (payload.routineCount == 1) "" else "s"}")
                if (payload.strippedSecretsCount > 0) {
                    append(" • ${payload.strippedSecretsCount} secret${if (payload.strippedSecretsCount == 1) "" else "s"} stripped")
                }
            }
        } else {
            "Export failed: ${writeRes.exceptionOrNull()?.message ?: "Unable to write file"}"
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val readRes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val maxRead = RoutineBackupCodec.MAX_BACKUP_BYTES + 1
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                var total = 0
                while (total < maxRead) {
                    val read = input.read(chunk, 0, minOf(chunk.size, maxRead - total))
                    if (read <= 0) break
                    buffer.write(chunk, 0, read)
                    total += read
                }
                if (total > RoutineBackupCodec.MAX_BACKUP_BYTES) {
                    error("Backup file is too large (max 256 KB).")
                }
                buffer.toString(Charsets.UTF_8.name())
            } ?: error("Unable to read selected file.")
        }
        val json = readRes.getOrNull()
        if (json != null) {
            onImportBackupJson(json)
            backupStatusMessage = "Restore processed — check status banner."
        } else {
            backupStatusMessage = readRes.exceptionOrNull()?.message ?: "Failed to read backup file."
        }
    }

    val inputColors = tapFlowInputColors()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("AI & Storage Settings", style = MaterialTheme.typography.titleLarge)
                HelpInfoButton(
                    title = "AI & Storage Settings",
                    body = "• Local Mode works on any Android phone worldwide without Google Play Services or Firebase — all routines, tags, and logs stay privately on your phone.\n• Bring Your Own AI lets you pick OpenAI, Anthropic Claude, OpenRouter, a direct Gemini API key, or a self-hosted Ollama server on your home Wi-Fi.\n• API keys are encrypted on-device with Android Keystore and are never written onto NFC tags or shared.",
                    testTag = "help_ai_storage_settings"
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // --- Storage & Account Mode ---
                Text(
                    text = "DATA STORAGE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(
                        1.dp,
                        if (isLocalMode) MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (isLocalMode) Icons.Rounded.PhoneAndroid else Icons.Rounded.CloudDone,
                                contentDescription = null,
                                tint = if (isLocalMode) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isLocalMode) "Local On-Device Mode (No Google)" else "Google Cloud Sync",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (isLocalMode) {
                                        "Routines, tag catalog, and logs stay privately on this phone. Works offline & without Google services."
                                    } else {
                                        signedInEmail?.takeIf { it.isNotBlank() }?.let { "Signed in as $it" }
                                            ?: "Synced across your devices via Firebase."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        if (isLocalMode) {
                            OutlinedButton(
                                onClick = {
                                    onDismiss()
                                    onSwitchToGoogleSignIn()
                                },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("settings_switch_google_button")
                            ) {
                                Text("Switch to Google Cloud Sync")
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    onSwitchToLocalMode()
                                    onDismiss()
                                },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("settings_switch_local_button")
                            ) {
                                Text("Switch to Local Mode (No Google)")
                            }
                        }
                    }
                }

                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                // --- Privacy-Safe Routine Backup & Restore ---
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "PRIVACY-SAFE SCENE BACKUP",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Export your $routineCount saved scene${if (routineCount == 1) "" else "s"} as portable JSON or restore a previous backup. Passwords, Keystore tokens, and webhook keys are automatically stripped.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val result = onExportBackup()
                                    if (result == null || result.routineCount == 0) {
                                        backupStatusMessage = "Save at least one scene before exporting."
                                    } else {
                                        pendingExportResult = result
                                        exportBackupLauncher.launch("tapnc_scenes_backup.json")
                                    }
                                },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("settings_export_backup_button")
                            ) {
                                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("Export JSON")
                            }
                            OutlinedButton(
                                onClick = {
                                    importBackupLauncher.launch(arrayOf("application/json", "text/plain"))
                                },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("settings_import_backup_button")
                            ) {
                                Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("Restore")
                            }
                        }
                        if (!backupStatusMessage.isNullOrBlank()) {
                            Text(
                                text = backupStatusMessage!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.testTag("settings_backup_status")
                            )
                        }
                    }
                }

                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                // --- AI Provider Selector ---
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = AmbientViolet,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "AI PROVIDER (BRING YOUR OWN AI)",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmbientViolet
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    AiProviderType.entries.forEach { provider ->
                        val selected = selectedProvider == provider
                        FilterChip(
                            selected = selected,
                            onClick = {
                                selectedProvider = provider
                                val loaded = onLoadProviderDefaults(provider)
                                baseUrl = loaded.baseUrl
                                model = loaded.model
                                hasSavedKey = loaded.hasApiKey
                                apiKeyInput = ""
                                validationError = null
                            },
                            label = {
                                Text(
                                    text = provider.shortBadge,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AmbientViolet.copy(alpha = 0.22f),
                                selectedLabelColor = MaterialTheme.colorScheme.onSurface
                            ),
                            modifier = Modifier.testTag("ai_provider_chip_${provider.name.lowercase()}")
                        )
                    }
                }

                Text(
                    text = selectedProvider.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (selectedProvider.supportsCustomBaseUrl) {
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = {
                            baseUrl = it
                            validationError = null
                        },
                        label = { Text("Server Base URL (OpenAI-compatible)") },
                        placeholder = { Text(selectedProvider.defaultBaseUrl) },
                        singleLine = true,
                        colors = inputColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_base_url_input")
                    )
                }

                if (selectedProvider != AiProviderType.FIREBASE_GEMINI && selectedProvider != AiProviderType.DISABLED) {
                    OutlinedTextField(
                        value = model,
                        onValueChange = {
                            model = it
                            validationError = null
                        },
                        label = { Text("Model Name") },
                        placeholder = { Text(selectedProvider.defaultModel) },
                        singleLine = true,
                        colors = inputColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_model_input")
                    )
                }

                if (selectedProvider.supportsApiKey) {
                    if (hasSavedKey) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "API key saved encrypted on device",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = {
                                        onClearAiApiKey(selectedProvider)
                                        hasSavedKey = false
                                        apiKeyInput = ""
                                    },
                                    modifier = Modifier.testTag("ai_clear_key_button")
                                ) {
                                    Text("Clear", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = {
                            apiKeyInput = it
                            validationError = null
                        },
                        label = {
                            Text(
                                if (hasSavedKey) "Replace API Key (optional)"
                                else if (selectedProvider.requiresApiKey) "API Key (encrypted on device)"
                                else "API Key / Bearer Token (optional)"
                            )
                        },
                        placeholder = { Text(selectedProvider.keyPlaceholder) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Key,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false
                        ),
                        singleLine = true,
                        colors = inputColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_api_key_input")
                    )
                }

                if (!validationError.isNullOrBlank()) {
                    Text(
                        text = validationError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("ai_settings_error")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (selectedProvider.supportsCustomBaseUrl) {
                        val urlErr = AiProviderConfigStore.validateBaseUrl(
                            rawUrl = baseUrl,
                            allowPrivateHttp = selectedProvider == AiProviderType.OLLAMA_LOCAL
                        )
                        if (urlErr != null) {
                            validationError = urlErr
                            return@Button
                        }
                    }
                    if (selectedProvider.requiresApiKey && !hasSavedKey && apiKeyInput.isBlank()) {
                        validationError = "Please enter your ${selectedProvider.displayName} API key."
                        return@Button
                    }
                    val saveErr = onSaveAiConfig(
                        selectedProvider,
                        baseUrl,
                        model,
                        apiKeyInput.takeIf { it.isNotBlank() }
                    )
                    if (saveErr != null) {
                        validationError = saveErr
                    } else {
                        onDismiss()
                    }
                },
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("ai_settings_save_button")
            ) {
                Text("Save Settings")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("ai_settings_cancel_button")
            ) {
                Text("Close")
            }
        }
    )
}
