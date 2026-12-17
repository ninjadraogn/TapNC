package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.automation.RoutineExecutionReport
import com.example.automation.TapoCredentialStore
import com.example.data.ExecutionStatus
import com.example.data.RoutineActionData
import com.example.diagnostics.DebugLogStore
import com.example.nfc.Ntag215OperationResult
import com.example.nfc.TagLockMode
import com.example.ui.NfcArmedMode
import com.example.ui.components.LockStateBadge
import com.example.ui.components.NfcPulseRadar
import com.example.ui.components.tapFlowInputColors
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun NfcArmedDialog(
    mode: NfcArmedMode,
    onCancel: () -> Unit
) {
    if (mode == NfcArmedMode.Idle) return

    val (title, subtitle, accent) = when (mode) {
        is NfcArmedMode.ArmedWrite -> {
            val isWebLink = !mode.request.universalUri.isNullOrBlank()
            Triple(
                when {
                    mode.request.lockMode == TagLockMode.PERMANENT_READ_ONLY -> "Tap NTAG215 to Write & Permanently Lock"
                    isWebLink -> "Tap NTAG215 to Write Universal Link"
                    else -> "Tap NTAG215 to Write Tag"
                },
                if (isWebLink) {
                    "Hold your NTAG215 sticker steady to write a universal web link that works on iPhone & Android with zero app installed."
                } else {
                    "Hold your NTAG215 tag flat against the back NFC antenna until read-back verification finishes."
                },
                if (mode.request.lockMode == TagLockMode.PERMANENT_READ_ONLY) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary
            )
        }
        is NfcArmedMode.ArmedBatchClone -> Triple(
            "Batch Clone Mode (${mode.clonedUids.size} Cloned)",
            "Tap multiple blank NTAG215 tags one by one to clone '${mode.request.label}'. Duplicate UIDs are skipped automatically.",
            MaterialTheme.colorScheme.secondary
        )
        NfcArmedMode.ArmedInspect -> Triple(
            "Tap NTAG215 to Inspect",
            "Reading 7-byte UID, NXP chip version, full 135-page hex memory map, AUTH0 status, and NDEF JSON payload.",
            MaterialTheme.colorScheme.secondary
        )
        is NfcArmedMode.ArmedLockReadOnly -> Triple(
            "Tap NTAG215 to Permanently Lock",
            "WARNING: Lock bits will be fused read-only immediately upon contact.",
            MaterialTheme.colorScheme.error
        )
        is NfcArmedMode.ArmedPasswordConfig -> Triple(
            if (!mode.newPassword.isNullOrBlank()) "Tap NTAG215 to Set Password" else "Tap NTAG215 to Remove Password",
            "Hold steady while NTAG215 pages 131–134 (AUTH0/PWD/PACK) are updated.",
            MaterialTheme.colorScheme.tertiary
        )
        is NfcArmedMode.ArmedErase -> Triple(
            "Tap NTAG215 to Erase",
            "Hold a writable NTAG215 tag steady to clear its NDEF payload.",
            MaterialTheme.colorScheme.tertiary
        )
        NfcArmedMode.Idle -> return
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = {
            Text(
                text = title,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                NfcPulseRadar(accentColor = accent)
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                if (mode is NfcArmedMode.ArmedBatchClone) {
                    if (!mode.lastStatus.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = mode.lastStatus,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                    if (mode.clonedUids.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Recent UIDs: " + mode.clonedUids.takeLast(3).joinToString(", "),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        },
        confirmButton = {
            val doneLabel = if (mode is NfcArmedMode.ArmedBatchClone && mode.clonedUids.isNotEmpty()) {
                "Finish Cloning (${mode.clonedUids.size})"
            } else {
                "Cancel"
            }
            TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag("cancel_armed_nfc_button")
            ) {
                Text(doneLabel)
            }
        }
    )
}

@Composable
fun NfcResultDialog(
    result: Ntag215OperationResult,
    diagnosisText: String?,
    isDiagnosing: Boolean,
    onDiagnoseFailure: (Ntag215OperationResult.Failure) -> Unit,
    onOpenDebugLog: () -> Unit,
    onDismiss: () -> Unit
) {
    when (result) {
        is Ntag215OperationResult.WriteSuccess -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(32.dp)
                    )
                },
                title = { Text("NTAG215 Write Verified") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Payload written and read-back verified cleanly.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Chip: ${result.chipType}\nUID: ${result.tagUid}\nSize: ${result.bytesWritten} / ${result.maxCapacityBytes} B",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.primary
                        )
                        LockStateBadge(lockState = result.resultingLockState)
                    }
                },
                confirmButton = {
                    Button(onClick = onDismiss) { Text("Done") }
                }
            )
        }

        is Ntag215OperationResult.SecuritySuccess -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(32.dp)
                    )
                },
                title = { Text("Tag Security Updated") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(result.summary, style = MaterialTheme.typography.bodyMedium)
                        LockStateBadge(lockState = result.newLockState)
                    }
                },
                confirmButton = {
                    Button(onClick = onDismiss) { Text("Done") }
                }
            )
        }

        is Ntag215OperationResult.InspectSuccess -> {
            // Inspector screen already updates live; no intrusive modal needed
            onDismiss()
        }

        is Ntag215OperationResult.Failure -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = {
                    Icon(
                        Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(32.dp)
                    )
                },
                title = { Text(result.code.title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = result.code.recoveryHint,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Text(
                                text = "Code: ${result.code.name}\n${result.technicalDetail}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }

                        if (!diagnosisText.isNullOrBlank()) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = diagnosisText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onDiagnoseFailure(result) },
                                enabled = !isDiagnosing,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (isDiagnosing) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Diagnosing (Flash-Lite)...")
                                } else {
                                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Fast AI Troubleshoot")
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = onDismiss) { Text("Close") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        onDismiss()
                        onOpenDebugLog()
                    }) {
                        Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Debug Log")
                    }
                }
            )
        }
    }
}

@Composable
fun ExecutionReportDialog(
    report: RoutineExecutionReport,
    onRetryAfterTapoUnlock: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val iconColor = when (report.status) {
        ExecutionStatus.SUCCESS -> MaterialTheme.colorScheme.secondary
        ExecutionStatus.PARTIAL -> MaterialTheme.colorScheme.tertiary
        ExecutionStatus.FAILED -> MaterialTheme.colorScheme.error
    }

    val needsTapoUnlock = remember(report) {
        report.steps.any { step ->
            !step.succeeded &&
                step.action.target.trim().startsWith("tapo://", ignoreCase = true) &&
                (step.message.contains("credentials", ignoreCase = true) ||
                    step.message.contains("login", ignoreCase = true) ||
                    step.message.contains("sign in", ignoreCase = true))
        }
    }
    val tapoTargetIps = remember(report) {
        report.steps.mapNotNull { step ->
            val target = step.action.target.trim()
            if (target.startsWith("tapo://", ignoreCase = true)) {
                target.removePrefix("tapo://").removePrefix("TAPO://").substringBefore('/').trim()
                    .takeIf { it.isNotBlank() }
            } else null
        }.distinct()
    }
    var showTapoUnlock by remember(report) { mutableStateOf(false) }

    if (showTapoUnlock && onRetryAfterTapoUnlock != null) {
        TapoQuickUnlockDialog(
            targetIps = tapoTargetIps,
            onDismiss = { showTapoUnlock = false },
            onSavedAndRetry = {
                showTapoUnlock = false
                onDismiss()
                onRetryAfterTapoUnlock()
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = when (report.status) {
                    ExecutionStatus.SUCCESS -> Icons.Rounded.CheckCircle
                    ExecutionStatus.PARTIAL -> Icons.Rounded.WarningAmber
                    ExecutionStatus.FAILED -> Icons.Rounded.ErrorOutline
                },
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(32.dp)
            )
        },
        title = { Text(report.routineName) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = report.summary + (report.tagUid?.let { " • Tag $it" } ?: ""),
                    style = MaterialTheme.typography.titleSmall,
                    color = iconColor
                )
                report.steps.forEach { step ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            1.dp,
                            if (step.succeeded) MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)
                            else MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (step.succeeded) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = if (step.succeeded) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = step.action.label.ifBlank { step.action.actionType().displayLabel },
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "${step.message} (${step.latencyMs}ms)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                if (needsTapoUnlock && onRetryAfterTapoUnlock != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = { showTapoUnlock = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("unlock_tapo_and_retry_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LockOpen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Unlock Tapo on This Phone & Retry")
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Done") }
        }
    )
}

@Composable
fun TapoQuickUnlockDialog(
    targetIps: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onSavedAndRetry: () -> Unit
) {
    val context = LocalContext.current
    val tapoStore = remember(context) { TapoCredentialStore(context) }
    var email by remember { mutableStateOf(tapoStore.loadEmailHint()) }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val inputColors = tapFlowInputColors()

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.LockOpen,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
        },
        title = { Text("Unlock Tapo Light on This Phone") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Tapo bulbs require your TP-Link account once per phone. Your login stays encrypted in this phone's Keystore and is never written to any NFC sticker.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (targetIps.isNotEmpty()) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Target bulb on Wi-Fi: ${targetIps.joinToString(", ")}\nOnly unlock when connected to your own home Wi-Fi.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = email,
                    onValueChange = {
                        email = it
                        errorMsg = null
                    },
                    label = { Text("TP-Link / Tapo Email") },
                    singleLine = true,
                    colors = inputColors,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        autoCorrectEnabled = false
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("quick_tapo_email_input")
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        errorMsg = null
                    },
                    label = { Text("TP-Link / Tapo Password") },
                    singleLine = true,
                    colors = inputColors,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showPassword) "Hide password" else "Show password"
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("quick_tapo_password_input")
                )
                if (!errorMsg.isNullOrBlank()) {
                    Text(
                        text = errorMsg!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanEmail = email.trim()
                    if (cleanEmail.isBlank() || password.isBlank()) {
                        errorMsg = "Enter both your TP-Link email and password."
                    } else {
                        tapoStore.saveCredentials(cleanEmail, password)
                        onSavedAndRetry()
                    }
                },
                modifier = Modifier.testTag("quick_tapo_save_retry_button")
            ) {
                Text("Save & Run Light")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

/**
 * Confirmation gate shown in Guest Tap Mode before running an unrecognized or modified NFC sticker.
 * Prevents untrusted public NFC tags from silently opening websites, toggling settings, or sending webhooks.
 */
@Composable
fun GuestTagTrustDialog(
    routineName: String,
    tagUid: String,
    actions: List<RoutineActionData>,
    onTrustAndRun: () -> Unit,
    onRunOnce: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(30.dp)
            )
        },
        title = { Text("Trust & Run NFC Sticker?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "First time scanning '$routineName' ($tagUid) on this phone. Verify the steps below before running:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                actions.take(5).forEach { act ->
                    val safeTarget = DebugLogStore.redactSensitiveData(act.target.ifBlank { act.actionType().displayLabel })
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text(
                                text = act.label.ifBlank { act.actionType().displayLabel },
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = safeTarget,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2
                            )
                        }
                    }
                }
                if (actions.size > 5) {
                    Text(
                        text = "+${actions.size - 5} more steps",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = onRunOnce,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("guest_run_once_button")
                ) {
                    Text("Run Once (Don't Remember)")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onTrustAndRun,
                modifier = Modifier.testTag("guest_trust_and_run_button")
            ) {
                Text("Always Trust Sticker")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("guest_cancel_tag_button")
            ) {
                Text("Cancel")
            }
        }
    )
}
