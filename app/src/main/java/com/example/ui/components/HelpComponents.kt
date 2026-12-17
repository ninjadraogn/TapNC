package com.example.ui.components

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * Compact, accessible (48.dp touch target) `?` help button that can be placed
 * beside any section header, toggle, or control to explain what it does in plain English.
 */
@Composable
fun HelpInfoButton(
    title: String,
    body: String,
    testTag: String,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    var open by remember { mutableStateOf(false) }

    IconButton(
        onClick = { open = true },
        modifier = modifier.testTag(testTag)
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
            contentDescription = "What is $title?",
            tint = tint,
            modifier = Modifier.size(19.dp)
        )
    }

    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            icon = {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text(title) },
            text = {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = { open = false },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.testTag("${testTag}_close")
                ) {
                    Text("Got it")
                }
            }
        )
    }
}

/**
 * Full TapFlow Quick Guide opened from the `?` icon in the top bar.
 */
@Composable
fun TapFlowQuickGuideDialog(
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Nfc,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("How TapNC Works") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Tap any ? icon across the app to see what a specific button or setting does.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                GuideSectionCard(
                    icon = Icons.Rounded.Home,
                    accent = MaterialTheme.colorScheme.primary,
                    title = "Home Tab",
                    description = "Run your saved scenes with a tap, see NFC readiness, toggle No-App Tap (runs trusted stickers invisibly without opening TapNC) and Quiet Tap (mutes app vibration and in-app NFC chimes), and view recent tap history."
                )
                GuideSectionCard(
                    icon = Icons.Rounded.EditNote,
                    accent = MaterialTheme.colorScheme.tertiary,
                    title = "Studio Tab (Write Tags)",
                    description = "Build routines with the Light Wizard or Gemini AI, choose Single / Toggle / Schedule behavior, test your lights live, and write or batch-clone onto NTAG215 stickers (504 bytes max)."
                )
                GuideSectionCard(
                    icon = Icons.Rounded.Lightbulb,
                    accent = MaterialTheme.colorScheme.secondary,
                    title = "Supported Smart Lights",
                    description = "• TP-Link Kasa (e.g. KL125): Instant direct Wi-Fi control, no password or cloud needed.\n• TP-Link Tapo (e.g. L535): Direct Wi-Fi control using your TP-Link login (stored encrypted on this phone only, never on the NFC tag).\n• Aqara (LED Bulb T2 / Hub E1): Controlled via IFTTT (Aqara Home) or Home Assistant.\n• Also supports LIFX, Philips Hue, Home Assistant, Shelly, and WLED."
                )
                GuideSectionCard(
                    icon = Icons.Rounded.Nfc,
                    accent = MaterialTheme.colorScheme.tertiary,
                    title = "Using Tags on Other Phones",
                    description = "• Android (TapNC): Auto-pins TapNC so other Android phones launch it on tap and run Kasa/Tapo tags right away in Guest Tap Mode (no Google sign-in required; Tapo prompts once to save your TP-Link login on that phone).\n• Any Phone / iPhone (No App): Switch 'Works On' to Any Phone / iPhone with an IFTTT Webhook (linked to Kasa, Tapo, or Aqara) so any phone triggers the light with zero app installed."
                )
                GuideSectionCard(
                    icon = Icons.Rounded.Memory,
                    accent = MaterialTheme.colorScheme.primary,
                    title = "Lab Tab (Tag Inspector)",
                    description = "Hold any NFC tag to inspect its UID, 135-page memory hex dump, lock bits, set or remove a 4-character password, erase it, or bind custom smart rules."
                )
                GuideSectionCard(
                    icon = Icons.Rounded.AutoAwesome,
                    accent = MaterialTheme.colorScheme.secondary,
                    title = "AI Tab (TapNC Architect)",
                    description = "Chat with Gemini to design multi-step smart home tags or shrink oversized JSON payloads so they fit under the 504-byte NTAG215 limit."
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(50),
                modifier = Modifier.testTag("close_quick_guide_button")
            ) {
                Text("Got it")
            }
        }
    )
}

@Composable
private fun GuideSectionCard(
    icon: ImageVector,
    accent: Color,
    title: String,
    description: String
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
